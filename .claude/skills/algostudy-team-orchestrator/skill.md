---
name: algostudy-team-orchestrator
description: 알고리즘/코딩 테스트 학습 웹 시스템(React + Spring Boot + Docker 샌드박스 + LLM + FSRS)을 처음부터 끝까지 만들어가는 3-Phase 에이전트 팀 오케스트레이터. 기획 → 구현 → 검증을 팀 재구성으로 진행한다. "알고리즘 학습 시스템", "AlgoStudy", "코딩 테스트 학습 웹"을 만들거나 확장하라는 요청 시 반드시 이 스킬로 시작한다. 새 기능 추가, 전체 빌드, 리팩토링, 신규 모듈 통합 시에도 사용한다.
---

# AlgoStudy Team Orchestrator — 3-Phase 팀 로테이션 오케스트레이션

## 왜 이 스킬이 필요한가

본 시스템은 풀스택(React/Spring) + 인프라(Docker sandbox) + AI(LLM) + 도메인 알고리즘(FSRS)이 한 제품에 얽혀 있다. 단일 에이전트로 처리하면 컨텍스트 폭주, 단일 에이전트들을 순차 호출하면 협업/상충 해소가 안 됨. 이 스킬은 Phase별로 에이전트 팀을 재구성하여 각 단계 최적 인원으로 진행한다.

## 실행 모드

**에이전트 팀 (TeamCreate + TaskCreate + SendMessage)**

각 Phase 시작 시:
1. 이전 팀이 있으면 정리 (산출물은 `_workspace/`에 파일로 보존)
2. 해당 Phase의 팀 생성 (`TeamCreate`)
3. Phase 산출물 작업 목록을 `TaskCreate`로 분배
4. 팀원들이 `SendMessage`로 협업, 산출물을 약속된 파일 경로에 저장
5. 모든 작업 완료 시 산출물 검증 후 다음 Phase로

**모델 정책:** 모든 Agent 호출에 `model: "opus"` 명시.

## 디렉토리 컨벤션

```
프로젝트 루트/
├── _workspace/                  # 중간 산출물 (사후 검증/감사용으로 보존)
│   ├── 01_product_strategist_prd.md
│   ├── 02_system_architect_architecture.md
│   ├── 03_backend_architect_data_model.md
│   ├── 03_backend_architect_api_contract.yaml
│   ├── 04_frontend_architect_ui_design.md
│   ├── qa_findings.md           # Phase 3 누적
│   ├── qa_report.md             # Phase 3 최종
│   └── security_audit.md        # Phase 3 최종
├── backend/                     # Spring Boot 프로젝트
├── frontend/                    # React + Vite 프로젝트
├── sandbox/                     # Docker 채점 runner
├── ai-service/ 또는 app.ai      # LLM 통합 (Spring 내부 또는 별도)
├── e2e/                         # Playwright 시나리오
├── security/tests/              # 보안 회귀 테스트
└── docker-compose.yml
```

## Phase 1 — 기획/설계 팀

**팀원 (4명):**
- `product-strategist` (model: opus) — 스킬: `writing-algostudy-prd`
- `system-architect` (opus) — 스킬: `designing-fullstack-architecture`
- `backend-architect` (opus) — 스킬: `designing-jpa-data-model`, `designing-rest-api-contract`
- `frontend-architect` (opus) — 스킬: `designing-react-architecture`

**작업 순서 (의존성):**
1. `product-strategist` → PRD (블로킹)
2. `system-architect` → 아키텍처 (PRD 의존)
3. `backend-architect` → 데이터 모델 + API 계약 (아키텍처 의존, 병렬 가능)
4. `frontend-architect` → UI 설계 (API 계약 의존)

**TaskCreate 패턴:**
```
Task 1: product-strategist에게 PRD 작성 위임
Task 2: system-architect에게 아키텍처 위임 (blockedBy: 1)
Task 3: backend-architect에게 데이터 모델 + API 위임 (blockedBy: 2)
Task 4: frontend-architect에게 UI 설계 위임 (blockedBy: 3)
```

**Phase 1 완료 조건:**
- [ ] `_workspace/01~04_*.md`와 `.yaml` 파일 모두 존재
- [ ] 각 산출물의 검증 체크리스트 통과
- [ ] PRD의 P0 기능이 backend/frontend 설계에 모두 매핑됨

완료 후 팀 해체. 산출물은 파일로 보존.

## Phase 2 — 구현 팀

