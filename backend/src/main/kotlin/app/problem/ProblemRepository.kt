package app.problem

import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface ProblemRepository : JpaRepository<Problem, UUID> {
    fun findAllByOrderByCreatedAtDesc(pageable: Pageable): Page<Problem>
}

interface ProblemTagRepository : JpaRepository<ProblemTag, ProblemTagId> {
    fun findAllByIdProblemId(problemId: UUID): List<ProblemTag>
    fun deleteAllByIdProblemId(problemId: UUID)
}
