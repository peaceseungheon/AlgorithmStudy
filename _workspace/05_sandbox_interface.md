# AlgoStudy — Sandbox Runner 인터페이스 명세

**문서 버전:** 1.0
**작성자:** sandbox-engineer
**작성일:** 2026-05-20
**상태:** Wave A 확정안 (Spring 통합용)
**입력 문서:**
- `_workspace/02_system_architect_architecture.md` (§2.3 sandbox-runner, §4 동기/비동기, §8.2 격리 정책)
- `_workspace/03_backend_architect_data_model.md` (§2.3.1 `test_cases` JSONB 스키마, B2)
- `_workspace/03_backend_architect_api_contract.yaml` (AttemptStatus, AttemptCaseResult, AttemptDetail)

**대상 독자:** spring-developer (`HttpSandboxExecutor` 구현), security-reviewer (격리 정책 검증), ai-integration-engineer (AI 생성 문제 검증 시 호출 경로 인지)

---

## 0. 요약 (TL;DR)

- sandbox-runner는 **Spring 외부 컨테이너**. 서비스명 `sandbox-runner`, 포트 `8081`, 단일 엔드포인트 **`POST /execute`** (+ `GET /health`).
- 모든 필드는 **snake_case JSON**. Spring 측은 Jackson `PropertyNamingStrategies.SnakeCaseStrategy` 또는 `@JsonProperty` 로 매핑.
- 요청은 한 번에 **여러 test_case** 를 전달. 응답에는 케이스별 결과 배열 + 종합 verdict 1개.
- 각 케이스는 **독립 컨테이너**(1 케이스 = 1 컨테이너, 재사용 금지). 컴파일이 필요한 언어는 컨테이너 내부에서 `compile && run` 묶음.
- 시간/메모리/출력/프로세스 한도는 요청 페이로드의 `limits` 와 sandbox-runner 기본값 중 **더 보수적인 값**을 적용.
- **Verdict / Status 매핑은 §3 표를 단일 진실 출처로 사용**. Spring `AttemptStatus` enum 과 1:1 매핑.

---

## 1. 통신 경계

```
Spring backend GradePoller
        │
        ▼ HTTP/1.1 POST /execute  (Content-Type: application/json)
sandbox-runner:8081  ── docker run --rm --network=none ... (per-case)
        ▲
        └── HTTP 200 application/json (JudgeResult)
```

- **인증 없음.** Compose 내부 네트워크 격리만 신뢰. 외부 노출 금지(Caddy 라우팅에서 `/api/*` 만 backend 로 보냄, sandbox 포트는 외부 publish 안 함 — 운영 시 `expose`).
- **타임아웃(서버 측):** 클라이언트는 `request_timeout_ms = sum(per_case_time_limit) + (case_count * 1500ms 오버헤드) + 5000ms` 이상으로 잡을 것을 권장. sandbox-runner 는 hard cap **120,000ms**.
- **동시성:** sandbox-runner 는 `MAX_CONCURRENT` (기본 1, A4 단일 사용자 가정) 동시 실행만 허용. 초과 요청은 **429** + `Retry-After` 헤더.
- **멱등성:** 명시적이지 않다. 같은 `attempt_id` 로 두 번 호출하면 두 번 실행한다(컨테이너 이름 충돌은 suffix 로 회피). Spring 측이 GradePoller 의 `FOR UPDATE SKIP LOCKED` 로 중복 방지.

---

## 2. 엔드포인트

### 2.1 `POST /execute`

#### 2.1.1 Request Body — `ExecuteRequest`

```json
{
  "attempt_id": "9e1b3a8a-1f24-4a8a-b3c0-31a3e8d0b2a1",
  "language": "python",
  "code": "import sys\nfor line in sys.stdin:\n    print(int(line)*2)\n",
  "test_cases": [
    {
      "index": 0,
      "stdin": "4\n",
      "expected_stdout": "8\n",
      "hidden": false,
      "weight": 1,
      "label": "sample"
    },
    {
      "index": 1,
      "stdin": "1000000\n",
      "expected_stdout": "2000000\n",
      "hidden": true,
      "weight": 2
    }
  ],
  "limits": {
    "time_limit_ms": 2000,
    "memory_limit_kb": 262144,
    "compile_time_limit_ms": 10000,
    "output_limit_bytes": 65536,
    "pids_limit": 64
  },
  "options": {
    "stop_on_first_failure": false,
    "compare_mode": "trim_trailing_whitespace"
  }
}
```

