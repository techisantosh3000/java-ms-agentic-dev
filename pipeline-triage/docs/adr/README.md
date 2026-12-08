# Architecture decision records

| ADR | Decision | Status |
|---|---|---|
| [ADR-0001](ADR-0001-kafka-event-backbone.md) | Kafka as the event backbone | Accepted |
| [ADR-0002](ADR-0002-keycloak-gateway-jwt.md) | Keycloak with JWT validation at gateway and services | Accepted |
| [ADR-0003](ADR-0003-shared-postgresql-schema-per-service.md) | One PostgreSQL instance, one schema and one role per service | Superseded: database per service (note in the record) |
| [ADR-0004](ADR-0004-redis-idempotency-cache-fallback.md) | Redis for idempotency, cache and rate limits, with fallback | Accepted |
| [ADR-0005](ADR-0005-tenant-model.md) | Tenant as a token claim and a discriminator column | Accepted |
| [ADR-0006](ADR-0006-bff-server-side-session.md) | Backend for frontend with a server-side session | Accepted |
| [ADR-0007](ADR-0007-cloud-native-on-kubernetes.md) | Cloud-native on Kubernetes, demonstrated on k3s | Accepted |
| [ADR-0008](ADR-0008-browser-held-token.md) | Browser-held access token (public PKCE client) | Superseded by ADR-0006 |
| [ADR-0009](ADR-0009-emulated-managed-s3.md) | Emulated managed S3 for the log archive | Accepted |
| [ADR-0010](ADR-0010-shared-library-and-database.md) | Shared library and shared PostgreSQL instance | Accepted |
