package com.kbap.api.core.config

import com.kbap.api.food.PopularFoodCache
import com.kbap.common.infra.redis.RedisPopularFoodRankingStore
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.listener.ChannelTopic
import org.springframework.data.redis.listener.RedisMessageListenerContainer

@Configuration
class PopularFoodRankingConfig {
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
            { message, _ -> cache.refresh(RedisPopularFoodRankingStore.decode(String(message.body, Charsets.UTF_8))) },
            ChannelTopic(store.channel),
        )
    }
}
