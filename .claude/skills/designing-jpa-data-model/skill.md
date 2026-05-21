---
name: designing-jpa-data-model
description: 알고리즘 학습 도메인의 JPA 엔티티(Problem, Attempt, ReviewCard, ReviewLog, Tag, User, AIInteraction, Job)와 관계, 제약, 인덱스, Flyway 마이그레이션을 설계한다. ERD를 Mermaid로 작성하고 FSRS 복습 데이터 구조를 정확히 모델링한다. 데이터 모델 설계, JPA 엔티티 작성, ERD, DB 스키마, 마이그레이션 요청 시 반드시 사용한다.
---

# Designing JPA Data Model — JPA 데이터 모델 설계

## 왜 이 스킬이 필요한가

알고리즘 학습 도메인은 ReviewCard ↔ Attempt ↔ Problem의 3중 관계가 핵심이고, FSRS는 별도의 상태 필드(stability, difficulty, due_date, lapses, last_review)를 요구한다. 잘못 설계하면 복습 큐 쿼리가 느려지고, AI 비용 추적이 불가능해진다.

## 출력 형식

산출물:
- `_workspace/03_backend_architect_data_model.md`
- (선택) `backend/src/main/resources/db/migration/V1__init.sql` 초안

### 1. ERD (Mermaid)

```mermaid
erDiagram
    USER ||--o{ ATTEMPT : submits
    USER ||--o{ REVIEW_CARD : owns
    USER ||--o{ AI_INTERACTION : requests
    PROBLEM ||--o{ ATTEMPT : has
    PROBLEM ||--o{ REVIEW_CARD : becomes
    PROBLEM }o--o{ TAG : tagged
    REVIEW_CARD ||--o{ REVIEW_LOG : evaluated
    ATTEMPT ||--o| AI_INTERACTION : reviewed_by
```

### 2. 엔티티 명세

각 엔티티를 다음 형식으로:

```
## Problem
- 목적: 알고리즘 문제 본체 (수동 입력 또는 AI 생성)
- 필드:
  - id: UUID (PK)
  - title: VARCHAR(200) NOT NULL
  - description: TEXT NOT NULL  (Markdown)
  - difficulty: ENUM('EASY','MEDIUM','HARD') NOT NULL
  - source: ENUM('MANUAL','AI_GENERATED','IMPORTED') NOT NULL
  - language_hints: JSONB  (지원 언어 목록)
  - test_cases: JSONB NOT NULL  ([{input, expected_output, hidden}])
  - time_limit_ms: INT NOT NULL DEFAULT 2000
  - memory_limit_kb: INT NOT NULL DEFAULT 262144
  - created_at: TIMESTAMP NOT NULL
  - created_by_user_id: UUID FK → user.id
- 인덱스: (difficulty), (source), (created_at DESC)
- 제약: title 길이 ≥ 1, test_cases JSON 배열 비어있지 않음
```

**필수 엔티티 목록:**
- `User` (id, email, password_hash, created_at, llm_daily_budget_cents)
- `Problem` (위 예시)
- `Tag` (id, name UNIQUE, slug UNIQUE)
- `ProblemTag` (problem_id, tag_id) — 다대다 조인 테이블
- `Attempt` (id, user_id, problem_id, language, code TEXT, status ENUM, judge_result JSONB, submitted_at)
  - status: SUBMITTED → JUDGING → ACCEPTED / WRONG_ANSWER / TIME_LIMIT / RUNTIME_ERROR / COMPILE_ERROR
- `ReviewCard` (id, user_id, problem_id, stability FLOAT, difficulty FLOAT, due_date TIMESTAMP, last_review TIMESTAMP NULL, lapses INT DEFAULT 0, state ENUM('NEW','LEARNING','REVIEW','RELEARNING'), created_at)
  - 인덱스: (user_id, due_date) — 복습 큐 조회의 핵심
  - UNIQUE: (user_id, problem_id)
- `ReviewLog` (id, review_card_id, rating ENUM('AGAIN','HARD','GOOD','EASY'), reviewed_at, elapsed_days FLOAT, scheduled_days FLOAT, prev_stability FLOAT, prev_difficulty FLOAT)
- `AIInteraction` (id, user_id, type ENUM('HINT','REVIEW','GENERATE'), problem_id NULL, attempt_id NULL, prompt_version VARCHAR, model VARCHAR, input_tokens INT, output_tokens INT, cost_cents INT, request_payload JSONB, response_payload JSONB, created_at)
- `Job` (id, type VARCHAR, status ENUM, payload_json JSONB, result_json JSONB NULL, error TEXT NULL, created_at, started_at NULL, completed_at NULL)

