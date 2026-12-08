import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { vi } from 'vitest';
import type { Api, IncidentView } from '../api';
import { isEngineer } from '../roles';
import { IncidentDetail } from './IncidentDetail';

const view: IncidentView = {
  incident: {
    id: 'a1',
    pipelineId: 'daily-sales',
    taskId: 'load',
    orchestrator: 'airflow',
    status: 'DIAGNOSED',
    severity: 'LOW',
    occurrenceCount: 1,
    rootCauseCategory: 'SCHEMA_DRIFT',
    openedAt: '2026-01-01T00:00:00Z',
  },
  diagnosis: null,
  remediations: [
    {
      id: 'r1',
      actionType: 'MANUAL_FIX',
      status: 'PENDING_APPROVAL',
      attempt: 1,
      decidedBy: null,
      reason: null,
    },
  ],
  degraded: true,
  unavailable: ['diagnosis'],
};

function renderDetail(roles: string[]) {
  const api = { view: vi.fn(async () => view), approve: vi.fn(async () => ({})) };
  render(
    <MemoryRouter initialEntries={['/incidents/a1']}>
      <Routes>
        <Route path="/incidents/:id" element={<IncidentDetail api={api as unknown as Api} roles={roles} />} />
      </Routes>
    </MemoryRouter>,
  );
  return api;
}

describe('IncidentDetail', () => {
  it.each([['ENGINEER'], ['ADMIN']])('offers approve and reject to %s', async (role) => {
    const api = renderDetail([role]);

    fireEvent.click(await screen.findByRole('button', { name: 'Approve' }));

    expect(screen.getByRole('button', { name: 'Reject' })).toBeTruthy();
    await waitFor(() => expect(api.approve).toHaveBeenCalledWith('r1'));
  });

  it('hides the decision buttons from a VIEWER and reports missing data', async () => {
    renderDetail(['VIEWER']);

    expect((await screen.findByRole('status')).textContent).toContain('diagnosis');
    expect(screen.queryByRole('button', { name: 'Approve' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Reject' })).toBeNull();
  });
});

describe('isEngineer', () => {
  it('includes ADMIN and nothing below ENGINEER', () => {
    expect([['ENGINEER'], ['ADMIN'], ['VIEWER'], []].map(isEngineer)).toEqual([true, true, false, false]);
  });
});
