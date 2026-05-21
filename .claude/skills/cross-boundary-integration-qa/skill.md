---
name: cross-boundary-integration-qa
description: 알고리즘 학습 시스템의 모듈 경계면(React↔Spring, Spring↔Sandbox, Spring↔LLM, JPA↔DB, OpenAPI↔실제 응답)에서 통합 정합성을 검증한다. 단순 존재 확인이 아니라 양쪽 코드를 동시에 읽어 shape·필드명·타입·필수여부를 교차 비교한다. 점진적 QA, E2E 시나리오 테스트, 경계면 버그 발견 시 반드시 사용한다.
---

# Cross-Boundary Integration QA — 경계면 통합 QA

## 왜 이 스킬이 필요한가

모듈 단위 테스트는 각 개발자가 작성했다. 그런데도 통합 시점에 깨지는 이유는 **경계면**(boundary)에 있다 — 한쪽이 `userId: string`을 보내고 다른 쪽은 `user_id: number`를 기대하는 식이다. 단순히 "엔드포인트가 존재한다"가 아니라 **양쪽 코드를 동시에 읽어 비교**하는 것이 본 스킬의 핵심이다.

## 1. 검증할 5대 경계면

| 경계면 | A 쪽 | B 쪽 | 흔한 버그 |
|--------|------|------|----------|
| **REST API** | React 훅 (useProblem) | Spring Controller + DTO | 필드명/타입/필수여부 불일치, envelope 누락 |
| **Sandbox 호출** | Spring (HttpSandboxExecutor) | Sandbox Runner (FastAPI/Python) | JudgeResult shape 불일치, status enum 차이 |
| **LLM 호출** | Spring (LLMClient) | Provider API (Claude) + 프롬프트 파일 | 응답 파싱 실패, 토큰 카운팅 누락 |
| **JPA ↔ DB** | Spring Entity | Flyway 마이그레이션 | 컬럼 누락, nullable 차이, enum 매핑 |
| **OpenAPI ↔ 실제** | 계약 YAML | Spring 실제 응답 | 스펙이 거짓말 — frontend가 잘못 생성된 타입 사용 |

## 2. 점진적 QA — 모듈 완성 직후 즉시

전체 완성을 기다리지 않는다. 다음 트리거 시 즉시 검증:
- spring-developer가 "X 컨트롤러 완료" 알림 → 즉시 해당 경계면 QA
- react-developer가 "X 페이지 완료" 알림 → 같은 도메인의 API 경계 재검증
- sandbox-engineer가 "Y 언어 지원 추가" → Spring 통합 경로 검증
- ai-integration-engineer가 "프롬프트 v2 배포" → 응답 파싱과 비용 추적 검증

기록: `_workspace/qa_findings.md`에 (트리거, 검증한 경계면, 발견, 책임 에이전트)를 추가.

## 3. REST API 경계 검증 — 가장 빈번한 버그

**프로세스:**
1. 검증할 엔드포인트의 OpenAPI 스펙 섹션 읽기
2. Spring Controller + DTO 클래스 읽기
3. React 훅 + 사용하는 컴포넌트 읽기
4. 3가지를 한 표로 정리하여 diff:

| 필드 | OpenAPI 스펙 | Spring DTO | React 사용처 |
|------|-------------|-----------|------------|
| `id` | string uuid required | UUID id | data.id (string으로 처리) |
| `createdAt` | string date-time | Instant createdAt | data.createdAt (string→Date 변환) |
| `tags` | array of string | List<String> tags | data.tags.map(...) |
| `difficulty` | enum EASY/MED/HARD | Difficulty enum | data.difficulty (string 비교) |

**불일치 패턴 체크리스트:**
- [ ] 필드명: snake_case ↔ camelCase 변환 일관성 (Jackson 설정 확인)
- [ ] 필수/선택: required 필드가 nullable로 선언되지 않았는가
- [ ] enum 값 대소문자 일치
- [ ] 날짜/시각 직렬화 형식 (ISO-8601 강제)
- [ ] UUID는 문자열로 직렬화되는가
- [ ] envelope `{ success, data, error }` 형식 일관 (특정 엔드포인트만 raw 응답하지 않는가)
- [ ] 페이지네이션 `meta` 객체가 list 엔드포인트에 항상 있는가

