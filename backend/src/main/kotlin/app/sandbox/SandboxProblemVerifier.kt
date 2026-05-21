package app.sandbox

import app.ai.SandboxExecutor as AiSandboxExecutor
import app.ai.TestCaseAll
import app.ai.VerificationResult
import org.springframework.context.annotation.Primary
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * Bridges the narrow `app.ai.SandboxExecutor` (used by GenerationService) to the
 * full-featured `app.sandbox.SandboxExecutor` (used by attempt grading).
 *
 * GenerationService only needs "did all test cases pass?". We synthesize a fresh
 * UUID for `attemptId` because AI-generated problems do not yet have an Attempt row.
 *
 * NOTE: this depends on app.sandbox.SandboxExecutor + SandboxExecuteRequest/Result
 * being on the classpath (sandbox-engineer's module). If those are not yet wired,
 * this @Component will fail to construct and GenerationService will not be available.
 * Tests that don't need the bridge can mock `app.ai.SandboxExecutor` directly.
 */
@Component
@Primary
@Profile("!test")
class SandboxProblemVerifier(
    private val sandbox: SandboxExecutor,
) : AiSandboxExecutor {

    override fun executeAndVerify(
        language: String,
        code: String,
        testCases: List<TestCaseAll>,
        timeLimitMs: Int,
        memoryLimitKb: Int,
    ): VerificationResult {
        val cases = testCases.mapIndexed { i, t ->
            SandboxTestCase(
                index = i,
                stdin = t.input,
                expectedStdout = t.expectedOutput,
                hidden = t.hidden,
                weight = t.weight,
                label = null,
            )
        }
        val req = SandboxExecuteRequest(
            attemptId = UUID.randomUUID(),
            language = language,
            code = code,
            testCases = cases,
            limits = SandboxLimits(timeLimitMs = timeLimitMs, memoryLimitKb = memoryLimitKb),
            options = SandboxOptions(stopOnFirstFailure = true),
        )
        val result = sandbox.execute(req)
        val firstFail = result.cases.firstOrNull { it.status != "PASS" }
        return VerificationResult(
            allPassed = result.passedCount == result.totalCount && result.totalCount > 0,
            passedCount = result.passedCount,
            totalCount = result.totalCount,
            failureSummary = firstFail?.let {
                "case ${it.index} ${it.status} runtime=${it.runtimeMs}ms exit=${it.exitCode}"
            },
        )
    }
}
