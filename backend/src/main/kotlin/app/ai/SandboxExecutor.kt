package app.ai

/**
 * Narrow verification interface consumed by GenerationService.
 *
 * The real sandbox lives in `app.sandbox` (sandbox-engineer). To keep the AI module
 * decoupled from sandbox DTOs, GenerationService depends only on this verifier.
 * A bridge component (`SandboxProblemVerifier` in app.sandbox) implements it by
 * adapting to `SandboxExecutor.execute(SandboxExecuteRequest)`.
 *
 * If no bridge is registered (e.g. during unit tests of GenerationService that
 * mock this interface directly), GenerationService falls back to throwing.
 */
interface SandboxExecutor {
    fun executeAndVerify(
        language: String,
        code: String,
        testCases: List<TestCaseAll>,
        timeLimitMs: Int = 5000,
        memoryLimitKb: Int = 262_144,
    ): VerificationResult
}

data class TestCaseAll(
    val input: String,
    val expectedOutput: String,
    val hidden: Boolean = false,
    val weight: Int = 1,
)

data class TestCasePublic(
    val input: String,
    val expectedOutput: String,
    val explanation: String?,
)

data class VerificationResult(
    val allPassed: Boolean,
    val passedCount: Int,
    val totalCount: Int,
    val failureSummary: String?,
)
