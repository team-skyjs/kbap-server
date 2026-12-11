package com.kbap.common.port.ranking

data class PopularFoodRanking(val version: Long, val ids: List<Long>) {
    companion object {
        const val SIZE = 10
    }
}

interface PopularFoodRankingStore {
    fun save(ranking: PopularFoodRanking)

    fun get(): PopularFoodRanking?
}
