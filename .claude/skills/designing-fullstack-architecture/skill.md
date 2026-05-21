---
name: designing-fullstack-architecture
description: React + Spring Boot + PostgreSQL + Docker 샌드박스 + LLM 통합 시스템의 전체 아키텍처를 설계한다. 모듈 경계, 동기/비동기 흐름, 큐 전략, 외부 의존성, docker-compose 토폴로지, 관측성, 보안 경계, 기술 결정 로그를 한 문서에 담는다. 시스템 아키텍처 설계, 인프라 결정, 모듈 분해, 배포 토폴로지 요청 시 반드시 이 스킬을 사용한다.
---

# Designing Fullstack Architecture — 풀스택 아키텍처 설계

## 왜 이 스킬이 필요한가

이 시스템은 일반 CRUD 웹앱이 아니다. 사용자 코드 실행(고위험), LLM 호출(고비용·고지연), 복습 알고리즘(상태 관리)이 얽혀 동기/비동기 경계와 외부 의존성 관리가 핵심이다. 잘못된 모듈 경계는 뒤에서 spring-developer와 react-developer가 동시에 망가지게 한다.

## 출력 형식

산출물: `_workspace/02_system_architect_architecture.md`

### 1. 시스템 다이어그램
Mermaid 또는 ASCII로 다음 컴포넌트와 화살표:
- React SPA
- Spring Boot API
- PostgreSQL
- Job Queue (DB 큐 권장, Redis는 V2)
- Sandbox Runner (별도 컨테이너 또는 Spring 내부 모듈)
- LLM Provider (Claude API)
- (선택) Redis 캐시

화살표는 "동기 HTTP", "비동기 큐", "외부 API" 등 종류 표기.

### 2. 모듈 분해
**백엔드 패키지 구조:**
```
app/
├── problem/      # 문제 도메인 (CRUD, AI 생성 통합)
├── attempt/      # 풀이 제출, 채점 결과
├── review/       # FSRS 복습 카드, 스케줄링
├── ai/           # LLM 클라이언트, 힌트/리뷰/생성
├── sandbox/      # 채점 클라이언트 (Sandbox 호출)
├── user/         # 사용자, 인증
├── job/          # 비동기 작업 큐
└── common/       # 공통 (envelope, error, security)
```

**프론트엔드 디렉토리:**
```
src/
├── pages/        # 라우트별 페이지
├── features/     # 도메인별 (problems/, review/, dashboard/)
│   └── {feature}/
│       ├── hooks/      # TanStack Query 훅
│       ├── components/ # 도메인 컴포넌트
│       └── api.ts      # API 호출 (자동 생성된 타입)
├── components/   # 공통 UI (shadcn/ui 래퍼)
├── lib/          # 유틸 (api client, fsrs client view 등)
└── stores/       # Zustand 글로벌 상태
```

### 3. 외부 의존성
- LLM 공급자: Claude API (Sonnet 권장 — 비용/품질 균형)
- 컨테이너 런타임: Docker Engine (개발/운영 동일)
- DB: PostgreSQL 16+
- (선택) Redis 7+ (캐시/큐, MVP는 DB로 충분)

각 의존성에 대해 (a) 가격/한도 (b) 실패 시 영향 (c) 로컬 개발 시 대체 명시.

### 4. 동기/비동기 경계
**동기 (즉시 응답):**
- 인증, CRUD 조회, 복습 카드 평가, 페이지 데이터 로딩

**비동기 (jobId 반환 + polling):**
- 코드 채점 (Docker 실행 1~5초)
- AI 힌트/리뷰/문제 생성 (LLM 호출 3~10초)

**큐 전략:** MVP는 DB 테이블 `job` + Spring `@Scheduled` 폴러. Redis는 V2.
- `job(id, type, status, payload_json, result_json, created_at, started_at, completed_at, error)` 스키마
- 워커는 `WHERE status='PENDING' ORDER BY created_at LIMIT N FOR UPDATE SKIP LOCKED`

### 5. 데이터 흐름
다음 시나리오를 시퀀스 다이어그램(Mermaid)으로:

