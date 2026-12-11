package com.kbap.batch.config

import com.kbap.common.infra.redis.RedisPopularFoodRankingStore
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.core.StringRedisTemplate

@Configuration
class PopularFoodRankingConfig {
    @Bean
    fun popularFoodRankingStore(
        redisTemplate: StringRedisTemplate,
        @Value("\${kbap.popular-food.format-version}") formatVersion: String,
    ): PopularFoodRankingStore = RedisPopularFoodRankingStore(redisTemplate, formatVersion)
}
