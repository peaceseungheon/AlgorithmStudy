import { Link, useNavigate } from 'react-router-dom';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { Skeleton } from '@/components/ui/skeleton';
import { EnvelopeError } from '@/components/feedback/EnvelopeError';
import { useReviewQueue } from '@/features/review/hooks/useReview';

export default function ReviewQueuePage() {
  const navigate = useNavigate();
  const { data, isLoading, error } = useReviewQueue();

  return (
    <div className="space-y-4">
      <header className="flex items-center justify-between">
        <h1 className="text-2xl font-bold">📚 오늘의 복습 큐</h1>
        {data && data.length > 0 && (
          <Button onClick={() => navigate(`/review/cards/${data[0]!.cardId}`)} autoFocus>
            ▶ 복습 시작
          </Button>
        )}
      </header>

      {isLoading && <Skeleton className="h-24" />}
      {error && <EnvelopeError error={error} />}
      {data && data.length === 0 && (
        <Card>
          <CardContent className="p-8 text-center text-muted-foreground">
            오늘 복습할 카드가 없어요. 새 문제를 풀어 카드를 만들어 보세요!
          </CardContent>
        </Card>
      )}

      <ul className="space-y-2">
        {(data ?? []).map((c) => (
          <li key={c.cardId}>
            <Card>
              <CardHeader className="pb-2">
                <CardTitle className="text-base">
                  <Link to={`/review/cards/${c.cardId}`} className="hover:underline">
                    {c.problemTitle}
                  </Link>
                </CardTitle>
              </CardHeader>
              <CardContent className="flex flex-wrap items-center gap-2 pt-0 text-xs">
                <Badge variant="outline">{c.difficulty}</Badge>
                <Badge variant="secondary">{c.state}</Badge>
                {(c.overdueDays ?? 0) > 0 && (
                  <Badge variant="warning">{c.overdueDays!.toFixed(0)}일 연체</Badge>
                )}
                <span className="ml-auto text-muted-foreground">
                  만료 {new Date(c.dueDate).toLocaleDateString('ko-KR')}
                </span>
              </CardContent>
            </Card>
          </li>
        ))}
      </ul>
    </div>
  );
}
