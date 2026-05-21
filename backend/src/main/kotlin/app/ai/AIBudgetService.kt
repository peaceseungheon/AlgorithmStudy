package app.ai

import app.ai.exceptions.LLMBudgetExceededException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

interface AIBudgetService {
    fun checkAndReserve(userId: UUID, estimatedCostCents: Int)
    fun usedCentsToday(userId: UUID): Int
    fun snapshot(userId: UUID): BudgetSnapshot
}

data class BudgetSnapshot(
    val dailyLimitCents: Int,
    val usedCents: Int,
    val remainingCents: Int,
    val percentUsed: Float,
    val available: Boolean,
    val resetAt: OffsetDateTime,
)

/**
 * Default daily LLM budget enforcement. Limit resolution:
 *   1. user.llm_daily_budget_cents (read via UserBudgetProvider — spring-developer wires this)
 *   2. ai.dailyBudgetCents from config (default 500 = USD 5)
 *
 * Time zone: Asia/Seoul (PRD A12). Reset at local midnight.
 */
@Service
class AIBudgetServiceImpl(
    private val repo: AIInteractionRepository,
    private val userBudgetProvider: UserBudgetProvider,
    @Value("\${app.ai.daily-budget-cents:500}") private val defaultDailyBudgetCents: Int,
) : AIBudgetService {

    private val zone: ZoneId = ZoneId.of("Asia/Seoul")

    @Transactional(readOnly = true)
    override fun checkAndReserve(userId: UUID, estimatedCostCents: Int) {
        val limit = resolveLimit(userId)
        val used = usedCentsToday(userId)
        if (used + estimatedCostCents > limit) {
            throw LLMBudgetExceededException(usedCents = used, dailyLimitCents = limit)
        }
    }

    @Transactional(readOnly = true)
    override fun usedCentsToday(userId: UUID): Int = repo.sumCostByUserSince(userId, todayStart())

    @Transactional(readOnly = true)
    override fun snapshot(userId: UUID): BudgetSnapshot {
        val limit = resolveLimit(userId)
        val used = usedCentsToday(userId)
        val remaining = (limit - used).coerceAtLeast(0)
        val percent = if (limit > 0) used.toFloat() / limit * 100f else 0f
        return BudgetSnapshot(
            dailyLimitCents = limit,
            usedCents = used,
            remainingCents = remaining,
            percentUsed = percent,
            available = remaining > 0,
            resetAt = nextMidnight(),
        )
    }

    private fun resolveLimit(userId: UUID): Int =
        userBudgetProvider.dailyBudgetCents(userId) ?: defaultDailyBudgetCents

    private fun todayStart(): OffsetDateTime =
        LocalDate.now(zone).atStartOfDay(zone).toOffsetDateTime()

    private fun nextMidnight(): OffsetDateTime =
        LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toOffsetDateTime()
}

/**
 * Spring-developer implements this against the `users` table (`llm_daily_budget_cents` column).
 * Returning null means "use the configured default".
 */
interface UserBudgetProvider {
    fun dailyBudgetCents(userId: UUID): Int?
}
