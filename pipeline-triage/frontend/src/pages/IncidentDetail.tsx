import { useCallback, useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import type { Api, IncidentView } from '../api';
import { isEngineer } from '../roles';

export function IncidentDetail({ api, roles }: { api: Api; roles: string[] }) {
  const { id = '' } = useParams();
  const [view, setView] = useState<IncidentView>();
  const [error, setError] = useState('');
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(
    () => api.view(id).then(setView, (failure: Error) => setError(failure.message)),
    [api, id],
  );

  useEffect(() => {
    void load();
  }, [load]);

  async function decide(action: () => Promise<unknown>) {
    setBusy(true);
    setError('');
    try {
      await action();
      setReason('');
    } catch (failure) {
      setError((failure as Error).message);
    }
    await load();
    setBusy(false);
  }

  if (!view) return error ? <p role="alert">{error}</p> : <p>Loading…</p>;

  const { incident, diagnosis, remediations, unavailable } = view;
  return (
    <section>
      <h1>
        {incident.pipelineId} / {incident.taskId}
      </h1>
      <p>
        {incident.orchestrator} · {incident.status} · {incident.severity} · seen {incident.occurrenceCount} time(s)
      </p>
      {error && <p role="alert">{error}</p>}
      {view.degraded && (
        <p role="status">Some data is temporarily unavailable: {unavailable.join(', ')}.</p>
      )}

      <h2>Diagnosis</h2>
      {diagnosis ? (
        <dl>
          <dt>Category</dt>
          <dd>
            {diagnosis.category} ({Math.round(diagnosis.confidence * 100)}%, {diagnosis.source})
          </dd>
          <dt>Explanation</dt>
          <dd>{diagnosis.explanation}</dd>
          <dt>Suggested fix</dt>
          <dd>{diagnosis.suggestedFix ?? '–'}</dd>
        </dl>
      ) : (
        <p>{unavailable.includes('diagnosis') ? 'Unavailable.' : 'Not diagnosed yet.'}</p>
      )}

      <h2>Remediation</h2>
      {remediations.length === 0 && (
        <p>{unavailable.includes('remediations') ? 'Unavailable.' : 'No actions.'}</p>
      )}
      <ul>
        {remediations.map((action) => (
          <li key={action.id}>
            <strong>{action.actionType}</strong> — {action.status} (attempt {action.attempt})
            {action.suggestedFix && <div>{action.suggestedFix}</div>}
            {action.decidedBy && <div>Decided by {action.decidedBy}</div>}
            {action.reason && <div>Reason: {action.reason}</div>}
            {action.status === 'PENDING_APPROVAL' && isEngineer(roles) && (
              <div>
                <button disabled={busy} onClick={() => decide(() => api.approve(action.id))}>
                  Approve
                </button>{' '}
                <input
                  aria-label="Rejection reason"
                  placeholder="Reason (3 characters or more)"
                  maxLength={500}
                  value={reason}
                  onChange={(event) => setReason(event.target.value)}
                />
                <button
                  disabled={busy || reason.trim().length < 3}
                  onClick={() => decide(() => api.reject(action.id, reason.trim()))}
                >
                  Reject
                </button>
              </div>
            )}
          </li>
        ))}
      </ul>
    </section>
  );
}
