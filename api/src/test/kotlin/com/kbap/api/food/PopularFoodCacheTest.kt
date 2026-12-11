package com.kbap.api.food

import com.kbap.common.port.ranking.message.PopularFood
import com.kbap.common.port.ranking.PopularFoodRankingStore
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe

private fun foods(vararg ids: Long) = ids.map { PopularFood(it, emptyMap(), null, false, 0, null, emptyList()) }

private class FakeStore(var stored: List<PopularFood>? = null, var failure: RuntimeException? = null) : PopularFoodRankingStore {
    var gets = 0
    override fun save(foods: List<PopularFood>) = Unit
    override fun get(): List<PopularFood>? {
        gets++
        failure?.let { throw it }
        return stored
    }
}

private fun PopularFoodCache.ids(size: Int = 10) = getPopularFoods(size).map { it.foodId }

class PopularFoodCacheTest : BehaviorSpec({

    given("비어 있는 인기 음식 캐시") {
        `when`("Redis 에 순위가 있으면") {
            val store = FakeStore(foods(1, 2, 3))
            var aggregations = 0
            val cache = PopularFoodCache(store) { aggregations++; emptyList() }

            then("Redis 값을 메모리에 담고, 이후 조회는 메모리에서 요청 크기만큼 돌려준다") {
                cache.ids(2) shouldBe listOf(1L, 2L)
                cache.ids() shouldBe listOf(1L, 2L, 3L)
                store.gets shouldBe 1
                aggregations shouldBe 0
            }
        }

        `when`("Redis 조회가 실패하면") {
            var aggregations = 0
            val cache = PopularFoodCache(FakeStore(failure = IllegalStateException("Redis 장애"))) { aggregations++; foods(7) }

            then("DB 집계 결과로 응답하고 메모리에 담아 다음 조회는 DB 를 다시 보지 않는다") {
                cache.ids() shouldBe listOf(7L)
                cache.ids() shouldBe listOf(7L)
                aggregations shouldBe 1
            }
        }

        `when`("Redis 에 순위가 없으면") {
            val cache = PopularFoodCache(FakeStore()) { foods(8) }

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
        `when`("배치 순위 메시지가 들어오면") {
            val cache = PopularFoodCache(FakeStore(foods(1))) { emptyList() }
            cache.ids()
            cache.refresh(foods(9))

            then("새 순위로 덮어쓴다") {
                cache.ids() shouldBe listOf(9L)
            }
        }
    }

    given("미스 처리 중 배치 메시지가 먼저 들어온 캐시") {
        `when`("늦게 끝난 Redis 조회가 옛 순위를 가져오면") {
            lateinit var cache: PopularFoodCache
            val store = object : PopularFoodRankingStore {
                override fun save(foods: List<PopularFood>) = Unit
                override fun get(): List<PopularFood> {
                    cache.refresh(foods(9))
                    return foods(1)
                }
            }
            cache = PopularFoodCache(store) { emptyList() }

            then("메시지로 받은 순위를 유지한다") {
                cache.ids() shouldBe listOf(9L)
            }
        }
    }
})
