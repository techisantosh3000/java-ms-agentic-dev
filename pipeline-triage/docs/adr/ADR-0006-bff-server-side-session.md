# ADR-0006: Backend for frontend with a server-side session

**Status:** Accepted. Supersedes ADR-0008

## Context
A token held by browser code can be stolen by any script injection.

## Options considered
1. Public client in the browser (PKCE), token in session storage.
2. BFF that forwards a browser-held token.
3. BFF as confidential OAuth2 client; the browser holds a session cookie only.

## Decision
Option 3. `triage-bff` runs the code flow (with PKCE), keeps the tokens in Spring Session on Redis, sets `TRIAGE_SESSION` (HttpOnly, Secure, SameSite=Lax) and a CSRF cookie, and relays the access token to the gateway. The frontend nginx proxies `/bff`, so there is one origin and no CORS.

## Consequences
- No token reaches the browser (`BffApiTest.noResponseEverCarriesAToken`).
- CSRF protection is required and enforced.
- Redis becomes a requirement for the UI; sessions are JDK-serialised and may be dropped by a Spring Security upgrade.
- Redis has no password or TLS here, and `volatile-lru` may evict sessions under memory pressure.
- Secure cookies on plain HTTP work only because browsers treat localhost names as secure; use TLS elsewhere.
