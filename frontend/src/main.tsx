import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider } from 'react-router-dom';
import { queryClient } from '@/lib/queryClient';
import { router } from '@/routes';
import { ToastProvider } from '@/components/ui/toast';
import { useUiStore } from '@/stores/uiStore';
import './styles/globals.css';

function ThemeSync() {
  const theme = useUiStore((s) => s.theme);
  document.documentElement.classList.toggle('dark', theme === 'dark');
  return null;
}

const root = document.getElementById('root');
if (!root) throw new Error('Root element not found');

createRoot(root).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <ToastProvider>
        <ThemeSync />
        <RouterProvider router={router} />
      </ToastProvider>
    </QueryClientProvider>
  </StrictMode>,
);
