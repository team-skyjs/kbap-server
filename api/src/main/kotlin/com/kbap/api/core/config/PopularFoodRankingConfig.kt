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
    ) = object : RedisMessageListenerContainer() {
        override fun start() {
            try {
                super.start()
            } catch (e: Exception) {
                log.warn("홈 인기 음식 순위 구독 시작 실패 — 백그라운드에서 재연결을 시도한다", e)
            }
        }
    }.apply {
        setConnectionFactory(connectionFactory)
        addMessageListener(
            { message, _ -> cache.refresh(RedisPopularFoodRankingStore.decode(String(message.body, Charsets.UTF_8))) },
            ChannelTopic(store.channel),
        )
    }
}
