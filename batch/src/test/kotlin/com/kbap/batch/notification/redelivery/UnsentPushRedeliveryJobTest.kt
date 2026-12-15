package com.kbap.batch.notification.redelivery

import com.kbap.batch.BatchIntegrationTest
import com.kbap.batch.notification.FakePushClient
import com.kbap.batch.notification.FakePushSendLock
import com.kbap.batch.notification.MutableClock
import com.kbap.batch.trigger.rest.BatchJobLaunchResult
import com.kbap.batch.trigger.rest.BatchJobLauncher
import com.kbap.common.domain.notification.NotificationConsentJpaRepository
import com.kbap.common.domain.notification.NotificationDeviceJpaRepository
import com.kbap.common.domain.notification.NotificationDispatchJpaRepository
import com.kbap.common.domain.notification.NotificationJpaRepository
import com.kbap.common.domain.notification.NotificationSettingJpaRepository
import com.kbap.common.domain.notification.PushRequest
import com.kbap.common.domain.notification.model.DevicePlatform
import com.kbap.common.domain.notification.model.NotificationDevice
import com.kbap.common.domain.notification.model.NotificationDispatchStatus
import com.kbap.common.domain.notification.model.NotificationSetting
import com.kbap.common.domain.notification.model.NotificationType
import com.kbap.common.port.push.PushHandler
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.springframework.batch.core.BatchStatus
import org.springframework.batch.core.job.JobExecution
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.time.LocalDateTime

@BatchIntegrationTest
class UnsentPushRedeliveryJobTest : BehaviorSpec() {
    override fun extensions() = listOf(SpringExtension)

    @Autowired
    private lateinit var launcher: BatchJobLauncher

    @Autowired
    private lateinit var handler: PushHandler

    @Autowired
    private lateinit var deviceRepository: NotificationDeviceJpaRepository

    @Autowired
    private lateinit var settingRepository: NotificationSettingJpaRepository

    @Autowired
    private lateinit var consentRepository: NotificationConsentJpaRepository

    @Autowired
    private lateinit var notificationRepository: NotificationJpaRepository

    @Autowired
    private lateinit var dispatchRepository: NotificationDispatchJpaRepository

    @Autowired
    private lateinit var fakePushClient: FakePushClient

    @Autowired
    private lateinit var fakeLock: FakePushSendLock

    @Autowired
    private lateinit var clock: MutableClock

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private var seq = 0

    private fun clear() {
        dispatchRepository.deleteAll()
        notificationRepository.deleteAll()
        deviceRepository.deleteAll()
        settingRepository.deleteAll()
        consentRepository.deleteAll()
        fakePushClient.reset()
        fakeLock.owners.clear()
        clock.set(Instant.now())
    }

    private fun activityMember(memberId: Long): NotificationDevice {
        val id = "redelivery-${++seq}"
        val device = deviceRepository.save(NotificationDevice.register(id, "ExponentPushToken[$id]", DevicePlatform.ANDROID, "ko", memberId))
        settingRepository.save(NotificationSetting(memberId = memberId, installationId = id, activity = true))
        return device
    }

    private fun unsentHelpful(memberId: Long, minutesAgo: Long): Long {
        val id = handler.prepare(PushRequest(NotificationType.HELPFUL, listOf(memberId), args = mapOf("food" to "김치찌개"))).notificationIds.single()
        jdbcTemplate.update("UPDATE notification SET created_at = ? WHERE id = ?", LocalDateTime.now().minusMinutes(minutesAgo), id)
        return id
    }

    private fun run(): JobExecution {
        val started = launcher.launch(UnsentPushRedeliveryBatchConfig.JOB_NAME).shouldBeInstanceOf<BatchJobLaunchResult.Started>()
        repeat(200) {
            val execution = launcher.getExecution(started.execution.id)!!
            if (!execution.isRunning) return execution
            Thread.sleep(100)
        }
        error("잡이 20초 안에 끝나지 않았습니다")
    }

