package app.user

import app.common.exception.RefreshTokenInvalidException
import app.common.response.ApiEnvelope
import app.common.security.ACCESS_COOKIE_NAME
import app.common.security.JwtProperties
import app.common.security.REFRESH_COOKIE_NAME
import app.user.dto.LoginRequest
import app.user.dto.LoginResponseData
import app.user.dto.RefreshResponseData
import app.user.dto.UserProfile
import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Duration
import java.time.Instant

@RestController
@RequestMapping("/auth")
class AuthController(
    private val auth: AuthService,
    private val props: JwtProperties,
    private val clock: Clock,
) {

    @PostMapping("/login")
    fun login(
        @Valid @RequestBody req: LoginRequest,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): ApiEnvelope<LoginResponseData> {
        val issued = auth.login(req.email, req.password, request.getHeader("User-Agent"))
        writeAuthCookies(response, issued.accessToken, issued.refreshToken)
        return ApiEnvelope.success(LoginResponseData(UserProfile.from(issued.user)))
    }

    @PostMapping("/refresh")
    fun refresh(
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): ApiEnvelope<RefreshResponseData> {
        val refresh = readCookie(request, REFRESH_COOKIE_NAME) ?: throw RefreshTokenInvalidException()
        val issued = auth.refresh(refresh, request.getHeader("User-Agent"))
        writeAuthCookies(response, issued.accessToken, issued.refreshToken)
        return ApiEnvelope.success(RefreshResponseData(Instant.now(clock)))
    }

    @PostMapping("/logout")
    fun logout(
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): ResponseEntity<Void> {
        val refresh = readCookie(request, REFRESH_COOKIE_NAME)
        auth.logout(refresh)
        clearAuthCookies(response)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }

    private fun readCookie(req: HttpServletRequest, name: String): String? =
        req.cookies?.firstOrNull { it.name == name }?.value

    private fun writeAuthCookies(res: HttpServletResponse, access: String, refresh: String) {
        res.addCookie(buildCookie(ACCESS_COOKIE_NAME, access, Duration.ofMinutes(props.accessTokenMinutes), "/"))
        res.addCookie(buildCookie(REFRESH_COOKIE_NAME, refresh, Duration.ofDays(props.refreshTokenDays), "/auth/refresh"))
    }

    private fun clearAuthCookies(res: HttpServletResponse) {
        listOf(
            buildCookie(ACCESS_COOKIE_NAME, "", Duration.ZERO, "/"),
            buildCookie(REFRESH_COOKIE_NAME, "", Duration.ZERO, "/auth/refresh"),
        ).forEach { res.addCookie(it) }
    }

    private fun buildCookie(name: String, value: String, maxAge: Duration, path: String): Cookie {
        val c = Cookie(name, value)
        c.isHttpOnly = true
        c.secure = props.cookieSecure
        c.path = path
        c.maxAge = maxAge.seconds.toInt()
        if (props.cookieDomain.isNotBlank()) c.domain = props.cookieDomain
        return c
    }
}
