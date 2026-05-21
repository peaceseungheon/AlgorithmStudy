import { describe, expect, it, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Routes, Route } from 'react-router-dom';
import { renderWithProviders } from '@/test/renderWithProviders';
import ProblemDetailPage from '@/pages/ProblemDetailPage';

vi.mock('@monaco-editor/react', () => {
  return {
    default: ({
      value,
      onChange,
      onMount,
    }: {
      value: string;
      onChange: (v: string | undefined) => void;
      onMount?: (editor: unknown, monaco: unknown) => void;
    }) => {
      onMount?.({ addCommand: () => undefined, updateOptions: () => undefined }, {
        KeyMod: { CtrlCmd: 0 },
        KeyCode: { Enter: 0 },
      });
      return (
        <textarea
          data-testid="mock-monaco"
          value={value}
          onChange={(e) => onChange(e.target.value)}
        />
      );
    },
  };
});

describe('Problem submit -> polling -> verdict', () => {
  it('shows ACCEPTED verdict after submit', async () => {
    const user = userEvent.setup();

    renderWithProviders(
      <Routes>
        <Route path="/problems/:problemId" element={<ProblemDetailPage />} />
      </Routes>,
      { router: { initialEntries: ['/problems/p-1'] } },
    );

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /0-1 배낭 응용/ })).toBeInTheDocument();
    });

    const submitBtn = await screen.findByRole('button', { name: /제출/ });
    await user.click(submitBtn);

    await waitFor(
      () => {
        expect(screen.getAllByText(/ACCEPTED/i).length).toBeGreaterThan(0);
      },
      { timeout: 5000 },
    );
  }, 10000);
});
