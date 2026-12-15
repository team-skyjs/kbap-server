package com.kbap.common.domain.notification

import com.kbap.common.core.testsupport.MySqlContainerConfig
import com.kbap.common.domain.LanguageCode
import com.kbap.common.domain.notification.model.DevicePlatform
import com.kbap.common.domain.notification.model.NotificationDevice
import com.kbap.common.domain.notification.model.NotificationConsent
import com.kbap.common.domain.notification.model.NotificationConsentType
import com.kbap.common.domain.notification.model.NotificationDispatchStatus
import com.kbap.common.domain.notification.model.NotificationSetting
import com.kbap.common.domain.notification.model.NotificationType
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.LocalDateTime

@SpringBootTest
@Import(MySqlContainerConfig::class)
class PushDispatchServiceTest : BehaviorSpec() {
    override fun extensions() = listOf(SpringExtension)

    @Autowired
    private lateinit var service: PushDispatchService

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
    private lateinit var jdbcTemplate: JdbcTemplate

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

        fun device(memberId: Long, lang: String, updatedAt: LocalDateTime): NotificationDevice {
            val id = "inst-${++seq}"
            val saved = deviceRepository.save(
                NotificationDevice.register(id, "ExponentPushToken[$id]", DevicePlatform.IOS, lang, memberId),
            )
            jdbcTemplate.update("UPDATE notification_device SET updated_at = ? WHERE id = ?", updatedAt, saved.id)
            return saved
        }

        fun activityOn(memberId: Long) {
            deviceRepository.findByMemberId(memberId).forEach {
                settingRepository.save(NotificationSetting(memberId = memberId, installationId = it.installationId, activity = true))
            }
        }

        fun newsOn(memberId: Long) {
            deviceRepository.findByMemberId(memberId).forEach {
                settingRepository.save(NotificationSetting(memberId = memberId, installationId = it.installationId, news = true))
            }
        }

        val older = LocalDateTime.of(2026, 9, 1, 12, 0)
        val newer = LocalDateTime.of(2026, 9, 10, 12, 0)
        val helpfulArgs = mapOf("food" to "김치찌개")
        fun newsArgsFor(type: NotificationType) = when (type) {
            NotificationType.NEWS -> mapOf("title" to "t", "body" to "b")
            NotificationType.HELPFUL, NotificationType.REVIEW_REMINDER -> helpfulArgs
            else -> emptyMap()
        }

