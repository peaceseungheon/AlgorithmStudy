package app.job

import app.common.response.ApiEnvelope
import app.common.security.SecurityContext
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.util.UUID

data class JobResponse(
    val jobId: UUID,
    val type: String,
    val status: String,
    val attemptCount: Int,
    val createdAt: Instant,
    val startedAt: Instant?,
    val completedAt: Instant?,
    val result: Map<String, Any?>?,
    val error: ErrorBlock?,
) {
    data class ErrorBlock(val code: String?, val message: String?)
}

@RestController
@RequestMapping("/jobs")
class JobController(private val service: JobService) {

    @GetMapping("/{jobId}")
    fun get(@PathVariable jobId: UUID): ApiEnvelope<JobResponse> {
        val userId = SecurityContext.currentUser().userId
        val job = service.getForUser(userId, jobId)
        val error = if (job.errorCode != null || job.errorMessage != null) {
            JobResponse.ErrorBlock(job.errorCode, job.errorMessage)
        } else null
        return ApiEnvelope.success(
            JobResponse(
                jobId = job.id,
                type = job.type,
                status = job.status,
                attemptCount = job.attemptCount.toInt(),
                createdAt = job.createdAt,
                startedAt = job.startedAt,
                completedAt = job.completedAt,
                result = job.result,
                error = error,
            )
        )
    }
}
