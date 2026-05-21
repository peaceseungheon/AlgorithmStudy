# AlgoStudy — 시스템 아키텍처 (MVP)

**문서 버전:** 1.0
**작성자:** system-architect
**작성일:** 2026-05-20
**상태:** 초안 — backend-architect / frontend-architect 입력 대기
**입력 문서:** `_workspace/01_product_strategist_prd.md` (PRD v1.0)
**대상 독자:** backend-architect, frontend-architect, llm-integrator, sandbox-engineer, devops-engineer

---

## 0. 요약 (TL;DR)

- **스택:** React (Vite) + Spring Boot (Kotlin) + PostgreSQL 16 + Docker Compose. LLM은 Claude (Sonnet 주력 + Haiku 보조).
- **MVP 토폴로지:** 단일 Linux 호스트에 5개 컨테이너 (`reverse-proxy / frontend / backend / postgres / sandbox-runner`). Kubernetes·Redis 미사용.
- **동기/비동기 경계:** 조회·CRUD·복습 카드 평가 = 동기. 채점·AI 리뷰·AI 문제 생성 = 비동기 (DB 기반 `job` 테이블 + Spring `@Scheduled` 폴러 + `FOR UPDATE SKIP LOCKED`).
- **샌드박스:** Spring 외부의 **별도 컨테이너**(`sandbox-runner`)로 격리. Spring은 HTTP로 호출만 한다. Docker socket 마운트는 sandbox-runner만 받는다.
- **차별화 P0 3종:** FSRS(F6) · AI 통합(F4, F5) · Docker 샌드박스(F3) 전부 본 아키텍처에서 1차 모듈로 분리.
- **결정 로그 9건** 기록 (§9). 모든 결정에 대안과 거부 이유 명시.

PRD §8의 가정 A1~A13 중 본 문서에서 영향을 받는 것: **A1, A3, A4, A5, A7, A11** (각 결정 로그에서 인용).

---

## 1. 시스템 다이어그램

### 1.1 컴포넌트 다이어그램 (Mermaid)

```mermaid
graph LR
  subgraph Browser["사용자 브라우저"]
    SPA["React SPA<br/>(Vite + Monaco)"]
  end

  subgraph Host["단일 Linux 호스트 (docker-compose)"]
    RP["Reverse Proxy<br/>Caddy"]
    BE["Spring Boot API<br/>(Kotlin)<br/>+ @Scheduled Worker"]
    DB[("PostgreSQL 16<br/>volume mount")]
    SBX["sandbox-runner<br/>(별도 컨테이너)<br/>Docker socket 보유"]
    FE_STATIC["React 정적 자산<br/>(빌드 산출물)"]
  end

  subgraph External["외부 의존성"]
    CLAUDE["Claude API<br/>(Sonnet 4.6 / Haiku 4.5)"]
    S3["S3 호환 스토리지<br/>(주간 백업, 선택)"]
  end

  SPA -- "HTTPS (동기 HTTP)" --> RP
  RP -- "/" --> FE_STATIC
  RP -- "/api/*" --> BE
  BE -- "JDBC (동기)" --> DB
  BE -- "HTTP POST /run (동기, 워커→샌드박스)" --> SBX
  SBX -- "Docker socket / docker run" --> SBX
  BE -- "HTTPS (외부 API, 비동기 워커 내부)" --> CLAUDE
  BE -. "pg_dump 백업" .-> S3

  classDef ext fill:#fff5e6,stroke:#d97706
  classDef host fill:#eef2ff,stroke:#4f46e5
  classDef browser fill:#ecfdf5,stroke:#059669
  class CLAUDE,S3 ext
  class RP,BE,DB,SBX,FE_STATIC host
  class SPA browser
```

### 1.2 화살표 종류 범례

| 화살표 | 의미 |
|--------|------|
| 동기 HTTP | 요청 → 즉시 응답. SPA↔Spring 모든 API, 워커→sandbox-runner |
| 비동기 큐 | DB `job` 테이블 INSERT → 워커가 폴링 후 처리. SPA는 jobId 받고 `GET /jobs/{id}` 폴링 |
| 외부 API | Spring 워커 스레드에서 Claude API HTTPS 호출. 30초 타임아웃 + 지수 백오프 |
| Docker socket | sandbox-runner 내부에서만 사용. Spring은 직접 접근 금지 |

---

## 2. 모듈 분해

### 2.1 백엔드 패키지 구조 (Spring Boot Kotlin)

```
com.algostudy/
├── problem/              # F1: 문제 CRUD + AI 생성 통합
│   ├── api/              #   PoblemController, ProblemRequest/Response DTO
│   ├── domain/           #   Problem, Tag, TestCase, Difficulty 엔티티
│   ├── service/          #   ProblemService, ProblemAiCreationOrchestrator
│   └── repo/             #   ProblemRepository (JpaRepository)
│
├── attempt/              # F2,F3: 풀이 제출 + 채점 결과
│   ├── api/              #   AttemptController (POST /attempts → jobId)
│   ├── domain/           #   Attempt, GradingResult, TestCaseResult
│   ├── service/          #   AttemptService, GradingOrchestrator (워커)
│   └── repo/
│
├── review/               # F6: FSRS 카드, 스케줄러
│   ├── api/              #   ReviewController (GET /reviews/today, POST /reviews/{id}/grade)
│   ├── domain/           #   ReviewCard, ReviewLog, FsrsParams, Rating(enum)
│   ├── service/          #   FsrsScheduler (외부 라이브러리 래퍼), ReviewQueueService
│   └── repo/
│
├── ai/                   # F4,F5: Claude 클라이언트 + 캐싱 + 비용 가드
│   ├── client/           #   AnthropicClient (HTTP), PromptTemplates
│   ├── service/          #   AiReviewService, AiProblemGenerationService
│   ├── cache/            #   AiResponseCache (DB 기반)
│   ├── budget/           #   DailyBudgetGuard, AiUsageLogger
│   └── domain/           #   AiUsage, AiResponseCache 엔티티
│
├── sandbox/              # F3 클라이언트 측 — sandbox-runner HTTP 호출
│   ├── client/           #   SandboxClient (RestTemplate/WebClient → sandbox-runner)
│   └── dto/              #   SandboxRunRequest, SandboxRunResult
│
├── job/                  # 공통 비동기 작업 큐 (DB)
│   ├── domain/           #   Job, JobStatus, JobType
│   ├── repo/             #   JobRepository (FOR UPDATE SKIP LOCKED 쿼리)
│   ├── worker/           #   JobPoller (@Scheduled fixedDelay=500ms)
│   └── api/              #   JobController (GET /jobs/{id} 폴링용)
│
├── dashboard/            # F7: 데일리 대시보드 집계 쿼리
│   ├── api/              #   DashboardController
│   └── service/          #   DashboardAggregator
│
├── user/                 # F8: 단일 사용자 인증 (A1, A5)
│   ├── api/              #   AuthController (login/refresh/logout)
│   ├── domain/           #   User (단일 row), RefreshToken
│   ├── security/         #   JwtFilter, JwtIssuer, BcryptPasswordEncoder 설정
│   └── repo/
│
└── common/               # 횡단 관심사
    ├── envelope/         #   ApiResponse<T>{success, data, error, meta}
    ├── error/            #   GlobalExceptionHandler, ErrorCode enum
    ├── config/           #   ObjectMapper, OpenAPI(Springdoc), CorsConfig
    ├── ratelimit/        #   Bucket4j 필터 (로그인 / AI 호출)
    └── observability/    #   StructuredLoggingConfig, MetricsConfig
```

