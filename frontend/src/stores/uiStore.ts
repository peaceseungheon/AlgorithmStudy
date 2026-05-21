import { create } from 'zustand';
import { persist, createJSONStorage } from 'zustand/middleware';

type Theme = 'light' | 'dark';

interface UiState {
  theme: Theme;
  hotkeysEnabled: boolean;
  sidebarCollapsed: boolean;
  setTheme: (theme: Theme) => void;
  toggleHotkeys: () => void;
  toggleSidebar: () => void;
}

export const useUiStore = create<UiState>()(
  persist(
    (set) => ({
      theme: 'light',
      hotkeysEnabled: true,
      sidebarCollapsed: false,
      setTheme: (theme) => set({ theme }),
      toggleHotkeys: () => set((s) => ({ hotkeysEnabled: !s.hotkeysEnabled })),
      toggleSidebar: () => set((s) => ({ sidebarCollapsed: !s.sidebarCollapsed })),
    }),
    {
      name: 'algostudy.ui',
      storage: createJSONStorage(() => localStorage),
    },
  ),
);
