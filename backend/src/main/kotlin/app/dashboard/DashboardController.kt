package app.dashboard

import app.common.response.ApiEnvelope
import app.common.security.SecurityContext
import app.review.ReviewCardSummary
import app.review.ReviewSchedulingService
import app.problem.ProblemRepository
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Duration
import java.time.Instant

data class TodayQueueBlock(val totalDue: Int, val preview: List<ReviewCardSummary>)
data class ProgressBlock(val solvedToday: Int, val reviewedToday: Int, val streakDays: Int)
data class DashboardToday(
    val todayQueue: TodayQueueBlock,
    val progress: ProgressBlock,
)

@RestController
@RequestMapping("/dashboard")
class DashboardController(
    private val reviewScheduling: ReviewSchedulingService,
    private val problemRepo: ProblemRepository,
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
        return ApiEnvelope.success(
            DashboardToday(
                todayQueue = TodayQueueBlock(due.size, preview),
                progress = ProgressBlock(solvedToday = 0, reviewedToday = 0, streakDays = 0),
            )
        )
    }
}
