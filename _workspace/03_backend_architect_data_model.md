# AlgoStudy — JPA 데이터 모델 & 마이그레이션 설계

**문서 버전:** 1.0
**작성자:** backend-architect
**작성일:** 2026-05-20
**입력 문서:**
- `_workspace/01_product_strategist_prd.md` (PRD v1.0)
- `_workspace/02_system_architect_architecture.md` (Architecture v1.0)
**대상 독자:** spring-developer, frontend-architect, react-developer, ai-integration-engineer, sandbox-engineer
**관련 산출물:** `_workspace/03_backend_architect_api_contract.yaml` (OpenAPI 3.1)

---

## 0. 요약 (TL;DR)

- **9개 엔티티:** `User`, `Problem`, `Tag`, `ProblemTag`(조인), `Attempt`, `ReviewCard`, `ReviewLog`, `AIInteraction`, `Job`.
- **FSRS 상태 완전 모델링:** `ReviewCard`에 `stability/difficulty/state/lapses/due_date/last_review` 6필드 + `ReviewLog`로 평가 이력 영속.
- **핵심 인덱스:** `review_card(user_id, due_date)` — 복습 큐 조회 핵심. `job(status, created_at) WHERE status='PENDING'` 부분 인덱스 — DR-002 SKIP LOCKED 폴링용.
- **핵심 UNIQUE:** `review_card(user_id, problem_id)` — 한 문제당 카드 1장 보장(PRD 가정 A8).
- **JSONB 적극 활용:** `problem.test_cases`, `attempt.judge_result`, `ai_interaction.request_payload/response_payload`, `job.payload/result`. JSON Schema 검증은 애플리케이션 record/data class에서.
- **마이그레이션:** Flyway. `V1__init.sql`로 단일 배포, `V99__dev_seed.sql`은 `dev` 프로파일 전용 시드(샘플 문제 10개 + 태그 7종 + 단일 사용자 1명).
- **단일 사용자 가정(A1) 수용:** `user` 테이블은 row 1개. `user_id` FK는 향후 다중 사용자 확장 대비 모든 사용자 데이터 테이블에 유지.

본 문서는 [system-architect §2.1 백엔드 패키지 구조][arch-2-1]·[§4.2 잡 큐 스키마][arch-4-2]·[§5 시퀀스][arch-5]·[§9 DR-001~DR-009][arch-9]를 데이터 모델 관점에서 구체화한 것이다.

[arch-2-1]: 02_system_architect_architecture.md#21-백엔드-패키지-구조-spring-boot-kotlin
[arch-4-2]: 02_system_architect_architecture.md#42-큐-구조-dr-002-db-기반-단일-큐
[arch-5]: 02_system_architect_architecture.md#5-데이터-흐름
[arch-9]: 02_system_architect_architecture.md#9-기술-결정-로그

---

## 1. ERD (Mermaid)

```mermaid
erDiagram
    USER ||--o{ ATTEMPT             : submits
    USER ||--o{ REVIEW_CARD         : owns
    USER ||--o{ AI_INTERACTION      : requests
    USER ||--o{ PROBLEM             : creates
    USER ||--o{ REFRESH_TOKEN       : holds

    PROBLEM ||--o{ ATTEMPT          : has
    PROBLEM ||--o{ REVIEW_CARD      : becomes
    PROBLEM }o--o{ TAG              : tagged_via_PROBLEM_TAG

    PROBLEM_TAG }o--|| PROBLEM      : refs
    PROBLEM_TAG }o--|| TAG          : refs

    ATTEMPT ||--o{ AI_INTERACTION   : reviewed_by
    ATTEMPT ||--o| REVIEW_CARD      : first_correct_creates

    REVIEW_CARD ||--o{ REVIEW_LOG   : evaluated
    REVIEW_LOG }o--o| ATTEMPT       : optional_re_solve

    JOB ||..o| ATTEMPT              : payload_refs
    JOB ||..o| AI_INTERACTION       : payload_refs
```

**관계 의미 정리:**
- `USER 1 — N PROBLEM`: 사용자가 수동 등록한 문제 또는 AI 생성을 승인하여 등록한 문제. 단일 사용자(A1)에서도 `created_by_user_id` 추적.
- `USER 1 — N ATTEMPT`: 한 사용자가 한 문제에 대해 여러 번 제출 가능.
- `PROBLEM 1 — N ATTEMPT`: 같은 문제를 여러 사용자(향후)·여러 시도가 가짐.
- `PROBLEM 1 — 0..1 REVIEW_CARD per USER`: `(user_id, problem_id)` UNIQUE로 사용자당 문제당 카드는 최대 1장.
- `REVIEW_CARD 1 — N REVIEW_LOG`: 평가 이력 누적. 카드는 "현재 상태", 로그는 "이력".
- `ATTEMPT 1 — N AI_INTERACTION`: 한 풀이에 리뷰·힌트 여러 번 요청 가능. 단, **문제 생성(GENERATE)** 호출은 `attempt_id` NULL.
- `JOB ..o| ATTEMPT / AI_INTERACTION`: FK 아닌 payload JSONB 내부 참조(약결합). DR-002에 따라 잡은 도메인 비종속 큐.

---

## 2. 엔티티 명세

각 엔티티는 PostgreSQL 16 기준이며, JPA(Hibernate 6) 매핑은 `@Entity` + `@Table` + `@Column` 명시 가정. UUID PK는 `uuid_generate_v4()` 또는 애플리케이션에서 `UUID.randomUUID()` 발급.

### 2.1 User

- **목적:** 단일 사용자(A1) 인증·소유권 추적. 향후 다중 사용자 확장 호환을 위해 테이블 분리 유지.
- **테이블명:** `users` (PostgreSQL 예약어 `user` 회피)

| 필드 | 타입 | 제약 | 비고 |
|------|------|------|------|
| `id` | UUID | PK, NOT NULL | `uuid_generate_v4()` |
| `email` | VARCHAR(254) | NOT NULL, UNIQUE | RFC 5321 한계 |
| `password_hash` | VARCHAR(72) | NOT NULL | bcrypt cost=12 (PRD §6) |
| `display_name` | VARCHAR(80) | NOT NULL | UI 노출용 |
| `llm_daily_budget_cents` | INT | NOT NULL DEFAULT 500 | 일일 USD 5 = 500 cents (A3) |
| `timezone` | VARCHAR(40) | NOT NULL DEFAULT 'Asia/Seoul' | A12 |
| `created_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |
| `updated_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | 트리거 또는 JPA `@LastModifiedDate` |

**인덱스:** PK only (단일 row 가정, email UNIQUE는 자동 인덱스).

**제약:**
- `CHECK (llm_daily_budget_cents >= 0)`
- `CHECK (char_length(password_hash) >= 60)` — bcrypt 최소 길이

---

### 2.2 RefreshToken

- **목적:** DR-006의 Refresh Token 회전(rotation) 지원. 발급된 토큰의 해시를 저장하고, 회전 시 이전 토큰을 폐기(revoke).

