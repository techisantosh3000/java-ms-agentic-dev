# Service boundaries and their trade-offs

One page for why the boundaries are where they are and what they cost. Relationships: [context map](CONTEXT_MAP.md).
Decisions: [ADR-0001](adr/ADR-0001-kafka-event-backbone.md), [ADR-0003](adr/ADR-0003-shared-postgresql-schema-per-service.md),
[ADR-0010](adr/ADR-0010-shared-library-and-database.md).

## Why each boundary exists

| Service | Context | Cohesion: the one reason it changes | Coupling to others | Why separate |
|---|---|---|---|---|
| ingestion | Ingestion | a new orchestrator payload or redaction rule | publishes one event; calls no service | untrusted input and bursts; must accept webhooks when later stages are down |
| incident | Incident | incident lifecycle and de-duplication | consumes failure, diagnosis and remediation events | owns the aggregate everything else refers to |
| diagnosis | Diagnosis | rules, LLM and known fixes | consumes opened and resolved; publishes diagnosed | slow and unreliable dependency (LLM) kept away from the write path |
| remediation | Remediation | retry policy and approval | consumes diagnosed; calls the orchestrator | the only context that changes external systems, so it has its own audit and approval rules |
| notification | Notification | channels and message format | consumes events; publishes none | channel failures must not delay triage |
| api-gateway | delivery | routing, edge authentication, rate limit | forwards HTTP | one entry point for machines and APIs |
| bff | delivery | the browser session and view composition | calls the gateway only | keeps tokens out of the browser |

Costs of this split: seven deployables on one 8 GB machine, eventual consistency between contexts, no transactional
outbox ([known gaps](DELIVERY_SEMANTICS.md#known-gaps)), and an end-to-end failure can only be followed through traces.
Notification and the log of diagnosis could have been one module; they are separate for failure isolation, not load.

## Shared library `triage-common`

Cost: every service compiles against the same event records and security code. A breaking change forces all consumers to
rebuild and be released together, and the library can quietly become a place for shared business logic.

| May go in | May not go in |
|---|---|
| event records, topic names, enums used on the wire | domain rules (fingerprinting, rule classification, remediation policy, notification text) |
| JSON mapping, publisher, retry and dead-letter configuration | entities, repositories, database migrations |
| token validation, tenant binding, audit, problem details, correlation id | calls to another service, vendor clients |

What limits it:

- `scripts/check_boundaries.py` (tested by `scripts/test_round4.py`; called by `scripts/check_docs.py`, which the CI
  `docs` job is configured to run) fails when a service imports another service's package, depends on its artifact or
  names its database schema. It does **not** inspect what is inside
  `triage-common`.
- The content rule above is enforced by review only. The domain classes named in it live in their services today.
- Wire changes must be additive; `EventsTest`, `EventJsonTest` and `EventContractTest` cover the current shapes. No
  automated compatibility check against a previous version exists.

## Shared platform dependencies

| Dependency | Shared how | Cost | Rule that limits coupling | Enforced by |
|---|---|---|---|---|
| Kafka | one broker, one cluster | broker outage stops the flow; topic changes affect consumers | one producer per topic, consumers own their group, each topic has a `.dlq` twin | `KafkaTopicsConfigTest`; producer ownership by review |
| PostgreSQL | one instance, one database and login per service | shared capacity, backup and outage | no cross-database access; each login reaches its own database only | `infra/local/init-databases.sql`, `scripts/check_boundaries.py` |
| Keycloak | one realm | sign-in and key distribution depend on it; a claim change affects every service | services read only roles, audience and `tenant_id` | `JwtRoleConverterTest`, `*SecurityTest` |
| Redis | gateway rate limit, idempotency keys, known-fix cache, sessions | one outage touches four components | separate key prefixes; each use degrades as described in [delivery semantics](DELIVERY_SEMANTICS.md#degradation) | `RedisIdempotencyStoreTest`, `KnownFixServiceTest` |

## When to revisit

Split the database instance or introduce a schema registry when more than one team releases these services, or when
independent scaling or recovery targets differ.
