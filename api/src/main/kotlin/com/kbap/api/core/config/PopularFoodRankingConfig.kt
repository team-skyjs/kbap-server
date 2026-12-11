package com.kbap.api.core.config

import com.kbap.api.food.PopularFoodCache
import com.kbap.common.infra.redis.RedisPopularFoodRankingStore
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.listener.ChannelTopic
import org.springframework.data.redis.listener.RedisMessageListenerContainer

@Configuration
class PopularFoodRankingConfig {
    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun popularFoodRankingStore(
        redisTemplate: StringRedisTemplate,
        @Value("\${kbap.popular-food.format-version}") formatVersion: String,
    ) = RedisPopularFoodRankingStore(redisTemplate, formatVersion)

    @Bean
    fun popularFoodRankingListener(
        connectionFactory: RedisConnectionFactory,
        store: RedisPopularFoodRankingStore,
        cache: PopularFoodCache,
    ) = RedisMessageListenerContainer().apply {
        setConnectionFactory(connectionFactory)
        addMessageListener(
            { message, _ ->
                try {
                    cache.refresh(RedisPopularFoodRankingStore.decode(String(message.body, Charsets.UTF_8)))
                } catch (e: Exception) {
                    log.warn("홈 인기 음식 순위 메시지 처리 실패 channel={}", store.channel, e)
                }
            },
            ChannelTopic(store.channel),
        )
    }
}
