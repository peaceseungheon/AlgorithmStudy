import { Badge } from '@/components/ui/badge';
import { useAiBudget, useBudgetGuard } from '../hooks/useAiBudget';
import { formatCents } from '@/lib/utils';

export function BudgetBadge() {
  useAiBudget();
  const { budget, level } = useBudgetGuard();

  if (!budget) {
    return (
      <Badge variant="outline" aria-label="AI 예산 로딩 중">
        AI: -- / --
      </Badge>
    );
  }

  const variant = level === 'red' ? 'destructive' : level === 'yellow' ? 'warning' : 'success';
  const icon = level === 'red' ? '🔴' : level === 'yellow' ? '🟡' : '🟢';

  return (
    <Badge
      variant={variant}
      aria-label={`AI 예산: ${formatCents(budget.usedCents)} / ${formatCents(budget.dailyLimitCents)}`}
      title={`사용 ${budget.percentUsed.toFixed(0)}% · 초기화 ${new Date(budget.resetAt).toLocaleString('ko-KR')}`}
    >
      {icon} AI: {formatCents(budget.usedCents)} / {formatCents(budget.dailyLimitCents)}
    </Badge>
  );
}
