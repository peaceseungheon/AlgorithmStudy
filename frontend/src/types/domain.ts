// Hand-curated domain types mirrored from _workspace/03_backend_architect_api_contract.yaml.
// Generated types live at src/lib/types.ts (run `npm run gen:api`). These are stable
// aliases the rest of the app imports.

export type Difficulty = 'EASY' | 'MEDIUM' | 'HARD';
export type ProblemSource = 'MANUAL' | 'AI_GENERATED' | 'IMPORTED';
export type Language = 'python' | 'java' | 'javascript';
export type AttemptStatus =
  | 'SUBMITTED'
  | 'JUDGING'
  | 'ACCEPTED'
  | 'WRONG_ANSWER'
  | 'TIME_LIMIT'
  | 'MEMORY_LIMIT'
  | 'RUNTIME_ERROR'
  | 'COMPILE_ERROR'
  | 'SYSTEM_ERROR';
export type ReviewState = 'NEW' | 'LEARNING' | 'REVIEW' | 'RELEARNING';
export type Rating = 'AGAIN' | 'HARD' | 'GOOD' | 'EASY';
export type JobType = 'GRADE_ATTEMPT' | 'AI_REVIEW' | 'AI_HINT' | 'AI_GENERATE_PROBLEM';
export type JobStatusEnum = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED';

export interface Tag {
  id: string;
  name: string;
  slug: string;
  description?: string | null;
}

export interface UserProfile {
  id: string;
  email: string;
  displayName: string;
  timezone: string;
  llmDailyBudgetCents?: number;
  createdAt?: string;
}

export interface PublicTestCase {
  stdin: string;
  expectedStdout: string;
  weight: number;
  label?: string | null;
}

export interface HiddenTestSummary {
  count: number;
  totalWeight: number;
}

export interface ProblemSummary {
  id: string;
  title: string;
  difficulty: Difficulty;
  source: ProblemSource;
  tags: Tag[];
  userBestStatus?: AttemptStatus | null;
  hasReviewCard?: boolean;
  createdAt: string;
}

export interface ProblemDetail {
  id: string;
  title: string;
  descriptionMd: string;
  difficulty: Difficulty;
  source: ProblemSource;
  languageHints: Language[];
  publicTestCases: PublicTestCase[];
  hiddenTestSummary: HiddenTestSummary;
  timeLimitMs: number;
  memoryLimitKb: number;
  constraintsMd?: string | null;
  expectedComplexity?: string | null;
  tags: Tag[];
  aiGenerationId?: string | null;
  createdAt: string;
  updatedAt?: string;
}

export interface PaginationMeta {
  page: number;
  size: number;
  total: number;
  sort?: string[];
}

export interface AttemptSummary {
  id: string;
  problemId: string;
  problemTitle?: string;
  language: Language;
  status: AttemptStatus;
  verdictSummary?: string | null;
  passedCases?: number | null;
  totalCases?: number | null;
  runtimeMsMax?: number | null;
  memoryKbMax?: number | null;
  usedHintLevels?: number;
  submittedAt: string;
  judgedAt?: string | null;
}

export interface AttemptCaseResult {
  index: number;
  verdict: 'AC' | 'WA' | 'TLE' | 'MLE' | 'RE';
  runtimeMs: number;
  memoryKb: number;
  hidden: boolean;
  stdinPreview?: string;
  expectedStdoutPreview?: string;
  actualStdoutPreview?: string;
  stderrPreview?: string;
  truncated?: boolean;
}

export interface AttemptDetail extends AttemptSummary {
  code?: string;
  judgeResult?: {
    compileLog?: string;
    cases: AttemptCaseResult[];
    judgeVersion?: string;
  } | null;
  aiReviewInteractionId?: string | null;
}

export interface AiBudget {
  dailyLimitCents: number;
  usedCents: number;
  remainingCents: number;
  percentUsed: number;
  available: boolean;
  resetAt: string;
}

export interface AiReviewResult {
  complexity: { time: string; space: string };
  improvements: { title: string; detailMd: string }[];
  variants: { title: string; difficulty: Difficulty; reason: string }[];
}

export interface AiHintResult {
  level: 1 | 2 | 3;
  text: string;
}

export interface AiGenerateResultPreview {
  title: string;
  descriptionMd: string;
  difficulty: Difficulty;
  languageHints?: Language[];
  examples?: PublicTestCase[];
  hiddenTestSummary?: HiddenTestSummary;
  constraintsMd?: string;
  expectedComplexity?: string;
  suggestedTagSlugs?: string[];
}

export interface ReviewCardSummary {
  cardId: string;
  problemId: string;
  problemTitle: string;
  difficulty: Difficulty;
  state: ReviewState;
  stability?: number;
  fsrsDifficulty?: number;
  lapses?: number;
  reps?: number;
  dueDate: string;
  lastReview?: string | null;
  overdueDays?: number;
}

export interface ReviewCardDetail extends ReviewCardSummary {
  problem: ProblemDetail;
}

export interface ReviewRateResult {
  cardId: string;
  newState: ReviewState;
  newStability: number;
  newDifficulty: number;
  dueDate: string;
  scheduledDays?: number;
  lapses: number;
  reps: number;
}

export interface DashboardToday {
  todayQueue: {
    totalDue: number;
    preview: ReviewCardSummary[];
  };
  yesterdayUnsolved: ProblemSummary[];
  recommendedNew: { problem: ProblemSummary; reason: string }[];
  progress: {
    solvedToday: number;
    reviewedToday: number;
    streakDays: number;
    goalMinutes?: number | null;
    elapsedMinutes?: number | null;
  };
  budget: AiBudget;
}

export interface JobAcceptedAttempt {
  jobId: string;
  attemptId: string;
  statusUrl: string;
}

export interface JobAcceptedAi {
  jobId: string;
  statusUrl: string;
}

export interface JobStatus {
  jobId: string;
  type: JobType;
  status: JobStatusEnum;
  attemptCount?: number;
  createdAt: string;
  startedAt?: string | null;
  completedAt?: string | null;
  result?:
    | AttemptSummary
    | { aiInteractionId: string; review: AiReviewResult }
    | { aiInteractionId: string; hint: AiHintResult; usedHintLevels: number }
    | { aiInteractionId: string; preview: AiGenerateResultPreview }
    | null;
  error?: {
    code: string;
    message: string;
  } | null;
}

export interface AttemptSubmitRequest {
  problemId: string;
  language: Language;
  code: string;
  reviewCardId?: string | null;
}

export interface AiGenerateProblemRequest {
  tagSlugs: string[];
  difficulty: Difficulty;
  language?: Language;
  avoidTitles?: string[];
}

export interface TestCaseInput {
  stdin: string;
  expectedStdout: string;
  hidden?: boolean;
  weight?: number;
  label?: string;
}

export interface ProblemCreateRequest {
  title: string;
  descriptionMd: string;
  difficulty: Difficulty;
  source: ProblemSource;
  languageHints?: Language[];
  testCases: TestCaseInput[];
  timeLimitMs?: number;
  memoryLimitKb?: number;
  constraintsMd?: string;
  expectedComplexity?: string;
  tagSlugs?: string[];
  aiInteractionId?: string;
}
