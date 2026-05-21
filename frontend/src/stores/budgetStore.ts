import { create } from 'zustand';
import { persist, createJSONStorage } from 'zustand/middleware';
import type { AiBudget } from '@/types/domain';

type Level = 'green' | 'yellow' | 'red';

interface BudgetState {
  budget: AiBudget | null;
  setBudget: (budget: AiBudget) => void;
  markUnavailable: () => void;
  isAvailable: () => boolean;
  level: () => Level;
}

export const useBudgetStore = create<BudgetState>()(
  persist(
    (set, get) => ({
      budget: null,
      setBudget: (budget) => set({ budget }),
      markUnavailable: () =>
        set((prev) => ({
          budget: prev.budget
            ? { ...prev.budget, available: false, percentUsed: 100 }
            : prev.budget,
        })),
      isAvailable: () => get().budget?.available ?? true,
      level: () => {
        const p = get().budget?.percentUsed ?? 0;
        if (p >= 100) return 'red';
        if (p >= 80) return 'yellow';
        return 'green';
      },
    }),
    {
      name: 'algostudy.budget',
      storage: createJSONStorage(() => localStorage),
    },
  ),
);
