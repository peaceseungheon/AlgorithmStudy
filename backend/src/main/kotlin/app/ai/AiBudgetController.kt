package app.ai

import app.common.response.ApiEnvelope
import app.common.security.SecurityContext
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

data class AiBudgetResponse(
    val dailyLimitCents: Int,
    val usedCents: Int,
    val remainingCents: Int,
    val percentUsed: Float,
    val available: Boolean,
    val resetAt: OffsetDateTime,
)

/**
 * GET /ai/budget — ai-integration-engineer의 AIBudgetService.snapshot 위임.
 * 컨트롤러는 spring-developer 소유(통합 지점).
 */
@RestController
@RequestMapping("/ai")
class AiBudgetController(private val budget: AIBudgetService) {

    @GetMapping("/budget")
    fun budget(): ApiEnvelope<AiBudgetResponse> {
        val userId = SecurityContext.currentUser().userId
        val s = budget.snapshot(userId)
        return ApiEnvelope.success(
            AiBudgetResponse(
                dailyLimitCents = s.dailyLimitCents,
                usedCents = s.usedCents,
                remainingCents = s.remainingCents,
                percentUsed = s.percentUsed,
                available = s.available,
                resetAt = s.resetAt,
            )
        )
    }
}
