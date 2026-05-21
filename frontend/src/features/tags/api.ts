import { apiClient } from '@/lib/apiClient';
import type { Tag } from '@/types/domain';

export const tagsApi = {
  list: () => apiClient.get<Tag[]>('/tags'),
};
