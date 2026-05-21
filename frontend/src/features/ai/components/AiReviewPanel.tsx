import type { AiReviewResult } from '@/types/domain';
import { Badge } from '@/components/ui/badge';
import { MarkdownView } from '@/components/markdown/MarkdownView';

interface Props {
  review: AiReviewResult;
}

export function AiReviewPanel({ review }: Props) {
  return (
    <div className="space-y-3 rounded-md border bg-card p-4">
      <div className="flex items-center gap-2 text-sm">
        <Badge variant="secondary">시간 {review.complexity.time}</Badge>
        <Badge variant="secondary">공간 {review.complexity.space}</Badge>
      </div>
      {review.improvements.length > 0 && (
        <section>
          <h4 className="mb-1 text-sm font-semibold">개선 포인트</h4>
          <ul className="space-y-2">
            {review.improvements.map((imp, i) => (
              <li key={i} className="rounded border bg-background/50 p-2">
                <div className="text-sm font-semibold">{imp.title}</div>
                <MarkdownView source={imp.detailMd} className="prose-xs mt-1" />
              </li>
            ))}
          </ul>
        </section>
      )}
      {review.variants.length > 0 && (
        <section>
          <h4 className="mb-1 text-sm font-semibold">변형 문제 추천</h4>
          <ul className="space-y-1 text-sm">
            {review.variants.map((v, i) => (
              <li key={i} className="rounded border bg-background/50 px-2 py-1">
                <span className="font-semibold">{v.title}</span>{' '}
                <Badge variant="outline">{v.difficulty}</Badge>{' '}
                <span className="text-muted-foreground">— {v.reason}</span>
              </li>
            ))}
          </ul>
        </section>
      )}
    </div>
  );
}
