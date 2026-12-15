package com.kbap.common.domain.notification

import com.kbap.common.domain.LanguageCode
import com.kbap.common.domain.notification.model.Notification
import com.kbap.common.domain.notification.model.NotificationDevice
import com.kbap.common.domain.notification.model.NotificationDispatchStatus
import org.slf4j.LoggerFactory
import org.springframework.data.domain.Limit
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.LocalDateTime

@Service
class PushDispatchService(
    private val targetResolver: PushTargetResolver,
    private val renderer: PushMessageRenderer,
    private val notificationRepository: NotificationJpaRepository,
    private val dispatchRepository: NotificationDispatchJpaRepository,
) {
    @Transactional
    fun prepare(request: PushRequest): PreparedPush {
        val devices = targetResolver.resolve(request.memberIds, request.type) + targetResolver.resolveGuests(request.guestInstallationIds, request.type)
        val messages = mutableListOf<PushEnvelope>()
        val targets = mutableListOf<PushTarget>()

        devices.forEach { device ->
            val lang = LanguageCode.from(device.lang)
            val content = renderer.render(request.type, lang, request.argsByLang[lang] ?: request.args, request.mealSlot)
            val notification = createNotification(request, device, content) ?: return@forEach
            val data = request.data + mapOf(DATA_TYPE to request.type.name, DATA_NOTIFICATION_ID to notification.id)
            notification.data = data
            messages += PushEnvelope(device.expoToken, content.title, content.body, data, request.type.channelId, request.ttlSeconds, notification.id.toString())
            targets += PushTarget(notification.id, device.id, request.type)
        }
        return PreparedPush(messages, targets)
    }

    private fun createNotification(request: PushRequest, device: NotificationDevice, content: PushContent): Notification? {
        val now = LocalDateTime.now()
        val expiresAt = request.ttlSeconds?.let { now.plusSeconds(it.toLong()) }
        val dedupKey = request.dedupKey
            ?: return notificationRepository.save(
                Notification.forDevice(device.memberId, device.installationId, request.type, content.title, content.body, null)
                    .apply { this.expiresAt = expiresAt },
            )
        val inserted = notificationRepository.insertIgnore(
            device.memberId, device.installationId, request.type.name, content.title, content.body, dedupKey, expiresAt, now,
        )
        if (inserted == 0) return null
        return notificationRepository.findByDedupKeyAndInstallationId(dedupKey, device.installationId)
    }

    @Transactional
    fun record(prepared: PreparedPush, results: List<PushOutcome>): PushDispatchResult {
        require(results.size == prepared.targets.size) {
            "발송 결과 수가 발송 대상 수와 다릅니다: results=${results.size} targets=${prepared.targets.size}"
        }
        var sent = 0
        val failedNotificationIds = mutableListOf<Long>()

        prepared.targets.zip(prepared.messages).zip(results).forEach { (pair, outcome) ->
            val (target, message) = pair
            when {
                outcome.ok -> {
                    insertDispatch(target, message, NotificationDispatchStatus.SENT, outcome.ticketId ?: "", null)
                    sent++
                }

                outcome.retryable ->
                    logger.warn("푸시 전송 결과 불명 — 기록하지 않고 재발송에 맡깁니다 notificationId={} error={}", target.notificationId, outcome.error)

                else ->
                    if (insertDispatch(target, message, NotificationDispatchStatus.FAILED, null, outcome.error ?: UNKNOWN_ERROR) > 0) {
                        failedNotificationIds += target.notificationId
                    }
            }
        }
        notificationRepository.findAllById(failedNotificationIds).forEach { it.delete() }
        return PushDispatchResult(sent, failedNotificationIds.size)
    }

    private fun insertDispatch(target: PushTarget, message: PushEnvelope, status: NotificationDispatchStatus, ticketId: String?, error: String?): Int =
        dispatchRepository.insertIgnore(
            target.notificationId, target.attemptNo, target.deviceId, target.type.name, message.to, status.name, ticketId, error?.take(ERROR_MAX_LENGTH), LocalDateTime.now(),
        )

    @Transactional(readOnly = true)
    fun undispatchedNotificationIds(notificationIds: Collection<Long>): Set<Long> {
        if (notificationIds.isEmpty()) return emptySet()
        val active = notificationRepository.findAllById(notificationIds).map { it.id }.toSet()
        return active - dispatchRepository.findDispatchedNotificationIds(active).toSet()
    }

    @Transactional
    fun prepareRedelivery(now: LocalDateTime, minAge: Duration, expireAfter: Duration, lookback: Duration, afterId: Long, limit: Int): RedeliveryBatch {
        val notifications = notificationRepository.findUndispatched(now - lookback, now - minAge, afterId, Limit.of(limit))
        val lastAttempts = dispatchRepository.findByNotificationIdIn(notifications.map { it.id })
            .groupBy({ it.notificationId }, { it.attemptNo })
        val messages = mutableListOf<PushEnvelope>()
        val targets = mutableListOf<PushTarget>()
        var expired = 0

        notifications.forEach { notification ->
            val device = notification.takeIf { !it.createdAt.isBefore(now - expireAfter) && !it.isExpired(now) }
                ?.let(targetResolver::resolveCurrent)
            if (device == null) {
                notification.delete()
                expired++
                return@forEach
            }
            messages += PushEnvelope.of(notification, device, notification.remainingTtlSeconds(now, notification.createdAt + expireAfter))
            targets += PushTarget(notification.id, device.id, notification.type, (lastAttempts[notification.id]?.max() ?: 0) + 1)
        }
        return RedeliveryBatch(PreparedPush(messages, targets), expired, notifications.lastOrNull()?.id)
    }

    companion object {
        private const val DATA_TYPE = "type"
        private const val DATA_NOTIFICATION_ID = "notificationId"
        private const val UNKNOWN_ERROR = "unknown"
        private const val ERROR_MAX_LENGTH = 255

        private val logger = LoggerFactory.getLogger(PushDispatchService::class.java)
    }
}

data class RedeliveryBatch(
    val prepared: PreparedPush,
    val expired: Int,
    val lastNotificationId: Long?,
)
