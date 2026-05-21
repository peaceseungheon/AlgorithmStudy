import { useQuery, type UseQueryResult } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { apiClient } from '@/lib/apiClient';
import { nextInterval, POLL_TIMEOUT_MS } from '@/lib/jobPolling';
import type { JobStatus } from '@/types/domain';

interface UseJobPollingResult {
  query: UseQueryResult<JobStatus, Error>;
  isTimeout: boolean;
  elapsedMs: number;
}

export function useJobPolling(jobId: string | undefined | null): UseJobPollingResult {
  const startRef = useRef<number | null>(null);
  const [isTimeout, setIsTimeout] = useState(false);
  const [, forceTick] = useState(0);

  useEffect(() => {
    if (!jobId) {
      startRef.current = null;
      setIsTimeout(false);
      return;
    }
    startRef.current = Date.now();
    setIsTimeout(false);
    const timer = window.setInterval(() => forceTick((n) => n + 1), 500);
    return () => window.clearInterval(timer);
  }, [jobId]);

  const query = useQuery<JobStatus, Error>({
    queryKey: ['jobs', jobId],
    enabled: !!jobId,
    queryFn: () => apiClient.get<JobStatus>(`/jobs/${jobId}`),
    refetchInterval: (q) => {
      const data = q.state.data;
      if (!data) return 1000;
      if (data.status === 'SUCCEEDED' || data.status === 'FAILED') return false;
      if (startRef.current === null) startRef.current = Date.now();
      const elapsed = Date.now() - startRef.current;
      if (elapsed > POLL_TIMEOUT_MS) {
        if (!isTimeout) setIsTimeout(true);
        return false;
      }
      return nextInterval(elapsed);
    },
    refetchIntervalInBackground: false,
    gcTime: 60_000,
  });

  const elapsedMs = startRef.current ? Date.now() - startRef.current : 0;

  return { query, isTimeout, elapsedMs };
}
