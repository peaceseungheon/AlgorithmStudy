# AlgoStudy — React UI 설계 (MVP)

**문서 버전:** 1.0
**작성자:** frontend-architect
**작성일:** 2026-05-20
**상태:** 초안 — react-developer 입력 대기
**입력 문서:**
- `_workspace/01_product_strategist_prd.md` (PRD v1.0, P0 시나리오 S1/S2/S3/S7)
- `_workspace/02_system_architect_architecture.md` (Arch v1.0, DR-007 상태 관리, DR-009 폴링)
- `_workspace/03_backend_architect_data_model.md` (ERD v1.0)
- `_workspace/03_backend_architect_api_contract.yaml` (API 단일 진실 공급원)
- 스킬: `designing-react-architecture`
**대상 독자:** react-developer, backend-architect, system-architect, product-strategist

---

## 0. 요약 (TL;DR)

- **스택:** React 18 + Vite + TypeScript + React Router v6 + TanStack Query v5 + Zustand v4 + Tailwind CSS + shadcn/ui + Monaco Editor + lucide-react.
- **상태 분리(DR-007):** 서버 데이터·잡 폴링은 **TanStack Query**, 인증·예산 배너는 **Zustand**(persist), 폼/모달 등은 **컴포넌트 로컬**.
- **비동기 패턴:** 모든 비동기 잡(`GRADE_ATTEMPT`/`AI_REVIEW`/`AI_HINT`/`AI_GENERATE_PROBLEM`)은 `202 Accepted → { jobId, statusUrl }` 응답 후 `GET /jobs/{jobId}` 폴링. 백오프 **1s → 2s → 5s**(상한), 전체 타임아웃 60초 (DR-009).
- **Monaco 단일화:** `features/attempt/components/CodeEditor.tsx` **1개 파일만** `monaco-editor` 또는 `@monaco-editor/react` 를 import. 다른 모든 곳은 props로만 제어.
- **AI 예산(PRD A3, $5/일):** `Zustand.budgetStore` + 글로벌 `BudgetBadge` + `useBudgetGuard()` 가드. `available=false` 시 모든 AI 트리거 버튼 disabled + 툴팁으로 사유 안내. 402 응답(`LLM_BUDGET_EXCEEDED`)도 동일 게이트로 흡수.
- **Hidden 테스트케이스:** UI는 `HiddenTestSummary { count, totalWeight }` 만 노출하며, 결과 패널에서 `case.hidden=true` 케이스는 verdict·시간·메모리만 보이고 stdin/expected/actual 영역은 "히든 케이스 (내용 비공개)" 라벨로 마스킹.
- **P0 시나리오 커버리지:** S1(풀이→채점→리뷰), S2(복습 큐 평가), S3(AI 문제 생성), S7(데일리 대시보드) 전 라우트/와이어프레임/UX 흐름 명세.
- **접근성:** 키보드만으로 모든 P0 흐름 수행 가능. 채점 결과는 `aria-live="polite"`, 단축키는 `g+p`/`g+r`/`g+d` 시퀀스, `Ctrl+Enter` 제출, `1/2/3/4` 카드 평가.

---

## 1. 라우트 맵

React Router v6, **모든 페이지 lazy-loaded** (`React.lazy + Suspense`). `authRequired=true` 라우트는 `<RequireAuth>` 래퍼가 `Zustand.authStore` 미인증 시 `/login?next=...` 으로 리디렉트.

| 경로 | 페이지 | authRequired | 시나리오 | 비고 |
|------|--------|:------------:|----------|------|
| `/login` | `LoginPage` | × | 전제 | 로그인 후 `next` 또는 `/` 이동 |
| `/` | `DashboardPage` | ✓ | **S7 (P0)** | "0클릭 결정" 데일리 대시보드 |
| `/problems` | `ProblemListPage` | ✓ | S1 진입 | 필터(난이도/태그/source), 검색 q, 페이지네이션 |
| `/problems/new` | `ProblemCreatePage` | ✓ | F1 | 수동 등록 (Markdown + 테스트케이스 폼) |
| `/problems/generate` | `ProblemGeneratePage` | ✓ | **S3 (P0)** | AI 생성 요청 → 폴링 → preview 검토 → 등록 |
| `/problems/:id` | `ProblemDetailPage` | ✓ | **S1 (P0)** | 좌: 문제 본문, 우: Monaco + Submit + JudgeResult + AI 패널 |
| `/problems/:id/attempts` | `AttemptHistoryPage` | ✓ | (P2 회로 부분 활용) | 본 문제에 대한 내 풀이 목록 |
| `/attempts/:attemptId` | `AttemptDetailPage` | ✓ | S1 후속 | 단일 풀이 상세 (코드 + 채점 결과 + AI 리뷰) |
| `/review` | `ReviewQueuePage` | ✓ | **S2 (P0)** | 오늘의 복습 큐 목록 + "시작" |
| `/review/cards/:cardId` | `ReviewCardPage` | ✓ | **S2 (P0)** | 카드 1장 풀이 + 4단계 평가 |
| `/dashboard/stats` | `StatsPage` | ✓ | (P1) | 7/30/90일 통계. MVP에서는 위젯만 노출, 상세는 V1.1 |
| `/settings` | `SettingsPage` | ✓ | F8 보조 | 일일 LLM 한도(`llmDailyBudgetCents`), 기본 언어, 타임존 표시(고정 Asia/Seoul, A12) |
| `*` | `NotFoundPage` | × | — | 404 |

라우트 정의는 `src/routes.tsx` 단일 파일. 코드 스플리팅 단위는 라우트와 1:1.

```typescript
// routes.tsx (요약)
const DashboardPage = lazy(() => import('./pages/DashboardPage'));
const ProblemDetailPage = lazy(() => import('./pages/ProblemDetailPage'));
// ...
export const router = createBrowserRouter([
  { path: '/login', element: <LoginPage /> },
  {
    element: <RequireAuth><AppShell /></RequireAuth>,
    children: [
      { path: '/', element: <DashboardPage /> },
      { path: '/problems', element: <ProblemListPage /> },
      { path: '/problems/new', element: <ProblemCreatePage /> },
      { path: '/problems/generate', element: <ProblemGeneratePage /> },
      { path: '/problems/:problemId', element: <ProblemDetailPage /> },
      { path: '/problems/:problemId/attempts', element: <AttemptHistoryPage /> },
      { path: '/attempts/:attemptId', element: <AttemptDetailPage /> },
      { path: '/review', element: <ReviewQueuePage /> },
      { path: '/review/cards/:cardId', element: <ReviewCardPage /> },
      { path: '/dashboard/stats', element: <StatsPage /> },
      { path: '/settings', element: <SettingsPage /> },
    ],
  },
  { path: '*', element: <NotFoundPage /> },
]);
```

---

## 2. 핵심 화면 ASCII 와이어프레임 (5개)

각 화면은 `<AppShell>` 안에 렌더된다. `<AppShell>` 은 좌측 `<Sidebar>`(접이식), 상단 `<Topbar>`(검색·`<BudgetBadge>`·프로필), 본문 `<Outlet/>` 으로 구성.

### 2.1 `/problems/:id` — 문제 풀이 화면 (S1, 가장 복잡)

