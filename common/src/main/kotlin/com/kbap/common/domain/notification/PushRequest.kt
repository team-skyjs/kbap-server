package com.kbap.common.domain.notification

import com.kbap.common.domain.LanguageCode
import com.kbap.common.domain.notification.model.MealSlot
import com.kbap.common.domain.notification.model.Notification
import com.kbap.common.domain.notification.model.NotificationDevice
import com.kbap.common.domain.notification.model.NotificationType

data class PushRequest(
    val type: NotificationType,
    val memberIds: Collection<Long>,
    val args: Map<String, String> = emptyMap(),
    val argsByLang: Map<LanguageCode, Map<String, String>> = emptyMap(),
    val data: Map<String, Any> = emptyMap(),
    val ttlSeconds: Int? = null,
    val mealSlot: MealSlot? = null,
    val guestInstallationIds: Collection<String> = emptyList(),
    val dedupKey: String? = null,
)

data class PushContent(
    val title: String,
    val body: String,
)

data class PushEnvelope(
    val to: String,
    val title: String,
    val body: String,
    val data: Map<String, Any>,
    val channelId: String,
    val ttlSeconds: Int? = null,
    val collapseId: String? = null,
) {
    companion object {
        fun of(notification: Notification, device: NotificationDevice, ttlSeconds: Int?) =
            PushEnvelope(
                device.expoToken,
                notification.title,
                notification.body,
                notification.data.orEmpty(),
                notification.type.channelId,
                ttlSeconds,
                notification.id.toString(),
            )
    }
}

data class PushTarget(
    val notificationId: Long,
    val deviceId: Long?,
    val type: NotificationType,
    val attemptNo: Int = 1,
)

data class PreparedPush(
    val messages: List<PushEnvelope>,
    val targets: List<PushTarget>,
) {
    val notificationIds: List<Long> get() = targets.map { it.notificationId }

    fun isEmpty(): Boolean = messages.isEmpty()

    fun only(notificationIds: Set<Long>): PreparedPush {
        val kept = targets.indices.filter { targets[it].notificationId in notificationIds }
        return PreparedPush(kept.map { messages[it] }, kept.map { targets[it] })
    }
}

data class PushOutcome(
    val ok: Boolean,
    val ticketId: String?,
    val error: String?,
    val retryable: Boolean = false,
)

data class PushDispatchResult(
    val sent: Int,
    val failed: Int,
)
