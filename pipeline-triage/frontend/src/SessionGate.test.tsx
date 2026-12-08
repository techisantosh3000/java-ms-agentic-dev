import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { LOGIN_URL } from './api';
import { SessionGate } from './SessionGate';

const incident = {
  id: 'a1',
  pipelineId: 'daily-sales',
  taskId: 'load',
  orchestrator: 'airflow',
  status: 'DIAGNOSED',
  severity: 'LOW',
  occurrenceCount: 1,
  rootCauseCategory: null,
  openedAt: '2026-01-01T00:00:00Z',
};

function answer(status: number, body: unknown = {}) {
  return { ok: status < 300, status, json: () => Promise.resolve(body) };
}

describe('SessionGate', () => {
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
  });

  it('on a 401 from the BFF goes to the sign-in route and clears what the client holds', async () => {
    // The session is valid for the first two calls and has ended when the incident is opened.
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string) => {
        if (url === '/bff/session') return answer(200, { username: 'viewer-user', roles: ['VIEWER'] });
        if (url.startsWith('/bff/incidents?')) {
          return answer(200, { content: [incident], page: 0, size: 20, totalElements: 1 });
        }
        return answer(401);
      }),
    );
    const navigate = vi.fn();
    render(
      <MemoryRouter>
        <SessionGate navigate={navigate} />
      </MemoryRouter>,
    );
    const link = await screen.findByRole('link', { name: 'daily-sales' });
    expect(screen.getByText('viewer-user')).toBeTruthy();
    expect(navigate).not.toHaveBeenCalled();

    fireEvent.click(link);

    await waitFor(() => expect(navigate).toHaveBeenCalledWith(LOGIN_URL));
    expect((await screen.findByRole('status')).textContent).toContain('session has ended');
    expect(screen.queryByText('viewer-user')).toBeNull();
    expect(screen.queryByText('daily-sales')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Sign out' })).toBeNull();
  });
});
