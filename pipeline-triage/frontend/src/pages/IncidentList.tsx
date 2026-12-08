import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import type { Api, IncidentPage } from '../api';

export function IncidentList({ api }: { api: Api }) {
  const [page, setPage] = useState(0);
  const [data, setData] = useState<IncidentPage>();
  const [error, setError] = useState('');

  useEffect(() => {
    let current = true;
    setError('');
    api.incidents(page).then(
      (result) => current && setData(result),
      (failure: Error) => current && setError(failure.message),
    );
    return () => {
      current = false;
    };
  }, [api, page]);

  if (error) return <p role="alert">{error}</p>;
  if (!data) return <p>Loading…</p>;

  const pages = Math.max(1, Math.ceil(data.totalElements / data.size));
  return (
    <section>
      <h1>Incidents</h1>
      {data.content.length === 0 ? (
        <p>No incidents.</p>
      ) : (
        <table>
          <thead>
            <tr>
              <th>Pipeline</th>
              <th>Task</th>
              <th>Status</th>
              <th>Severity</th>
              <th>Root cause</th>
              <th>Count</th>
              <th>Opened</th>
            </tr>
          </thead>
          <tbody>
            {data.content.map((incident) => (
              <tr key={incident.id}>
                <td>
                  <Link to={`/incidents/${incident.id}`}>{incident.pipelineId}</Link>
                </td>
                <td>{incident.taskId}</td>
                <td>{incident.status}</td>
                <td>{incident.severity}</td>
                <td>{incident.rootCauseCategory ?? '–'}</td>
                <td>{incident.occurrenceCount}</td>
                <td>{new Date(incident.openedAt).toLocaleString()}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <p>
        <button disabled={page === 0} onClick={() => setPage(page - 1)}>
          Previous
        </button>{' '}
        Page {page + 1} of {pages}{' '}
        <button disabled={page + 1 >= pages} onClick={() => setPage(page + 1)}>
          Next
        </button>
      </p>
    </section>
  );
}
