package app.problem

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.io.Serializable
import java.time.Instant
import java.util.UUID

@Embeddable
data class ProblemTagId(
    @Column(name = "problem_id") var problemId: UUID = UUID.randomUUID(),
    @Column(name = "tag_id") var tagId: UUID = UUID.randomUUID(),
) : Serializable

@Entity
@Table(name = "problem_tag")
class ProblemTag(
    @EmbeddedId
    var id: ProblemTagId,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),
)
