import { Link, NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useHotkeys } from 'react-hotkeys-hook';
import { useEffect, useState } from 'react';
import { Button } from '@/components/ui/button';
import { BudgetBadge } from '@/features/ai/components/BudgetBadge';
import { useAuthStore } from '@/stores/authStore';
import { useLogout } from '@/features/auth/hooks/useAuth';
import { useUiStore } from '@/stores/uiStore';

const NAV = [
  { to: '/', label: '대시보드', shortcut: 'g d' },
  { to: '/problems', label: '문제', shortcut: 'g p' },
  { to: '/review', label: '복습', shortcut: 'g r' },
  { to: '/problems/generate', label: 'AI 생성', shortcut: 'g n' },
] as const;

export function Layout() {
  const navigate = useNavigate();
  const user = useAuthStore((s) => s.user);
  const logout = useLogout();
  const hotkeysEnabled = useUiStore((s) => s.hotkeysEnabled);
  const [gPending, setGPending] = useState(false);

  useHotkeys(
    'g',
    () => {
      if (!hotkeysEnabled) return;
      setGPending(true);
      window.setTimeout(() => setGPending(false), 1500);
    },
    { enabled: hotkeysEnabled },
    [hotkeysEnabled],
  );

  useEffect(() => {
    if (!gPending) return;
    function onKey(e: KeyboardEvent) {
      if (!hotkeysEnabled) return;
      const target = e.target as HTMLElement | null;
      if (target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.isContentEditable)) {
        return;
      }
      const map: Record<string, string> = {
        d: '/',
        p: '/problems',
        r: '/review',
        n: '/problems/generate',
        s: '/settings',
      };
      const dest = map[e.key];
      if (dest) {
        e.preventDefault();
        setGPending(false);
        navigate(dest);
      }
    }
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [gPending, hotkeysEnabled, navigate]);

  return (
    <div className="flex min-h-screen flex-col bg-background">
      <header className="sticky top-0 z-40 border-b bg-card/80 backdrop-blur">
        <div className="mx-auto flex h-14 max-w-7xl items-center gap-4 px-4">
          <Link to="/" className="text-lg font-bold tracking-tight">
            AlgoStudy
          </Link>
          <nav className="flex items-center gap-1">
            {NAV.map((n) => (
              <NavLink
                key={n.to}
                to={n.to}
                end={n.to === '/'}
                className={({ isActive }) =>
                  `rounded-md px-3 py-1.5 text-sm transition ${
                    isActive
                      ? 'bg-secondary text-secondary-foreground'
                      : 'text-muted-foreground hover:text-foreground'
                  }`
                }
                title={`단축키: ${n.shortcut}`}
              >
                {n.label}
              </NavLink>
            ))}
          </nav>
          <div className="ml-auto flex items-center gap-3">
            <BudgetBadge />
            {user && <span className="text-sm text-muted-foreground">{user.displayName}</span>}
            <Button variant="outline" size="sm" onClick={() => logout.mutate()}>
              로그아웃
            </Button>
          </div>
        </div>
      </header>
      <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-6">
        <Outlet />
      </main>
      <footer className="border-t bg-card/40">
        <div className="mx-auto flex max-w-7xl items-center justify-between px-4 py-3 text-xs text-muted-foreground">
          <span>단축키: ⌘+Enter 제출 · g+p 문제 · g+r 복습 · g+d 대시보드</span>
          <span>AlgoStudy MVP</span>
        </div>
      </footer>
    </div>
  );
}
