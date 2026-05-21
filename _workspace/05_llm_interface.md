# AlgoStudy — LLM/AI Service Interfaces (Wave A)

**문서 버전:** 1.0
**작성자:** ai-integration-engineer
**작성일:** 2026-05-20
**대상 독자:** spring-developer (통합), sandbox-engineer (검증 연동), backend-architect (계약 검증)
**Wave:** A (인터페이스 계약). Wave B에서 구현체가 `backend/src/main/kotlin/app/ai/` 에 추가된다.

이 문서는 Spring 백엔드(`spring-developer`)가 컨트롤러/잡 워커에서 호출할 **AI 서비스 인터페이스**를 정의한다.
실 구현은 본 에이전트가 Wave B에서 `app.ai` 패키지에 배치하며, 시그니처가 변경되면 본 문서를 v1.1로 갱신한다.

---

## 0. 패키지 / 배치

```
backend/src/main/kotlin/app/ai/
├── LLMClient.kt                   # interface + DTO
├── ClaudeLLMClient.kt             # Anthropic HTTP 구현체 (@Component, profile != "test")
├── MockLLMClient.kt               # AI_PROVIDER=mock 일 때 활성화 (@Profile("test"))
├── HintService.kt
├── ReviewService.kt
├── GenerationService.kt           # SandboxExecutor 의존(검증 단계)
├── AIBudgetService.kt             # DailyBudgetGuard (USD 5/day 기본)
├── AIResponseCache.kt             # DB(JPA) 기반 캐시 (cache_key 조회)
├── AIInteractionEntity.kt         # JPA 엔티티 (data model §2.9와 정합)
├── AIInteractionRepository.kt
├── prompts/
│   ├── hint-v1.md
│   ├── review-v1.md
│   ├── generate-problem-v1.md
│   └── validate-problem-v1.md
└── exceptions/
    ├── LLMBudgetExceededException.kt
    ├── LLMCallFailedException.kt
    ├── ProblemGenerationFailedException.kt
    └── PromptInjectionRejectedException.kt
```

설정 키:
- `anthropic.apiKey`  →  env `ANTHROPIC_API_KEY` (필수)
- `ai.dailyBudgetCents` (기본 `500` = USD 5.00)
- `ai.provider` (기본 `real`, 테스트는 `mock`)
- `ai.cache.reviewTtlHours` (기본 `24`), `ai.cache.hintTtlHours` (기본 `1`)

---

## 1. LLMClient 인터페이스 (필수)

공급자 추상화. 모든 AI 서비스는 이 인터페이스만 의존한다.

```kotlin
package app.ai

interface LLMClient {
    /**
     * 단일 동기 호출. 재시도/백오프는 구현체 내부 책임.
     * @throws LLMRateLimitException 3회 백오프 후에도 429
     * @throws LLMProviderException Anthropic 5xx, 네트워크 오류
     * @throws LLMTimeoutException 30초 타임아웃 초과
     */
    fun complete(req: CompletionRequest): CompletionResponse
}

data class CompletionRequest(
    val model: String,                   // "claude-sonnet-4-6" (기본) | "claude-haiku-4-5-20251001"
    val systemPrompt: String,            // PromptTemplate.system 산출물
    val userMessage: String,             // PromptTemplate.user(...) 산출물 (사용자 입력은 이미 escape 됨)
    val maxTokens: Int = 2000,
    val temperature: Double = 0.3,
    val stopSequences: List<String> = emptyList(),
    val cacheKey: String? = null,        // Anthropic prompt caching 활성화 키 (system_prompt 캐시용)
)

data class CompletionResponse(
    val text: String,                    // 최종 응답 텍스트(모델 raw)
    val model: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val cachedInputTokens: Int = 0,      // Anthropic prompt cache hit 토큰 (할인 적용 대상)
    val costCents: Int,                  // 절상 USD cents (Pricing.computeCostCents 로 계산)
    val latencyMs: Int,                  // 호출 elapsed ms
    val stopReason: String,              // "end_turn" | "max_tokens" | "stop_sequence"
)
```

