---
name: implementing-react-feature
description: React + TypeScript + Vite + TanStack Query + Zustand + Tailwind + shadcn/ui 스택에서 페이지/컴포넌트/훅을 구현한다. OpenAPI 자동 생성 타입, 서버/UI 상태 분리, Monaco 에디터 통합, 비동기 Job 폴링 훅, Vitest 테스트 패턴을 다룬다. React 컴포넌트 구현, 페이지 작성, API 훅, 상태 관리 구현 시 반드시 사용한다.
---

# Implementing React Feature — React 기능 구현 표준

## 왜 이 스킬이 필요한가

frontend-architect의 설계를 받아 구현할 때, 컴포넌트 분해/훅 패턴/타입 동기화/비동기 UX가 일관되지 않으면 react-developer 코드가 빠르게 부패하고, spring-developer와의 통합 시점에 shape 불일치가 폭발한다. 이 스킬은 본 프로젝트의 컨벤션을 강제한다.

## 스택 (고정)

- React 18 + TypeScript strict mode
- Vite (dev server, build)
- TanStack Query v5 (서버 상태)
- Zustand (글로벌 UI/세션 상태)
- React Router v6+
- Tailwind CSS + shadcn/ui
- Vitest + Testing Library
- openapi-typescript (백엔드 OpenAPI에서 타입 자동 생성)
- monaco-editor (코드 에디터, 격리된 1개 컴포넌트)

## 1. 디렉토리 구조 (반복)

```
src/
├── pages/                    # 라우트별 페이지 — 데이터 로딩 + 레이아웃만
├── features/{domain}/
│   ├── hooks/                # API 훅 (TanStack Query)
│   ├── components/           # 도메인 컴포넌트
│   └── api.ts                # api 클라이언트 호출 함수
├── components/
│   ├── ui/                   # shadcn/ui 자동 생성
│   └── ...                   # 공통 컴포넌트 (Layout, AsyncJobProgress 등)
├── lib/
│   ├── apiClient.ts          # axios/fetch 래퍼 + envelope 처리
│   └── types.ts              # OpenAPI 자동 생성 타입 (paths['/problems']...)
├── stores/                   # Zustand
└── routes.tsx
```

## 2. API 타입 동기화

`openapi-typescript`로 백엔드 스펙에서 자동 생성:

```bash
npx openapi-typescript ../backend/build/openapi.yaml -o src/lib/types.ts
```

CI에서 매 빌드마다 실행. 타입이 변경되면 컴파일 에러로 즉시 감지.

api.ts 예시:
```typescript
import { paths } from '@/lib/types';
import { apiClient } from '@/lib/apiClient';

type GetProblemResponse = paths['/problems/{id}']['get']['responses']['200']['content']['application/json'];

export const problemApi = {
  get: (id: string) => apiClient.get<GetProblemResponse>(`/problems/${id}`),
};
```

## 3. apiClient (envelope 처리)

```typescript
// lib/apiClient.ts
import axios, { AxiosError } from 'axios';

const client = axios.create({ baseURL: '/api' });

client.interceptors.request.use((cfg) => {
  const token = useAuthStore.getState().accessToken;
  if (token) cfg.headers.Authorization = `Bearer ${token}`;
  return cfg;
});

export class ApiError extends Error {
  constructor(public code: string, message: string, public details?: any) {
    super(message);
  }
}

export const apiClient = {
  async get<T>(path: string): Promise<T> {
    const res = await client.get(path);
    if (!res.data.success) throw new ApiError(res.data.error.code, res.data.error.message);
    return res.data.data;
  },
  // post, put, delete 동일 패턴
};
```

## 4. TanStack Query 훅 패턴

```typescript
// features/problems/hooks/useProblem.ts
export function useProblem(id: string) {
  return useQuery({
    queryKey: ['problem', id],
    queryFn: () => problemApi.get(id),
    staleTime: 5 * 60 * 1000,
  });
}

// 변경 후 invalidate
export function useUpdateProblem() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (req: UpdateRequest) => problemApi.update(req),
    onSuccess: (_, vars) => {
      qc.invalidateQueries({ queryKey: ['problem', vars.id] });
      qc.invalidateQueries({ queryKey: ['problems'] });
    },
  });
}
```

## 5. 비동기 Job 폴링 훅 (핵심)

채점/AI 작업은 모두 이 패턴:

```typescript
// features/attempts/hooks/useSubmitAttempt.ts
export function useSubmitAttempt() {
  const submit = useMutation({
    mutationFn: (req: SubmitRequest) => attemptApi.submit(req),
  });

  return {
    submit: submit.mutateAsync,
    submitting: submit.isPending,
  };
}

// features/jobs/hooks/useJobPoll.ts (공통 훅)
export function useJobPoll(jobId: string | null) {
  const [attempt, setAttempt] = useState(0);

  return useQuery({
    queryKey: ['job', jobId],
    queryFn: () => {
      setAttempt(a => a + 1);
      return jobApi.get(jobId!);
    },
    enabled: !!jobId,
    refetchInterval: (q) => {
      const data = q.state.data;
      if (!data) return 1000;
      if (data.status === 'COMPLETED' || data.status === 'FAILED') return false;
      // 1s → 2s → 5s 백오프
      if (attempt < 3) return 1000;
      if (attempt < 6) return 2000;
      return 5000;
    },
  });
}
```

