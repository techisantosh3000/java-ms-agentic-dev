import { FormEvent, useState } from 'react';
import type { Api } from '../api';

export function IngestForm({ api }: { api: Api }) {
  const [message, setMessage] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const field = (name: string) => String(form.get(name) ?? '').trim();
    setBusy(true);
    setMessage('');
    setError('');
    try {
      const accepted = await api.ingest(field('orchestrator'), {
        pipelineId: field('pipelineId'),
        taskId: field('taskId'),
        runId: field('runId'),
        failedAt: new Date().toISOString(),
        errorMessage: field('errorMessage'),
      });
      setMessage(
        accepted.duplicate ? 'Already received (duplicate).' : `Accepted as event ${accepted.eventId}.`,
      );
    } catch (failure) {
      setError((failure as Error).message);
    }
    setBusy(false);
  }

  return (
    <section>
      <h1>Ingest failure</h1>
      <form onSubmit={submit}>
        <label>
          Orchestrator
          <select name="orchestrator">
            <option value="airflow">Airflow</option>
            <option value="adf">ADF</option>
            <option value="databricks">Databricks</option>
            <option value="generic">Generic</option>
          </select>
        </label>
        <label>
          Pipeline ID
          <input name="pipelineId" required maxLength={200} />
        </label>
        <label>
          Task ID
          <input name="taskId" required maxLength={200} />
        </label>
        <label>
          Run ID
          <input name="runId" required maxLength={250} />
        </label>
        <label>
          Error message
          <textarea name="errorMessage" required rows={5} maxLength={65536} />
        </label>
        <button disabled={busy}>Send</button>
      </form>
      {message && <p role="status">{message}</p>}
      {error && <p role="alert">{error}</p>}
    </section>
  );
}
