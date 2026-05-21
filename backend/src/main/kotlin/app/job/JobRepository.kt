package app.job

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface JobRepository : JpaRepository<Job, UUID> {

    @Query(
        value = "SELECT * FROM job WHERE status = 'PENDING' AND type = :type " +
            "ORDER BY seq ASC LIMIT 1 FOR UPDATE SKIP LOCKED",
        nativeQuery = true,
    )
    fun lockNextPending(@Param("type") type: String): Job?

    fun findByUserIdOrderByCreatedAtDesc(userId: UUID): List<Job>
}