**실행 검증 (envelope shape):**

```bash
# 백엔드 띄우고 실제 호출
curl -s http://localhost:8080/api/problems | jq '.success, .data, .meta'
# success가 true이고, data가 list이고, meta가 page/size/total 포함하는지 확인
```

## 4. Sandbox 경계 검증

**JudgeResult shape이 양쪽에서 일치하는가:**

```bash
# Sandbox runner 직접 호출
curl -X POST http://localhost:8081/execute \
  -H 'Content-Type: application/json' \
  -d '{"attempt_id":"...", "language":"python", "code":"print(input())", "test_cases":[{"input":"hello","expected_output":"hello"}]}' \
  | jq '.'

# 응답이 Spring의 JudgeResult.kt 클래스 필드와 1:1 매칭되는지 비교
```

**확인 항목:**
- status enum 일치 (PASS/FAIL vs ACCEPTED/WRONG_ANSWER — 양쪽 매핑 명시)
- snake_case ↔ camelCase 변환 (sandbox는 Python으로 snake_case, Spring은 Jackson 변환 필요)
- time_ms / timeMs 일관성
- 실패 경로(TIMEOUT, RUNTIME_ERROR, COMPILE_ERROR)에서 stderr/exit_code 포함 여부

## 5. LLM 경계 검증

**확인 항목:**
- 프롬프트 파일이 실제로 로드되는가 (classpath:prompts/hint-v1.md 경로 확인)
- 응답 파싱 (JSON 모드 또는 자유 텍스트) 정확성
- 토큰 카운팅이 응답에 포함되어 AIInteraction에 저장되는가
- 비용 한도 초과 시 LLMBudgetExceededException → 402 응답이 envelope 형식인가
- cache hit 시 토큰 0으로 기록되는가

**Prompt injection 회귀 검증:** `ai-integration-engineer`가 작성한 injection 테스트가 모두 통과하는지 확인.

## 6. JPA ↔ DB 경계 검증

```bash
# 마이그레이션 적용 후 실제 스키마 dump
docker exec algostudy-postgres pg_dump -s algostudy > schema_dump.sql

# JPA 엔티티의 @Column 어노테이션과 비교
# 자동: Hibernate의 'validate' 모드로 시작 시점에 검증
spring.jpa.hibernate.ddl-auto: validate
```

`validate` 모드에서 시작 실패하면 즉시 마이그레이션 또는 엔티티 수정.

**확인 항목:**
- 모든 엔티티 필드가 컬럼으로 존재
- nullable 일치 (`@Column(nullable = false)` ↔ DB NOT NULL)
- enum 매핑 (`@Enumerated(EnumType.STRING)` 사용 권장, ORDINAL은 위험)
- JSONB 컬럼이 `@Type(JsonBinaryType.class)` 등으로 매핑
- (user_id, due_date) 같은 핵심 인덱스 존재
- ON DELETE 정책 일치

## 7. OpenAPI ↔ 실제 응답 검증

```bash
# springdoc로 런타임 OpenAPI 추출
curl http://localhost:8080/v3/api-docs > runtime_openapi.json

# 계약 yaml과 비교 (diff)
yq -p yaml -o json _workspace/03_backend_architect_api_contract.yaml > contract.json
diff <(jq -S . contract.json) <(jq -S . runtime_openapi.json)
```

차이가 있으면 계약 또는 구현 중 하나가 거짓말. 책임 에이전트(spring-developer 또는 backend-architect)에게 메시지.

## 8. E2E 시나리오 (Playwright 또는 유사)

PRD의 P0 시나리오 3개를 코드로:

