import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { vi } from 'vitest';
import type { Api, IncidentView } from '../api';
import { IncidentDetail } from './IncidentDetail';
import { IngestForm } from './IngestForm';

// What the pages show when the BFF reports that the gateway or a service is down.
const down = (name: string) => vi.fn(async () => Promise.reject(new Error(`The ${name} service cannot be reached`)));

const view: IncidentView = {
  incident: {
    id: 'a1',
    pipelineId: 'daily-sales',
    taskId: 'load',
    orchestrator: 'airflow',
    status: 'DIAGNOSED',
    severity: 'LOW',
    occurrenceCount: 1,
    rootCauseCategory: null,
    openedAt: '2026-01-01T00:00:00Z',
  },
  diagnosis: null,
  remediations: [],
  degraded: true,
  unavailable: ['remediations'],
};

function renderDetail(api: object) {
  render(
    <MemoryRouter initialEntries={['/incidents/a1']}>
      <Routes>
        <Route path="/incidents/:id" element={<IncidentDetail api={api as Api} roles={['ENGINEER']} />} />
      </Routes>
    </MemoryRouter>,
  );
}

describe('downstream failures', () => {
  it('shows an error instead of an incident that cannot be loaded', async () => {
    renderDetail({ view: down('incidents') });

    expect((await screen.findByRole('alert')).textContent).toContain('incidents service cannot be reached');
  });

  it('marks the remediation section unavailable rather than empty', async () => {
    renderDetail({ view: vi.fn(async () => view) });

    expect(await screen.findByText('Unavailable.')).toBeTruthy();
    expect(screen.queryByText('No actions.')).toBeNull();
  });

  it('shows the error when an approval cannot be sent', async () => {
    const pending = { id: 'r1', actionType: 'MANUAL_FIX', status: 'PENDING_APPROVAL', attempt: 1 };
    renderDetail({
      view: vi.fn(async () => ({ ...view, remediations: [pending], degraded: false, unavailable: [] })),
      approve: down('remediations'),
    });

    fireEvent.click(await screen.findByRole('button', { name: 'Approve' }));

    expect((await screen.findByRole('alert')).textContent).toContain('remediations service cannot be reached');
  });

  it('shows the error when a failure report cannot be sent', async () => {
    const { container } = render(<IngestForm api={{ ingest: down('ingestion') } as unknown as Api} />);

    fireEvent.submit(container.querySelector('form')!);

    expect((await screen.findByRole('alert')).textContent).toContain('ingestion service cannot be reached');
  });
});
