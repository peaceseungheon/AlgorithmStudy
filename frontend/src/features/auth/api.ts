import { apiClient } from '@/lib/apiClient';
import type { UserProfile } from '@/types/domain';

export interface LoginRequest {
  email: string;
  password: string;
}

export interface LoginResponseData {
  user: UserProfile;
  accessToken?: string;
}

export const authApi = {
  login: (req: LoginRequest) => apiClient.post<LoginResponseData>('/auth/login', req),
  logout: () => apiClient.delete<void>('/auth/logout'),
  me: () => apiClient.get<UserProfile>('/me'),
};