**시나리오 A: 풀이 제출 → 채점 → 복습 카드 생성**
```
React → POST /attempts → Spring → DB(attempt + job)
                                ↓
                          (poll) Worker → Sandbox → 결과 → DB(attempt 갱신)
                                ↓
                          첫 정답이면 → ReviewCard 생성
React → GET /attempts/{id} (polling) → 결과 수신
```

**시나리오 B: AI 리뷰 요청 → LLM 호출**

**시나리오 C: 복습 큐 → 카드 평가 → 다음 due_date 갱신**

### 6. 배포 토폴로지
**개발:** `docker-compose.yml`
```yaml
services:
  postgres: ...
  backend: spring-boot
  frontend: vite dev server
  sandbox-runner: (별도 컨테이너 또는 Docker socket 마운트)
```

**운영(MVP):** 단일 VM + docker-compose. Kubernetes는 V2.
- Reverse proxy: Caddy (자동 HTTPS) 또는 Nginx
- DB는 같은 호스트 컨테이너 + 볼륨 마운트
- Sandbox는 Docker socket 마운트 (보안 trade-off 명시)

### 7. 관측성 (최소 셋업)
- 로깅: Spring `Logback` JSON 출력 + stdout
- 메트릭: Micrometer + Prometheus endpoint (MVP에서는 scrape 안 해도 됨)
- 에러 추적: Sentry 권장 (LLM 실패/sandbox 실패 즉시 알림)
- 비용 추적: LLM 호출 토큰을 DB에 로깅 (별도 대시보드는 V2)

### 8. 보안 경계
- 인증: JWT (Access 15분 + Refresh 7일). 단일 사용자라면 단순 패스워드 + 세션도 OK
- Sandbox 격리: 컨테이너당 1 실행, 네트워크 disabled, read-only fs, cgroups 제한 — sandbox-engineer가 상세화
- LLM 보안: prompt injection 방어 — ai-integration-engineer가 상세화
- 비밀: `.env` + `application-prod.yml` 분리, git에서 제외
- CORS: 정확한 origin allowlist
- Rate limit: 로그인/AI 호출에 적용 (Bucket4j 권장)

### 9. 기술 결정 로그
각 결정을 다음 형식으로:

```
## DR-001: PostgreSQL 선택
- 결정: PostgreSQL 16
- 이유: ReviewLog 트랜잭션 + JSON 컬럼 + 친숙도
- 대안 거부: MongoDB (트랜잭션 약함), SQLite (운영 부적합)
- 영향: backend-architect의 JPA 설계에 반영
- 재검토 시점: 데이터 1M row 이상 도달 시
```

최소 7개 결정 기록: DB, 큐, LLM 공급자, Sandbox 통신 방식(HTTP vs Docker socket), 인증 방식, 프론트엔드 상태 관리, 배포 방식.

## 작성 시 함정

| 함정 | 회피 |
|------|------|
| Kubernetes부터 도입 | MVP는 docker-compose. K8s는 V2에서 트래픽 늘면 |
| WebSocket으로 채점 결과 푸시 | 폴링이 단순하고 충분. WebSocket은 부채 |
| LLM 공급자 추상화 과잉 | 인터페이스 1개면 충분. provider-agnostic 미들웨어는 V2 |
| Redis를 MVP에 강제 | DB 큐로 시작, 처리량 부족하면 도입 |
| Sandbox를 Spring 내부 코드로 | 반드시 별도 프로세스/컨테이너. 격리 망가짐 |

## 검증 체크리스트

- [ ] 9개 섹션 모두 채워졌는가
- [ ] 동기/비동기 경계가 명시되었는가
- [ ] LLM/Sandbox 실패 시나리오의 영향이 기록되었는가
- [ ] 기술 결정 로그가 7개 이상이고 대안과 거부 이유 포함하는가
- [ ] 배포 토폴로지가 docker-compose 수준에서 실행 가능한가
- [ ] PRD의 모든 P0 기능이 모듈 매핑되었는가
