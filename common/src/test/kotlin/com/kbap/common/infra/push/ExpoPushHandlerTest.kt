package com.kbap.common.infra.push

import com.kbap.common.core.testsupport.MySqlContainerConfig
import com.kbap.common.domain.notification.NotificationConsentJpaRepository
import com.kbap.common.domain.notification.NotificationDeviceJpaRepository
import com.kbap.common.domain.notification.NotificationDispatchJpaRepository
import com.kbap.common.domain.notification.NotificationJpaRepository
import com.kbap.common.domain.notification.NotificationSettingJpaRepository
import com.kbap.common.domain.notification.PushDispatchResult
import com.kbap.common.domain.notification.PushDispatchService
import com.kbap.common.domain.notification.PushRequest
import com.kbap.common.domain.notification.model.DevicePlatform
import com.kbap.common.domain.notification.model.NotificationConsent
import com.kbap.common.domain.notification.model.NotificationConsentType
import com.kbap.common.domain.notification.model.NotificationDevice
import com.kbap.common.domain.notification.model.NotificationDispatchStatus
import com.kbap.common.domain.notification.model.NotificationSetting
import com.kbap.common.domain.notification.model.NotificationType
import com.kbap.common.port.push.PushMessage
import com.kbap.common.port.push.PushClient
import com.kbap.common.port.push.PushSendLock
import com.kbap.common.port.push.PushTicket
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import java.time.LocalDateTime

@SpringBootTest
@Import(MySqlContainerConfig::class)
class ExpoPushHandlerTest : BehaviorSpec() {
    override fun extensions() = listOf(SpringExtension)

    @Autowired
    private lateinit var dispatchService: PushDispatchService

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

    private class RecordingClient : PushClient {
        val sent = mutableListOf<PushMessage>()
        var calls = 0
        var errorFor: (PushMessage) -> String? = { null }

        override fun send(messages: List<PushMessage>): List<PushTicket> {
            calls++
            sent += messages
            return messages.mapIndexed { i, m -> errorFor(m)?.let { PushTicket.error(it) } ?: PushTicket.ok("t$i") }
        }
    }

    private class FakeLock : PushSendLock {
        val owners = mutableMapOf<Long, String>()
        var refuse: Set<Long> = emptySet()
        var stealBeforeSend: Set<Long> = emptySet()

        override fun tryAcquire(notificationIds: Collection<Long>, owner: String): Set<Long> =
            notificationIds.filterTo(linkedSetOf()) { it !in refuse && owners.putIfAbsent(it, owner) == null }

        override fun stillOwned(notificationIds: Collection<Long>, owner: String): Set<Long> {
            stealBeforeSend.forEach { owners[it] = "other" }
            return notificationIds.filterTo(linkedSetOf()) { owners[it] == owner }
        }

        override fun release(notificationIds: Collection<Long>, owner: String) {
            notificationIds.forEach { owners.remove(it, owner) }
        }
    }