| 필드 | 타입 | 필수 | 설명 |
|------|------|------|------|
| `attempt_id` | string (UUID) | required | Spring `attempt.id`. 컨테이너 이름 `judge-{attempt_id}-{index}` 에 사용. 로깅 키. |
| `language` | enum string | required | `python` \| `java` \| `javascript`. (V2: `cpp`, `kotlin`, `go`). |
| `code` | string | required | 사용자 소스 코드. 최대 100,000자. UTF-8. |
| `test_cases` | array | required, minItems=1, maxItems=200 | 케이스 배열. **순서 보존**. `index` 가 응답과 매칭. |
| `test_cases[].index` | integer | required | 0-based. 응답의 `cases[].index` 와 동일. |
| `test_cases[].stdin` | string | required | 표준 입력 본문. 최대 1 MiB per case. |
| `test_cases[].expected_stdout` | string | required | 비교 기준. 비교는 `options.compare_mode` 따름. |
| `test_cases[].hidden` | boolean | default `false` | sandbox-runner 자체는 hidden 처리 하지 않음(원본 그대로 채점). **마스킹 책임은 Spring 응답 직렬화 단계**. |
| `test_cases[].weight` | integer | default `1` | sandbox-runner 는 단순 echo. 가중합산은 Spring 책임. |
| `test_cases[].label` | string | optional | 식별용 라벨. 응답에 echo. |
| `limits.time_limit_ms` | integer | optional | per-case wall clock. 기본 `problem.time_limit_ms`(2000). sandbox-runner 기본 5000, **하한 100, 상한 30000**. |
| `limits.memory_limit_kb` | integer | optional | `--memory` 적용. 기본 262144 (256MB). 상한 524288 (512MB). |
| `limits.compile_time_limit_ms` | integer | optional | 컴파일 단계 별도 시간. Java 만 의미 있음. 기본 10000. |
| `limits.output_limit_bytes` | integer | optional | stdout+stderr 합산 truncate 임계. 기본 65536. **항상 적용**(상한 강제). |
| `limits.pids_limit` | integer | optional | 기본 64. sandbox-runner 가 항상 적용. 요청값은 더 작은 쪽으로만 허용. |
| `options.stop_on_first_failure` | boolean | default `false` | true 면 첫 비-PASS 케이스에서 중단. 남은 케이스는 응답에서 생략. |
| `options.compare_mode` | enum | default `trim_trailing_whitespace` | `exact` \| `trim_trailing_whitespace` \| `ignore_trailing_newline`. (Float 비교는 V2). |

**검증 실패 시 400 + `INVALID_PAYLOAD`** (§4 에러 응답).

#### 2.1.2 Response Body (200 OK) — `JudgeResult`

```json
{
  "attempt_id": "9e1b3a8a-1f24-4a8a-b3c0-31a3e8d0b2a1",
  "language": "python",
  "judge_version": "sandbox-runner-1.0.0+py3.12",
  "status": "WRONG_ANSWER",
  "passed_count": 1,
  "total_count": 2,
  "max_runtime_ms": 1240,
  "max_memory_kb": 18200,
  "compile": {
    "performed": false,
    "success": true,
    "duration_ms": 0,
    "stderr": ""
  },
  "cases": [
    {
      "index": 0,
      "label": "sample",
      "status": "PASS",
      "runtime_ms": 32,
      "memory_kb": 12100,
      "exit_code": 0,
      "stdin_preview": "4\n",
      "expected_stdout_preview": "8\n",
      "actual_stdout_preview": "8\n",
      "stderr_preview": "",
      "stdout_truncated": false,
      "stderr_truncated": false
    },
    {
      "index": 1,
      "label": null,
      "status": "WRONG_ANSWER",
      "runtime_ms": 1240,
      "memory_kb": 18200,
      "exit_code": 0,
      "stdin_preview": "1000000\n",
      "expected_stdout_preview": "2000000\n",
      "actual_stdout_preview": "1999998\n",
      "stderr_preview": "",
      "stdout_truncated": false,
      "stderr_truncated": false
    }
  ],
  "started_at": "2026-05-20T03:14:15Z",
  "finished_at": "2026-05-20T03:14:17Z"
}
```

