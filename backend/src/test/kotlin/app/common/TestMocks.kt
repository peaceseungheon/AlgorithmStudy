package app.common

import app.ai.TestCaseAll
import app.ai.VerificationResult
import app.sandbox.SandboxCompileInfo
import app.sandbox.SandboxExecuteRequest
import app.sandbox.SandboxExecuteResult
import app.sandbox.SandboxExecutor
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.time.Instant
import app.ai.SandboxExecutor as AiSandboxExecutor

/**
 * test 프로파일용 SandboxExecutor: 모든 케이스를 통과 처리(ACCEPTED) 반환.
 * 실제 sandbox-runner 호출 없이 통합 테스트가 채점 흐름을 검증할 수 있게 한다.
 */
@TestConfiguration
class TestMocks {

    @Bean
    @Primary
    fun mockSandboxExecutor(): SandboxExecutor = object : SandboxExecutor {
        override fun execute(req: SandboxExecuteRequest): SandboxExecuteResult {
            val now = Instant.now()
            val cases = req.testCases.map { tc ->
                app.sandbox.SandboxCaseResult(
                    index = tc.index,
                    label = tc.label,
                    status = "PASS",
                    runtimeMs = 10,
                    memoryKb = 12000,
                    exitCode = 0,
                    stdinPreview = tc.stdin,
                    expectedStdoutPreview = tc.expectedStdout,
                    actualStdoutPreview = tc.expectedStdout,
                    stderrPreview = "",
                    stdoutTruncated = false,
                    stderrTruncated = false,
                )
            }
            return SandboxExecuteResult(
                attemptId = req.attemptId,
                language = req.language,
                judgeVersion = "mock-sandbox@test",
                status = "ACCEPTED",
                passedCount = cases.size,
                totalCount = cases.size,
                maxRuntimeMs = 10,
                maxMemoryKb = 12000,
                compile = SandboxCompileInfo(false, true, 0, ""),
                cases = cases,
                startedAt = now,
                finishedAt = now,
            )
        }

        override fun isHealthy() = true
    }

    /** GenerationService가 의존하는 app.ai.SandboxExecutor — 항상 통과 처리. */
    @Bean
    @Primary
    fun mockAiSandboxExecutor(): AiSandboxExecutor = object : AiSandboxExecutor {
        override fun executeAndVerify(
            language: String,
            code: String,
            testCases: List<TestCaseAll>,
            timeLimitMs: Int,
            memoryLimitKb: Int,
        ): VerificationResult = VerificationResult(
            allPassed = true,
            passedCount = testCases.size,
            totalCount = testCases.size,
            failureSummary = null,
        )
    }
}
