# ADR-0005: Tenant as a token claim and a discriminator column

**Status:** Accepted

## Context
Several teams may share one installation without seeing each other's data.

## Options considered
1. One installation per tenant.
2. Schema per tenant.
3. `tenant_id` column filtered by Hibernate.

## Decision
Option 3. Claim `tenant_id` is required (`TenantFilter`), propagated in the Kafka header `tenantId`, stored through Hibernate `@TenantId`, and used to scope Redis and object-store keys.

## Consequences
- One schema migration for all tenants.
- Isolation depends on the application: native SQL bypasses the filter and there is no PostgreSQL row-level security.
- No per-tenant quotas, encryption keys or billing.
