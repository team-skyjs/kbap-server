package com.kbap.common.infra.redis

import com.kbap.common.port.ranking.PopularFoodRanking
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.springframework.data.redis.core.StringRedisTemplate
import tools.jackson.module.kotlin.jacksonObjectMapper
import tools.jackson.module.kotlin.readValue

class RedisPopularFoodRankingStore(
    private val redisTemplate: StringRedisTemplate,
    formatVersion: String,
) : PopularFoodRankingStore {
    val key = "popular-food:ranking:$formatVersion"
    val channel = "popular-food:ranking:$formatVersion:updated"

    override fun publish(ranking: PopularFoodRanking) {
        val json = mapper.writeValueAsString(ranking)
        redisTemplate.opsForValue().set(key, json)
        redisTemplate.convertAndSend(channel, json)
    }

    override fun get(): PopularFoodRanking? = redisTemplate.opsForValue().get(key)?.let(::decode)

    companion object {
        private val mapper = jacksonObjectMapper()

        fun decode(json: String): PopularFoodRanking = mapper.readValue(json)
    }
}