**Top-level 필드:**

| 필드 | 타입 | 설명 |
|------|------|------|
| `attempt_id` | string (UUID) | 요청 echo. |
| `language` | enum string | 요청 echo. |
| `judge_version` | string | sandbox-runner 빌드 ID + 런타임 버전. Spring `attempt.judge_result.judgeVersion` 에 저장. |
| `status` | enum string | **종합 verdict.** §3 표 참조. Spring `AttemptStatus` 와 1:1. |
| `passed_count` | integer | `status="PASS"` 케이스 수. |
| `total_count` | integer | 실행된 케이스 수. `stop_on_first_failure=true` 라도 전체 개수가 아니라 **실행한 수**. |
| `max_runtime_ms` | integer | 케이스들 중 최대값 (PASS·FAIL 포함). |
| `max_memory_kb` | integer | 케이스들 중 최대값. cgroups memory.peak 기준. |
| `compile` | object | 컴파일 단계 결과. 컴파일 불필요한 언어는 `performed=false`. |
| `compile.performed` | boolean | 컴파일 시도 여부. |
| `compile.success` | boolean | 컴파일 성공 여부. `false` 면 모든 case status=`SKIPPED`, top-level status=`COMPILE_ERROR`. |
| `compile.duration_ms` | integer | 컴파일 소요 시간. |
| `compile.stderr` | string | 컴파일러 stderr (truncate 적용). |
| `cases` | array | 케이스별 결과. 요청 순서대로 `index` 보존. `stop_on_first_failure=true` 면 잘려서 반환됨. |
| `started_at` | string (ISO 8601 Z) | 요청 처리 시작 시각. |
| `finished_at` | string (ISO 8601 Z) | 응답 직전 시각. |

**Per-case (`cases[]`) 필드:**

| 필드 | 타입 | 설명 |
|------|------|------|
| `index` | integer | 요청 case 의 `index` 그대로. |
| `label` | string \| null | 요청 case 의 `label` echo. |
| `status` | enum string | per-case verdict. §3 표 참조. |
| `runtime_ms` | integer | wall-clock. TIMEOUT 이면 `time_limit_ms` 와 동일 또는 약간 큼. |
| `memory_kb` | integer | cgroups memory.peak. MLE 이면 `memory_limit_kb` 근접/초과. |
| `exit_code` | integer | 컨테이너 종료 코드. TIMEOUT/MLE 이면 SIGKILL 137. |
| `stdin_preview` | string | **요청 stdin 의 첫 1024 bytes**. 디버깅용 echo. hidden 마스킹은 Spring 단계. |
| `expected_stdout_preview` | string | **첫 1024 bytes**. |
| `actual_stdout_preview` | string | 컨테이너 stdout 의 첫 1024 bytes. |
| `stderr_preview` | string | 컨테이너 stderr 의 첫 1024 bytes. |
| `stdout_truncated` | boolean | stdout 가 `output_limit_bytes` 초과로 잘렸는지. |
| `stderr_truncated` | boolean | stderr 가 잘렸는지. |

**중요 제약:**
- sandbox-runner 응답 본문 전체는 **2 MiB 이하** 를 보장. 케이스가 많아도 preview 1024B 이라 ~200 케이스 × ~5KB 한도 내.
- 모든 텍스트는 **UTF-8 with `errors='replace'`** 처리 (이진 출력 시 `�`).
- `null` 허용 필드는 위 표에 명시. 그 외는 항상 존재.

### 2.2 `GET /health`

```json
{
  "status": "ok",
  "docker_ping_ms": 4,
  "concurrent_in_flight": 0,
  "max_concurrent": 1,
  "images": {
    "python": "ready",
    "java": "ready",
    "javascript": "ready"
  },
  "version": "sandbox-runner-1.0.0+py3.12"
}
```

- `status="ok" | "degraded" | "down"`. Docker daemon 응답 실패 또는 이미지 누락 시 `degraded`.
- Spring `HttpSandboxExecutor.isHealthy()` 또는 actuator readiness 통합에 사용.

---

## 3. Status / Verdict 매핑

### 3.1 단일 진실 출처 표

