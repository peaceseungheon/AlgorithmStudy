package app.attempt.dto

import app.attempt.Attempt
import app.attempt.AttemptCaseResultRecord
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

data class AttemptSubmitRequest(
    val problemId: UUID,
    val language: String,
    @field:NotBlank @field:Size(min = 1, max = 100000) val code: String,
    val reviewCardId: UUID? = null,
)

data class JobAcceptedAttempt(
    val jobId: UUID,
    val attemptId: UUID,
    val statusUrl: String,
)

data class AttemptSummary(
    val id: UUID,
    val problemId: UUID,
    val problemTitle: String?,
    val language: String,
    val status: String,
    val verdictSummary: String?,
    val passedCases: Int?,
    val totalCases: Int?,
    val runtimeMsMax: Int?,
    val memoryKbMax: Int?,
    val usedHintLevels: Int,
    val submittedAt: Instant,
    val judgedAt: Instant?,
) {
    companion object {
        fun from(a: Attempt, problemTitle: String? = null) = AttemptSummary(
            id = a.id,
            problemId = a.problemId,
            problemTitle = problemTitle,
            language = a.language,
            status = a.status,
            verdictSummary = a.verdictSummary,
            passedCases = a.passedCases?.toInt(),
            totalCases = a.totalCases?.toInt(),
            runtimeMsMax = a.runtimeMsMax,
            memoryKbMax = a.memoryKbMax,
            usedHintLevels = a.usedHintLevels.toInt(),
            submittedAt = a.submittedAt,
            judgedAt = a.judgedAt,
        )
    }
}

data class AttemptCaseView(
    val index: Int,
    val verdict: String,
    val runtimeMs: Int,
    val memoryKb: Int,
    val hidden: Boolean,
    val stdinPreview: String,
    val expectedStdoutPreview: String,
    val actualStdoutPreview: String,
    val stderrPreview: String,
    val truncated: Boolean,
)

data class JudgeResultView(
    val compileLog: String,
    val cases: List<AttemptCaseView>,
    val judgeVersion: String,
)

data class AttemptDetail(
    val summary: AttemptSummary,
    val code: String,
    val judgeResult: JudgeResultView?,
) {
    companion object {
        /** hidden 케이스는 미리보기 필드를 마스킹한다. */
        fun maskCase(c: AttemptCaseResultRecord) = AttemptCaseView(
            index = c.index,
            verdict = c.verdict,
            runtimeMs = c.runtimeMs,
            memoryKb = c.memoryKb,
            hidden = c.hidden,
            stdinPreview = if (c.hidden) "" else c.stdinPreview,
            expectedStdoutPreview = if (c.hidden) "" else c.expectedStdoutPreview,
            actualStdoutPreview = if (c.hidden) "" else c.actualStdoutPreview,
            stderrPreview = if (c.hidden) "" else c.stderrPreview,
            truncated = c.truncated,
        )
    }
}
