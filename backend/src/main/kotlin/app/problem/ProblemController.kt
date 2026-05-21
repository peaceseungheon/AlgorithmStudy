package app.problem

import app.ai.AiJobFacade
import app.common.response.ApiEnvelope
import app.common.response.PaginationMeta
import app.common.security.SecurityContext
import app.job.JobAcceptedAi
import app.problem.dto.ProblemCreateRequest
import app.problem.dto.ProblemDetail
import app.problem.dto.ProblemSummary
import app.problem.dto.TagDto
import jakarta.validation.Valid
import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

data class AiGenerateProblemRequest(
    val tagSlugs: List<String>,
    val difficulty: String,
    val language: String? = null,
    val avoidTitles: List<String> = emptyList(),
)

@RestController
@RequestMapping("/problems")
class ProblemController(
    private val service: ProblemService,
    private val aiJobFacade: AiJobFacade,
) {

    @GetMapping
    fun list(
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ApiEnvelope<List<ProblemSummary>> {
        val userId = SecurityContext.currentUser().userId
        val result = service.list(PageRequest.of(page, size))
        val summaries = result.content.map { p ->
            ProblemSummary(
                id = p.id,
                title = p.title,
                difficulty = p.difficulty,
                source = p.source,
                tags = service.tagsOf(p.id).map(TagDto::from),
                hasReviewCard = service.hasReviewCard(userId, p.id),
                createdAt = p.createdAt,
            )
        }
        val meta = PaginationMeta(result.number, result.size, result.totalElements)
        return ApiEnvelope.success(summaries, mapOf("page" to meta.page, "size" to meta.size, "total" to meta.total))
    }

    @GetMapping("/{problemId}")
    fun get(@PathVariable problemId: UUID): ApiEnvelope<ProblemDetail> {
        val problem = service.findById(problemId)
        return ApiEnvelope.success(ProblemDetail.from(problem, service.tagsOf(problemId)))
    }

    @PostMapping
    fun create(@Valid @RequestBody req: ProblemCreateRequest): ResponseEntity<ApiEnvelope<ProblemDetail>> {
        val userId = SecurityContext.currentUser().userId
        val problem = service.create(userId, req)
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ApiEnvelope.success(ProblemDetail.from(problem, service.tagsOf(problem.id))))
    }

    @PutMapping("/{problemId}")
    fun update(
        @PathVariable problemId: UUID,
        @Valid @RequestBody req: ProblemCreateRequest,
    ): ApiEnvelope<ProblemDetail> {
        val userId = SecurityContext.currentUser().userId
        val problem = service.update(userId, problemId, req)
        return ApiEnvelope.success(ProblemDetail.from(problem, service.tagsOf(problemId)))
    }

    @DeleteMapping("/{problemId}")
    fun delete(@PathVariable problemId: UUID): ResponseEntity<Void> {
        service.delete(problemId)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }

    @PostMapping("/ai-generate")
    fun aiGenerate(@RequestBody req: AiGenerateProblemRequest): ResponseEntity<ApiEnvelope<JobAcceptedAi>> {
        val userId = SecurityContext.currentUser().userId
        val job = aiJobFacade.enqueueGenerate(userId, req.tagSlugs, req.difficulty, req.language, req.avoidTitles)
        return ResponseEntity.status(HttpStatus.ACCEPTED)
            .body(ApiEnvelope.success(JobAcceptedAi(job.id, "/api/jobs/${job.id}")))
    }
}
