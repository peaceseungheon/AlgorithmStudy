---
name: designing-rest-api-contract
description: 알고리즘 학습 시스템의 REST API 계약을 OpenAPI 3.1로 설계한다. 인증, envelope 응답 형식, 비동기 작업(jobId 폴링), 페이지네이션, 에러 코드 표준, 필터/정렬 컨벤션을 정의한다. API 설계, REST 엔드포인트, OpenAPI 스펙, API 계약 요청 시 반드시 사용한다.
---

# Designing REST API Contract — REST API 계약 설계

## 왜 이 스킬이 필요한가

API 계약은 spring-developer와 react-developer가 **동시 참조**하는 단일 진실 공급원이다. 모호하면 양쪽이 다른 해석으로 구현하고 통합 시점에 깨진다. 특히 비동기 작업(채점/AI)과 envelope 형식은 처음부터 일관되게 잡지 않으면 나중에 손대기 어렵다.

## 출력 형식

산출물: `_workspace/03_backend_architect_api_contract.yaml` (OpenAPI 3.1)

### 1. 공통 규약

**Envelope 응답 (성공/실패 통일):**
```yaml
SuccessResponse:
  type: object
  required: [success, data]
  properties:
    success: { const: true }
    data: { description: "엔드포인트별 페이로드" }
    meta:
      type: object
      properties:
        page: { type: integer }
        size: { type: integer }
        total: { type: integer }

ErrorResponse:
  type: object
  required: [success, error]
  properties:
    success: { const: false }
    error:
      type: object
      required: [code, message]
      properties:
        code: { type: string }  # 예: "PROBLEM_NOT_FOUND"
        message: { type: string }
        details: { type: object, additionalProperties: true }
```

**에러 코드 표준:**
- `AUTH_REQUIRED` (401), `AUTH_FORBIDDEN` (403)
- `VALIDATION_ERROR` (400) — details에 field별 메시지
- `NOT_FOUND` (404) — `{RESOURCE}_NOT_FOUND` 패턴
- `CONFLICT` (409) — 중복 생성 등
- `RATE_LIMITED` (429)
- `JOB_FAILED` (200 — Job 응답 내부 상태, HTTP 자체는 성공)
- `LLM_BUDGET_EXCEEDED` (402)
- `INTERNAL_ERROR` (500)

**비동기 작업 패턴:**
```
POST /attempts             → 202 + { jobId, attemptId }
POST /ai/hints             → 202 + { jobId }
POST /problems/generate    → 202 + { jobId }
GET  /jobs/{jobId}         → 200 + { status, result? , error? }
```

`status`: `PENDING | RUNNING | COMPLETED | FAILED`. 클라이언트는 1s → 2s → 5s 백오프로 폴링.

**페이지네이션:**
모든 list 엔드포인트: `?page=0&size=20&sort=field,asc|desc`

**인증:**
- `Authorization: Bearer <jwt>` 헤더
- 토큰 만료 시 401 + `AUTH_REQUIRED`
- 로그인: `POST /auth/login` → access + refresh
- 갱신: `POST /auth/refresh`

### 2. 엔드포인트 카탈로그

**Auth**
- `POST /auth/register`
- `POST /auth/login`
- `POST /auth/refresh`
- `POST /auth/logout`
- `GET /me`

**Problems**
- `GET /problems` (필터: difficulty, tag, source, q; 페이지네이션)
- `GET /problems/{id}`
- `POST /problems` (수동 생성)
- `PUT /problems/{id}`
- `DELETE /problems/{id}`
- `POST /problems/generate` (AI 생성, 비동기) → 202 + jobId
  - body: `{ algorithmType, difficulty, language, constraints?: string }`

**Attempts**
- `POST /attempts` (제출, 비동기 채점) → 202 + { jobId, attemptId }
  - body: `{ problemId, language, code }`
- `GET /attempts/{id}` (단건 조회, 채점 결과 포함)
- `GET /attempts?problemId=&status=` (목록)