사용:
```typescript
function SubmitForm({ problemId }: Props) {
  const { submit, submitting } = useSubmitAttempt();
  const [jobId, setJobId] = useState<string | null>(null);
  const job = useJobPoll(jobId);

  async function onSubmit(code: string, language: string) {
    const { jobId } = await submit({ problemId, language, code });
    setJobId(jobId);
  }

  return (
    <>
      <CodeEditor ... onSubmit={onSubmit} />
      {jobId && <AsyncJobProgress job={job.data} />}
    </>
  );
}
```

## 6. Monaco 에디터 통합 (격리)

**유일한 monaco import 지점:**

```typescript
// features/attempts/components/CodeEditor.tsx
import Editor, { OnMount } from '@monaco-editor/react';

interface Props {
  value: string;
  onChange: (v: string) => void;
  language: 'python' | 'java' | 'javascript';
  onSubmit?: () => void;
  readOnly?: boolean;
}

export function CodeEditor({ value, onChange, language, onSubmit, readOnly }: Props) {
  const handleMount: OnMount = (editor, monaco) => {
    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.Enter, () => onSubmit?.());
  };

  return (
    <Editor
      height="500px"
      language={language}
      value={value}
      onChange={(v) => onChange(v ?? '')}
      onMount={handleMount}
      options={{ readOnly, minimap: { enabled: false }, fontSize: 14 }}
      theme="vs-dark"
    />
  );
}
```

다른 컴포넌트는 절대 monaco-editor를 import하지 않는다.

## 7. Zustand 스토어

```typescript
// stores/authStore.ts
import { create } from 'zustand';
import { persist } from 'zustand/middleware';

interface AuthState {
  accessToken: string | null;
  user: User | null;
  setSession: (t: string, u: User) => void;
  logout: () => void;
}

export const useAuthStore = create<AuthState>()(
  persist(
    (set) => ({
      accessToken: null,
      user: null,
      setSession: (accessToken, user) => set({ accessToken, user }),
      logout: () => set({ accessToken: null, user: null }),
    }),
    { name: 'auth' }
  )
);
```

세션 외에 Zustand에 넣을 만한 것: dark mode, 키보드 단축키 활성화 여부 정도. 도메인 데이터는 TanStack Query.

## 8. 페이지 패턴

페이지는 얇게:

```typescript
// pages/ProblemDetail.tsx
export default function ProblemDetailPage() {
  const { id } = useParams<{ id: string }>();
  const { data, isLoading, error } = useProblem(id!);

  if (isLoading) return <PageSkeleton />;
  if (error) return <EnvelopeError error={error} />;
  if (!data) return null;

  return (
    <Layout>
      <ProblemHeader problem={data} />
      <div className="grid grid-cols-2 gap-4">
        <ProblemDescription problem={data} />
        <SolveColumn problem={data} />
      </div>
    </Layout>
  );
}
```

페이지에서 직접 mutation 호출 금지. 자식 컴포넌트가 mutation 훅을 들고 있게.

## 9. 테스트

```typescript
// features/problems/components/ProblemFilters.test.tsx
import { render, screen, fireEvent } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';

const renderWithQuery = (ui: ReactElement) => {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(<QueryClientProvider client={qc}>{ui}</QueryClientProvider>);
};

test('clicking difficulty filter updates URL', () => {
  // ...
});
```

- 사용자 행동(클릭, 입력, 결과 표시) 중심으로
- API 호출은 MSW(Mock Service Worker)로 mock
- 스냅샷 테스트 지양 — 의미 없는 diff

## 10. 키보드 단축키

- 페이지 진입 시 `useEffect`로 listener 등록/해제
- 또는 `react-hotkeys-hook` 사용 권장
- 모달 열린 동안 글로벌 단축키 disable

## 작성 시 함정

| 함정 | 회피 |
|------|------|
| Monaco를 여러 컴포넌트에서 import | CodeEditor 1개만 |
| 백엔드 응답 타입을 수동으로 정의 | openapi-typescript 자동 생성 사용 |
| envelope의 success 체크 없이 .data 접근 | apiClient에서 일괄 처리 |
| 페이지에서 useState로 서버 데이터 보관 | TanStack Query 사용 |
| useEffect로 데이터 fetch | useQuery 사용 |
| 폴링 interval을 hardcoded 1초 | 1s → 2s → 5s 백오프 |
| 비동기 작업 UX를 "loading..." 한 줄 | AsyncJobProgress로 상태별 표시 |
| 인라인 Tailwind 클래스를 200자 넘게 | clsx + cn 헬퍼로 분리, 또는 컴포넌트화 |

## 검증 체크리스트

- [ ] TypeScript strict 모드 활성화
- [ ] API 타입이 OpenAPI에서 자동 생성되는가
- [ ] CodeEditor 외 monaco-editor import 없는가
- [ ] 모든 비동기 작업이 useJobPoll 패턴 사용하는가
- [ ] 페이지가 200줄 이내인가 (넘으면 자식으로 분해)
- [ ] envelope error를 명시적으로 처리하는 컴포넌트가 있는가
- [ ] 핵심 사용자 행동에 Vitest 테스트가 있는가
- [ ] 키보드 단축키 P0 시나리오에 적용되었는가
