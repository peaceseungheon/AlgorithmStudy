package app.ai

/**
 * Provider-agnostic LLM client. All AI services depend only on this interface.
 *
 * Implementations are responsible for:
 *  - Timeout (default 30s)
 *  - Retries on 429 / 5xx (3 attempts, exponential backoff 1s/2s/4s)
 *  - Cost computation (USD cents, rounded up) per [Pricing]
 *
 * Implementations must NOT silently fall back to a different provider.
 */
interface LLMClient {
    fun complete(req: CompletionRequest): CompletionResponse
}

data class CompletionRequest(
    val model: String,
    val systemPrompt: String,
    val userMessage: String,
    val maxTokens: Int = 2000,
    val temperature: Double = 0.3,
    val stopSequences: List<String> = emptyList(),
    /** When non-null, sent as Anthropic prompt cache control on the system message. */
    val cacheKey: String? = null,
)

data class CompletionResponse(
    val text: String,
    val model: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val cachedInputTokens: Int = 0,
    val costCents: Int,
    val latencyMs: Int,
    val stopReason: String,
)

object Models {
    const val SONNET = "claude-sonnet-4-6"
    const val HAIKU = "claude-haiku-4-5-20251001"
}

/**
 * USD price per 1M tokens for supported Anthropic models.
 * Cost in cents = ceil(tokens / 1M * price_usd * 100).
 */
object Pricing {
    private data class Rate(val inputPerM: Double, val outputPerM: Double, val cacheReadPerM: Double)

    private val rates = mapOf(
        Models.SONNET to Rate(inputPerM = 3.00, outputPerM = 15.00, cacheReadPerM = 0.30),
        Models.HAIKU to Rate(inputPerM = 0.80, outputPerM = 4.00, cacheReadPerM = 0.08),
    )

    fun computeCostCents(model: String, inputTokens: Int, outputTokens: Int, cachedInputTokens: Int = 0): Int {
        val rate = rates[model] ?: error("Unknown model pricing: $model")
        val freshInput = (inputTokens - cachedInputTokens).coerceAtLeast(0)
        val usdCents = freshInput.toDouble() / 1_000_000 * rate.inputPerM * 100 +
            cachedInputTokens.toDouble() / 1_000_000 * rate.cacheReadPerM * 100 +
            outputTokens.toDouble() / 1_000_000 * rate.outputPerM * 100
        return kotlin.math.ceil(usdCents).toInt().coerceAtLeast(0)
    }
}
