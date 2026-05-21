package app.problem.dto

import app.problem.Problem
import app.problem.TestCaseRecord
import app.tag.Tag
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

data class TagDto(val id: UUID, val name: String, val slug: String, val description: String?) {
    companion object {
        fun from(t: Tag) = TagDto(t.id, t.name, t.slug, t.description)
    }
}

data class PublicTestCase(
    val stdin: String,
    val expectedStdout: String,
    val weight: Int,
    val label: String?,
)

data class HiddenTestSummary(val count: Int, val totalWeight: Int)

data class ProblemSummary(
    val id: UUID,
    val title: String,
    val difficulty: String,
    val source: String,
    val tags: List<TagDto>,
    val hasReviewCard: Boolean,
    val createdAt: Instant,
)

data class ProblemDetail(
    val id: UUID,
    val title: String,
    val descriptionMd: String,
    val difficulty: String,
    val source: String,
    val languageHints: List<String>,
    val publicTestCases: List<PublicTestCase>,
    val hiddenTestSummary: HiddenTestSummary,
    val timeLimitMs: Int,
    val memoryLimitKb: Int,
    val constraintsMd: String?,
    val expectedComplexity: String?,
    val tags: List<TagDto>,
    val aiGenerationId: UUID?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        fun from(p: Problem, tags: List<Tag>): ProblemDetail {
            val publicCases = p.testCases.filter { !it.hidden }.map {
                PublicTestCase(it.stdin, it.expected_stdout, it.weight, it.label)
            }
            val hidden = p.testCases.filter { it.hidden }
            return ProblemDetail(
                id = p.id,
                title = p.title,
                descriptionMd = p.descriptionMd,
                difficulty = p.difficulty,
                source = p.source,
                languageHints = p.languageHints,
                publicTestCases = publicCases,
                hiddenTestSummary = HiddenTestSummary(hidden.size, hidden.sumOf { it.weight }),
                timeLimitMs = p.timeLimitMs,
                memoryLimitKb = p.memoryLimitKb,
                constraintsMd = p.constraintsMd,
                expectedComplexity = p.expectedComplexity,
                tags = tags.map(TagDto::from),
                aiGenerationId = p.aiGenerationId,
                createdAt = p.createdAt,
                updatedAt = p.updatedAt,
            )
        }
    }
}

data class TestCaseInput(
    val stdin: String,
    val expectedStdout: String,
    val hidden: Boolean = false,
    @field:Min(1) val weight: Int = 1,
    val label: String? = null,
) {
    fun toRecord() = TestCaseRecord(stdin, expectedStdout, hidden, weight, label)
}

data class ProblemCreateRequest(
    @field:NotBlank @field:Size(min = 1, max = 200) val title: String,
    @field:NotBlank val descriptionMd: String,
    val difficulty: String,
    val source: String,
    val languageHints: List<String> = listOf("python", "java", "javascript"),
    @field:Size(min = 1) val testCases: List<TestCaseInput>,
    val timeLimitMs: Int = 5000,
    val memoryLimitKb: Int = 262144,
    val constraintsMd: String? = null,
    val expectedComplexity: String? = null,
    val tagSlugs: List<String> = emptyList(),
    val aiInteractionId: UUID? = null,
)
