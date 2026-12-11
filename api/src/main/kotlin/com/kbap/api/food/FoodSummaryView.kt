package com.kbap.api.food

import com.kbap.common.domain.food.model.Food
import com.kbap.common.port.ranking.message.PopularFood
import com.kbap.common.domain.LanguageCode
import com.kbap.common.domain.food.model.RiskLevel
import java.time.Instant
import java.time.ZoneId

data class FoodSummaryView(
    val foodId: Long,
    val name: String,
    val koreanName: String?,
    val imageRef: String?,
    val spiciness: Int,
    val overallRiskStatus: RiskLevel,
    val publishedAt: Instant?,
) {
    companion object {
        fun from(food: Food, lang: LanguageCode, userAvoidedCodes: Set<String>, imageUrl: String?): FoodSummaryView {
            val localizedName = food.displayName(lang)
            return FoodSummaryView(
                foodId = food.id,
                name = localizedName,
                koreanName = food.displayName(LanguageCode.KO).takeIf { it != localizedName },
                imageRef = imageUrl,
                spiciness = food.spiciness,
                overallRiskStatus = food.overallRisk(userAvoidedCodes),
                publishedAt = food.effectivePublishedAt()?.atZone(ZoneId.systemDefault())?.toInstant(),
            )
        }

        fun from(food: PopularFood, lang: LanguageCode, userAvoidedCodes: Set<String>, imageUrl: String?): FoodSummaryView {
            val localizedName = food.name(lang)
            return FoodSummaryView(
                foodId = food.foodId,
                name = localizedName,
                koreanName = food.name(LanguageCode.KO).takeIf { it != localizedName },
                imageRef = imageUrl,
                spiciness = food.spiciness,
                overallRiskStatus = food.overallRisk(userAvoidedCodes),
                publishedAt = food.publishedAt?.atZone(ZoneId.systemDefault())?.toInstant(),
            )
        }
    }
}
