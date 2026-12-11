package com.kbap.common.port.ranking.message

import com.kbap.common.domain.LanguageCode
import com.kbap.common.domain.food.model.Food
import com.kbap.common.domain.food.model.FoodIngredient
import com.kbap.common.domain.food.model.RiskLevel
import java.time.LocalDateTime

data class PopularFood(
    val foodId: Long,
    val names: Map<LanguageCode, String>,
    val imageRef: String?,
    val alcoholicDrink: Boolean,
    val spiciness: Int,
    val publishedAt: LocalDateTime?,
    val ingredients: List<FoodIngredient>?,
) {
    fun name(lang: LanguageCode): String = names.getValue(lang)

    fun overallRisk(avoidedCodes: Set<String>): RiskLevel = FoodIngredient.overallRisk(ingredients, avoidedCodes)

    companion object {
        const val RANKING_SIZE = 10

        fun from(food: Food): PopularFood =
            PopularFood(
                foodId = food.id,
                names = LanguageCode.entries.associateWith { food.displayName(it) },
                imageRef = food.imageRef,
                alcoholicDrink = food.isAlcoholicDrink(),
                spiciness = food.spiciness,
                publishedAt = food.effectivePublishedAt(),
                ingredients = food.ingredients,
            )
    }
}