**기본 모델 선택 규약 (PRD §5.2 + 스킬 권장):**
- HINT → `claude-haiku-4-5-20251001`
- REVIEW → `claude-sonnet-4-6`
- GENERATE → `claude-sonnet-4-6`
- VALIDATE (문제 생성 자체 검증) → `claude-haiku-4-5-20251001`

**가격표 (Pricing 유틸 상수, USD per 1M tokens):**
- Sonnet 4.6: input 3.00 / output 15.00 / cache_read 0.30
- Haiku 4.5: input 0.80 / output 4.00 / cache_read 0.08
- 추후 조정 시 `app.ai.Pricing` 상수만 갱신.

---

## 2. HintService 인터페이스

`POST /attempts/{id}/ai-hint` 비동기 잡 워커(`AiPoller`)에서 호출.

```kotlin
package app.ai

interface HintService {
    /**
     * 단계적 힌트(1=접근법, 2=자료구조, 3=의사코드 1~2줄)를 생성한다.
     * **반환 텍스트에 코드 블록(```)이 포함되지 않음을 보장한다.**
     * 캐시 키: SHA256("HINT|" + attemptId + "|" + hintLevel + "|" + promptVersion)
     *
     * @throws LLMBudgetExceededException 일일 예산 초과
     * @throws PromptInjectionRejectedException 입력에 명백한 우회 시도 패턴 감지(선택적 사전 필터)
     * @throws LLMCallFailedException Provider/Timeout/RateLimit 백오프 실패
     */
    fun generateHint(input: HintInput): HintResult
}

data class HintInput(
    val userId: java.util.UUID,
    val attemptId: java.util.UUID,
    val hintLevel: Int,                  // 1..3
    val problemDescriptionMd: String,    // problem.description_md
    val problemTitle: String,
    val language: String,                // "python" | "java" | "javascript"
    val userCode: String?,               // 진행 중 코드 (null 허용)
    val judgeResultSummary: String?,     // "WA 3/10 cases" 등 (null 허용)
)

data class HintResult(
    val aiInteractionId: java.util.UUID, // 영속화된 AIInteraction.id
    val level: Int,                      // 입력 level echo
    val text: String,                    // 최대 600자, 코드 블록 없음
    val cached: Boolean,                 // 캐시 hit 여부
    val costCents: Int,                  // 실제 호출 비용 (캐시 hit = 0)
)
```

**불변식 (테스트로 강제):**
- `text.matches(Regex(".*```.*", RegexOption.DOT_MATCHES_ALL))` → **false** (코드 펜스 금지)
- `text.length <= 600` (API 계약 `AiHintResult.text.maxLength=600`)
- `level == input.hintLevel`

---

## 3. ReviewService 인터페이스

`POST /attempts/{id}/ai-review` 비동기 잡 워커에서 호출. **status=ACCEPTED 인 attempt 만 허용** (검증은 호출자 책임).

```kotlin
package app.ai

interface ReviewService {
    /**
     * 정답 풀이에 대한 코드 리뷰를 생성한다.
     * 캐시 키: SHA256("REVIEW|" + problemId + "|" + sha256(code) + "|" + promptVersion)
     * TTL: 24시간
     *
     * @throws LLMBudgetExceededException
     * @throws LLMCallFailedException
     * @throws AIResponseParseException 모델 응답이 기대 JSON 스키마 위반
     */
    fun reviewCode(input: ReviewInput): ReviewResult
}

data class ReviewInput(
    val userId: java.util.UUID,
    val attemptId: java.util.UUID,
    val problemId: java.util.UUID,
    val problemTitle: String,
    val problemDescriptionMd: String,
    val language: String,
    val code: String,
    val passedCases: Int,
    val totalCases: Int,
    val runtimeMsMax: Int?,
    val memoryKbMax: Int?,
)

data class ReviewResult(
    val aiInteractionId: java.util.UUID,
    val complexity: Complexity,
    val improvements: List<Improvement>, // 최대 5
    val variants: List<Variant>,         // 최대 5
    val cached: Boolean,
    val costCents: Int,
)