| 필드 | 타입 | 제약 | 비고 |
|------|------|------|------|
| `id` | UUID | PK | |
| `user_id` | UUID | NOT NULL, FK → `users.id` ON DELETE CASCADE | |
| `token_hash` | CHAR(64) | NOT NULL, UNIQUE | SHA-256 hex |
| `issued_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |
| `expires_at` | TIMESTAMPTZ | NOT NULL | issued_at + 7d |
| `revoked_at` | TIMESTAMPTZ | NULL | 회전 시 채워짐 |
| `replaced_by_token_id` | UUID | NULL, FK → `refresh_token.id` ON DELETE SET NULL | 회전 체인 추적 |
| `client_ip` | INET | NULL | 감사용 |
| `user_agent` | VARCHAR(255) | NULL | 감사용 |

**인덱스:**
- `idx_refresh_token_user_active` ON `(user_id) WHERE revoked_at IS NULL` (활성 토큰 조회)
- `idx_refresh_token_expires` ON `(expires_at) WHERE revoked_at IS NULL` (만료 청소)

**제약:** `CHECK (expires_at > issued_at)`.

[가정 B1] `RefreshToken`은 PRD/Architecture에 직접 명시되진 않았으나 DR-006의 "Refresh 회전" 구현에 필수이므로 본 모델에 포함. 단일 사용자라도 디바이스/세션이 여럿일 수 있음.

---

### 2.3 Problem

- **목적:** 알고리즘 문제 본체. 수동 등록·AI 생성·(향후) 외부 임포트 통합 저장(F1).

| 필드 | 타입 | 제약 | 비고 |
|------|------|------|------|
| `id` | UUID | PK | |
| `title` | VARCHAR(200) | NOT NULL | |
| `description_md` | TEXT | NOT NULL | Markdown 원문 |
| `difficulty` | VARCHAR(10) | NOT NULL | ENUM: `EASY|MEDIUM|HARD` |
| `source` | VARCHAR(20) | NOT NULL | ENUM: `MANUAL|AI_GENERATED|IMPORTED` |
| `language_hints` | JSONB | NOT NULL DEFAULT `'[]'` | 권장 언어 배열 `["python","java"]` |
| `test_cases` | JSONB | NOT NULL | 아래 §2.3.1 스키마 참조 |
| `time_limit_ms` | INT | NOT NULL DEFAULT 5000 | PRD §5.3 |
| `memory_limit_kb` | INT | NOT NULL DEFAULT 262144 | 256MB 기본 |
| `constraints_md` | TEXT | NULL | 입력 제약 설명 |
| `expected_complexity` | VARCHAR(60) | NULL | "O(N log N)" 등 |
| `created_by_user_id` | UUID | NOT NULL, FK → `users.id` ON DELETE RESTRICT | 단일 사용자라 RESTRICT |
| `ai_generation_id` | UUID | NULL, FK → `ai_interaction.id` ON DELETE SET NULL | source=AI_GENERATED 추적 |
| `created_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |
| `updated_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |

**인덱스:**
- `idx_problem_difficulty` ON `(difficulty)`
- `idx_problem_source` ON `(source)`
- `idx_problem_created_at` ON `(created_at DESC)`
- `idx_problem_title_trgm` ON `title gin_trgm_ops` USING GIN — 제목 부분 검색(F1 검색 UX, 페이지네이션 list에서 `q` 파라미터)

**제약:**
- `CHECK (char_length(title) >= 1)`
- `CHECK (difficulty IN ('EASY','MEDIUM','HARD'))`
- `CHECK (source IN ('MANUAL','AI_GENERATED','IMPORTED'))`
- `CHECK (time_limit_ms BETWEEN 100 AND 60000)`
- `CHECK (memory_limit_kb BETWEEN 16384 AND 1048576)`
- `CHECK (jsonb_typeof(test_cases) = 'array' AND jsonb_array_length(test_cases) >= 1)` — 최소 1개 케이스

**FK ON DELETE 정책 근거:**
- `created_by_user_id → users` RESTRICT: 문제가 풀이·복습 카드의 참조 대상이므로 사용자 삭제 시 카스케이드 위험(데이터 손실). 단일 사용자 시스템에서 사용자 삭제는 사실상 시스템 폐기 절차.
- `ai_generation_id → ai_interaction` SET NULL: 비용 추적 레코드를 보존하면서 약결합 유지. AI 인터랙션이 청소되어도 문제는 존속.

#### 2.3.1 `test_cases` JSONB 스키마

```json
[
  {
    "stdin": "5\n1 2 3 4 5\n",
    "expected_stdout": "15\n",
    "hidden": true,
    "weight": 1,
    "label": "edge_large"
  }
]
```

**필드 정의:**
- `stdin` (string, required): 표준 입력
- `expected_stdout` (string, required): 기대 표준 출력
- `hidden` (boolean, default `false`): true면 API 응답에 절대 노출 금지 (§5 절 보안 가드 + API 계약 §1.7)
- `weight` (integer, default `1`): 가중치
- `label` (string, optional): 식별용 라벨

**검증:** Kotlin `data class TestCaseRecord(...)` + Jackson `@JsonSerialize`. CRUD 시 application 단에서 schema validation. DB CHECK는 배열·최소 1개만 enforce.

[가정 B2] PRD §5.3은 `stdin`/`expected_stdout` 키 표기만 제시. 본 모델은 그 표기를 그대로 채택.

---

### 2.4 Tag

- **목적:** 알고리즘 유형 분류. 시드 데이터로 7종 선제 등록(§5).

| 필드 | 타입 | 제약 | 비고 |
|------|------|------|------|
| `id` | UUID | PK | |
| `name` | VARCHAR(60) | NOT NULL, UNIQUE | "동적계획법" 등 표시명 |
| `slug` | VARCHAR(40) | NOT NULL, UNIQUE | URL/필터용 (`dp`, `graph`) |
| `description` | VARCHAR(200) | NULL | |
| `created_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |

**인덱스:**
- UNIQUE(name), UNIQUE(slug) — 자동 인덱스

**제약:**
- `CHECK (slug ~ '^[a-z0-9_-]+$')` — URL 안전 문자만

---

### 2.5 ProblemTag (조인 테이블)

- **목적:** Problem ↔ Tag M:N 관계. JPA `@ManyToMany` 대신 명시 엔티티(또는 `@JoinTable`) 권장(추후 weight/notes 컬럼 추가 여지).

| 필드 | 타입 | 제약 | 비고 |
|------|------|------|------|
| `problem_id` | UUID | NOT NULL, FK → `problem.id` ON DELETE CASCADE | |
| `tag_id` | UUID | NOT NULL, FK → `tag.id` ON DELETE CASCADE | |
| `created_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |

**제약:**
- PK 복합: `(problem_id, tag_id)`

**인덱스:**
- PK가 `(problem_id, tag_id)` 순 → `idx_problem_tag_tag_problem` ON `(tag_id, problem_id)` 역방향 추가 (태그 → 문제 조회)

**ON DELETE:** 양쪽 CASCADE. 조인 행은 양쪽 부모 없이는 의미 없음.

---

### 2.6 Attempt

- **목적:** 사용자의 풀이 제출 1건. 채점 결과 포함(F2, F3, S1).

| 필드 | 타입 | 제약 | 비고 |
|------|------|------|------|
| `id` | UUID | PK | |
| `user_id` | UUID | NOT NULL, FK → `users.id` ON DELETE RESTRICT | |
| `problem_id` | UUID | NOT NULL, FK → `problem.id` ON DELETE RESTRICT | |
| `review_card_id` | UUID | NULL, FK → `review_card.id` ON DELETE SET NULL | 복습 큐 풀이 시 |
| `language` | VARCHAR(20) | NOT NULL | ENUM: `python|java|javascript` |
| `code` | TEXT | NOT NULL | 제출 코드 원문 (max 100,000자) |
| `code_hash` | CHAR(64) | NOT NULL | SHA-256 hex (AI 캐시 키) |
| `status` | VARCHAR(20) | NOT NULL DEFAULT 'SUBMITTED' | ENUM: `SUBMITTED|JUDGING|ACCEPTED|WRONG_ANSWER|TIME_LIMIT|MEMORY_LIMIT|RUNTIME_ERROR|COMPILE_ERROR|SYSTEM_ERROR` |
| `verdict_summary` | VARCHAR(80) | NULL | 사람이 읽는 짧은 메시지 |
| `passed_cases` | SMALLINT | NULL | 통과 케이스 수 |
| `total_cases` | SMALLINT | NULL | 전체 케이스 수 |
| `runtime_ms_max` | INT | NULL | 최악 케이스 실행시간 |
| `memory_kb_max` | INT | NULL | 최악 케이스 메모리 |
| `judge_result` | JSONB | NULL | 케이스별 상세 (§2.6.1) |
| `used_hint_levels` | SMALLINT | NOT NULL DEFAULT 0 | 0~3, 힌트 사용 단계 누적 (F9 P1, FSRS 평가 반영) |
| `submitted_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |
| `judged_at` | TIMESTAMPTZ | NULL | 채점 완료 시각 |

**인덱스:**
- `idx_attempt_user_submitted` ON `(user_id, submitted_at DESC)` — 최근 풀이 목록
- `idx_attempt_problem_status` ON `(problem_id, status)` — 문제별 통계, "첫 정답" 판정
- `idx_attempt_user_problem` ON `(user_id, problem_id, submitted_at DESC)` — 동일 문제 풀이 이력
- `idx_attempt_status_judged` ON `(status, judged_at) WHERE status IN ('SUBMITTED','JUDGING')` — 좀비 잡 추적용 부분 인덱스

