import { describe, expect, it } from 'vitest';
import { nextInterval, POLL_INTERVALS_MS, POLL_TIMEOUT_MS } from './jobPolling';

describe('jobPolling backoff', () => {
  it('uses 1s for elapsed < 1s', () => {
    expect(nextInterval(0)).toBe(POLL_INTERVALS_MS[0]);
    expect(nextInterval(500)).toBe(POLL_INTERVALS_MS[0]);
  });

  it('uses 2s for 1s..5s elapsed', () => {
    expect(nextInterval(1000)).toBe(POLL_INTERVALS_MS[1]);
    expect(nextInterval(4999)).toBe(POLL_INTERVALS_MS[1]);
  });

  it('uses 5s for >= 5s elapsed', () => {
    expect(nextInterval(5000)).toBe(POLL_INTERVALS_MS[2]);
    expect(nextInterval(60_000)).toBe(POLL_INTERVALS_MS[2]);
  });

  it('exposes 60s timeout constant', () => {
    expect(POLL_TIMEOUT_MS).toBe(60_000);
  });
});
