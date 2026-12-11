package com.kbap.common.port.ranking

import com.kbap.common.port.ranking.message.PopularFood

interface PopularFoodRankingStore {
    fun save(foods: List<PopularFood>)

    fun get(): List<PopularFood>?
}
