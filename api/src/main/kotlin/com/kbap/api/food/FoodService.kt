package com.kbap.api.food

import com.kbap.common.domain.food.FoodContentOutboxJpaRepository
import com.kbap.common.domain.food.FoodImageJpaRepository
import com.kbap.common.domain.food.FoodJpaRepository
import com.kbap.common.domain.food.FoodMarketingPopularJpaRepository
import com.kbap.common.domain.food.model.Food
import com.kbap.common.domain.food.model.FoodImage
import com.kbap.common.domain.food.model.RiskLevel
import com.kbap.common.domain.food.model.FoodContentOutbox
import com.kbap.common.domain.food.model.FoodContentOutboxStatus
import com.kbap.common.core.error.ErrorCode
import com.kbap.common.core.error.BusinessException
import com.kbap.common.util.ImageUrls
import com.kbap.common.domain.LanguageCode
import com.kbap.common.domain.ingredient.model.IngredientCode
import com.kbap.common.domain.ingredient.IngredientJpaRepository
import com.kbap.common.domain.scan.ScanHistoryJpaRepository
import com.kbap.api.member.MemberService
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.ZoneId

@Service
class FoodService(
    private val foodRepository: FoodJpaRepository,
    private val foodMarketingPopularRepository: FoodMarketingPopularJpaRepository,
    private val foodImageRepository: FoodImageJpaRepository,
    private val outboxRepository: FoodContentOutboxJpaRepository,
    private val ingredientRepository: IngredientJpaRepository,
    private val scanHistoryRepository: ScanHistoryJpaRepository,
    private val memberService: MemberService,
    private val eventPublisher: ApplicationEventPublisher,
    private val popularFoodCache: PopularFoodCache,
    private val alcoholImage: AlcoholImage,
    @Value("\${kbap.storage.public-base-url:}") private val imagePublicBaseUrl: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    fun getFoodPage(input: BrowseFoodsInput): FoodPage {
        val risks = input.risks
        if (risks == null) {
            return foodPage(getFoods(input.cursor, PAGE_SIZE + 1), input.lang, input.memberId)
        }
        val filtered = collectRiskFiltered(input.cursor, avoidedCodeNames(input.memberId), risks) { cursor, size ->
            getFoods(cursor, size).map { RiskCandidate(it.id, it) }
        }
        return FoodPage(
            items = summaryViews(filtered.foods, input.lang, input.memberId),
            nextCursor = filtered.nextCursor,
            hasNext = filtered.hasNext,
        )
    }

    internal fun collectRiskFiltered(
        startCursor: Long?,
        avoidedCodes: Set<String>,
        risks: Set<RiskLevel>,
        fetchBatch: (cursor: Long?, size: Int) -> List<RiskCandidate>,
    ): RiskFilteredPage {
        if (avoidedCodes.isEmpty() && risks.none { it == RiskLevel.SAFE || it == RiskLevel.UNKNOWN }) {
            return RiskFilteredPage(emptyList(), hasNext = false, nextCursor = null)
        }
        val kept = ArrayList<Food>(PAGE_SIZE + 1)
        var lastKeptCursor: Long? = null
        var scanCursor = startCursor
        var batches = 0
        var overflow = false
        var exhausted = false
        while (kept.size <= PAGE_SIZE && batches < RISK_FILTER_MAX_BATCHES) {
            val batch = fetchBatch(scanCursor, RISK_FILTER_BATCH_SIZE)
            batches++
            if (batch.isEmpty()) {
                exhausted = true
                break
            }
            for (candidate in batch) {
                val food = candidate.food ?: continue
                if (food.overallRisk(avoidedCodes) !in risks) continue
                if (kept.size == PAGE_SIZE) {
                    overflow = true
                    break
                }
                kept.add(food)
                lastKeptCursor = candidate.cursorKey
            }
            scanCursor = batch.last().cursorKey
            if (overflow) break
            if (batch.size < RISK_FILTER_BATCH_SIZE) {
                exhausted = true
                break
            }
        }
        return when {
            overflow -> RiskFilteredPage(kept, hasNext = true, nextCursor = lastKeptCursor)
            exhausted -> RiskFilteredPage(kept, hasNext = false, nextCursor = null)
            else -> RiskFilteredPage(kept, hasNext = true, nextCursor = scanCursor)
        }
    }

    @Transactional(readOnly = true)
    fun searchFoodPage(input: SearchFoodsInput): FoodSearchPage =
        if (input.scope == FoodSearchScope.SCANNED) {
            val rows = getScannedFoods(requireNotNull(input.memberId), input.keyword)
            FoodSearchPage(items = summaryViews(rows, input.lang, input.memberId), nextCursor = null, hasNext = false)
        } else {
            val ranked = FoodSearchRanker.rank(input.keyword, foodRepository.findSearchableNames()) { ids ->
                scanHistoryRepository.countByFoodIds(ids).associate { it.foodId to it.count }
            }
            val remaining = FoodSearchRanker.after(ranked, input.cursor)
            val page = remaining.take(PAGE_SIZE)
            FoodSearchPage(
                items = summaryViews(loadInGivenOrder(page.map { it.id }), input.lang, input.memberId),
                nextCursor = page.lastOrNull()?.cursor().takeIf { remaining.size > PAGE_SIZE },
                hasNext = remaining.size > PAGE_SIZE,
            )
        }

    @Transactional(readOnly = true)
    internal fun getFoods(cursor: Long?, size: Int): List<Food> =
        loadDescending(foodRepository.findFoodPageIds(cursor, PageRequest.of(0, size)))

    private fun getScannedFoods(memberId: Long, keyword: String): List<Food> {
        val scannedIds = scanHistoryRepository.findScannedFoodIdsByRecency(memberId)
        if (scannedIds.isEmpty()) return emptyList()
        val matched = FoodSearchRanker.matchingIds(keyword, foodRepository.findSearchableNamesByIds(scannedIds))
        return loadInGivenOrder(scannedIds.filter { it in matched })
    }

    @Transactional(readOnly = true)
    fun getScannedFoodPage(memberId: Long, lang: LanguageCode, cursor: Long?): FoodPage {
        val cursorLastScannedAt = cursor?.let {
            scanHistoryRepository.findLastScannedAt(memberId, it)
                ?: throw BusinessException(ErrorCode.INVALID_CURSOR)
        }
        val ids = scanHistoryRepository.findScannedFoodPageIds(memberId, cursorLastScannedAt, cursor, PAGE_SIZE + 1)
        return foodPage(loadInGivenOrder(ids), lang, memberId)
    }

    private fun loadInGivenOrder(ids: List<Long>): List<Food> {
        if (ids.isEmpty()) return emptyList()
        val foodsById = foodRepository.findByIdIn(ids).associateBy { it.id }
        return ids.mapNotNull { foodsById[it] }
    }

    @Transactional(readOnly = true)
    fun getDetail(input: GetFoodDetailInput): GetFoodDetailResult {
        val lang = input.lang
        val food = getReadyFood(input.foodId)

        val allIngredients = food.ingredientsByProbability()
        val codes = allIngredients.map { IngredientCode.valueOf(it.code) }.toSet()
        val catalog = (if (codes.isEmpty()) emptyList() else ingredientRepository.findByCodeIn(codes)).associateBy { it.code }

        val avoidance = memberService.getAvoidance(input.memberId)
        val userAvoidedCodes = avoidance.codeNames
        val foodName = food.displayName(lang)
        eventPublisher.publishEvent(FoodViewed(food.id, input.memberId))

        return GetFoodDetailResult(
            name = foodName,
            koreanName = food.displayName(LanguageCode.KO).takeIf { it != foodName },
            imageRef = resolveImageUrl(food),
            description = food.description(lang),
            spiciness = food.spiciness,
            overallRiskStatus = if (input.memberId == null) null else food.overallRisk(userAvoidedCodes),
            reviewEligible = true,
            images = galleryImages(food),
            publishedAt = food.effectivePublishedAt()?.atZone(ZoneId.systemDefault())?.toInstant(),
            ingredients = allIngredients.map { ingredient ->
                GetFoodDetailResult.IngredientView(
                    code = ingredient.code,
                    name = catalog.getValue(IngredientCode.valueOf(ingredient.code)).displayName(lang),
                    inclusionPercent = ingredient.inclusionPercent,
                )
            },
            avoidedIngredients = if (input.memberId == null) {
                null
            } else {
                allIngredients
                    .filter { it.code in userAvoidedCodes }
                    .map {
                        GetFoodDetailResult.AvoidedIngredientView(
                            code = it.code,
                            riskStatus = it.riskLevel(),
                            matchedBy = avoidance.matchedBy(it.code),
                        )
                    }
            },
        )
    }

    @Transactional(readOnly = true)
    fun getReadyFood(id: Long): Food {
        val food = foodRepository.findByIdIn(listOf(id)).firstOrNull()
            ?: throw BusinessException(ErrorCode.FOOD_NOT_FOUND)
        if (!food.isReady()) throw BusinessException(ErrorCode.FOOD_NOT_PUBLIC)
        return food
    }

    @Transactional(readOnly = true)
    fun getPopularFoods(memberId: Long?, lang: LanguageCode, size: Int): List<FoodSummaryView> {
        val userAvoidedCodes = avoidedCodeNames(memberId)
        return popularFoodCache.getPopularFoods(size).map {
            val imageUrl = alcoholImage.urlFor(it) ?: ImageUrls.resolve(imagePublicBaseUrl, it.imageRef)
            FoodSummaryView.from(it, lang, userAvoidedCodes, imageUrl)
        }
    }

    @Transactional(readOnly = true)
    fun getFoodSummariesInOrder(memberId: Long?, lang: LanguageCode, ids: List<Long>): List<FoodSummaryView> =
        summaryViews(loadInGivenOrder(ids), lang, memberId)

    @Transactional(readOnly = true)
    fun getRandomMarketingPopularFoods(memberId: Long?, lang: LanguageCode, size: Int): List<FoodSummaryView> {
        val ids = foodMarketingPopularRepository.findAllFoodIds()
        if (ids.isEmpty()) return emptyList()
        val pool = foodRepository.findByIdIn(ids).filter { it.isReady() }
        return summaryViews(pool.shuffled().take(size), lang, memberId)
    }

    @Transactional(readOnly = true)
    fun getReadyFoodSummariesInOrder(memberId: Long?, lang: LanguageCode, ids: List<Long>): List<FoodSummaryView> =
        summaryViews(loadInGivenOrder(ids).filter { it.isReady() }, lang, memberId)

    @Transactional(readOnly = true)
    fun getRecentScannedFoods(memberId: Long, lang: LanguageCode, size: Int): List<RecentScannedFoodView> {
        val scans = scanHistoryRepository.findRecentScannedFoods(memberId, PageRequest.of(0, size))
        return summaryViews(scans.map { it.food }, lang, memberId).zip(scans) { summary, scan ->
            RecentScannedFoodView(summary, scan.scannedAt.atZone(ZoneId.systemDefault()).toInstant())
        }
    }

    @Transactional(readOnly = true)
    fun getMostReviewedFoods(memberId: Long?, lang: LanguageCode, size: Int): List<FoodSummaryView> =
        summaryViews(foodRepository.findMostReviewed(size), lang, memberId)

    @Transactional(readOnly = true)
    fun getReadyFoodsByIds(ids: List<Long>): List<Food> {
        if (ids.isEmpty()) return emptyList()
        return foodRepository.findByIdIn(ids)
            .sortedBy { it.id }
            .filter { it.isReady() }
    }

    @Transactional(readOnly = true)
    fun getFoodsByKoreanNames(names: Set<String>): Map<String, Food> {
        if (names.isEmpty()) return emptyMap()
        return foodRepository.findByKoreanNameIn(names).associateBy { it.koreanName }
    }

    @Transactional
    fun createIncomplete(displayNamesByMatchKey: Map<String, String>, requestContent: Boolean = true): Map<String, Food> {
        if (displayNamesByMatchKey.isEmpty()) return emptyMap()
        return upsertAndResolve(displayNamesByMatchKey, requestContent)
    }

    private fun upsertAndResolve(displayNamesByMatchKey: Map<String, String>, requestContent: Boolean): Map<String, Food> {
        foodRepository.upsertIncomplete(displayNamesByMatchKey.map { (matchKey, displayName) -> Food.failed(matchKey, displayName) })

        val matchKeys = displayNamesByMatchKey.keys
        val resolved = foodRepository.findByKoreanNameIn(matchKeys).associateBy { it.koreanName }
        val unresolved = matchKeys - resolved.keys
        if (unresolved.isNotEmpty()) {
            log.warn("미완성 음식 등록 누락 — 소프트 삭제된 동명 음식이 있습니다: {}", unresolved)
        }
        if (requestContent) enqueueContentRequests(resolved.values)
        return resolved
    }

    private fun enqueueContentRequests(foods: Collection<Food>) {
        if (foods.isEmpty()) return
        val alreadyPending = outboxRepository
            .findInFlightRequests(foods.map { it.id })
            .filter { it.outboxStatus == FoodContentOutboxStatus.PENDING }
            .map { it.foodId }
            .toSet()
        outboxRepository.saveAll(
            foods.filterNot { it.id in alreadyPending }.map { FoodContentOutbox.pending(it.id, it.displayName) },
        )
    }

    private fun avoidedCodeNames(memberId: Long?): Set<String> =
        memberService.getAvoidance(memberId).codeNames

    private fun foodPage(rows: List<Food>, lang: LanguageCode, memberId: Long?): FoodPage {
        val hasNext = rows.size > PAGE_SIZE
        val items = rows.take(PAGE_SIZE)
        val nextCursor = if (hasNext) items.last().id else null

        return FoodPage(
            items = summaryViews(items, lang, memberId),
            nextCursor = nextCursor,
            hasNext = hasNext,
        )
    }

    private fun summaryViews(rows: List<Food>, lang: LanguageCode, memberId: Long?): List<FoodSummaryView> {
        val userAvoidedCodes = avoidedCodeNames(memberId)
        return rows.map { FoodSummaryView.from(it, lang, userAvoidedCodes, resolveImageUrl(it)) }
    }

    private fun galleryImages(food: Food): List<String> =
        alcoholImage.urlFor(food)?.let { listOf(it) } ?: foodImageRepository.findByFoodIdOrderBySortOrderAscIdAsc(food.id)
            .sortedWith(compareByDescending<FoodImage> { it.isPrimary }.thenBy { it.sortOrder }.thenBy { it.id })
            .mapNotNull { ImageUrls.resolve(imagePublicBaseUrl, it.imageKey) }

    fun resolveImageUrl(food: Food): String? = alcoholImage.urlFor(food) ?: ImageUrls.resolve(imagePublicBaseUrl, food.imageRef)

    fun resolveImageKeyUrl(imageKey: String): String? = ImageUrls.resolve(imagePublicBaseUrl, imageKey)

    fun resolveImageUrlOrDefault(food: Food?): String =
        food?.let { resolveImageUrl(it) }
            ?: requireNotNull(ImageUrls.resolve(imagePublicBaseUrl, DEFAULT_FOOD_IMAGE_PATH))

    private fun loadDescending(ids: List<Long>): List<Food> {
        if (ids.isEmpty()) return emptyList()
        return foodRepository.findByIdIn(ids).sortedByDescending { it.id }
    }

    companion object {
        const val PAGE_SIZE = 20
        const val RISK_FILTER_BATCH_SIZE = 100
        const val RISK_FILTER_MAX_BATCHES = 5
        const val DEFAULT_FOOD_IMAGE_PATH = "images/webp/default_miss_food/food_not_found.png"
    }
}

data class RiskCandidate(val cursorKey: Long, val food: Food?)

data class RiskFilteredPage(val foods: List<Food>, val hasNext: Boolean, val nextCursor: Long?)
