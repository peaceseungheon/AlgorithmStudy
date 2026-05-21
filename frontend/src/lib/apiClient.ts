import axios, { AxiosError, AxiosInstance } from 'axios';
import { useAuthStore } from '@/stores/authStore';
import { useBudgetStore } from '@/stores/budgetStore';

export interface ApiErrorDetails {
  [key: string]: unknown;
}

export class ApiError extends Error {
  constructor(
    public code: string,
    message: string,
    public status: number,
    public details?: ApiErrorDetails,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

interface SuccessEnvelope<T> {
  success: true;
  data: T;
  meta?: Record<string, unknown>;
}

interface ErrorEnvelope {
  success: false;
  error: {
    code: string;
    message: string;
    details?: ApiErrorDetails;
  };
}

type Envelope<T> = SuccessEnvelope<T> | ErrorEnvelope;

const baseURL =
  (import.meta.env.VITE_API_BASE_URL as string | undefined) ?? '/api';

const raw: AxiosInstance = axios.create({
  baseURL,
  withCredentials: true,
  headers: {
    'Content-Type': 'application/json',
  },
});

raw.interceptors.request.use((config) => {
  const token = useAuthStore.getState().accessToken;
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

raw.interceptors.response.use(
  (response) => response,
  (error: AxiosError<ErrorEnvelope>) => {
    if (!error.response) {
      throw new ApiError('NETWORK_ERROR', '네트워크 오류가 발생했습니다', 0);
    }
    const { status, data } = error.response;
    if (status === 401) {
      useAuthStore.getState().clear();
    }
    if (status === 402 && data?.error?.code === 'LLM_BUDGET_EXCEEDED') {
      useBudgetStore.getState().markUnavailable();
    }
    const payload = data?.error;
    throw new ApiError(
      payload?.code ?? 'UNKNOWN_ERROR',
      payload?.message ?? '요청을 처리하지 못했습니다',
      status,
      payload?.details,
    );
  },
);

function unwrap<T>(envelope: Envelope<T>, status: number): T {
  if (envelope.success) {
    return envelope.data;
  }
  throw new ApiError(envelope.error.code, envelope.error.message, status, envelope.error.details);
}

export const apiClient = {
  async get<T>(path: string, params?: Record<string, unknown>): Promise<T> {
    const res = await raw.get<Envelope<T>>(path, { params });
    return unwrap<T>(res.data, res.status);
  },
  async post<T>(path: string, body?: unknown): Promise<T> {
    const res = await raw.post<Envelope<T>>(path, body);
    return unwrap<T>(res.data, res.status);
  },
  async put<T>(path: string, body?: unknown): Promise<T> {
    const res = await raw.put<Envelope<T>>(path, body);
    return unwrap<T>(res.data, res.status);
  },
  async delete<T = void>(path: string): Promise<T> {
    const res = await raw.delete<Envelope<T>>(path);
    if (res.status === 204) return undefined as T;
    return unwrap<T>(res.data, res.status);
  },
};

export const rawClient = raw;
