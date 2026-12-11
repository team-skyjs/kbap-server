package com.kbap.api.core.config

import com.kbap.common.infra.redis.RedisPopularFoodRankingStore
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.core.StringRedisTemplate

@Configuration
class PopularFoodRankingConfig {
    @Bean
    fun popularFoodRankingStore(redisTemplate: StringRedisTemplate): PopularFoodRankingStore =
        RedisPopularFoodRankingStore(redisTemplate)
}
