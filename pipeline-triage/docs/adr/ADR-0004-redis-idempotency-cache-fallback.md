# ADR-0004: Redis for idempotency, cache and rate limits, with fallback

**Status:** Accepted

## Context
Duplicate webhooks should be dropped cheaply, known fixes looked up quickly and clients rate limited.

## Options considered
1. Database only.
2. Redis as a required dependency.
3. Redis as an optimisation with a defined fallback per use.

## Decision
Option 3 for ingestion idempotency (accept on failure), the known-fix cache (read the database) and gateway rate limiting (Spring Cloud Gateway lets requests through). Browser sessions (ADR-0006) are the exception: they require Redis.

## Consequences
- A Redis outage lets duplicate events through; incident de-duplication in PostgreSQL (unique index) still prevents duplicate incidents.
- Rate limiting is not enforced during the outage.
- A failed cache eviction can serve a stale known fix until the TTL expires.
- Browser users cannot sign in or continue while Redis is down.
