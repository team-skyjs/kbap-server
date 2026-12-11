package com.kbap.common.domain.food

import com.kbap.common.domain.DailyCount
import com.kbap.common.domain.food.dto.DeletedFoodName
import com.kbap.common.domain.food.dto.FoodListingName
import com.kbap.common.domain.food.dto.FoodSearchName
import com.kbap.common.domain.food.dto.FoodStatusCount
import com.kbap.common.domain.food.dto.HumanReviewCount
import com.kbap.common.domain.food.model.Food
import com.kbap.common.domain.food.model.FoodContentStatus
import com.kbap.common.domain.food.model.PopularFood
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

interface FoodJpaRepository : JpaRepository<Food, Long>, FoodRepositoryCustom {
    @Query(
        """
        select new com.kbap.common.domain.food.dto.FoodListingName(f.id, f.koreanName, f.displayName, f.nameTranslations, f.updatedAt, f.reviewCount)
        from Food f
        where f.contentStatus = com.kbap.common.domain.food.model.FoodContentStatus.READY
        order by f.id
        """,
    )
    fun findListingNames(): List<FoodListingName>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from Food f where f.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long): Food?

    @Query("select f.id from Food f where f.contentStatus = :contentStatus order by f.id")
    fun findIdsByContentStatus(@Param("contentStatus") contentStatus: FoodContentStatus): List<Long>

    @Query(
        value = "SELECT * FROM food WHERE status = 'DELETED' ORDER BY updated_at DESC, id DESC",
        countQuery = "SELECT count(*) FROM food WHERE status = 'DELETED'",
        nativeQuery = true,
    )
    fun findDeletedPage(pageable: Pageable): Page<Food>

    @Query(value = "SELECT * FROM food WHERE id = :id AND status = 'DELETED'", nativeQuery = true)
    fun findDeletedById(@Param("id") id: Long): Food?

    @Query(value = "SELECT * FROM food WHERE id = :id", nativeQuery = true)
    fun findAnyById(@Param("id") id: Long): Food?

    @Query(value = "SELECT * FROM food WHERE id = :id FOR UPDATE", nativeQuery = true)
    fun findAnyByIdForUpdate(@Param("id") id: Long): Food?

    @Query(
        value = """
            SELECT * FROM food
            WHERE status = :entityStatus
              AND (:contentStatus IS NULL OR content_status = :contentStatus)
              AND (:failureKind IS NULL OR content_failure_kind = :failureKind)
              AND (:keyword IS NULL OR display_name LIKE CONCAT('%', :keyword, '%') ESCAPE '\\')
              AND (:ingredientCode IS NULL OR id IN (
                    SELECT fi.food_id FROM food_ingredient fi
                    JOIN ingredients i ON i.id = fi.ingredient_id
                    WHERE i.code = :ingredientCode))
              AND (:categoryCode IS NULL OR id IN (
                    SELECT fi.food_id FROM food_ingredient fi
                    JOIN ingredients i ON i.id = fi.ingredient_id
                    JOIN ingredient_category c ON c.id = i.category_id
                    WHERE c.code = :categoryCode))
            ORDER BY id DESC
        """,
        countQuery = """
            SELECT count(*) FROM food
            WHERE status = :entityStatus
              AND (:contentStatus IS NULL OR content_status = :contentStatus)
              AND (:failureKind IS NULL OR content_failure_kind = :failureKind)
              AND (:keyword IS NULL OR display_name LIKE CONCAT('%', :keyword, '%') ESCAPE '\\')
              AND (:ingredientCode IS NULL OR id IN (
                    SELECT fi.food_id FROM food_ingredient fi
                    JOIN ingredients i ON i.id = fi.ingredient_id
                    WHERE i.code = :ingredientCode))
              AND (:categoryCode IS NULL OR id IN (
                    SELECT fi.food_id FROM food_ingredient fi
                    JOIN ingredients i ON i.id = fi.ingredient_id
                    JOIN ingredient_category c ON c.id = i.category_id
                    WHERE c.code = :categoryCode))
        """,
        nativeQuery = true,
    )
    fun searchAdminFoodPage(
        @Param("entityStatus") entityStatus: String,
        @Param("contentStatus") contentStatus: String?,
        @Param("failureKind") failureKind: String?,
        @Param("keyword") keyword: String?,
        @Param("ingredientCode") ingredientCode: String?,
        @Param("categoryCode") categoryCode: String?,
        pageable: Pageable,
    ): Page<Food>

    @Query(
        """
        select new com.kbap.common.domain.food.dto.FoodStatusCount(f.contentStatus, count(f))
        from Food f
        group by f.contentStatus
        """,
    )
    fun countGroupByContentStatus(): List<FoodStatusCount>

    @Query(
        """
        select new com.kbap.common.domain.DailyCount(cast(f.createdAt as LocalDate), count(f))
        from Food f
        where f.createdAt >= :from
        group by cast(f.createdAt as LocalDate)
        """,
    )
    fun countDailyCreatedSince(@Param("from") from: LocalDateTime): List<DailyCount>

    fun findByContentStatusOrderByIdAsc(contentStatus: FoodContentStatus, pageable: Pageable): List<Food>

    @Query(
        """
        select f.id
        from Food f
        where f.contentStatus = com.kbap.common.domain.food.model.FoodContentStatus.READY
          and not exists (
            select 1
            from FoodVectorOutbox o
            where o.foodId = f.id
              and o.operation = com.kbap.common.domain.food.model.FoodVectorOutboxOperation.UPSERT
          )
        order by f.id asc
        """,
    )
    fun findReadyIdsWithoutVectorUpsertOutbox(pageable: Pageable): List<Long>

    @Query(
        "select f.id from Food f where f.id > :afterFoodId " +
            "and f.contentStatus = com.kbap.common.domain.food.model.FoodContentStatus.READY order by f.id asc",
    )
    fun findReadyIdsAfter(@Param("afterFoodId") afterFoodId: Long, pageable: Pageable): List<Long>

    @Query(
        "select count(f) from Food f where f.id > :afterFoodId " +
            "and f.contentStatus = com.kbap.common.domain.food.model.FoodContentStatus.READY",
    )
    fun countReadyAfter(@Param("afterFoodId") afterFoodId: Long): Long

    @Query(
        """
        select count(f)
        from Food f
        where f.contentStatus = com.kbap.common.domain.food.model.FoodContentStatus.READY
          and not exists (
            select 1
            from FoodVectorOutbox o
            where o.foodId = f.id
              and o.operation = com.kbap.common.domain.food.model.FoodVectorOutboxOperation.UPSERT
          )
        """,
    )
    fun countReadyWithoutVectorUpsertOutbox(): Long

    fun findByKoreanNameIn(koreanNames: Set<String>): List<Food>

    @Query(value = "SELECT id FROM food WHERE korean_name = :koreanName AND status = 'ACTIVE' FOR UPDATE", nativeQuery = true)
    fun findIdByKoreanNameForUpdate(@Param("koreanName") koreanName: String): Long?

    @Query(
        value = "SELECT deleted_original_korean_name AS originalKoreanName, MAX(id) AS foodId FROM food " +
            "WHERE status = 'DELETED' AND deleted_original_korean_name IN (:koreanNames) GROUP BY deleted_original_korean_name",
        nativeQuery = true,
    )
    fun findLatestDeletedIdsByOriginalKoreanNames(@Param("koreanNames") koreanNames: Collection<String>): List<DeletedFoodName>

    fun findByDisplayNameContaining(displayName: String, pageable: Pageable): Page<Food>

    fun findByContentStatus(contentStatus: FoodContentStatus, pageable: Pageable): Page<Food>

    fun findByDisplayNameContainingAndContentStatus(
        displayName: String,
        contentStatus: FoodContentStatus,
        pageable: Pageable,
    ): Page<Food>

    fun findByDisplayNameContainingOrderByIdAsc(displayName: String): List<Food>

    fun findByContentStatusAndDisplayNameContainingOrderByIdAsc(
        contentStatus: FoodContentStatus,
        displayName: String,
    ): List<Food>

    fun countByDisplayNameContaining(displayName: String): Long

    fun countByContentStatus(contentStatus: FoodContentStatus): Long

    fun countByDisplayNameContainingAndContentStatus(displayName: String, contentStatus: FoodContentStatus): Long

    @Query("select f from Food f where $IMAGE_CANDIDATE order by f.id asc")
    fun findImageCandidates(): List<Food>

    @Query("select count(f) from Food f where $IMAGE_CANDIDATE")
    fun countImageCandidates(): Long

    @Query("select count(f) from Food f where $IMAGE_CANDIDATE and $FAILED_REGENERATION")
    fun countStrandedImageRegenerations(): Long

    @Query(
        """
        select f from Food f
        where f.id in :ids
          and f.contentStatus = com.kbap.common.domain.food.model.FoodContentStatus.PENDING_IMAGE
          and not exists (
            select 1 from ImageBatchItem i
            where i.foodId = f.id and i.itemStatus = com.kbap.common.domain.food.model.ImageBatchItemStatus.PENDING
          )
        order by f.id asc
        """,
    )
    fun findImageCandidatesByIdIn(@Param("ids") ids: List<Long>): List<Food>

    @Query(
        """
        select f.id from Food f
        where (:cursor is null or f.id < :cursor)
          and f.contentStatus = 'READY'
        order by f.id desc
        """,
    )
    fun findFoodPageIds(@Param("cursor") cursor: Long?, pageable: Pageable): List<Long>

    fun findByIdIn(ids: List<Long>): List<Food>

    @Query(
        nativeQuery = true,
        value = """
        SELECT * FROM food
        WHERE human_reviewed_at IS NOT NULL
          AND (:adminId IS NULL OR human_reviewed_by = :adminId)
          AND (:cursorAt IS NULL OR human_reviewed_at < :cursorAt
               OR (human_reviewed_at = :cursorAt AND id < :cursorId))
        ORDER BY human_reviewed_at DESC, id DESC
        LIMIT :size
        """,
    )
    fun findHumanReviewedPage(
        @Param("adminId") adminId: Long?,
        @Param("cursorAt") cursorAt: LocalDateTime?,
        @Param("cursorId") cursorId: Long?,
        @Param("size") size: Int,
    ): List<Food>

    @Query(
        nativeQuery = true,
        value = """
        SELECT human_reviewed_by AS adminId, COUNT(*) AS count FROM food
        WHERE human_reviewed_by IS NOT NULL
        GROUP BY human_reviewed_by
        """,
    )
    fun countHumanReviewsByAdmin(): List<HumanReviewCount>

    @Query(
        """
        select new com.kbap.common.domain.food.dto.FoodSearchName(f.id, f.koreanName, f.displayName, f.nameTranslations)
        from Food f
        where f.contentStatus = com.kbap.common.domain.food.model.FoodContentStatus.READY
        """,
    )
    fun findSearchableNames(): List<FoodSearchName>

    @Query(
        """
        select new com.kbap.common.domain.food.dto.FoodSearchName(f.id, f.koreanName, f.displayName, f.nameTranslations)
        from Food f
        where f.contentStatus = com.kbap.common.domain.food.model.FoodContentStatus.READY and f.id in :ids
        """,
    )
    fun findSearchableNamesByIds(@Param("ids") ids: Collection<Long>): List<FoodSearchName>

    @Query(
        nativeQuery = true,
        value = """
        select f.* from food f
        join (
            select v.food_id, count(*) as view_count
            from food_view_log v
            where v.created_at >= :since
            group by v.food_id
        ) x on x.food_id = f.id
        where f.status = 'ACTIVE'
          and f.content_status = 'READY'
        order by x.view_count desc, f.id desc
        limit :size
        """,
    )
    fun findPopular(@Param("since") since: LocalDateTime, @Param("size") size: Int): List<Food>

    fun findPopularFoods(now: LocalDateTime, size: Int): List<PopularFood> =
        findPopular(now.minusDays(POPULAR_WINDOW_DAYS), size).map { PopularFood.from(it) }

    @Query(
        nativeQuery = true,
        value = """
        select f.* from food f
        where f.status = 'ACTIVE'
          and f.content_status = 'READY'
          and f.review_count > 0
        order by f.review_count desc, f.id desc
        limit :size
        """,
    )
    fun findMostReviewed(@Param("size") size: Int): List<Food>

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Food f set f.reviewCount = f.reviewCount + 1 where f.id = :foodId")
    fun increaseReviewCount(@Param("foodId") foodId: Long): Int

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Food f set f.reviewCount = f.reviewCount - 1 where f.id = :foodId and f.reviewCount > 0")
    fun decreaseReviewCount(@Param("foodId") foodId: Long): Int

    companion object {
        const val POPULAR_WINDOW_DAYS = 3L

        const val IMAGE_CANDIDATE =
            "f.contentStatus = com.kbap.common.domain.food.model.FoodContentStatus.PENDING_IMAGE " +
                "and not exists (select 1 from ImageBatchItem i where i.foodId = f.id " +
                "and i.itemStatus = com.kbap.common.domain.food.model.ImageBatchItemStatus.PENDING)"

        const val FAILED_REGENERATION =
            "f.contentStatus = com.kbap.common.domain.food.model.FoodContentStatus.PENDING_IMAGE " +
                "and f.imageRef is not null and trim(f.imageRef) <> ''"
    }
}
