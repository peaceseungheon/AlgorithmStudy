import { apiClient } from '@/lib/apiClient';
import type { AiBudget } from '@/types/domain';

export const aiApi = {
  budget: () => apiClient.get<AiBudget>('/ai/budget'),
};