        given("prepare") {
            `when`("회원 한 명이 ko·ja 기기 두 대를 쓰면") {
                clear()
                val ko = device(1L, "ko", older)
                val ja = device(1L, "ja", newer)
                activityOn(1L)

                val prepared = service.prepare(
                    PushRequest(NotificationType.HELPFUL, listOf(1L), args = helpfulArgs, data = mapOf("foodId" to "7")),
                )

                then("발송 대상에 알림 유형이 실리고 발송 이력은 아직 만들지 않는다") {
                    prepared.targets.map { it.type }.toSet() shouldBe setOf(NotificationType.HELPFUL)
                    dispatchRepository.findAll() shouldHaveSize 0
                }

                then("기기마다 자기 언어로 렌더한 알림함 행이 하나씩 생기고 data 에 type·foodId·notificationId 가 들어간다") {
                    val notifications = notificationRepository.findAll().associateBy { it.installationId }
                    notifications.keys shouldBe setOf(ko.installationId, ja.installationId)
                    notifications.values.all { it.memberId == 1L && it.type == NotificationType.HELPFUL } shouldBe true
                    notifications.getValue(ko.installationId).body shouldContain helpfulArgs.getValue("food")
                    notifications.getValue(ja.installationId).body shouldContain helpfulArgs.getValue("food")
                    notifications.getValue(ko.installationId).title shouldNotBe notifications.getValue(ja.installationId).title
                    notifications.values.forEach { n ->
                        n.data!!["type"] shouldBe "HELPFUL"
                        n.data!!["foodId"] shouldBe "7"
                        (n.data!!["notificationId"] as Number).toLong() shouldBe n.id
                    }
                }

                then("기기마다 발송 대상과 봉투가 같은 순서로 만들어지고 봉투는 그 기기의 알림함 행을 가리킨다") {
                    prepared.messages shouldHaveSize 2
                    prepared.targets.map { it.deviceId }.toSet() shouldBe setOf(ko.id, ja.id)
                    val devices = listOf(ko, ja).associateBy { it.id }
                    val notifications = notificationRepository.findAll().associateBy { it.id }
                    prepared.messages.zip(prepared.targets).forEach { (m, target) ->
                        devices.getValue(target.deviceId!!).expoToken shouldBe m.to
                        val notification = notifications.getValue(target.notificationId)
                        (m.data["notificationId"] as Number).toLong() shouldBe notification.id
                        m.collapseId shouldBe notification.id.toString()
                        m.title shouldBe notification.title
                        target.attemptNo shouldBe 1
                    }
                }
            }

            `when`("대상 기기가 없으면") {
                clear()
                device(2L, "ko", newer)

                val prepared = service.prepare(PushRequest(NotificationType.HELPFUL, listOf(2L), args = helpfulArgs))

                then("아무것도 저장하지 않고 빈 결과를 돌려준다") {
                    prepared.isEmpty() shouldBe true
                    notificationRepository.findAll() shouldHaveSize 0
                    dispatchRepository.findAll() shouldHaveSize 0
                }
            }

            `when`("회원 두 명이 대상이면") {
                clear()
                device(3L, "ko", newer)
                device(4L, "en", newer)
                newsConsent(3L)
                newsOn(3L)
                newsConsent(4L)
                newsOn(4L)

                val prepared = service.prepare(
                    PushRequest(NotificationType.NEWS, listOf(3L, 4L), args = mapOf("title" to "K-Bap", "body" to "b")),
                )

                then("알림함 행이 기기마다 하나씩 생긴다") {
                    notificationRepository.findAll().map { it.memberId }.toSet() shouldBe setOf(3L, 4L)
                    prepared.messages shouldHaveSize 2
                }
            }
        }

        given("prepare 중복 제거") {
            `when`("같은 dedupKey 로 두 번 준비하면") {
                clear()
                val ko = device(30L, "ko", newer)
                activityOn(30L)
                val request = PushRequest(NotificationType.HELPFUL, listOf(30L), args = helpfulArgs, dedupKey = "HELPFUL:1:2")

                val first = service.prepare(request)
                val second = service.prepare(request)

                then("알림함 행은 1건만 생기고 두 번째 준비는 빈 결과다") {
                    first.messages shouldHaveSize 1
                    second.isEmpty() shouldBe true
                    val notification = notificationRepository.findAll().single()
                    notification.dedupKey shouldBe "HELPFUL:1:2"
                    notification.installationId shouldBe ko.installationId
                    (notification.data!!["notificationId"] as Number).toLong() shouldBe notification.id
                    first.targets.single().notificationId shouldBe notification.id
                }
            }

            `when`("같은 dedupKey 의 알림이 발송 실패로 소프트 삭제된 뒤 다시 준비하면") {
                clear()
                device(31L, "ko", newer)
                activityOn(31L)
                val request = PushRequest(NotificationType.HELPFUL, listOf(31L), args = helpfulArgs, dedupKey = "HELPFUL:3:4")
                val first = service.prepare(request)
                service.record(first, listOf(PushOutcome(false, null, "InvalidCredentials")))

                val again = service.prepare(request)

                then("새 알림을 만들지 않는다") {
                    again.isEmpty() shouldBe true
                    jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notification WHERE dedup_key = 'HELPFUL:3:4'", Long::class.java) shouldBe 1L
                }
            }
        }

        given("prepare 봉투") {
            `when`("ttlSeconds 를 실어 보내면") {
                clear()
                device(8L, "ko", newer)
                newsConsent(8L)
                newsOn(8L)

                val withTtl = service.prepare(PushRequest(NotificationType.SCAN_SUGGESTION, listOf(8L), ttlSeconds = 10800))
                val withoutTtl = service.prepare(PushRequest(NotificationType.SCAN_SUGGESTION, listOf(8L)))

                then("봉투의 ttlSeconds 는 요청값 그대로이고 미지정이면 null 이다") {
                    withTtl.messages.single().ttlSeconds shouldBe 10800
                    withoutTtl.messages.single().ttlSeconds.shouldBeNull()
                }
            }
        }

