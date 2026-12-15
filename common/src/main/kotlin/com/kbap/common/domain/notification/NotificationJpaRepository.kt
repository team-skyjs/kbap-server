package com.kbap.common.domain.notification

import com.kbap.common.domain.notification.model.Notification
import com.kbap.common.domain.notification.model.NotificationType
import org.springframework.data.domain.Limit
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDateTime

interface NotificationJpaRepository : JpaRepository<Notification, Long> {
    @Query(
        """
        select n from Notification n
        where n.memberId = :memberId
          and (:cursor is null or n.id < :cursor)
        order by n.id desc
        """,
    )
    fun findPageByMemberId(
        @Param("memberId") memberId: Long,
        @Param("cursor") cursor: Long?,
        pageable: Pageable,
    ): List<Notification>

    fun findByMemberIdAndInstallationIdAndCreatedAtAfterOrderByIdDesc(
        memberId: Long,
        installationId: String,
        since: LocalDateTime,
    ): List<Notification>

    fun findByIdAndMemberIdAndInstallationId(id: Long, memberId: Long, installationId: String): Notification?

    fun findByDedupKeyAndInstallationId(dedupKey: String, installationId: String): Notification?

    @Modifying
    @Query(
        value = """
            INSERT IGNORE INTO notification (member_id, installation_id, type, title, body, dedup_key, created_at, updated_at)
            VALUES (:memberId, :installationId, :type, :title, :body, :dedupKey, :now, :now)
        """,
        nativeQuery = true,
    )
    fun insertIgnore(
        @Param("memberId") memberId: Long?,
        @Param("installationId") installationId: String,
        @Param("type") type: String,
        @Param("title") title: String,
        @Param("body") body: String,
        @Param("dedupKey") dedupKey: String,
        @Param("now") now: LocalDateTime,
    ): Int

    @Query(
        """
        select n from Notification n
        where n.createdAt >= :from and n.createdAt < :to
          and n.id > :afterId
          and not exists (select 1 from NotificationDispatch d where d.notificationId = n.id)
        order by n.id
        """,
    )
    fun findUndispatched(
        @Param("from") from: LocalDateTime,
        @Param("to") to: LocalDateTime,
        @Param("afterId") afterId: Long,
        limit: Limit,
    ): List<Notification>

    fun countByMemberIdAndReadAtIsNull(memberId: Long): Long

    @Modifying
    @Query("update Notification n set n.readAt = :now where n.memberId = :memberId and n.readAt is null")
    fun markAllReadByMemberId(@Param("memberId") memberId: Long, @Param("now") now: LocalDateTime): Int
}