    init {
        var seq = 0

        fun clear() {
            dispatchRepository.deleteAll()
            notificationRepository.deleteAll()
            deviceRepository.deleteAll()
            settingRepository.deleteAll()
            consentRepository.deleteAll()
        }

        fun newsConsent(memberId: Long) {
            NotificationConsentType.entries.forEach {
                consentRepository.save(NotificationConsent.grantForMember(memberId, null, it, 2, LocalDateTime.now()))
            }
        }

        fun device(memberId: Long, lang: String): NotificationDevice {
            val id = "handler-${++seq}"
            return deviceRepository.save(
                NotificationDevice.register(id, "ExponentPushToken[$id]", DevicePlatform.ANDROID, lang, memberId),
            )
        }

        fun newsOn(memberId: Long) {
            deviceRepository.findByMemberId(memberId).forEach {
                settingRepository.save(NotificationSetting(memberId = memberId, installationId = it.installationId, news = true))
            }
        }

        val newsArgs = mapOf("title" to "K-Bap", "body" to "b")

        given("공용 발송 부품 ExpoPushHandler") {
            `when`("소식 켜진 기기 두 대를 가진 회원에게 NEWS 를 보내면") {
                clear()
                device(11L, "ko")
                device(11L, "en")
                newsConsent(11L)
                newsOn(11L)
                val pushClient = RecordingClient()
                val handler = ExpoPushHandler(dispatchService, pushClient, FakeLock(), "test")

                val result = handler.send(PushRequest(NotificationType.NEWS, listOf(11L), args = newsArgs))

                then("기기마다 발송되고 dispatch 가 SENT 로 기록된다") {
                    result shouldBe PushDispatchResult(sent = 2, failed = 0)
                    pushClient.sent shouldHaveSize 2
                    pushClient.sent.map { it.to }.toSet() shouldBe deviceRepository.findByMemberId(11L).map { it.expoToken }.toSet()
                    dispatchRepository.findAll().all { it.dispatchStatus == NotificationDispatchStatus.SENT } shouldBe true
                }
            }

            `when`("발송 클라이언트가 한 건을 error 티켓으로 돌려주면") {
                clear()
                device(12L, "ko")
                device(12L, "ja")
                newsConsent(12L)
                newsOn(12L)
                val pushClient = RecordingClient()
                pushClient.errorFor = { if (it.to.endsWith("-4]")) "DeviceNotRegistered" else null }
                val handler = ExpoPushHandler(dispatchService, pushClient, FakeLock(), "test")

                val result = handler.send(PushRequest(NotificationType.NEWS, listOf(12L), args = newsArgs))

                then("그 건만 FAILED 로 남고 집계가 (1,1) 이다") {
                    result shouldBe PushDispatchResult(sent = 1, failed = 1)
                    dispatchRepository.findAll().map { it.dispatchStatus }.sorted() shouldBe
                        listOf(NotificationDispatchStatus.SENT, NotificationDispatchStatus.FAILED).sorted()
                }
            }

            `when`("대상 기기가 없으면") {
                clear()
                device(13L, "ko")
                val pushClient = RecordingClient()
                val handler = ExpoPushHandler(dispatchService, pushClient, FakeLock(), "test")

                val result = handler.send(PushRequest(NotificationType.NEWS, listOf(13L), args = newsArgs))

                then("발송 클라이언트를 부르지 않고 (0,0) 을 돌려준다") {
                    result shouldBe PushDispatchResult(sent = 0, failed = 0)
                    pushClient.calls shouldBe 0
                    notificationRepository.findAll() shouldHaveSize 0
                }
            }
        }

        given("커밋 후 발송 deliver") {
            fun ready(memberId: Long): com.kbap.common.domain.notification.PreparedPush {
                clear()
                device(memberId, "ko")
                device(memberId, "en")
                newsConsent(memberId)
                newsOn(memberId)
                return dispatchService.prepare(PushRequest(NotificationType.NEWS, listOf(memberId), args = newsArgs))
            }

            `when`("락을 모두 잡으면") {
                val prepared = ready(21L)
                val pushClient = RecordingClient()
                val lock = FakeLock()

                val result = ExpoPushHandler(dispatchService, pushClient, lock, "api-1").deliver(prepared)

                then("collapseId 를 실어 보내고 SENT 를 기록한 뒤 락을 반납한다") {
                    result shouldBe PushDispatchResult(sent = 2, failed = 0)
                    pushClient.sent.map { it.collapseId }.toSet() shouldBe prepared.notificationIds.map { it.toString() }.toSet()
                    dispatchRepository.findByNotificationIdIn(prepared.notificationIds) shouldHaveSize 2
                    lock.owners shouldBe emptyMap()
                }
            }

            `when`("한 알림의 락을 다른 주체가 쥐고 있으면") {
                val prepared = ready(22L)
                val pushClient = RecordingClient()
                val lock = FakeLock().apply { refuse = setOf(prepared.notificationIds.first()) }

                val result = ExpoPushHandler(dispatchService, pushClient, lock, "api-1").deliver(prepared)

                then("그 알림은 보내지 않고 발송 이력도 남기지 않는다") {
                    result shouldBe PushDispatchResult(sent = 1, failed = 0)
                    pushClient.sent.map { it.collapseId } shouldBe listOf(prepared.notificationIds.last().toString())
                    dispatchRepository.findByNotificationId(prepared.notificationIds.first()) shouldHaveSize 0
                }
            }

            `when`("발송 직전에 한 알림의 락 소유권을 잃으면") {
                val prepared = ready(23L)
                val pushClient = RecordingClient()
                val lock = FakeLock().apply { stealBeforeSend = setOf(prepared.notificationIds.first()) }

                ExpoPushHandler(dispatchService, pushClient, lock, "api-1").deliver(prepared)

                then("그 알림은 보내지 않고, 남의 락은 반납하지 않는다") {
                    pushClient.sent shouldHaveSize 1
                    dispatchRepository.findByNotificationId(prepared.notificationIds.first()) shouldHaveSize 0
                    lock.owners shouldBe mapOf(prepared.notificationIds.first() to "other")
                }
            }

            `when`("이미 발송 이력이 있는 알림을 다시 deliver 하면") {
                val prepared = ready(24L)
                val handler = ExpoPushHandler(dispatchService, RecordingClient(), FakeLock(), "api-1")
                handler.deliver(prepared)
                val pushClient = RecordingClient()

                val result = ExpoPushHandler(dispatchService, pushClient, FakeLock(), "batch-1").deliver(prepared)

                then("보내지 않는다") {
                    result shouldBe PushDispatchResult(sent = 0, failed = 0)
                    pushClient.calls shouldBe 0
                    dispatchRepository.findByNotificationIdIn(prepared.notificationIds) shouldHaveSize 2
                }
            }

            `when`("Expo 가 전송 불명(retryable) 결과를 돌려주면") {
                val prepared = ready(25L)
                val pushClient = PushClient { messages -> messages.map { PushTicket.unknown("timeout") } }

                val result = ExpoPushHandler(dispatchService, pushClient, FakeLock(), "api-1").deliver(prepared)

                then("발송 이력 없이 알림함 행을 남겨 재발송 대상으로 둔다") {
                    result shouldBe PushDispatchResult(sent = 0, failed = 0)
                    dispatchRepository.findByNotificationIdIn(prepared.notificationIds) shouldHaveSize 0
                    notificationRepository.findAllById(prepared.notificationIds) shouldHaveSize 2
                }
            }
        }
    }
}
