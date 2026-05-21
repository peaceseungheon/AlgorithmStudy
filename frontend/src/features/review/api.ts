import { apiClient } from '@/lib/apiClient';
import type {
  Rating,
  ReviewCardDetail,
  ReviewCardSummary,
  ReviewRateResult,
} from '@/types/domain';

export interface RateRequest {
  rating: Rating;
  attemptId?: string;
}

export const reviewApi = {
  queue: (limit = 50) =>
    apiClient.get<ReviewCardSummary[]>('/review/queue', { limit }),
  get: (cardId: string) => apiClient.get<ReviewCardDetail>(`/review/cards/${cardId}`),
  rate: (cardId: string, req: RateRequest) =>
    apiClient.post<ReviewRateResult>(`/review/cards/${cardId}/rate`, req),
};
