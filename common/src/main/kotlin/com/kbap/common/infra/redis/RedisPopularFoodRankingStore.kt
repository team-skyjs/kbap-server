package com.kbap.common.infra.redis

import com.kbap.common.port.ranking.PopularFoodRanking
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.springframework.data.redis.core.StringRedisTemplate
import tools.jackson.module.kotlin.jacksonObjectMapper
import tools.jackson.module.kotlin.readValue

class RedisPopularFoodRankingStore(
    private val redisTemplate: StringRedisTemplate,
) : PopularFoodRankingStore {
    override fun publish(ranking: PopularFoodRanking) {
        val json = mapper.writeValueAsString(ranking)
        redisTemplate.opsForValue().set(KEY, json)
        redisTemplate.convertAndSend(CHANNEL, json)
    }

    override fun get(): PopularFoodRanking? = redisTemplate.opsForValue().get(KEY)?.let(::decode)

    companion object {
        const val KEY = "popular-food:ranking"
        const val CHANNEL = "popular-food:ranking:updated"
        private val mapper = jacksonObjectMapper()

        fun decode(json: String): PopularFoodRanking = mapper.readValue(json)
    }
}
