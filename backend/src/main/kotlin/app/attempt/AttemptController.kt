package app.attempt

import app.ai.AiJobFacade
import app.attempt.dto.AttemptDetail
import app.attempt.dto.AttemptSubmitRequest
import app.attempt.dto.AttemptSummary
import app.attempt.dto.JobAcceptedAttempt
import app.attempt.dto.JudgeResultView
import app.common.response.ApiEnvelope
import app.common.response.PaginationMeta
import app.common.security.SecurityContext
import app.job.JobAcceptedAi
import app.problem.ProblemRepository
import jakarta.validation.Valid
import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

data class AiHintRequest(val hintLevel: Int, val currentCode: String? = null)

@RestController
@RequestMapping("/attempts")
class AttemptController(
    private val service: AttemptService,
    private val problemRepo: ProblemRepository,
    private val aiJobFacade: AiJobFacade,
) {

    @PostMapping
    fun submit(@Valid @RequestBody req: AttemptSubmitRequest): ResponseEntity<ApiEnvelope<JobAcceptedAttempt>> {
        val userId = SecurityContext.currentUser().userId
        val result = service.submit(userId, req.problemId, req.language, req.code, req.reviewCardId)
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(
            ApiEnvelope.success(
                JobAcceptedAttempt(result.job.id, result.attempt.id, "/api/jobs/${result.job.id}")
            )
        )
    }

    @GetMapping
    fun list(
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
        @RequestParam(required = false) problemId: UUID?,
    ): ApiEnvelope<List<AttemptSummary>> {
        val userId = SecurityContext.currentUser().userId
        val result = service.list(userId, problemId, PageRequest.of(page, size))
        val titles = problemRepo.findAllById(result.content.map { it.problemId }).associate { it.id to it.title }
        val summaries = result.content.map { AttemptSummary.from(it, titles[it.problemId]) }
        val meta = PaginationMeta(result.number, result.size, result.totalElements)
        return ApiEnvelope.success(summaries, mapOf("page" to meta.page, "size" to meta.size, "total" to meta.total))
    }

    @GetMapping("/{attemptId}")
    fun get(@PathVariable attemptId: UUID): ApiEnvelope<AttemptDetail> {
        val userId = SecurityContext.currentUser().userId
        val attempt = service.findForUser(userId, attemptId)
        val title = problemRepo.findById(attempt.problemId).map { it.title }.orElse(null)
        val judgeView = attempt.judgeResult?.let { jr ->
            JudgeResultView(
                compileLog = jr.compileLog,
                cases = jr.cases.map(AttemptDetail::maskCase),
                judgeVersion = jr.judgeVersion,
            )
        }
        return ApiEnvelope.success(
            AttemptDetail(
                summary = AttemptSummary.from(attempt, title),
                code = attempt.code,
                judgeResult = judgeView,
            )
        )
    }

    @PostMapping("/{attemptId}/ai-review")
    fun aiReview(@PathVariable attemptId: UUID): ResponseEntity<ApiEnvelope<JobAcceptedAi>> {
        val userId = SecurityContext.currentUser().userId
        service.requireAccepted(userId, attemptId)
        val job = aiJobFacade.enqueueReview(userId, attemptId)
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(
            ApiEnvelope.success(JobAcceptedAi(job.id, "/api/jobs/${job.id}"))
        )
    }

    @PostMapping("/{attemptId}/ai-hint")
    fun aiHint(
        @PathVariable attemptId: UUID,
        @RequestBody req: AiHintRequest,
    ): ResponseEntity<ApiEnvelope<JobAcceptedAi>> {
        val userId = SecurityContext.currentUser().userId
        require(req.hintLevel in 1..3) { "hintLevel must be 1, 2, or 3" }
        service.findForUser(userId, attemptId)
        val job = aiJobFacade.enqueueHint(userId, attemptId, req.hintLevel)
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(
            ApiEnvelope.success(JobAcceptedAi(job.id, "/api/jobs/${job.id}"))
        )
    }
}