**팀원 (4명):**
- `spring-developer` (opus) — 스킬: `implementing-spring-boot-feature`, `implementing-fsrs-algorithm`
- `react-developer` (opus) — 스킬: `implementing-react-feature`
- `sandbox-engineer` (opus) — 스킬: `building-docker-code-sandbox`
- `ai-integration-engineer` (opus) — 스킬: `integrating-llm-for-coding-help`

**작업 순서 (대부분 병렬):**

**Wave A (병렬, 인터페이스 합의):**
- sandbox-engineer → `SandboxExecutor` 인터페이스 명세 작성
- ai-integration-engineer → `LLMClient` + 각 서비스 인터페이스 명세 작성

**Wave B (병렬, 본격 구현):**
- spring-developer → 백엔드 (도메인 + Job 큐 + FSRS + 외부 인터페이스 통합)
- react-developer → 프론트엔드 (페이지 + 훅 + Monaco + 폴링)
- sandbox-engineer → Docker runner 구현 + 보안 자가 검증 테스트
- ai-integration-engineer → LLM client + 프롬프트 + 캐싱 + 생성 검증

**팀 통신 핵심 메시지 흐름:**
- 인터페이스 정의 후 spring-developer에게 통보 (Wave A → Wave B 트리거)
- API shape 변경 발생 시 spring-developer ↔ react-developer 즉시 동기화
- 문제 생성 검증 시 ai-integration-engineer → sandbox-engineer 호출 합의

**Phase 2 완료 조건:**
- [ ] `backend/`, `frontend/`, `sandbox/`, AI 통합 코드 모두 빌드 성공
- [ ] 각 모듈 단위 테스트 통과
- [ ] `docker-compose up`으로 전체 스택 실행 가능
- [ ] 골든 시나리오 1개(문제 풀이 → 채점 ACCEPTED)가 수동 실행으로 동작

## Phase 3 — 검증 팀

**팀원 (2명):**
- `qa-integration-engineer` (opus) — 스킬: `cross-boundary-integration-qa`
- `security-reviewer` (opus) — 스킬: `auditing-algostudy-security`

**작업 (병렬 + 협업):**
- qa-integration-engineer → 5대 경계면 검증, E2E 시나리오 3개 실행, 발견 기록
- security-reviewer → Sandbox 격리/LLM 위협/OWASP/비밀 관리 감사

발견 사항은 책임 에이전트에게 메시지로 전달. **단, Phase 3에서는 구현 에이전트가 active 팀에 없다.** 수정이 필요하면 오케스트레이터가 다음 절차:

1. 발견 보고서를 `_workspace/qa_findings.md` 또는 `_workspace/security_audit.md`에 정리
2. Phase 3 팀 해체
3. **Phase 2 미니 팀 재구성** (필요한 구현 에이전트 1~2명만)
4. 수정 → 다시 Phase 3 검증 팀 재구성
5. CRITICAL 0건 + HIGH 잔여 ≤ 2건 도달까지 반복 (최대 3 사이클)

**Phase 3 완료 조건:**
- [ ] qa_report.md에 5경계면 매트릭스 PASS
- [ ] security_audit.md에 CRITICAL 0건
- [ ] E2E 시나리오 3개 모두 PASS
- [ ] 회귀 테스트가 `e2e/`, `security/tests/`, `sandbox/tests/`에 저장됨

## 데이터 전달 프로토콜

**3가지 채널 조합:**

| 채널 | 용도 | 예시 |
|------|------|------|
| TaskCreate/Update | 작업 분배, 진행 추적 | "API 계약 작성 (blockedBy: 아키텍처)" |
| SendMessage | 실시간 협업, 질문, 변경 통보 | "API 응답 shape 변경: tags 필드 List<String> → List<Tag>" |
| 파일(`_workspace/`) | 대용량 산출물, 다음 Phase 입력 | PRD 마크다운, OpenAPI YAML |

**파일명 컨벤션:** `{phase번호}_{agent명}_{artifact}.{ext}`

## 에러 핸들링

### 작업 실패 시
1. 1회 재시도 (오케스트레이터가 같은 에이전트에 재할당)
2. 재실패 → 해당 산출물 없이 진행. 보고서에 "MISSING: {이름} ({사유})" 명시.
3. 결정 못 한 사항은 가정을 명시하고 다음 Phase 진행

### 상충 데이터
- backend-architect와 frontend-architect가 다른 시점에 다른 API 형식을 가정한 경우
- 삭제 금지. 두 안을 모두 기록하고 system-architect가 중재 (또는 product-strategist에게 escalate)

### Phase 의존성 깨짐
- Phase 1 산출물 일부가 없음 → 해당 부분에 가정 명시하고 Phase 2 진행, Phase 3에서 검증 시 가정 위반이 발견되면 mini-loop으로 수정

