package com.kbap.api.food

import com.kbap.common.domain.food.FoodJpaRepository
import com.kbap.common.domain.food.model.PopularFood
import com.kbap.common.port.ranking.PopularFoodRanking
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class PopularFoodCache internal constructor(
    private val rankingStore: PopularFoodRankingStore,
    private val aggregate: () -> List<PopularFood>,
) {
    @Autowired
    constructor(
        rankingStore: PopularFoodRankingStore,
        foodRepository: FoodJpaRepository,
        transactionManager: PlatformTransactionManager,
    ) : this(rankingStore, aggregating(foodRepository, TransactionTemplate(transactionManager).apply { isReadOnly = true }))

    private val log = LoggerFactory.getLogger(javaClass)
    private val current = AtomicReference<PopularFoodRanking?>()
    private val missLock = ReentrantLock()

    fun getPopularFoods(size: Int): List<PopularFood> = (current.get() ?: loadOnMiss())?.foods.orEmpty().take(size)

    fun refresh(ranking: PopularFoodRanking) {
        current.updateAndGet { old -> if (ranking.isNewerThan(old)) ranking else old }
    }

    fun invalidateAll() = current.set(null)

    private fun loadOnMiss(): PopularFoodRanking? = missLock.withLock {
        current.get() ?: (fromRedis() ?: fromDatabase())?.let { refresh(it); current.get() }
    }

    private fun fromRedis(): PopularFoodRanking? {
        val ranking = try {
            rankingStore.get()
        } catch (e: Exception) {
            log.warn("홈 인기 음식 Redis 조회 실패 — DB 로 집계한다", e)
            return null
        }
        if (ranking == null) {
            log.warn("Redis 에 홈 인기 음식 순위가 없다 — DB 로 집계한다")
            return null
        }
        try {
            rankingStore.broadcast(ranking)
        } catch (e: Exception) {
            log.warn("홈 인기 음식 순위 전파 실패", e)
        }
        return ranking
    }

    private fun fromDatabase(): PopularFoodRanking? =
        try {
            PopularFoodRanking(version = DATABASE_FALLBACK_VERSION, foods = aggregate())
        } catch (e: Exception) {
            log.warn("홈 인기 음식 DB 집계 실패 — 인기 섹션을 비운다", e)
            null
        }

    companion object {
        const val DATABASE_FALLBACK_VERSION = 0L

        private fun aggregating(foodRepository: FoodJpaRepository, readOnly: TransactionTemplate): () -> List<PopularFood> = {
            readOnly.execute { foodRepository.findPopularFoods(LocalDateTime.now(), PopularFoodRanking.SIZE) }!!
        }
    }
}
