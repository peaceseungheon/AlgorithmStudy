package app.ai

import app.ai.exceptions.ProblemGenerationFailedException
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

class GenerationServiceTest {

    private val objectMapper = jacksonObjectMapper()
    private val prompts = PromptLoader()
    private val budget: AIBudgetService = mockk(relaxed = true)
    private val cache: AIResponseCache = mockk(relaxed = true)

    private val validGeneratedJson = """
        {
          "title": "두 수의 합",
          "descriptionMd": "두 정수가 한 줄에 주어진다. 둘의 합을 출력하라.",
          "difficulty": "EASY",
          "languageHints": ["python"],
          "examples": [
            {"input":"1 2","expectedOutput":"3","explanation":null},
            {"input":"5 7","expectedOutput":"12","explanation":null}
          ],
          "testCases": [
            {"input":"1 2","expectedOutput":"3","hidden":false,"weight":1},
            {"input":"5 7","expectedOutput":"12","hidden":false,"weight":1},
            {"input":"0 0","expectedOutput":"0","hidden":true,"weight":1},
            {"input":"-1 1","expectedOutput":"0","hidden":true,"weight":1},
            {"input":"100 200","expectedOutput":"300","hidden":true,"weight":1}
          ],
          "constraintsMd": "−1e9 <= a,b <= 1e9",
          "expectedComplexity": "O(1)",
          "suggestedTagSlugs": ["math"],
          "referenceSolutionPseudocode": "a,b = read; print(a+b)"
        }
    """.trimIndent()

    private val translatedCode = "a,b = map(int, input().split())\nprint(a + b)"

    private fun input() = GenerateInput(
        userId = UUID.randomUUID(),
        tagSlugs = listOf("math"),
        difficulty = "EASY",
        language = "python",
        avoidTitles = emptyList(),
    )

    @Test
    fun `successful generation calls sandbox-verify before persisting`() {
        val llm = MockLLMClient().apply {
            queue += CompletionResponse(
                text = validGeneratedJson, model = Models.SONNET,
                inputTokens = 500, outputTokens = 800, costCents = 15, latencyMs = 1000, stopReason = "end_turn",
            )
            queue += CompletionResponse(
                text = translatedCode, model = Models.HAIKU,
                inputTokens = 200, outputTokens = 100, costCents = 2, latencyMs = 500, stopReason = "end_turn",
            )
        }
        val sandbox: SandboxExecutor = mockk()
        every { sandbox.executeAndVerify(any(), any(), any(), any(), any()) } returns
            VerificationResult(allPassed = true, passedCount = 5, totalCount = 5, failureSummary = null)
        every { cache.put(any()) } returns UUID.randomUUID()

        val svc = GenerationServiceImpl(llm, cache, budget, prompts, sandbox, objectMapper)
        val result = svc.generateProblem(input())

        verify(exactly = 1) { sandbox.executeAndVerify("python", translatedCode, any(), any(), any()) }
        verify(exactly = 1) { cache.put(any()) }
        assertEquals("두 수의 합", result.preview.title)
        assertEquals("EASY", result.preview.difficulty)
        assertEquals(17, result.totalCostCents) // 15 + 2
    }

    @Test
    fun `sandbox failure triggers regeneration up to 2 attempts then throws`() {
        val llm = MockLLMClient().apply {
            // attempt 1
            queue += CompletionResponse(validGeneratedJson, Models.SONNET, 500, 800, 0, 15, 1000, "end_turn")
            queue += CompletionResponse(translatedCode, Models.HAIKU, 200, 100, 0, 2, 500, "end_turn")
            // attempt 2
            queue += CompletionResponse(validGeneratedJson, Models.SONNET, 500, 800, 0, 15, 1000, "end_turn")
            queue += CompletionResponse(translatedCode, Models.HAIKU, 200, 100, 0, 2, 500, "end_turn")
        }
        val sandbox: SandboxExecutor = mockk()
        every { sandbox.executeAndVerify(any(), any(), any(), any(), any()) } returns
            VerificationResult(allPassed = false, passedCount = 2, totalCount = 5, failureSummary = "WA on case 3")

        val svc = GenerationServiceImpl(llm, cache, budget, prompts, sandbox, objectMapper)
        assertThrows<ProblemGenerationFailedException> { svc.generateProblem(input()) }

        verify(exactly = 2) { sandbox.executeAndVerify(any(), any(), any(), any(), any()) }
        verify(exactly = 0) { cache.put(any()) }
    }

    @Test
    fun `invalid JSON triggers regeneration retry`() {
        val llm = MockLLMClient().apply {
            // attempt 1: broken JSON → translate skipped → retry
            queue += CompletionResponse("{ not json", Models.SONNET, 100, 50, 0, 5, 500, "end_turn")
            // attempt 2: valid → translate → sandbox passes
            queue += CompletionResponse(validGeneratedJson, Models.SONNET, 500, 800, 0, 15, 1000, "end_turn")
            queue += CompletionResponse(translatedCode, Models.HAIKU, 200, 100, 0, 2, 500, "end_turn")
        }
        val sandbox: SandboxExecutor = mockk()
        every { sandbox.executeAndVerify(any(), any(), any(), any(), any()) } returns
            VerificationResult(allPassed = true, passedCount = 5, totalCount = 5, failureSummary = null)
        every { cache.put(any()) } returns UUID.randomUUID()

        val svc = GenerationServiceImpl(llm, cache, budget, prompts, sandbox, objectMapper)
        val result = svc.generateProblem(input())
        assertTrue(result.preview.title.isNotBlank())
        verify(exactly = 1) { sandbox.executeAndVerify(any(), any(), any(), any(), any()) }
    }
}
