import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useHotkeys } from 'react-hotkeys-hook';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { Skeleton } from '@/components/ui/skeleton';
import { EnvelopeError } from '@/components/feedback/EnvelopeError';
import { MarkdownView } from '@/components/markdown/MarkdownView';
import {
  useRateCard,
  useReviewCard,
  useReviewQueue,
} from '@/features/review/hooks/useReview';
import { useUiStore } from '@/stores/uiStore';
import { useToast } from '@/components/ui/toast';
import type { Rating } from '@/types/domain';

const RATINGS: { key: '1' | '2' | '3' | '4'; rating: Rating; label: string; color: string }[] = [
  { key: '1', rating: 'AGAIN', label: 'Again', color: 'bg-red-500' },
  { key: '2', rating: 'HARD', label: 'Hard', color: 'bg-orange-500' },
  { key: '3', rating: 'GOOD', label: 'Good', color: 'bg-green-500' },
  { key: '4', rating: 'EASY', label: 'Easy', color: 'bg-blue-500' },
];

export default function ReviewCardPage() {
  const { cardId } = useParams<{ cardId: string }>();
  const navigate = useNavigate();
  const { toast } = useToast();
  const hotkeysEnabled = useUiStore((s) => s.hotkeysEnabled);

  const cardQuery = useReviewCard(cardId);
  const queueQuery = useReviewQueue();
  const rate = useRateCard();

  const [submitting, setSubmitting] = useState<Rating | null>(null);

  async function onRate(rating: Rating) {
    if (!cardId || submitting) return;
    setSubmitting(rating);
    try {
      const result = await rate.mutateAsync({ cardId, req: { rating } });
      toast({
        kind: 'success',
        title: `평가 완료: ${rating}`,
        description: `다음 복습: ${result.scheduledDays?.toFixed(1) ?? '?'}일 후`,
      });
      const queue = queueQuery.data ?? [];
      const nextCard = queue.find((c) => c.cardId !== cardId);
      if (nextCard) {
        navigate(`/review/cards/${nextCard.cardId}`);
      } else {
        navigate('/review?done=1');
      }
    } finally {
      setSubmitting(null);
    }
  }

  useHotkeys(
    '1,2,3,4',
    (_, handler) => {
      if (!hotkeysEnabled) return;
      const item = RATINGS.find((r) => r.key === handler.keys?.[0]);
      if (item) onRate(item.rating);
    },
    { enabled: hotkeysEnabled, enableOnFormTags: false },
    [hotkeysEnabled, cardId, submitting],
  );

  useEffect(() => {
    document.title = `복습 카드 — AlgoStudy`;
  }, [cardId]);

  if (cardQuery.isLoading) return <Skeleton className="h-96" />;
  if (cardQuery.error) return <EnvelopeError error={cardQuery.error} />;
  if (!cardQuery.data) return null;

  const c = cardQuery.data;

  return (
    <div className="space-y-4">
      <header className="flex flex-wrap items-center gap-2">
        <Button variant="ghost" onClick={() => navigate('/review')}>
          ← 큐
        </Button>
        <h1 className="text-xl font-bold">{c.problemTitle}</h1>
        <Badge variant="outline">{c.difficulty}</Badge>
        <Badge variant="secondary">{c.state}</Badge>
        {(c.overdueDays ?? 0) > 0 && (
          <Badge variant="warning">{c.overdueDays!.toFixed(0)}일 연체</Badge>
        )}
      </header>

      <Card>
        <CardHeader>
          <CardTitle>원본 문제</CardTitle>
        </CardHeader>
        <CardContent className="space-y-3">
          <MarkdownView source={c.problem.descriptionMd} />
          <div className="rounded-md border border-dashed bg-muted/40 p-3 text-xs text-muted-foreground">
            🔒 이전 정답 코드는 복습 정책에 따라 숨김 처리되어 있어요.
          </div>
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle>평가</CardTitle>
        </CardHeader>
        <CardContent>
          <p className="mb-3 text-sm text-muted-foreground">
            얼마나 잘 기억나셨나요? (키보드 1/2/3/4)
          </p>
          <div className="grid grid-cols-2 gap-2 md:grid-cols-4">
            {RATINGS.map((r) => (
              <Button
                key={r.rating}
                variant="outline"
                disabled={!!submitting}
                onClick={() => onRate(r.rating)}
                className="h-16 flex-col"
                aria-label={`${r.label} (단축키 ${r.key})`}
              >
                <span className={`mb-1 inline-block h-2 w-12 rounded ${r.color}`} aria-hidden />
                <span className="text-base font-semibold">{r.label}</span>
                <span className="text-xs text-muted-foreground">({r.key})</span>
              </Button>
            ))}
          </div>
        </CardContent>
      </Card>
    </div>
  );
}