```
+============================================================================+
| AppShell · Topbar [ 🔍 검색 ]                  [ AI: $1.42 / $5 🟢 ] [ 👤 ]|
+----+-----------------------------------------------------------------------+
| 📚 |  ← /problems   [DP] [Hard]  "0-1 배낭 응용"          [⌨ 단축키]      |
| ⏱  |  태그: dp, knapsack  · 시간 5s · 메모리 256MB                          |
| 📊 +--------------------------------+--------------------------------------+
| ⚙  |  ## 문제                       | [Python ▼]  [▶ Run]   [↑ Submit ⌘⏎]|
|    |                                |                                      |
|    |  배낭에 N개의 물건을…           | +----------------------------------+ |
|    |                                | |   Monaco Editor                  | |
|    |  ### 입력 형식                  | |   ┌────────────────────────────┐ | |
|    |  첫 줄: N M …                  | |   │ def solve():               │ | |
|    |                                | |   │   N, M = …                 │ | |
|    |  ### 출력 형식                  | |   │                            │ | |
|    |  최대 가치                      | |   └────────────────────────────┘ | |
|    |                                | | (line 12, col 4)  Python · 4타브  | |
|    |  ### 예제                       | +----------------------------------+ |
|    |  입력: 4 7 \n …                |                                      |
|    |  출력: 13                       | ┌─ 채점 결과 (aria-live=polite) ──┐ |
|    |  [예제 1] [예제 2]              | │ ⏳ JUDGING…  ●●○  3.2s 경과     │ |
|    |                                | │ 또는                             │ |
|    |  ### 히든 케이스                 | │ ✅ ACCEPTED   8/8 케이스         │ |
|    |  🔒 5건 · 가중치 5              | │ 런타임 142ms / 메모리 38MB       │ |
|    |                                | │ ┌─ 케이스별 ───────────────────┐ │ |
|    |  ─────────────────              | │ │ #1 ✅ AC  12ms  / 18MB       │ │ |
|    |  💡 AI 힌트   🔍 AI 리뷰         | │ │ #2 ✅ AC  10ms  / 18MB       │ │ |
|    |  (남은 예산: $3.58, 🟢)         | │ │ #3 🔒 AC  140ms / 38MB       │ │ |
|    |  ┌────────────────────────────┐ | │ │    히든 케이스 (내용 비공개)  │ │ |
|    |  │ HintPanel:                 │ | │ │ #4 🔒 AC  …                  │ │ |
|    |  │   1단계: "이 문제는 0-1    │ | │ └─────────────────────────────┘ │ |
|    |  │   배낭 DP로 접근 가능"      │ | │ [💡 AI 리뷰 요청] (정답일 때만) │ |
|    |  │   [2단계 받기]              │ | └─────────────────────────────────┘ |
|    |  └────────────────────────────┘ |                                      |
|    |  ┌────────────────────────────┐ | ┌─ AI 리뷰 (성공 시) ──────────────┐ |
|    |  │ ReviewPanel:               │ | │ 시간: O(NM)  공간: O(M)          │ |
|    |  │   복잡도: O(NM)/O(M)        │ | │ 개선 포인트:                     │ |
|    |  │   개선 ×3                   │ | │  · 1차원 DP로 메모리 절감 가능  │ |
|    |  │   변형 문제 ×3              │ | │  · …                             │ |
|    |  └────────────────────────────┘ | │ 변형 문제 ×3 [클릭→해당 문제로] │ |
|    |                                | └─────────────────────────────────┘ |
+----+--------------------------------+--------------------------------------+
| Footer:  단축키:  ⌘⏎ 제출   g+p 목록   g+r 복습   g+d 대시보드            |
+============================================================================+
```

핵심 컴포넌트 배치:
- 좌측: `<ProblemHeader/>` + `<ProblemDescription/>` + `<HintPanel/>` (P1) + `<ReviewPanel/>` (정답 시 활성)
- 우측: `<LanguageSelect/>` + `<RunButton/>` (V2, 컴파일 검증만 — 본 MVP에서는 disabled placeholder) + `<SubmitButton/>` + `<CodeEditor/>` + `<JudgeResultPanel/>` (= `<AsyncJobProgress/>` + `<JudgeCaseList/>`) + AI 트리거
- `aria-live="polite"`: `<JudgeResultPanel/>` 의 verdict 텍스트만. 케이스 디테일은 aria-hidden 후 펼침 시 노출.

**상태 결합:**
- `useProblem(problemId)` → ProblemDetail (publicTestCases + hiddenTestSummary).
- `useSubmitAttempt()` → mutation, 성공 시 `{ jobId, attemptId }` 받고 `useJobPolling(jobId)` 시작.
- `useJobPolling` 의 `data.result` (AttemptSummary) 가 `verdict=ACCEPTED` 면 AI 리뷰 버튼 enable.
- AI 패널: `useRequestAiReview(attemptId)` mutation → jobId → `useJobPolling(jobId)` → result.review 렌더.

### 2.2 `/review/cards/:cardId` — 복습 카드 화면 (S2)

```
+============================================================================+
| AppShell · Topbar [ 🔍 ]                       [ AI: $1.42 / $5 🟢 ] [ 👤 ]|
+----+-----------------------------------------------------------------------+
|    |  ← /review        복습 카드 3/12          ⏱ 카드 시작: 19:04         |
|    |                                                                       |
|    |  [DP] [Medium]  "최장 증가 부분수열"                                  |
|    |  현재 상태: REVIEW · 안정성 4.2  · 연체 0일                            |
|    |                                                                       |
|    |  ─── 원본 문제 ────────────────────────────────────────────────────── |
|    |  N개의 수가 주어졌을 때 …                                              |
|    |  ### 입력 형식                                                         |
|    |  ### 출력 형식                                                         |
|    |  ### 예제                                                              |
|    |  🔒 이전 정답 코드는 숨김 처리되어 있습니다 (복습 정책)                |
|    |                                                                       |
|    |  ─── 다시 풀기 (선택) ────────────────────────────────────────────── |
|    |  [Python ▼]                                              [↑ 제출 ⌘⏎] |
|    |  +-----------------------------------------------------------------+ |
|    |  |    Monaco Editor (빈 상태)                                      | |
|    |  |                                                                 | |
|    |  +-----------------------------------------------------------------+ |
|    |  채점 결과: ⏳ → ✅ AC 8/8  (위와 동일 패턴)                            |
|    |                                                                       |
|    |  ─── 평가 (채점 후 또는 즉시) ─────────────────────────────────────── |
|    |  "얼마나 잘 기억나셨나요?"                                             |
|    |   ┌──────┐  ┌──────┐  ┌──────┐  ┌──────┐                              |
|    |   │ Again│  │ Hard │  │ Good │  │ Easy │   ← 키보드 1/2/3/4           |
|    |   │  (1) │  │  (2) │  │  (3) │  │  (4) │                              |
|    |   └──────┘  └──────┘  └──────┘  └──────┘                              |
|    |    다음 간격 미리보기: <1m / 1d / 4d / 12d   (FSRS 시뮬레이션)         |
|    |                                                                       |
|    |  [건너뛰기]                                          [다음 카드 →]     |
+----+-----------------------------------------------------------------------+
```

핵심 동작:
- 진입 시 `useReviewCard(cardId)` 가 `ReviewCardDetail` 로드, `problem` 동봉. `lastCorrectCode` 는 응답에 없음(서버 정책).
- "다시 풀기" 영역은 접힘 토글 가능. 제출 시 `useSubmitAttempt({ problemId, reviewCardId })` 호출.
- 평가 버튼은 채점 결과 도착 전에도 활성화(다시 풀기 없이 평가만 가능). 단, AC 결과 도착 시 자동으로 `Good` 포커스 이동.
- `useRateCard(cardId)` mutation → `ReviewRateResult` 받음 → Toast "다음 복습: 4일 후" → `useReviewQueue` invalidate → 큐에 다음 카드 있으면 자동 라우팅 `/review/cards/:nextCardId`, 없으면 `/review?done=1`.
- Optimistic UI: 평가 즉시 큐에서 현재 카드 제거하고 다음 카드 라우팅 → 서버 응답 도착 시 차이 보정.

### 2.3 `/problems/generate` — AI 문제 생성 (S3)

