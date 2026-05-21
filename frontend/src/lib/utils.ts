import { clsx, type ClassValue } from 'clsx';
import { twMerge } from 'tailwind-merge';

export function cn(...inputs: ClassValue[]): string {
  return twMerge(clsx(inputs));
}

export function formatCents(cents: number): string {
  return `$${(cents / 100).toFixed(2)}`;
}

export function formatMs(ms: number | null | undefined): string {
  if (ms == null) return '-';
  if (ms < 1000) return `${ms}ms`;
  return `${(ms / 1000).toFixed(2)}s`;
}

export function formatKb(kb: number | null | undefined): string {
  if (kb == null) return '-';
  if (kb < 1024) return `${kb}KB`;
  return `${(kb / 1024).toFixed(1)}MB`;
}

export function relativeFromNow(iso: string): string {
  const target = new Date(iso).getTime();
  const diffMs = target - Date.now();
  const absSec = Math.abs(diffMs) / 1000;
  if (absSec < 60) return diffMs >= 0 ? '곧' : '방금';
  const minutes = absSec / 60;
  if (minutes < 60) return diffMs >= 0 ? `${Math.round(minutes)}분 후` : `${Math.round(minutes)}분 전`;
  const hours = minutes / 60;
  if (hours < 24) return diffMs >= 0 ? `${Math.round(hours)}시간 후` : `${Math.round(hours)}시간 전`;
  const days = hours / 24;
  return diffMs >= 0 ? `${Math.round(days)}일 후` : `${Math.round(days)}일 전`;
}
