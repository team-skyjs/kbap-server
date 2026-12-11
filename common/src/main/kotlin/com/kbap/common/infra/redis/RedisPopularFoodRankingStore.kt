package com.kbap.common.infra.redis

import com.kbap.common.port.ranking.PopularFoodRanking
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.springframework.data.redis.core.StringRedisTemplate

class RedisPopularFoodRankingStore(
    private val redisTemplate: StringRedisTemplate,
) : PopularFoodRankingStore {
    override fun save(ranking: PopularFoodRanking) {
        redisTemplate.opsForHash<String, String>().putAll(
            KEY,
            mapOf(VERSION to ranking.version.toString(), IDS to ranking.ids.joinToString(",")),
        )
    }

    override fun get(): PopularFoodRanking? {
        val entries = redisTemplate.opsForHash<String, String>().entries(KEY)
        val version = entries[VERSION]?.toLong() ?: return null
        val ids = entries[IDS].orEmpty().split(',').filter { it.isNotEmpty() }.map { it.toLong() }
        return PopularFoodRanking(version, ids)
    }

    companion object {
        const val KEY = "popular-food:ranking"
        private const val VERSION = "version"
        private const val IDS = "ids"
    }
}