data class Complexity(val time: String, val space: String)
data class Improvement(val title: String, val detailMd: String)
data class Variant(val title: String, val difficulty: String, val reason: String)
```

응답 구조는 API 계약 `AiReviewResult` 와 1:1 정합. 컨트롤러는 그대로 직렬화한다.

---

## 4. GenerationService 인터페이스

`POST /problems/ai-generate` 비동기 잡 워커에서 호출. 생성된 문제는 **저장하지 않고 preview 반환** (PRD S3).

```kotlin
package app.ai

interface GenerationService {
    /**
     * 알고리즘 태그 + 난이도로 새 문제를 생성한다.
     * 자체 검증 단계:
     *  1) JSON 파싱 (실패 시 1회 재시도)
     *  2) reference_solution 의사코드 → 실제 코드(language) 번역 (LLM 1회 추가 호출)
     *  3) SandboxExecutor.executeAndVerify(code, testCases) 호출
     *  4) 통과 시 preview 반환, 실패 시 재생성 (총 2회 시도)
     *
     * @throws LLMBudgetExceededException
     * @throws ProblemGenerationFailedException 2회 모두 실패
     * @throws LLMCallFailedException
     */
    fun generateProblem(input: GenerateInput): GenerateResult
}

data class GenerateInput(
    val userId: java.util.UUID,
    val tagSlugs: List<String>,
    val difficulty: String,              // "EASY" | "MEDIUM" | "HARD"
    val language: String?,               // 권장 언어 (선택)
    val avoidTitles: List<String>,
)

data class GenerateResult(
    val aiInteractionId: java.util.UUID, // 최종 성공한 인터랙션 (실패 인터랙션들은 별도 row 로 영속)
    val preview: ProblemPreview,
    val totalCostCents: Int,             // 생성 + 검증 + 재시도 누적 비용
)

data class ProblemPreview(
    val title: String,
    val descriptionMd: String,
    val difficulty: String,
    val languageHints: List<String>,
    val examples: List<TestCasePublic>,           // 2~3개
    val testCases: List<TestCaseAll>,             // 8~10개 (hidden 포함, preview 응답에서는 hidden 갯수만 노출)
    val constraintsMd: String,
    val expectedComplexity: String,
    val suggestedTagSlugs: List<String>,
)

data class TestCasePublic(val input: String, val expectedOutput: String, val explanation: String?)
data class TestCaseAll(val input: String, val expectedOutput: String, val hidden: Boolean, val weight: Int = 1)
```

**SandboxExecutor 의존:** `sandbox-engineer` 가 정의할 `_workspace/05_sandbox_interface.md` 의 인터페이스를 사용한다. 본 에이전트는 다음 가정으로 코딩한다 (인터페이스 확정 후 시그니처 일치 확인):

```kotlin
// 가정: sandbox-engineer 가 제공할 인터페이스 (Wave B 까지 확정 필요)
interface SandboxExecutor {
    fun executeAndVerify(
        language: String,
        code: String,
        testCases: List<TestCaseAll>,
        timeLimitMs: Int = 5000,
        memoryLimitKb: Int = 262144,
    ): VerificationResult
}

data class VerificationResult(
    val allPassed: Boolean,
    val passedCount: Int,
    val totalCount: Int,
    val failureSummary: String?,
)
```

---

## 5. AIBudgetService 인터페이스

```kotlin
package app.ai

interface AIBudgetService {
    /**
     * 호출 직전 일일 합산 비용을 검사하고, 한도 초과 시 예외.
     * @throws LLMBudgetExceededException (HTTP 402 매핑)
     */
    fun checkAndReserve(userId: java.util.UUID, estimatedCostCents: Int)

    /**
     * 오늘 (Asia/Seoul 자정 기준) 사용 비용 cents.
     */
    fun usedCentsToday(userId: java.util.UUID): Int

