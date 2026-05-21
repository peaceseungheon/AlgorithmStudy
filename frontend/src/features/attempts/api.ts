import { apiClient } from '@/lib/apiClient';
import type {
  AttemptDetail,
  AttemptStatus,
  AttemptSubmitRequest,
  AttemptSummary,
  JobAcceptedAi,
  JobAcceptedAttempt,
} from '@/types/domain';

export interface AttemptListQuery {
  problemId?: string;
  status?: AttemptStatus;
  page?: number;
  size?: number;
}

export interface HintRequest {
  hintLevel: 1 | 2 | 3;
  currentCode?: string;
}

export const attemptsApi = {
  submit: (req: AttemptSubmitRequest) =>
    apiClient.post<JobAcceptedAttempt>('/attempts', req),
  list: (query: AttemptListQuery = {}) =>
    apiClient.get<AttemptSummary[]>('/attempts', query as Record<string, unknown>),
  get: (id: string) => apiClient.get<AttemptDetail>(`/attempts/${id}`),
  requestReview: (attemptId: string) =>
    apiClient.post<JobAcceptedAi>(`/attempts/${attemptId}/ai-review`),
  requestHint: (attemptId: string, req: HintRequest) =>
    apiClient.post<JobAcceptedAi>(`/attempts/${attemptId}/ai-hint`, req),
};
