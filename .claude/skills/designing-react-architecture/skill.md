---
name: designing-react-architecture
description: 알고리즘 학습 웹의 React 프론트엔드 구조(페이지, 컴포넌트 계층, 상태 관리, 라우팅, 디자인 시스템, 와이어프레임)를 설계한다. Monaco 에디터 통합, 비동기 채점/AI UX, 복습 카드 UI, 키보드 단축키, 접근성을 다룬다. React 컴포넌트 설계, UI 와이어프레임, 페이지 구조, 상태 관리 전략 요청 시 반드시 사용한다.
---

# Designing React Architecture — React 프론트엔드 설계

## 왜 이 스킬이 필요한가

이 시스템의 UI는 단순 CRUD가 아니다 — 코드 에디터, 비동기 채점 진행률, AI 응답 스트리밍/폴링, 복습 카드의 키보드 평가까지 포함한다. 페이지/컴포넌트 분해와 상태 분류를 처음에 잘못 잡으면 react-developer가 나중에 큰 폭의 리팩터링을 강제당한다.

## 출력 형식

산출물: `_workspace/04_frontend_architect_ui_design.md`

### 1. 라우트 맵

```
/                          → Dashboard
/login, /register
/problems                  → 문제 목록 (필터, 검색)
/problems/new              → 수동 생성
/problems/generate         → AI 문제 생성 (알고리즘 선택)
/problems/:id              → 문제 상세 + 풀이
/problems/:id/attempts     → 내 풀이 히스토리
/review                    → 오늘의 복습 큐
/dashboard                 → 통계, 약한 알고리즘
/settings                  → LLM 한도, 언어 기본값
```

각 라우트에 보호 여부(authRequired) 명시.

### 2. 페이지별 와이어프레임 (ASCII로 충분)

핵심 화면 5개를 ASCII 와이어프레임으로:

**`/problems/:id` — 문제 풀이 화면 (가장 복잡)**
```
+----------------------------------+-----------------------------+
| [Title] [Difficulty] [Tags]      |  [Language ▼] [Run] [Submit]|
+----------------------------------+-----------------------------+
| 문제 설명 (Markdown)              |  +-----------------------+  |
|                                  |  |                       |  |
| 입력 형식                         |  |   Monaco Editor       |  |
| 출력 형식                         |  |                       |  |
| 예제                             |  |                       |  |
|                                  |  +-----------------------+  |
|                                  |  Test Output / Verdict     |
| [💡 AI 힌트] [🔍 AI 리뷰]         |  ┌──────────────────────┐  |
| (남은 비용: $X.XX)                |  │ Stdout / Status      │  |
|                                  |  └──────────────────────┘  |
+----------------------------------+-----------------------------+
```

**`/review` — 복습 카드 화면**
```
+--------------------------------+
|  복습 카드 1/12                  |
+--------------------------------+
|  [문제 요약]                    |
|                                |
|  [코드 에디터 - 다시 풀기]       |
|                                |
|  채점 후 표시:                  |
|  [Again]  [Hard]  [Good]  [Easy]|
|   (1)     (2)     (3)     (4)  |  ← 키보드 단축키
+--------------------------------+
```

**`/problems/generate` — AI 문제 생성**
```
+--------------------------------+
|  알고리즘: [다이나믹 프로그래밍 ▼]|
|  난이도: ( ) Easy ( ) Med ( ) Hard|
|  추가 제약(선택):                |
|  [텍스트박스]                    |
|  [생성하기]                     |
|                                |
|  ⏳ 생성 중... (단계 1/3 검증)  |  ← polling 진행 상태
+--------------------------------+
```

나머지: `/problems`(목록 + 필터), `/dashboard`(통계 카드 + 약한 태그).

### 3. 컴포넌트 계층

기능별(features) 디렉토리 구조:

```
features/
├── auth/
│   ├── hooks/useLogin.ts
│   └── components/LoginForm.tsx
├── problems/
│   ├── hooks/useProblemList.ts, useProblem.ts, useGenerateProblem.ts
│   └── components/
│       ├── ProblemList.tsx
│       ├── ProblemFilters.tsx
│       ├── ProblemDescription.tsx
│       └── GenerateForm.tsx
├── attempts/
│   ├── hooks/useSubmitAttempt.ts (polling 포함), useAttemptHistory.ts
│   └── components/
│       ├── CodeEditor.tsx  ← Monaco 격리 컴포넌트 (유일)
│       ├── SubmitButton.tsx
│       └── JudgeResult.tsx
├── ai/
│   ├── hooks/useHint.ts, useReview.ts, useBudget.ts
│   └── components/HintPanel.tsx, ReviewPanel.tsx, BudgetBadge.tsx
├── review/
│   ├── hooks/useReviewQueue.ts, useRateCard.ts
│   └── components/ReviewCard.tsx, RatingButtons.tsx
└── dashboard/
    └── ...

components/        # 공통 UI (shadcn/ui 래퍼)
├── ui/            # shadcn 자동 생성 컴포넌트
├── EnvelopeError.tsx
├── AsyncJobProgress.tsx  ← 비동기 작업 진행률 표시 공통
└── Layout.tsx
```

