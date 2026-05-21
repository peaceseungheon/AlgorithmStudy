package app.ai

import app.ai.exceptions.LLMBudgetExceededException
import app.ai.exceptions.LLMCallFailedException
import app.ai.exceptions.ProblemGenerationFailedException
import app.attempt.AttemptRepository
import app.common.exception.AttemptNotFoundException
import app.common.exception.ProblemNotFoundException
import app.job.AiJobException
import app.job.AiJobProcessor
import app.job.Job
import app.job.JobType
import app.problem.ProblemRepository
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * AiPoller가 사용하는 AI 잡 처리 구현체 (spring-developer 소유: 통합 지점).
 * Job.payload로부터 attempt/problem 데이터를 모아 ai-integration-engineer의
 * Hint/Review/Generation 서비스를 호출하고, OpenAPI Job.result 스키마에 맞는 Map을 반환한다.
 */
@Component
class AiJobProcessorImpl(
    private val hintService: HintService,
    private val reviewService: ReviewService,
    private val generationService: GenerationService,
    private val attemptRepo: AttemptRepository,
    private val problemRepo: ProblemRepository,
) : AiJobProcessor {

    override fun supports(type: JobType): Boolean =
        type == JobType.AI_REVIEW || type == JobType.AI_HINT || type == JobType.AI_GENERATE_PROBLEM

    override fun process(job: Job): Map<String, Any?> = try {
        when (JobType.valueOf(job.type)) {
            JobType.AI_REVIEW -> processReview(job)
            JobType.AI_HINT -> processHint(job)
            JobType.AI_GENERATE_PROBLEM -> processGenerate(job)
            else -> throw AiJobException("INVALID_PAYLOAD", "지원하지 않는 잡 타입: ${job.type}")
        }
    } catch (e: LLMBudgetExceededException) {
        throw AiJobException("AI_BUDGET_EXCEEDED", e.message ?: "예산 초과")
    } catch (e: LLMCallFailedException) {
        throw AiJobException(e.errorCode, e.message ?: "AI 호출 실패")
    } catch (e: ProblemGenerationFailedException) {
        throw AiJobException("AI_PROVIDER_ERROR", e.message ?: "문제 생성 실패")
    }

    private fun processReview(job: Job): Map<String, Any?> {
        val attemptId = uuid(job.payload["attemptId"])
        val attempt = attemptRepo.findById(attemptId).orElseThrow { AttemptNotFoundException(attemptId) }
        val problem = problemRepo.findById(attempt.problemId).orElseThrow { ProblemNotFoundException(attempt.problemId) }
        val result = reviewService.reviewCode(
            ReviewInput(
                userId = job.userId,
                attemptId = attempt.id,
                problemId = problem.id,
                problemTitle = problem.title,
                problemDescriptionMd = problem.descriptionMd,
                language = attempt.language,
                code = attempt.code,
                passedCases = attempt.passedCases?.toInt() ?: 0,
                totalCases = attempt.totalCases?.toInt() ?: 0,
                runtimeMsMax = attempt.runtimeMsMax,
                memoryKbMax = attempt.memoryKbMax,
            )
        )
        return mapOf(
            "aiInteractionId" to result.aiInteractionId.toString(),
            "review" to mapOf(
                "complexity" to mapOf("time" to result.complexity.time, "space" to result.complexity.space),
                "improvements" to result.improvements.map { mapOf("title" to it.title, "detailMd" to it.detailMd) },
                "variants" to result.variants.map {
                    mapOf("title" to it.title, "difficulty" to it.difficulty, "reason" to it.reason)
                },
            ),
        )
    }

    private fun processHint(job: Job): Map<String, Any?> {
        val attemptId = uuid(job.payload["attemptId"])
        val hintLevel = (job.payload["hintLevel"] as Number).toInt()
        val attempt = attemptRepo.findById(attemptId).orElseThrow { AttemptNotFoundException(attemptId) }
        val problem = problemRepo.findById(attempt.problemId).orElseThrow { ProblemNotFoundException(attempt.problemId) }
        val result = hintService.generateHint(
            HintInput(
                userId = job.userId,
                attemptId = attempt.id,
                hintLevel = hintLevel,
                problemId = problem.id,
                problemTitle = problem.title,
                problemDescriptionMd = problem.descriptionMd,
                language = attempt.language,
                userCode = attempt.code,
                judgeResultSummary = attempt.verdictSummary,
            )
        )
        // 힌트 사용 단계 누적 (FSRS 평가 반영). 더 높은 단계에 도달했을 때만 갱신.
        val newUsed = maxOf(attempt.usedHintLevels.toInt(), result.level).coerceAtMost(3)
        if (newUsed != attempt.usedHintLevels.toInt()) {
            attempt.usedHintLevels = newUsed.toShort()
            attemptRepo.save(attempt)
        }
        return mapOf(
            "aiInteractionId" to result.aiInteractionId.toString(),
            "hint" to mapOf("level" to result.level, "text" to result.text),
            "usedHintLevels" to newUsed,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun processGenerate(job: Job): Map<String, Any?> {
        val tagSlugs = (job.payload["tagSlugs"] as? List<String>) ?: emptyList()
        val difficulty = job.payload["difficulty"] as String
        val language = job.payload["language"] as? String
        val avoidTitles = (job.payload["avoidTitles"] as? List<String>) ?: emptyList()
        val result = generationService.generateProblem(
            GenerateInput(job.userId, tagSlugs, difficulty, language, avoidTitles)
        )
        val p = result.preview
        val hiddenCount = p.testCases.count { it.hidden }
        return mapOf(
            "aiInteractionId" to result.aiInteractionId.toString(),
            "preview" to mapOf(
                "title" to p.title,
                "descriptionMd" to p.descriptionMd,
                "difficulty" to p.difficulty,
                "languageHints" to p.languageHints,
                "examples" to p.examples.map {
                    mapOf("stdin" to it.input, "expectedStdout" to it.expectedOutput, "weight" to 1, "label" to it.explanation)
                },
                "hiddenTestSummary" to mapOf(
                    "count" to hiddenCount,
                    "totalWeight" to p.testCases.filter { it.hidden }.sumOf { it.weight },
                ),
                "constraintsMd" to p.constraintsMd,
                "expectedComplexity" to p.expectedComplexity,
                "suggestedTagSlugs" to p.suggestedTagSlugs,
            ),
        )
    }

    private fun uuid(v: Any?): UUID = UUID.fromString(v as String)
}
