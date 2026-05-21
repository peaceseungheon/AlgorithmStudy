import { create } from 'zustand';
import { persist, createJSONStorage } from 'zustand/middleware';
import type { UserProfile } from '@/types/domain';

interface AuthState {
  accessToken: string | null;
  user: UserProfile | null;
  setSession: (token: string, user: UserProfile) => void;
  setUser: (user: UserProfile | null) => void;
  clear: () => void;
}

export const useAuthStore = create<AuthState>()(
  persist(
    (set) => ({
      accessToken: null,
      user: null,
      setSession: (accessToken, user) => set({ accessToken, user }),
      setUser: (user) => set({ user }),
      clear: () => set({ accessToken: null, user: null }),
    }),
    {
      name: 'algostudy.auth',
      storage: createJSONStorage(() => localStorage),
    },
  ),
);

export const selectIsAuthenticated = (state: AuthState): boolean =>
  state.user !== null;
