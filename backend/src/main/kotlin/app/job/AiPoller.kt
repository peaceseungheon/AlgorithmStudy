package app.job

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.util.UUID

@Component
class AiPoller(
    private val support: JobWorkerSupport,
    private val processors: ObjectProvider<AiJobProcessor>,
    @Value("\${app.jobs.lease-seconds:60}") private val leaseSeconds: Long,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val workerId = "ai-${UUID.randomUUID().toString().take(8)}"
    private val aiTypes = listOf(JobType.AI_REVIEW, JobType.AI_HINT, JobType.AI_GENERATE_PROBLEM)

    @Scheduled(fixedDelayString = "\${app.jobs.ai-poll-delay-ms:1000}")
    fun poll() {
        for (type in aiTypes) {
            val job = support.leaseNext(type, workerId, leaseSeconds) ?: continue
            handle(job, type)
            return // 한 사이클에 한 잡만 처리
        }
    }

    private fun handle(job: Job, type: JobType) {
        val processor = processors.orderedStream().filter { it.supports(type) }.findFirst().orElse(null)
        if (processor == null) {
            log.warn("No AiJobProcessor registered for type=$type, job=${job.id}")
            support.markFailed(job.id, "AI_PROVIDER_ERROR", "AI 서비스가 아직 준비되지 않았습니다")
            return
        }
        try {
            val result = processor.process(job)
            support.markSucceeded(job.id, result)
        } catch (e: AiJobException) {
            support.markFailed(job.id, e.errorCode, e.message)
        } catch (e: Exception) {
            log.error("AI job ${job.id} failed", e)
            support.markFailed(job.id, "AI_PROVIDER_ERROR", e.message)
        }
    }
}