### 3. 핵심 관계 설명

- **ReviewCard 생성 트리거:** Attempt.status가 처음으로 ACCEPTED가 되었을 때 자동 생성 (UNIQUE 제약으로 중복 방지)
- **ReviewLog 추가 트리거:** 사용자가 복습 큐에서 카드를 평가했을 때
- **AIInteraction.attempt_id:** AI 리뷰는 특정 attempt와 1:1 관계 (nullable, 힌트나 생성은 attempt 없음)

### 4. FSRS 필드 정밀화

FSRS(v4)는 다음 상태 변수를 요구:
- `stability` (FLOAT, 초기값 알고리즘에서 계산) — 카드의 "기억 안정성"
- `difficulty` (FLOAT 1~10, 초기값 5) — 카드의 "주관적 난이도"
- `state` (ENUM) — NEW/LEARNING/REVIEW/RELEARNING
- `lapses` (INT) — 실패 누적 횟수
- `due_date` (TIMESTAMP) — 다음 복습 예정 시각
- `last_review` (TIMESTAMP NULL) — 마지막 평가 시각

스케줄링은 `implementing-fsrs-algorithm` 스킬 참조.

### 5. 마이그레이션 전략

- 도구: **Flyway** (Liquibase보다 단순, MVP에 적합)
- 파일: `V1__init.sql`, `V2__add_xxx.sql`
- baseline: 빈 DB에서 시작, 운영 전 init만으로 완성
- seed 데이터: `V99__dev_seed.sql` (개발 프로파일에서만)
  - 샘플 문제 10개 (다양한 난이도/알고리즘)
  - 샘플 태그 (DP, Graph, String, Greedy, Math, DataStructure 등)
  - 테스트 사용자 1명

### 6. 인덱스 전략

| 쿼리 | 인덱스 |
|------|-------|
| 사용자의 복습 큐 조회 (due_date < NOW()) | `(user_id, due_date)` |
| 사용자의 최근 풀이 목록 | `(user_id, submitted_at DESC)` |
| 문제의 풀이 통계 | `(problem_id, status)` |
| AI 비용 일일 합계 | `(user_id, created_at)` |
| 작업 큐 폴링 | `(status, created_at)` partial WHERE status='PENDING' |

### 7. 제약과 무결성

- 모든 FK에 ON DELETE 정책 명시 (User 삭제 → CASCADE? 보통 SET NULL이 안전)
- ReviewCard의 (user_id, problem_id) UNIQUE
- Job의 status 전이는 애플리케이션 레벨에서 enforce (DB CHECK는 과함)
- JSON 컬럼은 스키마를 코드(JSON schema 또는 record 클래스)로 검증

## 작성 시 함정

| 함정 | 회피 |
|------|------|
| FSRS 필드 누락 | stability/difficulty/lapses/state 4종 누락 빈번 — 체크리스트 활용 |
| ReviewCard 없이 ReviewLog만 모델링 | 카드(현재 상태) ≠ 로그(이력). 둘 다 필요 |
| AI 비용을 별도 테이블 없이 로그만 | AIInteraction을 엔티티로 — 일일 한도 enforce가 SQL로 가능 |
| Job의 result를 별도 컬럼들로 분해 | JSONB로 유연하게. type별로 schema 분리 |
| 인덱스를 PK만 두기 | 복습 큐는 (user_id, due_date) 인덱스 없으면 즉시 느려짐 |
| 테스트케이스를 JSONB가 아닌 별도 테이블로 | MVP에서는 JSONB로 충분. 별도 테이블은 검색 요구 생겼을 때 |

## 검증 체크리스트

- [ ] ERD에 8개 엔티티가 모두 있는가
- [ ] FSRS 필드가 ReviewCard에 완전히 있는가
- [ ] ReviewCard의 (user_id, due_date) 인덱스가 있는가
- [ ] (user_id, problem_id) UNIQUE 제약이 있는가
- [ ] AIInteraction에 비용 추적 필드(tokens, cost_cents)가 있는가
- [ ] Job 테이블이 type/status로 다양한 작업을 수용 가능한가
- [ ] FK ON DELETE 정책이 모든 관계에 명시되었는가