```
+============================================================================+
| AppShell · Topbar [ 🔍 ]                       [ AI: $1.42 / $5 🟢 ] [ 👤 ]|
+----+-----------------------------------------------------------------------+
|    |  ← /problems       AI 새 문제 생성                                    |
|    |                                                                       |
|    |  ┌─ 요청 폼 ────────────────────────────────────────────────────────┐|
|    |  │ 알고리즘 태그 (1개 이상)                                          ││
|    |  │ ┌─────────────────────────────────────────────────────────────┐  ││
|    |  │ │ [×] dp   [×] knapsack       [+ 태그 추가 ▼]                 │  ││
|    |  │ └─────────────────────────────────────────────────────────────┘  ││
|    |  │                                                                  ││
|    |  │ 난이도          (•) Easy   ( ) Medium   ( ) Hard                 ││
|    |  │ 선호 언어 (선택) [Python ▼]                                       ││
|    |  │                                                                  ││
|    |  │ 중복 회피 제목 (자동 채워짐 — 동일 태그 최근 10개)                ││
|    |  │ ┌─────────────────────────────────────────────────────────────┐  ││
|    |  │ │ "0-1 배낭 응용", "동전 교환" …                              │  ││
|    |  │ └─────────────────────────────────────────────────────────────┘  ││
|    |  │                                                                  ││
|    |  │ 예상 비용: ~ $0.04   [생성하기 (✨)]   ← 예산 부족 시 disabled  ││
|    |  └──────────────────────────────────────────────────────────────────┘│
|    |                                                                       |
|    |  ── 진행 상태 (생성 중일 때) ──────────────────────────────────────── |
|    |  ⏳ 생성 중…   상태: RUNNING   경과: 7초 (예상 ~15초)                  |
|    |  [●●●●●●○○○○]  60%  · 다음 폴링: 5s 후                                |
|    |  [취소] (잡 취소는 V2 — 현재는 화면 이탈만 가능)                       |
|    |                                                                       |
|    |  ── Preview (성공 시) ───────────────────────────────────────────── |
|    |  ┌────────────────────────────────────────────────────────────────┐ |
|    |  │ 제목: 분할 정복 배낭 문제                                       │ |
|    |  │ 난이도: MEDIUM · 추천 태그: [dp][divide-conquer]                │ |
|    |  │ 본문 (Markdown 렌더) …                                          │ |
|    |  │ 예제 입력/출력 ×3                                                │ |
|    |  │ 🔒 히든 케이스 5개 · 가중치 5                                    │ |
|    |  │ 제약: …    예상 복잡도: O(NM)                                    │ |
|    |  └────────────────────────────────────────────────────────────────┘ |
|    |                                                                       |
|    |  [수정 후 등록] (수동 폼 prefill로 이동)   [내 문제집에 추가 ✓]       |
|    |  └→ POST /problems(source=AI_GENERATED, aiInteractionId)               |
+----+-----------------------------------------------------------------------+
```

핵심 동작:
- `useGenerateProblem()` mutation → `{ jobId }` → `useJobPolling(jobId)`. 결과 `result.preview` 가 `AiGenerateResultPreview`.
- `[내 문제집에 추가]` → `useCreateProblem({ source: 'AI_GENERATED', aiInteractionId, ...preview })` → 201 → `/problems/:newId` 이동.
- `[수정 후 등록]` → preview 를 form state로 prefill → `/problems/new?from=ai&aiInteractionId=...` 이동.
- 예산 부족(`available=false`) 또는 402 응답 시 버튼 disabled + 툴팁 "오늘 예산 초과 (00:00 KST 초기화)".

### 2.4 `/problems` — 문제 목록 (S1 진입)

```
+============================================================================+
| AppShell · Topbar [ 🔍 제목 검색 ]              [ AI: $1.42 / $5 ] [ 👤 ]  |
+----+-----------------------------------------------------------------------+
|    |  문제 목록                                          [+ 수동 등록] [✨ AI 생성]
|    |                                                                       |
|    |  ┌─ 필터 ─────────────────────────────────────────────────────────┐ |
|    |  │ 난이도: [ ] Easy [ ] Medium [ ] Hard                            │ |
|    |  │ 태그: [+ 태그] [×dp] [×graph]                                    │ |
|    |  │ source: ( ) ALL  ( ) MANUAL  ( ) AI_GENERATED  ( ) IMPORTED     │ |
|    |  │ 내 상태: ( ) ALL  ( ) 미풀이  ( ) 풀이 중  ( ) AC 있음 [ ] 카드有│ |
|    |  │                                            [필터 초기화]        │ |
|    |  └─────────────────────────────────────────────────────────────────┘ |
|    |                                                                       |
|    |  ┌────────────────────────────────────────────────────────────────┐ |
|    |  │ 제목                          난이도   태그       내 상태  카드  │ |
|    |  ├────────────────────────────────────────────────────────────────┤ |
|    |  │ 0-1 배낭 응용                 Medium  dp,knaps. ✅ AC      🔁  │ |
|    |  │ 그래프 위상정렬                Hard    graph     ❌ WA      ─   │ |
|    |  │ 최장 증가 부분수열             Medium  dp        ✅ AC      🔁  │ |
|    |  │ ... (페이지 사이즈 20)                                          │ |
|    |  └────────────────────────────────────────────────────────────────┘ |
|    |                                                                       |
|    |  ◀ 이전   페이지 1 / 4    다음 ▶            [페이지당: 20 ▼]          |
+----+-----------------------------------------------------------------------+
```

- 필터·검색은 모두 URL search param 으로 직렬화 (`?difficulty=MEDIUM&tag=dp&q=배낭&page=0&size=20`) → 새로고침/공유 안정성.
- `useProblemList(query)` 가 키 `['problems', query]` 로 캐싱.
- 행 클릭 → `/problems/:id`. `🔁` 아이콘은 `hasReviewCard` 표시.

### 2.5 `/` — 데일리 대시보드 (S7)

```
+============================================================================+
| AppShell · Topbar [ 🔍 ]                       [ AI: $1.42 / $5 🟢 ] [ 👤 ]|
+----+-----------------------------------------------------------------------+
|    |  안녕하세요, 박지훈 님       오늘은 2026-05-20 (수)                    |
|    |                                                                       |
|    |  ┌─ 오늘의 복습 큐 ─────┐ ┌─ 어제 미해결 ─────────┐ ┌─ 추천 신규 ──┐  |
|    |  │  📚 12장 대기 중      │ │  ❗ 2문제                │ │ ✨ DP 3선   │  |
|    |  │                       │ │                          │ │              │  |
|    |  │  · LIS (DP)          │ │  · 그래프 위상정렬       │ │ · "동전 교환"│  |
|    |  │  · 누적합 부분수열   │ │  · 누적합 응용           │ │   약점 태그   │  |
|    |  │  · ... +9            │ │                          │ │              │  |
|    |  │                       │ │  [어제 풀기 →]           │ │ [더보기 →]  │  |
|    |  │  [▶ 복습 시작]        │ │                          │ │              │  |
|    |  └───────────────────────┘ └──────────────────────────┘ └─────────────┘  |
|    |                                                                       |
|    |  ┌─ 오늘 진척률 ────────────────────────────────────────────────────┐ |
|    |  │ 풀이 1/3   복습 3/12   연속 학습: 🔥 8일                          │ |
|    |  │ [████░░░░░░░░░░] 25% (목표 시간 90분 중 22분 경과)                 │ |
|    |  └──────────────────────────────────────────────────────────────────┘ |
|    |                                                                       |
|    |  ┌─ AI 예산 ────────────────────────┐ ┌─ 약점 태그 Top 3 (P1) ─────┐ |
|    |  │ 오늘 $1.42 / $5   🟢 28% 사용     │ │ #1 dp        45% AC        │ |
|    |  │ [████░░░░░░]                       │ │ #2 graph     52% AC        │ |
|    |  │ 00:00 KST 자정 초기화              │ │ #3 string    61% AC        │ |
|    |  │ 한도 80% 도달 시 노란색, 100% 빨강 │ │ [상세 보기 →]              │ |
|    |  └────────────────────────────────────┘ └────────────────────────────┘ |
+----+-----------------------------------------------------------------------+
```

- 단일 호출: `useDashboardToday()` → `GET /dashboard/today`.
- 약점 태그 위젯은 `useDashboardStats({rangeDays:30})` 로 별도 호출. MVP에서는 미니 표시만, 상세는 `/dashboard/stats` (P1).
- "0클릭 결정": `[▶ 복습 시작]` 이 최우선 시각/포커스. 페이지 진입 시 첫 포커스가 이 버튼에 들어감(`autoFocus`).

---

## 3. 컴포넌트 계층

기능별(features) + 공통 UI(components) 분리. 디렉토리 트리 (Arch §2.2 와 1:1).