| sandbox `cases[].status` | sandbox `top-level status` | Spring `AttemptStatus` | DB `attempt.judge_result.cases[].verdict` | API 응답 노출명 | 의미 |
|---|---|---|---|---|---|
| `PASS` | (모두 PASS 면) `ACCEPTED` | `ACCEPTED` | `AC` | `AC` | 정답 |
| `WRONG_ANSWER` | `WRONG_ANSWER` | `WRONG_ANSWER` | `WA` | `WA` | 출력 불일치 |
| `TIMEOUT` | `TIME_LIMIT` | `TIME_LIMIT` | `TLE` | `TLE` | wall-clock 초과 |
| `MEMORY_LIMIT` | `MEMORY_LIMIT` | `MEMORY_LIMIT` | `MLE` | `MLE` | cgroups OOM |
| `RUNTIME_ERROR` | `RUNTIME_ERROR` | `RUNTIME_ERROR` | `RE` | `RE` | 비-0 exit code (compile 통과 후) |
| `OUTPUT_LIMIT` | `RUNTIME_ERROR` | `RUNTIME_ERROR` | `RE` | `RE` | stdout/stderr 64KB 초과로 강제 kill |
| `COMPILE_ERROR` | `COMPILE_ERROR` | `COMPILE_ERROR` | `RE` (case 단위에선 표기 안 함, top-level COMPILE_ERROR) | `CE` | 컴파일 실패 |
| `SKIPPED` | (top-level 따라감) | (top-level 따라감) | — | — | `compile.success=false` 또는 `stop_on_first_failure` 이후 |
| `SANDBOX_ERROR` | `SYSTEM_ERROR` | `SYSTEM_ERROR` | — | — | sandbox-runner 내부 오류 (Docker daemon 등) |

**Top-level 결정 규칙 (sandbox-runner 가 적용):**
1. `compile.performed=true && compile.success=false` → `COMPILE_ERROR`.
2. 모든 실행된 case `status="PASS"` → `ACCEPTED`.
3. 그 외에는 첫 번째 비-PASS case 의 `status` 매핑값. (우선순위 SANDBOX_ERROR > MEMORY_LIMIT > TIME_LIMIT > RUNTIME_ERROR > WRONG_ANSWER).

### 3.2 Spring `AttemptStatus` enum 확인

`03_backend_architect_api_contract.yaml` 정의:
```
[SUBMITTED, JUDGING, ACCEPTED, WRONG_ANSWER, TIME_LIMIT, MEMORY_LIMIT, RUNTIME_ERROR, COMPILE_ERROR, SYSTEM_ERROR]
```

sandbox-runner top-level 은 `JUDGING`/`SUBMITTED` 를 **반환하지 않는다** (그건 Spring 상태). `ACCEPTED|WRONG_ANSWER|TIME_LIMIT|MEMORY_LIMIT|RUNTIME_ERROR|COMPILE_ERROR|SYSTEM_ERROR` 7종만 발생.

### 3.3 Spring `attempt.judge_result.cases[].verdict` 매핑

API 계약은 `AC|WA|TLE|MLE|RE` 5종. Spring 측 매핑 헬퍼:

```kotlin
fun toAttemptVerdict(caseStatus: String): String = when (caseStatus) {
    "PASS" -> "AC"
    "WRONG_ANSWER" -> "WA"
    "TIMEOUT" -> "TLE"
    "MEMORY_LIMIT" -> "MLE"
    "RUNTIME_ERROR", "OUTPUT_LIMIT" -> "RE"
    "COMPILE_ERROR", "SKIPPED", "SANDBOX_ERROR" -> "RE" // case-level 노출에는 RE 로 통일
    else -> "RE"
}
```

---

## 4. 에러 응답 (HTTP 4xx/5xx)

성공이 아닌 경우 sandbox-runner 는 다음 envelope 를 반환한다. **Spring API envelope 와 별개** — Spring 의 `HttpSandboxExecutor` 가 이를 받아 `SYSTEM_ERROR`/`SANDBOX_UNAVAILABLE` 등으로 변환.

```json
{
  "error": {
    "code": "INVALID_PAYLOAD",
    "message": "test_cases must contain at least 1 item",
    "details": {
      "field": "test_cases",
      "reason": "min_items"
    }
  },
  "request_id": "req-7c1f...",
  "occurred_at": "2026-05-20T03:14:15Z"
}
```

