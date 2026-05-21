package app.ai

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.OffsetDateTime
import java.util.UUID

interface AIInteractionRepository : JpaRepository<AIInteractionEntity, UUID> {

    /**
     * Fetch the latest still-valid cached interaction for the given key.
     * Returns null when no cached row or it has expired.
     */
    @Query(
        """
        SELECT a FROM AIInteractionEntity a
        WHERE a.cacheKey = :cacheKey
          AND a.status = 'SUCCEEDED'
          AND a.cachedUntil IS NOT NULL
          AND a.cachedUntil > :now
        ORDER BY a.createdAt DESC
        LIMIT 1
        """
    )
    fun findCached(@Param("cacheKey") cacheKey: String, @Param("now") now: OffsetDateTime): AIInteractionEntity?

    /** Sum of cost cents for a user since the given instant — used by DailyBudgetGuard. */
    @Query(
        """
        SELECT COALESCE(SUM(a.costCents), 0)
        FROM AIInteractionEntity a
        WHERE a.userId = :userId
          AND a.createdAt >= :since
          AND a.status = 'SUCCEEDED'
        """
    )
    fun sumCostByUserSince(@Param("userId") userId: UUID, @Param("since") since: OffsetDateTime): Int
}