    init {
        given("미발송 푸시 재발송 잡") {
            `when`("발송 이력 없이 3분 지난 알림이 있으면") {
                clear()
                val device = activityMember(501L)
                val notificationId = unsentHelpful(501L, minutesAgo = 3)

                val execution = run()

                then("같은 알림 id 를 collapseId 로 실어 다시 보내고 SENT 를 기록한 뒤 락을 반납한다") {
                    execution.status shouldBe BatchStatus.COMPLETED
                    val message = fakePushClient.sent.single()
                    message.to shouldBe device.expoToken
                    message.collapseId shouldBe notificationId.toString()
                    val dispatch = dispatchRepository.findByNotificationId(notificationId).single()
                    dispatch.dispatchStatus shouldBe NotificationDispatchStatus.SENT
                    dispatch.attemptNo shouldBe 1
                    fakeLock.owners.keys.shouldBeEmpty()
                }

                then("다시 돌려도 이미 발송 이력이 있어 보내지 않는다") {
                    run()
                    fakePushClient.sent shouldHaveSize 1
                }
            }

            `when`("영수증 재전송 결과를 몰라 FAILED 행만 남은 알림이면") {
                clear()
                activityMember(506L)
                val notificationId = unsentHelpful(506L, minutesAgo = 20)
                jdbcTemplate.update(
                    "INSERT INTO notification_dispatch (notification_id, attempt_no, notification_type, expo_token, dispatch_status, error, created_at, updated_at) " +
                        "VALUES (?, 1, 'HELPFUL', 'x', 'FAILED', 'MessageRateExceeded', NOW(6), NOW(6))",
                    notificationId,
                )

                run()

                then("다음 시도 번호로 다시 보내 SENT 를 기록한다") {
                    fakePushClient.sent shouldHaveSize 1
                    val retry = dispatchRepository.findByNotificationId(notificationId).single { it.attemptNo == 2 }
                    retry.dispatchStatus shouldBe NotificationDispatchStatus.SENT
                }
            }

            `when`("만든 지 2분이 안 된 알림이면") {
                clear()
                activityMember(502L)
                val notificationId = unsentHelpful(502L, minutesAgo = 1)

                run()

                then("API 의 커밋 후 발송에 맡기고 건드리지 않는다") {
                    fakePushClient.sent.shouldBeEmpty()
                    notificationRepository.findById(notificationId).isPresent shouldBe true
                }
            }

            `when`("다른 주체가 그 알림의 락을 쥐고 있으면") {
                clear()
                activityMember(503L)
                val notificationId = unsentHelpful(503L, minutesAgo = 3)
                fakeLock.owners[notificationId] = "api-1:other"

                run()

                then("보내지 않고 발송 이력도 남기지 않는다") {
                    fakePushClient.sent.shouldBeEmpty()
                    dispatchRepository.findByNotificationId(notificationId).shouldBeEmpty()
                    fakeLock.owners[notificationId] shouldBe "api-1:other"
                }
            }

            `when`("만든 지 2시간이 넘은 미발송 알림이면") {
                clear()
                activityMember(504L)
                val notificationId = unsentHelpful(504L, minutesAgo = 121)

                run()

                then("보내지 않고 알림 이력을 소프트 삭제해 종결한다") {
                    fakePushClient.sent.shouldBeEmpty()
                    notificationRepository.findById(notificationId).isPresent shouldBe false
                    jdbcTemplate.queryForObject("SELECT status FROM notification WHERE id = ?", String::class.java, notificationId) shouldBe "DELETED"
                }
            }

            `when`("그 사이 기기의 활동 알림이 꺼졌으면") {
                clear()
                activityMember(505L)
                val notificationId = unsentHelpful(505L, minutesAgo = 5)
                settingRepository.findByMemberId(505L).forEach { settingRepository.save(it.apply { updateActivity(false) }) }

                run()

                then("보내지 않고 종결한다") {
                    fakePushClient.sent.shouldBeEmpty()
                    notificationRepository.findById(notificationId).isPresent shouldBe false
                }
            }
        }
    }
}