### 4. 상태 관리 전략

| 상태 종류 | 도구 | 예시 |
|----------|------|------|
| 서버 데이터 | TanStack Query | 문제 목록, 풀이 결과, 복습 큐 |
| 비동기 Job 폴링 | TanStack Query + custom hook | useSubmitAttempt → jobId → polling |
| 사용자 세션 | Zustand (persist) | accessToken, user info |
| UI 상태 (local) | useState/useReducer | 모달 열림, 폼 입력 |
| 글로벌 UI (테마 등) | Zustand | dark mode |

**캐싱 정책:**
- 문제 목록: stale 30s
- 단일 문제: stale 5min (수정 후 invalidate)
- 복습 큐: stale 0 (평가 직후 무조건 refetch)
- 사용자 비용: stale 10s

**Job 폴링 훅 패턴:**
```typescript
function useSubmitAttempt() {
  const submit = useMutation(api.attempts.submit);
  const pollJob = (jobId: string) =>
    useQuery({
      queryKey: ['job', jobId],
      queryFn: () => api.jobs.get(jobId),
      refetchInterval: (data) => {
        if (data?.status === 'COMPLETED' || data?.status === 'FAILED') return false;
        return /* 1s → 2s → 5s 백오프 */;
      },
    });
  return { submit, pollJob };
}
```

### 5. 핵심 UX 흐름

**제출 → 채점 결과 흐름:**
1. 사용자 Ctrl+Enter or [Submit]
2. POST /attempts → jobId 받음
3. AsyncJobProgress 컴포넌트가 "JUDGING..." 표시
4. 1s 간격 폴링, 2s, 5s로 백오프
5. status=COMPLETED → JudgeResult 컴포넌트 렌더
6. 처음 ACCEPTED면 토스트 "복습 카드 생성됨!"

**복습 큐 평가 흐름:**
1. /review 진입 → useReviewQueue → 카드 목록
2. 첫 카드 표시 + 다시 풀기 (선택사항, 그냥 평가도 가능)
3. 키보드 1/2/3/4 또는 버튼 클릭으로 평가
4. POST /review/cards/{id}/rate → 다음 due_date 받음
5. 다음 카드로 자동 진행 (Optimistic UI)

**AI 힌트 흐름:**
- 비용 한도 확인 → 한도 초과면 버튼 disabled + 툴팁
- 클릭 → POST /ai/hints → jobId → 폴링 → HintPanel에 결과
- 사용 비용 즉시 BudgetBadge에 반영

### 6. 디자인 시스템

- **Tailwind CSS** + **shadcn/ui** (필요한 컴포넌트만 CLI로 추가)
- 색상: 기본은 shadcn 기본 토큰. dark mode 지원
- 폰트: 본문 system-ui, 코드 'JetBrains Mono'
- 아이콘: lucide-react

### 7. 키보드 단축키 (글로벌)

| 키 | 동작 |
|---|------|
| Ctrl+Enter | 풀이 제출 |
| Ctrl+R | 코드 실행 (테스트만, 제출 X) — 별도 엔드포인트 필요시 V2 |
| 1/2/3/4 (review page) | 카드 평가 |
| g then p | /problems |
| g then r | /review |
| g then d | /dashboard |

### 8. 접근성

- 모든 인터랙티브 요소에 aria-label
- 코드 에디터는 스크린리더와 호환되지 않음 — alternative input 미지원 명시 (V2)
- 채점 결과는 aria-live="polite"로 안내
- 키보드만으로 모든 P0 시나리오 수행 가능해야 함

## 작성 시 함정

| 함정 | 회피 |
|------|------|
| Monaco를 여러 곳에서 import | CodeEditor.tsx 1개만. 다른 곳은 props로 |
| Redux 도입 | Zustand로 충분. Redux는 부채 |
| WebSocket으로 채점 결과 받기 | 폴링이 단순. WebSocket은 V2 |
| AI 응답 스트리밍 도입 | MVP는 폴링으로 결과 통째로. SSE는 V2 |
| 상태 모두 Context로 | Context는 글로벌하지 않은 상태에 부적절. TanStack Query 사용 |
| Storybook 도입 | MVP는 보류. 컴포넌트 수 50+ 넘어가면 도입 |
| 커스텀 모달/드롭다운 직접 구현 | shadcn/ui 사용. 접근성 자체로 해결됨 |

## 검증 체크리스트

- [ ] 8개 라우트가 모두 와이어프레임 있는가
- [ ] CodeEditor가 격리된 단일 컴포넌트인가
- [ ] 비동기 작업이 모두 폴링 패턴인가
- [ ] 서버/UI 상태 분리가 명확한가
- [ ] 핵심 시나리오 3개(제출, 복습, 힌트)의 흐름이 단계별로 기록되었는가
- [ ] 키보드 단축키가 정의되었는가
- [ ] 디자인 시스템(Tailwind + shadcn/ui)이 명시되었는가
