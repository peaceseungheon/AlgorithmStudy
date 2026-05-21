---
name: implementing-spring-boot-feature
description: Spring Boot (Kotlin/Java) 백엔드 기능을 구현한다. Controller/Service/Repository 레이어 분리, DTO/엔티티 분리, @Transactional 경계, envelope 응답, 비동기 작업 큐, JUnit 테스트 패턴, Flyway 마이그레이션 통합을 다룬다. Spring Boot 백엔드 구현, JPA, REST 컨트롤러, 서비스 레이어, 비동기 작업 구현 시 반드시 사용한다.
---

# Implementing Spring Boot Feature — Spring Boot 기능 구현 표준

## 왜 이 스킬이 필요한가

backend-architect의 계약을 받아 구현할 때, 일관된 레이어링/트랜잭션 경계/응답 형식/테스트 패턴이 없으면 spring-developer가 매번 다른 스타일로 구현하여 React 통합과 QA가 혼란에 빠진다. 이 스킬은 이 프로젝트의 Spring 구현 컨벤션을 강제한다.

## 권장 언어

**Kotlin 권장.** Java도 가능하지만 NPE/DTO/record 측면에서 Kotlin이 더 안전하고 짧다. 본 가이드는 Kotlin 예시를 사용하지만 Java로 옮길 수 있도록 의도적으로 단순한 패턴만 사용한다.

## 1. 패키지 구조

```
app/
├── problem/
│   ├── ProblemController.kt
│   ├── ProblemService.kt
│   ├── ProblemRepository.kt
│   ├── Problem.kt              # JPA Entity
│   ├── dto/
│   │   ├── ProblemResponse.kt
│   │   ├── CreateProblemRequest.kt
│   │   └── UpdateProblemRequest.kt
│   └── exception/
│       └── ProblemNotFoundException.kt
└── common/
    ├── response/
    │   ├── ApiEnvelope.kt
    │   └── ErrorEnvelope.kt
    ├── exception/
    │   └── GlobalExceptionHandler.kt
    └── security/
        └── SecurityConfig.kt
```

도메인 패키지 안에서만 도메인 클래스를 import한다. cross-package 의존은 항상 인터페이스 경유.

## 2. 레이어 책임

### Controller
- 요청 검증 (@Valid)
- 인증된 사용자 추출 (`@AuthenticationPrincipal`)
- Service 호출
- DTO 매핑
- envelope 래핑

**금지:** Repository 직접 호출, 비즈니스 로직, 트랜잭션 시작.

```kotlin
@RestController
@RequestMapping("/problems")
class ProblemController(private val service: ProblemService) {

  @GetMapping("/{id}")
  fun get(@PathVariable id: UUID): ApiEnvelope<ProblemResponse> {
    val problem = service.findById(id)
    return ApiEnvelope.success(ProblemResponse.from(problem))
  }
}
```

### Service
- 비즈니스 로직, 트랜잭션 경계
- 도메인 예외 발생 (`throw ProblemNotFoundException(id)`)
- Repository 호출
- 외부 IO(LLM/Sandbox)는 트랜잭션 밖에서 호출하거나, 비동기 작업으로 분리

**금지:** HTTP/응답 형식 의존, DTO 직접 반환 (엔티티 또는 도메인 모델 반환).

```kotlin
@Service
class ProblemService(
  private val repo: ProblemRepository,
  private val tagRepo: TagRepository,
) {

  @Transactional(readOnly = true)
  fun findById(id: UUID): Problem =
    repo.findById(id).orElseThrow { ProblemNotFoundException(id) }

  @Transactional
  fun create(userId: UUID, req: CreateProblemRequest): Problem {
    val problem = Problem(
      title = req.title,
      description = req.description,
      difficulty = req.difficulty,
      source = ProblemSource.MANUAL,
      testCases = req.testCases,
      createdByUserId = userId,
    )
    return repo.save(problem)
  }
}
```

### Repository
- Spring Data JPA 인터페이스
- 복잡 쿼리는 `@Query` 또는 Querydsl
- 도메인 메서드명 사용 (`findByUserIdAndDueDateBefore`)