**제약:**
- `CHECK (language IN ('python','java','javascript'))`
- `CHECK (status IN ('SUBMITTED','JUDGING','ACCEPTED','WRONG_ANSWER','TIME_LIMIT','MEMORY_LIMIT','RUNTIME_ERROR','COMPILE_ERROR','SYSTEM_ERROR'))`
- `CHECK (char_length(code) <= 100000)`
- `CHECK (used_hint_levels BETWEEN 0 AND 3)`
- `CHECK (passed_cases IS NULL OR passed_cases >= 0)`
- `CHECK (total_cases IS NULL OR passed_cases <= total_cases)`

**FK ON DELETE 정책 근거:**
- `user_id`, `problem_id` RESTRICT: 풀이 이력은 영구 보존 데이터(PRD §6 데이터 보존). 카스케이드는 데이터 손실 위험.
- `review_card_id` SET NULL: 카드 삭제(예: 향후 카드 수동 폐기 기능)되어도 풀이 이력은 유지.

#### 2.6.1 `judge_result` JSONB 스키마

```json
{
  "compileLog": "",
  "cases": [
    {
      "index": 0,
      "verdict": "AC",
      "runtimeMs": 42,
      "memoryKb": 12800,
      "stdinPreview": "5\n1 2 3 4 5\n",
      "expectedStdoutPreview": "15\n",
      "actualStdoutPreview": "15\n",
      "stderrPreview": "",
      "hidden": false,
      "truncated": false
    }
  ],
  "judgeVersion": "sandbox-runner@1.0.0"
}
```

- `hidden=true`인 케이스는 `stdinPreview`/`expectedStdoutPreview`/`actualStdoutPreview`를 모두 빈 문자열로 마스킹(PRD §5.3).
- `truncated=true`는 1KB 초과로 잘렸음을 의미.

---

### 2.7 ReviewCard

- **목적:** FSRS 카드 1장. 사용자×문제 쌍에 대한 "현재 학습 상태"(F6, S2).

| 필드 | 타입 | 제약 | 비고 |
|------|------|------|------|
| `id` | UUID | PK | |
| `user_id` | UUID | NOT NULL, FK → `users.id` ON DELETE CASCADE | |
| `problem_id` | UUID | NOT NULL, FK → `problem.id` ON DELETE CASCADE | |
| `state` | VARCHAR(15) | NOT NULL DEFAULT 'NEW' | ENUM: `NEW|LEARNING|REVIEW|RELEARNING` |
| `stability` | DOUBLE PRECISION | NOT NULL DEFAULT 0 | FSRS S |
| `difficulty` | DOUBLE PRECISION | NOT NULL DEFAULT 5.0 | FSRS D, 범위 1.0~10.0 |
| `lapses` | SMALLINT | NOT NULL DEFAULT 0 | 누적 실패(Again) 횟수 |
| `reps` | SMALLINT | NOT NULL DEFAULT 0 | 누적 평가 횟수 |
| `due_date` | TIMESTAMPTZ | NOT NULL | 다음 복습 예정 시각 |
| `last_review` | TIMESTAMPTZ | NULL | 마지막 평가 시각 (NEW 상태에서 NULL) |
| `first_acceptance_attempt_id` | UUID | NULL, FK → `attempt.id` ON DELETE SET NULL | 카드 생성 트리거였던 첫 정답 풀이 |
| `last_correct_code` | TEXT | NULL | 카드 콘텐츠(PRD §5.1, 복습 시 숨김) |
| `created_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |
| `updated_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |

**인덱스:**
- `idx_review_card_user_due` ON `(user_id, due_date)` — **복습 큐 조회 핵심**
- `idx_review_card_user_state` ON `(user_id, state)` — 상태별 통계
- `idx_review_card_due_overdue` ON `(user_id, due_date) WHERE state IN ('LEARNING','REVIEW','RELEARNING')` — 노출 가능 카드만(NEW 제외)

**UNIQUE:**
- `uq_review_card_user_problem` ON `(user_id, problem_id)` — PRD A8, 한 문제당 카드 1장

**제약:**
- `CHECK (state IN ('NEW','LEARNING','REVIEW','RELEARNING'))`
- `CHECK (difficulty BETWEEN 1.0 AND 10.0)`
- `CHECK (stability >= 0)`
- `CHECK (lapses >= 0 AND reps >= 0)`

**FK ON DELETE 정책 근거:**
- `user_id`, `problem_id` CASCADE: 카드는 사용자·문제 종속 파생물. 부모 삭제 시 카드 잔존은 무의미. Attempt와 정책 다른 이유: Attempt는 감사 가치 있으나 ReviewCard는 살아있는 학습 상태일 뿐.
- `first_acceptance_attempt_id` SET NULL: 추적 정보만, 카드 본체에 필수 아님.

---

### 2.8 ReviewLog

- **목적:** 카드 평가 이력. 카드(현재) ≠ 로그(이력). FSRS 파라미터 튜닝·통계용 영구 데이터.

| 필드 | 타입 | 제약 | 비고 |
|------|------|------|------|
| `id` | UUID | PK | |
| `review_card_id` | UUID | NOT NULL, FK → `review_card.id` ON DELETE CASCADE | |
| `rating` | VARCHAR(10) | NOT NULL | ENUM: `AGAIN|HARD|GOOD|EASY` |
| `reviewed_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |
| `elapsed_days` | DOUBLE PRECISION | NOT NULL | 이전 review 이후 경과(일) |
| `scheduled_days` | DOUBLE PRECISION | NOT NULL | 이번 스케줄에서 산출한 다음 간격(일) |
| `prev_state` | VARCHAR(15) | NOT NULL | 평가 직전 상태 |
| `prev_stability` | DOUBLE PRECISION | NOT NULL | 평가 직전 S |
| `prev_difficulty` | DOUBLE PRECISION | NOT NULL | 평가 직전 D |
| `new_stability` | DOUBLE PRECISION | NOT NULL | 평가 후 S |
| `new_difficulty` | DOUBLE PRECISION | NOT NULL | 평가 후 D |
| `new_state` | VARCHAR(15) | NOT NULL | 평가 후 상태 |
| `attempt_id` | UUID | NULL, FK → `attempt.id` ON DELETE SET NULL | 복습 시 다시 푼 풀이(있다면) |
| `fsrs_param_version` | VARCHAR(20) | NOT NULL DEFAULT 'v4-default' | 튜닝 파라미터 버전 추적 |

**인덱스:**
- `idx_review_log_card_reviewed` ON `(review_card_id, reviewed_at DESC)` — 카드별 이력
- `idx_review_log_reviewed` ON `(reviewed_at DESC)` — 글로벌 통계

**제약:**
- `CHECK (rating IN ('AGAIN','HARD','GOOD','EASY'))`
- `CHECK (prev_state IN ('NEW','LEARNING','REVIEW','RELEARNING'))`
- `CHECK (new_state IN ('NEW','LEARNING','REVIEW','RELEARNING'))`
- `CHECK (elapsed_days >= 0 AND scheduled_days >= 0)`

**FK ON DELETE:** `review_card_id` CASCADE — 카드 폐기 시 이력 동반.

---

### 2.9 AIInteraction

- **목적:** Claude API 호출 1건의 영구 기록(F4, F5, F9). 비용 추적 + 캐시 + 감사.

| 필드 | 타입 | 제약 | 비고 |
|------|------|------|------|
| `id` | UUID | PK | |
| `user_id` | UUID | NOT NULL, FK → `users.id` ON DELETE RESTRICT | |
| `type` | VARCHAR(15) | NOT NULL | ENUM: `REVIEW|HINT|GENERATE` |
| `problem_id` | UUID | NULL, FK → `problem.id` ON DELETE SET NULL | REVIEW/HINT 시 채움 |
| `attempt_id` | UUID | NULL, FK → `attempt.id` ON DELETE SET NULL | REVIEW/HINT 시 채움 |
| `cache_key` | CHAR(64) | NOT NULL | SHA-256(type + problem_id + code_hash + prompt_version) |
| `cache_hit` | BOOLEAN | NOT NULL DEFAULT false | 캐시에서 가져왔는지 |
| `model` | VARCHAR(60) | NOT NULL | `claude-sonnet-4-6` / `claude-haiku-4-5-20251001` |
| `prompt_version` | VARCHAR(20) | NOT NULL | `review-v1`, `generate-v2` 등 — llm-integrator가 갱신 |
| `input_tokens` | INT | NOT NULL DEFAULT 0 | |
| `output_tokens` | INT | NOT NULL DEFAULT 0 | |
| `cost_cents` | INT | NOT NULL DEFAULT 0 | USD cents (소수점 절상) |
| `request_payload` | JSONB | NOT NULL | 송신 본문(시스템·사용자 메시지) |
| `response_payload` | JSONB | NULL | 수신 본문(원본) |
| `parsed_result` | JSONB | NULL | 파싱·정제된 구조 (응답 후처리 결과) |
| `status` | VARCHAR(15) | NOT NULL DEFAULT 'SUCCEEDED' | ENUM: `SUCCEEDED|FAILED|REJECTED_BUDGET` |
| `error_code` | VARCHAR(40) | NULL | 실패 시: `AI_TIMEOUT|AI_RATE_LIMIT|AI_PROVIDER_ERROR|AI_BUDGET_EXCEEDED` |
| `error_message` | TEXT | NULL | |
| `latency_ms` | INT | NULL | 외부 API 호출 소요 |
| `cached_until` | TIMESTAMPTZ | NULL | 캐시 유효 시한(REVIEW=24h, GENERATE는 캐시 안함) |
| `created_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |

