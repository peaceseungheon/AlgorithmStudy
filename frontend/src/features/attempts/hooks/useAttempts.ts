import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { attemptsApi, type AttemptListQuery, type HintRequest } from '../api';
import type { AttemptSubmitRequest } from '@/types/domain';

export function useSubmitAttempt() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (req: AttemptSubmitRequest) => attemptsApi.submit(req),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['attempts'] });
    },
  });
}

export function useAttempt(id: string | undefined) {
  return useQuery({
    queryKey: ['attempts', id],
    queryFn: () => attemptsApi.get(id!),
    enabled: !!id,
  });
}

export function useAttemptList(query: AttemptListQuery) {
  return useQuery({
    queryKey: ['attempts', query],
    queryFn: () => attemptsApi.list(query),
  });
}

export function useRequestAiReview() {
  return useMutation({
    mutationFn: (attemptId: string) => attemptsApi.requestReview(attemptId),
  });
}

export function useRequestAiHint() {
  return useMutation({
    mutationFn: (args: { attemptId: string; req: HintRequest }) =>
      attemptsApi.requestHint(args.attemptId, args.req),
  });
}
