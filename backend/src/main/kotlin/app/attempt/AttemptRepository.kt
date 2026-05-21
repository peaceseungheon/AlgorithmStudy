package app.attempt

import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface AttemptRepository : JpaRepository<Attempt, UUID> {
    fun findByUserIdOrderBySubmittedAtDesc(userId: UUID, pageable: Pageable): Page<Attempt>
    fun findByUserIdAndProblemIdOrderBySubmittedAtDesc(userId: UUID, problemId: UUID, pageable: Pageable): Page<Attempt>
    fun existsByUserIdAndProblemIdAndStatus(userId: UUID, problemId: UUID, status: String): Boolean
}
