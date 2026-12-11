package com.kbap.api.food

import com.kbap.common.domain.food.model.PopularFood
import com.kbap.common.port.ranking.PopularFoodRanking
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class PopularFoodCache internal constructor(
    private val rankingStore: PopularFoodRankingStore,
    private val nanoTime: () -> Long,
) {
    @Autowired
    constructor(rankingStore: PopularFoodRankingStore) : this(rankingStore, System::nanoTime)

    private val log = LoggerFactory.getLogger(javaClass)
    private val current = AtomicReference<PopularFoodRanking?>()
    private val missLock = ReentrantLock()

    @Volatile
    private var retryAfterNanos = Long.MIN_VALUE

    fun getPopularFoods(size: Int): List<PopularFood> = (current.get() ?: loadOnMiss())?.foods.orEmpty().take(size)

    fun refresh(ranking: PopularFoodRanking) {
        current.updateAndGet { old -> if (ranking.isNewerThan(old)) ranking else old }
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    fun recheck() {
        fetch()?.let(::refresh)
    }

    fun invalidateAll() {
        current.set(null)
        retryAfterNanos = Long.MIN_VALUE
    }

    private fun loadOnMiss(): PopularFoodRanking? = missLock.withLock {
        current.get()?.let { return it }
        if (nanoTime() < retryAfterNanos) return null
        val loaded = fetch()
        if (loaded == null) {
            retryAfterNanos = nanoTime() + MISS_RETRY_BACKOFF.toNanos()
            return null
        }
        refresh(loaded)
        current.get()
    }

    private fun fetch(): PopularFoodRanking? =
        try {
            rankingStore.get().also { if (it == null) log.warn("Redis 에 홈 인기 음식 순위가 없다") }
        } catch (e: Exception) {
            log.warn("홈 인기 음식 Redis 조회 실패", e)
            null
        }

    companion object {
        val MISS_RETRY_BACKOFF: Duration = Duration.ofSeconds(30)
    }
}
