package app.job

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * 잡 lease/완료/실패 처리를 짧은 트랜잭션으로 분리하는 헬퍼.
 * 외부 IO(sandbox/LLM)는 이 트랜잭션 밖에서 수행한다.
 */
@Component
class JobWorkerSupport(
    private val jobRepo: JobRepository,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun leaseNext(type: JobType, workerId: String, leaseSeconds: Long): Job? {
        val job = jobRepo.lockNextPending(type.name) ?: return null
        val now = Instant.now(clock)
        job.status = JobStatusEnum.RUNNING.name
        job.startedAt = now
        job.attemptCount = (job.attemptCount + 1).toShort()
        job.leaseUntil = now.plus(Duration.ofSeconds(leaseSeconds))
        job.workerId = workerId
        return jobRepo.save(job)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun markSucceeded(jobId: UUID, result: Map<String, Any?>) {
        val job = jobRepo.findById(jobId).orElse(null) ?: return
        job.status = JobStatusEnum.SUCCEEDED.name
        job.result = result
        job.completedAt = Instant.now(clock)
        job.leaseUntil = null
        jobRepo.save(job)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun markFailed(jobId: UUID, errorCode: String, errorMessage: String?) {
        val job = jobRepo.findById(jobId).orElse(null) ?: return
        job.status = JobStatusEnum.FAILED.name
        job.errorCode = errorCode
        job.errorMessage = errorMessage?.take(2000)
        job.completedAt = Instant.now(clock)
        job.leaseUntil = null
        jobRepo.save(job)
    }
}
