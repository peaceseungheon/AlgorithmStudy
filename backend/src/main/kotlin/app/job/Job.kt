package app.job

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.Type
import java.time.Instant
import java.util.UUID

enum class JobType { GRADE_ATTEMPT, AI_REVIEW, AI_HINT, AI_GENERATE_PROBLEM }
enum class JobStatusEnum { PENDING, RUNNING, SUCCEEDED, FAILED }

@Entity
@Table(name = "job")
class Job(
    @Id
    var id: UUID = UUID.randomUUID(),

    // DB 의 BIGSERIAL 컬럼이 INSERT 시 자동 채움. insertable=false 로 Hibernate 는 손대지 않음.
    // (@GeneratedValue 는 @Id 필드에만 허용되므로 사용 금지 — Hibernate 6 strict.)
    @Column(nullable = false, insertable = false, updatable = false)
    var seq: Long? = null,

    @Column(nullable = false, length = 40)
    var type: String,

    @Column(nullable = false, length = 15)
    var status: String = JobStatusEnum.PENDING.name,

    @Column(name = "user_id", nullable = false)
    var userId: UUID,

    @Type(JsonBinaryType::class)
    @Column(nullable = false, columnDefinition = "jsonb")
    var payload: Map<String, Any?> = emptyMap(),

    @Type(JsonBinaryType::class)
    @Column(columnDefinition = "jsonb")
    var result: Map<String, Any?>? = null,

    @Column(name = "error_code", length = 40)
    var errorCode: String? = null,

    @Column(name = "error_message", columnDefinition = "text")
    var errorMessage: String? = null,

    @Column(name = "attempt_count", nullable = false)
    var attemptCount: Short = 0,

    @Column(name = "lease_until")
    var leaseUntil: Instant? = null,

    @Column(name = "worker_id", length = 80)
    var workerId: String? = null,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),

    @Column(name = "started_at")
    var startedAt: Instant? = null,

    @Column(name = "completed_at")
    var completedAt: Instant? = null,
)
