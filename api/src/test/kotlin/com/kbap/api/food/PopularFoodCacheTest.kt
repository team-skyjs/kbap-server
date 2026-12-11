package com.kbap.api.food

import com.github.benmanes.caffeine.cache.Ticker
import com.kbap.common.domain.food.model.PopularFood
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private fun cacheOf(ticker: Ticker, executor: Executor = ForkJoinPool.commonPool(), loader: (Int) -> List<Long>) =
    PopularFoodCache(ticker, executor) { size ->
        loader(size).map { PopularFood(it, emptyMap(), null, false, 0, null, emptyList()) }
    }

private fun PopularFoodCache.ids(size: Int): List<Long> = getPopularFoods(size).map { it.foodId }

class PopularFoodCacheTest : BehaviorSpec({

    class DeferredExecutor : Executor {
        private val pending = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { pending += command }
        fun runAll() { while (pending.isNotEmpty()) pending.removeFirst().run() }
    }

    class FakeTicker : Ticker {
        private val nanos = AtomicLong()
        override fun read(): Long = nanos.get()
        fun advance(duration: Duration) {
            nanos.addAndGet(duration.toNanos())
        }
    }

    given("인기 음식 id 캐시") {
        `when`("같은 크기로 두 번 조회하면") {
            val calls = AtomicInteger()
            val cache = cacheOf(FakeTicker()) { size -> calls.incrementAndGet(); (1L..size).toList() }

            val first = cache.ids(3)
            val second = cache.ids(3)

            then("로더는 1회만 호출되고 두 결과가 같다") {
                calls.get() shouldBe 1
                first shouldBe second
                first shouldBe listOf(1L, 2L, 3L)
            }
        }

        `when`("적재 후 1시간 만에 다시 조회하면") {
            val ticker = FakeTicker()
            val calls = AtomicInteger()
            val cache = cacheOf(ticker) { listOf(calls.incrementAndGet().toLong()) }

            val before = cache.ids(10)
            ticker.advance(Duration.ofHours(1))
            val after = cache.ids(10)

            then("로더를 다시 호출해 새 목록을 돌려준다") {
                calls.get() shouldBe 2
                before shouldBe listOf(1L)
                after shouldBe listOf(2L)
            }
        }

        `when`("빈 캐시에서 로더가 예외를 던지면") {
            val ticker = FakeTicker()
            val calls = AtomicInteger()
            val cache = cacheOf(ticker) {
                if (calls.incrementAndGet() == 1) throw IllegalStateException("집계 실패")
                listOf(7L)
            }

            then("빈 목록을 돌려주고(홈 500 금지), 실패는 30초 동안 캐시돼 재집계 폭주를 막는다") {
                cache.ids(10) shouldBe emptyList()
                cache.ids(10) shouldBe emptyList()
                calls.get() shouldBe 1

                ticker.advance(PopularFoodCache.FAILURE_TTL.plusSeconds(1))

                cache.ids(10) shouldBe listOf(7L)
                calls.get() shouldBe 2
            }
        }

        `when`("적재 후 30분이 지나 다시 조회하면") {
            val ticker = FakeTicker()
            val background = DeferredExecutor()
            val calls = AtomicInteger()
            val cache = cacheOf(ticker, background) { listOf(calls.incrementAndGet().toLong()) }

            val fresh = cache.ids(10)
            ticker.advance(Duration.ofMinutes(30).minusNanos(1))
            cache.ids(10)
            background.runAll()
            ticker.advance(Duration.ofNanos(2))
            val staleWhileRefreshing = cache.ids(10)
            val callsBeforeBackground = calls.get()
            background.runAll()
            val callsAfterBackground = calls.get()
            val refreshed = cache.ids(10)

            then("이전 목록을 즉시 돌려주고(호출 스레드는 집계하지 않음) 백그라운드가 1회 갱신해 다음 조회부터 새 목록이다") {
                fresh shouldBe listOf(1L)
                staleWhileRefreshing shouldBe listOf(1L)
                callsBeforeBackground shouldBe 1
                callsAfterBackground shouldBe 2
                refreshed shouldBe listOf(2L)
                calls.get() shouldBe 2
            }
        }

        `when`("백그라운드 갱신에서 로더가 예외를 던지면") {
            val ticker = FakeTicker()
            val background = DeferredExecutor()
            val calls = AtomicInteger()
            val cache = cacheOf(ticker, background) {
                if (calls.incrementAndGet() == 2) throw IllegalStateException("집계 실패")
                listOf(calls.get().toLong())
            }

            cache.ids(10)
            ticker.advance(Duration.ofMinutes(31))
            cache.ids(10)
            background.runAll()
            val callsAfterFailedRefresh = calls.get()
            background.runAll()
            val callsAfterIdleBackground = calls.get()
            val afterFailedRefresh = cache.ids(10)
            ticker.advance(Duration.ofMinutes(29))
            val afterOriginalTtl = cache.ids(10)

            then("갱신 실패 직후에는 이전 목록을 반환하고, 원래 적재 시각에서 1시간이 되면 다시 집계한다") {
                callsAfterFailedRefresh shouldBe 2
                callsAfterIdleBackground shouldBe 2
                afterFailedRefresh shouldBe listOf(1L)
                afterOriginalTtl shouldBe listOf(3L)
                calls.get() shouldBe 3
            }
        }

        `when`("로더가 빈 목록을 돌려주면") {
            val calls = AtomicInteger()
            val cache = cacheOf(FakeTicker()) { calls.incrementAndGet(); emptyList() }

            cache.ids(10)
            val second = cache.ids(10)

            then("빈 목록이 캐시돼 두 번째 조회는 로더를 부르지 않는다") {
                second shouldBe emptyList()
                calls.get() shouldBe 1
            }
        }
    }

    given("빈 캐시에 동시 요청") {
        `when`("50개 스레드가 동시에 조회하면") {
            val calls = AtomicInteger()
            val cache = cacheOf(FakeTicker()) {
                Thread.sleep(200)
                calls.incrementAndGet()
                listOf(1L, 2L)
            }
            val start = CountDownLatch(1)

            val results = Executors.newVirtualThreadPerTaskExecutor().use { executor ->
                val futures = (1..50).map {
                    executor.submit<List<Long>> {
                        start.await()
                        cache.ids(10)
                    }
                }
                start.countDown()
                futures.map { it.get() }
            }

            then("로더는 1회만 호출되고 모든 결과가 같다") {
                calls.get() shouldBe 1
                results.toSet().size shouldBe 1
            }
        }
    }
})
