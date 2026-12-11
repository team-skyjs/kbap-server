package com.kbap.api.food

import com.kbap.common.domain.food.model.PopularFood
import com.kbap.common.port.ranking.PopularFoodRanking
import com.kbap.common.port.ranking.PopularFoodRankingStore
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe

private fun food(id: Long) = PopularFood(id, emptyMap(), null, false, 0, null, emptyList())

private fun ranking(version: Long, vararg ids: Long) = PopularFoodRanking(version, ids.map(::food))

private class FakeStore(var stored: PopularFoodRanking? = null, var failure: RuntimeException? = null) : PopularFoodRankingStore {
    var gets = 0
    val broadcasts = mutableListOf<PopularFoodRanking>()
    override fun save(ranking: PopularFoodRanking) = Unit
    override fun broadcast(ranking: PopularFoodRanking) {
        broadcasts += ranking
    }
    override fun get(): PopularFoodRanking? {
        gets++
        failure?.let { throw it }
        return stored
    }
}

private fun PopularFoodCache.ids(size: Int = 10) = getPopularFoods(size).map { it.foodId }

class PopularFoodCacheTest : BehaviorSpec({

    given("비어 있는 인기 음식 캐시") {
        `when`("Redis 에 순위가 있으면") {
            val store = FakeStore(ranking(1, 1, 2, 3))
            var aggregations = 0
            val cache = PopularFoodCache(store) { aggregations++; emptyList() }

            then("Redis 값을 메모리에 담아 다른 인스턴스로 전파하고, 이후 조회는 메모리에서 요청 크기만큼 돌려준다") {
                cache.ids(2) shouldBe listOf(1L, 2L)
                cache.ids() shouldBe listOf(1L, 2L, 3L)
                store.gets shouldBe 1
                store.broadcasts shouldBe listOf(ranking(1, 1, 2, 3))
                aggregations shouldBe 0
            }
        }

        `when`("Redis 조회가 실패하면") {
            val store = FakeStore(failure = IllegalStateException("Redis 장애"))
            var aggregations = 0
            val cache = PopularFoodCache(store) { aggregations++; listOf(food(7)) }

            then("DB 집계 결과로 응답하고 메모리에 담아 다음 조회는 DB 를 다시 보지 않는다") {
                cache.ids() shouldBe listOf(7L)
                cache.ids() shouldBe listOf(7L)
                aggregations shouldBe 1
                store.broadcasts shouldBe emptyList()
            }
        }

        `when`("Redis 에 순위가 없으면") {
            val cache = PopularFoodCache(FakeStore()) { listOf(food(8)) }

            then("DB 집계 결과로 응답한다") {
                cache.ids() shouldBe listOf(8L)
            }
        }

        `when`("Redis 와 DB 가 모두 실패하면") {
            var aggregations = 0
            val cache = PopularFoodCache(FakeStore(failure = IllegalStateException("Redis 장애"))) {
                aggregations++
                throw IllegalStateException("DB 장애")
            }

            then("빈 목록을 돌려주고(홈 500 금지) 다음 요청에서 다시 시도한다") {
                cache.ids() shouldBe emptyList()
                cache.ids() shouldBe emptyList()
                aggregations shouldBe 2
            }
        }
    }

    given("순위가 채워진 캐시") {
        `when`("더 높은 버전이 들어오면") {
            val cache = PopularFoodCache(FakeStore(ranking(1, 1))) { emptyList() }
            cache.ids()
            cache.refresh(ranking(2, 9))

            then("새 순위로 교체한다") {
                cache.ids() shouldBe listOf(9L)
            }
        }

        `when`("같거나 낮은 버전이 들어오면") {
            val cache = PopularFoodCache(FakeStore(ranking(2, 9))) { emptyList() }
            cache.ids()
            cache.refresh(ranking(1, 1))
            cache.refresh(ranking(2, 5))

            then("기존 순위를 유지한다") {
                cache.ids() shouldBe listOf(9L)
            }
        }

        `when`("DB 집계로 채워진 뒤 배치 순위가 전파되면") {
            val cache = PopularFoodCache(FakeStore(failure = IllegalStateException("Redis 장애"))) { listOf(food(7)) }
            cache.ids()
            cache.refresh(ranking(1_700_000_000_000, 3))

            then("배치 순위로 교체한다") {
                cache.ids() shouldBe listOf(3L)
            }
        }
    }
})
