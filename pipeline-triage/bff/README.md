# Backend for frontend

Browser -> frontend nginx (`/bff` proxy) -> **BFF** -> API gateway -> services. API: `api/openapi/bff.yaml`.

- Confidential OAuth2 client `triage-bff` (code flow with PKCE); secret `TRIAGE_BFF_CLIENT_SECRET`.
- Tokens stay in Spring Session on Redis (`bff.session-store=memory` for tests or without Redis).
- Cookies: `TRIAGE_SESSION` (HttpOnly, Secure, SameSite=Lax) and `XSRF-TOKEN`, echoed as `X-XSRF-TOKEN` on POST.
- Sign in: `/bff/oauth2/authorization/triage-bff`; who am I: `GET /bff/session`; sign out: `POST /bff/logout`.
- Part of the root build, compose, k8s and CI. Test: `mvn -B -ntp -q -pl bff -am test`.

Decision: [ADR-0006](../docs/adr/ADR-0006-bff-server-side-session.md).