**AI**
- `POST /ai/hints` (비동기) → 202 + jobId
  - body: `{ attemptId }` (해당 풀이의 막힌 부분을 짚어달라)
- `POST /ai/reviews` (비동기) → 202 + jobId
  - body: `{ attemptId }`
- `GET /ai/budget` → 남은 일일 한도

**Review (FSRS)**
- `GET /review/queue?limit=20` — due_date 도래한 카드 목록
- `POST /review/cards/{cardId}/rate` — 평가
  - body: `{ rating: "AGAIN"|"HARD"|"GOOD"|"EASY" }`
  - response: `{ nextDueDate, nextStability, state }`

**Tags**
- `GET /tags`
- `POST /tags`

**Dashboard**
- `GET /dashboard/stats` — 풀이 수, 정답률, 약한 태그 등

**Jobs**
- `GET /jobs/{jobId}`

### 3. 요청/응답 스키마 (대표 예시)

각 엔드포인트마다 다음을 OpenAPI로:
- requestBody (POST/PUT) — required 필드 명시
- 정상 응답 — envelope 안의 data shape 명시
- 가능한 에러 응답 — code별 매핑

예: `POST /attempts`
```yaml
requestBody:
  required: true
  content:
    application/json:
      schema:
        type: object
        required: [problemId, language, code]
        properties:
          problemId: { type: string, format: uuid }
          language: { type: string, enum: [python, java, javascript] }
          code: { type: string, maxLength: 100000 }

responses:
  '202':
    content:
      application/json:
        schema:
          allOf:
            - $ref: '#/components/schemas/SuccessResponse'
            - properties:
                data:
                  type: object
                  properties:
                    jobId: { type: string, format: uuid }
                    attemptId: { type: string, format: uuid }
  '400': # VALIDATION_ERROR
  '402': # LLM_BUDGET_EXCEEDED (해당 없음, 채점은 LLM 무관)
  '404': # PROBLEM_NOT_FOUND
```

### 4. 타입 생성 파이프라인

- 프론트엔드는 `openapi-typescript`로 이 YAML에서 타입 자동 생성
- 백엔드는 `springdoc-openapi`로 코드에서 스펙 자동 생성하거나, 본 YAML을 진실 공급원으로 두고 코드가 일치하는지 검증
- **권장:** YAML을 진실 공급원, springdoc로 생성된 것과 매년 diff 비교 (CI에서)

## 작성 시 함정

| 함정 | 회피 |
|------|------|
| 채점/AI를 동기로 응답 | 항상 비동기 + jobId. 처음부터 그렇게 시작 |
| envelope 없이 raw object 반환 | 일부 엔드포인트만 envelope이면 프론트 코드 분기. 처음부터 전부 적용 |
| 에러 코드를 자유 문자열로 | enum으로 고정 (frontend가 message 파싱 금지) |
| 페이지네이션을 페이지마다 다른 형식으로 | 모든 list 엔드포인트 동일 (page/size/sort/total) |
| 인증 토큰 갱신을 자동으로 | refresh는 명시적 엔드포인트, 클라이언트가 401 → refresh → 재시도 책임 |
| LLM 비용 한도를 보이지 않게 | `GET /ai/budget`으로 노출, 호출 전 클라이언트가 확인 가능 |
| Problem.testCases 응답에 hidden 포함 | hidden 테스트케이스는 절대 응답하지 않음 — 채점 후 통과 여부만 |

## 검증 체크리스트

- [ ] 모든 응답이 envelope 형식인가
- [ ] 비동기 작업이 202 + jobId 패턴인가
- [ ] 모든 에러가 enum 코드인가
- [ ] 페이지네이션이 일관된가
- [ ] 인증이 모든 보호 엔드포인트에 적용되었는가
- [ ] hidden 테스트케이스 누설 가능 엔드포인트가 없는가
- [ ] 비용 한도 초과 시나리오(402)가 LLM 엔드포인트에 명시되었는가
