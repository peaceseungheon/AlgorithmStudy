package app.ai.exceptions

/**
 * Base class for LLM call failures (timeout, provider error, rate limit after retries).
 * Subclasses carry a stable `errorCode` consumed by AiPoller → Job.error.code.
 */
sealed class LLMCallFailedException(
    val errorCode: String,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

class LLMTimeoutException(message: String = "LLM call timed out", cause: Throwable? = null) :
    LLMCallFailedException("AI_TIMEOUT", message, cause)

class LLMRateLimitException(message: String = "LLM rate limit exceeded", cause: Throwable? = null) :
    LLMCallFailedException("AI_RATE_LIMIT", message, cause)

class LLMProviderException(message: String, cause: Throwable? = null) :
    LLMCallFailedException("AI_PROVIDER_ERROR", message, cause)

/**
 * Mapped to HTTP 402 LLM_BUDGET_EXCEEDED at controller boundary.
 * Inside Job worker, surfaces as Job.error.code=AI_BUDGET_EXCEEDED.
 */
class LLMBudgetExceededException(
    val usedCents: Int,
    val dailyLimitCents: Int,
) : RuntimeException("Daily LLM budget exceeded: used=$usedCents/${dailyLimitCents}c")

/** Generation failed all retries (parse error or sandbox verification failure). */
class ProblemGenerationFailedException(
    val attempts: Int,
    val lastReason: String,
) : RuntimeException("Problem generation failed after $attempts attempts: $lastReason")

/** Pre-call detection of obvious prompt-injection patterns in user input. HTTP 400. */
class PromptInjectionRejectedException(val pattern: String) :
    RuntimeException("Input rejected: prompt-injection pattern detected ($pattern)")

/** Model response did not match expected JSON schema. */
class AIResponseParseException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)
