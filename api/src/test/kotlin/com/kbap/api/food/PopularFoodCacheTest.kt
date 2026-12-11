package com.kbap.api.food

import com.kbap.common.domain.food.model.PopularFood
import com.kbap.common.port.ranking.PopularFoodRanking
import com.kbap.common.port.ranking.PopularFoodRankingStore
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe

private fun ranking(version: Long, vararg ids: Long) =
    PopularFoodRanking(version, ids.map { PopularFood(it, emptyMap(), null, false, 0, null, emptyList()) })

private class FakeStore(var stored: PopularFoodRanking? = null, var failure: RuntimeException? = null) : PopularFoodRankingStore {
    var gets = 0
    override fun publish(ranking: PopularFoodRanking) = Unit
    override fun get(): PopularFoodRanking? {
        gets++
        failure?.let { throw it }
        return stored
    }
}

private fun PopularFoodCache.ids(size: Int = 10) = getPopularFoods(size).map { it.foodId }

class PopularFoodCacheTest : BehaviorSpec({

    given("비어 있는 인기 음식 캐시") {
        `when`("두 번 조회하면") {
            val store = FakeStore(ranking(1, 1, 2, 3))
            val cache = PopularFoodCache(store) { 0 }

            then("Redis 는 처음 한 번만 조회하고, 요청 크기만큼 돌려준다") {
                cache.ids(2) shouldBe listOf(1L, 2L)
                cache.ids() shouldBe listOf(1L, 2L, 3L)
                store.gets shouldBe 1
            }
        }

        `when`("Redis 에 순위가 없거나 조회가 실패하면") {
            var now = 0L
            val store = FakeStore(failure = IllegalStateException("Redis 장애"))
            val cache = PopularFoodCache(store) { now }

            then("빈 목록을 돌려주고 30초 동안은 다시 조회하지 않는다") {
                cache.ids() shouldBe emptyList()
                cache.ids() shouldBe emptyList()
                store.gets shouldBe 1

                store.failure = null
                store.stored = ranking(1, 7)
                now += PopularFoodCache.MISS_RETRY_BACKOFF.toNanos()

                cache.ids() shouldBe listOf(7L)
                store.gets shouldBe 2
            }
        }
    }

    given("순위가 채워진 캐시") {
        `when`("더 높은 버전이 들어오면") {
            val cache = PopularFoodCache(FakeStore(ranking(1, 1))) { 0 }
            cache.ids()
            cache.refresh(ranking(2, 9))

            then("새 순위로 교체한다") {
                cache.ids() shouldBe listOf(9L)
            }
        }

        `when`("늦게 끝난 조회가 같거나 낮은 버전을 넣으면") {
            val cache = PopularFoodCache(FakeStore(ranking(2, 9))) { 0 }
            cache.ids()
            cache.refresh(ranking(1, 1))
            cache.refresh(ranking(2, 5))

            then("기존 순위를 유지한다") {
                cache.ids() shouldBe listOf(9L)
            }
        }

        `when`("Redis 장애 중 주기 확인이 돌면") {
            val store = FakeStore(ranking(1, 1))
            val cache = PopularFoodCache(store) { 0 }
            cache.ids()
            store.failure = IllegalStateException("Redis 장애")
            cache.recheck()

            then("마지막 순위로 계속 응답한다") {
                cache.ids() shouldBe listOf(1L)
            }
        }
    }
})
