package app.ai

import app.job.Job
import app.job.JobService
import app.job.JobType
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * AI 잡 enqueue 진입점. 실제 AI 서비스 호출은 AiPoller(워커)가 담당.
 * 이 facade는 JobService만 의존하므로 ai-integration-engineer의 서비스 구현과 무관하게 컴파일된다.
 */
@Component
class AiJobFacade(private val jobService: JobService) {

    fun enqueueReview(userId: UUID, attemptId: UUID): Job =
        jobService.enqueue(
            userId, JobType.AI_REVIEW,
            mapOf("attemptId" to attemptId.toString(), "promptVersion" to "review-v1"),
        )

    fun enqueueHint(userId: UUID, attemptId: UUID, hintLevel: Int): Job =
        jobService.enqueue(
            userId, JobType.AI_HINT,
            mapOf("attemptId" to attemptId.toString(), "hintLevel" to hintLevel, "promptVersion" to "hint-v1"),
        )

    fun enqueueGenerate(
        userId: UUID,
        tagSlugs: List<String>,
        difficulty: String,
        language: String?,
        avoidTitles: List<String>,
    ): Job =
        jobService.enqueue(
            userId, JobType.AI_GENERATE_PROBLEM,
            mapOf(
                "tagSlugs" to tagSlugs,
                "difficulty" to difficulty,
                "language" to language,
                "avoidTitles" to avoidTitles,
                "promptVersion" to "generate-v1",
            ),
        )
}
