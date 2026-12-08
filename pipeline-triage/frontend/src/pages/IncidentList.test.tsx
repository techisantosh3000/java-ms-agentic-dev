import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import type { Api } from '../api';
import { IncidentList } from './IncidentList';

const incident = {
  id: 'a1',
  pipelineId: 'daily-sales',
  taskId: 'load',
  orchestrator: 'airflow',
  status: 'DIAGNOSED',
  severity: 'LOW',
  occurrenceCount: 1,
  rootCauseCategory: 'SCHEMA_DRIFT',
  openedAt: '2026-01-01T00:00:00Z',
};

function renderList(incidents: Api['incidents']) {
  render(
    <MemoryRouter>
      <IncidentList api={{ incidents } as Api} />
    </MemoryRouter>,
  );
}

describe('IncidentList', () => {
  it('renders each incident with a link to its detail page', async () => {
    renderList(async () => ({ content: [incident], page: 0, size: 20, totalElements: 1 }));

    const link = await screen.findByRole('link', { name: 'daily-sales' });
    expect(link.getAttribute('href')).toBe('/incidents/a1');
    expect(screen.getByText('SCHEMA_DRIFT')).toBeTruthy();
  });

  it('shows the error returned by the BFF', async () => {
    renderList(async () => {
      throw new Error('The incidents service did not answer in time');
    });

    expect((await screen.findByRole('alert')).textContent).toContain('did not answer in time');
  });
});