```
src/
├── main.tsx                       # React 진입점, QueryClientProvider, RouterProvider, ErrorBoundary
├── routes.tsx                     # React Router 정의
│
├── pages/                         # 라우트 단위, lazy-loaded. 각 페이지는 features의 컴포넌트만 조립.
│   ├── LoginPage.tsx
│   ├── DashboardPage.tsx
│   ├── ProblemListPage.tsx
│   ├── ProblemDetailPage.tsx
│   ├── ProblemCreatePage.tsx
│   ├── ProblemGeneratePage.tsx
│   ├── AttemptDetailPage.tsx
│   ├── AttemptHistoryPage.tsx
│   ├── ReviewQueuePage.tsx
│   ├── ReviewCardPage.tsx
│   ├── StatsPage.tsx
│   ├── SettingsPage.tsx
│   └── NotFoundPage.tsx
│
├── features/                      # 도메인별 (API 태그와 1:1)
│   ├── auth/
│   │   ├── api.ts                          # login, refresh, logout, getMe
│   │   ├── hooks/
│   │   │   ├── useLogin.ts                 # mutation, 성공 시 authStore.setUser
│   │   │   ├── useMe.ts                    # useQuery(['me'])
│   │   │   └── useLogout.ts
│   │   └── components/
│   │       ├── LoginForm.tsx
│   │       └── RequireAuth.tsx             # ProtectedRoute
│   │
│   ├── problem/
│   │   ├── api.ts                          # listProblems, getProblem, createProblem, updateProblem, deleteProblem, aiGenerateProblem
│   │   ├── hooks/
│   │   │   ├── useProblemList.ts           # useQuery(['problems', query])
│   │   │   ├── useProblem.ts               # useQuery(['problems', id])
│   │   │   ├── useCreateProblem.ts
│   │   │   ├── useUpdateProblem.ts
│   │   │   ├── useDeleteProblem.ts
│   │   │   └── useGenerateProblem.ts       # mutation → jobId → useJobPolling
│   │   └── components/
│   │       ├── ProblemHeader.tsx           # 제목, 태그, 난이도, 시간/메모리
│   │       ├── ProblemDescription.tsx      # Markdown 렌더 (react-markdown + rehype-sanitize)
│   │       ├── ProblemFilters.tsx          # URL 쿼리 동기 필터 UI
│   │       ├── ProblemList.tsx             # 테이블/카드 목록
│   │       ├── ProblemCreateForm.tsx       # 폼 (수동 + AI prefill)
│   │       ├── TestCaseEditor.tsx          # 테스트케이스 N건 입력 (hidden 토글)
│   │       ├── PublicTestCaseList.tsx      # 문제 화면의 예제 케이스 목록
│   │       ├── HiddenTestSummaryBadge.tsx  # "🔒 5건 · 가중치 5"
│   │       ├── GenerateForm.tsx            # AI 생성 입력 폼
│   │       └── GeneratedPreview.tsx        # preview 표시 + 등록 버튼
│   │
│   ├── attempt/
│   │   ├── api.ts                          # submitAttempt, listAttempts, getAttempt, requestAiReview, requestAiHint
│   │   ├── hooks/
│   │   │   ├── useSubmitAttempt.ts         # mutation → { jobId, attemptId } → useJobPolling
│   │   │   ├── useAttempt.ts
│   │   │   ├── useAttemptHistory.ts
│   │   │   ├── useRequestAiReview.ts
│   │   │   └── useRequestAiHint.ts
│   │   └── components/
│   │       ├── CodeEditor.tsx              # ★★ Monaco 격리 단일 컴포넌트 (DR-007 + 스킬 규칙)
│   │       ├── LanguageSelect.tsx          # python/java/javascript
│   │       ├── SubmitButton.tsx            # Ctrl+Enter 단축키 바인딩 (스코프 한정)
│   │       ├── JudgeResultPanel.tsx        # AsyncJobProgress + verdict + JudgeCaseList
│   │       ├── JudgeCaseList.tsx           # 케이스별 결과, hidden 마스킹
│   │       └── HintPanel.tsx               # 1/2/3단계 누적 표시
│   │
│   ├── ai/
│   │   ├── api.ts                          # getAiBudget
│   │   ├── hooks/
│   │   │   ├── useAiBudget.ts              # useQuery(['ai','budget'], staleTime: 10s)
│   │   │   └── useBudgetGuard.ts           # available + 경고 레벨 계산
│   │   └── components/
│   │       ├── BudgetBadge.tsx             # 토픽바 표시, 색상: 녹/황/적
│   │       ├── BudgetBanner.tsx            # 한도 도달 시 대시보드 상단 배너
│   │       ├── AiReviewPanel.tsx           # AiReviewResult 렌더
│   │       └── AiActionButton.tsx          # AI 트리거 공용 (disabled+tooltip 처리)
│   │
│   ├── review/
│   │   ├── api.ts                          # getReviewQueue, getReviewCard, rateReviewCard
│   │   ├── hooks/
│   │   │   ├── useReviewQueue.ts           # useQuery(['review','queue'], staleTime: 0)
│   │   │   ├── useReviewCard.ts
│   │   │   └── useRateCard.ts              # mutation, optimistic update
│   │   └── components/
│   │       ├── ReviewQueueList.tsx
│   │       ├── ReviewCardView.tsx          # 원본 문제 + 다시 풀기 영역
│   │       ├── RatingButtons.tsx           # Again/Hard/Good/Easy + 1/2/3/4 키 바인딩
│   │       └── NextIntervalPreview.tsx     # FSRS 다음 간격 미리보기 (서버 응답으로 확정)
│   │
│   ├── dashboard/
│   │   ├── api.ts                          # getDashboardToday, getDashboardStats
│   │   ├── hooks/
│   │   │   ├── useDashboardToday.ts        # useQuery(['dashboard','today'], staleTime: 30s)
│   │   │   └── useDashboardStats.ts        # useQuery(['dashboard','stats', rangeDays])
│   │   └── components/
│   │       ├── TodayQueueWidget.tsx
│   │       ├── UnsolvedYesterdayWidget.tsx
│   │       ├── RecommendedNewWidget.tsx
│   │       ├── ProgressWidget.tsx
│   │       ├── BudgetWidget.tsx            # 대시보드 전용 (BudgetBadge보다 큰 형태)
│   │       └── WeakTagsWidget.tsx          # P1, MVP에서는 mini view
│   │
│   ├── tag/
│   │   ├── api.ts                          # listTags, createTag
│   │   ├── hooks/
│   │   │   └── useTags.ts                  # useQuery(['tags'], staleTime: 5min)
│   │   └── components/
│   │       ├── TagSelect.tsx               # 멀티 선택 (shadcn Combobox)
│   │       └── TagChip.tsx
│   │
│   └── job/
│       ├── api.ts                          # getJob
│       └── hooks/
│           └── useJobPolling.ts            # ★ 공통 잡 폴링 훅 (1s→2s→5s, 타임아웃 60s)
│
├── components/                    # 공통 UI (도메인 무관)
│   ├── ui/                                 # shadcn/ui 자동 생성: Button, Dialog, Input, Select, Tooltip, Toast, Tabs, Card, Badge, Combobox, Skeleton, Switch
│   ├── layout/
│   │   ├── AppShell.tsx                    # Sidebar + Topbar + Outlet
│   │   ├── Sidebar.tsx
│   │   └── Topbar.tsx
│   ├── feedback/
│   │   ├── ErrorBoundary.tsx               # React Error Boundary, sentry 전송
│   │   ├── EmptyState.tsx
│   │   ├── EnvelopeError.tsx               # { success:false } 에러 표준 표시
│   │   ├── ToastProvider.tsx               # shadcn Toast 래퍼
│   │   └── AsyncJobProgress.tsx            # 잡 상태 시각화 (PENDING/RUNNING/SUCCEEDED/FAILED 공용)
│   ├── markdown/
│   │   └── MarkdownView.tsx                # react-markdown + rehype-sanitize + KaTeX(선택)
│   └── shortcuts/
│       ├── ShortcutProvider.tsx            # 글로벌 단축키 라우터 (g+p, g+r, g+d 시퀀스)
│       └── ShortcutHelpDialog.tsx          # "⌨ 단축키" 트리거 시 표시
│
├── lib/                           # 도메인 무관 유틸
│   ├── apiClient.ts                        # axios 인스턴스, withCredentials, 401 인터셉터(→ refresh 1회 시도 → 실패 시 /login)
│   ├── envelopeAdapter.ts                  # { success, data, error } → data 또는 throw EnvelopeError
│   ├── queryClient.ts                      # TanStack QueryClient 설정 (defaults, error handler)
│   ├── jobPolling.ts                       # useJobPolling 내부 backoff 계산 함수 + 상수
│   ├── format.ts                           # 시간/메모리/통화/날짜 포매터
│   ├── env.ts                              # import.meta.env 타입화
│   └── monacoLoader.ts                     # Monaco 워커 경로 설정 (Vite + monaco-editor-webpack-plugin 대체)
│
├── stores/                        # Zustand
│   ├── authStore.ts                        # { user, isAuthenticated }, persist (sessionStorage)
│   ├── budgetStore.ts                      # 캐시된 마지막 budget, derived disabled 플래그
│   └── uiStore.ts                          # 사이드바 접힘 상태, 테마(라이트/다크)
│
├── styles/
│   ├── globals.css                         # Tailwind layer, base/components/utilities
│   └── monaco.css                          # Monaco 스크롤바·폰트 사이즈 오버라이드
│
└── types/
    ├── api.ts                              # openapi-typescript 생성물 (CI에서 자동 생성)
    └── domain.ts                           # 프론트 한정 도메인 타입(필요 시)
```