**책임 경계 원칙:**
- `attempt.service.GradingOrchestrator` 는 워커 측에서만 동작. 컨트롤러는 단순히 `Job` INSERT 후 jobId 반환.
- `ai/` 패키지의 모든 호출은 `ai.budget.DailyBudgetGuard.checkAndReserve()` 통과 후에만 진행.
- `sandbox/` 패키지는 sandbox-runner를 **HTTP로만** 호출. Docker socket 직접 접근 금지 (DR-004).

### 2.2 프론트엔드 디렉토리 (React + Vite + TypeScript)

```
src/
├── pages/                # 라우트 단위 (lazy-loaded)
│   ├── DashboardPage.tsx        # /
│   ├── ProblemListPage.tsx      # /problems
│   ├── ProblemDetailPage.tsx    # /problems/:id  (Monaco + 채점)
│   ├── ReviewTodayPage.tsx      # /reviews/today
│   ├── ReviewCardPage.tsx       # /reviews/:cardId
│   ├── AiGeneratePage.tsx       # /problems/new/ai
│   └── LoginPage.tsx            # /login
│
├── features/             # 도메인별 (PRD 기능과 1:1)
│   ├── problem/
│   │   ├── api.ts               # generated client + custom wrappers
│   │   ├── hooks/               # useProblem, useProblemList (TanStack Query)
│   │   └── components/          # ProblemHeader, TestCasePanel ...
│   ├── attempt/
│   │   ├── api.ts
│   │   ├── hooks/               # useSubmitAttempt, useAttemptResultPolling
│   │   └── components/          # MonacoEditor wrapper, GradingResultPanel
│   ├── review/
│   │   ├── api.ts
│   │   ├── hooks/               # useTodayQueue, useGradeCard
│   │   └── components/          # ReviewCardView, RatingButtons (Again/Hard/Good/Easy)
│   ├── ai/
│   │   ├── api.ts
│   │   ├── hooks/               # useRequestAiReview, useGenerateProblem (jobId polling)
│   │   └── components/          # AiReviewPanel, AiGenerationForm
│   └── dashboard/
│       ├── api.ts
│       ├── hooks/               # useDashboardSummary
│       └── components/          # TodayQueueWidget, StreakWidget, BudgetWidget
│
├── components/           # 공통 UI (shadcn/ui 기반)
│   ├── ui/                      # Button, Dialog, Toast, ...  (shadcn 자동 생성)
│   ├── layout/                  # AppShell, Sidebar, Topbar
│   └── feedback/                # ErrorBoundary, EmptyState, Spinner
│
├── lib/
│   ├── apiClient.ts             # axios 인스턴스 (쿠키 자동, 401 → 로그인)
│   ├── jobPolling.ts            # 공통 폴링 훅 (지수 백오프, 60초 타임아웃)
│   ├── envelopeAdapter.ts       # {success,data,error} 언래핑
│   └── format.ts                # 날짜/시간/메모리 포매터
│
├── stores/               # Zustand 글로벌 상태 (최소)
│   ├── authStore.ts             # 로그인 상태, 사용자 프로필
│   └── budgetStore.ts           # 일일 AI 비용 잔여 (대시보드 표시)
│
├── routes.tsx            # React Router v6 정의
└── main.tsx
```

**상태 관리 원칙 (DR-007):**
- 서버 상태(문제·풀이·복습 카드·잡 결과)는 모두 **TanStack Query**. Zustand에는 절대 들어가지 않는다.
- 클라이언트 전역 상태는 인증·예산 배너 2가지만. 나머지는 컴포넌트 로컬 상태.

### 2.3 sandbox-runner (별도 서비스)

```
sandbox-runner/                    # 독립 컨테이너, Spring과 무관
├── Dockerfile                     # python + docker CLI + 단순 HTTP 서버
├── server/                        # FastAPI 또는 Express (단일 엔드포인트 POST /run)
│   ├── main.py
│   ├── runner.py                  # docker run --rm --network=none ... 실행
│   └── languages/                 # python.json, java.json, node.json (이미지+옵션 매핑)
└── README.md                      # sandbox-engineer가 상세화
```

- sandbox-runner는 **Spring 외부**. 본 아키텍처에서는 인터페이스 계약(`POST /run` 동기 호출, JSON 응답)만 정의한다.
- 실제 내부 격리 정책(cgroups, seccomp, AppArmor)은 sandbox-engineer에게 위임.

---

## 3. 외부 의존성

