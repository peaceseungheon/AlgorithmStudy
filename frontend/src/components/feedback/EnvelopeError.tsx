import { ApiError } from '@/lib/apiClient';

interface Props {
  error: unknown;
  className?: string;
}

export function EnvelopeError({ error, className }: Props) {
  if (error instanceof ApiError) {
    return (
      <div
        role="alert"
        className={`rounded-md border border-destructive/40 bg-destructive/10 px-4 py-3 text-sm text-destructive-foreground ${className ?? ''}`}
      >
        <div className="font-semibold">⚠ {error.message}</div>
        <div className="text-xs opacity-80">코드: {error.code}</div>
      </div>
    );
  }
  const message = error instanceof Error ? error.message : String(error);
  return (
    <div
      role="alert"
      className={`rounded-md border border-destructive/40 bg-destructive/10 px-4 py-3 text-sm text-destructive-foreground ${className ?? ''}`}
    >
      <div className="font-semibold">⚠ 오류가 발생했습니다</div>
      <div className="text-xs opacity-80">{message}</div>
    </div>
  );
}
