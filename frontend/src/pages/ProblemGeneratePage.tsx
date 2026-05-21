import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { NativeSelect } from '@/components/ui/select';
import { Badge } from '@/components/ui/badge';
import { AsyncJobProgress } from '@/components/feedback/AsyncJobProgress';
import { EnvelopeError } from '@/components/feedback/EnvelopeError';
import { MarkdownView } from '@/components/markdown/MarkdownView';
import {
  useCreateProblem,
  useGenerateProblem,
} from '@/features/problems/hooks/useProblems';
import { useJobPolling } from '@/features/jobs/hooks/useJobPolling';
import { useBudgetGuard } from '@/features/ai/hooks/useAiBudget';
import { useToast } from '@/components/ui/toast';
import type {
  AiGenerateResultPreview,
  Difficulty,
  Language,
} from '@/types/domain';

export default function ProblemGeneratePage() {
  const navigate = useNavigate();
  const { toast } = useToast();
  const { isAvailable, disabledReason } = useBudgetGuard();

  const [tagInput, setTagInput] = useState('dp');
  const [difficulty, setDifficulty] = useState<Difficulty>('MEDIUM');
  const [language, setLanguage] = useState<Language>('python');

  const generate = useGenerateProblem();
  const [jobId, setJobId] = useState<string | null>(null);
  const job = useJobPolling(jobId);
  const create = useCreateProblem();

  const preview = useMemo<
    { preview: AiGenerateResultPreview; aiInteractionId?: string } | undefined
  >(() => {
    const r = job.query.data?.result;
    if (r && 'preview' in r) {
      return { preview: r.preview, aiInteractionId: r.aiInteractionId };
    }
    return undefined;
  }, [job.query.data]);

  async function onGenerate() {
    if (!isAvailable) {
      toast({ kind: 'warning', title: '예산 초과', description: disabledReason ?? undefined });
      return;
    }
    const tagSlugs = tagInput
      .split(',')
      .map((t) => t.trim())
      .filter(Boolean);
    if (tagSlugs.length === 0) {
      toast({ kind: 'warning', title: '태그를 1개 이상 입력해 주세요' });
      return;
    }
    setJobId(null);
    const res = await generate.mutateAsync({
      tagSlugs,
      difficulty,
      language,
    });
    setJobId(res.jobId);
  }

  async function onRegister() {
    if (!preview) return;
    const created = await create.mutateAsync({
      title: preview.preview.title,
      descriptionMd: preview.preview.descriptionMd,
      difficulty: preview.preview.difficulty,
      source: 'AI_GENERATED',
      testCases: (preview.preview.examples ?? []).map((e) => ({
        stdin: e.stdin,
        expectedStdout: e.expectedStdout,
        weight: e.weight ?? 1,
        hidden: false,
        label: e.label ?? undefined,
      })),
      languageHints: preview.preview.languageHints,
      constraintsMd: preview.preview.constraintsMd,
      expectedComplexity: preview.preview.expectedComplexity,
      tagSlugs: preview.preview.suggestedTagSlugs,
      aiInteractionId: preview.aiInteractionId,
    });
    toast({ kind: 'success', title: '문제집에 추가됐어요' });
    navigate(`/problems/${created.id}`);
  }

  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold">✨ AI 새 문제 생성</h1>

      <Card>
        <CardHeader>
          <CardTitle>요청 폼</CardTitle>
        </CardHeader>
        <CardContent className="grid grid-cols-1 gap-4 md:grid-cols-3">
          <div className="space-y-2 md:col-span-3">
            <Label htmlFor="tags">알고리즘 태그 (쉼표로 구분, 1개 이상)</Label>
            <Input
              id="tags"
              placeholder="dp, knapsack"
              value={tagInput}
              onChange={(e) => setTagInput(e.target.value)}
            />
          </div>
          <div className="space-y-2">
            <Label>난이도</Label>
            <NativeSelect
              value={difficulty}
              onChange={(e) => setDifficulty(e.target.value as Difficulty)}
            >
              <option value="EASY">EASY</option>
              <option value="MEDIUM">MEDIUM</option>
              <option value="HARD">HARD</option>
            </NativeSelect>
          </div>
          <div className="space-y-2">
            <Label>선호 언어</Label>
            <NativeSelect
              value={language}
              onChange={(e) => setLanguage(e.target.value as Language)}
            >
              <option value="python">Python</option>
              <option value="java">Java</option>
              <option value="javascript">JavaScript</option>
            </NativeSelect>
          </div>
          <div className="flex items-end">
            <Button
              onClick={onGenerate}
              disabled={!isAvailable || generate.isPending}
              title={!isAvailable && disabledReason ? disabledReason : undefined}
              className="w-full"
            >
              {generate.isPending ? '요청 중…' : '✨ 생성하기'}
            </Button>
          </div>
        </CardContent>
      </Card>

      {generate.isError && <EnvelopeError error={generate.error} />}

      {jobId && (
        <AsyncJobProgress
          job={job.query.data}
          elapsedMs={job.elapsedMs}
          isTimeout={job.isTimeout}
          label="AI 문제 생성"
        />
      )}

      {preview && (
        <Card>
          <CardHeader>
            <CardTitle>📝 Preview</CardTitle>
          </CardHeader>
          <CardContent className="space-y-3">
            <div className="flex flex-wrap items-center gap-2">
              <h3 className="text-lg font-semibold">{preview.preview.title}</h3>
              <Badge variant="outline">{preview.preview.difficulty}</Badge>
              {(preview.preview.suggestedTagSlugs ?? []).map((s) => (
                <Badge key={s} variant="secondary">{s}</Badge>
              ))}
            </div>
            <MarkdownView source={preview.preview.descriptionMd} />
            {preview.preview.examples && preview.preview.examples.length > 0 && (
              <div className="grid grid-cols-1 gap-2 md:grid-cols-2">
                {preview.preview.examples.map((e, i) => (
                  <div key={i} className="rounded border bg-background/50 p-2 text-xs">
                    <div className="text-muted-foreground">입력</div>
                    <pre className="overflow-auto font-mono">{e.stdin}</pre>
                    <div className="mt-1 text-muted-foreground">출력</div>
                    <pre className="overflow-auto font-mono">{e.expectedStdout}</pre>
                  </div>
                ))}
              </div>
            )}
            {preview.preview.hiddenTestSummary && (
              <div className="text-xs text-muted-foreground">
                🔒 히든 케이스 {preview.preview.hiddenTestSummary.count}건 · 가중치{' '}
                {preview.preview.hiddenTestSummary.totalWeight}
              </div>
            )}
            <div className="flex gap-2">
              <Button onClick={onRegister} disabled={create.isPending}>
                {create.isPending ? '등록 중…' : '✓ 내 문제집에 추가'}
              </Button>
            </div>
            {create.isError && <EnvelopeError error={create.error} />}
          </CardContent>
        </Card>
      )}
    </div>
  );
}
