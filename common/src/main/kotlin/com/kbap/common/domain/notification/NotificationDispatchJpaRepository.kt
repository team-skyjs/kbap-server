package com.kbap.common.domain.notification

import com.kbap.common.domain.notification.model.NotificationDispatch
import com.kbap.common.domain.notification.model.NotificationType
import org.springframework.data.domain.Limit
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDateTime

interface NotificationDispatchJpaRepository : JpaRepository<NotificationDispatch, Long> {
    fun findByNotificationId(notificationId: Long): List<NotificationDispatch>

    fun findByNotificationIdIn(notificationIds: Collection<Long>): List<NotificationDispatch>

    @Query(
        """
        select d.notificationId from NotificationDispatch d
        where d.notificationId in :notificationIds
          and d.dispatchStatus <> com.kbap.common.domain.notification.model.NotificationDispatchStatus.FAILED
        """,
    )
    fun findDispatchedNotificationIds(@Param("notificationIds") notificationIds: Collection<Long>): List<Long>

    @Modifying
    @Query(
        value = """
            INSERT IGNORE INTO notification_dispatch
                (notification_id, attempt_no, notification_device_id, notification_type, expo_token, ticket_id, dispatch_status, error, created_at, updated_at)
            VALUES (:notificationId, :attemptNo, :deviceId, :type, :expoToken, :ticketId, :dispatchStatus, :error, :now, :now)
        """,
        nativeQuery = true,
    )
    fun insertIgnore(
        @Param("notificationId") notificationId: Long,
        @Param("attemptNo") attemptNo: Int,
        @Param("deviceId") deviceId: Long?,
        @Param("type") type: String,
        @Param("expoToken") expoToken: String,
        @Param("dispatchStatus") dispatchStatus: String,
        @Param("ticketId") ticketId: String?,
        @Param("error") error: String?,
        @Param("now") now: LocalDateTime,
    ): Int

    @Query(
        """
        select d from NotificationDispatch d
        where d.dispatchStatus = com.kbap.common.domain.notification.model.NotificationDispatchStatus.SENT
          and d.notificationType in :types
          and d.createdAt between :from and :to
          and d.id > :afterId
        order by d.id
        """,
    )
    fun findSentForReceiptCheck(
        @Param("types") types: Collection<NotificationType>,
        @Param("from") from: LocalDateTime,
        @Param("to") to: LocalDateTime,
        @Param("afterId") afterId: Long,
        limit: Limit,
    ): List<NotificationDispatch>

    @Modifying(clearAutomatically = true)
    @Query(
        """
        update NotificationDispatch d
        set d.dispatchStatus = com.kbap.common.domain.notification.model.NotificationDispatchStatus.FAILED, d.error = :error
        where d.dispatchStatus = com.kbap.common.domain.notification.model.NotificationDispatchStatus.SENT
          and d.createdAt < :before
        """,
    )
    fun failSentBefore(@Param("before") before: LocalDateTime, @Param("error") error: String): Int
}
