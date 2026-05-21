package app.ai

import app.ai.exceptions.LLMCallFailedException
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Duration
import java.util.UUID

interface HintService {
    fun generateHint(input: HintInput): HintResult
}

data class HintInput(
    val userId: UUID,
    val attemptId: UUID,
    val hintLevel: Int,
    val problemId: UUID,
    val problemTitle: String,
    val problemDescriptionMd: String,
    val language: String,
    val userCode: String?,
    val judgeResultSummary: String?,
)

data class HintResult(
    val aiInteractionId: UUID,
    val level: Int,
    val text: String,
    val cached: Boolean,
    val costCents: Int,
)

@Service
class HintServiceImpl(
    private val llm: LLMClient,
    private val cache: AIResponseCache,
    private val budget: AIBudgetService,
    private val prompts: PromptLoader,
    private val objectMapper: ObjectMapper,
) : HintService {

    private val log = LoggerFactory.getLogger(HintServiceImpl::class.java)
    private val promptVersion = "hint-v1"
    private val estimatedCostCents = 5

    override fun generateHint(input: HintInput): HintResult {
        require(input.hintLevel in 1..3) { "hintLevel must be 1..3, got ${input.hintLevel}" }

        InputSanitizer.checkProblemMetadata("problem_title", input.problemTitle)

        val cacheKey = CacheKeys.hintKey(input.attemptId, input.hintLevel, promptVersion)
        cache.get(cacheKey)?.let { hit ->
            val parsed = objectMapper.treeToValue(hit.parsedResult, HintParsed::class.java)
            val recordedId = cache.recordCacheHit(
                userId = input.userId,
                type = "HINT",
                problemId = input.problemId,
                attemptId = input.attemptId,
                cacheKey = cacheKey,
                model = hit.model,
                promptVersion = promptVersion,
                parsedResult = parsed,
            )
            return HintResult(recordedId, parsed.level, parsed.text, cached = true, costCents = 0)
        }

        budget.checkAndReserve(input.userId, estimatedCostCents)

        val parsed = prompts.load("hint-v1.md")
        val userMessage = parsed.renderUser(mapOf(
            "problem_title" to input.problemTitle,
            "problem_description" to input.problemDescriptionMd,
            "judge_result_summary" to (input.judgeResultSummary ?: "(없음)"),
            "language" to input.language,
            "user_code" to InputSanitizer.escapeCodeDelimiters(input.userCode ?: "(코드 미제출)"),
            "hint_level" to input.hintLevel.toString(),
        ))

        val req = CompletionRequest(
            model = Models.HAIKU,
            systemPrompt = parsed.system,
            userMessage = userMessage,
            maxTokens = 600,
            temperature = 0.3,
            cacheKey = "hint-v1-system",
        )

        val response: CompletionResponse = try {
            llm.complete(req)
        } catch (e: LLMCallFailedException) {
            cache.recordFailure(
                userId = input.userId, type = "HINT",
                problemId = input.problemId, attemptId = input.attemptId,
                cacheKey = cacheKey, model = req.model, promptVersion = promptVersion,
                status = "FAILED", errorCode = e.errorCode, errorMessage = e.message ?: "",
            )
            throw e
        }

        val sanitizedText = enforceNoCodeBlock(response.text).take(600)
        val parsedResult = HintParsed(input.hintLevel, sanitizedText)

        val id = cache.put(CachePutSpec(
            userId = input.userId,
            type = "HINT",
            problemId = input.problemId,
            attemptId = input.attemptId,
            cacheKey = cacheKey,
            model = req.model,
            promptVersion = promptVersion,
            inputTokens = response.inputTokens,
            outputTokens = response.outputTokens,
            costCents = response.costCents,
            latencyMs = response.latencyMs,
            requestPayload = mapOf("model" to req.model, "promptVersion" to promptVersion, "hintLevel" to input.hintLevel),
            responsePayload = mapOf("text" to response.text),
            parsedResult = parsedResult,
            ttl = Duration.ofHours(1),
        ))
        log.info("Hint generated id={} attemptId={} level={} costCents={}",
            id, input.attemptId, input.hintLevel, response.costCents)

        return HintResult(id, input.hintLevel, sanitizedText, cached = false, costCents = response.costCents)
    }

    /**
     * Belt-and-suspenders: the system prompt forbids code fences, but if the model emits one
     * anyway, strip the fenced block content rather than expose answer code to the learner.
     */
    private fun enforceNoCodeBlock(text: String): String {
        if (!text.contains("```")) return text
        return text.replace(Regex("```[\\s\\S]*?```"), "[힌트 정책 위반: 코드 블록은 제거되었습니다]")
            .replace("```", "")
    }

    data class HintParsed(val level: Int = 0, val text: String = "")
}
