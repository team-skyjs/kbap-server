package com.kbap.api.notification

import com.kbap.api.review.ReviewLiked
import com.kbap.common.domain.LanguageCode
import com.kbap.common.domain.food.FoodJpaRepository
import com.kbap.common.domain.processedfood.ProcessedFoodProductJpaRepository
import com.kbap.common.domain.notification.PushRequest
import com.kbap.common.domain.notification.model.NotificationType
import com.kbap.common.port.push.PushHandler
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.event.EventListener
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component

@Component
class HelpfulPushListener(
    private val pushHandler: PushHandler,
    private val foodRepository: FoodJpaRepository,
    private val processedFoods: ProcessedFoodProductJpaRepository,
    private val eventPublisher: ApplicationEventPublisher,
) {
    @EventListener
    fun handle(event: ReviewLiked) {
        val food = event.foodId?.let { foodRepository.findByIdOrNull(it) }
        val productName = event.processedFoodId?.let { processedFoods.findByIdOrNull(it) }?.productName
        if (food == null && productName == null) return
        val argsByLang = LanguageCode.entries.associateWith { mapOf("food" to (food?.displayName(it) ?: productName!!)) }
        val prepared = pushHandler.prepare(
            PushRequest(
                NotificationType.HELPFUL,
                listOf(event.authorMemberId),
                argsByLang = argsByLang,
                data = mapOf("reviewId" to event.reviewId),
                dedupKey = "HELPFUL:${event.reviewId}:${event.likerMemberId}",
            ),
        )
        if (!prepared.isEmpty()) eventPublisher.publishEvent(PushDeliveryRequested(prepared))
    }
}