        given("유형별 채널") {
            `when`("광고성 유형과 비광고성 유형을 준비하면") {
                clear()
                val all = device(9L, "ko", newer)
                newsConsent(9L)
                settingRepository.save(
                    NotificationSetting(memberId = 9L, installationId = all.installationId, activity = true, mealTime = true, news = true),
                )

                val channels = listOf(
                    NotificationType.SCAN_SUGGESTION, NotificationType.NEWS, NotificationType.MEAL_TIME,
                    NotificationType.HELPFUL, NotificationType.REVIEW_REMINDER,
                ).associateWith { type ->
                    service.prepare(PushRequest(type, listOf(9L), args = newsArgsFor(type))).messages.single().channelId
                }

                then("광고성은 news, 활동은 activity 채널이다") {
                    channels.getValue(NotificationType.SCAN_SUGGESTION) shouldBe "news"
                    channels.getValue(NotificationType.NEWS) shouldBe "news"
                    channels.getValue(NotificationType.MEAL_TIME) shouldBe "news"
                    channels.getValue(NotificationType.HELPFUL) shouldBe "activity"
                    channels.getValue(NotificationType.REVIEW_REMINDER) shouldBe "activity"
                }
            }
        }

        given("언어별 인자") {
            `when`("ko·en 기기에 argsByLang 을 실어 보내면") {
                clear()
                val ko = device(10L, "ko", newer)
                val en = device(10L, "en", newer)
                activityOn(10L)

                val byLang = service.prepare(
                    PushRequest(
                        NotificationType.HELPFUL,
                        listOf(10L),
                        argsByLang = mapOf(
                            LanguageCode.KO to mapOf("food" to "김치찌개"),
                            LanguageCode.EN to mapOf("food" to "Kimchi stew"),
                        ),
                    ),
                ).messages.associateBy { it.to }
                val shared = service.prepare(
                    PushRequest(NotificationType.HELPFUL, listOf(10L), args = mapOf("food" to "X")),
                ).messages.associateBy { it.to }

                then("기기 언어의 인자로 렌더하고, argsByLang 이 비면 args 를 쓴다") {
                    byLang.getValue(ko.expoToken).body shouldContain "김치찌개"
                    byLang.getValue(en.expoToken).body shouldContain "Kimchi stew"
                    shared.getValue(ko.expoToken).body shouldContain "X"
                    shared.getValue(en.expoToken).body shouldContain "X"
                }
            }
        }

