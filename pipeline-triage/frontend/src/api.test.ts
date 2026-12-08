import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApi, loadSession } from './api';

const csrf = crypto.randomUUID();

function respond(status: number, body: unknown = {}) {
  const fetch = vi.fn().mockResolvedValue({ ok: status < 300, status, json: () => Promise.resolve(body) });
  vi.stubGlobal('fetch', fetch);
  return fetch;
}

describe('BFF client', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('sends the session cookie and the CSRF token, and no access token', async () => {
    vi.stubGlobal('document', { cookie: `a=b; XSRF-TOKEN=${csrf}` });
    const fetch = respond(200);

    await createApi().approve('r1');

    const [url, init] = fetch.mock.calls[0];
    expect(url).toBe('/bff/remediations/r1/approve');
    expect(init.credentials).toBe('include');
    expect(init.headers).toEqual({ 'X-XSRF-TOKEN': csrf });
  });

  it('starts the sign-in when there is no session', async () => {
    respond(401);
    const signIn = vi.fn();

    await expect(loadSession(signIn)).rejects.toThrow('session has ended');
    expect(signIn).toHaveBeenCalled();
  });
});
