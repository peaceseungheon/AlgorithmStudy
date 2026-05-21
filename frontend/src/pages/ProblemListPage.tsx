import { Link, useSearchParams } from 'react-router-dom';
import { Card, CardContent } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { NativeSelect } from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import { EnvelopeError } from '@/components/feedback/EnvelopeError';
import { useProblemList } from '@/features/problems/hooks/useProblems';
import type { Difficulty, ProblemSource } from '@/types/domain';

const DIFFICULTIES: Difficulty[] = ['EASY', 'MEDIUM', 'HARD'];
const SOURCES: (ProblemSource | '')[] = ['', 'MANUAL', 'AI_GENERATED', 'IMPORTED'];

export default function ProblemListPage() {
  const [params, setParams] = useSearchParams();

  const difficulty = (params.get('difficulty') as Difficulty | null) ?? undefined;
  const source = (params.get('source') as ProblemSource | null) ?? undefined;
  const q = params.get('q') ?? '';
  const page = Number(params.get('page') ?? 0);
  const size = Number(params.get('size') ?? 20);
  const tag = params.getAll('tag');

  const { data, isLoading, error } = useProblemList({
    difficulty,
    source,
    q: q || undefined,
    page,
    size,
    tag: tag.length > 0 ? tag : undefined,
  });

  function setParam(key: string, value: string | undefined) {
    const next = new URLSearchParams(params);
    if (value === undefined || value === '') next.delete(key);
    else next.set(key, value);
    next.set('page', '0');
    setParams(next);
  }

  return (
    <div className="space-y-4">
      <header className="flex items-center justify-between">
        <h1 className="text-2xl font-bold">문제 목록</h1>
        <div className="flex gap-2">
          <Button variant="outline" asChild>
            <Link to="/problems/new">+ 수동 등록</Link>
          </Button>
          <Button asChild>
            <Link to="/problems/generate">✨ AI 생성</Link>
          </Button>
        </div>
      </header>

      <Card>
        <CardContent className="grid grid-cols-1 gap-3 p-4 md:grid-cols-3">
          <div>
            <label className="text-xs font-medium">난이도</label>
            <NativeSelect
              value={difficulty ?? ''}
              onChange={(e) => setParam('difficulty', e.target.value || undefined)}
            >
              <option value="">전체</option>
              {DIFFICULTIES.map((d) => (
                <option key={d} value={d}>{d}</option>
              ))}
            </NativeSelect>
          </div>
          <div>
            <label className="text-xs font-medium">Source</label>
            <NativeSelect
              value={source ?? ''}
              onChange={(e) => setParam('source', e.target.value || undefined)}
            >
              {SOURCES.map((s) => (
                <option key={s} value={s}>{s || '전체'}</option>
              ))}
            </NativeSelect>
          </div>
          <div>
            <label className="text-xs font-medium">제목 검색</label>
            <Input
              placeholder="검색어"
              defaultValue={q}
              onBlur={(e) => setParam('q', e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter') setParam('q', (e.target as HTMLInputElement).value);
              }}
            />
          </div>
        </CardContent>
      </Card>

      {isLoading && (
        <div className="space-y-2">
          {Array.from({ length: 5 }).map((_, i) => <Skeleton key={i} className="h-12" />)}
        </div>
      )}
      {error && <EnvelopeError error={error} />}

      {data && data.length === 0 && (
        <Card>
          <CardContent className="p-8 text-center text-muted-foreground">
            조건에 맞는 문제가 없어요. 새 문제를 등록하거나 AI에게 생성을 요청해 보세요.
          </CardContent>
        </Card>
      )}

      {data && data.length > 0 && (
        <div className="overflow-hidden rounded-md border">
          <table className="w-full text-sm">
            <thead className="bg-muted/50 text-left">
              <tr>
                <th className="px-3 py-2">제목</th>
                <th className="px-3 py-2">난이도</th>
                <th className="px-3 py-2">태그</th>
                <th className="px-3 py-2">내 상태</th>
                <th className="px-3 py-2">카드</th>
              </tr>
            </thead>
            <tbody>
              {data.map((p) => (
                <tr key={p.id} className="border-t hover:bg-accent/40">
                  <td className="px-3 py-2">
                    <Link to={`/problems/${p.id}`} className="hover:underline">
                      {p.title}
                    </Link>
                  </td>
                  <td className="px-3 py-2">
                    <Badge variant="outline">{p.difficulty}</Badge>
                  </td>
                  <td className="px-3 py-2">
                    <div className="flex flex-wrap gap-1">
                      {p.tags.map((t) => (
                        <Badge key={t.id} variant="secondary">{t.slug}</Badge>
                      ))}
                    </div>
                  </td>
                  <td className="px-3 py-2 text-muted-foreground">
                    {p.userBestStatus ?? '-'}
                  </td>
                  <td className="px-3 py-2">{p.hasReviewCard ? '🔁' : '-'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      <div className="flex items-center justify-between text-sm">
        <Button
          variant="outline"
          size="sm"
          disabled={page === 0}
          onClick={() => setParam('page', String(Math.max(0, page - 1)))}
        >
          ◀ 이전
        </Button>
        <span>페이지 {page + 1}</span>
        <Button
          variant="outline"
          size="sm"
          disabled={!data || data.length < size}
          onClick={() => setParam('page', String(page + 1))}
        >
          다음 ▶
        </Button>
      </div>
    </div>
  );
}
