export const POLL_INTERVALS_MS = [1000, 2000, 5000] as const;
export const POLL_TIMEOUT_MS = 60_000;

export function nextInterval(elapsedMs: number): number {
  if (elapsedMs < 1000) return POLL_INTERVALS_MS[0];
  if (elapsedMs < 5000) return POLL_INTERVALS_MS[1];
  return POLL_INTERVALS_MS[2];
}
