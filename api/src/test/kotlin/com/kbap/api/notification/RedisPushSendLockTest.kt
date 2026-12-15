package com.kbap.api.notification

import com.kbap.api.IntegrationTest
import com.kbap.common.infra.redis.RedisPushSendLock
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.redis.core.StringRedisTemplate
import java.time.Duration

@IntegrationTest
class RedisPushSendLockTest : BehaviorSpec() {
    override fun extensions() = listOf(SpringExtension)

    @Autowired
    private lateinit var redis: StringRedisTemplate

    init {
        fun lock() = RedisPushSendLock(redis, Duration.ofMinutes(2))

        fun clear(vararg ids: Long) = ids.forEach { redis.delete(RedisPushSendLock.key(it)) }

        given("Redis 푸시 발송 락") {
            `when`("비어 있는 알림의 락을 잡으면") {
                clear(9001, 9002)
                val acquired = lock().tryAcquire(listOf(9001L, 9002L), "api-1:a")

                then("둘 다 잡고 값은 소유자 토큰, TTL 은 설정값 이하다") {
                    acquired shouldBe setOf(9001L, 9002L)
                    redis.opsForValue().get(RedisPushSendLock.key(9001)) shouldBe "api-1:a"
                    redis.getExpire(RedisPushSendLock.key(9001)) shouldBeInRange 1L..120L
                }
            }

            `when`("다른 소유자가 이미 잡은 알림이면") {
                clear(9003)
                lock().tryAcquire(listOf(9003L), "api-1:a")

                val acquired = lock().tryAcquire(listOf(9003L), "batch-1:b")

                then("잡지 못하고 소유 확인도 원래 소유자만 통과한다") {
                    acquired.shouldBeEmpty()
                    lock().stillOwned(listOf(9003L), "batch-1:b").shouldBeEmpty()
                    lock().stillOwned(listOf(9003L), "api-1:a") shouldBe setOf(9003L)
                }
            }

            `when`("다른 소유자의 락을 반납하려 하면") {
                clear(9004)
                lock().tryAcquire(listOf(9004L), "batch-1:b")

                lock().release(listOf(9004L), "api-1:a")

                then("지워지지 않는다") {
                    redis.opsForValue().get(RedisPushSendLock.key(9004)) shouldBe "batch-1:b"
                }
            }

            `when`("자기 락을 반납하면") {
                clear(9005)
                lock().tryAcquire(listOf(9005L), "api-1:a")

                lock().release(listOf(9005L), "api-1:a")

                then("지워져 다시 잡을 수 있다") {
                    redis.hasKey(RedisPushSendLock.key(9005)) shouldBe false
                    lock().tryAcquire(listOf(9005L), "batch-1:b") shouldBe setOf(9005L)
                }
            }
        }
    }
}
