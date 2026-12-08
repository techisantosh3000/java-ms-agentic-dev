Goal: fix Verdict AI blockers. Edit existing files in place; create files only if missing. Do not read or print `.env`.

1. SECRETS (hard requirement). Find every hard-coded credential or secret-like literal: `.github/workflows/ci.yml`, `scripts/*.py|ps1`, `infra/**` (Keycloak realm JSON, compose, k8s, terraform), `*/src/test/**` (LogRedactorTest etc.), README/docs.
   - CI: use `${{ secrets.X }}` or generated values (`openssl rand`), never literals.
   - Tests: build fake keys at runtime (e.g. "AKI"+"A"+"X".repeat(16)) so no literal matches secret patterns.
   - Keycloak realm: users/clients get passwords/secrets from env placeholders (`${TRIAGE_DEV_PASSWORD}`, `${TRIAGE_ORCHESTRATOR_SECRET}`) substituted at import (compose/k8s Secret); add both names to `.env.example` with `change-me` style placeholders.
   - scripts already read TRIAGE_DEV_PASSWORD / TRIAGE_ORCHESTRATOR_SECRET; keep that.
   - Add `.gitleaks.toml` and a CI job running gitleaks; verify with `gitleaks detect` if installed, else grep for key patterns.
2. AUDIT LOGGING. Common module: `AuditLogger` writing structured JSON (event, actor, role, tenant, resource, outcome, correlationId) to logger `AUDIT`. Record authentication success/failure, access denied (403/401 handler), and every state-changing action (create/update/approve/reject/ingest) in all services. Never log tokens or payload secrets. Tests: denied request produces an AUDIT line; state change produces one; token is absent.
3. CI SECURITY CHECKS in `.github/workflows/ci.yml`: CodeQL (java), OWASP dependency-check or `mvn org.owasp:dependency-check-maven:check` (fail on CVSS>=9), Trivy image scan, gitleaks, SBOM (cyclonedx). Pin action versions.
4. THREAT PROTECTION: rate limiting at gateway (per client), request size limit, security headers (HSTS, X-Content-Type-Options, CSP), input validation (@Valid) on every request DTO, Actuator exposure restricted. One test per control.
5. Document in `docs/05-security.md` (controls table) and `docs/VERDICT-FIXES.md` (item -> file -> test).
Verify: `mvn -B -ntp verify` passes; `python scripts/package_submission.py --dry-run` reports no secrets. Do not run git push.