**Monaco 격리 규칙 (강제):**
- `monaco-editor` 또는 `@monaco-editor/react` 의 import 는 **오직 `features/attempt/components/CodeEditor.tsx`** 안에서만 허용.
- ESLint `no-restricted-imports` 규칙으로 다른 파일에서는 컴파일 시 차단:
  ```json
  {
    "rules": {
      "no-restricted-imports": ["error", {
        "paths": [
          { "name": "monaco-editor", "message": "CodeEditor.tsx 만 monaco-editor를 직접 import 합니다." },
          { "name": "@monaco-editor/react", "message": "CodeEditor.tsx 만 @monaco-editor/react를 직접 import 합니다." }
        ]
      }]
    }
  }
  ```
- `CodeEditor.tsx` 의 공개 props: `{ value, onChange, language, readOnly?, height?, onMount?, ariaLabel? }`. 외부에서는 ref 노출 없이 props만 사용.
- 옵션 토글(워드랩, 폰트 사이즈)은 내부 상태 + `localStorage` 저장. 외부 강제 오버라이드는 받지 않음.

---

## 4. 상태 관리 전략

DR-007 준수: 서버 상태는 TanStack Query, 클라이언트 전역 최소 Zustand, 나머지는 컴포넌트 로컬/URL.

### 4.1 상태 분류표

| 상태 | 도구 | 예시 | 비고 |
|------|------|------|------|
| 서버 데이터 (동기) | TanStack Query | 문제 목록·상세, 풀이 목록·상세, 복습 큐, 카드 상세, 대시보드 today/stats, 태그, 사용자(`/me`) | 모든 서버 데이터의 단일 캐시 |
| 비동기 잡 폴링 | TanStack Query + `useJobPolling` | `GET /jobs/{jobId}` | `refetchInterval` 동적 계산으로 백오프 |
| 인증 상태 | Zustand `authStore`, persist=sessionStorage | `{ user, isAuthenticated }` | 토큰 자체는 HttpOnly 쿠키, store에는 user 메타만 |
| 예산 캐시(파생) | Zustand `budgetStore` + `useAiBudget` 동기화 | `{ available, percent, remainingCents, resetAt }` | TanStack Query가 truth source, Zustand는 즉시 조회용 미러 |
| 폼 입력 | `useState`/`react-hook-form` | 로그인 폼, 문제 등록, AI 생성 폼 | RHF + zod 스키마 검증 |
| URL 상태 | `useSearchParams` | 문제 목록 필터, 페이지, 정렬, 탭 | 새로고침/공유 안정성 |
| UI 토글 | `useState` | 모달, 드롭다운 | shadcn/ui 컴포넌트가 자체 보유 |
| 사이드바/테마 | Zustand `uiStore`, persist=localStorage | `{ sidebarCollapsed, theme }` | |

### 4.2 TanStack Query 키 규약

평탄 배열, 도메인 prefix, query 객체 마지막 — `Array.prototype.toString` 기반 캐시 키 안정성을 위해 객체는 한 칸에 통째로.

```typescript
// 사용자
['me']
// 문제
['problems', { difficulty, tag, source, q, page, size, sort }]
['problems', problemId]
// 풀이
['attempts', { problemId, status, page, size }]
['attempts', attemptId]
// 복습
['review', 'queue']
['review', 'card', cardId]
// 대시보드
['dashboard', 'today']
['dashboard', 'stats', { rangeDays }]
// 태그
['tags']
// AI
['ai', 'budget']
// 잡
['jobs', jobId]
```

### 4.3 캐싱 정책

| 키 | staleTime | gcTime | refetchOnWindowFocus | 비고 |
|----|----------|--------|----------------------|------|
| `['me']` | 5분 | 30분 | true | 401 시 invalidate + 로그인 이동 |
| `['problems', query]` | 30초 | 5분 | true | |
| `['problems', id]` | 5분 | 30분 | false | 수정/삭제 후 명시적 invalidate |
| `['attempts', query]` | 0 | 5분 | true | 제출 후 invalidate |
| `['attempts', id]` | 0 | 30분 | false | 잡 완료 시 invalidate |
| `['review','queue']` | **0** | 5분 | true | 평가 직후 무조건 refetch |
| `['review','card', id]` | 5분 | 10분 | false | |
| `['dashboard','today']` | 30초 | 5분 | true | 풀이/평가 완료 시 invalidate |
| `['dashboard','stats', r]` | 5분 | 30분 | true | |
| `['tags']` | 5분 | 30분 | false | |
| `['ai','budget']` | 10초 | 5분 | true | AI 잡 완료 직후 invalidate (사용량 즉시 반영) |
| `['jobs', id]` | 0 | 1분 | false | `refetchInterval` 동적 |

`retry` 전역 기본:
- 4xx: 재시도 안 함 (401/403/404/422 등 즉시 표면화)
- 5xx + 네트워크 오류: 최대 2회, 지수 백오프

### 4.4 잡 폴링 훅 (`useJobPolling`) — 핵심 패턴

```typescript
// lib/jobPolling.ts
export const POLL_INTERVALS_MS = [1000, 2000, 5000] as const; // 1s → 2s → 5s
export const POLL_TIMEOUT_MS = 60_000;

export function nextInterval(elapsedMs: number): number {
  if (elapsedMs < 1000) return POLL_INTERVALS_MS[0];
  if (elapsedMs < 5000) return POLL_INTERVALS_MS[1];
  return POLL_INTERVALS_MS[2];
}

// features/job/hooks/useJobPolling.ts
export function useJobPolling(jobId: string | undefined) {
  const startRef = useRef<number | null>(null);
  return useQuery({
    queryKey: ['jobs', jobId],
    enabled: !!jobId,
    queryFn: () => api.jobs.get(jobId!),
    refetchInterval: (query) => {
      const data = query.state.data as JobStatus | undefined;
      if (!data) return POLL_INTERVALS_MS[0];
      if (data.status === 'SUCCEEDED' || data.status === 'FAILED') return false;
      if (startRef.current === null) startRef.current = Date.now();
      const elapsed = Date.now() - startRef.current;
      if (elapsed > POLL_TIMEOUT_MS) return false; // 호출자가 isTimeout 판단
      return nextInterval(elapsed);
    },
    refetchIntervalInBackground: false,
    gcTime: 60_000,
  });
}
```

호출자 측 표준 패턴 (예: `useSubmitAttempt`):