| 의존성 | 버전 / 모델 | 가격·한도 | 실패 시 영향 | 로컬 개발 대체 |
|--------|-------------|-----------|--------------|----------------|
| **Claude API** | Sonnet 4.6 (`claude-sonnet-4-6`), Haiku 4.5 (`claude-haiku-4-5-20251001`) | 일일 USD 5 한도(A3). 분당 RPM은 Anthropic 기본값. | F4·F5·F9 차단. 채점은 영향 없음. | `AI_PROVIDER=mock` 환경변수 시 고정 응답 반환 |
| **Docker Engine** | 24+ (sandbox-runner가 도커 데몬과 직접 통신) | 라이선스 무료(CE) | F3 채점 전면 차단 = 사실상 학습 불가 | 로컬도 Docker 사용 (Windows 개발자는 WSL2 + Docker Desktop) |
| **PostgreSQL** | 16.x | 무료, 자체 호스팅 | 시스템 전체 다운 | docker-compose의 동일 이미지 |
| **(선택) S3 호환 스토리지** | AWS S3 또는 MinIO | 백업 용도. 7일 롤링 미만은 로컬 디스크 | 외부 백업 미흡, 로컬 백업은 유지 | MinIO 컨테이너 |
| **(미사용 — V2)** Redis | — | — | — | MVP에서는 DB 큐로 대체 (DR-002) |

**가격 추적:**
- AI 호출은 매건 `ai_usage(tokens_in, tokens_out, cost_usd)` 에 기록한다 (PRD §5.2).
- `DailyBudgetGuard` 가 호출 직전 일일 합산 → 한도 초과 시 `AI_BUDGET_EXCEEDED` 예외 발생 → 컨트롤러는 200 OK + `{available:false, reason}` 으로 응답.

**프롬프트 인젝션·정답 노출 방지:**
- `ai.client.PromptTemplates` 에서 시스템 프롬프트 우선 + 응답 후처리(코드 블록 패턴 검출) 의무. 상세는 `llm-integrator` 가 ai-integration 설계서에 작성.

---

## 4. 동기/비동기 경계 + 큐 전략

### 4.1 분류

| 작업 | 분류 | 근거 |
|------|------|------|
| 로그인 / 토큰 재발급 | 동기 | < 100ms 처리 |
| 문제 CRUD 조회·수정 | 동기 | DB 1 hop |
| 복습 카드 평가 (`POST /reviews/{id}/grade`) | 동기 | FSRS 계산 < 10ms, DB 1 hop |
| 데일리 대시보드 조회 | 동기 | 집계 쿼리 < 500ms |
| **코드 채점 제출** (`POST /attempts`) | **비동기** | Docker 콜드 컨테이너 1~5초 |
| **AI 코드 리뷰** (`POST /attempts/{id}/ai-review`) | **비동기** | Claude API 3~10초 |
| **AI 문제 생성** (`POST /problems/ai-generate`) | **비동기** | Claude API 5~15초 |

### 4.2 큐 구조 (DR-002: DB 기반 단일 큐)

```sql
CREATE TABLE job (
  id            BIGSERIAL PRIMARY KEY,
  type          VARCHAR(40)  NOT NULL,   -- 'GRADE_ATTEMPT' | 'AI_REVIEW' | 'AI_GENERATE_PROBLEM'
  status        VARCHAR(20)  NOT NULL,   -- 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED'
  payload       JSONB        NOT NULL,
  result        JSONB,
  error_code    VARCHAR(40),
  error_message TEXT,
  attempt_count SMALLINT     NOT NULL DEFAULT 0,
  created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
  started_at    TIMESTAMPTZ,
  completed_at  TIMESTAMPTZ
);
CREATE INDEX idx_job_status_created ON job(status, created_at) WHERE status='PENDING';
```

**워커 폴링 쿼리:**
```sql
SELECT * FROM job
WHERE status = 'PENDING'
ORDER BY created_at
LIMIT 1
FOR UPDATE SKIP LOCKED;
```

- Spring `@Scheduled(fixedDelay = 500)` 으로 0.5초 간격 폴링.
- 단일 사용자(A1·A4)이므로 **워커 1개**로 시작. `MVP에서 채점·AI는 동일 풀에서 직렬 처리** ← 하지만 다음 주의:
  - **AI 잡이 채점을 막지 않도록**, 워커는 **타입별 2개 인스턴스**로 분리한다 (DR-008): `GradePoller` 1개 + `AiPoller` 1개. 둘 다 `FOR UPDATE SKIP LOCKED` 로 안전.
  - 향후 동시성 확장은 워커 인스턴스 수만 늘리면 됨 (수평 확장은 V2).

### 4.3 클라이언트 폴링 규약

- 비동기 엔드포인트는 `202 Accepted` + `{ jobId, statusUrl: "/api/jobs/123" }` 를 반환.
- 프론트엔드 `lib/jobPolling.ts` 가 다음 정책으로 폴링:
  - 첫 1초까지 200ms 간격, 이후 1초, 2초, 4초… **지수 백오프 (상한 5초)**
  - 전체 타임아웃 60초 → 사용자에게 "재시도" 버튼 노출
- WebSocket은 도입하지 않는다 (DR-009).

### 4.4 트랜잭션 경계

- **GRADE_ATTEMPT 잡 성공 시 단일 트랜잭션 안에서**:
  1. `attempt` 행 갱신 (verdict, runtime, memory)
  2. `attempt_test_case_result` 다건 INSERT
  3. (verdict=AC && 해당 문제 첫 정답이면) `review_card` INSERT
  4. `job.status='SUCCEEDED'` UPDATE

- AI 호출은 **트랜잭션 밖에서** 수행하고, 결과만 트랜잭션 안에서 저장 (DB 락 점유 시간 최소화).

---

## 5. 데이터 흐름

### 5.1 시나리오 A — 풀이 제출 → 채점 → 복습 카드 자동 생성 (PRD S1, F3, F6)

```mermaid
sequenceDiagram
  participant U as React SPA
  participant API as Spring API
  participant DB as PostgreSQL
  participant W as GradePoller (워커)
  participant SBX as sandbox-runner
  participant FSRS as FsrsScheduler

  U->>API: POST /api/attempts {problemId, language, code}
  API->>DB: INSERT attempt(status=PENDING)
  API->>DB: INSERT job(type=GRADE_ATTEMPT, payload={attemptId})
  API-->>U: 202 {jobId, statusUrl}

  loop 0.5s polling
    W->>DB: SELECT job WHERE PENDING ... FOR UPDATE SKIP LOCKED
  end
  W->>DB: UPDATE job SET status=RUNNING
  W->>DB: SELECT attempt + problem.testCases
  W->>SBX: POST /run {language, code, testCases, limits}
  SBX-->>W: {verdict, perCaseResults, runtimeMs, memoryMB}
  W->>DB: BEGIN TX
  W->>DB: UPDATE attempt(verdict, runtime, memory)
  W->>DB: INSERT attempt_test_case_result × N
  alt verdict=AC AND 첫 정답
    W->>FSRS: create new card (D0, S0)
    FSRS-->>W: ReviewCard
    W->>DB: INSERT review_card
  end
  W->>DB: UPDATE job(status=SUCCEEDED, result)
  W->>DB: COMMIT

  loop 폴링 (지수 백오프)
    U->>API: GET /api/jobs/{jobId}
    API->>DB: SELECT job
    API-->>U: {status:SUCCEEDED, result:{...}}
  end
