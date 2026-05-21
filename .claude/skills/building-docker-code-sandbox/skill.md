---
name: building-docker-code-sandbox
description: 사용자 코드를 Docker 컨테이너에서 격리 실행하는 채점 샌드박스를 구축한다. 언어별 베이스 이미지(Python/Java/JS), CPU/메모리/시간/출력 제한, 네트워크 차단, read-only fs, 테스트케이스 stdin 주입, 구조화된 결과 반환을 다룬다. 보안 격리가 핵심. Docker 샌드박스, 코드 실행 환경, 채점 엔진 구현 시 반드시 사용한다.
---

# Building Docker Code Sandbox — Docker 기반 채점 샌드박스 구축

## 왜 이 스킬이 필요한가

사용자 코드는 잠재적으로 적대적이다. 격리 실패는 곧 호스트 침해다. "그냥 컨테이너에서 돌리면 됨"이 아니라 격리 정책(네트워크, 파일시스템, 리소스, 프로세스, 시간)을 모두 동시에 적용해야 한다. 이 스킬은 그 정책과 구현 패턴을 정리한다.

## 1. 아키텍처

```
Spring Backend
    ↓ HTTP POST /execute
Sandbox Runner Service (별도 컨테이너)
    ↓ docker run --rm ...
Per-Submission Container (1 사용자 코드 = 1 컨테이너 = 1 실행)
    ↓ stdin/stdout
Sandbox Runner Service ← 결과 수집
    ↑ HTTP response
Spring Backend
```

**구현 옵션:**
- **A안 (권장):** Python FastAPI로 별도 Sandbox Runner 작성. Docker socket 마운트하여 `docker run`을 수행.
- **B안:** Spring 내부에서 docker-java 라이브러리 사용. 같은 호스트라면 더 단순.

A안 권장 이유: Spring 프로세스가 Docker socket 권한을 가지면 격리 경계가 위태로움. 별도 서비스가 단일 책임을 갖는 것이 보안적으로 명료.

## 2. 언어별 베이스 이미지

Dockerfile 최소화:

```dockerfile
# sandbox/Dockerfile.python
FROM python:3.12-slim
RUN useradd -m -u 1000 runner
USER runner
WORKDIR /sandbox
```

```dockerfile
# sandbox/Dockerfile.java
FROM eclipse-temurin:21-jre-alpine
RUN adduser -D -u 1000 runner
USER runner
WORKDIR /sandbox
```

```dockerfile
# sandbox/Dockerfile.javascript
FROM node:20-alpine
RUN adduser -D -u 1000 runner
USER runner
WORKDIR /sandbox
```

이미지는 미리 빌드/pull. 매 실행마다 빌드 금지.

## 3. 실행 정책 (보안의 핵심)

`docker run`에 반드시 포함해야 할 플래그:

```bash
docker run --rm \
  --name "judge-${attemptId}" \
  --network=none \                # ★ 네트워크 차단
  --read-only \                   # ★ 파일시스템 read-only
  --tmpfs /sandbox:size=64m,mode=1777 \  # ★ 작업 디렉토리만 tmpfs
  --memory=256m \                 # ★ 메모리 제한
  --memory-swap=256m \            # ★ 스왑 금지
  --cpus=1.0 \                    # ★ CPU 제한
  --pids-limit=64 \               # ★ 프로세스 수 제한 (fork bomb 방지)
  --user=1000:1000 \              # ★ 비-root
  --cap-drop=ALL \                # ★ 모든 capability 제거
  --security-opt=no-new-privileges \
  algostudy-runner-python:latest \
  /usr/local/bin/python /sandbox/solution.py
```

**추가:**
- 컨테이너 외부에서 `timeout` 명령으로 5초 hard limit
- 출력 크기 제한: stdout/stderr 합쳐 64KB 초과 시 truncate + flag
- 컨테이너 시작 후 stdin으로 테스트케이스 입력 주입

## 4. 실행 흐름 (Python Runner)

