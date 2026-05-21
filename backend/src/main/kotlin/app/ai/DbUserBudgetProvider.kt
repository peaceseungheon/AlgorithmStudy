package app.ai

import app.user.UserRepository
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * Resolves the per-user daily LLM budget from the `users.llm_daily_budget_cents` column.
 * Returns null when the user is unknown, in which case AIBudgetService applies the configured default.
 */
@Component
class DbUserBudgetProvider(
    private val userRepository: UserRepository,
) : UserBudgetProvider {
    override fun dailyBudgetCents(userId: UUID): Int? =
        userRepository.findById(userId).map { it.llmDailyBudgetCents }.orElse(null)
}
