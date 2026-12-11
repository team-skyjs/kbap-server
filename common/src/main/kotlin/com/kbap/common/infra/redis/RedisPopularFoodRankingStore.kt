package com.kbap.common.infra.redis

import com.kbap.common.port.ranking.message.PopularFood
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

    override fun save(foods: List<PopularFood>) {
        val json = mapper.writeValueAsString(foods)
        redisTemplate.opsForValue().set(key, json)
        redisTemplate.convertAndSend(channel, json)
    }

    override fun get(): List<PopularFood>? = redisTemplate.opsForValue().get(key)?.let(::decode)

    companion object {
        private val mapper = jacksonObjectMapper()

        fun decode(json: String): List<PopularFood> = mapper.readValue(json)
    }
}
