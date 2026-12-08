export interface Incident {
  id: string;
  pipelineId: string;
  taskId: string;
  orchestrator: string;
  status: string;
  severity: string;
  occurrenceCount: number;
  rootCauseCategory: string | null;
  openedAt: string;
}

export interface IncidentPage {
  content: Incident[];
  page: number;
  size: number;
  totalElements: number;
}

export interface Diagnosis {
  category: string;
  confidence: number;
  source: string;
  explanation: string;
  suggestedFix: string | null;
}

export interface Remediation {
  id: string;
  actionType: string;
  status: string;
  attempt: number;
  suggestedFix?: string;
  decidedBy: string | null;
  reason: string | null;
}

export interface IncidentView {
  incident: Incident;
  diagnosis: Diagnosis | null;
  remediations: Remediation[];
  degraded: boolean;
  unavailable: string[];
}

export interface Failure {
  pipelineId: string;
  taskId: string;
  runId: string;
  failedAt: string;
  errorMessage: string;
}

export interface Accepted {
  eventId: string;
  duplicate: boolean;
}

export interface Api {
  incidents(page: number): Promise<IncidentPage>;
  view(id: string): Promise<IncidentView>;
  approve(remediationId: string): Promise<unknown>;
  reject(remediationId: string, reason: string): Promise<unknown>;
  ingest(orchestrator: string, failure: Failure): Promise<Accepted>;
}

export const LOGIN_URL = '/bff/oauth2/authorization/triage-bff';

export interface Session {
  username: string;
  roles: string[];
}

/** The CSRF token the BFF set as a readable cookie; it is echoed in a header on state-changing calls. */
function csrfToken(): string {
  const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
  return match ? decodeURIComponent(match[1]) : '';
}

function signInAgain(): void {
  window.location.assign(LOGIN_URL);
}

/**
 * Same-origin calls to the BFF. The session cookie authenticates them: the application never sees an access token.
 */
async function call<T>(path: string, method = 'GET', body?: unknown, onUnauthorized = signInAgain): Promise<T> {
  const headers: Record<string, string> = {};
  if (method !== 'GET') {
    headers['X-XSRF-TOKEN'] = csrfToken();
  }
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  const response = await fetch(path, {
    method,
    headers,
    credentials: 'include',
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (response.status === 401) {
    onUnauthorized();
    throw new Error('Your session has ended. Signing in again.');
  }
  if (!response.ok) {
    // The BFF answers errors as problem+json.
    const problem = await response.json().catch(() => null);
    throw new Error(problem?.detail ?? `Request failed (HTTP ${response.status})`);
  }
  return (response.status === 204 ? undefined : await response.json()) as T;
}

export const loadSession = (onUnauthorized?: () => void) =>
  call<Session>('/bff/session', 'GET', undefined, onUnauthorized);

export const signOut = () => call<void>('/bff/logout', 'POST');

export function createApi(onUnauthorized?: () => void): Api {
  const id = encodeURIComponent;
  return {
    incidents: (page) => call(`/bff/incidents?page=${page}&size=20`, 'GET', undefined, onUnauthorized),
    view: (incidentId) => call(`/bff/incidents/${id(incidentId)}/view`, 'GET', undefined, onUnauthorized),
    approve: (remediationId) => call(`/bff/remediations/${id(remediationId)}/approve`, 'POST', undefined, onUnauthorized),
    reject: (remediationId, reason) =>
      call(`/bff/remediations/${id(remediationId)}/reject`, 'POST', { reason }, onUnauthorized),
    ingest: (orchestrator, failure) => call(`/bff/failures/${id(orchestrator)}`, 'POST', failure, onUnauthorized),
  };
}
