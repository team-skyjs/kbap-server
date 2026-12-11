package com.kbap.common.infra.redis

import com.kbap.common.port.ranking.PopularFoodRanking
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.springframework.data.redis.core.StringRedisTemplate
import tools.jackson.module.kotlin.jacksonObjectMapper
import tools.jackson.module.kotlin.readValue

class RedisPopularFoodRankingStore(
    private val redisTemplate: StringRedisTemplate,
) : PopularFoodRankingStore {
    override fun save(ranking: PopularFoodRanking) {
        redisTemplate.opsForValue().set(KEY, mapper.writeValueAsString(ranking))
    }

    override fun get(): PopularFoodRanking? = redisTemplate.opsForValue().get(KEY)?.let { mapper.readValue(it) }

    companion object {
        const val KEY = "popular-food:ranking"
        private val mapper = jacksonObjectMapper()
    }
}
