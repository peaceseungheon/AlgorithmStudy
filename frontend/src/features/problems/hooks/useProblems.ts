import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { problemsApi, type ProblemListQuery } from '../api';
import type {
  AiGenerateProblemRequest,
  ProblemCreateRequest,
} from '@/types/domain';

export function useProblemList(query: ProblemListQuery) {
  return useQuery({
    queryKey: ['problems', query],
    queryFn: () => problemsApi.list(query),
    staleTime: 30_000,
  });
}

export function useProblem(id: string | undefined) {
  return useQuery({
    queryKey: ['problems', id],
    queryFn: () => problemsApi.get(id!),
    enabled: !!id,
    staleTime: 5 * 60 * 1000,
  });
}

export function useCreateProblem() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (req: ProblemCreateRequest) => problemsApi.create(req),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['problems'] });
    },
  });
}

export function useGenerateProblem() {
  return useMutation({
    mutationFn: (req: AiGenerateProblemRequest) => problemsApi.generate(req),
  });
}
