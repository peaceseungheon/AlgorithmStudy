package app.common.security

import app.common.exception.AuthRequiredException
import org.springframework.security.core.context.SecurityContextHolder
import java.util.UUID

data class CurrentUser(
    val userId: UUID,
    val email: String,
)

object SecurityContext {
    fun currentUserOrNull(): CurrentUser? {
        val auth = SecurityContextHolder.getContext().authentication ?: return null
        val principal = auth.principal as? CurrentUser ?: return null
        return principal
    }

    fun currentUser(): CurrentUser =
        currentUserOrNull() ?: throw AuthRequiredException()
}
