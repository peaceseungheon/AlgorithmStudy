import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { aiApi } from '../api';
import { useBudgetStore } from '@/stores/budgetStore';

export function useAiBudget() {
  const setBudget = useBudgetStore((s) => s.setBudget);
  const q = useQuery({
    queryKey: ['ai', 'budget'],
    queryFn: () => aiApi.budget(),
    staleTime: 10_000,
  });
  useEffect(() => {
    if (q.data) setBudget(q.data);
  }, [q.data, setBudget]);
  return q;
}

export function useBudgetGuard() {
  const isAvailable = useBudgetStore((s) => s.isAvailable());
  const level = useBudgetStore((s) => s.level());
  const budget = useBudgetStore((s) => s.budget);
  return {
    isAvailable,
    level,
    budget,
    disabledReason: isAvailable
      ? null
      : '오늘의 AI 예산을 모두 사용했어요 (00:00 KST 초기화)',
  };
}
