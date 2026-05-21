package app.user.dto

import app.user.User
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

data class LoginRequest(
    @field:Email @field:Size(max = 254) val email: String,
    @field:NotBlank @field:Size(min = 8, max = 200) val password: String,
)

data class UserProfile(
    val id: UUID,
    val email: String,
    val displayName: String,
    val timezone: String,
    val llmDailyBudgetCents: Int,
    val createdAt: Instant,
) {
    companion object {
        fun from(u: User) = UserProfile(
            id = u.id,
            email = u.email,
            displayName = u.displayName,
            timezone = u.timezone,
            llmDailyBudgetCents = u.llmDailyBudgetCents,
            createdAt = u.createdAt,
        )
    }
}

data class LoginResponseData(val user: UserProfile)
data class RefreshResponseData(val refreshedAt: Instant)