**인덱스:**
- `idx_ai_user_created` ON `(user_id, created_at)` — 일일 비용 합계
- `idx_ai_cache_key` ON `(cache_key) WHERE status='SUCCEEDED' AND cached_until > now()` — 캐시 조회 (PostgreSQL 부분 인덱스 + 실시간 NOW 한계 있음; 실제 조회는 `WHERE cache_key=? AND cached_until > NOW()` 풀스캔 회피용으로 일반 b-tree로 보강)
- `idx_ai_cache_key_btree` ON `(cache_key)` — 위 부분 인덱스 보조
- `idx_ai_type_created` ON `(type, created_at DESC)` — 유형별 사용량

**제약:**
- `CHECK (type IN ('REVIEW','HINT','GENERATE'))`
- `CHECK (status IN ('SUCCEEDED','FAILED','REJECTED_BUDGET'))`
- `CHECK (input_tokens >= 0 AND output_tokens >= 0 AND cost_cents >= 0)`
- `CHECK ((type IN ('REVIEW','HINT')) = (attempt_id IS NOT NULL))` — REVIEW/HINT는 반드시 attempt 결부
  - **참고:** PRD §5.2 표에 따르면 HINT는 풀이 중 코드를 입력으로 받음 → 진행 중 attempt가 필요. 만약 attempt 미생성 단계에서 힌트를 허용하려면 본 제약 완화 필요(API 계약 명시).

**FK ON DELETE:**
- `user_id` RESTRICT: 비용 데이터는 영구 보존(PRD §6).
- `problem_id`, `attempt_id` SET NULL: 비용 레코드는 부모 없어도 통계 가치 유지.

**캐싱 정책 (DR-003, PRD §5.2):**
- `type=REVIEW`: `cache_key = SHA256("REVIEW|" + problem_id + "|" + attempt.code_hash + "|" + prompt_version)`, TTL 24h(PRD), 보존 90일.
- `type=HINT`: `cache_key = SHA256("HINT|" + attempt_id + "|" + hint_level + "|" + prompt_version)`, TTL 1h(접근법 변경 가능성 낮음).
- `type=GENERATE`: 캐시 없음(매번 새 문제 기대).

---

### 2.10 Job

- **목적:** 비동기 작업 큐(DR-002). `FOR UPDATE SKIP LOCKED` 폴링. 도메인 약결합.

| 필드 | 타입 | 제약 | 비고 |
|------|------|------|------|
| `id` | UUID | PK | API 노출용 |
| `seq` | BIGSERIAL | NOT NULL, UNIQUE | 폴링 정렬 안정성 (created_at 동률 회피) |
| `type` | VARCHAR(40) | NOT NULL | `GRADE_ATTEMPT|AI_REVIEW|AI_HINT|AI_GENERATE_PROBLEM` |
| `status` | VARCHAR(15) | NOT NULL DEFAULT 'PENDING' | `PENDING|RUNNING|SUCCEEDED|FAILED` |
| `user_id` | UUID | NOT NULL, FK → `users.id` ON DELETE RESTRICT | 권한 검증용 |
| `payload` | JSONB | NOT NULL | 잡 입력 (attemptId, hints 등) |
| `result` | JSONB | NULL | 잡 출력 (jobId 조회 응답) |
| `error_code` | VARCHAR(40) | NULL | |
| `error_message` | TEXT | NULL | |
| `attempt_count` | SMALLINT | NOT NULL DEFAULT 0 | 재시도 카운트 |
| `lease_until` | TIMESTAMPTZ | NULL | 워커가 점유한 만료 시각(좀비 회수) |
| `worker_id` | VARCHAR(80) | NULL | 점유한 워커 식별자 |
| `created_at` | TIMESTAMPTZ | NOT NULL DEFAULT now() | |
| `started_at` | TIMESTAMPTZ | NULL | |
| `completed_at` | TIMESTAMPTZ | NULL | |

**인덱스:**
- `idx_job_pending_seq` ON `(seq) WHERE status='PENDING'` — DR-002 SKIP LOCKED 폴링용 부분 인덱스
- `idx_job_type_pending` ON `(type, seq) WHERE status='PENDING'` — DR-008 타입별 폴러 분리용
- `idx_job_running_lease` ON `(lease_until) WHERE status='RUNNING'` — 좀비 회수
- `idx_job_user_created` ON `(user_id, created_at DESC)` — 사용자 잡 이력
- 자동 UNIQUE 인덱스: `(seq)`

**제약:**
- `CHECK (type IN ('GRADE_ATTEMPT','AI_REVIEW','AI_HINT','AI_GENERATE_PROBLEM'))`
- `CHECK (status IN ('PENDING','RUNNING','SUCCEEDED','FAILED'))`
- `CHECK (attempt_count >= 0 AND attempt_count <= 10)`

**FK ON DELETE:** `user_id` RESTRICT — 진행 중인 잡이 있는 사용자 삭제 차단.

#### 2.10.1 `payload` JSONB 타입별 스키마

| type | payload 스키마 |
|------|----------------|
| `GRADE_ATTEMPT` | `{ "attemptId": "uuid" }` |
| `AI_REVIEW` | `{ "attemptId": "uuid", "promptVersion": "review-v1" }` |
| `AI_HINT` | `{ "attemptId": "uuid", "hintLevel": 1, "promptVersion": "hint-v1" }` |
| `AI_GENERATE_PROBLEM` | `{ "tagSlugs": ["dp"], "difficulty": "MEDIUM", "language": "python", "avoidTitles": ["..."], "promptVersion": "generate-v2" }` |

#### 2.10.2 `result` JSONB 타입별 스키마

| type | result 스키마 (성공) |
|------|----------------------|
| `GRADE_ATTEMPT` | `{ "attemptId": "uuid", "status": "ACCEPTED", "passedCases": 10, "totalCases": 10, "runtimeMsMax": 42, "memoryKbMax": 13000 }` |
| `AI_REVIEW` | `{ "aiInteractionId": "uuid", "complexity": {"time":"O(N log N)","space":"O(N)"}, "improvements": ["..."], "variants": [...] }` |
| `AI_HINT` | `{ "aiInteractionId": "uuid", "level": 1, "text": "..." }` |
| `AI_GENERATE_PROBLEM` | `{ "aiInteractionId": "uuid", "preview": { "title":"...", "descriptionMd":"...", "examples":[...], "constraints":"..." } }` — 사용자 승인 후 POST /problems 별도 호출로 등록(PRD S3) |

[가정 B3] `AI_GENERATE_PROBLEM`의 결과는 "preview"로만 반환하고, 사용자가 "내 문제집에 추가"를 누르면 별도 `POST /problems` 호출로 등록한다. 이는 PRD S3의 "학습자가 검토 후 추가" UX 보존을 위함. API 계약 §3.4 참조.

---

## 3. 핵심 관계와 비즈니스 룰

### 3.1 ReviewCard 자동 생성 트리거 (PRD §5.1, A8)

**규칙:** `Attempt.status`가 처음으로 `ACCEPTED`로 전이될 때만 `ReviewCard` 1장 INSERT.

**구현 위치:** Spring `attempt.service.GradingOrchestrator` (워커). 트랜잭션 안에서:

```kotlin
// Pseudocode
if (newStatus == ACCEPTED &&
    !reviewCardRepository.existsByUserIdAndProblemId(userId, problemId)) {
    val card = ReviewCard.initialCard(userId, problemId, attemptId, code, now())
    reviewCardRepository.save(card)
    attempt.reviewCardId = card.id
}
```

