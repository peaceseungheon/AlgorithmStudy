import { useEffect, useMemo, useState } from 'react';
import { useParams } from 'react-router-dom';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { NativeSelect } from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import { EnvelopeError } from '@/components/feedback/EnvelopeError';
import { MarkdownView } from '@/components/markdown/MarkdownView';
import { AsyncJobProgress } from '@/components/feedback/AsyncJobProgress';
import { useProblem } from '@/features/problems/hooks/useProblems';
import {
  useRequestAiHint,
  useRequestAiReview,
  useSubmitAttempt,
} from '@/features/attempts/hooks/useAttempts';
import { useAttempt } from '@/features/attempts/hooks/useAttempts';
import { useJobPolling } from '@/features/jobs/hooks/useJobPolling';
import { CodeEditor } from '@/features/attempts/components/CodeEditor';
import { JudgeResultPanel } from '@/features/attempts/components/JudgeResultPanel';
import { AiReviewPanel } from '@/features/ai/components/AiReviewPanel';
import { HintPanel } from '@/features/attempts/components/HintPanel';
import { useBudgetGuard } from '@/features/ai/hooks/useAiBudget';
import { useToast } from '@/components/ui/toast';
import { formatKb, formatMs } from '@/lib/utils';
import type {
  AiHintResult,
  AiReviewResult,
  AttemptSummary,
  Language,
} from '@/types/domain';

const STARTER: Record<Language, string> = {
  python: `def solve():\n    pass\n\nif __name__ == "__main__":\n    solve()\n`,
  java: `import java.util.*;\n\npublic class Main {\n    public static void main(String[] args) {\n        // TODO\n    }\n}\n`,
  javascript: `// node\nfunction solve() {\n  // TODO\n}\nsolve();\n`,
};

