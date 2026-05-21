import { http, HttpResponse } from 'msw';
import type {
  AiBudget,
  AttemptSummary,
  JobStatus,
  ProblemDetail,
  ReviewCardDetail,
  ReviewCardSummary,
  ReviewRateResult,
} from '@/types/domain';

const ok = <T>(data: T) => HttpResponse.json({ success: true, data });
const accepted = <T>(data: T) => HttpResponse.json({ success: true, data }, { status: 202 });

const BASE = '*/api';

const PROBLEM: ProblemDetail = {
  id: 'p-1',
  title: '0-1 배낭 응용',
  descriptionMd: '## 문제\n배낭에 N개의 물건...',
  difficulty: 'MEDIUM',
  source: 'MANUAL',
  languageHints: ['python'],
  publicTestCases: [{ stdin: '4 7\n', expectedStdout: '13\n', weight: 1 }],
  hiddenTestSummary: { count: 5, totalWeight: 5 },
  timeLimitMs: 5000,
  memoryLimitKb: 262144,
  tags: [{ id: 't1', name: 'DP', slug: 'dp' }],
  createdAt: '2026-05-20T00:00:00Z',
};

const BUDGET: AiBudget = {
  dailyLimitCents: 500,
  usedCents: 142,
  remainingCents: 358,
  percentUsed: 28,
  available: true,
  resetAt: '2026-05-21T00:00:00+09:00',
};

const ATTEMPT_RESULT: AttemptSummary = {
  id: 'a-1',
  problemId: 'p-1',
  language: 'python',
  status: 'ACCEPTED',
  passedCases: 8,
  totalCases: 8,
  runtimeMsMax: 142,
  memoryKbMax: 38000,
  usedHintLevels: 0,
  submittedAt: '2026-05-20T10:00:00Z',
  judgedAt: '2026-05-20T10:00:03Z',
};

const REVIEW_CARD: ReviewCardDetail = {
  cardId: 'c-1',
  problemId: 'p-1',
  problemTitle: '0-1 배낭 응용',
  difficulty: 'MEDIUM',
  state: 'REVIEW',
  stability: 4.2,
  fsrsDifficulty: 5,
  lapses: 0,
  reps: 3,
  dueDate: '2026-05-20T00:00:00Z',
  problem: PROBLEM,
};

const RATE_RESULT: ReviewRateResult = {
  cardId: 'c-1',
  newState: 'REVIEW',
  newStability: 6.4,
  newDifficulty: 4.8,
  dueDate: '2026-05-24T00:00:00Z',
  scheduledDays: 4,
  lapses: 0,
  reps: 4,
};

// Mutable job state per jobId so tests observe polling progression.
const jobs = new Map<string, JobStatus>();

export const handlers = [
  http.get(`${BASE}/me`, () =>
    ok({
      id: 'u-1',
      email: 'me@example.com',
      displayName: '박지훈',
      timezone: 'Asia/Seoul',
    }),
  ),

  http.get(`${BASE}/ai/budget`, () => ok(BUDGET)),

  http.get(`${BASE}/problems`, () => ok([])),
  http.get(`${BASE}/problems/p-1`, () => ok(PROBLEM)),

  http.post(`${BASE}/attempts`, () => {
    const jobId = 'job-attempt-1';
    jobs.set(jobId, {
      jobId,
      type: 'GRADE_ATTEMPT',
      status: 'SUCCEEDED',
      createdAt: new Date().toISOString(),
      result: ATTEMPT_RESULT,
    });
    return accepted({
      jobId,
      attemptId: ATTEMPT_RESULT.id,
      statusUrl: `/api/jobs/${jobId}`,
    });
  }),

  http.get(`${BASE}/attempts/a-1`, () =>
    ok({
      ...ATTEMPT_RESULT,
      code: 'print(1)',
      judgeResult: { cases: [] },
    }),
  ),

  http.get(`${BASE}/jobs/:jobId`, ({ params }) => {
    const job = jobs.get(params.jobId as string);
    if (!job) {
      return HttpResponse.json(
        { success: false, error: { code: 'JOB_NOT_FOUND', message: 'not found' } },
        { status: 404 },
      );
    }
    return ok(job);
  }),

  http.get(`${BASE}/review/queue`, () => {
    const summary: ReviewCardSummary = {
      cardId: REVIEW_CARD.cardId,
      problemId: REVIEW_CARD.problemId,
      problemTitle: REVIEW_CARD.problemTitle,
      difficulty: REVIEW_CARD.difficulty,
      state: REVIEW_CARD.state,
      dueDate: REVIEW_CARD.dueDate,
    };
    return ok([summary]);
  }),
  http.get(`${BASE}/review/cards/c-1`, () => ok(REVIEW_CARD)),
  http.post(`${BASE}/review/cards/c-1/rate`, () => ok(RATE_RESULT)),
];
