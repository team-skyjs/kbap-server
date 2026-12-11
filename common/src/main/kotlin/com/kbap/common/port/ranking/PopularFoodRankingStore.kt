package com.kbap.common.port.ranking

import com.kbap.common.domain.food.model.PopularFood

data class PopularFoodRanking(val version: Long, val foods: List<PopularFood>) {
    companion object {
        const val SIZE = 10
    }
}

interface PopularFoodRankingStore {
    fun save(ranking: PopularFoodRanking)

    fun get(): PopularFoodRanking?
}
