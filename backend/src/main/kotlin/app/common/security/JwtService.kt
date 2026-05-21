package app.common.security

import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.util.Date
import java.util.UUID
import javax.crypto.SecretKey

@Service
class JwtService(
    private val props: JwtProperties,
    private val clock: Clock,
) {
    private val key: SecretKey = Keys.hmacShaKeyFor(
        props.secret.toByteArray(StandardCharsets.UTF_8).copyOf(32)
    )

    fun issueAccessToken(userId: UUID, email: String): String {
        val now = Date(clock.millis())
        val exp = Date(clock.millis() + Duration.ofMinutes(props.accessTokenMinutes).toMillis())
        return Jwts.builder()
            .subject(userId.toString())
            .claim("email", email)
            .issuedAt(now)
            .expiration(exp)
            .signWith(key, Jwts.SIG.HS256)
            .compact()
    }

    fun parse(token: String): JwtClaims? = runCatching {
        val parsed = Jwts.parser().verifyWith(key).build().parseSignedClaims(token)
        val claims = parsed.payload
        JwtClaims(
            userId = UUID.fromString(claims.subject),
            email = claims["email"] as String,
            expiresAt = claims.expiration.toInstant(),
        )
    }.getOrNull()
}

data class JwtClaims(
    val userId: UUID,
    val email: String,
    val expiresAt: java.time.Instant,
)