```

### 5.2 시나리오 B — AI 코드 리뷰 요청 → Claude 호출 (PRD S1, F4)

```mermaid
sequenceDiagram
  participant U as React SPA
  participant API as Spring API
  participant DB as PostgreSQL
  participant W as AiPoller (워커)
  participant Cache as AiResponseCache
  participant Budget as DailyBudgetGuard
  participant Claude as Claude API

  U->>API: POST /api/attempts/{id}/ai-review
  API->>DB: SELECT attempt(verdict=AC 검증)
  API->>DB: INSERT job(type=AI_REVIEW, payload={attemptId, codeHash})
  API-->>U: 202 {jobId}

  W->>DB: lease job (SKIP LOCKED)
  W->>Cache: lookup(problemId, codeHash, type=REVIEW)
  alt cache HIT (24h)
    Cache-->>W: cached JSON
  else MISS
    W->>Budget: checkAndReserve(estCostUsd)
    alt 예산 초과
      Budget-->>W: REJECT
      W->>DB: UPDATE job(FAILED, error=AI_BUDGET_EXCEEDED)
    else OK
      W->>Claude: messages.create(prompt, model=sonnet-4-6)
      Claude-->>W: {content, usage}
      W->>DB: INSERT ai_usage(tokens, cost)
      W->>Cache: store(key, response, ttl=90d)
      W->>DB: UPDATE job(SUCCEEDED, result)
    end
  end

  U->>API: GET /api/jobs/{jobId}
  API-->>U: {status, result:{complexity, improvements[], variants[]}}
```

**LLM 실패 처리 (PRD §5.2):**
- 30초 타임아웃, 1초·2초·4초 지수 백오프 3회.
- 최종 실패 → `job.status=FAILED`, `error_code=AI_TIMEOUT|AI_RATE_LIMIT|AI_PROVIDER_ERROR`.
- 채점 결과는 별도 잡이므로 영향 없음.

### 5.3 시나리오 C — 복습 큐 처리 → 카드 평가 → 다음 due_date 산출 (PRD S2, F6)

```mermaid
sequenceDiagram
  participant U as React SPA
  participant API as Spring API
  participant DB as PostgreSQL
  participant FSRS as FsrsScheduler

  U->>API: GET /api/reviews/today
  API->>DB: SELECT review_card WHERE due_date <= today<br/>ORDER BY (overdue desc, difficulty asc) LIMIT 50
  API-->>U: [card1, card2, ...] (코드 본문은 제외)

  U->>API: GET /api/reviews/{cardId}
  API->>DB: SELECT review_card + problem
  API-->>U: {problem, lastCodeHidden:true}

  Note over U: 사용자가 다시 풀이 (S1 흐름과 동일)
  Note over U: 풀이 완료 후 Again/Hard/Good/Easy 평가

  U->>API: POST /api/reviews/{cardId}/grade {rating, attemptId?}
  API->>DB: SELECT review_card (current D, S, R)
  API->>FSRS: schedule(card, rating, now)
  FSRS-->>API: nextDueDate, newD, newS
  API->>DB: BEGIN TX
  API->>DB: INSERT review_log(cardId, rating, prevD, prevS, ...)
  API->>DB: UPDATE review_card(D, S, due_date)
  API->>DB: COMMIT
  API-->>U: {nextDueDate, summary}
```

**일일 자정 갱신 (DR-006):**
- 별도 cron 잡 불필요. `today` 의 의미는 매 `GET /reviews/today` 요청 시점에 `Asia/Seoul` 기준(A12)으로 계산.
- 카드 상한 50장(A2)은 쿼리의 `LIMIT 50` 으로 처리.

---

## 6. 배포 토폴로지

### 6.1 개발 환경 (`docker-compose.dev.yml`)

```yaml
services:
  postgres:
    image: postgres:16-alpine
    environment:
      POSTGRES_DB: algostudy
      POSTGRES_USER: algo
      POSTGRES_PASSWORD: ${DB_PASSWORD}
    volumes: ["pgdata:/var/lib/postgresql/data"]
    ports: ["5432:5432"]
    healthcheck: { test: ["CMD-SHELL", "pg_isready -U algo"], interval: 5s }

  backend:
    build: ./backend
    environment:
      SPRING_PROFILES_ACTIVE: dev
      DB_URL: jdbc:postgresql://postgres:5432/algostudy
      DB_USER: algo
      DB_PASSWORD: ${DB_PASSWORD}
      ANTHROPIC_API_KEY: ${ANTHROPIC_API_KEY}
      SANDBOX_URL: http://sandbox-runner:8081
      AI_PROVIDER: ${AI_PROVIDER:-real}    # 'mock' 로 끄기 가능
    depends_on: { postgres: { condition: service_healthy } }
    ports: ["8080:8080"]

  sandbox-runner:
    build: ./sandbox-runner
    volumes:
      - /var/run/docker.sock:/var/run/docker.sock   # ★ 위험 영역 (DR-004 명시)
    environment:
      MAX_CONCURRENT: 1                              # A4 반영
    ports: ["8081:8081"]

  frontend:
    image: node:20-alpine
    working_dir: /app
    volumes: ["./frontend:/app"]
    command: ["npm", "run", "dev", "--", "--host"]
    ports: ["5173:5173"]
    environment:
      VITE_API_BASE: http://localhost:8080/api

