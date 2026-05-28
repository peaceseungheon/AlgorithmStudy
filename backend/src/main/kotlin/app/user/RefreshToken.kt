package app.user

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "refresh_token")
class RefreshToken(
    @Id
    var id: UUID = UUID.randomUUID(),

    @Column(name = "user_id", nullable = false)
    var userId: UUID,

    // DB 컬럼이 CHAR(64) (SHA-256 hex). String 기본 JDBC 매핑은 VARCHAR 이므로
    // @JdbcTypeCode(SqlTypes.CHAR) 로 JDBC 타입을 CHAR 로 명시 (validate 통과 조건).
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    var tokenHash: String,

    @Column(name = "issued_at", nullable = false)
    var issuedAt: Instant = Instant.now(),

    @Column(name = "expires_at", nullable = false)
    var expiresAt: Instant,

    @Column(name = "revoked_at")
    var revokedAt: Instant? = null,

    @Column(name = "replaced_by_token_id")
    var replacedByTokenId: UUID? = null,

    @Column(name = "user_agent", length = 255)
    var userAgent: String? = null,
)
