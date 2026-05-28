package app.dashboard

import app.ai.AIBudgetService
import app.ai.AiBudgetResponse
import app.common.response.ApiEnvelope
import app.common.security.SecurityContext
import app.problem.ProblemRepository
import app.problem.dto.ProblemSummary
import app.review.ReviewCardSummary
import app.review.ReviewSchedulingService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Duration
import java.time.Instant

data class TodayQueueBlock(val totalDue: Int, val preview: List<ReviewCardSummary>)
data class RecommendedNewItem(val problem: ProblemSummary, val reason: String)
data class ProgressBlock(
    val solvedToday: Int,
    val reviewedToday: Int,
    val streakDays: Int,
    val goalMinutes: Int? = null,
    val elapsedMinutes: Int? = null,
)
data class DashboardToday(
    val todayQueue: TodayQueueBlock,
    val yesterdayUnsolved: List<ProblemSummary>,
    val recommendedNew: List<RecommendedNewItem>,
    val progress: ProgressBlock,
    val budget: AiBudgetResponse,
)

@RestController
@RequestMapping("/dashboard")
class DashboardController(
    private val reviewScheduling: ReviewSchedulingService,
    private val problemRepo: ProblemRepository,
    private val budgetService: AIBudgetService,
    private val clock: Clock,
) {

    @GetMapping("/today")
    fun today(): ApiEnvelope<DashboardToday> {
        val userId = SecurityContext.currentUser().userId
        val now = Instant.now(clock)
        val due = reviewScheduling.dueQueue(userId, 50)
        val problems = problemRepo.findAllById(due.map { it.problemId }).associateBy { it.id }
        val preview = due.take(5).map { c ->
            val p = problems[c.problemId]
            ReviewCardSummary(
                cardId = c.id,
                problemId = c.problemId,
                problemTitle = p?.title ?: "",
                difficulty = p?.difficulty ?: "",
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
        val budgetSnap = budgetService.snapshot(userId)
        return ApiEnvelope.success(
            DashboardToday(
                todayQueue = TodayQueueBlock(due.size, preview),
                yesterdayUnsolved = emptyList(),
                recommendedNew = emptyList(),
                progress = ProgressBlock(solvedToday = 0, reviewedToday = 0, streakDays = 0),
                budget = AiBudgetResponse(
                    dailyLimitCents = budgetSnap.dailyLimitCents,
                    usedCents = budgetSnap.usedCents,
                    remainingCents = budgetSnap.remainingCents,
                    percentUsed = budgetSnap.percentUsed,
                    available = budgetSnap.available,
                    resetAt = budgetSnap.resetAt,
                ),
            )
        )
    }
}
