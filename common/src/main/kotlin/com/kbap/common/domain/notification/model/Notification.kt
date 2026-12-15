package com.kbap.common.domain.notification.model

import com.kbap.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Duration
import java.time.LocalDateTime

@Entity
@Table(
    name = "notification",
    uniqueConstraints = [UniqueConstraint(name = "uk_notification_dedup", columnNames = ["dedup_key", "installation_id"])],
    indexes = [Index(name = "idx_notification_created_at", columnList = "created_at")],
)
class Notification(
    @Column(name = "member_id")
    var memberId: Long? = null,

    @Column(name = "installation_id", length = 36)
    var installationId: String? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 30)
    var type: NotificationType = NotificationType.NEWS,

    @Column(name = "title", nullable = false, length = 200)
    var title: String = "",

    @Column(name = "body", nullable = false, length = 1000)
    var body: String = "",

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "data")
    var data: Map<String, Any>? = null,

    @Column(name = "dedup_key", length = 100)
    var dedupKey: String? = null,

    @Column(name = "expires_at")
    var expiresAt: LocalDateTime? = null,

    @Column(name = "read_at")
    var readAt: LocalDateTime? = null,
) : BaseEntity() {
    fun markRead(now: LocalDateTime) {
        if (readAt == null) readAt = now
    }

    fun isRead(): Boolean = readAt != null

    fun isExpired(now: LocalDateTime): Boolean = expiresAt?.let { !now.isBefore(it) } ?: false

    fun remainingTtlSeconds(now: LocalDateTime, marketingDeadline: LocalDateTime): Int? =
        (expiresAt ?: marketingDeadline.takeIf { type.marketing })?.let { Duration.between(now, it).seconds.toInt() }

    fun foodIdOrNull(): Long? = reminderLongOrNull(DATA_FOOD_ID)

    fun orderIdOrNull(): Long? = reminderLongOrNull(DATA_ORDER_ID)

    private fun reminderLongOrNull(key: String): Long? {
        if (type != NotificationType.REVIEW_REMINDER) return null
        return when (val value = data?.get(key)) {
            is Int -> value.toLong()
            is Long -> value
            is String -> value.toLongOrNull()
            else -> null
        }
    }

    companion object {
        const val DATA_FOOD_ID = "foodId"
        const val DATA_ORDER_ID = "orderId"

        fun forMember(memberId: Long, type: NotificationType, title: String, body: String, data: Map<String, Any>?) =
            Notification(memberId = memberId, type = type, title = title, body = body, data = data)

        fun forMemberDevice(
            memberId: Long,
            installationId: String,
            type: NotificationType,
            title: String,
            body: String,
            data: Map<String, Any>?,
        ) = Notification(memberId = memberId, installationId = installationId, type = type, title = title, body = body, data = data)

        fun forDevice(
            memberId: Long?,
            installationId: String,
            type: NotificationType,
            title: String,
            body: String,
            data: Map<String, Any>?,
        ) = Notification(memberId = memberId, installationId = installationId, type = type, title = title, body = body, data = data)
    }
}