    /**
     * GET /ai/budget 응답용. 일일 한도, 사용량, 남은 비용, percent 반환.
     */
    fun snapshot(userId: java.util.UUID): BudgetSnapshot
}

data class BudgetSnapshot(
    val dailyLimitCents: Int,
    val usedCents: Int,
    val remainingCents: Int,
    val percentUsed: Float,
    val available: Boolean,              // remainingCents > 0
    val resetAt: java.time.OffsetDateTime, // 다음 Asia/Seoul 자정
)
```

`dailyLimitCents` 우선순위: `users.llm_daily_budget_cents` 컬럼 > `ai.dailyBudgetCents` 설정값.

---

## 6. AIResponseCache 인터페이스

DB(JPA) 기반. `ai_interaction` 테이블의 `cache_key` 컬럼을 활용. Redis 도입 시 동일 인터페이스로 교체 가능.

**구현 최종 시그니처 (Wave B 확정):** 엔티티의 JSONB 컬럼은 프로젝트 컨벤션(`@Type(JsonBinaryType)`, `Map<String,Any?>`)을 따르므로, 캐시는 타입 객체를 받아 Jackson 으로 직렬화하고 `get()` 은 `JsonNode` 를 반환한다.

```kotlin
package app.ai

interface AIResponseCache {
    fun get(cacheKey: String): CachedAIResult?   // null = miss/expired
    fun put(spec: CachePutSpec): java.util.UUID
    fun recordCacheHit(userId, type, problemId, attemptId, cacheKey, model, promptVersion, parsedResult: Any): UUID
    fun recordFailure(userId, type, problemId, attemptId, cacheKey, model, promptVersion, status, errorCode, errorMessage, costCents=0): UUID
}

data class CachePutSpec(  // 모든 INSERT 입력을 한 객체로 묶음
    val userId: UUID, val type: String, val problemId: UUID?, val attemptId: UUID?,
    val cacheKey: String, val model: String, val promptVersion: String,
    val inputTokens: Int, val outputTokens: Int, val costCents: Int, val latencyMs: Int,
    val requestPayload: Any, val responsePayload: Any, val parsedResult: Any,
    val ttl: java.time.Duration,   // GENERATE = Duration.ZERO (캐시 비활성)
)

