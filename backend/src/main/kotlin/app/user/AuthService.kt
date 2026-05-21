package app.user

import app.common.exception.InvalidCredentialsException
import app.common.exception.RefreshTokenInvalidException
import app.common.security.JwtProperties
import app.common.security.JwtService
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class IssuedTokens(
    val user: User,
    val accessToken: String,
    val accessExpiresAt: Instant,
    val refreshToken: String,
    val refreshExpiresAt: Instant,
)

@Service
class AuthService(
    private val userRepo: UserRepository,
    private val refreshRepo: RefreshTokenRepository,
    private val jwtService: JwtService,
    private val passwordEncoder: PasswordEncoder,
    private val props: JwtProperties,
    private val clock: Clock,
) {
    private val rng = SecureRandom()

    @Transactional
    fun login(email: String, password: String, userAgent: String?): IssuedTokens {
        val user = userRepo.findByEmail(email) ?: throw InvalidCredentialsException()
        if (!passwordEncoder.matches(password, user.passwordHash)) {
            throw InvalidCredentialsException()
        }
        return issueTokens(user, userAgent)
    }

    @Transactional
    fun refresh(rawRefreshToken: String, userAgent: String?): IssuedTokens {
        val hash = sha256(rawRefreshToken)
        val existing = refreshRepo.findByTokenHash(hash) ?: throw RefreshTokenInvalidException()
        val now = Instant.now(clock)
        if (existing.revokedAt != null || existing.expiresAt.isBefore(now)) {
            throw RefreshTokenInvalidException()
        }
        val user = userRepo.findById(existing.userId).orElseThrow { RefreshTokenInvalidException() }
        val issued = issueTokens(user, userAgent)
        existing.revokedAt = now
        existing.replacedByTokenId = refreshRepo.findByTokenHash(sha256(issued.refreshToken))?.id
        refreshRepo.save(existing)
        return issued
    }

    @Transactional
    fun logout(rawRefreshToken: String?) {
        if (rawRefreshToken.isNullOrBlank()) return
        val hash = sha256(rawRefreshToken)
        val existing = refreshRepo.findByTokenHash(hash) ?: return
        if (existing.revokedAt == null) {
            existing.revokedAt = Instant.now(clock)
            refreshRepo.save(existing)
        }
    }

    private fun issueTokens(user: User, userAgent: String?): IssuedTokens {
        val now = Instant.now(clock)
        val accessExp = now.plus(Duration.ofMinutes(props.accessTokenMinutes))
        val refreshExp = now.plus(Duration.ofDays(props.refreshTokenDays))
        val accessToken = jwtService.issueAccessToken(user.id, user.email)
        val refreshRaw = randomToken()
        refreshRepo.save(
            RefreshToken(
                userId = user.id,
                tokenHash = sha256(refreshRaw),
                issuedAt = now,
                expiresAt = refreshExp,
                userAgent = userAgent?.take(255),
            )
        )
        return IssuedTokens(user, accessToken, accessExp, refreshRaw, refreshExp)
    }

    private fun randomToken(): String {
        val bytes = ByteArray(32)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun sha256(input: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
