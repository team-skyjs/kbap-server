package com.kbap.common.domain.notification

import com.kbap.common.core.testsupport.MySqlContainerConfig
import com.kbap.common.domain.notification.model.Notification
import com.kbap.common.domain.notification.model.NotificationDispatch
import com.kbap.common.domain.notification.model.NotificationDispatchStatus
import com.kbap.common.domain.notification.model.NotificationType
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.data.domain.Limit
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime

@SpringBootTest
@Import(MySqlContainerConfig::class)
class NotificationDispatchJpaRepositoryTest : BehaviorSpec() {
    override fun extensions() = listOf(SpringExtension)

    @Autowired
    private lateinit var dispatchRepository: NotificationDispatchJpaRepository

    @Autowired
    private lateinit var notificationRepository: NotificationJpaRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    init {
        fun clear() {
            dispatchRepository.deleteAll()
            notificationRepository.deleteAll()
        }

        fun notification() = notificationRepository.save(
            Notification.forMember(1L, NotificationType.SCAN_SUGGESTION, "t", "b", mapOf("type" to "SCAN_SUGGESTION")),
        )

        var attempt = 0

        fun dispatch(
            notificationId: Long,
            token: String,
            deviceId: Long? = null,
            type: NotificationType? = NotificationType.SCAN_SUGGESTION,
            status: NotificationDispatchStatus = NotificationDispatchStatus.SENT,
        ) = NotificationDispatch(
            notificationId = notificationId,
            attemptNo = ++attempt,
            notificationDeviceId = deviceId,
            notificationType = type,
            expoToken = token,
            ticketId = "t".takeIf { status == NotificationDispatchStatus.SENT },
            dispatchStatus = status,
        )

        given("알림 1건의 기기별 발송 추적") {
            `when`("기기 두 대로 발송 기록을 남기면") {
                clear()
                val saved = notification()
                dispatchRepository.save(dispatch(saved.id, "ExponentPushToken[a]", 10L))
                dispatchRepository.save(dispatch(saved.id, "ExponentPushToken[b]", 11L))

                then("알림 기준으로 2건이 토큰 스냅샷과 함께 조회된다") {
                    val found = dispatchRepository.findByNotificationId(saved.id)
                    found shouldHaveSize 2
                    found.map { it.expoToken } shouldContainExactlyInAnyOrder listOf("ExponentPushToken[a]", "ExponentPushToken[b]")
                    found.all { it.dispatchStatus == NotificationDispatchStatus.SENT } shouldBe true
                }
            }
        }

        given("발송 결과 기록 insertIgnore") {
            `when`("같은 알림·시도 번호로 두 번 기록하면") {
                clear()
                val saved = notification()
                fun record(ticket: String) = transactionTemplate.execute {
                    dispatchRepository.insertIgnore(saved.id, 1, null, "SCAN_SUGGESTION", "ExponentPushToken[a]", "SENT", ticket, null, LocalDateTime.now())
                }
                val first = record("ticket-1")
                val second = record("ticket-2")

                then("첫 기록만 남고 두 번째는 0행이다") {
                    first shouldBe 1
                    second shouldBe 0
                    val found = dispatchRepository.findByNotificationId(saved.id)
                    found shouldHaveSize 1
                    found.single().ticketId shouldBe "ticket-1"
                    found.single().attemptNo shouldBe 1
                }
            }

            `when`("시도 번호가 다르면") {
                clear()
                val saved = notification()
                transactionTemplate.execute {
                    dispatchRepository.insertIgnore(saved.id, 1, null, "SCAN_SUGGESTION", "ExponentPushToken[a]", "SENT", "t1", null, LocalDateTime.now())
                    dispatchRepository.insertIgnore(saved.id, 2, null, "SCAN_SUGGESTION", "ExponentPushToken[a]", "FAILED", null, "Boom", LocalDateTime.now())
                }

                then("둘 다 기록된다") {
                    dispatchRepository.findByNotificationId(saved.id).map { it.attemptNo }.sorted() shouldBe listOf(1, 2)
                }
            }
        }

        given("발송 상태 전이") {
            `when`("접수된 발송이 배달되면") {
                val d = dispatch(1L, "ExponentPushToken[a]")
                d.markDelivered()

                then("SENT → DELIVERED 로 옮겨 가고 접수 번호가 남는다") {
                    d.dispatchStatus shouldBe NotificationDispatchStatus.DELIVERED
                    d.ticketId shouldBe "t"
                    d.error.shouldBeNull()
                }
            }

            `when`("접수된 발송이 기기 미등록으로 실패하면") {
                val d = dispatch(1L, "ExponentPushToken[a]")
                d.markFailed("DeviceNotRegistered")

                then("FAILED 와 오류 사유가 남는다") {
                    d.dispatchStatus shouldBe NotificationDispatchStatus.FAILED
                    d.error shouldBe "DeviceNotRegistered"
                }
            }

            `when`("구버전이 남긴 PENDING 발송을 배달 처리하려 하면") {
                val d = dispatch(1L, "ExponentPushToken[a]", status = NotificationDispatchStatus.PENDING)

                then("허용되지 않는 전이라 예외를 던진다") {
                    shouldThrow<IllegalStateException> { d.markDelivered() }
                }
            }
        }

        given("영수증 조회 대상") {
            `when`("상태·유형·접수 시각이 섞인 발송이 있으면") {
                clear()
                val saved = notification()
                val now = LocalDateTime.of(2026, 9, 15, 12, 0)
                fun sentAt(createdAt: LocalDateTime, type: NotificationType? = NotificationType.SCAN_SUGGESTION, sent: Boolean = true): Long {
                    val d = dispatchRepository.save(
                        dispatch(saved.id, "ExponentPushToken[x]", type = type, status = if (sent) NotificationDispatchStatus.SENT else NotificationDispatchStatus.PENDING),
                    )
                    jdbcTemplate.update("UPDATE notification_dispatch SET created_at = ? WHERE id = ?", createdAt, d.id)
                    return d.id
                }
                val atLowerBound = sentAt(now.minusHours(24))
                val due = sentAt(now.minusMinutes(20))
                val atUpperBound = sentAt(now.minusMinutes(15))
                sentAt(now.minusHours(25))
                sentAt(now.minusMinutes(14))
                sentAt(now.minusMinutes(20), type = NotificationType.HELPFUL)
                sentAt(now.minusMinutes(20), type = null)
                sentAt(now.minusMinutes(20), sent = false)
                val types = listOf(NotificationType.SCAN_SUGGESTION, NotificationType.NEWS)
                fun find(afterId: Long, limit: Int) =
                    dispatchRepository.findSentForReceiptCheck(types, now.minusHours(24), now.minusMinutes(15), afterId, Limit.of(limit)).map { it.id }

                then("대상 유형의 SENT 중 시간 창(경계 포함) 안의 발송만 id 오름차순으로 돌려준다") {
                    find(0L, 10) shouldContainExactly listOf(atLowerBound, due, atUpperBound)
                }
                then("커서보다 큰 id 만 limit 건까지 돌려준다") {
                    find(atLowerBound, 1) shouldContainExactly listOf(due)
                    find(atUpperBound, 10) shouldHaveSize 0
                }
            }
        }

        given("영수증을 끝내 확인하지 못한 발송 종결") {
            `when`("접수 시각과 상태가 섞인 발송을 기준 시각으로 종결하면") {
                clear()
                val saved = notification()
                val cutoff = LocalDateTime.of(2026, 9, 20, 0, 0)
                fun at(createdAt: LocalDateTime, status: NotificationDispatchStatus): Long {
                    val d = dispatchRepository.save(dispatch(saved.id, "ExponentPushToken[x]", status = status))
                    jdbcTemplate.update("UPDATE notification_dispatch SET created_at = ? WHERE id = ?", createdAt, d.id)
                    return d.id
                }
                val staleSent = at(cutoff.minusSeconds(1), NotificationDispatchStatus.SENT)
                val freshSent = at(cutoff, NotificationDispatchStatus.SENT)
                val stalePending = at(cutoff.minusDays(1), NotificationDispatchStatus.PENDING)
                val staleDelivered = at(cutoff.minusDays(1), NotificationDispatchStatus.DELIVERED)

                val closed = transactionTemplate.execute { dispatchRepository.failSentBefore(cutoff, "ReceiptUnconfirmed") }

                then("기준 시각보다 먼저 접수된 SENT 만 사유와 함께 FAILED 가 된다") {
                    closed shouldBe 1
                    fun status(id: Long) = dispatchRepository.findById(id).get().dispatchStatus
                    status(staleSent) shouldBe NotificationDispatchStatus.FAILED
                    dispatchRepository.findById(staleSent).get().error shouldBe "ReceiptUnconfirmed"
                    status(freshSent) shouldBe NotificationDispatchStatus.SENT
                    status(stalePending) shouldBe NotificationDispatchStatus.PENDING
                    status(staleDelivered) shouldBe NotificationDispatchStatus.DELIVERED
                }
            }
        }

        given("알림별 발송 시도 조회") {
            `when`("한 알림에 발송 기록이 둘, 다른 알림에 하나 있으면") {
                clear()
                val first = notification()
                val second = notification()
                dispatchRepository.save(dispatch(first.id, "ExponentPushToken[a]"))
                dispatchRepository.save(dispatch(first.id, "ExponentPushToken[a]"))
                dispatchRepository.save(dispatch(second.id, "ExponentPushToken[b]"))

                then("요청한 알림의 기록만 전부 돌려준다") {
                    dispatchRepository.findByNotificationIdIn(listOf(first.id)) shouldHaveSize 2
                }
            }
        }
    }
}
