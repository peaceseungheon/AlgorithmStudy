import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import type { AiHintResult } from '@/types/domain';

interface Props {
  hints: AiHintResult[];
  onRequestNext: (level: 1 | 2 | 3) => void;
  disabled?: boolean;
  disabledReason?: string | null;
  isLoading?: boolean;
}

export function HintPanel({ hints, onRequestNext, disabled, disabledReason, isLoading }: Props) {
  const lastLevel = hints.length === 0 ? 0 : Math.max(...hints.map((h) => h.level));
  const nextLevel = (lastLevel + 1) as 1 | 2 | 3;

  return (
    <div className="space-y-2 rounded-md border bg-card p-3">
      <h4 className="text-sm font-semibold">💡 AI 힌트</h4>
      {hints.length === 0 ? (
        <p className="text-xs text-muted-foreground">
          1단계(접근법) → 2단계(자료구조) → 3단계(의사코드) 순서로 받을 수 있어요.
        </p>
      ) : (
        <ul className="space-y-1 text-sm">
          {hints.map((h) => (
            <li key={h.level} className="rounded border bg-background/50 p-2">
              <Badge variant="secondary">단계 {h.level}</Badge>
              <p className="mt-1 whitespace-pre-wrap">{h.text}</p>
            </li>
          ))}
        </ul>
      )}
      {nextLevel <= 3 && (
        <Button
          size="sm"
          variant="outline"
          onClick={() => onRequestNext(nextLevel)}
          disabled={disabled || isLoading}
          title={disabled && disabledReason ? disabledReason : undefined}
        >
          {isLoading ? '요청 중…' : `${nextLevel}단계 힌트 받기`}
        </Button>
      )}
    </div>
  );
}
