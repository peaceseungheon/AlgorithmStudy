import { Link } from 'react-router-dom';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { EnvelopeError } from '@/components/feedback/EnvelopeError';
import { useDashboardToday } from '@/features/dashboard/hooks/useDashboard';
import { useAuthStore } from '@/stores/authStore';

export default function DashboardPage() {
  const user = useAuthStore((s) => s.user);
  const { data, isLoading, error } = useDashboardToday();

  return (
    <div className="space-y-6">
      <header>
        <h1 className="text-2xl font-bold">
          안녕하세요{user ? `, ${user.displayName} 님` : ''}
        </h1>
        <p className="text-sm text-muted-foreground">
          오늘은 {new Date().toLocaleDateString('ko-KR', { year: 'numeric', month: '2-digit', day: '2-digit' })}
        </p>
      </header>

      {isLoading && (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
          <Skeleton className="h-40" />
          <Skeleton className="h-40" />
          <Skeleton className="h-40" />
        </div>
      )}

      {error && <EnvelopeError error={error} />}

      {data && (
        <>
          <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
            <Card>
              <CardHeader>
                <CardTitle>📚 오늘의 복습 큐</CardTitle>
              </CardHeader>
              <CardContent className="space-y-3">
                <div className="text-3xl font-bold">{data.todayQueue.totalDue}장</div>
                <ul className="space-y-1 text-sm">
                  {data.todayQueue.preview.slice(0, 3).map((c) => (
                    <li key={c.cardId} className="truncate text-muted-foreground">
                      · {c.problemTitle}
                    </li>
                  ))}
                </ul>
                <Button asChild className="w-full">
                  <Link to="/review" autoFocus>
                    ▶ 복습 시작
                  </Link>
                </Button>
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle>❗ 어제 미해결</CardTitle>
              </CardHeader>
              <CardContent className="space-y-2">
                <div className="text-3xl font-bold">{data.yesterdayUnsolved.length}문제</div>
                <ul className="space-y-1 text-sm">
                  {data.yesterdayUnsolved.slice(0, 3).map((p) => (
                    <li key={p.id} className="truncate text-muted-foreground">
                      · {p.title}
                    </li>
                  ))}
                </ul>
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle>✨ 추천 신규</CardTitle>
              </CardHeader>
              <CardContent className="space-y-2">
                <div className="text-3xl font-bold">{data.recommendedNew.length}선</div>
                <ul className="space-y-1 text-sm">
                  {data.recommendedNew.slice(0, 3).map((r) => (
                    <li key={r.problem.id} className="truncate text-muted-foreground">
                      · <Link to={`/problems/${r.problem.id}`} className="hover:underline">{r.problem.title}</Link>
                      <span className="text-xs"> — {r.reason}</span>
                    </li>
                  ))}
                </ul>
              </CardContent>
            </Card>
          </div>

          <Card>
            <CardHeader>
              <CardTitle>오늘 진척률</CardTitle>
            </CardHeader>
            <CardContent>
              <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
                <Stat label="풀이" value={`${data.progress.solvedToday}`} />
                <Stat label="복습" value={`${data.progress.reviewedToday}`} />
                <Stat label="연속" value={`🔥 ${data.progress.streakDays}일`} />
                <Stat
                  label="목표 시간"
                  value={
                    data.progress.goalMinutes != null
                      ? `${data.progress.elapsedMinutes ?? 0}/${data.progress.goalMinutes}분`
                      : '미설정'
                  }
                />
              </div>
            </CardContent>
          </Card>
        </>
      )}
    </div>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div>
      <div className="text-xs text-muted-foreground">{label}</div>
      <div className="text-lg font-semibold">{value}</div>
    </div>
  );
}