```typescript
export function useSubmitAttempt() {
  const queryClient = useQueryClient();
  const [jobId, setJobId] = useState<string | undefined>();
  const submit = useMutation({
    mutationFn: api.attempts.submit,
    onSuccess: (data) => setJobId(data.jobId),
  });
  const job = useJobPolling(jobId);
  useEffect(() => {
    if (job.data?.status === 'SUCCEEDED') {
      queryClient.invalidateQueries({ queryKey: ['attempts'] });
      queryClient.invalidateQueries({ queryKey: ['dashboard','today'] });
      queryClient.invalidateQueries({ queryKey: ['ai','budget'] });
    }
  }, [job.data?.status]);
  return { submit, job, jobId, reset: () => setJobId(undefined) };
}
```

### 4.5 Zustand 상세

```typescript
// stores/authStore.ts
type AuthState = {
  user: UserProfile | null;
  isAuthenticated: boolean;
  setUser: (u: UserProfile | null) => void;
  clear: () => void;
};
export const useAuthStore = create<AuthState>()(
  persist(
    (set) => ({
      user: null,
      isAuthenticated: false,
      setUser: (user) => set({ user, isAuthenticated: !!user }),
      clear: () => set({ user: null, isAuthenticated: false }),
    }),
    { name: 'algostudy.auth', storage: createJSONStorage(() => sessionStorage) }
  )
);

// stores/budgetStore.ts — TanStack Query useAiBudget의 미러 (즉시 disabled 판단용)
type BudgetState = {
  budget: AiBudget | null;
  setBudget: (b: AiBudget) => void;
  // 파생
  isAvailable: () => boolean;
  level: () => 'green' | 'yellow' | 'red';
};
export const useBudgetStore = create<BudgetState>((set, get) => ({
  budget: null,
  setBudget: (budget) => set({ budget }),
  isAvailable: () => get().budget?.available ?? true, // 미수신 시 낙관적 true
  level: () => {
    const p = get().budget?.percentUsed ?? 0;
    if (p >= 100) return 'red';
    if (p >= 80) return 'yellow';
    return 'green';
  },
}));
```

`useAiBudget()` 의 `onSuccess` 에서 `budgetStore.setBudget` 호출하여 동기화. AI 트리거 컴포넌트는 `useBudgetStore` 의 셀렉터만 구독하여 리렌더 최소화.

### 4.6 에러 처리 흐름

- `apiClient` 응답 인터셉터:
  - `2xx` & `success:true` → `data` 언래핑.
  - `2xx` & `success:false` → `throw new EnvelopeError(error)`.
  - `401`: refresh 1회 시도 → 실패 시 authStore.clear + `/login?next=...` 이동.
  - `402` (`LLM_BUDGET_EXCEEDED`): `budgetStore` 강제로 `available=false` 설정 + Toast.
  - `429`: `Retry-After` 헤더 읽어 Toast + 자동 재시도 안 함.
  - `5xx`/네트워크: TanStack Query 재시도 정책에 위임.
- 글로벌 `<ErrorBoundary>` 가 렌더 오류 캐치 → 폴백 UI + Sentry 전송.
- 잡 응답의 `error.code` 매핑: `AI_TIMEOUT`/`AI_RATE_LIMIT`/`AI_PROVIDER_ERROR` → 재시도 버튼 노출, `AI_BUDGET_EXCEEDED` → BudgetBanner 노출 + 재시도 안 함, `SANDBOX_UNAVAILABLE`/`SANDBOX_TIMEOUT` → "채점 시스템 일시 오류" + 재시도 버튼.

---

## 5. 핵심 UX 흐름 (3개)

### 5.1 흐름 A — 풀이 제출 → 채점 결과 (S1, P0)

**전제:** `/problems/:id` 에 진입, 코드 작성 완료.

```
[사용자]
  ⌨ Ctrl+Enter (또는 [Submit] 클릭)
   │
   ▼
[SubmitButton] (단축키 스코프: ProblemDetailPage에만 활성)
  · 코드 길이 0 또는 100k 초과 → toast 후 중단
  · 언어 미선택 → 기본값 python
   │
   ▼
[useSubmitAttempt.submit.mutate({ problemId, language, code })]
   │ POST /attempts
   ▼
[API] 202 { jobId, attemptId, statusUrl }
   │
   ▼
[setJobId(jobId)] → useJobPolling(jobId) 활성
   │
   ▼ (1s 후 GET /jobs/{jobId})
[API] { status: 'PENDING' or 'RUNNING' }
   │
   ▼ (2s 후 재폴링)
[API] { status: 'RUNNING' }
   │
   ▼ (5s 후, 5s 후, ... 최대 60s)
[API] { status: 'SUCCEEDED', result: AttemptSummary { verdict, passedCases, ... } }
   │
   ├─ verdict=ACCEPTED
   │    · <JudgeResultPanel/> 가 ✅ AC 8/8 렌더 (aria-live="polite")
   │    · <AiActionButton "AI 리뷰 요청"/> enable
   │    · Toast: "🎉 정답! 복습 카드가 생성됐어요" (백엔드가 첫 정답 시 카드 INSERT — Arch §5.1 트랜잭션)
   │    · invalidate: ['attempts'], ['dashboard','today'], ['ai','budget'], ['problems', id]
   │
   ├─ verdict=WA/TLE/MLE/RE/CE
   │    · <JudgeCaseList/> 가 실패 케이스 stdin/expected/actual 표시
   │    · hidden=true 케이스는 "히든 케이스 (내용 비공개)" 마스킹
   │    · invalidate: ['attempts']
   │
   └─ status=FAILED with error.code=SANDBOX_*
        · <JudgeResultPanel/> 가 에러 메시지 + [재시도] 버튼 노출
        · 재시도 = 동일 submit 재호출 (jobId 새로 발급)

[타임아웃 (60초 경과, status 미완료)]
   · <JudgeResultPanel/> 가 "응답이 지연되고 있어요" + [상태 다시 확인] (수동 1회 fetch) + [재제출]
```

**키보드/포커스:**
- 제출 직후 포커스는 `<JudgeResultPanel/>` 의 verdict 텍스트로 이동(스크린리더 안내).
- 결과 도착 후 자동으로 [AI 리뷰 요청] 버튼이 enable되며 포커스 이동은 하지 않음(작업 흐름 방해 방지).

### 5.2 흐름 B — 복습 큐에서 카드 평가 (S2, P0)

**전제:** `/review` 진입, 12장 큐 노출, `[▶ 복습 시작]` 클릭으로 `/review/cards/:firstId` 이동.

```
[useReviewCard(cardId)] → ReviewCardDetail
   · problem, state, dueDate, fsrsDifficulty, stability, lapses, reps
   · lastCorrectCode 없음 (서버 정책)
   │
   ▼
[ReviewCardView] 렌더
   · 원본 문제 본문 표시
   · "다시 풀기" 영역 접힘 (선택 사항)
   │
   ▼ (옵션 A: 다시 풀이)
[사용자] "다시 풀기" 전개 → CodeEditor → Ctrl+Enter
   · useSubmitAttempt({ problemId, language, code, reviewCardId: cardId })
   · 흐름 A와 동일 폴링 → 결과 표시
   · 결과 AC 시 RatingButtons 의 [Good] 에 자동 포커스
   │
   ▼ (옵션 B: 즉시 평가)
[사용자] 키보드 1/2/3/4 또는 RatingButtons 클릭
   │
   ▼
[useRateCard.mutate({ rating, attemptId? })]
   · POST /review/cards/{cardId}/rate
   · Optimistic: queryClient.setQueryData(['review','queue'], (old) => removeCard(old, cardId))
   · Optimistic: 다음 카드 라우팅 즉시 시작 (반응성)
   │
   ▼
[API] 200 ReviewRateResult { newState, newStability, newDifficulty, dueDate, scheduledDays }
   │
   ├─ 성공
   │    · Toast: "다음 복습: 4일 후" (scheduledDays 사람-읽기 변환)
   │    · invalidate: ['review','queue'], ['dashboard','today']
   │    · 큐에 다음 카드 있음 → navigate(`/review/cards/${nextCardId}`)
   │    · 없음 → navigate(`/review?done=1`) → 완료 화면 (오늘의 학습 요약)
   │
   └─ 실패 (404 등)
        · Optimistic rollback (queryClient.invalidateQueries)
        · Toast: "평가 실패. 다시 시도해주세요" + 평가 버튼 재활성
```

