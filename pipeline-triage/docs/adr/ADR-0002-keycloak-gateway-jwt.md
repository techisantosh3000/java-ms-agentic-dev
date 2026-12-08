# ADR-0002: Keycloak with JWT validation at gateway and services

**Status:** Accepted

## Context
APIs need authentication, roles (VIEWER, ENGINEER, ADMIN, INGESTOR) and a tenant claim for people and machines.

## Options considered
1. API keys.
2. Home-grown token service.
3. Keycloak (OIDC); validate only at the gateway.
4. Keycloak; validate at the gateway and again in each service.

## Decision
Option 4. Issuer, signature and audience `triage-api` are checked by every resource server.

## Consequences
- A caller inside the cluster still needs a valid token.
- Keycloak is a runtime dependency (signing keys are cached for a while).
- The realm file is imported on first start; changes need a re-import.
- Development realm: `sslRequired: none`, password grant on `triage-ui` for scripts. Both must be off in production.
