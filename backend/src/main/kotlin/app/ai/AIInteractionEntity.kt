package app.ai

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.annotations.Type
import org.hibernate.type.SqlTypes
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Mirrors `ai_interaction` table from data model §2.9.
 * Owned by ai-integration-engineer; spring-developer should NOT redeclare this entity.
 *
 * NOTE: This entity is final-source — if backend-architect's V1__init.sql changes columns,
 * update both in lock-step.
 */
@Entity
@Table(name = "ai_interaction")
class AIInteractionEntity(

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    var id: UUID = UUID.randomUUID(),

    @Column(name = "user_id", nullable = false)
    var userId: UUID,

    /** REVIEW | HINT | GENERATE */
    @Column(name = "type", nullable = false, length = 15)
    var type: String,

    @Column(name = "problem_id")
    var problemId: UUID? = null,

    @Column(name = "attempt_id")
    var attemptId: UUID? = null,

    // DB 컬럼이 CHAR(64) (SHA-256 hex 고정 길이). String 기본 JDBC 매핑은 VARCHAR 이므로
    // @JdbcTypeCode(SqlTypes.CHAR) 로 JDBC 타입을 CHAR 로 명시 (validate 통과 조건).
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "cache_key", nullable = false, length = 64)
    var cacheKey: String,

    @Column(name = "cache_hit", nullable = false)
    var cacheHit: Boolean = false,

    @Column(name = "model", nullable = false, length = 60)
    var model: String,

    @Column(name = "prompt_version", nullable = false, length = 20)
    var promptVersion: String,

    @Column(name = "input_tokens", nullable = false)
    var inputTokens: Int = 0,

    @Column(name = "output_tokens", nullable = false)
    var outputTokens: Int = 0,

    @Column(name = "cost_cents", nullable = false)
    var costCents: Int = 0,

    @Type(JsonBinaryType::class)
    @Column(name = "request_payload", nullable = false, columnDefinition = "jsonb")
    var requestPayload: Map<String, Any?> = emptyMap(),

    @Type(JsonBinaryType::class)
    @Column(name = "response_payload", columnDefinition = "jsonb")
    var responsePayload: Map<String, Any?>? = null,

    @Type(JsonBinaryType::class)
    @Column(name = "parsed_result", columnDefinition = "jsonb")
    var parsedResult: Map<String, Any?>? = null,

    /** SUCCEEDED | FAILED | REJECTED_BUDGET */
    @Column(name = "status", nullable = false, length = 15)
    var status: String = "SUCCEEDED",

    @Column(name = "error_code", length = 40)
    var errorCode: String? = null,

    @Column(name = "error_message")
    var errorMessage: String? = null,

    @Column(name = "latency_ms")
    var latencyMs: Int? = null,

    @Column(name = "cached_until")
    var cachedUntil: OffsetDateTime? = null,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: OffsetDateTime = OffsetDateTime.now(),
)