**키보드:**
- `1`/`2`/`3`/`4` → Again/Hard/Good/Easy. 같은 키로 평가 + 자동 다음 카드 진행.
- `Space` → "다시 풀기" 토글.
- `Esc` → `/review` 로 이탈.

### 5.3 흐름 C — AI 힌트 (S4 P1 + 예산 체크) — MVP에 가드 구조 포함

> 힌트 자체는 P1 기능이지만, 예산 게이트와 폴링 패턴은 AI 리뷰/생성과 동일하므로 MVP에서 동작하는 가드 구조를 설계한다.

**전제:** `/problems/:id` 풀이 중, `[💡 AI 힌트]` 버튼 노출.

```
[BudgetGuard 체크]
   · useBudgetStore.isAvailable() === false
       → 버튼 disabled + Tooltip: "오늘 AI 예산을 모두 사용했어요 (00:00 KST 초기화)"
       → 클릭해도 동작 없음. 조기 종료.
   · isAvailable() === true
       → 버튼 enabled
   │
   ▼
[사용자 클릭] (현재 단계: useState로 추적, 다음 단계 자동 산정 = max(현재)+1)
   │
   ▼
[useRequestAiHint.mutate({ attemptId|provisional, hintLevel, currentCode })]
   · POST /attempts/{attemptId}/ai-hint
   · 사전 검증: 코드 100k 초과 시 truncate, 0이면 currentCode 생략
   │
   ▼
[API]
   ├─ 202 { jobId, statusUrl } → setJobId, useJobPolling
   ├─ 402 BUDGET_EXCEEDED → budgetStore.available=false 강제, Toast "예산 초과", 종료
   └─ 429 RATE_LIMITED → Toast "잠시 후 다시 (Retry-After: Ns)", 종료
   │
   ▼ (폴링: 1s → 2s → 5s, 타임아웃 60s)
[useJobPolling]
   ├─ status=SUCCEEDED, result: { aiInteractionId, hint: { level, text }, usedHintLevels }
   │    · HintPanel 가 1/2/3 단계 누적 표시 (이전 단계 유지)
   │    · invalidate: ['ai','budget'] (예산 즉시 갱신)
   │    · [다음 단계 받기] 버튼 노출 (level < 3 일 때)
   │    · usedHintLevels는 attempt에 누적되어 FSRS 평가에 자동 반영 (서버)
   │
   ├─ status=FAILED, error.code:
   │    · AI_TIMEOUT → 재시도 버튼
   │    · AI_PROVIDER_ERROR → 재시도 버튼 + "잠시 후" 안내
   │    · AI_BUDGET_EXCEEDED → BudgetBanner 노출 + 가드 강화
   │
   └─ 60s 타임아웃 → "응답 지연" + 수동 [상태 다시 확인] + [재요청]
```

**AI 리뷰/생성도 동일 패턴.** 차이점:
- 리뷰: ACCEPTED 풀이만 트리거 가능(서버 400 ATTEMPT_NOT_ACCEPTED 방어). 결과 = `AiReviewResult`.
- 생성: 진입점이 `/problems/generate`. 결과 = `AiGenerateResultPreview` → 등록 단계 추가.

---

## 6. 디자인 시스템

### 6.1 핵심 결정

- **Tailwind CSS v3.4+** (utility-first). `darkMode: 'class'`.
- **shadcn/ui** — Radix 기반, 접근성 내장. CLI로 필요한 컴포넌트만 추가: `Button, Dialog, Input, Select, Tooltip, Toast, Tabs, Card, Badge, Combobox, Skeleton, Switch, ScrollArea, Sheet, DropdownMenu, Form (RHF integration)`.
- **아이콘:** `lucide-react`. 인터랙티브 아이콘은 항상 `aria-label` 또는 텍스트 동반.
- **폰트:**
  - 본문: `'Pretendard Variable', system-ui, -apple-system, sans-serif` (한국어 가독성 + 시스템 폴백).
  - 코드: `'JetBrains Mono', 'D2Coding', monospace`.
- **테마 색상:** shadcn 기본 토큰 사용 (`primary`, `secondary`, `destructive`, `muted`, `accent`). 라이트/다크 자동.
- **레이아웃:**
  - 최소 너비 1024px (MVP는 데스크탑 우선, 모바일은 V2 — PRD §6).
  - `AppShell` 그리드: `grid-cols-[240px_1fr]` 데스크탑, 사이드바 접힘 시 `[64px_1fr]`.
  - 문제 풀이 화면: `grid-cols-[minmax(380px,1fr)_minmax(560px,1.4fr)]` 으로 좌:우 = 1 : 1.4.

### 6.2 시각 신호 규약

| 의미 | 컴포넌트 | 색상/아이콘 |
|------|---------|-------------|
| 정답 (AC) | Badge | 녹색 + ✅ |
| 오답 (WA/RE) | Badge | 빨강 + ❌ |
| 시간/메모리 초과 (TLE/MLE) | Badge | 주황 + ⏱/💾 |
| 컴파일 에러 (CE) | Badge | 회색 + ⚠ |
| 진행 중 | Spinner + 텍스트 | 파랑 + ⏳ |
| 히든 케이스 | Badge | 회색 + 🔒 |
| 예산 정상 (<80%) | BudgetBadge | 녹색 🟢 |
| 예산 경고 (80~99%) | BudgetBadge | 노랑 🟡 + Banner |
| 예산 초과 (≥100%) | BudgetBadge | 빨강 🔴 + Banner + 모든 AI 버튼 disabled |
| FSRS 평가 | RatingButtons | Again=빨강, Hard=주황, Good=녹색, Easy=파랑 |

### 6.3 폼/검증

- `react-hook-form` + `zod` 스키마 검증. OpenAPI 의 `required`/`min/max` 를 zod 스키마로 미러링.
- Toast: shadcn Toast. 성공=중앙 하단 4초, 오류=중앙 하단 6초 + 액션 버튼(재시도) 옵션.
- Skeleton: 모든 비동기 데이터는 Skeleton 으로 첫 표시. `useQuery.isLoading` 분기.
- 빈 상태: 모든 목록은 `<EmptyState/>` 로 0건 메시지 + 권장 액션 (예: "첫 문제를 등록해보세요" + [+] 버튼).

### 6.4 Markdown 렌더링

- `react-markdown` + `remark-gfm` + `rehype-sanitize`.
- 코드 블록: `react-syntax-highlighter` (Prism, 언어 자동 감지). Monaco는 입력 전용, 표시 전용은 SyntaxHighlighter 로 분리(번들 분리).
- `dangerouslySetInnerHTML` 직접 사용 금지 (Arch §8.7 XSS 방지).

---

## 7. 키보드 단축키

`ShortcutProvider` 가 글로벌로 등록 (라이브러리: `react-hotkeys-hook` 또는 자체 구현). 페이지별 스코프 단축키는 페이지 컴포넌트에서 등록/해제.

| 키 | 스코프 | 동작 |
|----|--------|------|
| `?` | 글로벌 | 단축키 도움말 다이얼로그(`ShortcutHelpDialog`) 열기 |
| `g` then `p` | 글로벌 | `/problems` 이동 |
| `g` then `r` | 글로벌 | `/review` 이동 |
| `g` then `d` | 글로벌 | `/` (대시보드) 이동 |
| `g` then `n` | 글로벌 | `/problems/generate` (AI 생성) 이동 |
| `g` then `s` | 글로벌 | `/settings` 이동 |
| `/` | 글로벌 | Topbar 검색 입력에 포커스 |
| `Esc` | 글로벌 | 모달/다이얼로그 닫기, 검색 클리어 |
| `Ctrl/⌘ + Enter` | `/problems/:id`, `/review/cards/:id` (CodeEditor 포커스 또는 페이지 내) | 풀이 제출 |
| `Ctrl/⌘ + S` | 위 동일 | 임시 저장 (localStorage, MVP 단순 1슬롯/problemId) |
| `1` / `2` / `3` / `4` | `/review/cards/:id` (CodeEditor 비포커스 시) | Again / Hard / Good / Easy |
| `Space` | `/review/cards/:id` | 다시 풀기 영역 토글 |
| `j` / `k` | 목록 화면 (`/problems`, `/review`, `/attempts/...`) | 다음/이전 행 |
| `Enter` | 목록 화면 (행 포커스 시) | 상세 진입 |