**중복 방지:** `(user_id, problem_id)` UNIQUE 제약으로 race condition 시에도 DB가 차단(`23505` 예외 → 무시).

**초기 FSRS 값:** `state='NEW'`, `stability=0`, `difficulty=5.0`, `due_date=now()` (즉시 첫 학습 큐 등장 가능). 실제 첫 평가 시 FSRS 라이브러리(`open-spaced-repetition/ts-fsrs` 또는 자체 포팅)가 값을 갱신.

### 3.2 복습 큐 쿼리 (PRD §5.1, S2, A2)

```sql
SELECT rc.*, p.title, p.difficulty
FROM review_card rc
JOIN problem p ON p.id = rc.problem_id
WHERE rc.user_id = :userId
  AND rc.due_date <= now()
  AND rc.state IN ('LEARNING','REVIEW','RELEARNING')
ORDER BY
  CASE WHEN rc.due_date < now() - INTERVAL '1 day' THEN 0 ELSE 1 END,  -- 오버듀 우선
  rc.difficulty ASC,  -- 쉬운 카드 우선(가정 A2 운영 정책)
  random()  -- 동률 시 셔플
LIMIT 50;
```

**인덱스 활용:** `idx_review_card_user_due` + `idx_review_card_due_overdue`. EXPLAIN 시 Index Scan 확인.

**`NEW` 카드 노출:** 위 쿼리는 NEW 카드를 제외한다. NEW 카드는 사용자가 문제를 처음 풀어 등록된 직후 상태로, "복습 큐"가 아닌 "오늘 어제 푼 신규" 위젯(F7 대시보드)에서 별도 노출(API 계약 §3.7 참조).

### 3.3 첫 정답 판정과 race

**시나리오:** 사용자가 같은 문제를 2번 연속 정답으로 제출했을 때 카드가 1장만 생성되어야 한다.

**보장:**
1. UNIQUE(user_id, problem_id)가 DB 레벨에서 차단.
2. 첫 정답 여부는 `existsByUserIdAndProblemIdAndStatus(userId, problemId, ACCEPTED)`로 미리 확인하되, 충돌 시 23505 catch → 기존 카드 로드.

### 3.4 AI 캐시 룩업 (PRD §5.2)

```sql
SELECT parsed_result FROM ai_interaction
WHERE cache_key = :key
  AND status = 'SUCCEEDED'
  AND cached_until > now()
ORDER BY created_at DESC
LIMIT 1;
```

캐시 적중 시 새 `AIInteraction` row를 `cache_hit=true`, `input_tokens=0`, `output_tokens=0`, `cost_cents=0`으로 INSERT(통계용). Architecture §5.2 시퀀스 다이어그램의 "cache HIT" 분기 일치.

### 3.5 비용 한도 검증 (DailyBudgetGuard)

```sql
SELECT COALESCE(SUM(cost_cents), 0)
FROM ai_interaction
WHERE user_id = :userId
  AND created_at >= date_trunc('day', now() AT TIME ZONE 'Asia/Seoul')
  AND status = 'SUCCEEDED';
```

`SUM >= users.llm_daily_budget_cents` → `AI_BUDGET_EXCEEDED` 발생. 트랜잭션 안에서 `INSERT ... RETURNING SUM` 패턴은 사용하지 않음(체크 → 호출 → 기록 3단계). 동시성은 단일 사용자 + AiPoller 1개(DR-008)로 충분.

---

## 4. FSRS 데이터 모델 정밀화

PRD §5.1과 FSRS v4 사양(`open-spaced-repetition/py-fsrs`) 기반:

| 필드 | 타입 | 의미 | 초기값 | 갱신 시점 |
|------|------|------|--------|-----------|
| `stability` (S) | DOUBLE | 메모리 안정성. 카드를 잊지 않고 유지하는 시간(일). | 0 | 매 평가 시 FSRS 식으로 갱신 |
| `difficulty` (D) | DOUBLE | 카드의 주관적 난이도. 1.0(쉬움) ~ 10.0(어려움) | 5.0 | 매 평가 시 FSRS 식으로 갱신 |
| `state` | ENUM | NEW(신규) → LEARNING(학습 중) → REVIEW(정기 복습) → RELEARNING(실수 후 재학습) | NEW | 평가 결과 + 이전 상태에 따라 결정 |
| `lapses` | SMALLINT | 누적 `Again` 평가 횟수 | 0 | rating=AGAIN 시 +1 |
| `reps` | SMALLINT | 누적 평가 횟수 | 0 | 매 평가 시 +1 |
| `due_date` | TIMESTAMPTZ | 다음 복습 예정 시각 | now() | `last_review + scheduled_days` |
| `last_review` | TIMESTAMPTZ NULL | 마지막 평가 시각 | NULL | 평가 시 = now() |

**상태 전이 다이어그램:**

```mermaid
stateDiagram-v2
    [*] --> NEW: 카드 생성 (첫 정답)
    NEW --> LEARNING: 첫 평가 (Hard/Good/Easy)
    NEW --> LEARNING: Again (lapses +1)
    LEARNING --> REVIEW: Good/Easy 후 단기 그래프 통과
    LEARNING --> RELEARNING: Again
    REVIEW --> REVIEW: Hard/Good/Easy
    REVIEW --> RELEARNING: Again (lapses +1, S 리셋)
    RELEARNING --> REVIEW: Good/Easy 후 회복
    RELEARNING --> RELEARNING: Again (lapses +1)
```

**라이브러리 선택:** [가정 B4] Spring 백엔드는 Kotlin이므로, `open-spaced-repetition/ts-fsrs`를 직접 사용하지 않고 다음 중 택1:
- (권장) `open-spaced-repetition/py-fsrs`의 핵심 식 Kotlin 포팅(약 200 LOC)
- 또는 `org.openspacedrepetition:fsrs-java` 같은 JVM 라이브러리 탐색(MVP 시점에 존재 여부 미검증)

최종 결정은 spring-developer에게 위임. 본 데이터 모델은 어느 쪽이든 호환.

---

## 5. 마이그레이션 전략 (Flyway)

### 5.1 도구·구조

- **Flyway 9.x** (Spring Boot 3.x 기본 통합). Liquibase보다 SQL 친화, MVP 적합.
- 위치: `backend/src/main/resources/db/migration/`
- 명명: `V{버전}__{설명}.sql` (운영), `V{버전}__{설명}.sql` (개발 시드는 `R__` repeatable 또는 `V9{x}__` 별도 프로파일).

```
db/migration/
├── V1__init_schema.sql           # 모든 테이블 + 인덱스 + CHECK 제약
├── V2__add_problem_search_trgm.sql  # pg_trgm 확장 + GIN 인덱스
├── V3__seed_tags.sql             # 모든 환경 공통 시드(태그 7종)
├── V99__dev_seed_user_problems.sql  # dev 프로파일만
```

### 5.2 V1__init_schema.sql 골격 (요약)

