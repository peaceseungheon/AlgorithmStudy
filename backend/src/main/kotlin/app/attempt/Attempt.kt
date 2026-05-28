package app.attempt

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.annotations.Type
import org.hibernate.type.SqlTypes
import java.time.Instant
import java.util.UUID

enum class AttemptStatus {
    SUBMITTED, JUDGING, ACCEPTED, WRONG_ANSWER,
    TIME_LIMIT, MEMORY_LIMIT, RUNTIME_ERROR, COMPILE_ERROR, SYSTEM_ERROR,
}

data class AttemptCaseResultRecord(
    val index: Int,
    val verdict: String,
    val runtimeMs: Int,
    val memoryKb: Int,
    val hidden: Boolean,
    val stdinPreview: String = "",
    val expectedStdoutPreview: String = "",
    val actualStdoutPreview: String = "",
    val stderrPreview: String = "",
    val truncated: Boolean = false,
)

data class JudgeResultRecord(
    val compileLog: String = "",
    val cases: List<AttemptCaseResultRecord> = emptyList(),
    val judgeVersion: String = "",
)

@Entity
@Table(name = "attempt")
class Attempt(
    @Id
    var id: UUID = UUID.randomUUID(),

    @Column(name = "user_id", nullable = false)
    var userId: UUID,

    @Column(name = "problem_id", nullable = false)
    var problemId: UUID,

    @Column(name = "review_card_id")
    var reviewCardId: UUID? = null,

    @Column(nullable = false, length = 20)
    var language: String,

    @Column(nullable = false, columnDefinition = "text")
    var code: String,

    // DB 컬럼이 CHAR(64) (SHA-256 hex). String 기본 JDBC 매핑은 VARCHAR 이므로
    // @JdbcTypeCode(SqlTypes.CHAR) 로 JDBC 타입을 CHAR 로 명시 (validate 통과 조건).
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "code_hash", nullable = false, length = 64)
    var codeHash: String,

    @Column(nullable = false, length = 20)
    var status: String = AttemptStatus.SUBMITTED.name,

    @Column(name = "verdict_summary", length = 80)
    var verdictSummary: String? = null,

    @Column(name = "passed_cases")
    var passedCases: Short? = null,

    @Column(name = "total_cases")
    var totalCases: Short? = null,

    @Column(name = "runtime_ms_max")
    var runtimeMsMax: Int? = null,

    @Column(name = "memory_kb_max")
    var memoryKbMax: Int? = null,

    @Type(JsonBinaryType::class)
    @Column(name = "judge_result", columnDefinition = "jsonb")
    var judgeResult: JudgeResultRecord? = null,

    @Column(name = "used_hint_levels", nullable = false)
    var usedHintLevels: Short = 0,

    @Column(name = "submitted_at", nullable = false, updatable = false)
    var submittedAt: Instant = Instant.now(),

    @Column(name = "judged_at")
    var judgedAt: Instant? = null,
)
