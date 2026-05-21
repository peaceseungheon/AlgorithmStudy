package app.review

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

enum class CardState { NEW, LEARNING, REVIEW, RELEARNING }
enum class Rating(val value: Int) { AGAIN(1), HARD(2), GOOD(3), EASY(4) }

@Entity
@Table(name = "review_card")
class ReviewCard(
    @Id
    var id: UUID = UUID.randomUUID(),

    @Column(name = "user_id", nullable = false)
    var userId: UUID,

    @Column(name = "problem_id", nullable = false)
    var problemId: UUID,

    @Column(nullable = false, length = 15)
    var state: String = CardState.NEW.name,

    @Column(nullable = false)
    var stability: Double = 0.0,

    @Column(nullable = false)
    var difficulty: Double = 5.0,

    @Column(nullable = false)
    var lapses: Short = 0,

    @Column(nullable = false)
    var reps: Short = 0,

    @Column(name = "due_date", nullable = false)
    var dueDate: Instant,

    @Column(name = "last_review")
    var lastReview: Instant? = null,

    @Column(name = "first_acceptance_attempt_id")
    var firstAcceptanceAttemptId: UUID? = null,

    @Column(name = "last_correct_code", columnDefinition = "text")
    var lastCorrectCode: String? = null,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now(),
)