| HTTP | `error.code` | 발생 조건 | Spring 매핑 |
|------|--------------|-----------|-------------|
| 400 | `INVALID_PAYLOAD` | JSON 파싱 실패, 스키마 위반, 한도 초과(코드 100k 초과 등) | `SYSTEM_ERROR` + 잡 `FAILED` |
| 400 | `UNSUPPORTED_LANGUAGE` | `language` 가 enum 외 값 | `SYSTEM_ERROR` |
| 413 | `PAYLOAD_TOO_LARGE` | request body 가 5 MiB 초과 | `SYSTEM_ERROR` |
| 429 | `CAPACITY_EXCEEDED` | `MAX_CONCURRENT` 초과. `Retry-After: <초>` 헤더 동봉. | Spring 은 200ms 백오프 + 3회 재시도, 모두 실패하면 `SYSTEM_ERROR` |
| 500 | `INTERNAL_ERROR` | 예상치 못한 예외 | `SYSTEM_ERROR` |
| 503 | `DOCKER_UNAVAILABLE` | Docker daemon ping 실패 | `SANDBOX_UNAVAILABLE` (API ErrorCode), 잡 `FAILED` + `error.code=SANDBOX_UNAVAILABLE` |
| 503 | `IMAGE_MISSING` | 요청 언어 이미지가 로컬에 없음 | `SANDBOX_UNAVAILABLE` |

**참고:** 사용자 코드 실행 결과(컴파일 실패, 런타임 에러, TLE 등)는 **모두 200 OK** + `status` 필드로 표현. HTTP 4xx/5xx 는 시스템 단의 문제만 의미.

---

## 5. Spring 측 권장 인터페이스 (참조용)

sandbox-engineer 가 강제하지는 않지만 본 명세와 정합하려면 다음 모양을 권장. 최종 결정은 spring-developer.

```kotlin
// app/sandbox/SandboxExecutor.kt
interface SandboxExecutor {
    fun execute(req: SandboxExecuteRequest): SandboxExecuteResult
    fun isHealthy(): Boolean
}

// app/sandbox/dto/SandboxExecuteRequest.kt   (snake_case 직렬화)
data class SandboxExecuteRequest(
    val attemptId: UUID,
    val language: String,           // "python" | "java" | "javascript"
    val code: String,
    val testCases: List<SandboxTestCase>,
    val limits: SandboxLimits,
    val options: SandboxOptions = SandboxOptions(),
)
data class SandboxTestCase(
    val index: Int,
    val stdin: String,
    val expectedStdout: String,
    val hidden: Boolean = false,
    val weight: Int = 1,
    val label: String? = null,
)
data class SandboxLimits(
    val timeLimitMs: Int,           // problem.time_limit_ms
    val memoryLimitKb: Int,         // problem.memory_limit_kb
    val compileTimeLimitMs: Int = 10_000,
    val outputLimitBytes: Int = 65_536,
    val pidsLimit: Int = 64,
)
data class SandboxOptions(
    val stopOnFirstFailure: Boolean = false,
    val compareMode: String = "trim_trailing_whitespace",
)

// app/sandbox/dto/SandboxExecuteResult.kt
data class SandboxExecuteResult(
    val attemptId: UUID,
    val language: String,
    val judgeVersion: String,
    val status: String,             // ACCEPTED | WRONG_ANSWER | TIME_LIMIT | MEMORY_LIMIT | RUNTIME_ERROR | COMPILE_ERROR | SYSTEM_ERROR
    val passedCount: Int,
    val totalCount: Int,
    val maxRuntimeMs: Int,
    val maxMemoryKb: Int,
    val compile: SandboxCompileInfo,
    val cases: List<SandboxCaseResult>,
    val startedAt: Instant,
    val finishedAt: Instant,
)
data class SandboxCompileInfo(
    val performed: Boolean,
    val success: Boolean,
    val durationMs: Int,
    val stderr: String,
)
data class SandboxCaseResult(
    val index: Int,
    val label: String?,
    val status: String,             // PASS|WRONG_ANSWER|TIMEOUT|MEMORY_LIMIT|RUNTIME_ERROR|OUTPUT_LIMIT|COMPILE_ERROR|SKIPPED|SANDBOX_ERROR
    val runtimeMs: Int,
    val memoryKb: Int,
    val exitCode: Int,
    val stdinPreview: String,
    val expectedStdoutPreview: String,
    val actualStdoutPreview: String,
    val stderrPreview: String,
    val stdoutTruncated: Boolean,
    val stderrTruncated: Boolean,
)

// app/sandbox/http/HttpSandboxExecutor.kt
@Component
class HttpSandboxExecutor(
    @Value("\${sandbox.base-url:http://sandbox-runner:8081}") private val baseUrl: String,
    private val restClient: RestClient,
) : SandboxExecutor {
    override fun execute(req: SandboxExecuteRequest): SandboxExecuteResult =
        restClient.post()
            .uri("$baseUrl/execute")
            .body(req)
            .retrieve()
            .body(SandboxExecuteResult::class.java)
            ?: throw SandboxUnavailableException("empty response from sandbox-runner")

    override fun isHealthy(): Boolean = try {
        restClient.get().uri("$baseUrl/health").retrieve().toBodilessEntity()
        true
    } catch (_: Exception) { false }
}
```

