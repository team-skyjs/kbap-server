package com.kbap.api.food

import com.kbap.common.domain.food.FoodJpaRepository
import com.kbap.common.port.ranking.PopularFoodRanking
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Primary
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime

class FakePopularFoodRankingStore(
    private val foodRepository: FoodJpaRepository,
    transactionManager: PlatformTransactionManager,
) : PopularFoodRankingStore {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    override fun save(ranking: PopularFoodRanking) = Unit

    override fun broadcast(ranking: PopularFoodRanking) = Unit

    override fun get(): PopularFoodRanking =
        PopularFoodRanking(
            version = 0,
            foods = readOnly.execute { foodRepository.findPopularFoods(LocalDateTime.now(), PopularFoodRanking.SIZE) }!!,
        )
}

@Configuration
class FakePopularFoodRankingConfig {
    @Bean
    @Primary
    fun fakePopularFoodRankingStore(foodRepository: FoodJpaRepository, transactionManager: PlatformTransactionManager) =
        FakePopularFoodRankingStore(foodRepository, transactionManager)
}