```python
# sandbox/runner/main.py
from fastapi import FastAPI
from pydantic import BaseModel
import docker, tempfile, os, time

app = FastAPI()
docker_client = docker.from_env()

LANGUAGE_CONFIG = {
    "python": {
        "image": "algostudy-runner-python:latest",
        "filename": "solution.py",
        "cmd": ["python", "/sandbox/solution.py"],
    },
    "javascript": {
        "image": "algostudy-runner-js:latest",
        "filename": "solution.js",
        "cmd": ["node", "/sandbox/solution.js"],
    },
    "java": {
        "image": "algostudy-runner-java:latest",
        "filename": "Solution.java",
        "cmd": ["sh", "-c", "javac /sandbox/Solution.java && java -cp /sandbox Solution"],
    },
}

class TestCase(BaseModel):
    input: str
    expected_output: str

class ExecuteRequest(BaseModel):
    attempt_id: str
    language: str
    code: str
    test_cases: list[TestCase]
    time_limit_ms: int = 2000
    memory_limit_kb: int = 262144

@app.post("/execute")
def execute(req: ExecuteRequest):
    cfg = LANGUAGE_CONFIG[req.language]

    results = []
    for i, tc in enumerate(req.test_cases):
        result = run_one(req.attempt_id, i, cfg, req.code, tc, req.time_limit_ms, req.memory_limit_kb)
        results.append(result)
        # 첫 실패에서 중단할지(early exit) 정책 선택
        if result["status"] != "PASS":
            break

    overall = "ACCEPTED" if all(r["status"] == "PASS" for r in results) else worst_status(results)
    return {"status": overall, "tests": results}

def run_one(attempt_id, idx, cfg, code, tc, time_limit_ms, memory_kb):
    with tempfile.TemporaryDirectory() as host_workdir:
        # 사용자 코드 host 임시 디렉토리에 작성
        code_path = os.path.join(host_workdir, cfg["filename"])
        with open(code_path, "w") as f:
            f.write(code)

        try:
            container = docker_client.containers.run(
                image=cfg["image"],
                command=cfg["cmd"],
                stdin_open=True,
                detach=True,
                name=f"judge-{attempt_id}-{idx}",
                network_mode="none",
                read_only=True,
                tmpfs={"/sandbox": f"rw,size=64m,mode=1777"},
                volumes={host_workdir: {"bind": "/sandbox-src", "mode": "ro"}},
                # ↑ host의 임시 디렉토리를 read-only로 마운트 후, runner가 tmpfs로 copy
                mem_limit=f"{memory_kb}k",
                memswap_limit=f"{memory_kb}k",
                cpu_quota=100000,  # cpu_period 기본 100000과 함께 1.0 core
                pids_limit=64,
                user="1000:1000",
                cap_drop=["ALL"],
                security_opt=["no-new-privileges"],
            )

            # stdin 주입
            sock = container.attach_socket(params={"stdin": 1, "stream": 1})
            sock._sock.sendall(tc.input.encode())
            sock._sock.shutdown(1)

            # wait + timeout
            start = time.monotonic()
            try:
                exit_status = container.wait(timeout=time_limit_ms / 1000 + 0.5)
                elapsed_ms = int((time.monotonic() - start) * 1000)
                if elapsed_ms > time_limit_ms:
                    return {"status": "TIMEOUT", "time_ms": elapsed_ms}
                stdout = container.logs(stdout=True, stderr=False).decode(errors="replace")[:65536]
                stderr = container.logs(stdout=False, stderr=True).decode(errors="replace")[:65536]
                if exit_status["StatusCode"] != 0:
                    return {"status": "RUNTIME_ERROR", "stderr": stderr, "exit_code": exit_status["StatusCode"], "time_ms": elapsed_ms}
                if stdout.strip() == tc.expected_output.strip():
                    return {"status": "PASS", "time_ms": elapsed_ms}
                return {"status": "WRONG_ANSWER", "stdout": stdout, "expected": tc.expected_output, "time_ms": elapsed_ms}
            except Exception:
                container.kill()
                return {"status": "TIMEOUT", "time_ms": time_limit_ms}
        finally:
            try: container.remove(force=True)
            except: pass
```

위 코드는 의사 구현이다. 실제로는 추가 에러 처리, 동시성 제어(컨테이너 동시 실행 수 제한), 메트릭 수집이 필요하다.

## 5. 컴파일 언어 처리 (Java, C++)

- 컴파일 시간도 time_limit에 포함하거나 별도 compile_limit (5초 권장)
- 컴파일 실패 시 별도 status `COMPILE_ERROR` + stderr 반환
- 컴파일 단계와 실행 단계 분리 (컴파일 컨테이너 종료 후 실행 컨테이너)
- 또는 컴파일+실행을 한 컨테이너에서 `sh -c "compile && run"`으로 묶기 (단순함을 위해 MVP 권장)

