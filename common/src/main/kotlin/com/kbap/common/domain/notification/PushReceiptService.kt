package com.kbap.common.domain.notification

import com.kbap.common.domain.notification.model.Notification
import com.kbap.common.domain.notification.model.NotificationDispatch
import com.kbap.common.domain.notification.model.NotificationType
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.LocalDateTime

data class ReceiptOutcome(
    val ok: Boolean,
    val errorCode: String? = null,
    val message: String? = null,
)

data class ResendPolicy(
    val maxResends: Int,
    val window: Duration,
)

enum class ReceiptResult { DELIVERED, FAILED, RESENT }

data class ReceiptApplyResult(
    val resend: PreparedPush,
    val results: List<Pair<NotificationType, ReceiptResult>>,
)

@Service
class PushReceiptService(
    private val dispatchRepository: NotificationDispatchJpaRepository,
    private val notificationRepository: NotificationJpaRepository,
    private val deviceRepository: NotificationDeviceJpaRepository,
    private val targetResolver: PushTargetResolver,
) {
    @Transactional
    fun apply(outcomes: Map<Long, ReceiptOutcome>, policy: ResendPolicy, now: LocalDateTime): ReceiptApplyResult {
        val dispatches = dispatchRepository.findAllById(outcomes.keys)
        val notifications = notificationRepository.findAllById(dispatches.map { it.notificationId }).associateBy { it.id }
        val history = dispatchRepository.findByNotificationIdIn(notifications.keys).groupBy { it.notificationId }
        val messages = mutableListOf<PushEnvelope>()
        val targets = mutableListOf<PushTarget>()

        val results = dispatches.map { dispatch ->
            val outcome = outcomes.getValue(dispatch.id)
            val type = checkNotNull(dispatch.notificationType)
            if (outcome.ok) {
                dispatch.markDelivered()
                return@map type to ReceiptResult.DELIVERED
            }
            closeAsFailed(dispatch, outcome, now)

            val notification = notifications[dispatch.notificationId]
            val target = notification
                ?.takeIf { canResend(outcome, history.getValue(it.id).size, it, policy, now) }
                ?.let(targetResolver::resolveCurrent)
            if (notification == null || target == null) {
                notification?.delete()
                return@map type to ReceiptResult.FAILED
            }
            targets += PushTarget(notification.id, target.id, type, history.getValue(notification.id).maxOf { it.attemptNo } + 1)
            messages += PushEnvelope.of(notification, target, ttlSeconds(notification, policy, now))
            type to ReceiptResult.RESENT
        }
        return ReceiptApplyResult(PreparedPush(messages, targets), results)
    }

    private fun closeAsFailed(dispatch: NotificationDispatch, outcome: ReceiptOutcome, now: LocalDateTime) {
        dispatch.markFailed(outcome.errorCode ?: outcome.message ?: UNKNOWN_ERROR)
        when {
            outcome.errorCode == DEVICE_NOT_REGISTERED ->
                dispatch.notificationDeviceId?.let { deviceId ->
                    deviceRepository.findById(deviceId)
                        .filter { it.expoToken == dispatch.expoToken }
                        .ifPresent { it.markTokenInvalid(now) }
                }

            !outcome.isRetryable() ->
                logger.warn("재전송해도 해결되지 않는 푸시 실패 dispatchId={} error={}", dispatch.id, dispatch.error)
        }
    }

    private fun canResend(outcome: ReceiptOutcome, attempts: Int, notification: Notification, policy: ResendPolicy, now: LocalDateTime): Boolean =
        outcome.isRetryable() && attempts <= policy.maxResends && !notification.createdAt.isBefore(now - policy.window)

    private fun ReceiptOutcome.isRetryable(): Boolean = errorCode == null || errorCode == MESSAGE_RATE_EXCEEDED

    private fun ttlSeconds(notification: Notification, policy: ResendPolicy, now: LocalDateTime): Int? =
        if (notification.type.marketing) Duration.between(now, notification.createdAt + policy.window).seconds.toInt() else null

    private companion object {
        const val DEVICE_NOT_REGISTERED = "DeviceNotRegistered"
        const val MESSAGE_RATE_EXCEEDED = "MessageRateExceeded"
        const val UNKNOWN_ERROR = "unknown"

        val logger = LoggerFactory.getLogger(PushReceiptService::class.java)
    }
}
