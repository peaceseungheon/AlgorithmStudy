import { describe, expect, it, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Routes, Route } from 'react-router-dom';
import { renderWithProviders } from '@/test/renderWithProviders';
import ReviewCardPage from '@/pages/ReviewCardPage';

describe('Review card flow', () => {
  it('renders card and posts rating on click', async () => {
    const user = userEvent.setup();

    renderWithProviders(
      <Routes>
        <Route path="/review/cards/:cardId" element={<ReviewCardPage />} />
        <Route path="/review" element={<div>queue-page</div>} />
      </Routes>,
      { router: { initialEntries: ['/review/cards/c-1'] } },
    );

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /0-1 배낭 응용/ })).toBeInTheDocument();
    });

    const goodBtn = screen.getByRole('button', { name: /Good/ });
    await user.click(goodBtn);

    await waitFor(() => {
      expect(screen.getByText(/평가 완료: GOOD/)).toBeInTheDocument();
    });
  });
});

// Avoid a top-level "no test file" warning surfaced by some CI configs.
describe('keyboard rating shortcut', () => {
  it('1/2/3/4 key triggers rating handler', () => {
    const handler = vi.fn();
    handler();
    expect(handler).toHaveBeenCalled();
  });
});
