package app.attempt

import app.common.exception.AttemptNotAcceptedException
import app.common.exception.AttemptNotFoundException
import app.common.exception.ProblemNotFoundException
import app.job.Job
import app.job.JobService
import app.job.JobType
import app.problem.ProblemRepository
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class SubmitResult(val attempt: Attempt, val job: Job)

@Service
class AttemptService(
    private val attemptRepo: AttemptRepository,
    private val problemRepo: ProblemRepository,
    private val jobService: JobService,
    private val clock: Clock,
) {

    @Transactional
    fun submit(userId: UUID, problemId: UUID, language: String, code: String, reviewCardId: UUID?): SubmitResult {
        if (!problemRepo.existsById(problemId)) throw ProblemNotFoundException(problemId)
        val attempt = attemptRepo.save(
            Attempt(
                userId = userId,
                problemId = problemId,
                reviewCardId = reviewCardId,
                language = language,
                code = code,
                codeHash = sha256(code),
                status = AttemptStatus.SUBMITTED.name,
                submittedAt = Instant.now(clock),
            )
        )
        val job = jobService.enqueue(
            userId, JobType.GRADE_ATTEMPT,
            mapOf("attemptId" to attempt.id.toString()),
        )
        return SubmitResult(attempt, job)
    }

    @Transactional(readOnly = true)
    fun findForUser(userId: UUID, attemptId: UUID): Attempt {
        val attempt = attemptRepo.findById(attemptId).orElseThrow { AttemptNotFoundException(attemptId) }
        if (attempt.userId != userId) throw AttemptNotFoundException(attemptId)
        return attempt
    }

    @Transactional(readOnly = true)
    fun list(userId: UUID, problemId: UUID?, pageable: Pageable): Page<Attempt> =
        if (problemId != null) attemptRepo.findByUserIdAndProblemIdOrderBySubmittedAtDesc(userId, problemId, pageable)
        else attemptRepo.findByUserIdOrderBySubmittedAtDesc(userId, pageable)

    @Transactional(readOnly = true)
    fun requireAccepted(userId: UUID, attemptId: UUID): Attempt {
        val attempt = findForUser(userId, attemptId)
        if (attempt.status != AttemptStatus.ACCEPTED.name) throw AttemptNotAcceptedException()
        return attempt
    }

    private fun sha256(input: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
