import { createContext, useCallback, useContext, useMemo, useState } from 'react';
import { cn } from '@/lib/utils';

type ToastKind = 'info' | 'success' | 'error' | 'warning';

interface ToastItem {
  id: number;
  kind: ToastKind;
  title: string;
  description?: string;
  timeoutMs: number;
}

interface ToastContextValue {
  toast: (input: Omit<ToastItem, 'id' | 'timeoutMs'> & { timeoutMs?: number }) => void;
}

const ToastContext = createContext<ToastContextValue | null>(null);

export function ToastProvider({ children }: { children: React.ReactNode }) {
  const [items, setItems] = useState<ToastItem[]>([]);

  const toast = useCallback<ToastContextValue['toast']>((input) => {
    const id = Date.now() + Math.random();
    const item: ToastItem = {
      id,
      kind: input.kind,
      title: input.title,
      description: input.description,
      timeoutMs: input.timeoutMs ?? (input.kind === 'error' ? 6000 : 4000),
    };
    setItems((prev) => [...prev, item]);
    setTimeout(() => {
      setItems((prev) => prev.filter((it) => it.id !== id));
    }, item.timeoutMs);
  }, []);

  const value = useMemo(() => ({ toast }), [toast]);

  return (
    <ToastContext.Provider value={value}>
      {children}
      <div
        aria-live="polite"
        className="pointer-events-none fixed inset-x-0 bottom-4 z-[100] flex flex-col items-center gap-2 px-4"
      >
        {items.map((it) => (
          <div
            key={it.id}
            role={it.kind === 'error' ? 'alert' : 'status'}
            className={cn(
              'pointer-events-auto w-full max-w-md rounded-md border bg-card px-4 py-3 text-sm shadow-md',
              it.kind === 'success' && 'border-green-500/40',
              it.kind === 'error' && 'border-destructive/50',
              it.kind === 'warning' && 'border-yellow-500/50',
            )}
          >
            <div className="font-semibold">{it.title}</div>
            {it.description && (
              <div className="mt-1 text-muted-foreground">{it.description}</div>
            )}
          </div>
        ))}
      </div>
    </ToastContext.Provider>
  );
}

export function useToast(): ToastContextValue {
  const ctx = useContext(ToastContext);
  if (!ctx) throw new Error('useToast must be used inside <ToastProvider>');
  return ctx;
}
