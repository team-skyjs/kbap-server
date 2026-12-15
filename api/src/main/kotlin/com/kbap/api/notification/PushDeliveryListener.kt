package com.kbap.api.notification

import com.kbap.common.domain.notification.PreparedPush
import com.kbap.common.port.push.PushHandler
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

data class PushPrepared(val prepared: PreparedPush)

@Component
class PushDeliveryListener(
    private val pushHandler: PushHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun deliver(event: PushPrepared) {
        try {
            val result = pushHandler.deliver(event.prepared)
            log.info("푸시 발송 notificationIds={} sent={} failed={}", event.prepared.notificationIds, result.sent, result.failed)
        } catch (e: Exception) {
            log.error("푸시 발송 실패 — 재발송 배치가 다시 보냅니다 notificationIds={}", event.prepared.notificationIds, e)
        }
    }
}
