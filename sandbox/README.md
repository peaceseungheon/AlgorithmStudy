# sandbox/ — AlgoStudy Docker 코드 채점 샌드박스

사용자 제출 코드(Python / Java / JavaScript)를 격리된 컨테이너에서 실행하고 채점 결과를 반환하는 독립 서비스.

- 인터페이스 명세: **[`_workspace/05_sandbox_interface.md`](../_workspace/05_sandbox_interface.md)** (단일 진실 출처)
- 아키텍처 결정: `_workspace/02_system_architect_architecture.md` §2.3, §8.2, DR-004

---

## 1. 디렉토리 구조

```
sandbox/
├── Dockerfile.python          # 사용자 Python 코드 실행 이미지
├── Dockerfile.java            # 사용자 Java 코드 실행 이미지
├── Dockerfile.javascript      # 사용자 JS 코드 실행 이미지
├── docker-compose.yml         # sandbox-runner 서비스 정의 (루트 compose 와 병합 가능)
├── runner/
│   ├── Dockerfile             # sandbox-runner 서비스 (FastAPI) 이미지
│   ├── main.py                # FastAPI 진입점 (/execute, /health)
│   ├── executor.py            # 채점 실행 코어 (Docker SDK)
│   ├── languages.py           # 언어별 이미지/실행 명령 매핑
│   └── models.py              # Pydantic 모델 (interface spec 과 1:1)
├── scripts/
│   ├── build-images.sh        # 언어 이미지 사전 빌드 (Linux/Mac)
│   └── build-images.ps1       # 언어 이미지 사전 빌드 (Windows)
└── README.md
```

격리 회귀 테스트는 별도 위치:
```
security/tests/sandbox/
├── conftest.py
├── test_isolation.py          # 11개 격리 회귀 시나리오
└── requirements.txt
```

---

## 2. 보안 정책 (요약)

본 서비스의 단일 목적은 **적대적 사용자 코드로부터 호스트를 보호**하는 것이다. 격리는 다층으로 강제한다.

| 계층 | 정책 | 강제 위치 |
|------|------|-----------|
| 네트워크 | `--network=none` (모든 user-code 컨테이너) | `executor.py`, 회귀 테스트 T1/T2 |
| 파일시스템 | `--read-only` + `--tmpfs /sandbox` (rw, 64MB) | `executor.py`, T3 |
| 권한 | `--user=1000:1000`, `--cap-drop=ALL`, `--security-opt=no-new-privileges` | `executor.py`, T9 |
| 메모리 | `--memory=<N>k --memory-swap=<N>k` (기본 256MB) | `executor.py`, T6 |
| CPU | `--cpus=1.0` (`cpu_period=100000`, `cpu_quota=100000`) | `executor.py` |
| 프로세스 | `--pids-limit=64` (fork bomb 차단) | `executor.py`, T5 |
| 시간 | wait timeout + 명시적 `container.kill()` 양쪽 적용 | `executor.py`, T7 |
| 출력 | stdout/stderr 합산 64KB 도달 시 truncate, 초과 시 RUNTIME_ERROR | `executor.py`, T8 |
| 파일 핸들 | `nofile=64:64` ulimit | `executor.py` |
| 컨테이너 재사용 | 1 case = 1 container = 1 execution. 무조건 `--rm` + finally `remove(force=True)`. | `executor.py` |
| Docker socket | sandbox-runner 만 마운트. 사용자 컨테이너에는 절대 노출 안 함. | `docker-compose.yml`, T10 |

**잔존 리스크 (DR-004 명시):**
- Docker socket 을 sandbox-runner 가 마운트 → 컨테이너 탈출 취약점이 발견되면 호스트 root 와 동등.
- MVP 는 단일 사용자 셀프 호스팅(A11) 가정으로 수용. V2 에서 rootless docker / gVisor / Kata 검토.

---

## 3. 인터페이스 (요약)

전체 스키마는 `_workspace/05_sandbox_interface.md` 참조. 핵심만:

- `POST /execute` — JSON in, JSON out. snake_case.
- 요청은 `attempt_id` + `language` + `code` + `test_cases[]` + `limits` + `options`.
- 응답은 종합 `status` (Spring `AttemptStatus` 와 1:1) + `cases[]` 배열.
- 사용자 코드 실행 결과(컴파일 실패/RE/TLE/MLE/WA)는 **모두 200 OK** + `status` 필드. HTTP 4xx/5xx 는 시스템 단의 문제만.

**Status 매핑 (단일 진실 출처):**
```
per-case status      -> top-level status      -> Spring AttemptStatus
PASS                 -> (all PASS = ACCEPTED) -> ACCEPTED
WRONG_ANSWER         -> WRONG_ANSWER          -> WRONG_ANSWER
TIMEOUT              -> TIME_LIMIT            -> TIME_LIMIT
MEMORY_LIMIT         -> MEMORY_LIMIT          -> MEMORY_LIMIT
RUNTIME_ERROR        -> RUNTIME_ERROR         -> RUNTIME_ERROR
OUTPUT_LIMIT         -> RUNTIME_ERROR         -> RUNTIME_ERROR
COMPILE_ERROR        -> COMPILE_ERROR         -> COMPILE_ERROR
SANDBOX_ERROR        -> SYSTEM_ERROR          -> SYSTEM_ERROR
```

