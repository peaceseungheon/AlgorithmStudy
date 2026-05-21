package app.job

import app.common.exception.JobNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

@Service
class JobService(
    private val jobRepo: JobRepository,
    private val clock: Clock,
) {

    @Transactional
    fun enqueue(userId: UUID, type: JobType, payload: Map<String, Any?>): Job =
        jobRepo.save(
            Job(
                type = type.name,
                status = JobStatusEnum.PENDING.name,
                userId = userId,
                payload = payload,
                createdAt = Instant.now(clock),
            )
        )

    @Transactional(readOnly = true)
    fun getForUser(userId: UUID, jobId: UUID): Job {
        val job = jobRepo.findById(jobId).orElseThrow { JobNotFoundException(jobId) }
        if (job.userId != userId) throw JobNotFoundException(jobId)
        return job
    }
}