Jackson 직렬화 설정 (필수):
```kotlin
ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
```
또는 DTO 단위 `@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)`.

---

## 6. 보안 정책 (sandbox-runner 가 강제, Spring 신뢰 가능)

각 case 실행 컨테이너는 sandbox-runner 가 다음 옵션으로 띄운다 (Spring 은 별도로 검증할 필요 없음, security-reviewer 가 검증):

```
--rm
--network=none
--read-only
--tmpfs /sandbox:rw,size=64m,mode=1777
--memory=<limits.memory_limit_kb>k
--memory-swap=<limits.memory_limit_kb>k
--cpus=1.0
--pids-limit=<limits.pids_limit>
--user=1000:1000
--cap-drop=ALL
--security-opt=no-new-privileges
--security-opt=seccomp=default
--ulimit nofile=64:64
--name judge-<attempt_id>-<index>-<rand>
```

- 컴파일+실행 분리: Java 는 컴파일/실행 각각 별 컨테이너. 컴파일 산출물은 sandbox-runner host 의 tmpdir 에 보관 후 실행 컨테이너에 read-only bind mount.
- 출력 truncate: stdout/stderr 합산 `output_limit_bytes` 초과 시 컨테이너 SIGKILL → `OUTPUT_LIMIT`.
- 컨테이너 wait timeout: `time_limit_ms + 500ms` (시작 오버헤드 흡수) 이후 명시적 `container.kill()` 호출. wait 만 의존 금지.

---

## 7. 변경 관리

본 문서가 변경되면 sandbox-engineer 는 spring-developer 에게 SendMessage 로 알린다. **Wave B 구현 결과 본 명세와 일부 필드가 변경될 수 있다** — 그 경우 본 문서를 v1.1 로 갱신 + spring-developer 에게 diff 전달.

**현재 미해결 결정:**
- _(없음)_ — 1.0 확정.

**향후 확장 (V2):**
- `language` 에 `cpp`, `kotlin`, `go` 추가 → `compile.performed=true` 케이스 늘어남.
- `options.compare_mode` 에 `numeric_tolerance` 추가 (부동소수 비교).
- multi-tenant 시 `tenant_id` 필드 + per-tenant `MAX_CONCURRENT` 분리.

---

## 8. 체크리스트 (Spring 통합 시)

- [ ] `HttpSandboxExecutor` 가 snake_case 직렬화/역직렬화 설정 완료
- [ ] `SandboxExecuteResult.status` → `AttemptStatus` 매핑 헬퍼 작성 (§3.1 표)
- [ ] `SandboxExecuteResult.cases[].status` → `cases[].verdict` 매핑 헬퍼 작성 (§3.3)
- [ ] hidden 마스킹은 Spring 응답 직렬화 단계에서 수행 (sandbox-runner 는 raw 반환)
- [ ] HTTP 4xx/5xx 에러 처리: 503 → `SANDBOX_UNAVAILABLE`, 그 외 → `SYSTEM_ERROR`
- [ ] 429 (`CAPACITY_EXCEEDED`) 수신 시 200ms 백오프 + 3회 재시도
- [ ] RestClient 타임아웃 = `Σtime_limit + 케이스수*1500 + 5000ms` (최소 30s, 최대 130s)
- [ ] sandbox-runner 헬스체크 통합 (선택)
