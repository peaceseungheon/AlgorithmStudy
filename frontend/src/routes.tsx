import { lazy, Suspense } from 'react';
import { createBrowserRouter, Outlet } from 'react-router-dom';
import { Layout } from '@/components/layout/Layout';
import { RequireAuth } from '@/features/auth/components/RequireAuth';
import { Skeleton } from '@/components/ui/skeleton';

const DashboardPage = lazy(() => import('@/pages/DashboardPage'));
const ProblemListPage = lazy(() => import('@/pages/ProblemListPage'));
const ProblemDetailPage = lazy(() => import('@/pages/ProblemDetailPage'));
const ProblemGeneratePage = lazy(() => import('@/pages/ProblemGeneratePage'));
const ReviewQueuePage = lazy(() => import('@/pages/ReviewQueuePage'));
const ReviewCardPage = lazy(() => import('@/pages/ReviewCardPage'));
const LoginPage = lazy(() => import('@/pages/LoginPage'));
const NotFoundPage = lazy(() => import('@/pages/NotFoundPage'));

function PageFallback() {
  return (
    <div className="space-y-3 p-6">
      <Skeleton className="h-8 w-1/3" />
      <Skeleton className="h-32" />
    </div>
  );
}

function ProtectedShell() {
  return (
    <RequireAuth>
      <Layout />
    </RequireAuth>
  );
}

function SuspenseOutlet() {
  return (
    <Suspense fallback={<PageFallback />}>
      <Outlet />
    </Suspense>
  );
}

export const router = createBrowserRouter([
  {
    path: '/login',
    element: (
      <Suspense fallback={<PageFallback />}>
        <LoginPage />
      </Suspense>
    ),
  },
  {
    element: <ProtectedShell />,
    children: [
      {
        element: <SuspenseOutlet />,
        children: [
          { path: '/', element: <DashboardPage /> },
          { path: '/problems', element: <ProblemListPage /> },
          { path: '/problems/generate', element: <ProblemGeneratePage /> },
          { path: '/problems/:problemId', element: <ProblemDetailPage /> },
          { path: '/review', element: <ReviewQueuePage /> },
          { path: '/review/cards/:cardId', element: <ReviewCardPage /> },
        ],
      },
    ],
  },
  {
    path: '*',
    element: (
      <Suspense fallback={<PageFallback />}>
        <NotFoundPage />
      </Suspense>
    ),
  },
]);
