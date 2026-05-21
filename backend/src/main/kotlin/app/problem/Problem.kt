package app.problem

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.Type
import java.time.Instant
import java.util.UUID

enum class Difficulty { EASY, MEDIUM, HARD }
enum class ProblemSource { MANUAL, AI_GENERATED, IMPORTED }
enum class Language { python, java, javascript }

data class TestCaseRecord(
    val stdin: String,
    val expected_stdout: String,
    val hidden: Boolean = false,
    val weight: Int = 1,
    val label: String? = null,
)

@Entity
@Table(name = "problem")
class Problem(
    @Id
    var id: UUID = UUID.randomUUID(),

    @Column(nullable = false, length = 200)
    var title: String,

    @Column(name = "description_md", nullable = false, columnDefinition = "text")
    var descriptionMd: String,

    @Column(nullable = false, length = 10)
    var difficulty: String,

    @Column(nullable = false, length = 20)
    var source: String,

    @Type(JsonBinaryType::class)
    @Column(name = "language_hints", nullable = false, columnDefinition = "jsonb")
    var languageHints: MutableList<String> = mutableListOf("python", "java", "javascript"),

    @Type(JsonBinaryType::class)
    @Column(name = "test_cases", nullable = false, columnDefinition = "jsonb")
    var testCases: MutableList<TestCaseRecord> = mutableListOf(),

    @Column(name = "time_limit_ms", nullable = false)
    var timeLimitMs: Int = 5000,

    @Column(name = "memory_limit_kb", nullable = false)
    var memoryLimitKb: Int = 262144,

    @Column(name = "constraints_md", columnDefinition = "text")
    var constraintsMd: String? = null,

    @Column(name = "expected_complexity", length = 60)
    var expectedComplexity: String? = null,

    @Column(name = "created_by_user_id", nullable = false)
    var createdByUserId: UUID,

    @Column(name = "ai_generation_id")
    var aiGenerationId: UUID? = null,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now(),
)
