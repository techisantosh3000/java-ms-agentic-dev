# 05 — Security Architecture, RBAC & Gateway Routing

> Browser sign-in: the BFF is a confidential client and keeps the tokens in a server-side session; the browser holds
> cookies only ([ADR-0006](adr/ADR-0006-bff-server-side-session.md)). Code flow with PKCE below also describes
> command-line and API explorer clients that use `triage-ui`.

## OAuth2 / JWT flows
Keycloak realm `triage` issues RS256 JWTs. The gateway **and** every service act as OAuth2 Resource Servers (defence in depth: a call that bypasses the gateway is still rejected).

```mermaid
sequenceDiagram
  autonumber
  participant U as Engineer (browser/CLI)
  participant O as Orchestrator (machine)
  participant KC as Keycloak
  participant G as API Gateway
  participant S as Service
  U->>KC: Authorization Code + PKCE (client: triage-ui)
  KC-->>U: access_token (5 min) + refresh_token
  O->>KC: client_credentials (client: orchestrator-airflow)
  KC-->>O: access_token, role INGESTOR
  U->>G: GET /api/v1/incidents (Bearer JWT)
  G->>KC: fetch JWKS (cached)
  G->>G: verify sig/iss/aud/exp, rate limit, add X-Correlation-Id
  G->>S: forward request incl. original Authorization header
  S->>S: re-validate JWT, @PreAuthorize on roles
  S-->>G: 200 / 403
```

JWT claims used: `iss`, `aud` = `triage-api`, `exp`, `sub`, `preferred_username`, `realm_access.roles`.
A `JwtAuthenticationConverter` maps `realm_access.roles` → `ROLE_*` authorities.

Service-to-service traffic goes over Kafka, so no service tokens are needed between services. Remediation's calls to an orchestrator use that orchestrator's own credentials, loaded from secrets.

## RBAC matrix
| Endpoint | VIEWER | ENGINEER | ADMIN | INGESTOR (machine) |
|---|:-:|:-:|:-:|:-:|
| `POST /api/v1/webhooks/{orchestrator}` | – | – | – | ✅ |
| `GET /api/v1/incidents`, `/{id}` | ✅ | ✅ | ✅ | – |
| `POST /api/v1/incidents/{id}/resolve` | – | ✅ | ✅ | – |
| `POST /api/v1/incidents/{id}/dismiss` | – | – | ✅ | – |
| `GET /api/v1/diagnoses/{incidentId}` | ✅ | ✅ | ✅ | – |
| `POST /api/v1/diagnoses/{incidentId}/rediagnose` | – | ✅ | ✅ | – |
| `GET/PUT /api/v1/known-fixes` | GET ✅ | GET ✅ | ✅ | – |
| `GET /api/v1/remediations?status=` | ✅ | ✅ | ✅ | – |
| `POST /api/v1/remediations/{id}/approve` `/reject` | – | ✅ | ✅ | – |
| `GET/PUT /api/v1/remediation-policy` | GET ✅ | GET ✅ | ✅ | – |
| `/actuator/health`, `/actuator/prometheus` | public (health) / internal network only (prometheus) ||||

Implementation: `@EnableMethodSecurity` + `@PreAuthorize("hasRole('ENGINEER') or hasRole('ADMIN')")`. Role hierarchy `ADMIN > ENGINEER > VIEWER`.

## API Gateway routing rules
| Route id | Predicate | Upstream | Filters |
|---|---|---|---|
| ingestion | `Path=/api/v1/webhooks/**` | `http://ingestion-service:8081` | CircuitBreaker `ingestionCB` |
| incidents | `Path=/api/v1/incidents/**` | `http://incident-service:8082` | Retry (GET only, 2x) |
| diagnoses | `Path=/api/v1/diagnoses/**,/api/v1/known-fixes/**` | `http://diagnosis-service:8083` | — |
| remediations | `Path=/api/v1/remediations/**,/api/v1/remediation-policy/**` | `http://remediation-service:8084` | — |
| global | all routes | — | RequestRateLimiter (Redis, 50 req/s, burst 100, per client), RequestSize 256KB, CorrelationIdFilter (adds `X-Correlation-Id` if missing), strips internal `X-*` headers, CORS allow-list, `/actuator/**` blocked externally |

## Secret management (no hard-coded secrets)
| Secret | Local dev | Kubernetes |
|---|---|---|
| DB passwords, Kafka creds, Keycloak client secrets, LLM API key, Slack webhook | `.env` (git-ignored, `.env.example` committed) → env vars | K8s `Secret`s created by Terraform from `terraform.tfvars` (git-ignored) on local k3s |
| Config reference | `${DB_PASSWORD}` placeholders in `application.yml` | same, injected as env vars |

CI runs **gitleaks** and fails the build on any detected secret.

## Other controls
- Input validation: Bean Validation on DTOs; webhook payload max 256 KB.
- Error messages from logs are **redacted** (emails, tokens, connection strings) before they reach the LLM or Slack — `LogRedactor`, unit-tested.
- Prompt-injection guard: log text goes into a delimited data block of the prompt, and the LLM output is schema-validated (category enum, confidence 0..1). Invalid output → fallback `UNKNOWN`.
- Traefik ingress on k3s (`*.localhost`); NetworkPolicies default-deny within the `triage` namespace (M5).
- OWASP dependency-check + Trivy image scan in CI (M5).

## Verified controls
| Control | Implementation | Test |
|---|---|---|
| Rate limit per client | gateway `application.yml` default filter `RequestRateLimiter`, `KeyResolverConfig` | `GatewaySecurityTest.rateLimitsEachClient` |
| Request size limit (256KB, 413) | gateway default filter `RequestSize` | `GatewaySecurityTest.rejectsOversizedRequestBody` |
| HSTS, nosniff, CSP | both `SecurityConfig` classes (HSTS is sent on HTTPS only) | `GatewaySecurityTest.sendsSecurityHeaders`, `SecurityConfigTest.responsesCarrySecurityHeaders` |
| Actuator restricted | exposure `health,info,prometheus`; other actuator paths denied | `GatewaySecurityTest.otherActuatorEndpointsAreDenied`, `SecurityConfigTest.otherActuatorEndpointsAreDeniedEvenToAdmins` |
| Input validation | `@Valid` on every request body | `WebhookControllerTest`, `IncidentControllerTest`, `KnownFixControllerTest`, `RemediationControllerTest` (bad-request cases) |
| Audit: authentication failure, access denied | `ProblemSecurityHandler`, `AuditFilter` (logger `AUDIT`) | `SecurityConfigTest.deniedRequestsAreAudited` |
| Audit: state changes over HTTP, no tokens | `AuditFilter` | `SecurityConfigTest.stateChangeIsAuditedWithoutTheToken` |
| Audit: state changes from events | `CorrelationIdRecordInterceptor` (one `event.processed` line per consumed record) | `AuditLoggerTest` |
| Audit at the edge | `GatewayAudit` (authentication success/failure, access denied; same JSON fields as the services) | `GatewaySecurityTest.auditsAuthenticationAndDeniedAccessWithoutTheToken` |
| Secrets | env placeholders, runtime-built fixtures, `.gitleaks.toml` | CI job `secrets-scan` |
| CI scanning | CodeQL, OWASP dependency-check (CVSS >= 9 fails), Trivy, gitleaks, CycloneDX SBOM | `.github/workflows/ci.yml` |

Audit entries carry `event, actor, role, tenant, resource, outcome, correlationId`; `tenant` is the `tenant_id` claim, else `default`.
