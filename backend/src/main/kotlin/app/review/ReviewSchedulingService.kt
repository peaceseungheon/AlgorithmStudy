package app.review

import app.common.exception.ReviewCardNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class RateResult(
    val card: ReviewCard,
    val scheduled: ScheduledCard,
)

@Service
class ReviewSchedulingService(
    private val cardRepo: ReviewCardRepository,
    private val logRepo: ReviewLogRepository,
    private val scheduler: FsrsScheduler,
    private val clock: Clock,
) {

    @Transactional
    fun createCardOnFirstAccept(
        userId: UUID,
        problemId: UUID,
        firstAttemptId: UUID?,
        lastCorrectCode: String?,
    ): ReviewCard {
        cardRepo.findByUserIdAndProblemId(userId, problemId)?.let { return it }
        val now = Instant.now(clock)
        val initial = scheduler.newCard(now)
        return cardRepo.save(
            ReviewCard(
                userId = userId,
                problemId = problemId,
                state = initial.state.name,
                stability = initial.stability,
                difficulty = initial.difficulty,
                lapses = 0,
                reps = 0,
                dueDate = initial.dueDate,
                lastReview = null,
                firstAcceptanceAttemptId = firstAttemptId,
                lastCorrectCode = lastCorrectCode,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    @Transactional
    fun rateCard(userId: UUID, cardId: UUID, rating: Rating, attemptId: UUID? = null): RateResult {
        val card = cardRepo.findByIdAndUserId(cardId, userId)
            ?: throw ReviewCardNotFoundException(cardId)

        val now = Instant.now(clock)
        val snapshot = CardSnapshot(
            stability = card.stability,
            difficulty = card.difficulty,
            state = CardState.valueOf(card.state),
            lapses = card.lapses.toInt(),
            reps = card.reps.toInt(),
            lastReview = card.lastReview,
        )
        val scheduled = scheduler.schedule(snapshot, rating, now)

        val prevState = card.state
        val prevStability = card.stability
        val prevDifficulty = card.difficulty

        card.state = scheduled.state.name
        card.stability = scheduled.stability
        card.difficulty = scheduled.difficulty
        card.lapses = scheduled.lapses.toShort()
        card.reps = scheduled.reps.toShort()
        card.dueDate = scheduled.dueDate
        card.lastReview = now
        card.updatedAt = now
        cardRepo.save(card)

        val elapsedDays = snapshot.lastReview?.let { java.time.Duration.between(it, now).toMillis() / 86_400_000.0 } ?: 0.0
        logRepo.save(
            ReviewLog(
                reviewCardId = card.id,
                rating = rating.name,
                reviewedAt = now,
                elapsedDays = elapsedDays,
                scheduledDays = scheduled.intervalDays,
                prevState = prevState,
                prevStability = prevStability,
                prevDifficulty = prevDifficulty,
                newState = scheduled.state.name,
                newStability = scheduled.stability,
                newDifficulty = scheduled.difficulty,
                attemptId = attemptId,
            )
        )
        return RateResult(card, scheduled)
    }

    @Transactional(readOnly = true)
    fun dueQueue(userId: UUID, limit: Int): List<ReviewCard> =
        cardRepo.findDueCards(userId, Instant.now(clock)).take(limit)
}
