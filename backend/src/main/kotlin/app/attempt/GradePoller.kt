package app.attempt

import app.job.JobType
import app.job.JobWorkerSupport
import app.problem.ProblemRepository
import app.review.ReviewSchedulingService
import app.sandbox.SandboxExecuteRequest
import app.sandbox.SandboxExecutor
import app.sandbox.SandboxLimits
import app.sandbox.SandboxStatusMapping
import app.sandbox.SandboxTestCase
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

@Component
class GradePoller(
    private val support: JobWorkerSupport,
    private val attemptRepo: AttemptRepository,
    private val problemRepo: ProblemRepository,
    private val sandbox: SandboxExecutor,
    private val reviewScheduling: ReviewSchedulingService,
    private val clock: Clock,
    @Value("\${app.jobs.lease-seconds:60}") private val leaseSeconds: Long,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val workerId = "grade-${UUID.randomUUID().toString().take(8)}"

    @Scheduled(fixedDelayString = "\${app.jobs.grade-poll-delay-ms:500}")
    fun poll() {
        val job = support.leaseNext(JobType.GRADE_ATTEMPT, workerId, leaseSeconds) ?: return
        val attemptId = UUID.fromString(job.payload["attemptId"] as String)
        try {
            // 외부 IO(sandbox)는 트랜잭션 밖에서 수행
            val result = runSandbox(attemptId)
            applyResult(attemptId, result)
            support.markSucceeded(
                job.id,
                mapOf(
                    "attemptId" to attemptId.toString(),
                    "status" to result.status,
                    "passedCases" to result.passedCount,
                    "totalCases" to result.totalCount,
                    "runtimeMsMax" to result.maxRuntimeMs,
                    "memoryKbMax" to result.maxMemoryKb,
                ),
            )
        } catch (e: app.common.exception.SandboxUnavailableException) {
            log.warn("Sandbox unavailable for attempt $attemptId", e)
            support.markFailed(job.id, "SANDBOX_UNAVAILABLE", e.message)
        } catch (e: Exception) {
            log.error("Grade job failed for attempt $attemptId", e)
            support.markFailed(job.id, "SYSTEM_ERROR", e.message)
        }
    }

    private fun runSandbox(attemptId: UUID): app.sandbox.SandboxExecuteResult {
        val attempt = attemptRepo.findById(attemptId).orElseThrow()
        val problem = problemRepo.findById(attempt.problemId).orElseThrow()
        val cases = problem.testCases.mapIndexed { i, tc ->
            SandboxTestCase(
                index = i,
                stdin = tc.stdin,
                expectedStdout = tc.expected_stdout,
                hidden = tc.hidden,
                weight = tc.weight,
                label = tc.label,
            )
        }
        return sandbox.execute(
            SandboxExecuteRequest(
                attemptId = attempt.id,
                language = attempt.language,
                code = attempt.code,
                testCases = cases,
                limits = SandboxLimits(
                    timeLimitMs = problem.timeLimitMs,
                    memoryLimitKb = problem.memoryLimitKb,
                ),
            )
        )
    }

    @Transactional
    fun applyResult(attemptId: UUID, result: app.sandbox.SandboxExecuteResult) {
        val attempt = attemptRepo.findById(attemptId).orElseThrow()
        val status = AttemptStatus.valueOf(result.status)
        attempt.status = status.name
        attempt.passedCases = result.passedCount.toShort()
        attempt.totalCases = result.totalCount.toShort()
        attempt.runtimeMsMax = result.maxRuntimeMs
        attempt.memoryKbMax = result.maxMemoryKb
        attempt.verdictSummary = "${result.status} ${result.passedCount}/${result.totalCount}"
        attempt.judgedAt = Instant.now(clock)
        attempt.judgeResult = JudgeResultRecord(
            compileLog = result.compile.stderr,
            judgeVersion = result.judgeVersion,
            cases = result.cases.map { c ->
                AttemptCaseResultRecord(
                    index = c.index,
                    verdict = SandboxStatusMapping.toCaseVerdict(c.status),
                    runtimeMs = c.runtimeMs,
                    memoryKb = c.memoryKb,
                    hidden = problemHidden(attempt.problemId, c.index),
                    stdinPreview = c.stdinPreview,
                    expectedStdoutPreview = c.expectedStdoutPreview,
                    actualStdoutPreview = c.actualStdoutPreview,
                    stderrPreview = c.stderrPreview,
                    truncated = c.stdoutTruncated || c.stderrTruncated,
                )
            },
        )
        attemptRepo.save(attempt)

        // 첫 정답 시 복습 카드 생성
        if (status == AttemptStatus.ACCEPTED) {
            val card = reviewScheduling.createCardOnFirstAccept(
                attempt.userId, attempt.problemId, attempt.id, attempt.code,
            )
            if (attempt.reviewCardId == null) {
                attempt.reviewCardId = card.id
                attemptRepo.save(attempt)
            }
        }
    }

    private fun problemHidden(problemId: UUID, caseIndex: Int): Boolean {
        val problem = problemRepo.findById(problemId).orElse(null) ?: return false
        return problem.testCases.getOrNull(caseIndex)?.hidden ?: false
    }
}