volumes:
  pgdata:
```

### 6.2 운영 환경 (`docker-compose.prod.yml`) — 단일 Linux 호스트 (A11)

```yaml
services:
  caddy:
    image: caddy:2-alpine
    ports: ["80:80", "443:443"]
    volumes:
      - ./Caddyfile:/etc/caddy/Caddyfile
      - caddy_data:/data
      - frontend_dist:/srv/frontend:ro
    depends_on: [backend]

  backend:
    build: ./backend
    environment:
      SPRING_PROFILES_ACTIVE: prod
      DB_URL: jdbc:postgresql://postgres:5432/algostudy
      DB_USER: algo
      DB_PASSWORD_FILE: /run/secrets/db_password
      ANTHROPIC_API_KEY_FILE: /run/secrets/anthropic_api_key
      SANDBOX_URL: http://sandbox-runner:8081
    secrets: [db_password, anthropic_api_key]
    restart: unless-stopped
    deploy: { resources: { limits: { memory: 1g, cpus: "1.5" } } }

  sandbox-runner:
    build: ./sandbox-runner
    volumes: ["/var/run/docker.sock:/var/run/docker.sock"]
    restart: unless-stopped
    deploy: { resources: { limits: { memory: 256m, cpus: "0.5" } } }
    # sandbox-runner가 docker run 으로 띄우는 채점 컨테이너에는 별도 리소스 제한 (5.3절)

  postgres:
    image: postgres:16-alpine
    volumes:
      - pgdata:/var/lib/postgresql/data
      - ./backup:/backup
    secrets: [db_password]
    environment:
      POSTGRES_DB: algostudy
      POSTGRES_USER: algo
      POSTGRES_PASSWORD_FILE: /run/secrets/db_password
    restart: unless-stopped

  frontend-builder:
    build: ./frontend
    volumes: ["frontend_dist:/dist"]
    command: ["sh", "-c", "npm run build && cp -r dist/* /dist/ && tail -f /dev/null"]
    # 빌드 후 정적 파일을 caddy의 /srv/frontend 로 공유 마운트

volumes:
  pgdata:
  caddy_data:
  frontend_dist:

secrets:
  db_password:
    file: ./secrets/db_password.txt
  anthropic_api_key:
    file: ./secrets/anthropic_api_key.txt
