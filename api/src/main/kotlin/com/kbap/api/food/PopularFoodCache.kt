package com.kbap.api.food

import com.kbap.common.domain.food.FoodJpaRepository
import com.kbap.common.port.ranking.message.PopularFood
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicReference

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
    private val current = AtomicReference<List<PopularFood>?>()

    fun getPopularFoods(size: Int): List<PopularFood> = (current.get() ?: loadOnMiss()).orEmpty().take(size)

    fun refresh(foods: List<PopularFood>) = current.set(foods)

    fun invalidateAll() = current.set(null)

    private fun loadOnMiss(): List<PopularFood>? =
        (fromRedis() ?: fromDatabase())?.let { current.compareAndSet(null, it); current.get() }

    private fun fromRedis(): List<PopularFood>? =
        try {
            rankingStore.get().also { if (it == null) log.warn("Redis 에 홈 인기 음식 순위가 없다 — DB 로 집계한다") }
        } catch (e: Exception) {
            log.warn("홈 인기 음식 Redis 조회 실패 — DB 로 집계한다", e)
            null
        }

    private fun fromDatabase(): List<PopularFood>? =
        try {
            aggregate()
        } catch (e: Exception) {
            log.warn("홈 인기 음식 DB 집계 실패 — 인기 섹션을 비운다", e)
            null
        }

    companion object {
        private fun aggregating(foodRepository: FoodJpaRepository, readOnly: TransactionTemplate): () -> List<PopularFood> = {
            readOnly.execute { foodRepository.findPopularFoods(LocalDateTime.now(), PopularFood.RANKING_SIZE).map(PopularFood::from) }!!
        }
    }
}
