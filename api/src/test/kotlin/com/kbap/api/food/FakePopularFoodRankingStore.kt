package com.kbap.api.food

import com.kbap.common.domain.food.FoodJpaRepository
import com.kbap.common.port.ranking.message.PopularFood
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

    override fun save(foods: List<PopularFood>) = Unit

    override fun get(): List<PopularFood> =
        readOnly.execute { foodRepository.findPopularFoods(LocalDateTime.now(), PopularFood.RANKING_SIZE).map(PopularFood::from) }!!
}

@Configuration
class FakePopularFoodRankingConfig {
    @Bean
    @Primary
    fun fakePopularFoodRankingStore(foodRepository: FoodJpaRepository, transactionManager: PlatformTransactionManager) =
        FakePopularFoodRankingStore(foodRepository, transactionManager)
}