### CRITICAL 보안 발견
- 즉시 사용자에게 보고 + Phase 2 미니 팀으로 핫픽스
- 미해결 시 오케스트레이터가 "릴리즈 BLOCK" 명시적 신호 출력

## 팀 크기 가이드라인 준수

| Phase | 팀원 수 | 작업 수 | 이유 |
|-------|--------|--------|------|
| 1 기획 | 4명 | 5~7개 | 의존성 순차 — 적은 팀이 명확 |
| 2 구현 | 4명 | 15~25개 | 도메인별 병렬 — 4명 적정 |
| 3 검증 | 2명 | 5~10개 | 집중 검증 — 다수는 노이즈 |

3-7명 범위 내. 팀 재구성으로 단일 팀 한도 회피.

## 테스트 시나리오

### 정상 흐름
```
입력: "알고리즘 학습 시스템을 처음부터 만들어줘"

Phase 1:
- product-strategist가 PRD 작성 → 01_*.md
- system-architect가 아키텍처 결정 → 02_*.md
- backend-architect가 데이터 모델 + API 계약 → 03_*.md / .yaml
- frontend-architect가 UI 설계 → 04_*.md
- Phase 1 검증 통과

Phase 2:
- Wave A: 인터페이스 명세 합의 (sandbox, AI)
- Wave B: 4명 병렬 구현 (backend/frontend/sandbox/AI)
- 통합 빌드 + docker-compose 실행 성공
- 골든 시나리오 수동 검증 통과

Phase 3:
- QA: 5경계면 검증, E2E 3개 실행
- Security: Sandbox/LLM/OWASP/비밀 감사
- 발견 사항 없음 또는 MEDIUM 이하만

산출물:
- 동작하는 시스템 (backend/, frontend/, sandbox/, docker-compose.yml)
- _workspace/ 전체 (감사 추적)
- e2e/, security/tests/ (회귀 테스트)
```

### 에러 흐름
```
Phase 3 보안 감사에서 CRITICAL 발견:
- "Sandbox에 --network=none 누락"

오케스트레이터:
1. 발견을 _workspace/security_audit.md에 기록 + 사용자에게 즉시 보고
2. Phase 3 팀 해체
3. 미니 Phase 2 팀: sandbox-engineer만
4. sandbox-engineer가 수정 + 회귀 테스트(security/tests/sandbox/test_isolation.py) 통과 확인
5. Phase 3 팀 재구성, 재감사
6. CRITICAL 0건 도달 → 릴리즈 GO 권고
```

### 부분 실패 흐름
```
Phase 1에서 backend-architect가 ReviewLog 스키마 작성 실패 (2회 재시도 후):
- 오케스트레이터: 보고서에 "MISSING: ReviewLog detailed schema — backend-architect 2회 재시도 실패. Phase 2에서 spring-developer가 implementing-fsrs-algorithm 스킬의 기본 스키마 사용"
- Phase 2 진행
- Phase 3 검증 시 ReviewLog 스키마가 production 요구를 충족하는지 확인
```

## 작성 시 함정

| 함정 | 회피 |
|------|------|
| 모든 단계를 단일 팀으로 | Phase별 팀 재구성. 단일 팀에 8명 넣으면 조율 폭주 |
| 산출물을 메모리에만 | 항상 `_workspace/`에 파일로. 다음 Phase 입력이자 감사 추적 |
| 인터페이스 합의 없이 구현 시작 | Wave A에서 sandbox/AI 인터페이스 먼저 합의 → Wave B 트리거 |
| QA가 직접 코드 수정 | QA는 발견 + 재검증만. 수정은 구현 에이전트가 미니 팀에서 |
| 보안 발견을 백로그로 미룸 | CRITICAL은 즉시 핫픽스. HIGH도 가능한 한 같은 사이클 |
| API 변경을 한쪽만 통보 | spring + react 양쪽 동시 알림 (SendMessage broadcast) |
| 가정 누적 | Phase 1에 [가정] 모두 모으고, Phase 3에서 위반 검증 |

## 검증 체크리스트

- [ ] 3 Phase 모두 팀 정의 + 작업 위임 완료
- [ ] 모든 산출물이 `_workspace/`에 보존
- [ ] 모든 Agent 호출에 `model: "opus"` 명시
- [ ] 인터페이스 합의 → 구현 시작 순서 준수
- [ ] CRITICAL 보안 0건
- [ ] E2E 시나리오 3개 PASS
- [ ] qa_report + security_audit 최종 보고서 존재
- [ ] 회귀 테스트 (e2e/, security/tests/, sandbox/tests/) 저장됨