export default function ProblemDetailPage() {
  const { problemId } = useParams<{ problemId: string }>();
  const { toast } = useToast();
  const { isAvailable, disabledReason } = useBudgetGuard();

  const problem = useProblem(problemId);
  const [language, setLanguage] = useState<Language>('python');
  const [code, setCode] = useState<string>(STARTER.python);

  const submit = useSubmitAttempt();
  const [attemptId, setAttemptId] = useState<string | null>(null);
  const [judgeJobId, setJudgeJobId] = useState<string | null>(null);
  const judgeJob = useJobPolling(judgeJobId);
  const attemptQuery = useAttempt(attemptId ?? undefined);

  const reviewMutation = useRequestAiReview();
  const [reviewJobId, setReviewJobId] = useState<string | null>(null);
  const reviewJob = useJobPolling(reviewJobId);

  const hintMutation = useRequestAiHint();
  const [hintJobId, setHintJobId] = useState<string | null>(null);
  const hintJob = useJobPolling(hintJobId);
  const [hints, setHints] = useState<AiHintResult[]>([]);

  useEffect(() => {
    setCode(STARTER[language]);
  }, [language]);

  const verdict = judgeJob.query.data?.result as AttemptSummary | undefined;

  const aiReviewResult = useMemo<AiReviewResult | undefined>(() => {
    const r = reviewJob.query.data?.result;
    if (r && 'review' in r) return r.review;
    return undefined;
  }, [reviewJob.query.data]);

  useEffect(() => {
    const r = hintJob.query.data?.result;
    if (r && 'hint' in r) {
      setHints((prev) => {
        if (prev.some((h) => h.level === r.hint.level)) return prev;
        return [...prev, r.hint].sort((a, b) => a.level - b.level);
      });
    }
  }, [hintJob.query.data]);

  async function onSubmit() {
    if (!problemId) return;
    if (!code.trim()) {
      toast({ kind: 'warning', title: '코드가 비어있어요' });
      return;
    }
    if (code.length > 100_000) {
      toast({ kind: 'error', title: '코드가 너무 깁니다 (100k 초과)' });
      return;
    }
    setReviewJobId(null);
    setHintJobId(null);
    const res = await submit.mutateAsync({ problemId, language, code });
    setAttemptId(res.attemptId);
    setJudgeJobId(res.jobId);
  }

  async function onRequestReview() {
    if (!attemptId) return;
    if (!isAvailable) {
      toast({ kind: 'warning', title: '예산 초과', description: disabledReason ?? undefined });
      return;
    }
    const res = await reviewMutation.mutateAsync(attemptId);
    setReviewJobId(res.jobId);
  }

  async function onRequestHint(level: 1 | 2 | 3) {
    if (!attemptId) {
      toast({ kind: 'warning', title: '먼저 1회 제출 후 힌트를 받을 수 있어요' });
      return;
    }
    if (!isAvailable) {
      toast({ kind: 'warning', title: '예산 초과', description: disabledReason ?? undefined });
      return;
    }
    const res = await hintMutation.mutateAsync({
      attemptId,
      req: { hintLevel: level, currentCode: code },
    });
    setHintJobId(res.jobId);
  }

  if (problem.isLoading) {
    return (
      <div className="space-y-3">
        <Skeleton className="h-12" />
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
          <Skeleton className="h-96" />
          <Skeleton className="h-96" />
        </div>
      </div>
    );
  }
  if (problem.error) return <EnvelopeError error={problem.error} />;
  if (!problem.data) return null;

  const p = problem.data;
  const isAccepted = verdict?.status === 'ACCEPTED';

  return (
    <div className="space-y-4">
      <header className="flex flex-wrap items-center gap-2">
        <h1 className="text-2xl font-bold">{p.title}</h1>
        <Badge variant="outline">{p.difficulty}</Badge>
        <Badge variant="secondary">{p.source}</Badge>
        {p.tags.map((t) => (
          <Badge key={t.id} variant="secondary">{t.slug}</Badge>
        ))}
        <span className="ml-auto text-xs text-muted-foreground">
          시간 {formatMs(p.timeLimitMs)} · 메모리 {formatKb(p.memoryLimitKb)}
        </span>
      </header>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.3fr)]">
        <section className="space-y-4">
          <Card>
            <CardHeader>
              <CardTitle>문제</CardTitle>
            </CardHeader>
            <CardContent>
              <MarkdownView source={p.descriptionMd} />
            </CardContent>
          </Card>

          {p.publicTestCases.length > 0 && (
            <Card>
              <CardHeader>
                <CardTitle>예제</CardTitle>
              </CardHeader>
              <CardContent className="space-y-3">
                {p.publicTestCases.map((c, i) => (
                  <div key={i} className="grid grid-cols-2 gap-2 text-xs">
                    <div>
                      <div className="text-muted-foreground">입력</div>
                      <pre className="overflow-auto rounded bg-muted p-2 font-mono">{c.stdin}</pre>
                    </div>
                    <div>
                      <div className="text-muted-foreground">출력</div>
                      <pre className="overflow-auto rounded bg-muted p-2 font-mono">{c.expectedStdout}</pre>
                    </div>
                  </div>
                ))}
                {p.hiddenTestSummary.count > 0 && (
                  <div className="text-xs text-muted-foreground">
                    🔒 히든 케이스 {p.hiddenTestSummary.count}건 · 가중치 {p.hiddenTestSummary.totalWeight}
                  </div>
                )}
              </CardContent>
            </Card>
          )}

          <HintPanel
            hints={hints}
            onRequestNext={onRequestHint}
            disabled={!isAvailable}
            disabledReason={disabledReason}
            isLoading={hintMutation.isPending || !!(hintJobId && hintJob.query.data?.status === 'RUNNING')}
          />
        </section>

        <section className="space-y-3">
          <div className="flex items-center gap-2">
            <NativeSelect
              value={language}
              onChange={(e) => setLanguage(e.target.value as Language)}
              className="w-40"
              aria-label="언어 선택"
            >
              <option value="python">Python</option>
              <option value="java">Java</option>
              <option value="javascript">JavaScript</option>
            </NativeSelect>
            <Button
              onClick={onSubmit}
              disabled={submit.isPending}
              title="Ctrl/⌘ + Enter"
            >
              {submit.isPending ? '제출 중…' : '↑ 제출 (⌘⏎)'}
            </Button>
          </div>

          <CodeEditor
            value={code}
            onChange={setCode}
            language={language}
            onSubmit={onSubmit}
            ariaLabel={`코드 입력기, ${language}`}
          />

          {(judgeJobId || verdict) && (
            <AsyncJobProgress
              job={judgeJob.query.data}
              elapsedMs={judgeJob.elapsedMs}
              isTimeout={judgeJob.isTimeout}
              label="채점"
            />
          )}

          {verdict && (
            <JudgeResultPanel
              result={verdict}
              cases={attemptQuery.data?.judgeResult?.cases}
            />
          )}

          {isAccepted && (
            <div className="flex items-center gap-2">
              <Button
                variant="outline"
                onClick={onRequestReview}
                disabled={!isAvailable || reviewMutation.isPending || !!reviewJobId}
                title={!isAvailable && disabledReason ? disabledReason : undefined}
              >
                💡 AI 리뷰 요청
              </Button>
              {!isAvailable && (
                <span className="text-xs text-muted-foreground">{disabledReason}</span>
              )}
            </div>
          )}

          {reviewJobId && (
            <AsyncJobProgress
              job={reviewJob.query.data}
              elapsedMs={reviewJob.elapsedMs}
              isTimeout={reviewJob.isTimeout}
              label="AI 리뷰"
            />
          )}
          {aiReviewResult && <AiReviewPanel review={aiReviewResult} />}
        </section>
      </div>
    </div>
  );
}
