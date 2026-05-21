package app.user

import app.common.response.ApiEnvelope
import app.common.security.SecurityContext
import app.user.dto.UserProfile
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/me")
class MeController(private val users: UserRepository) {

    @GetMapping
    fun me(): ApiEnvelope<UserProfile> {
        val current = SecurityContext.currentUser()
        val user = users.findById(current.userId).orElseThrow()
        return ApiEnvelope.success(UserProfile.from(user))
    }
}