```sql
-- 확장
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- users
CREATE TABLE users (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  email VARCHAR(254) NOT NULL UNIQUE,
  password_hash VARCHAR(72) NOT NULL CHECK (char_length(password_hash) >= 60),
  display_name VARCHAR(80) NOT NULL,
  llm_daily_budget_cents INT NOT NULL DEFAULT 500 CHECK (llm_daily_budget_cents >= 0),
  timezone VARCHAR(40) NOT NULL DEFAULT 'Asia/Seoul',
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- refresh_token
CREATE TABLE refresh_token (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token_hash CHAR(64) NOT NULL UNIQUE,
  issued_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at TIMESTAMPTZ NOT NULL,
  revoked_at TIMESTAMPTZ,
  replaced_by_token_id UUID REFERENCES refresh_token(id) ON DELETE SET NULL,
  client_ip INET,
  user_agent VARCHAR(255),
  CHECK (expires_at > issued_at)
);
CREATE INDEX idx_refresh_token_user_active ON refresh_token(user_id) WHERE revoked_at IS NULL;
CREATE INDEX idx_refresh_token_expires    ON refresh_token(expires_at) WHERE revoked_at IS NULL;

-- problem
CREATE TABLE problem (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  title VARCHAR(200) NOT NULL CHECK (char_length(title) >= 1),
  description_md TEXT NOT NULL,
  difficulty VARCHAR(10) NOT NULL CHECK (difficulty IN ('EASY','MEDIUM','HARD')),
  source VARCHAR(20) NOT NULL CHECK (source IN ('MANUAL','AI_GENERATED','IMPORTED')),
  language_hints JSONB NOT NULL DEFAULT '[]',
  test_cases JSONB NOT NULL
    CHECK (jsonb_typeof(test_cases) = 'array' AND jsonb_array_length(test_cases) >= 1),
  time_limit_ms INT NOT NULL DEFAULT 5000 CHECK (time_limit_ms BETWEEN 100 AND 60000),
  memory_limit_kb INT NOT NULL DEFAULT 262144 CHECK (memory_limit_kb BETWEEN 16384 AND 1048576),
  constraints_md TEXT,
  expected_complexity VARCHAR(60),
  created_by_user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
  ai_generation_id UUID,  -- FK 추가는 ai_interaction 생성 후
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_problem_difficulty  ON problem(difficulty);
CREATE INDEX idx_problem_source      ON problem(source);
CREATE INDEX idx_problem_created_at  ON problem(created_at DESC);

-- tag
CREATE TABLE tag (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  name VARCHAR(60) NOT NULL UNIQUE,
  slug VARCHAR(40) NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9_-]+$'),
  description VARCHAR(200),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- problem_tag
CREATE TABLE problem_tag (
  problem_id UUID NOT NULL REFERENCES problem(id) ON DELETE CASCADE,
  tag_id     UUID NOT NULL REFERENCES tag(id)     ON DELETE CASCADE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (problem_id, tag_id)
);
CREATE INDEX idx_problem_tag_tag_problem ON problem_tag(tag_id, problem_id);

-- attempt (review_card FK는 forward ref → ALTER TABLE 후행)
CREATE TABLE attempt (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
  problem_id UUID NOT NULL REFERENCES problem(id) ON DELETE RESTRICT,
  review_card_id UUID,  -- FK 추가는 review_card 생성 후
  language VARCHAR(20) NOT NULL CHECK (language IN ('python','java','javascript')),
  code TEXT NOT NULL CHECK (char_length(code) <= 100000),
  code_hash CHAR(64) NOT NULL,
  status VARCHAR(20) NOT NULL DEFAULT 'SUBMITTED'
    CHECK (status IN ('SUBMITTED','JUDGING','ACCEPTED','WRONG_ANSWER',
                      'TIME_LIMIT','MEMORY_LIMIT','RUNTIME_ERROR',
                      'COMPILE_ERROR','SYSTEM_ERROR')),
  verdict_summary VARCHAR(80),
  passed_cases SMALLINT CHECK (passed_cases IS NULL OR passed_cases >= 0),
  total_cases  SMALLINT CHECK (total_cases  IS NULL OR total_cases  >= 0),
  runtime_ms_max INT,
  memory_kb_max INT,
  judge_result JSONB,
  used_hint_levels SMALLINT NOT NULL DEFAULT 0 CHECK (used_hint_levels BETWEEN 0 AND 3),
  submitted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  judged_at TIMESTAMPTZ,
  CHECK (passed_cases IS NULL OR total_cases IS NULL OR passed_cases <= total_cases)
);
CREATE INDEX idx_attempt_user_submitted   ON attempt(user_id, submitted_at DESC);
CREATE INDEX idx_attempt_problem_status   ON attempt(problem_id, status);
CREATE INDEX idx_attempt_user_problem     ON attempt(user_id, problem_id, submitted_at DESC);
CREATE INDEX idx_attempt_status_judged    ON attempt(status, judged_at)
  WHERE status IN ('SUBMITTED','JUDGING');

-- review_card
CREATE TABLE review_card (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  problem_id UUID NOT NULL REFERENCES problem(id) ON DELETE CASCADE,
  state VARCHAR(15) NOT NULL DEFAULT 'NEW'
    CHECK (state IN ('NEW','LEARNING','REVIEW','RELEARNING')),
  stability DOUBLE PRECISION NOT NULL DEFAULT 0 CHECK (stability >= 0),
  difficulty DOUBLE PRECISION NOT NULL DEFAULT 5.0
    CHECK (difficulty BETWEEN 1.0 AND 10.0),
  lapses SMALLINT NOT NULL DEFAULT 0 CHECK (lapses >= 0),
  reps   SMALLINT NOT NULL DEFAULT 0 CHECK (reps   >= 0),
  due_date TIMESTAMPTZ NOT NULL,
  last_review TIMESTAMPTZ,
  first_acceptance_attempt_id UUID REFERENCES attempt(id) ON DELETE SET NULL,
  last_correct_code TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT uq_review_card_user_problem UNIQUE (user_id, problem_id)
);
CREATE INDEX idx_review_card_user_due     ON review_card(user_id, due_date);
CREATE INDEX idx_review_card_user_state   ON review_card(user_id, state);
CREATE INDEX idx_review_card_due_overdue  ON review_card(user_id, due_date)
  WHERE state IN ('LEARNING','REVIEW','RELEARNING');

-- attempt.review_card_id FK 후행 추가
ALTER TABLE attempt
  ADD CONSTRAINT fk_attempt_review_card
  FOREIGN KEY (review_card_id) REFERENCES review_card(id) ON DELETE SET NULL;

-- review_log
CREATE TABLE review_log (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  review_card_id UUID NOT NULL REFERENCES review_card(id) ON DELETE CASCADE,
  rating VARCHAR(10) NOT NULL CHECK (rating IN ('AGAIN','HARD','GOOD','EASY')),
  reviewed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  elapsed_days DOUBLE PRECISION NOT NULL CHECK (elapsed_days >= 0),
  scheduled_days DOUBLE PRECISION NOT NULL CHECK (scheduled_days >= 0),
  prev_state VARCHAR(15) NOT NULL CHECK (prev_state IN ('NEW','LEARNING','REVIEW','RELEARNING')),
  prev_stability  DOUBLE PRECISION NOT NULL,
  prev_difficulty DOUBLE PRECISION NOT NULL,
  new_state VARCHAR(15) NOT NULL CHECK (new_state IN ('NEW','LEARNING','REVIEW','RELEARNING')),
  new_stability  DOUBLE PRECISION NOT NULL,
  new_difficulty DOUBLE PRECISION NOT NULL,
  attempt_id UUID REFERENCES attempt(id) ON DELETE SET NULL,
  fsrs_param_version VARCHAR(20) NOT NULL DEFAULT 'v4-default'
);
CREATE INDEX idx_review_log_card_reviewed ON review_log(review_card_id, reviewed_at DESC);
CREATE INDEX idx_review_log_reviewed      ON review_log(reviewed_at DESC);

-- ai_interaction
CREATE TABLE ai_interaction (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
  type VARCHAR(15) NOT NULL CHECK (type IN ('REVIEW','HINT','GENERATE')),
  problem_id UUID REFERENCES problem(id) ON DELETE SET NULL,
  attempt_id UUID REFERENCES attempt(id) ON DELETE SET NULL,
  cache_key CHAR(64) NOT NULL,
  cache_hit BOOLEAN NOT NULL DEFAULT false,
  model VARCHAR(60) NOT NULL,
  prompt_version VARCHAR(20) NOT NULL,
  input_tokens INT NOT NULL DEFAULT 0 CHECK (input_tokens >= 0),
  output_tokens INT NOT NULL DEFAULT 0 CHECK (output_tokens >= 0),
  cost_cents INT NOT NULL DEFAULT 0 CHECK (cost_cents >= 0),
  request_payload JSONB NOT NULL,
  response_payload JSONB,
  parsed_result JSONB,
  status VARCHAR(15) NOT NULL DEFAULT 'SUCCEEDED'
    CHECK (status IN ('SUCCEEDED','FAILED','REJECTED_BUDGET')),
  error_code VARCHAR(40),
  error_message TEXT,
  latency_ms INT,
  cached_until TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT chk_ai_attempt_required
    CHECK ((type IN ('REVIEW','HINT')) = (attempt_id IS NOT NULL))
);
CREATE INDEX idx_ai_user_created   ON ai_interaction(user_id, created_at);
CREATE INDEX idx_ai_cache_key_btree ON ai_interaction(cache_key);
CREATE INDEX idx_ai_type_created   ON ai_interaction(type, created_at DESC);

-- problem.ai_generation_id FK 후행 추가
ALTER TABLE problem
  ADD CONSTRAINT fk_problem_ai_generation
  FOREIGN KEY (ai_generation_id) REFERENCES ai_interaction(id) ON DELETE SET NULL;

-- job
CREATE TABLE job (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  seq BIGSERIAL NOT NULL UNIQUE,
  type VARCHAR(40) NOT NULL
    CHECK (type IN ('GRADE_ATTEMPT','AI_REVIEW','AI_HINT','AI_GENERATE_PROBLEM')),
  status VARCHAR(15) NOT NULL DEFAULT 'PENDING'
    CHECK (status IN ('PENDING','RUNNING','SUCCEEDED','FAILED')),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
  payload JSONB NOT NULL,
  result JSONB,
  error_code VARCHAR(40),
  error_message TEXT,
  attempt_count SMALLINT NOT NULL DEFAULT 0 CHECK (attempt_count BETWEEN 0 AND 10),
  lease_until TIMESTAMPTZ,
  worker_id VARCHAR(80),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  started_at TIMESTAMPTZ,
  completed_at TIMESTAMPTZ
);
CREATE INDEX idx_job_pending_seq    ON job(seq) WHERE status='PENDING';
CREATE INDEX idx_job_type_pending   ON job(type, seq) WHERE status='PENDING';
CREATE INDEX idx_job_running_lease  ON job(lease_until) WHERE status='RUNNING';
CREATE INDEX idx_job_user_created   ON job(user_id, created_at DESC);
```

