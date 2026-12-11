package com.kbap.common.port.ranking

import com.kbap.common.domain.food.model.PopularFood

interface PopularFoodRankingStore {
    fun save(foods: List<PopularFood>)

    fun get(): List<PopularFood>?
}
