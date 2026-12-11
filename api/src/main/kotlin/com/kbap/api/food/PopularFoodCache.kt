package com.kbap.api.food

import com.github.benmanes.caffeine.cache.CacheLoader
import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.Expiry
import com.github.benmanes.caffeine.cache.LoadingCache
import com.github.benmanes.caffeine.cache.Ticker
import com.kbap.common.domain.food.model.PopularFood
import com.kbap.common.port.ranking.PopularFoodRankingStore
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.Executor
import java.util.concurrent.ForkJoinPool

@Component
class PopularFoodCache internal constructor(
    ticker: Ticker,
    executor: Executor = ForkJoinPool.commonPool(),
    private val loader: (Int) -> List<PopularFood>,
) {
    @Autowired
    constructor(rankingStore: PopularFoodRankingStore) : this(
        ticker = Ticker.systemTicker(),
        loader = { size -> checkNotNull(rankingStore.get()) { "Redis 에 홈 인기 음식 순위가 없다" }.foods.take(size) },
    )

    private val log = LoggerFactory.getLogger(javaClass)

    private val cache: LoadingCache<Int, Loaded> = Caffeine.newBuilder()
        .expireAfter(Expiry.writing<Int, Loaded> { _, loaded -> if (loaded.failed) FAILURE_TTL else TTL })
        .refreshAfterWrite(REFRESH_AFTER)
        .ticker(ticker)
        .executor(executor)
        .build(
            object : CacheLoader<Int, Loaded> {
                override fun load(key: Int): Loaded =
                    try {
                        fetch(key)
                    } catch (e: Exception) {
                        log.warn("홈 인기 음식 조회 실패 — 인기 섹션을 비우고 {}초 뒤 다시 조회한다", FAILURE_TTL.seconds, e)
                        Loaded(emptyList(), failed = true)
                    }

                override fun reload(key: Int, oldValue: Loaded): Loaded =
                    try {
                        fetch(key)
                    } catch (e: Exception) {
                        log.warn("홈 인기 음식 백그라운드 갱신 실패 — 이전 목록은 적재 후 {}시간까지 유지", TTL.toHours(), e)
                        throw e
                    }
            },
        )

    fun getPopularFoods(size: Int): List<PopularFood> = cache.get(size)!!.foods

    fun invalidateAll() = cache.invalidateAll()

    private fun fetch(size: Int): Loaded = Loaded(loader(size), failed = false)

    internal class Loaded(val foods: List<PopularFood>, val failed: Boolean)

    companion object {
        val TTL: Duration = Duration.ofHours(1)
        val REFRESH_AFTER: Duration = Duration.ofMinutes(30)
        val FAILURE_TTL: Duration = Duration.ofSeconds(30)
    }
}