**모달 단축키 충돌:**
- shadcn Dialog 가 열려 있는 동안 `Esc` 외 글로벌 시퀀스(`g+...`) 비활성.
- CodeEditor 포커스 시 1/2/3/4 등 숫자는 Monaco 입력으로 위임 (스코프 검사 `event.target` 으로 차단).

---

## 8. 접근성

### 8.1 일반 원칙

- 모든 인터랙티브 요소에 시각 가능한 포커스 링 (Tailwind `focus-visible:ring-2`).
- 색상만으로 의미 전달 금지 — verdict 아이콘과 텍스트 동시 표기.
- 모든 아이콘 단독 버튼에 `aria-label`.
- 폼 입력은 명시적 `<label>` 또는 `aria-labelledby`.
- 키보드 트랩 없음 — 다이얼로그는 Radix가 트랩+포커스 복원 자동.
- 페이지 타이틀 동적 업데이트 (`useEffect(document.title = ...)`).

### 8.2 비동기 작업 안내

- `<JudgeResultPanel/>` 는 컨테이너에 `role="status" aria-live="polite"`. status 변경(`JUDGING → ACCEPTED` 등) 시 스크린리더가 자동 안내.
- 잡 에러는 `role="alert"` + Toast 동시. (Toast는 시간 제한이 있어 영구 안내가 필요한 경우 패널 자체에도 메시지 유지.)
- 폴링 중 시각적 진행률(elapsed/예상)을 텍스트로 같이 표기 ("⏳ JUDGING… 3.2s 경과").

### 8.3 Monaco 한계 (V2 위임)

- Monaco Editor 는 스크린리더 호환이 제한적. MVP에서는 다음 보완책:
  - 에디터 영역에 `aria-label="코드 입력기, Python"` 명시.
  - "스크린리더 모드 켜기" 옵션 (Monaco 옵션 `accessibilitySupport: 'on'`) 노출 (Settings).
  - 대체 입력 폼(textarea)은 V2.

### 8.4 코드 결과 표시

- `<JudgeCaseList/>` 의 각 케이스: `<details><summary>` 사용. 키보드만으로 펼침/접힘 가능.
- 케이스 stdin/expected/actual 은 `<pre>` 안에 `aria-label="입력"`, `"기대 출력"`, `"실제 출력"` 으로 구분.

### 8.5 키보드 전용 P0 시나리오 검증

- **S1:** `g+p` → `j` 행 선택 → `Enter` 진입 → `Tab` 으로 코드 영역 → 입력 → `Ctrl+Enter` 제출 → `Tab` 으로 [AI 리뷰] → `Enter`. ✓
- **S2:** `g+r` → `Enter` 첫 카드 → (옵션 다시 풀이) → 평가 `3` (Good) → 다음 카드 자동. ✓
- **S3:** `g+n` → 폼 입력 → `Enter` 생성 → preview 도착 → `Tab` 으로 [추가] → `Enter`. ✓
- **S7:** `g+d` → 첫 포커스가 [복습 시작] → `Enter`. ✓

### 8.6 검증 도구

- 개발 단계: `eslint-plugin-jsx-a11y`, `@axe-core/react` 런타임 검사 (dev only).
- 수동 검증 체크리스트는 `react-developer` 가 구현 후 수행 (V2: 스토리북 + 자동 a11y 테스트).

---

## 부록 A — 검증 체크리스트 (스킬 요구사항)

- [x] 8개 라우트 이상에 와이어프레임 또는 명세 — 13개 라우트 §1 표 + 핵심 5개 ASCII (§2.1~2.5)
- [x] CodeEditor.tsx 가 격리된 단일 컴포넌트 — §3 트리 + ESLint 규칙
- [x] 비동기 작업이 모두 폴링 패턴 — §4.4 `useJobPolling` (1s→2s→5s, 60s 타임아웃) + §5 전 흐름 적용
- [x] 서버/UI 상태 분리 명확 — §4.1 표 (TanStack Query vs Zustand vs 로컬 vs URL)
- [x] 핵심 시나리오 3개 흐름 단계별 기록 — §5.1 제출/채점, §5.2 복습, §5.3 AI 힌트(예산 포함)
- [x] 키보드 단축키 정의 — §7 표
- [x] 디자인 시스템(Tailwind + shadcn/ui) 명시 — §6
- [x] AI 예산 가드/disabled/툴팁 — §4.5 budgetStore + §5.3 흐름 + §6.2 시각 신호

## 부록 B — API 계약 매핑 매트릭스

| UI 컴포넌트/훅 | OpenAPI operationId | 비고 |
|----------------|---------------------|------|
| `useLogin` | `login` | 200 → authStore.setUser |
| `useMe` | `getMe` | 401 → 로그인 이동 |
| `useLogout` | `logout` | 204 → authStore.clear |
| `useProblemList` | `listProblems` | URL 쿼리 동기 |
| `useProblem` | `getProblem` | hiddenTestSummary 포함 |
| `useCreateProblem` | `createProblem` | source=MANUAL or AI_GENERATED |
| `useUpdateProblem` | `updateProblem` | AI_GENERATED 수정 시 source 전환 안내 |
| `useDeleteProblem` | `deleteProblem` | 409 시 "풀이 이력 존재" 다이얼로그 |
| `useGenerateProblem` | `aiGenerateProblem` | 202 → useJobPolling, 402 → 가드 |
| `useTags` | `listTags` | Combobox 소스 |
| `useSubmitAttempt` | `submitAttempt` | 202 → useJobPolling, reviewCardId 선택 |
| `useAttemptHistory` | `listAttempts` | 페이지네이션 |
| `useAttempt` | `getAttempt` | hidden 마스킹 그대로 사용 |
| `useRequestAiReview` | `requestAiReview` | 400 ATTEMPT_NOT_ACCEPTED 사전 검증 |
| `useRequestAiHint` | `requestAiHint` | hintLevel 1/2/3 |
| `useAiBudget` | `getAiBudget` | budgetStore 미러링 |
| `useReviewQueue` | `getReviewQueue` | stale 0, 평가 후 invalidate |
| `useReviewCard` | `getReviewCard` | lastCorrectCode 없음 가정 |
| `useRateCard` | `rateReviewCard` | optimistic update |
| `useDashboardToday` | `getDashboardToday` | 단일 호출 |
| `useDashboardStats` | `getDashboardStats` | rangeDays 7/30/90 |
| `useJobPolling` | `getJob` | 1s→2s→5s, 60s 타임아웃 |

## 부록 C — react-developer 위임 사항

1. shadcn/ui 컴포넌트 CLI 설치 + 디자인 토큰 확정 (색상, 라운드, 그림자).
2. `openapi-typescript` 로 `types/api.ts` 자동 생성 — 빌드 파이프라인 설정.
3. ESLint `no-restricted-imports` 규칙 + Husky pre-commit 으로 Monaco 격리 강제.
4. Monaco 워커 번들 설정 (Vite + `vite-plugin-monaco-editor`).
5. `useJobPolling` 의 백오프/타임아웃 단위 테스트 (vitest + msw).
6. 핵심 P0 시나리오 E2E (Playwright, V1 후속이지만 시나리오 자체는 본 문서 §5 기준).
7. 라이트/다크 테마 토큰 점검 (대비비 WCAG AA 이상).
8. 본 설계와 다른 결정을 내려야 할 때는 본 문서의 영향 섹션을 v1.1 로 갱신하고 reasoning을 PR 설명에 기록.

---

**다음 단계:** 본 문서를 입력으로 `react-developer` 가 구현 Phase에 진입한다. API 계약(SSOT)이 부족한 부분 발견 시 본 문서가 아닌 `03_backend_architect_api_contract.yaml` 갱신을 backend-architect에게 요청한다.