```kotlin
interface ProblemRepository : JpaRepository<Problem, UUID> {
  fun findByCreatedByUserIdOrderByCreatedAtDesc(userId: UUID, pageable: Pageable): Page<Problem>
}
```

## 3. DTO 패턴

- 요청: `CreateXRequest`, `UpdateXRequest` (data class + validation)
- 응답: `XResponse` (data class + `companion object { fun from(entity: X): XResponse }`)
- **엔티티를 그대로 직렬화 금지.** 항상 DTO 매핑.

```kotlin
data class ProblemResponse(
  val id: UUID,
  val title: String,
  val difficulty: Difficulty,
  val tags: List<String>,
) {
  companion object {
    fun from(p: Problem) = ProblemResponse(
      id = p.id,
      title = p.title,
      difficulty = p.difficulty,
      tags = p.tags.map { it.name },
    )
  }
}
```

## 4. Envelope 응답

```kotlin
data class ApiEnvelope<T>(
  val success: Boolean,
  val data: T? = null,
  val meta: Map<String, Any>? = null,
) {
  companion object {
    fun <T> success(data: T, meta: Map<String, Any>? = null) =
      ApiEnvelope(success = true, data = data, meta = meta)
  }
}

data class ErrorEnvelope(
  val success: Boolean = false,
  val error: ErrorBody,
)
data class ErrorBody(val code: String, val message: String, val details: Map<String, Any>? = null)
```

## 5. 전역 예외 처리

```kotlin
@RestControllerAdvice
class GlobalExceptionHandler {

  @ExceptionHandler(ProblemNotFoundException::class)
  fun problemNotFound(e: ProblemNotFoundException): ResponseEntity<ErrorEnvelope> =
    ResponseEntity.status(404).body(
      ErrorEnvelope(error = ErrorBody("PROBLEM_NOT_FOUND", e.message ?: ""))
    )

  @ExceptionHandler(MethodArgumentNotValidException::class)
  fun validation(e: MethodArgumentNotValidException): ResponseEntity<ErrorEnvelope> {
    val details = e.bindingResult.fieldErrors.associate { it.field to (it.defaultMessage ?: "invalid") }
    return ResponseEntity.status(400).body(
      ErrorEnvelope(error = ErrorBody("VALIDATION_ERROR", "검증 실패", details))
    )
  }
}
```

## 6. 비동기 작업 패턴 (Job 큐)

```kotlin
// 1. 제출 — 즉시 Job 생성 + 202 반환
@Transactional
fun submitAttempt(userId: UUID, req: SubmitAttemptRequest): JobSubmitResult {
  val attempt = attemptRepo.save(Attempt(userId = userId, problemId = req.problemId, language = req.language, code = req.code, status = AttemptStatus.SUBMITTED))
  val job = jobRepo.save(Job(type = "JUDGE_ATTEMPT", status = JobStatus.PENDING, payload = mapOf("attemptId" to attempt.id)))
  return JobSubmitResult(jobId = job.id, attemptId = attempt.id)
}

// 2. 워커 — @Scheduled로 폴링
@Component
class JudgeWorker(
  private val jobRepo: JobRepository,
  private val attemptRepo: AttemptRepository,
  private val sandboxExecutor: SandboxExecutor,
) {
  @Scheduled(fixedDelay = 500)
  @Transactional
  fun pollAndExecute() {
    val job = jobRepo.findFirstPendingByTypeForUpdateSkipLocked("JUDGE_ATTEMPT") ?: return
    job.status = JobStatus.RUNNING
    job.startedAt = Instant.now()
    jobRepo.save(job)

    try {
      val attemptId = UUID.fromString(job.payload["attemptId"] as String)
      val attempt = attemptRepo.findById(attemptId).orElseThrow()
      val result = sandboxExecutor.execute(attempt)  // 외부 IO, 트랜잭션 짧게 분리하는 것 권장

      attempt.applyJudgeResult(result)
      job.complete(result)
    } catch (e: Exception) {
      job.fail(e.message ?: "unknown")
    }
  }
}
```

**중요:** sandbox 호출은 길다. 워커 메서드의 @Transactional은 작업 시작 시 잠깐만 (status만 업데이트). 실제 실행 후 다시 짧은 트랜잭션으로 결과 저장.

