package app.attempt

import app.common.PostgresTestBase
import app.common.TestMocks
import app.common.security.JwtService
import app.problem.Problem
import app.problem.ProblemRepository
import app.problem.TestCaseRecord
import app.review.ReviewCardRepository
import app.user.User
import app.user.UserRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import jakarta.servlet.http.Cookie
import java.util.UUID

@AutoConfigureMockMvc
@Import(TestMocks::class)
class AttemptControllerIntegrationTest(
    @Autowired val mockMvc: MockMvc,
    @Autowired val userRepo: UserRepository,
    @Autowired val problemRepo: ProblemRepository,
    @Autowired val attemptRepo: AttemptRepository,
    @Autowired val reviewCardRepo: ReviewCardRepository,
    @Autowired val gradePoller: GradePoller,
    @Autowired val jwtService: JwtService,
    @Autowired val mapper: ObjectMapper,
) : PostgresTestBase() {

    private fun seedUser(): User =
        userRepo.findByEmail("itest@algostudy.local") ?: userRepo.save(
            User(
                email = "itest@algostudy.local",
                passwordHash = "\$2a\$12\$qg8h0bO9DQ7pYbXY8eVqsuJqBVfQ2YN5kCgY6Hk3qQ3vO9NlW3M3y",
                displayName = "ITest",
            )
        )

    private fun seedProblem(userId: UUID): Problem = problemRepo.save(
        Problem(
            title = "통합 테스트 문제",
            descriptionMd = "desc",
            difficulty = "EASY",
            source = "MANUAL",
            testCases = mutableListOf(
                TestCaseRecord(stdin = "1\n", expected_stdout = "1\n", hidden = false),
            ),
            createdByUserId = userId,
        )
    )

    private fun authCookie(user: User): Cookie =
        Cookie("access_token", jwtService.issueAccessToken(user.id, user.email))

    @Test
    fun `submit attempt returns 202 with jobId and attemptId`() {
        val user = seedUser()
        val problem = seedProblem(user.id)
        val body = mapOf(
            "problemId" to problem.id.toString(),
            "language" to "python",
            "code" to "print(input())",
        )
        mockMvc.perform(
            post("/attempts")
                .cookie(authCookie(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body))
        )
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.jobId").exists())
            .andExpect(jsonPath("$.data.attemptId").exists())
            .andExpect(jsonPath("$.data.statusUrl").exists())
    }

    @Test
    fun `grade poller judges attempt to ACCEPTED and creates review card`() {
        val user = seedUser()
        val problem = seedProblem(user.id)
        val attempt = attemptRepo.save(
            Attempt(
                userId = user.id,
                problemId = problem.id,
                language = "python",
                code = "print(1)",
                codeHash = "x".repeat(64),
                status = AttemptStatus.SUBMITTED.name,
            )
        )
        // run sandbox + apply via poller's public method (mock sandbox returns ACCEPTED)
        val result = gradePoller.let {
            // invoke applyResult through reflection-free path: simulate poll using mock
            // Build mock result via injected mock sandbox by calling sandbox directly is internal;
            // here we use applyResult with a synthetic ACCEPTED result.
            app.sandbox.SandboxExecuteResult(
                attemptId = attempt.id,
                language = "python",
                judgeVersion = "mock@test",
                status = "ACCEPTED",
                passedCount = 1,
                totalCount = 1,
                maxRuntimeMs = 5,
                maxMemoryKb = 1000,
                compile = app.sandbox.SandboxCompileInfo(false, true, 0, ""),
                cases = listOf(
                    app.sandbox.SandboxCaseResult(
                        0, null, "PASS", 5, 1000, 0, "1\n", "1\n", "1\n", "", false, false,
                    )
                ),
                startedAt = java.time.Instant.now(),
                finishedAt = java.time.Instant.now(),
            )
        }
        gradePoller.applyResult(attempt.id, result)

        val updated = attemptRepo.findById(attempt.id).get()
        assertEquals(AttemptStatus.ACCEPTED.name, updated.status)
        assertNotNull(updated.judgeResult)
        assertEquals(true, reviewCardRepo.existsByUserIdAndProblemId(user.id, problem.id))
    }

    @Test
    fun `unauthenticated request is rejected`() {
        mockMvc.perform(get("/attempts"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"))
    }
}