        given("prepareRedelivery") {
            `when`("발송 이력 없는 알림이 기한 안·기한 밖·대상 무효로 섞여 있으면") {
                clear()
                val now = LocalDateTime.now()
                device(40L, "ko", newer)
                device(41L, "ko", newer)
                newsConsent(40L)
                newsOn(40L)
                newsConsent(41L)
                newsOn(41L)
                fun prepared(memberId: Long, createdAt: LocalDateTime): Long {
                    val id = service.prepare(PushRequest(NotificationType.NEWS, listOf(memberId), args = mapOf("title" to "t", "body" to "b")))
                        .notificationIds.single()
                    jdbcTemplate.update("UPDATE notification SET created_at = ? WHERE id = ?", createdAt, id)
                    return id
                }
                val due = prepared(40L, now.minusMinutes(3))
                val tooFresh = prepared(40L, now.minusMinutes(1))
                val expired = prepared(40L, now.minusHours(3))
                val invalidTarget = prepared(41L, now.minusMinutes(5))
                settingRepository.findByMemberId(41L).forEach { settingRepository.save(it.apply { updateNews(false) }) }
                val dispatched = prepared(40L, now.minusMinutes(10))
                service.record(
                    PreparedPush(
                        listOf(PushEnvelope("x", "t", "b", emptyMap(), "news")),
                        listOf(PushTarget(dispatched, null, NotificationType.NEWS)),
                    ),
                    listOf(PushOutcome(true, "t", null)),
                )

                val batch = service.prepareRedelivery(now, Duration.ofMinutes(2), Duration.ofHours(2), Duration.ofHours(24), 0L, 100)

                then("기한 안의 유효한 알림만 같은 알림 id 로 다시 보낼 준비를 한다") {
                    batch.prepared.notificationIds shouldBe listOf(due)
                    batch.prepared.messages.single().collapseId shouldBe due.toString()
                    batch.prepared.messages.single().ttlSeconds!! shouldBeInRange 6900..7020
                    batch.lastNotificationId shouldBe invalidTarget
                }

                then("기한이 지났거나 대상이 무효인 알림은 소프트 삭제해 종결한다") {
                    batch.expired shouldBe 2
                    notificationRepository.findById(expired).isPresent shouldBe false
                    notificationRepository.findById(invalidTarget).isPresent shouldBe false
                    notificationRepository.findById(tooFresh).isPresent shouldBe true
                    notificationRepository.findById(due).isPresent shouldBe true
                }
            }

            `when`("재전송 결과를 몰라 FAILED 행만 남았거나, 원래 만료 시각이 있는 알림이면") {
                clear()
                val now = LocalDateTime.now()
                device(42L, "ko", newer)
                activityOn(42L)
                fun prepared(ttlSeconds: Int?, createdAt: LocalDateTime): Long {
                    val id = service.prepare(PushRequest(NotificationType.HELPFUL, listOf(42L), args = helpfulArgs, ttlSeconds = ttlSeconds))
                        .notificationIds.single()
                    jdbcTemplate.update("UPDATE notification SET created_at = ? WHERE id = ?", createdAt, id)
                    return id
                }
                val failedOnly = prepared(null, now.minusMinutes(20))
                jdbcTemplate.update(
                    "INSERT INTO notification_dispatch (notification_id, attempt_no, notification_type, expo_token, dispatch_status, error, created_at, updated_at) " +
                        "VALUES (?, 1, 'HELPFUL', 'x', 'FAILED', 'MessageRateExceeded', ?, ?)",
                    failedOnly, now, now,
                )
                val withTtl = prepared(600, now.minusMinutes(5))
                val pastTtl = prepared(60, now.minusMinutes(5))
                jdbcTemplate.update("UPDATE notification SET expires_at = ? WHERE id = ?", now.minusSeconds(1), pastTtl)

                val batch = service.prepareRedelivery(now, Duration.ofMinutes(2), Duration.ofHours(2), Duration.ofHours(24), 0L, 100)
                val byId = batch.prepared.targets.zip(batch.prepared.messages).associateBy { it.first.notificationId }

                then("FAILED 행만 남은 알림은 다음 시도 번호로 다시 보낸다") {
                    byId.getValue(failedOnly).first.attemptNo shouldBe 2
                    byId.getValue(failedOnly).second.ttlSeconds.shouldBeNull()
                }

                then("원래 TTL 이 있던 알림은 남은 시간만 TTL 로 주고, 만료 시각이 지난 알림은 종결한다") {
                    byId.getValue(withTtl).second.ttlSeconds!! shouldBeInRange 500..600
                    byId.keys shouldBe setOf(failedOnly, withTtl)
                    batch.expired shouldBe 1
                    notificationRepository.findById(pastTtl).isPresent shouldBe false
                }
            }
        }

