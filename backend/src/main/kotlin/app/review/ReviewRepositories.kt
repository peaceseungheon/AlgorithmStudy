package app.review

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface ReviewCardRepository : JpaRepository<ReviewCard, UUID> {
    fun findByUserIdAndProblemId(userId: UUID, problemId: UUID): ReviewCard?
    fun existsByUserIdAndProblemId(userId: UUID, problemId: UUID): Boolean
    fun findByIdAndUserId(id: UUID, userId: UUID): ReviewCard?

    @Query(
        """
        SELECT c FROM ReviewCard c
        WHERE c.userId = :userId
          AND c.dueDate <= :now
          AND c.state IN ('LEARNING','REVIEW','RELEARNING')
        ORDER BY c.dueDate ASC, c.difficulty ASC
        """
    )
    fun findDueCards(@Param("userId") userId: UUID, @Param("now") now: Instant): List<ReviewCard>
}

interface ReviewLogRepository : JpaRepository<ReviewLog, UUID> {
    fun findByReviewCardIdOrderByReviewedAtDesc(reviewCardId: UUID): List<ReviewLog>
}