## 7. 외부 인터페이스 (sandbox, LLM)

```kotlin
// app/sandbox/SandboxExecutor.kt
interface SandboxExecutor {
  fun execute(attempt: Attempt): JudgeResult
}

// app/ai/LLMClient.kt
interface LLMClient {
  fun complete(req: CompletionRequest): CompletionResponse
}
```

구현체는 별도 패키지(`app.sandbox.http.HttpSandboxExecutor`, `app.ai.claude.ClaudeLLMClient`)에서 작성. Spring 빈으로 등록.

## 8. 테스트

### 단위 테스트 (Service)
```kotlin
@ExtendWith(MockKExtension::class)
class ProblemServiceTest {
  @MockK lateinit var repo: ProblemRepository
  @InjectMockKs lateinit var service: ProblemService

  @Test fun `findById returns problem when exists`() {
    val problem = Problem(/*...*/)
    every { repo.findById(problem.id) } returns Optional.of(problem)
    assertEquals(problem, service.findById(problem.id))
  }

  @Test fun `findById throws when not found`() {
    every { repo.findById(any()) } returns Optional.empty()
    assertThrows<ProblemNotFoundException> { service.findById(UUID.randomUUID()) }
  }
}
```

### 통합 테스트 (Controller + DB)
```kotlin
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ProblemControllerIntegrationTest {
  @Autowired lateinit var mockMvc: MockMvc

  @Test fun `GET problems returns envelope`() {
    mockMvc.perform(get("/problems/$id"))
      .andExpect(status().isOk)
      .andExpect(jsonPath("$.success").value(true))
      .andExpect(jsonPath("$.data.id").value(id.toString()))
  }
}
```

**DB는 Testcontainers + PostgreSQL을 권장.** H2는 JSON/UUID 지원 차이로 위험.

### 모킹 정책
- LLM/Sandbox는 항상 mock (테스트가 외부 API 호출하면 안 됨)
- DB는 실제(Testcontainers) — 마이그레이션 검증 포함

## 9. Flyway 통합

- 경로: `src/main/resources/db/migration/V{n}__{desc}.sql`
- 엔티티 변경 시 새 마이그레이션 추가, 기존 마이그레이션 수정 금지
- 운영 적용 전 staging에서 dry-run

## 10. 보안 통합

- `SecurityConfig`에서 JWT 필터 추가, 보호 경로 명시
- 인증된 사용자는 `@AuthenticationPrincipal CurrentUser user`로 받기
- 모든 조회/수정은 ownership 체크 (예: Attempt를 조회할 때 attempt.userId == currentUser.id)

## 작성 시 함정

| 함정 | 회피 |
|------|------|
| Controller에서 Repository 직접 호출 | 항상 Service 경유 |
| 엔티티를 응답으로 그대로 반환 | DTO 매핑 강제 — 순환 참조/lazy 직렬화 사고 방지 |
| LLM/Sandbox 호출을 @Transactional 안에서 | 트랜잭션 길어짐 + 외부 실패 시 롤백 문제 |
| Repository에 비즈니스 로직 | Service로 옮김 |
| 예외를 RuntimeException 그대로 던짐 | 도메인 예외 클래스 정의 → GlobalExceptionHandler에서 매핑 |
| 통합 테스트에 H2 사용 | Testcontainers + PostgreSQL — JSON/UUID 차이로 통과한 테스트가 운영 실패 |
| ownership 체크 누락 | 모든 user 데이터 접근에 `attempt.userId == userId` 검증 (IDOR 방지) |

## 검증 체크리스트

- [ ] 모든 Controller가 Service만 호출하는가
- [ ] 모든 응답이 ApiEnvelope/ErrorEnvelope 형식인가
- [ ] 비동기 작업이 Job 큐 패턴인가
- [ ] LLM/Sandbox 호출이 트랜잭션 밖에 있는가
- [ ] 모든 user 데이터 접근에 ownership 체크가 있는가
- [ ] 단위 + 통합 테스트가 핵심 경로를 커버하는가
- [ ] Testcontainers로 PostgreSQL 통합 테스트가 실행 가능한가
