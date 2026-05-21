import { apiClient } from '@/lib/apiClient';
import type {
  AiGenerateProblemRequest,
  Difficulty,
  JobAcceptedAi,
  ProblemCreateRequest,
  ProblemDetail,
  ProblemSource,
  ProblemSummary,
} from '@/types/domain';

export interface ProblemListQuery {
  page?: number;
  size?: number;
  difficulty?: Difficulty;
  tag?: string[];
  source?: ProblemSource;
  q?: string;
}

export const problemsApi = {
  list: (query: ProblemListQuery = {}) =>
    apiClient.get<ProblemSummary[]>('/problems', query as Record<string, unknown>),
  get: (id: string) => apiClient.get<ProblemDetail>(`/problems/${id}`),
  create: (req: ProblemCreateRequest) => apiClient.post<ProblemDetail>('/problems', req),
  update: (id: string, req: ProblemCreateRequest) =>
    apiClient.put<ProblemDetail>(`/problems/${id}`, req),
  delete: (id: string) => apiClient.delete<void>(`/problems/${id}`),
  generate: (req: AiGenerateProblemRequest) =>
    apiClient.post<JobAcceptedAi>('/problems/ai-generate', req),
};