data class CachedAIResult(
    val originalInteractionId: java.util.UUID,
    val model: String,
    val parsedResult: com.fasterxml.jackson.databind.JsonNode,
)
```

캐시 hit 시에도 `AIInteraction(cache_hit=true, cost_cents=0, input_tokens=0, output_tokens=0)` 통계용 row 를 INSERT 한다 (data model §3.4).
`UserBudgetProvider` 는 `DbUserBudgetProvider` (users.llm_daily_budget_cents 조회)로 구현 완료 — spring-developer 추가 작업 불필요.
`SandboxExecutor` (app.ai)는 narrow verifier 이며, `app.sandbox.SandboxProblemVerifier` 가 sandbox-engineer 의 `app.sandbox.SandboxExecutor.execute(...)` 로 브리지한다 (@Primary).

---

## 7. 예외 → HTTP 매핑 (GlobalExceptionHandler 등록 필요)

| 예외 | HTTP | 에러 코드 |
|------|------|-----------|
| `LLMBudgetExceededException` | 402 | `LLM_BUDGET_EXCEEDED` |
| `LLMRateLimitException` (외부 노출 없음, AiPoller 내부 처리) | — | `AI_RATE_LIMIT` (Job.error) |
| `LLMTimeoutException` | — | `AI_TIMEOUT` (Job.error) |
| `LLMProviderException` | — | `AI_PROVIDER_ERROR` (Job.error) |
| `LLMCallFailedException` (상위) | — | `AI_PROVIDER_ERROR` |
| `ProblemGenerationFailedException` | — | `AI_PROVIDER_ERROR` 또는 `INVALID_PAYLOAD` |
| `PromptInjectionRejectedException` | 400 | `VALIDATION_ERROR` (details.reason="prompt_injection") |
| `AIResponseParseException` | — | `INVALID_PAYLOAD` |

비동기 잡 내부 예외는 응답이 아닌 `Job.error.code` 로만 노출된다. 동기 컨트롤러 진입 시점에만 HTTP 매핑 적용.

---

## 8. Wave B 구현 책임 분기

| 책임 | 담당 |
|------|------|
| LLMClient + 모든 AI Service 구현 | **ai-integration-engineer** (본 에이전트) |
| AIInteraction JPA 엔티티 / Repository | ai-integration-engineer (data model §2.9 와 정합) |
| 컨트롤러(`AiController`, `ProblemController.aiGenerate`), Job 워커 (`AiPoller`) | **spring-developer** |
| `users.llm_daily_budget_cents` 컬럼 노출 / 시드 | spring-developer (V1__init.sql 일환) |
| Sandbox 호출 인터페이스 (`SandboxExecutor`) | **sandbox-engineer** |
| Prompt injection 회귀 테스트 케이스(10개) | ai-integration-engineer |
| 통합 e2e 테스트 (API → Service → mock LLM → DB) | spring-developer |

---

## 9. spring-developer 통합 예시 (참고용)

```kotlin
@RestController
@RequestMapping("/api/attempts/{attemptId}/ai-review")
class AiReviewController(
    private val jobService: JobService,
    private val attemptRepo: AttemptRepository,
) {
    @PostMapping
    fun request(@PathVariable attemptId: UUID, @AuthenticationPrincipal user: User): JobAcceptedAi {
        val attempt = attemptRepo.findByIdAndUserId(attemptId, user.id)
            ?: throw NotFoundException("ATTEMPT_NOT_FOUND")
        if (attempt.status != AttemptStatus.ACCEPTED) {
            throw BadRequestException("ATTEMPT_NOT_ACCEPTED")
        }
        val job = jobService.enqueue(
            type = JobType.AI_REVIEW,
            userId = user.id,
            payload = mapOf("attemptId" to attemptId, "promptVersion" to "review-v1"),
        )
        return JobAcceptedAi(jobId = job.id, statusUrl = "/api/jobs/${job.id}")
    }
}

@Component
class AiPoller(
    private val reviewService: ReviewService,
    private val hintService: HintService,
    private val generationService: GenerationService,
    private val jobRepo: JobRepository,
) {
    @Scheduled(fixedDelay = 500)
    fun poll() {
        val job = jobRepo.leaseNextAiJob() ?: return
        try {
            val result: Any = when (job.type) {
                JobType.AI_REVIEW -> reviewService.reviewCode(buildReviewInput(job))
                JobType.AI_HINT -> hintService.generateHint(buildHintInput(job))
                JobType.AI_GENERATE_PROBLEM -> generationService.generateProblem(buildGenerateInput(job))
                else -> return
            }
            jobRepo.markSucceeded(job.id, objectMapper.writeValueAsString(result))
        } catch (e: LLMBudgetExceededException) {
            jobRepo.markFailed(job.id, "AI_BUDGET_EXCEEDED", e.message)
        } catch (e: LLMCallFailedException) {
            jobRepo.markFailed(job.id, e.errorCode, e.message)
        }
    }
}
```

---

## 10. 검증 체크리스트 (Wave A 종료 조건)

- [x] `LLMClient` 인터페이스 + 모든 DTO 정의
- [x] 3개 Service(`HintService`, `ReviewService`, `GenerationService`) 인터페이스 시그니처
- [x] `AIBudgetService`, `AIResponseCache` 인터페이스
- [x] 예외 → HTTP 매핑 표
- [x] data model §2.9 AIInteraction 필드와 정합 확인 (model/prompt_version/cache_key/cost_cents/cache_hit)
- [x] API 계약 `AiReviewResult`, `AiHintResult`, `AiGenerateResultPreview` 와 응답 DTO 정합
- [x] PRD F4/F5/F9, $5/day cap, 24h cache, no-answer guard(코드 블록 금지) 모두 인터페이스에 반영
- [x] `SandboxExecutor` 의존 명시 (sandbox-engineer 인터페이스 대기)
