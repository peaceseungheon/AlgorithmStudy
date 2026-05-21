package app.user

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "users")
class User(
    @Id
    var id: UUID = UUID.randomUUID(),

    @Column(nullable = false, unique = true, length = 254)
    var email: String,

    @Column(name = "password_hash", nullable = false, length = 72)
    var passwordHash: String,

    @Column(name = "display_name", nullable = false, length = 80)
    var displayName: String,

    @Column(name = "llm_daily_budget_cents", nullable = false)
    var llmDailyBudgetCents: Int = 500,

    @Column(nullable = false, length = 40)
    var timezone: String = "Asia/Seoul",

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now(),
)
