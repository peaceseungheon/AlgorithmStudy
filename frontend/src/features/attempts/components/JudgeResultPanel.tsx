import { Badge } from '@/components/ui/badge';
import type { AttemptCaseResult, AttemptStatus, AttemptSummary } from '@/types/domain';
import { formatKb, formatMs } from '@/lib/utils';

interface Props {
  result?: AttemptSummary;
  cases?: AttemptCaseResult[];
}

const STATUS_LABEL: Record<AttemptStatus, string> = {
  SUBMITTED: '대기',
  JUDGING: '채점 중',
  ACCEPTED: 'ACCEPTED',
  WRONG_ANSWER: 'WRONG ANSWER',
  TIME_LIMIT: 'TIME LIMIT',
  MEMORY_LIMIT: 'MEMORY LIMIT',
  RUNTIME_ERROR: 'RUNTIME ERROR',
  COMPILE_ERROR: 'COMPILE ERROR',
  SYSTEM_ERROR: 'SYSTEM ERROR',
};

function statusBadgeVariant(status: AttemptStatus): 'success' | 'destructive' | 'warning' | 'secondary' {
  if (status === 'ACCEPTED') return 'success';
  if (status === 'TIME_LIMIT' || status === 'MEMORY_LIMIT') return 'warning';
  if (status === 'COMPILE_ERROR' || status === 'SYSTEM_ERROR') return 'secondary';
  return 'destructive';
}

function statusIcon(status: AttemptStatus): string {
  if (status === 'ACCEPTED') return '✅';
  if (status === 'TIME_LIMIT') return '⏱';
  if (status === 'MEMORY_LIMIT') return '💾';
  if (status === 'COMPILE_ERROR') return '⚠';
  return '❌';
}

export function JudgeResultPanel({ result, cases }: Props) {
  if (!result) return null;

  return (
    <div
      role="status"
      aria-live="polite"
      className="rounded-md border bg-card px-4 py-3"
    >
      <div className="flex items-center justify-between">
        <div className="flex items-center gap-2">
          <span aria-hidden>{statusIcon(result.status)}</span>
          <Badge variant={statusBadgeVariant(result.status)}>
            {STATUS_LABEL[result.status]}
          </Badge>
          {result.passedCases != null && result.totalCases != null && (
            <span className="text-sm">
              {result.passedCases}/{result.totalCases} 케이스
            </span>
          )}
        </div>
        <div className="text-xs text-muted-foreground">
          런타임 {formatMs(result.runtimeMsMax)} · 메모리 {formatKb(result.memoryKbMax)}
        </div>
      </div>
      {cases && cases.length > 0 && (
        <ul className="mt-3 space-y-1 text-sm">
          {cases.map((c) => (
            <li
              key={c.index}
              className="flex items-center justify-between rounded border bg-background/50 px-2 py-1"
            >
              <div className="flex items-center gap-2">
                <span aria-hidden>{c.hidden ? '🔒' : c.verdict === 'AC' ? '✅' : '❌'}</span>
                <span className="font-mono text-xs">#{c.index + 1}</span>
                <Badge variant={c.verdict === 'AC' ? 'success' : 'destructive'}>
                  {c.verdict}
                </Badge>
              </div>
              <div className="text-xs text-muted-foreground">
                {formatMs(c.runtimeMs)} · {formatKb(c.memoryKb)}
              </div>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
