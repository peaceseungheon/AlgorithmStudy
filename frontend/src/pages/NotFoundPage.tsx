import { Link } from 'react-router-dom';
import { Button } from '@/components/ui/button';

export default function NotFoundPage() {
  return (
    <div className="flex min-h-[60vh] flex-col items-center justify-center gap-4 text-center">
      <h1 className="text-4xl font-bold">404</h1>
      <p className="text-muted-foreground">요청하신 페이지를 찾을 수 없어요.</p>
      <Button asChild>
        <Link to="/">대시보드로</Link>
      </Button>
    </div>
  );
}
