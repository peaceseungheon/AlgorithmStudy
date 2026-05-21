package app.review

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "review_log")
class ReviewLog(
    @Id
    var id: UUID = UUID.randomUUID(),

    @Column(name = "review_card_id", nullable = false)
    var reviewCardId: UUID,

    @Column(nullable = false, length = 10)
    var rating: String,

    @Column(name = "reviewed_at", nullable = false)
    var reviewedAt: Instant = Instant.now(),

    @Column(name = "elapsed_days", nullable = false)
    var elapsedDays: Double,

    @Column(name = "scheduled_days", nullable = false)
    var scheduledDays: Double,

    @Column(name = "prev_state", nullable = false, length = 15)
    var prevState: String,

    @Column(name = "prev_stability", nullable = false)
    var prevStability: Double,

    @Column(name = "prev_difficulty", nullable = false)
    var prevDifficulty: Double,

    @Column(name = "new_state", nullable = false, length = 15)
    var newState: String,

    @Column(name = "new_stability", nullable = false)
    var newStability: Double,

    @Column(name = "new_difficulty", nullable = false)
    var newDifficulty: Double,

    @Column(name = "attempt_id")
    var attemptId: UUID? = null,

    @Column(name = "fsrs_param_version", nullable = false, length = 20)
    var fsrsParamVersion: String = "v4-default",
)
