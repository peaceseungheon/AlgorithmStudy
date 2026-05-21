package app.problem

import app.common.exception.ConflictException
import app.common.exception.ProblemNotFoundException
import app.problem.dto.ProblemCreateRequest
import app.review.ReviewCardRepository
import app.tag.Tag
import app.tag.TagRepository
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

@Service
class ProblemService(
    private val repo: ProblemRepository,
    private val problemTagRepo: ProblemTagRepository,
    private val tagRepo: TagRepository,
    private val reviewCardRepo: ReviewCardRepository,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun list(pageable: Pageable): Page<Problem> = repo.findAllByOrderByCreatedAtDesc(pageable)

    @Transactional(readOnly = true)
    fun findById(id: UUID): Problem =
        repo.findById(id).orElseThrow { ProblemNotFoundException(id) }

    @Transactional(readOnly = true)
    fun tagsOf(problemId: UUID): List<Tag> {
        val tagIds = problemTagRepo.findAllByIdProblemId(problemId).map { it.id.tagId }
        if (tagIds.isEmpty()) return emptyList()
        return tagRepo.findAllById(tagIds)
    }

    @Transactional(readOnly = true)
    fun hasReviewCard(userId: UUID, problemId: UUID): Boolean =
        reviewCardRepo.existsByUserIdAndProblemId(userId, problemId)

    @Transactional
    fun create(userId: UUID, req: ProblemCreateRequest): Problem {
        val now = Instant.now(clock)
        val problem = repo.save(
            Problem(
                title = req.title,
                descriptionMd = req.descriptionMd,
                difficulty = req.difficulty,
                source = req.source,
                languageHints = req.languageHints.toMutableList(),
                testCases = req.testCases.map { it.toRecord() }.toMutableList(),
                timeLimitMs = req.timeLimitMs,
                memoryLimitKb = req.memoryLimitKb,
                constraintsMd = req.constraintsMd,
                expectedComplexity = req.expectedComplexity,
                createdByUserId = userId,
                aiGenerationId = req.aiInteractionId,
                createdAt = now,
                updatedAt = now,
            )
        )
        linkTags(problem.id, req.tagSlugs)
        return problem
    }

    @Transactional
    fun update(userId: UUID, id: UUID, req: ProblemCreateRequest): Problem {
        val problem = findById(id)
        problem.title = req.title
        problem.descriptionMd = req.descriptionMd
        problem.difficulty = req.difficulty
        problem.source = req.source
        problem.languageHints = req.languageHints.toMutableList()
        problem.testCases = req.testCases.map { it.toRecord() }.toMutableList()
        problem.timeLimitMs = req.timeLimitMs
        problem.memoryLimitKb = req.memoryLimitKb
        problem.constraintsMd = req.constraintsMd
        problem.expectedComplexity = req.expectedComplexity
        problem.updatedAt = Instant.now(clock)
        repo.save(problem)
        problemTagRepo.deleteAllByIdProblemId(id)
        linkTags(id, req.tagSlugs)
        return problem
    }

    @Transactional
    fun delete(id: UUID) {
        if (!repo.existsById(id)) throw ProblemNotFoundException(id)
        try {
            problemTagRepo.deleteAllByIdProblemId(id)
            repo.deleteById(id)
        } catch (e: DataIntegrityViolationException) {
            throw ConflictException("풀이 이력이 있는 문제는 삭제할 수 없습니다")
        }
    }

    private fun linkTags(problemId: UUID, slugs: List<String>) {
        if (slugs.isEmpty()) return
        val tags = tagRepo.findBySlugIn(slugs)
        val now = Instant.now(clock)
        tags.forEach { tag ->
            problemTagRepo.save(ProblemTag(ProblemTagId(problemId, tag.id), now))
        }
    }
}
