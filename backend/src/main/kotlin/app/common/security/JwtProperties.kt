package app.common.security

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "app.jwt")
data class JwtProperties(
    val secret: String = "dev-secret-please-override-in-prod-min-32-bytes-ok-fine",
    val accessTokenMinutes: Long = 15,
    val refreshTokenDays: Long = 7,
    val cookieSecure: Boolean = false,
    val cookieDomain: String = "",
)
