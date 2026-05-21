import type { JobStatus } from '@/types/domain';
import { cn } from '@/lib/utils';

interface Props {
  job?: JobStatus;
  elapsedMs: number;
  isTimeout?: boolean;
  label?: string;
}

const STATUS_LABEL: Record<JobStatus['status'], string> = {
  PENDING: '대기 중',
  RUNNING: '처리 중',
  SUCCEEDED: '완료',
  FAILED: '실패',
};

export function AsyncJobProgress({ job, elapsedMs, isTimeout, label }: Props) {
  if (isTimeout) {
    return (
      <div
        role="status"
        aria-live="polite"
        className="rounded-md border border-yellow-500/40 bg-yellow-50 px-4 py-3 text-sm text-yellow-900 dark:bg-yellow-900/20 dark:text-yellow-100"
      >
        ⚠ 응답이 지연되고 있어요. 상태를 다시 확인하거나 재시도해 주세요.
      </div>
    );
  }

  if (!job) {
    return (
      <div
        role="status"
        aria-live="polite"
        className="rounded-md border bg-card px-4 py-3 text-sm text-muted-foreground"
      >
        ⏳ {label ?? '잡 시작 대기 중'}… {(elapsedMs / 1000).toFixed(1)}s
      </div>
    );
  }

  if (job.status === 'PENDING' || job.status === 'RUNNING') {
    return (
      <div
        role="status"
        aria-live="polite"
        className="rounded-md border bg-card px-4 py-3 text-sm"
      >
        <div className="flex items-center justify-between">
          <span>
            ⏳ {label ?? STATUS_LABEL[job.status]}…
          </span>
          <span className="text-xs text-muted-foreground">
            {(elapsedMs / 1000).toFixed(1)}s 경과
          </span>
        </div>
      </div>
    );
  }

  if (job.status === 'FAILED') {
    return (
      <div
        role="alert"
        className={cn(
          'rounded-md border border-destructive/40 bg-destructive/10 px-4 py-3 text-sm text-destructive-foreground',
        )}
      >
        ❌ 실패: {job.error?.message ?? '알 수 없는 오류'}{' '}
        {job.error?.code ? <span className="text-xs">({job.error.code})</span> : null}
      </div>
    );
  }

  return null;
}
