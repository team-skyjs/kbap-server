package com.kbap.batch.food.popular

import com.kbap.batch.util.JobNameMdcListener
import com.kbap.common.domain.food.FoodJpaRepository
import com.kbap.common.port.ranking.PopularFoodRanking
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.slf4j.LoggerFactory
import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.job.parameters.RunIdIncrementer
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.builder.StepBuilder
import org.springframework.batch.infrastructure.repeat.RepeatStatus
import org.springframework.batch.infrastructure.support.transaction.ResourcelessTransactionManager
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDateTime

@Configuration
class PopularFoodRankingBatchConfig(
    private val jobRepository: JobRepository,
    private val foodRepository: FoodJpaRepository,
    private val rankingStore: PopularFoodRankingStore,
    private val transactionManager: PlatformTransactionManager,
    private val jobNameMdcListener: JobNameMdcListener,
) {
    @Bean
    fun popularFoodRankingJob(clock: Clock): Job {
        val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }
        val step = StepBuilder("${JOB}Step", jobRepository)
            .tasklet({ _, _ ->
                val foods = readOnly.execute {
                    foodRepository.findPopularFoods(LocalDateTime.now(clock), PopularFoodRanking.SIZE)
                }!!
                val ranking = PopularFoodRanking(version = clock.millis(), foods = foods)
                rankingStore.publish(ranking)
                logger.info("홈 인기 음식 순위 갱신 version={} foodIds={}", ranking.version, foods.map { it.foodId })
                RepeatStatus.FINISHED
            }, ResourcelessTransactionManager())
            .build()
        return JobBuilder(JOB, jobRepository)
            .incrementer(RunIdIncrementer())
            .listener(jobNameMdcListener)
            .start(step)
            .build()
    }

    companion object {
        const val JOB = "popularFoodRankingJob"
        const val EVERY_30_MINUTES = "0 */30 * * * *"

        private val logger = LoggerFactory.getLogger(PopularFoodRankingBatchConfig::class.java)
    }
}
