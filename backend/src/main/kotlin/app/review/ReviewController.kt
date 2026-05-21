package app.review

import app.common.exception.ReviewCardNotFoundException
import app.common.response.ApiEnvelope
import app.common.security.SecurityContext
import app.problem.ProblemRepository
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class ReviewCardSummary(
    val cardId: UUID,
    val problemId: UUID,
    val problemTitle: String,
    val difficulty: String,
    val state: String,
    val stability: Double,
    val fsrsDifficulty: Double,
    val lapses: Int,
    val reps: Int,
    val dueDate: Instant,
    val lastReview: Instant?,
    val overdueDays: Double,
)

data class RateCardRequest(
    val rating: String,
    val attemptId: UUID? = null,
)

data class ReviewRateResult(
    val cardId: UUID,
    val newState: String,
    val newStability: Double,
    val newDifficulty: Double,
    val dueDate: Instant,
    val scheduledDays: Double,
    val lapses: Int,
    val reps: Int,
)

@RestController
@RequestMapping("/review")
class ReviewController(
    private val service: ReviewSchedulingService,
    private val cardRepo: ReviewCardRepository,
    private val problemRepo: ProblemRepository,
    private val clock: Clock,
) {

    @GetMapping("/queue")
    fun queue(
        @RequestParam(defaultValue = "50") @Min(1) @Max(50) limit: Int,
    ): ApiEnvelope<List<ReviewCardSummary>> {
        val userId = SecurityContext.currentUser().userId
        val now = Instant.now(clock)
        val cards = service.dueQueue(userId, limit)
        val problems = problemRepo.findAllById(cards.map { it.problemId }).associateBy { it.id }
        val result = cards.map { c ->
            val problem = problems[c.problemId]
            ReviewCardSummary(
                cardId = c.id,
                problemId = c.problemId,
                problemTitle = problem?.title ?: "",
                difficulty = problem?.difficulty ?: "",
                state = c.state,
                stability = c.stability,
                fsrsDifficulty = c.difficulty,
                lapses = c.lapses.toInt(),
                reps = c.reps.toInt(),
                dueDate = c.dueDate,
                lastReview = c.lastReview,
                overdueDays = Duration.between(c.dueDate, now).toMillis() / 86_400_000.0,
            )
        }
        return ApiEnvelope.success(result)
    }

    @GetMapping("/cards/{cardId}")
    fun get(@PathVariable cardId: UUID): ApiEnvelope<ReviewCardSummary> {
        val userId = SecurityContext.currentUser().userId
        val card = cardRepo.findByIdAndUserId(cardId, userId) ?: throw ReviewCardNotFoundException(cardId)
        val problem = problemRepo.findById(card.problemId).orElse(null)
        val now = Instant.now(clock)
        return ApiEnvelope.success(
            ReviewCardSummary(
                cardId = card.id,
                problemId = card.problemId,
                problemTitle = problem?.title ?: "",
                difficulty = problem?.difficulty ?: "",
                state = card.state,
                stability = card.stability,
                fsrsDifficulty = card.difficulty,
                lapses = card.lapses.toInt(),
                reps = card.reps.toInt(),
                dueDate = card.dueDate,
                lastReview = card.lastReview,
                overdueDays = Duration.between(card.dueDate, now).toMillis() / 86_400_000.0,
            )
        )
    }

    @PostMapping("/cards/{cardId}/rate")
    fun rate(
        @PathVariable cardId: UUID,
        @RequestBody req: RateCardRequest,
    ): ApiEnvelope<ReviewRateResult> {
        val userId = SecurityContext.currentUser().userId
        val rating = runCatching { Rating.valueOf(req.rating) }
            .getOrElse { throw IllegalArgumentException("rating must be one of AGAIN/HARD/GOOD/EASY") }
        val result = service.rateCard(userId, cardId, rating, req.attemptId)
        return ApiEnvelope.success(
            ReviewRateResult(
                cardId = result.card.id,
                newState = result.scheduled.state.name,
                newStability = result.scheduled.stability,
                newDifficulty = result.scheduled.difficulty,
                dueDate = result.scheduled.dueDate,
                scheduledDays = result.scheduled.intervalDays,
                lapses = result.scheduled.lapses,
                reps = result.scheduled.reps,
            )
        )
    }
}
