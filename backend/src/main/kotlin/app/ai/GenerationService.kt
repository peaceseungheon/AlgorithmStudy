package app.ai

import app.ai.exceptions.AIResponseParseException
import app.ai.exceptions.LLMCallFailedException
import app.ai.exceptions.ProblemGenerationFailedException
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Duration
import java.util.UUID

interface GenerationService {
    fun generateProblem(input: GenerateInput): GenerateResult
}

data class GenerateInput(
    val userId: UUID,
    val tagSlugs: List<String>,
    val difficulty: String,
    val language: String?,
    val avoidTitles: List<String>,
)

data class GenerateResult(
    val aiInteractionId: UUID,
    val preview: ProblemPreview,
    val totalCostCents: Int,
)

data class ProblemPreview(
    val title: String,
    val descriptionMd: String,
    val difficulty: String,
    val languageHints: List<String>,
    val examples: List<TestCasePublic>,
    val testCases: List<TestCaseAll>,
    val constraintsMd: String,
    val expectedComplexity: String,
    val suggestedTagSlugs: List<String>,
)

@Service
class GenerationServiceImpl(
    private val llm: LLMClient,
    private val cache: AIResponseCache,
    private val budget: AIBudgetService,
    private val prompts: PromptLoader,
    private val sandbox: SandboxExecutor,
    private val objectMapper: ObjectMapper,
) : GenerationService {

    private val log = LoggerFactory.getLogger(GenerationServiceImpl::class.java)
    private val generatePromptVersion = "generate-problem-v1"
    private val validatePromptVersion = "validate-problem-v1"
    private val estimatedCostCents = 60
    private val maxAttempts = 2

    override fun generateProblem(input: GenerateInput): GenerateResult {
        require(input.difficulty in setOf("EASY", "MEDIUM", "HARD")) {
            "difficulty must be EASY/MEDIUM/HARD"
        }
        input.avoidTitles.forEach { InputSanitizer.checkProblemMetadata("avoidTitles", it) }
        input.tagSlugs.forEach { InputSanitizer.checkProblemMetadata("tagSlug", it) }

        budget.checkAndReserve(input.userId, estimatedCostCents)

        var totalCost = 0
        var lastReason = "no attempt executed"
        val language = input.language ?: "python"

        for (attempt in 1..maxAttempts) {
            log.info("Problem generation attempt {}/{} tags={} difficulty={}",
                attempt, maxAttempts, input.tagSlugs, input.difficulty)
            val generated: GeneratedProblem? = try {
                callGenerate(input)
            } catch (e: AIResponseParseException) {
                lastReason = "parse: ${e.message}"; null
            } catch (e: LLMCallFailedException) {
                throw e
            }
            if (generated == null) continue
            totalCost += generated.costCents

            val solutionCode: String = try {
                val (code, translateCost) = callTranslate(generated, language)
                totalCost += translateCost
                code
            } catch (e: LLMCallFailedException) {
                throw e
            } catch (e: Exception) {
                lastReason = "translate: ${e.message}"; continue
            }

            val verification: VerificationResult = try {
                sandbox.executeAndVerify(language, solutionCode, generated.parsed.testCases.toAll())
            } catch (e: Exception) {
                lastReason = "sandbox: ${e.message}"; continue
            }

            if (!verification.allPassed) {
                lastReason = "sandbox-failed: ${verification.passedCount}/${verification.totalCount} ${verification.failureSummary ?: ""}"
                log.warn("Problem rejected — {}", lastReason)
                continue
            }

            val preview = generated.parsed.toPreview()
            val finalId = persistVerifiedInteraction(input, generated, preview, attempt)
            log.info("Problem generation succeeded attempt={} interactionId={} totalCost={}",
                attempt, finalId, totalCost)
            return GenerateResult(finalId, preview, totalCost)
        }
        throw ProblemGenerationFailedException(attempts = maxAttempts, lastReason = lastReason)
    }

    private fun callGenerate(input: GenerateInput): GeneratedProblem {
        val parsed = prompts.load("generate-problem-v1.md")
        val userMessage = parsed.renderUser(mapOf(
            "tag_slugs" to input.tagSlugs.joinToString(","),
            "difficulty" to input.difficulty,
            "language" to (input.language ?: "python"),
            "avoid_titles" to input.avoidTitles.joinToString("\n") { "- $it" }.ifEmpty { "(없음)" },
        ))
        val req = CompletionRequest(
            model = Models.SONNET,
            systemPrompt = parsed.system,
            userMessage = userMessage,
            maxTokens = 3000,
            temperature = 0.7,
        )
        val response = llm.complete(req)
        val parsedJson = parseGenerateJson(response.text)
        parsedJson.validate(input)
        return GeneratedProblem(parsedJson, response.text, response.costCents, response.inputTokens, response.outputTokens, response.latencyMs)
    }

    private fun callTranslate(generated: GeneratedProblem, language: String): Pair<String, Int> {
        val parsed = prompts.load("validate-problem-v1.md")
        val userMessage = parsed.renderUser(mapOf(
            "language" to language,
            "problem_description" to generated.parsed.descriptionMd,
            "reference_pseudocode" to generated.parsed.referenceSolutionPseudocode,
        ))
        val req = CompletionRequest(
            model = Models.HAIKU,
            systemPrompt = parsed.system,
            userMessage = userMessage,
            maxTokens = 1500,
            temperature = 0.1,
        )
        val response = llm.complete(req)
        val code = stripCodeFenceIfPresent(response.text).trim()
        require(code.isNotBlank()) { "translated code is blank" }
        return code to response.costCents
    }

    private fun persistVerifiedInteraction(
        input: GenerateInput,
        generated: GeneratedProblem,
        preview: ProblemPreview,
        attemptNumber: Int,
    ): UUID {
        val cacheKey = CacheKeys.generateKey(
            input.tagSlugs, input.difficulty, generatePromptVersion,
            salt = "${System.currentTimeMillis()}-$attemptNumber",
        )
        return cache.put(CachePutSpec(
            userId = input.userId, type = "GENERATE",
            problemId = null, attemptId = null,
            cacheKey = cacheKey, model = Models.SONNET,
            promptVersion = generatePromptVersion,
            inputTokens = generated.inputTokens, outputTokens = generated.outputTokens,
            costCents = generated.costCents, latencyMs = generated.latencyMs,
            requestPayload = mapOf("tagSlugs" to input.tagSlugs, "difficulty" to input.difficulty, "language" to input.language),
            responsePayload = mapOf("text" to generated.rawText),
            parsedResult = preview,
            // GENERATE is not cache-served (each user expects a new problem): ttl=ZERO → cached_until==now.
            ttl = Duration.ZERO,
        ))
    }

    private fun parseGenerateJson(raw: String): ParsedGenerate {
        val cleaned = stripCodeFenceIfPresent(raw)
        return try {
            objectMapper.readValue(cleaned, ParsedGenerate::class.java)
        } catch (e: Exception) {
            throw AIResponseParseException("Generate JSON parse failed: ${e.message}", e)
        }
    }

    private fun stripCodeFenceIfPresent(s: String): String {
        val trimmed = s.trim()
        if (trimmed.startsWith("```")) {
            return trimmed.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        }
        return trimmed
    }

    private data class GeneratedProblem(
        val parsed: ParsedGenerate,
        val rawText: String,
        val costCents: Int,
        val inputTokens: Int,
        val outputTokens: Int,
        val latencyMs: Int,
    )

    data class ParsedGenerate(
        val title: String,
        val descriptionMd: String,
        val difficulty: String,
        val languageHints: List<String> = listOf("python"),
        val examples: List<ExampleJson> = emptyList(),
        val testCases: List<TestCaseJson> = emptyList(),
        val constraintsMd: String = "",
        val expectedComplexity: String = "",
        val suggestedTagSlugs: List<String> = emptyList(),
        val referenceSolutionPseudocode: String,
    ) {
        fun validate(input: GenerateInput) {
            require(title.isNotBlank()) { "title blank" }
            require(descriptionMd.isNotBlank()) { "description blank" }
            require(difficulty == input.difficulty) {
                "difficulty mismatch: got=$difficulty want=${input.difficulty}"
            }
            require(examples.size in 1..5) { "examples must be 1..5 (got ${examples.size})" }
            require(testCases.size in 4..20) { "testCases must be 4..20 (got ${testCases.size})" }
            require(testCases.count { it.hidden } >= 2) { "must have >=2 hidden test cases" }
            require(referenceSolutionPseudocode.isNotBlank()) { "referenceSolutionPseudocode blank" }
        }

        fun toPreview() = ProblemPreview(
            title = title,
            descriptionMd = descriptionMd,
            difficulty = difficulty,
            languageHints = languageHints,
            examples = examples.map { TestCasePublic(it.input, it.expectedOutput, it.explanation) },
            testCases = testCases.map { TestCaseAll(it.input, it.expectedOutput, it.hidden, it.weight) },
            constraintsMd = constraintsMd,
            expectedComplexity = expectedComplexity,
            suggestedTagSlugs = suggestedTagSlugs,
        )
    }

    data class ExampleJson(val input: String, val expectedOutput: String, val explanation: String? = null)
    data class TestCaseJson(val input: String, val expectedOutput: String, val hidden: Boolean = false, val weight: Int = 1)
}

private fun List<GenerationServiceImpl.TestCaseJson>.toAll(): List<TestCaseAll> =
    map { TestCaseAll(it.input, it.expectedOutput, it.hidden, it.weight) }