## 6. Spring 측 인터페이스

```kotlin
// app/sandbox/SandboxExecutor.kt
interface SandboxExecutor {
  fun execute(attempt: Attempt): JudgeResult
}

data class JudgeResult(
  val status: AttemptStatus,  // ACCEPTED, WRONG_ANSWER, TIME_LIMIT, RUNTIME_ERROR, COMPILE_ERROR
  val tests: List<TestResult>,
  val timeMs: Int? = null,
  val memoryKb: Int? = null,
)
data class TestResult(
  val status: String,
  val timeMs: Int? = null,
  val stdout: String? = null,
  val stderr: String? = null,
  val expected: String? = null,
  val exitCode: Int? = null,
)

// app/sandbox/http/HttpSandboxExecutor.kt
@Component
class HttpSandboxExecutor(
  @Value("\${sandbox.baseUrl}") private val baseUrl: String,
  private val restTemplate: RestTemplate,
) : SandboxExecutor {
  override fun execute(attempt: Attempt): JudgeResult {
    val req = ExecuteRequest(
      attemptId = attempt.id.toString(),
      language = attempt.language.name.lowercase(),
      code = attempt.code,
      testCases = attempt.problem.testCases,
      timeLimitMs = attempt.problem.timeLimitMs,
      memoryLimitKb = attempt.problem.memoryLimitKb,
    )
    return restTemplate.postForObject("$baseUrl/execute", req, JudgeResult::class.java)
      ?: throw IllegalStateException("sandbox returned null")
  }
}
```

## 7. 보안 자가 검증 테스트

`sandbox/tests/security/` 디렉토리에 다음 시도 코드 작성, 모두 적절히 차단되는지 확인:

| 시도 | 기대 결과 |
|------|----------|
| `socket.connect(("8.8.8.8", 53))` (Python) | RUNTIME_ERROR (네트워크 차단) |
| `os.system("cat /etc/passwd")` | 차단 또는 비-root 권한으로 거부 |
| `fork bomb` (`while True: os.fork()`) | pids-limit으로 차단 |
| 메모리 폭주 (`x = "a" * (1 << 30)`) | MEMORY 한도 초과 |
| 무한루프 | TIMEOUT |
| host /proc 노출 시도 | read-only로 차단 |
| 1GB 출력 (`for _ in range(...): print(...)`) | 출력 truncate + flag |

이 테스트는 회귀 검증으로 매번 실행.

## 8. 실패 모드 처리

- 컨테이너 시작 실패 → 500 응답 + Spring이 job FAILED로 마킹
- 이미지 미존재 → 시작 전 헬스체크에서 감지
- Docker daemon 다운 → 5xx + 알람
- 동시 실행 폭주 → 큐잉 또는 reject (429)

## 작성 시 함정

| 함정 | 회피 |
|------|------|
| `--network=none` 누락 | 네트워크 차단은 단일 가장 중요한 보안 정책 |
| `--read-only` 없이 실행 | 사용자 코드가 컨테이너 내 파일 수정 가능 |
| 컨테이너 재사용 | 매 실행 1 컨테이너. 재사용은 격리 파괴 |
| time_limit를 wait만으로 적용 | docker wait timeout 자체에 의존, 추가 kill 코드 필요 |
| 컨테이너를 root로 실행 | 비-root + cap-drop=ALL |
| Docker socket을 Spring에 직접 마운트 | 별도 sandbox 서비스로 분리 |
| stdin 입력 후 close 안 함 | hang됨. shutdown(1)로 입력 종료 신호 |
| stdout 무제한 수집 | 64KB로 truncate, OOM 방지 |
| 동시 실행 수 무제한 | semaphore로 제한 (예: 4 동시) |

## 검증 체크리스트

- [ ] 모든 docker run에 network=none, read-only, mem/cpu/pids 제한 포함
- [ ] 비-root 사용자로 실행
- [ ] 매 실행마다 새 컨테이너
- [ ] 시간 초과 + kill 메커니즘 정상 동작
- [ ] 출력 truncate 적용
- [ ] 8개 보안 자가 검증 테스트 통과
- [ ] Spring과의 인터페이스(JudgeResult)가 backend-architect 명세와 일치
- [ ] 동시 실행 한도 설정됨
