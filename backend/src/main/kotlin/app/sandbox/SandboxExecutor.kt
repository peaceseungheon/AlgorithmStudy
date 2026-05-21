package app.sandbox

import com.fasterxml.jackson.databind.PropertyNamingStrategies
import com.fasterxml.jackson.databind.annotation.JsonNaming
import java.time.Instant
import java.util.UUID

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class SandboxTestCase(
    val index: Int,
    val stdin: String,
    val expectedStdout: String,
    val hidden: Boolean = false,
    val weight: Int = 1,
    val label: String? = null,
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class SandboxLimits(
    val timeLimitMs: Int,
    val memoryLimitKb: Int,
    val compileTimeLimitMs: Int = 10_000,
    val outputLimitBytes: Int = 65_536,
    val pidsLimit: Int = 64,
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class SandboxOptions(
    val stopOnFirstFailure: Boolean = false,
    val compareMode: String = "trim_trailing_whitespace",
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class SandboxExecuteRequest(
    val attemptId: UUID,
    val language: String,
    val code: String,
    val testCases: List<SandboxTestCase>,
    val limits: SandboxLimits,
    val options: SandboxOptions = SandboxOptions(),
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class SandboxCompileInfo(
    val performed: Boolean,
    val success: Boolean,
    val durationMs: Int,
    val stderr: String,
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class SandboxCaseResult(
    val index: Int,
    val label: String?,
    val status: String,
    val runtimeMs: Int,
    val memoryKb: Int,
    val exitCode: Int,
    val stdinPreview: String,
    val expectedStdoutPreview: String,
    val actualStdoutPreview: String,
    val stderrPreview: String,
    val stdoutTruncated: Boolean,
    val stderrTruncated: Boolean,
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class SandboxExecuteResult(
    val attemptId: UUID,
    val language: String,
    val judgeVersion: String,
    val status: String,
    val passedCount: Int,
    val totalCount: Int,
    val maxRuntimeMs: Int,
    val maxMemoryKb: Int,
    val compile: SandboxCompileInfo,
    val cases: List<SandboxCaseResult>,
    val startedAt: Instant,
    val finishedAt: Instant,
)

object SandboxStatusMapping {
    fun toCaseVerdict(caseStatus: String): String = when (caseStatus) {
        "PASS" -> "AC"
        "WRONG_ANSWER" -> "WA"
        "TIMEOUT" -> "TLE"
        "MEMORY_LIMIT" -> "MLE"
        else -> "RE"
    }
}

interface SandboxExecutor {
    fun execute(req: SandboxExecuteRequest): SandboxExecuteResult
    fun isHealthy(): Boolean
}