        given("record") {
            `when`("ok 와 error 결과를 반영하면") {
                clear()
                device(5L, "ko", newer)
                device(5L, "ko", older)
                newsConsent(5L)
                newsOn(5L)
                val prepared = service.prepare(PushRequest(NotificationType.NEWS, listOf(5L), args = mapOf("title" to "t", "body" to "b")))

                val result = service.record(
                    prepared,
                    listOf(PushOutcome(true, "t1", null), PushOutcome(false, null, "Boom")),
                )

                fun dispatchOf(index: Int) = dispatchRepository.findByNotificationId(prepared.notificationIds[index]).single()

                then("SENT+ticketId / FAILED+error 행이 시도 번호 1로 기록되고 집계를 돌려준다") {
                    result shouldBe PushDispatchResult(sent = 1, failed = 1)
                    val first = dispatchOf(0)
                    first.dispatchStatus shouldBe NotificationDispatchStatus.SENT
                    first.ticketId shouldBe "t1"
                    first.attemptNo shouldBe 1
                    first.expoToken shouldBe prepared.messages[0].to
                    first.notificationDeviceId shouldBe prepared.targets[0].deviceId
                    first.notificationType shouldBe NotificationType.NEWS
                    val second = dispatchOf(1)
                    second.dispatchStatus shouldBe NotificationDispatchStatus.FAILED
                    second.error!! shouldContain "Boom"
                }

                then("실패한 건의 알림함 행은 소프트 삭제되고 성공한 건만 남는다") {
                    val sentDispatch = dispatchOf(0)
                    val failedDispatch = dispatchOf(1)
                    notificationRepository.findById(sentDispatch.notificationId).isPresent shouldBe true
                    notificationRepository.findById(failedDispatch.notificationId).isPresent shouldBe false
                    jdbcTemplate.queryForObject(
                        "SELECT status FROM notification WHERE id = ?",
                        String::class.java,
                        failedDispatch.notificationId,
                    ) shouldBe "DELETED"
                }
            }

            `when`("DeviceNotRegistered 오류를 반영하면") {
                clear()
                val device = device(6L, "ko", newer)
                newsConsent(6L)
                newsOn(6L)
                val prepared = service.prepare(PushRequest(NotificationType.NEWS, listOf(6L), args = mapOf("title" to "t", "body" to "b")))

                service.record(prepared, listOf(PushOutcome(false, null, "DeviceNotRegistered")))

                then("발송 이력에 사유만 남기고 기기 토큰은 건드리지 않는다") {
                    val dispatch = dispatchRepository.findByNotificationId(prepared.notificationIds.single()).single()
                    dispatch.dispatchStatus shouldBe NotificationDispatchStatus.FAILED
                    dispatch.error shouldBe "DeviceNotRegistered"
                    deviceRepository.findById(device.id).get().tokenInvalidAt.shouldBeNull()
                }
            }

            `when`("전송 결과를 알 수 없는(retryable) 결과를 반영하면") {
                clear()
                device(20L, "ko", newer)
                newsConsent(20L)
                newsOn(20L)
                val prepared = service.prepare(PushRequest(NotificationType.NEWS, listOf(20L), args = mapOf("title" to "t", "body" to "b")))

                val result = service.record(prepared, listOf(PushOutcome(false, null, "ResourceAccessException: timeout", retryable = true)))

                then("발송 이력을 남기지 않고 알림함 행도 지우지 않는다") {
                    result shouldBe PushDispatchResult(sent = 0, failed = 0)
                    dispatchRepository.findAll() shouldHaveSize 0
                    notificationRepository.findById(prepared.notificationIds.single()).isPresent shouldBe true
                }
            }

            `when`("같은 발송 대상의 결과를 두 번 기록하면") {
                clear()
                device(21L, "ko", newer)
                newsConsent(21L)
                newsOn(21L)
                val prepared = service.prepare(PushRequest(NotificationType.NEWS, listOf(21L), args = mapOf("title" to "t", "body" to "b")))

                service.record(prepared, listOf(PushOutcome(true, "first", null)))
                service.record(prepared, listOf(PushOutcome(false, null, "Late")))

                then("발송 이력은 처음 기록 1건만 남고 알림함 행도 지우지 않는다") {
                    val dispatches = dispatchRepository.findByNotificationId(prepared.notificationIds.single())
                    dispatches shouldHaveSize 1
                    dispatches.single().ticketId shouldBe "first"
                    notificationRepository.findById(prepared.notificationIds.single()).isPresent shouldBe true
                }
            }

            `when`("결과 개수가 발송 대상 수와 다르면") {
                clear()
                device(7L, "ko", newer)
                newsConsent(7L)
                newsOn(7L)
                val prepared = service.prepare(PushRequest(NotificationType.NEWS, listOf(7L), args = mapOf("title" to "t", "body" to "b")))

                then("IllegalArgumentException 을 던진다") {
                    shouldThrow<IllegalArgumentException> { service.record(prepared, emptyList()) }
                }
            }
        }
    }
}