```typescript
// e2e/scenario_a_submit_review.spec.ts
test('제출 → 채점 → AI 리뷰 → 복습 카드 생성', async ({ page }) => {
  await login(page, 'user@test.com', 'pass');
  await page.goto('/problems/sample-easy-1');
  await page.getByTestId('code-editor').fill(SAMPLE_PYTHON_SOLUTION);
  await page.getByRole('button', { name: 'Submit' }).click();

  // 채점 폴링 완료 대기
  await expect(page.getByTestId('verdict')).toHaveText('ACCEPTED', { timeout: 10000 });

  // AI 리뷰 요청
  await page.getByRole('button', { name: 'AI 리뷰' }).click();
  await expect(page.getByTestId('review-panel')).toBeVisible({ timeout: 15000 });
  await expect(page.getByTestId('review-panel')).toContainText(/복잡도/);

  // 복습 큐로 이동, 카드 존재 확인
  await page.goto('/review');
  await expect(page.getByTestId('review-card')).toBeVisible();
});

// e2e/scenario_b_review_rate.spec.ts: 복습 평가 + due_date 갱신 확인
// e2e/scenario_c_generate.spec.ts: AI 문제 생성 → 자체 검증 통과 → 풀이 가능
```

**환경:** 테스트 DB(Testcontainers)와 mock LLM(prerecorded responses)으로 실행. 실제 LLM 호출은 별도 smoke test로 분리.

## 9. 발견 보고서 형식

`_workspace/qa_findings.md`에 누적:

```markdown
## QA-001 — REST 경계 — Problem 응답
- 트리거: spring-developer "ProblemController 완료" 알림 (2026-05-21)
- 검증한 경계: GET /problems/{id}
- 발견:
  - **HIGH:** OpenAPI는 `createdAt: string date-time` (required), Spring DTO는 `Instant? createdAt` (nullable). 프론트가 null을 가정하지 않음.
  - **MEDIUM:** envelope의 meta가 단건 응답에도 들어감 (불필요).
- 책임: spring-developer (DTO를 non-null로) + backend-architect (스펙 확인)
- 재검증 예정: 수정 후
```

## 10. 최종 QA 보고서 (Phase 3 종료 시)

`_workspace/qa_report.md`:

- 검증한 경계면 매트릭스 (5 경계 × N 엔드포인트, PASS/FAIL)
- 미해결 이슈 목록 (심각도별)
- E2E 시나리오 결과 (3개 시나리오의 PASS/FAIL + 실행 로그)
- 회귀 테스트 위치 (e2e/, security/tests/, sandbox/tests/)
- 릴리즈 권고 (CRITICAL 0건이어야 GO)

## 작성 시 함정

| 함정 | 회피 |
|------|------|
| "엔드포인트가 200을 반환한다"로 PASS | shape 비교 필수. 200이어도 필드가 빠질 수 있음 |
| 단위 테스트 결과로 통합 검증 갈음 | 단위 테스트는 mock 사용 — 실제 경계 검증 안 됨 |
| 핫리로드된 코드로만 검증 | 빌드된 jar로 검증해야 운영과 동일 |
| 1회 완성 후 한 번에 QA | 점진적 QA — 모듈 완성 직후 즉시 |
| 본인이 직접 코드를 수정 | 책임 에이전트에게 메시지. QA는 검증과 재검증만 |
| E2E를 mock 없이 실제 LLM 호출 | 비용 폭주. mock 응답 fixture로 |
| Playwright 환경 분리 안 함 | 테스트가 운영 DB 오염. Testcontainers 또는 별도 인스턴스 |
| envelope 없는 응답을 OK로 | 일관성이 핵심. 한 곳이라도 raw면 frontend 분기 발생 |

## 검증 체크리스트

- [ ] 5대 경계면 모두 점검 완료
- [ ] 모든 P0 엔드포인트의 REST 경계 shape diff 표 작성
- [ ] Sandbox runner와 Spring HttpSandboxExecutor의 JudgeResult 매칭 확인
- [ ] JPA validate 모드에서 시작 성공
- [ ] OpenAPI 계약 ↔ 런타임 스펙 diff 0 또는 의도된 차이만
- [ ] E2E 시나리오 3개 모두 작성 + 통과
- [ ] qa_findings.md에 발견 모두 기록 + 재검증 사이클 완료
- [ ] qa_report.md에 최종 매트릭스와 릴리즈 권고 작성
