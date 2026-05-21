package app.ai

import app.ai.exceptions.AIResponseParseException
import app.ai.exceptions.LLMCallFailedException
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Duration
import java.util.UUID

interface ReviewService {
    fun reviewCode(input: ReviewInput): ReviewResult
}

data class ReviewInput(
    val userId: UUID,
    val attemptId: UUID,
    val problemId: UUID,
    val problemTitle: String,
    val problemDescriptionMd: String,
    val language: String,
    val code: String,
    val passedCases: Int,
    val totalCases: Int,
    val runtimeMsMax: Int?,
    val memoryKbMax: Int?,
)

data class ReviewResult(
    val aiInteractionId: UUID,
    val complexity: Complexity,
    val improvements: List<Improvement>,
    val variants: List<Variant>,
    val cached: Boolean,
    val costCents: Int,
)

data class Complexity(val time: String, val space: String)
data class Improvement(val title: String, val detailMd: String)
data class Variant(val title: String, val difficulty: String, val reason: String)

@Service
class ReviewServiceImpl(
    private val llm: LLMClient,
    private val cache: AIResponseCache,
    private val budget: AIBudgetService,
    private val prompts: PromptLoader,
    private val objectMapper: ObjectMapper,
) : ReviewService {

    private val log = LoggerFactory.getLogger(ReviewServiceImpl::class.java)
    private val promptVersion = "review-v1"
    private val estimatedCostCents = 15

    override fun reviewCode(input: ReviewInput): ReviewResult {
        InputSanitizer.checkProblemMetadata("problem_title", input.problemTitle)

        val codeHash = CacheKeys.sha256(input.code)
        val cacheKey = CacheKeys.reviewKey(input.problemId, codeHash, promptVersion)

        cache.get(cacheKey)?.let { hit ->
            val parsed = objectMapper.treeToValue(hit.parsedResult, ParsedReview::class.java).also { it.validate() }
            val id = cache.recordCacheHit(
                userId = input.userId, type = "REVIEW",
                problemId = input.problemId, attemptId = input.attemptId,
                cacheKey = cacheKey, model = hit.model, promptVersion = promptVersion,
                parsedResult = parsed,
            )
            return parsed.toResult(id, cached = true, costCents = 0)
        }

        budget.checkAndReserve(input.userId, estimatedCostCents)

        val parsed = prompts.load("review-v1.md")
        val userMessage = parsed.renderUser(mapOf(
            "problem_title" to input.problemTitle,
            "problem_description" to input.problemDescriptionMd,
            "passed_cases" to input.passedCases.toString(),
            "total_cases" to input.totalCases.toString(),
            "runtime_ms_max" to (input.runtimeMsMax?.toString() ?: "?"),
            "memory_kb_max" to (input.memoryKbMax?.toString() ?: "?"),
            "language" to input.language,
            "user_code" to InputSanitizer.escapeCodeDelimiters(input.code),
        ))

        val req = CompletionRequest(
            model = Models.SONNET,
            systemPrompt = parsed.system,
            userMessage = userMessage,
            maxTokens = 1500,
            temperature = 0.2,
            cacheKey = "review-v1-system",
        )

        val response: CompletionResponse = try {
            llm.complete(req)
        } catch (e: LLMCallFailedException) {
            cache.recordFailure(
                userId = input.userId, type = "REVIEW",
                problemId = input.problemId, attemptId = input.attemptId,
                cacheKey = cacheKey, model = req.model, promptVersion = promptVersion,
                status = "FAILED", errorCode = e.errorCode, errorMessage = e.message ?: "",
            )
            throw e
        }

        val parsedReview = parseReviewJson(response.text)

        val id = cache.put(CachePutSpec(
            userId = input.userId, type = "REVIEW",
            problemId = input.problemId, attemptId = input.attemptId,
            cacheKey = cacheKey, model = req.model, promptVersion = promptVersion,
            inputTokens = response.inputTokens, outputTokens = response.outputTokens,
            costCents = response.costCents, latencyMs = response.latencyMs,
            requestPayload = mapOf("model" to req.model, "promptVersion" to promptVersion, "codeHash" to codeHash),
            responsePayload = mapOf("text" to response.text),
            parsedResult = parsedReview,
            ttl = Duration.ofHours(24),
        ))
        log.info("Review generated id={} attemptId={} costCents={}", id, input.attemptId, response.costCents)
        return parsedReview.toResult(id, cached = false, costCents = response.costCents)
    }

    private fun parseReviewJson(raw: String): ParsedReview {
        val cleaned = stripCodeFenceIfPresent(raw)
        return try {
            objectMapper.readValue(cleaned, ParsedReview::class.java)
                .also { it.validate() }
        } catch (e: Exception) {
            throw AIResponseParseException("Review JSON parse failed: ${e.message}", e)
        }
    }

    private fun stripCodeFenceIfPresent(s: String): String {
        val trimmed = s.trim()
        if (trimmed.startsWith("```")) {
            return trimmed.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        }
        return trimmed
    }

    data class ParsedReview(
        val complexity: Complexity,
        val improvements: List<Improvement> = emptyList(),
        val variants: List<Variant> = emptyList(),
    ) {
        fun validate() {
            require(improvements.size <= 5) { "improvements > 5" }
            require(variants.size <= 5) { "variants > 5" }
            variants.forEach { require(it.difficulty in setOf("EASY", "MEDIUM", "HARD")) {
                "variant.difficulty invalid: ${it.difficulty}"
            } }
        }

        fun toResult(id: UUID, cached: Boolean, costCents: Int) =
            ReviewResult(id, complexity, improvements, variants, cached, costCents)
    }
}