```

**Caddyfile** (자동 HTTPS — DR-005):
```
algostudy.example.com {
  encode gzip zstd
  handle /api/* {
    reverse_proxy backend:8080
  }
  handle {
    root * /srv/frontend
    try_files {path} /index.html
    file_server
  }
}
```

**호스트 요구사항 (MVP, A11):**
- 2 vCPU / 4GB RAM / 40GB SSD (단일 사용자 기준 여유).
- Docker Engine 24+, Linux 커널 5.10+ (cgroups v2 필요).
- 외부 노출: 80/443만 (SSH는 22 + 키 기반).

**백업 (A6):**
- `cron` 으로 매일 02:00 `pg_dump | gzip > /backup/YYYY-MM-DD.sql.gz` 후 7일 롤링.
- 주 1회 `rclone copy ./backup s3:algostudy-backup` (S3 호환 스토리지).

---

## 7. 관측성 (최소 셋업)

### 7.1 로깅
- Spring `Logback` JSON 인코더 (`net.logstash.logback`) → stdout → `docker logs` 또는 `docker compose logs -f`.
- MDC 키: `requestId` (필터로 주입), `userId`, `jobId`, `jobType`.
- 레벨 정책: prod=INFO, dev=DEBUG. `ai.client.*` 패키지는 INFO에서도 prompt 일부 truncate 로그.

### 7.2 메트릭
- `spring-boot-starter-actuator` + `micrometer-registry-prometheus` 활성화 → `/actuator/prometheus` 노출.
- MVP에서는 Prometheus를 띄우지 않고 엔드포인트만 준비 (V2에서 prometheus + grafana 추가).
- 커스텀 메트릭:
  - `job.queue.size{type}` (게이지, 1분 주기 측정)
  - `job.duration.seconds{type, status}` (히스토그램)
  - `ai.cost.usd.total{model, purpose}` (카운터)
  - `sandbox.run.duration.seconds{language, verdict}` (히스토그램)

### 7.3 에러 추적
- Sentry SDK (Spring + React 양쪽). DSN은 `.env` 로 관리.
- 알람 대상: `ai.client.*` 예외, `sandbox.client.SandboxClient` 예외, 5xx 응답.

### 7.4 비용 추적 (PRD §5.2)
- `ai_usage` 테이블 + `DailyBudgetGuard` 에서 일일 합산.
- 대시보드 위젯 `BudgetWidget` 이 `GET /api/dashboard/budget` 으로 실시간 표시.
- 한도의 80% 초과 시 노란색 배너, 100% 초과 시 빨간색 + AI 기능 비활성화 표시.

### 7.5 헬스체크
- `GET /actuator/health` (Caddy `health_uri` 로 사용 안 함, 운영자가 수동 확인).
- `sandbox-runner` 는 자체 `GET /health` (Docker 데몬 ping 포함).

---

## 8. 보안 경계

### 8.1 인증 (PRD §6, A5)
- 단일 사용자(A1) — 회원가입 없음. 운영자가 SQL 마이그레이션 시 단일 `user` 행을 시드한다.
- **DR-006: JWT (HttpOnly Cookie) + Refresh 회전.**
  - Access Token: 15분, HttpOnly + Secure + SameSite=Lax 쿠키.
  - Refresh Token: 7일, `refresh_token` 테이블에 해시 저장 → 회전 시 이전 토큰 폐기.
  - 로그인은 `bcrypt cost=12` 검증.
- CSRF: SameSite=Lax + `Origin` 헤더 화이트리스트 검증으로 충분 (단일 도메인).

### 8.2 샌드박스 격리 (PRD §5.3) — sandbox-engineer가 상세화
- **본 아키텍처에서 강제하는 경계:**
  - Spring 백엔드는 **절대 `docker` CLI나 socket에 접근하지 않는다**. 오직 sandbox-runner HTTP만 호출.
  - sandbox-runner는 호스트 Docker socket을 마운트하지만 외부 네트워크 노출 없음 (compose 내부 네트워크만).
  - 채점 컨테이너 정책 (sandbox-runner 내부에서 강제): `--rm --network=none --read-only --user 1000:1000 --memory 256m --cpus 1 --pids-limit 64 --tmpfs /tmp:rw,size=64m --cap-drop=ALL`.
- **잔존 리스크:** Docker socket 마운트는 컨테이너 탈출 시 호스트 root와 동등. MVP에서는 단일 사용자·셀프 호스팅(A11)이므로 수용. V2에서 rootless docker 또는 gVisor/Kata 검토 (DR-004 재검토 시점).

### 8.3 LLM 보안 (PRD §5.2) — llm-integrator가 상세화
- 프롬프트 인젝션 방어: 시스템 프롬프트는 항상 user 입력보다 먼저 + `<user_code>` 같은 태그로 감싸 LLM이 명확히 구분하게 함.
- 응답 후처리: 코드 펜스(```` ``` ````) 패턴 발견 시 리뷰 응답에서 제거 또는 경고. 정답 코드 누출 차단.
- API 키 노출 금지: 키는 환경변수, 절대 클라이언트로 내려가지 않음. 모든 LLM 호출은 백엔드 워커 경유.

### 8.4 비밀 관리
- 개발: `.env` (gitignore). `.env.example` 만 커밋.
- 운영: `docker-compose secrets` 로 파일 마운트. 환경변수 직접 노출 안 함 (`docker inspect` 에서도 보이지 않음).
- 키 회전 절차: ANTHROPIC_API_KEY 노출 의심 시 (a) Anthropic 콘솔에서 즉시 폐기 (b) 새 키 발급 (c) `secrets/anthropic_api_key.txt` 갱신 (d) `docker compose up -d backend` 재기동.

### 8.5 CORS
- prod: 동일 origin (Caddy가 같은 도메인에서 SPA+API 서빙) → CORS 불필요.
- dev: `http://localhost:5173` 만 허용. Spring `CorsConfig` 에 명시.

### 8.6 Rate Limit (PRD §6)
- Bucket4j 사용. 메모리 기반 (단일 인스턴스이므로 충분).
  - `/api/auth/login` : 분당 5회 + 실패 5회 시 15분 차단
  - `/api/attempts` : 분당 30회
  - `/api/**/ai-*`, `/api/problems/ai-generate` : 분당 10회 (PRD 명시)
- 초과 시 `429 Too Many Requests` + `Retry-After` 헤더.

### 8.7 OWASP 체크리스트 (간단)
- SQL Injection: 100% JPA/Hibernate Parameter Binding. Native query는 `:param` 만 허용.
- XSS: React 자동 escape. Monaco에 사용자 코드 표시 시도 `innerHTML` 사용 금지.
- CSRF: §8.1 SameSite.
- 비밀 노출: §8.4.
- 의존성 취약점: GitHub Dependabot (devops-engineer 설정).

---

## 9. 기술 결정 로그

### DR-001: PostgreSQL 16 선택
- **결정:** PostgreSQL 16 (단일 인스턴스, 컨테이너).
- **이유:**
  - FSRS의 `review_card`/`review_log` 갱신을 단일 트랜잭션으로 묶어야 함 (시나리오 C).
  - `job.payload`/`ai_response_cache.response` 가 JSONB이면 자연스러움 (JSON 컬럼 + 인덱싱).
  - 운영자(=사용자) 친숙도 + `pg_dump` 백업 단순성 (A6).
- **대안 거부:**
  - **MongoDB:** 다문서 트랜잭션 약함(과거 트라우마). FSRS·잡 일관성 위협.
  - **SQLite:** 단일 사용자라도 동시 워커 + 백엔드 + 가능한 외부 DB 클라이언트 동시 접근 + 백업 핫 카피 한계.
  - **MySQL/MariaDB:** JSONB 대비 JSON 인덱싱 약함, `FOR UPDATE SKIP LOCKED` 호환 OK이나 PostgreSQL 친숙도 우선.
- **영향:** backend-architect의 JPA/Flyway 설계, `job` 큐 SKIP LOCKED 쿼리.
- **재검토 시점:** 단일 사용자 가정(A1) 깨질 때 또는 데이터 1M row 초과 시.

### DR-002: 비동기 큐는 DB 테이블 + `@Scheduled` 폴러 (Redis 미사용)
- **결정:** `job` 테이블 + `FOR UPDATE SKIP LOCKED` + Spring `@Scheduled` 폴러.
- **이유:**
  - 단일 호스트(A11) + 단일 사용자(A1)에서 메시지 처리량이 분당 수 건 수준 → 큐 시스템 도입 비용이 이득보다 크다.
  - 트랜잭션·재시도·결과 영속화가 같은 DB에서 처리됨 → 메시지/DB 일관성 문제 없음.
  - Redis/RabbitMQ 추가 컨테이너 = 운영 부담 + 추가 장애 지점.
- **대안 거부:**
  - **Redis (Stream/List):** MVP 트래픽엔 과잉. 메시지/DB 일관성 보장 위해 outbox 패턴 추가 필요 → 복잡.
  - **RabbitMQ/Kafka:** 단일 사용자에 비대.
  - **Spring 인메모리 `@Async`:** 재시작 시 잡 소실. 백업/관측성 약함.
- **영향:** §4.2의 큐 스키마, §4.3 클라이언트 폴링.
- **재검토 시점:** (a) 워커가 2개 이상 호스트로 분산되면 (b) 잡 처리량 분당 100건 이상 (c) 우선순위 큐 필요해질 때.

### DR-003: LLM 단일 벤더 (Anthropic Claude)
- **결정:** Claude Sonnet 4.6 (주력) + Haiku 4.5 (P1 힌트). 단일 벤더 (A13 수용).
- **이유:**
  - 모델 추상화 1개 + 시스템 프롬프트 1세트로 코드 단순. MVP에서 multi-provider abstraction 은 부채.
  - Claude는 코드 분석 품질이 Sonnet 급에서 우수 (PRD가 명시).
  - 비용 예측은 단일 가격표만 보면 됨 (DailyBudgetGuard 단순).
- **대안 거부:**
  - **OpenAI + Claude 멀티 폴백:** 폴백 트리거 정책·비용 모델 이중화 → MVP에 과함.
  - **자체 호스팅 OSS (Llama, Qwen):** GPU 비용·운영 부담. 단일 사용자에 비경제적.
- **영향:** §3 외부 의존성, `ai.client.AnthropicClient` 단일 구현.
- **재검토 시점:** Anthropic 장애 빈도 또는 가격 인상 → multi-provider 도입.

### DR-004: 샌드박스 통신은 sandbox-runner 별도 컨테이너 + HTTP
- **결정:** sandbox-runner는 **Spring 외부의 독립 컨테이너**. Spring은 `SandboxClient` 로 HTTP만 호출. Docker socket은 sandbox-runner만 마운트.
- **이유:**
  - **격리:** Spring(JVM)에 Docker socket을 주면 채점 코드 + 일반 비즈니스 로직이 같은 권한 경계 → 사고 시 폭발 반경이 전체 백엔드.
  - **언어 분리:** 채점은 Python/Node 등 Docker SDK 친화 언어로 구현 가능, JVM 종속 제거.
  - **재시작/배포 독립성:** 채점 정책 변경 시 Spring 재시작 불필요.
- **대안 거부:**
  - **Spring 내부에서 Docker Java 클라이언트 직접 호출:** 폭발 반경 큼. JVM 메모리/스레드와 채점 컨테이너 자원 충돌 위험.
  - **외부 채점 서비스 (Judge0):** 단일 호스트(A11) 가정·자체 호스팅 단순화. 외부 서비스에 의존하면 비용·보안 모델 복잡화.
- **영향:** §2.3 sandbox-runner 디렉토리, §6 docker-compose, §8.2 보안 경계.
- **재검토 시점:** Docker socket 마운트 자체를 위험으로 인식 → rootless docker / gVisor / Kata 도입.

### DR-005: 리버스 프록시는 Caddy
- **결정:** Caddy 2 (자동 HTTPS via Let's Encrypt).
- **이유:**
  - 단일 호스트(A11)·단일 도메인에서 TLS 인증서 자동 발급/갱신.
  - 설정 파일이 짧고 명확 (Nginx 대비).
  - SPA fallback (`try_files`) 도 1줄.
- **대안 거부:**
  - **Nginx:** TLS 자동화에 별도 certbot 필요 → 컨테이너 + cron 추가.
  - **Traefik:** docker label 자동 설정이 강점이지만 설정 학습 곡선이 Caddy보다 큼. 단일 서비스엔 과함.
- **영향:** §6 운영 토폴로지, §8 CORS 결정(동일 origin).
- **재검토 시점:** 도메인이 여러 개로 늘거나 mTLS 필요 시.

### DR-006: 인증은 JWT (HttpOnly 쿠키 + Refresh 회전)
- **결정:** Access JWT 15분 + Refresh 7일, 둘 다 HttpOnly·Secure·SameSite=Lax 쿠키.
- **이유:**
  - 단일 사용자(A1)·셀프 호스팅(A11) → OAuth/SSO 과잉. PRD §6 명시.
  - 쿠키 기반이라 XSS로 토큰 탈취 어려움 (LocalStorage 대비).
  - SameSite=Lax 로 CSRF 1차 방어, Origin 검증으로 2차.
- **대안 거부:**
  - **세션 + 서버 저장:** Spring Session + DB 한 번 더 hit. 단일 사용자엔 차이 없으나 stateless 이점 포기.
  - **OAuth (Google/GitHub):** 외부 의존성 추가, 셀프 호스팅 사용자 부담.
  - **단순 패스워드 게이트 (Basic Auth):** Refresh 회전 없음, 토큰 폐기 어려움.
- **영향:** `user.security` 패키지, 프론트엔드 `apiClient` 401 처리.
- **재검토 시점:** 외부 노출 시 OAuth/OIDC 검토.

### DR-007: 프론트엔드 상태 = TanStack Query (서버) + Zustand (클라이언트 최소)
- **결정:** 서버 상태는 TanStack Query, 클라이언트 전역 상태는 Zustand 2개 store(`auth`, `budget`).
- **이유:**
  - 서버 상태 캐시·재검증·백그라운드 갱신은 TanStack Query가 표준. 잡 폴링도 `useQuery` + `refetchInterval` 로 자연스러움.
  - Redux는 보일러플레이트 + dev tools 학습 비용. 단일 사용자 도구에 과함.
  - 전역 상태는 진짜 전역(인증, 예산 배너)만. 나머지는 컴포넌트 로컬 + URL 쿼리.
- **대안 거부:**
  - **Redux Toolkit:** 보일러플레이트 + 서버 상태와 클라이언트 상태 혼재 위험.
  - **Recoil/Jotai + SWR:** 조합 가능하나 TanStack Query 단독으로 충분.
  - **React Context 전부:** 리렌더 폭증 위험.
- **영향:** §2.2 디렉토리, `lib/jobPolling.ts` 의 TanStack Query 기반 구현.
- **재검토 시점:** 클라이언트 측 복잡한 상태 머신(예: 협업 편집) 도입 시.

### DR-008: 워커는 잡 타입별 분리 (Grade / AI 2개 폴러)
- **결정:** `GradePoller`(GRADE_ATTEMPT 전용) + `AiPoller`(AI_REVIEW, AI_GENERATE_PROBLEM) 2개의 Spring `@Scheduled` 빈.
- **이유:**
  - PRD A4 + 워커가 단일이면 AI 호출(10초) 중 채점(5초)이 막혀 S1 UX 저하.
  - 타입별 분리로 채점은 빠르게, AI는 느리게 처리되어도 사용자 풀이 흐름 차단 없음.
  - 같은 `job` 테이블 + `SKIP LOCKED` 로 일관성 유지.
- **대안 거부:**
  - **단일 워커 + 우선순위 큐:** 코드 복잡, 우선순위 역전 위험.
  - **타입별 별도 테이블:** 잡 모니터링·관측 SQL 이중화.
  - **워커 수 N개로 균일 확장:** AI/채점이 동일 풀 공유 → 여전히 막힘 가능.
- **영향:** §4.2 워커 인스턴스, `job.worker.GradePoller`/`AiPoller` 클래스 분리.
- **재검토 시점:** 잡 타입이 5개 이상으로 늘면 동적 라우팅으로 재설계.

### DR-009: 비동기 결과 전달은 HTTP 폴링 (WebSocket/SSE 미사용)
- **결정:** 클라이언트는 `GET /api/jobs/{id}` 폴링으로 결과 수신. 지수 백오프 상한 5초, 전체 타임아웃 60초.
- **이유:**
  - 단일 사용자(A1) + 동시 잡 적음 → 폴링 부하 무시 가능.
  - WebSocket은 Caddy reverse proxy·인증·연결 끊김 재연결 처리 추가 필요. ROI 낮음.
  - SSE도 마찬가지로 헤더·재연결 처리 부채.
- **대안 거부:**
  - **WebSocket (`spring-websocket`):** 잡 결과만 전달하려고 양방향 통신 도입은 과함.
  - **SSE:** 일방향이라 가볍지만 여전히 폴링 대비 새 코드 경로.
  - **콜백 URL:** 단일 호스트라 의미 없음.
- **영향:** §4.3 폴링 규약, 프론트엔드 `lib/jobPolling.ts`.
- **재검토 시점:** 다중 사용자 + 실시간 알림 기능(예: 친구가 푼 문제 알림) 도입 시.

---

## 10. 검증 체크리스트 (스킬 요구사항 자체 점검)

- [x] **9개 섹션 모두 채워졌는가** — §1~§9 완료 (§0 요약, §10 자체 점검 별도).
- [x] **시스템 다이어그램이 있는가** — §1.1 Mermaid + §1.2 범례.
- [x] **모듈 분해 (백엔드 + 프론트엔드 + sandbox)** — §2.1, §2.2, §2.3.
- [x] **외부 의존성 가격/실패/대체** — §3 표.
- [x] **동기/비동기 경계 + 큐 전략 명시** — §4 (작업 분류, DB 큐 스키마, SKIP LOCKED, 클라이언트 폴링 규약).
- [x] **데이터 흐름 시퀀스 다이어그램** — §5.1 (S1 채점), §5.2 (S1 AI 리뷰), §5.3 (S2 복습 카드 평가).
- [x] **배포 토폴로지 (개발/운영) — docker-compose 실행 가능 수준** — §6.1, §6.2, Caddyfile.
- [x] **관측성 (로깅·메트릭·에러·비용)** — §7.
- [x] **보안 경계 (인증·샌드박스·LLM·비밀·CORS·rate limit)** — §8.
- [x] **기술 결정 로그 7+개 — 각각 결정/이유/대안 거부/영향/재검토 시점 포함** — §9에 9건 (DR-001 ~ DR-009).
- [x] **LLM/Sandbox 실패 시나리오 영향 기록** — §5.2 (AI 실패 → 채점 영향 없음), §8.2 (Docker socket 위험 + V2 검토).
- [x] **PRD의 모든 P0 기능이 모듈 매핑되었는가**
  - F1 → `problem/`
  - F2 → 프론트 `features/attempt/components/MonacoEditor`
  - F3 → `attempt/` + `sandbox/` + sandbox-runner
  - F4 → `ai/AiReviewService`
  - F5 → `ai/AiProblemGenerationService` + `problem/ProblemAiCreationOrchestrator`
  - F6 → `review/`
  - F7 → `dashboard/`
  - F8 → `user/`
- [x] **차별화 3종 P0 수용** — FSRS=§2.1 review, AI=§3 + §5.2 + DR-003, Sandbox=§2.3 + §8.2 + DR-004.

---

## 11. 다음 단계 (위임 사항)

| 후속 에이전트 | 위임 산출물 | 기준 입력 |
|---------------|-------------|-----------|
| **backend-architect** | 데이터 모델 (ERD), API 계약 (OpenAPI), Flyway 마이그레이션 골격 | 본 문서 §2.1, §4.2, §5 시퀀스 |
| **frontend-architect** | 라우팅·페이지 트리, 컴포넌트 분해, TanStack Query 키 규약, jobPolling 명세 | 본 문서 §2.2, §4.3, §5 시퀀스 |
| **sandbox-engineer** | sandbox-runner 내부 격리 정책 상세 (cgroups, seccomp, AppArmor), 런타임 이미지 빌드 스크립트 | 본 문서 §2.3, §8.2 |
| **llm-integrator** | 프롬프트 템플릿, 응답 스키마, 캐시 키 정책, 비용 추정식, 재시도 정책 | 본 문서 §3, §5.2, DR-003 |
| **devops-engineer** | `Caddyfile` 운영 튜닝, 백업 스크립트, secrets 관리, Dependabot/CI 파이프라인 | 본 문서 §6, §7, §8.4 |

본 문서는 `system-architect` 가 최종 검토 후 v1.0 으로 고정한다. 후속 에이전트의 발견으로 결정 변경이 필요하면 본 문서 v1.1 로 갱신하며, 모든 변경은 §9 결정 로그에 신규 DR-XXX 또는 기존 DR 의 "재검토 결과" 로 기록한다.