**hidden 마스킹은 Spring 책임.** sandbox-runner 는 `stdin_preview` / `expected_stdout_preview` / `actual_stdout_preview` 를 항상 raw 로 반환한다(디버깅 + 향후 reuse 위해). Spring 의 `/api/attempts/{id}` 응답 직렬화 단계에서 `hidden=true` 케이스는 모두 빈 문자열로 마스킹한다.

---

## 4. 로컬 실행

### 4.1 사전 준비 — 언어 이미지 빌드 (1회)

```bash
# Linux / Mac
./sandbox/scripts/build-images.sh

# Windows (Docker Desktop, WSL2 backend 권장)
powershell -ExecutionPolicy Bypass -File sandbox/scripts/build-images.ps1
```

결과:
```
algostudy-sandbox-python:latest
algostudy-sandbox-java:latest
algostudy-sandbox-javascript:latest
```

### 4.2 sandbox-runner 기동

```bash
docker compose -f sandbox/docker-compose.yml up --build
```

`runner/entrypoint.sh` 가 컨테이너 안에서 `/var/run/docker.sock` 의 실제 GID 를 stat 해 runner 유저(uid 1000)에게 그 그룹 권한을 부여한 뒤 gosu 로 강등 실행한다.
따라서 Linux / Docker Desktop(Windows·Mac) 모두 별도 환경변수(`DOCKER_GID`) 설정이 필요 없다.

확인:
```bash
curl http://localhost:8081/health
# -> { "status": "ok" | "degraded", "docker_ping_ms": ..., "images": {...} }
```

### 4.3 smoke 테스트

```bash
curl -X POST http://localhost:8081/execute \
  -H 'content-type: application/json' \
  -d '{
    "attempt_id": "00000000-0000-0000-0000-000000000001",
    "language": "python",
    "code": "n=int(input())\nprint(n*2)\n",
    "test_cases": [{"index":0,"stdin":"21\n","expected_stdout":"42\n","hidden":false,"weight":1}],
    "limits": {"time_limit_ms": 2000, "memory_limit_kb": 262144,
               "compile_time_limit_ms": 10000, "output_limit_bytes": 65536, "pids_limit": 64},
    "options": {"stop_on_first_failure": false, "compare_mode": "trim_trailing_whitespace"}
  }'
```

기대 응답:
```json
{
  "attempt_id": "...",
  "language": "python",
  "status": "ACCEPTED",
  "passed_count": 1, "total_count": 1,
  "cases": [{"index":0,"status":"PASS",...}],
  ...
}
```

### 4.4 격리 회귀 테스트

```bash
# sandbox-runner 가 떠 있어야 함
pip install -r security/tests/sandbox/requirements.txt
pytest security/tests/sandbox -v
```

회귀 테스트 11개가 모두 통과해야 한다 (정상 동작 T11 + 격리 시나리오 T1~T10). 통과 기준은 `test_isolation.py` docstring 참조.

---

## 5. Spring 백엔드 통합

스프링 서비스(`backend/`)는 본 sandbox-runner 를 HTTP 로만 호출한다. 인터페이스 명세를 그대로 따른 권장 DTO/Executor 코드 골격은 `_workspace/05_sandbox_interface.md` §5 참조. 주요 통합 포인트:

- `SANDBOX_URL=http://sandbox-runner:8081` 환경변수
- 동일 docker-compose network (`sandbox-net`) 에 backend 도 합류
- Jackson snake_case 직렬화 필수
- 4xx/5xx 매핑: 503 → `SANDBOX_UNAVAILABLE`(API 에러코드), 그 외 → 잡 `FAILED` + `SYSTEM_ERROR`
- 429 (`CAPACITY_EXCEEDED`) 수신 시 200ms 백오프 + 3회 재시도 (Retry-After 헤더 존중)

---

## 6. 변경 시 체크리스트

스킬 `building-docker-code-sandbox` §검증 체크리스트 + 본 프로젝트 확장:

- [ ] 모든 `docker run/create` 에 network=none, read-only, mem/cpu/pids 제한 포함
- [ ] 비-root(1000:1000) 사용자로 실행
- [ ] 매 실행마다 새 컨테이너 (`--rm` + finally remove)
- [ ] 시간 초과는 docker wait timeout + 명시적 `container.kill()`
- [ ] stdout/stderr 64KB truncate
- [ ] `security/tests/sandbox/test_isolation.py` 11개 모두 통과
- [ ] Spring `JudgeResult` 매핑이 `_workspace/05_sandbox_interface.md` §3.1 표와 일치
- [ ] 동시 실행 한도(`SANDBOX_MAX_CONCURRENT`) 설정됨
- [ ] Docker socket 은 sandbox-runner 만 마운트. 사용자 컨테이너에는 없음 (T10)
- [ ] 컴파일 실패 → 모든 case `SKIPPED` + top-level `COMPILE_ERROR`
- [ ] `judge_version` 환경변수 갱신 (이미지 빌드/배포 시 단조 증가)
