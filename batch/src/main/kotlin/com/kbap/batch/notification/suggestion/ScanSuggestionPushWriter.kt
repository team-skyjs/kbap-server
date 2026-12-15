package com.kbap.batch.notification.suggestion

import com.kbap.batch.notification.PushDispatchMetric
import com.kbap.common.domain.notification.PushRequest
import com.kbap.common.domain.notification.model.MealSlot
import com.kbap.common.domain.notification.model.NotificationType
import com.kbap.common.port.push.PushHandler
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.batch.infrastructure.item.Chunk
import org.springframework.batch.infrastructure.item.ItemWriter
import java.time.Clock

class ScanSuggestionPushWriter(
    private val handler: PushHandler,
    private val slot: MealSlot,
    private val ttlSeconds: Int,
    private val meterRegistry: MeterRegistry,
    private val clock: Clock,
) : ItemWriter<Long> {
    override fun write(chunk: Chunk<out Long>) {
        val memberIds = chunk.items.toList()
        val result = handler.send(
            PushRequest(
                NotificationType.SCAN_SUGGESTION,
                memberIds,
                ttlSeconds = ttlSeconds,
                mealSlot = slot,
                dedupKey = "SCAN_SUGGESTION:${ScanSuggestionSendWindow.currentSlotKey(clock)}",
            ),
        )
        meterRegistry.counter(PushDispatchMetric.NAME, "type", NotificationType.SCAN_SUGGESTION.name, "result", "sent").increment(result.sent.toDouble())
        meterRegistry.counter(PushDispatchMetric.NAME, "type", NotificationType.SCAN_SUGGESTION.name, "result", "failed").increment(result.failed.toDouble())
        logger.info("스캔 제안 발송 slot={} members={} sent={} failed={}", slot, memberIds.size, result.sent, result.failed)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(ScanSuggestionPushWriter::class.java)
    }
}
