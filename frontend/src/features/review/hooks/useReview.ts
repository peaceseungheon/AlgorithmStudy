import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { reviewApi, type RateRequest } from '../api';

export function useReviewQueue(limit = 50) {
  return useQuery({
    queryKey: ['review', 'queue'],
    queryFn: () => reviewApi.queue(limit),
    staleTime: 0,
  });
}

export function useReviewCard(cardId: string | undefined) {
  return useQuery({
    queryKey: ['review', 'card', cardId],
    queryFn: () => reviewApi.get(cardId!),
    enabled: !!cardId,
    staleTime: 5 * 60 * 1000,
  });
}

export function useRateCard() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (args: { cardId: string; req: RateRequest }) =>
      reviewApi.rate(args.cardId, args.req),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['review', 'queue'] });
      qc.invalidateQueries({ queryKey: ['dashboard', 'today'] });
    },
  });
}