### 5.3 V2__add_problem_search_trgm.sql

```sql
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX idx_problem_title_trgm ON problem USING GIN (title gin_trgm_ops);
```

분리한 이유: pg_trgm은 일부 매니지드 PostgreSQL 환경에서 사후 활성화 필요. V1 실패 위험 격리.

### 5.4 V3__seed_tags.sql (모든 환경)

```sql
INSERT INTO tag (name, slug, description) VALUES
  ('동적계획법',   'dp',              'Dynamic Programming'),
  ('그래프',       'graph',           'Graph traversal, shortest path 등'),
  ('문자열',       'string',          'String matching, parsing'),
  ('그리디',       'greedy',          'Greedy algorithms'),
  ('수학',         'math',            'Number theory, combinatorics'),
  ('자료구조',     'data-structure',  'Stack, Queue, Heap, Tree 등'),
  ('탐색',         'search',          'BFS/DFS, 이분 탐색, 백트래킹')
ON CONFLICT (slug) DO NOTHING;
```

### 5.5 V99__dev_seed_user_problems.sql (dev 프로파일만)

**적용 전략:** `application-dev.yml`의 `spring.flyway.locations`에 `classpath:db/migration,classpath:db/seed`를 두고, `V99__`를 `db/seed/` 디렉토리에 배치하여 prod에서는 로드되지 않도록 분리.

```sql
-- 단일 테스트 사용자 (bcrypt hash of 'algostudy-dev')
INSERT INTO users (id, email, password_hash, display_name)
VALUES (
  '00000000-0000-0000-0000-000000000001',
  'dev@algostudy.local',
  '$2a$12$abcdefghijklmnopqrstuvABCDEFGHIJKLMNOPQRSTUVWXYZ012345',
  'AlgoStudy Dev'
) ON CONFLICT (id) DO NOTHING;

-- 샘플 문제 10개: EASY 3 / MEDIUM 5 / HARD 2
-- (DP × 3, GRAPH × 2, STRING × 2, GREEDY × 1, MATH × 1, DATA-STRUCTURE × 1)
INSERT INTO problem (id, title, description_md, difficulty, source,
                     language_hints, test_cases, time_limit_ms, memory_limit_kb,
                     created_by_user_id)
VALUES
  ('00000000-0000-0000-0000-000000000101',
   '두 수의 합', '주어진 배열에서 합이 target인 두 인덱스 반환.',
   'EASY', 'MANUAL',
   '["python","java","javascript"]'::jsonb,
   '[{"stdin":"4\n2 7 11 15\n9\n","expected_stdout":"0 1\n","hidden":false,"weight":1}]'::jsonb,
   2000, 131072, '00000000-0000-0000-0000-000000000001'),
  -- ... (총 10건, 나머지 9건은 spring-developer가 채움)
  ('00000000-0000-0000-0000-000000000110',
   '최장 증가 부분 수열 (LIS)', 'LIS를 O(N log N)으로 구하라.',
   'HARD', 'MANUAL',
   '["python","java"]'::jsonb,
   '[{"stdin":"6\n10 22 9 33 21 50\n","expected_stdout":"4\n","hidden":false,"weight":1}]'::jsonb,
   5000, 262144, '00000000-0000-0000-0000-000000000001')
ON CONFLICT (id) DO NOTHING;

-- 태그 연결 (LIS는 DP, 두 수의 합은 자료구조)
INSERT INTO problem_tag (problem_id, tag_id)
SELECT '00000000-0000-0000-0000-000000000110', id FROM tag WHERE slug='dp'
UNION ALL
SELECT '00000000-0000-0000-0000-000000000101', id FROM tag WHERE slug='data-structure'
ON CONFLICT DO NOTHING;
```

**시드 정책:**
- ID는 결정론적 UUID(`...0001`, `...0101`~`...0110`)로 테스트 안정성 확보.
- `ON CONFLICT DO NOTHING` 으로 멱등.
- 비밀번호 해시는 더미. 실제 `dev/login` 시 `BcryptPasswordEncoder.matches("algostudy-dev", hash)` 검증되는 값을 spring-developer가 생성하여 교체.

[가정 B5] 시드 문제 본문(나머지 8건)의 상세 작성은 spring-developer 또는 product-strategist에게 위임. 본 문서는 골격만 제시.

---

## 6. 인덱스 전략 종합

| 쿼리 유형 | 사용 인덱스 | 비고 |
|-----------|-------------|------|
| 사용자의 복습 큐 조회 (due ≤ now()) | `idx_review_card_user_due` + `idx_review_card_due_overdue`(부분) | **핵심** |
| 사용자의 최근 풀이 목록 | `idx_attempt_user_submitted` | 페이지네이션 정렬 보장 |
| 문제별 풀이 통계 (status별 카운트) | `idx_attempt_problem_status` | 대시보드 집계 |
| AI 비용 일일 합계 | `idx_ai_user_created` | DailyBudgetGuard |
| AI 캐시 조회 | `idx_ai_cache_key_btree` | TTL 검증은 WHERE |
| 잡 큐 폴링 (PENDING) | `idx_job_pending_seq` (부분) | SKIP LOCKED + `seq ORDER` |
| 잡 큐 폴링 (타입별, DR-008) | `idx_job_type_pending` (부분) | GradePoller/AiPoller 분리 |
| 좀비 잡 회수 | `idx_job_running_lease` (부분) | lease_until < now() 청소 |
| 문제 제목 검색 (`q` 파라미터) | `idx_problem_title_trgm` (GIN) | V2에서 추가 |
| 사용자 활성 RefreshToken 검색 | `idx_refresh_token_user_active` (부분) | 회전 시 |

**합산:** 부분 인덱스 5개 포함, 총 20개. 단일 사용자 데이터 규모(수천~수만 row)에서 부담 없음.

---

## 7. 제약과 무결성 종합

### 7.1 FK ON DELETE 정책 표

| 부모 | 자식 | 정책 | 이유 |
|------|------|------|------|
| users | refresh_token | CASCADE | 사용자 폐기 시 토큰 무의미 |
| users | problem (created_by_user_id) | RESTRICT | 문제는 시스템의 자산, 사용자 삭제 차단 |
| users | attempt | RESTRICT | 풀이 이력 영구 보존(PRD §6) |
| users | review_card | CASCADE | 학습 상태는 사용자 종속 파생물 |
| users | ai_interaction | RESTRICT | 비용 기록 영구 보존 |
| users | job | RESTRICT | 진행 중 잡 보호 |
| problem | attempt | RESTRICT | 풀이 영구 보존 |
| problem | review_card | CASCADE | 카드 본체 의존성 강함 |
| problem | problem_tag | CASCADE | 조인 본문 없으면 무의미 |
| problem | ai_interaction (problem_id) | SET NULL | 비용 기록 보존 |
| tag | problem_tag | CASCADE | 동일 |
| attempt | review_card (first_acceptance_attempt_id) | SET NULL | 카드는 attempt 없어도 존속 |
| attempt | review_log (attempt_id) | SET NULL | 로그는 attempt 없어도 보존 |
| attempt | ai_interaction (attempt_id) | SET NULL | 비용 기록 보존 |
| review_card | review_log | CASCADE | 로그는 카드 종속 |
| review_card | attempt (review_card_id) | SET NULL | 풀이는 카드 없어도 보존 |
| ai_interaction | problem (ai_generation_id) | SET NULL | 문제는 인터랙션 없어도 존속 |
| refresh_token | refresh_token (replaced_by_token_id) | SET NULL | 회전 체인 추적 단절 허용 |

