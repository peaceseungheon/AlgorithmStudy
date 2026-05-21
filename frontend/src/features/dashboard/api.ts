import { apiClient } from '@/lib/apiClient';
import type { DashboardToday } from '@/types/domain';

export const dashboardApi = {
  today: () => apiClient.get<DashboardToday>('/dashboard/today'),
};
