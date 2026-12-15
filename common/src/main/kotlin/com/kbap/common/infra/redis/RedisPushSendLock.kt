package com.kbap.common.infra.redis

import com.kbap.common.port.push.PushSendLock
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.DefaultRedisScript
import java.time.Duration

class RedisPushSendLock(
    private val redis: StringRedisTemplate,
    private val ttl: Duration,
) : PushSendLock {
    override fun tryAcquire(notificationIds: Collection<Long>, owner: String): Set<Long> =
        notificationIds.filterTo(linkedSetOf()) { id ->
            runCatching { redis.opsForValue().setIfAbsent(key(id), owner, ttl) == true }
                .onFailure { logger.warn("푸시 발송 락 획득 실패 notificationId={}", id, it) }
                .getOrDefault(false)
        }

    override fun stillOwned(notificationIds: Collection<Long>, owner: String): Set<Long> {
        if (notificationIds.isEmpty()) return emptySet()
        val ids = notificationIds.toList()
        val values = runCatching { redis.opsForValue().multiGet(ids.map(::key)) }
            .onFailure { logger.warn("푸시 발송 락 소유 확인 실패 notificationIds={}", ids, it) }
            .getOrNull() ?: return emptySet()
        return ids.zip(values).filter { it.second == owner }.mapTo(linkedSetOf()) { it.first }
    }

    override fun release(notificationIds: Collection<Long>, owner: String) {
        notificationIds.forEach { id ->
            runCatching { redis.execute(DELETE_IF_OWNER, listOf(key(id)), owner) }
                .onFailure { logger.warn("푸시 발송 락 반납 실패 notificationId={}", id, it) }
        }
    }

    companion object {
        const val KEY_PREFIX = "push:send:"

        fun key(notificationId: Long): String = KEY_PREFIX + notificationId

        private val DELETE_IF_OWNER = DefaultRedisScript(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long::class.java,
        )
        private val logger = LoggerFactory.getLogger(RedisPushSendLock::class.java)
    }
}