### 7.2 트랜잭션 경계 (Architecture §4.4와 정합)

**잡 성공 트랜잭션 (GRADE_ATTEMPT):**
```
BEGIN
  UPDATE attempt SET status, judge_result, ...
  IF (status=ACCEPTED AND NOT EXISTS review_card) INSERT review_card
  UPDATE job SET status='SUCCEEDED', result, completed_at
COMMIT
```

**복습 평가 트랜잭션 (POST /reviews/{id}/grade):**
```
BEGIN
  SELECT review_card FOR UPDATE  -- 동시 평가 차단 (단일 사용자엔 사실상 불필요하나 안전)
  INSERT review_log
  UPDATE review_card SET stability, difficulty, state, due_date, last_review, reps, lapses
COMMIT
```

**AI 호출 트랜잭션:**
- 외부 API 호출은 트랜잭션 밖에서 수행.
- 결과 저장만 트랜잭션: `INSERT ai_interaction` + `UPDATE job`.

---

## 8. 시드 데이터 정의 (Dev)

**§5.5의 V99__ 마이그레이션과 일치.** 요약:

| 종류 | 개수 | 비고 |
|------|------|------|
| 사용자 | 1 | `dev@algostudy.local`, 비밀번호 `algostudy-dev` |
| 태그 | 7 | DP/Graph/String/Greedy/Math/DataStructure/Search (V3에서 모든 환경 공통) |
| 문제 | 10 | EASY 3 + MEDIUM 5 + HARD 2 / 모든 P0 언어(Python·Java·JS) 제출 가능 |
| 풀이·카드·로그 | 0 | 사용자가 실제로 풀어보며 생성 |
| AI 인터랙션 | 0 | `AI_PROVIDER=mock` 시 첫 호출에서 모킹 응답 생성 |

샘플 문제 10건의 상세 본문은 spring-developer 구현 단계에서 채운다(데이터 모델 책임 밖). 단, 다음 분포 제약은 유지:
- 난이도: EASY≥3, MEDIUM≥4, HARD≥2
- 태그: 모든 시드 태그 7종이 최소 1문제 이상에 매핑

---

## 9. 단위·통합 테스트 데이터 픽스처

[가정 B6] spring-developer 구현 시 다음 픽스처를 `src/test/resources/fixtures/`에 두는 것을 권장:

- `users_single.sql` — 테스트용 사용자 1명
- `problems_minimal.sql` — 최소 문제 2건(EASY 1, MEDIUM 1)
- `review_cards_overdue.sql` — `due_date < now()` 카드 3장 (큐 쿼리 검증)

Testcontainers + Flyway로 매 테스트마다 격리된 PostgreSQL 컨테이너 + 시드 적용. 자세한 명세는 tdd 단계에서.

---

## 10. 추적 가능성 표 (PRD/Architecture → 데이터 모델)

| PRD/Arch 요구 | 본 문서 반영 |
|---------------|--------------|
| F1 문제 CRUD | §2.3 Problem, §2.5 ProblemTag |
| F2 Monaco 코드 입력 | §2.6 Attempt.code (TEXT 100KB) |
| F3 Docker 채점 | §2.6 Attempt.judge_result (JSONB) + §2.10 Job(GRADE_ATTEMPT) |
| F4 AI 코드 리뷰 | §2.9 AIInteraction(type=REVIEW) + §2.10 Job(AI_REVIEW) |
| F5 AI 문제 생성 | §2.9 AIInteraction(type=GENERATE) + §2.10 Job(AI_GENERATE_PROBLEM) + §2.3 Problem.ai_generation_id |
| F6 FSRS | §2.7 ReviewCard, §2.8 ReviewLog, §4 |
| F7 데일리 대시보드 | 인덱스 §6 (attempt/review_card 집계 지원) |
| F8 인증 | §2.1 User, §2.2 RefreshToken |
| F9 단계적 힌트(P1) | §2.6 Attempt.used_hint_levels, §2.9 AIInteraction(type=HINT), §2.10 Job(AI_HINT) |
| A1 단일 사용자 | users 1 row 가정, user_id FK는 유지 |
| A2 일일 카드 50장 | API 쿼리 LIMIT 50 |
| A3 일일 LLM 비용 USD 5 | users.llm_daily_budget_cents DEFAULT 500 |
| A4 채점 동시성 1 | sandbox-runner MAX_CONCURRENT=1 + Job 큐가 직렬화 |
| A5 JWT 7일 | refresh_token.expires_at = issued_at + 7d |
| A6 백업 RPO 24h | 본 모델은 단일 PostgreSQL → `pg_dump` 친화 |
| A8 첫 정답 시 카드 1장 | UNIQUE(user_id, problem_id) + §3.1 트리거 |
| A12 Asia/Seoul | users.timezone DEFAULT 'Asia/Seoul' + WHERE date_trunc(..., AT TIME ZONE) |
| DR-001 PostgreSQL 16 + JSONB | 본 모델 전반 |
| DR-002 DB 잡 큐 + SKIP LOCKED | §2.10 Job + 인덱스 §6 |
| DR-003 Claude 단일 벤더 | §2.9 model 컬럼은 String, 멀티 벤더 확장 가능 |
| DR-006 JWT + Refresh 회전 | §2.2 RefreshToken |
| DR-008 워커 타입별 분리 | `idx_job_type_pending` 부분 인덱스 |

---

## 11. 가정 및 검증 필요 항목 (본 문서 신규)

| ID | 가정 | 사유 | 영향 받는 에이전트 |
|----|------|------|---------------------|
| **B1** | `RefreshToken` 테이블 도입 | DR-006 회전 구현에 필수 | spring-developer |
| **B2** | `test_cases` JSONB 키 표기 `stdin`/`expected_stdout`/`hidden`/`weight` | PRD §5.3 표기 그대로 | sandbox-engineer |
| **B3** | `AI_GENERATE_PROBLEM` 잡 결과는 preview만, 등록은 별도 POST /problems | PRD S3 "학습자 검토 후 추가" 흐름 | frontend-architect, ai-integration-engineer |
| **B4** | FSRS는 Kotlin 포팅 또는 JVM 라이브러리 — spring-developer 결정 | 본 모델은 어느 쪽이든 호환 | spring-developer |
| **B5** | 시드 문제 10건의 상세 본문은 spring-developer 또는 product-strategist가 채움 | 데이터 모델 책임 밖 | spring-developer |
| **B6** | 테스트 픽스처는 SQL로 관리(Testcontainers) | tdd 단계 세부 | spring-developer, tdd-guide |
| **B7** | HINT 시 attempt_id 필수(CHECK 제약) | PRD §5.2 HINT는 진행 중 코드 입력 받음 | ai-integration-engineer (불일치 시 본 문서 v1.1로 갱신) |
| **B8** | `users.llm_daily_budget_cents`는 사용자별로 다르게 설정 가능(향후 확장) | A1 단일 사용자라도 컬럼 분리 유지 | — |

---

## 12. 검증 체크리스트 (스킬 요구사항 자체 점검)

- [x] ERD에 8개 핵심 엔티티 모두 있는가 (User/Problem/Tag/ProblemTag/Attempt/ReviewCard/ReviewLog/AIInteraction/Job) — §1
- [x] FSRS 필드 6종 완전한가 (stability/difficulty/state/lapses/due_date/last_review) — §2.7, §4
- [x] ReviewCard `(user_id, due_date)` 인덱스 — §2.7
- [x] ReviewCard `(user_id, problem_id)` UNIQUE — §2.7
- [x] AIInteraction에 비용 추적(input_tokens, output_tokens, cost_cents, prompt_version) — §2.9
- [x] Job 테이블이 type/status로 4종 작업 수용 (GRADE_ATTEMPT/AI_REVIEW/AI_HINT/AI_GENERATE_PROBLEM) — §2.10
- [x] FK ON DELETE 정책 모든 관계에 명시 — §7.1 표
- [x] Flyway 마이그레이션 전략 (V1__init, V2__trgm, V3__seed_tags, V99__dev_seed) — §5
- [x] 시드 데이터 정의 (사용자 1, 태그 7, 문제 10) — §5.4, §5.5, §8
- [x] 인덱스 전략 표 — §6
- [x] PRD §8 가정(A1~A13)과 Arch §9 결정(DR-001~009) 추적표 — §10
