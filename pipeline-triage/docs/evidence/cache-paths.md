# Cached read paths

The platform has one cached read path of its own. It was found by searching the main sources for cache annotations,
cache libraries and Redis reads.

| Read path | Placement | TTL | Invalidation trigger | Metric | Test: hit | Test: invalidation |
|---|---|---|---|---|---|---|
| Known fix by fingerprint (`KnownFixService.find`) | Redis, cache-aside in diagnosis-service, key `dia:kb:<tenant-scoped fingerprint>`; the database answers when Redis fails | 7 days | `upsert` (REST write, or learning from a resolved incident) deletes the key after the transaction commits | `triage.knownfix.cache`, tag `result` = `hit` or `miss` (Prometheus: `triage_knownfix_cache_total`); `triage.knownfix.cache.evictions`; `triage.knownfix.cache.fallbacks`, tag `operation` | `KnownFixServiceTest.cacheHitDoesNotReadTheDatabase` | `KnownFixServiceTest.afterAnUpsertTheNextLookupReadsTheDatabaseAgain`, `KnownFixServiceTest.upsertInATransactionEvictsOnlyAfterTheCommit` |

Test file: `diagnosis-service/src/test/java/com/publicissapient/triage/diagnosis/service/KnownFixServiceTest.java`
(Mockito, no Redis server). Tests for the cache-unavailable case and the metric each test asserts: the cache summary
table in [REVIEWER.md](../REVIEWER.md#4-cache-summary).

## Stores that are not read caches

| Store | Why it is not in the table |
|---|---|
| Ingestion idempotency keys (`RedisIdempotencyStore.java`) | A write-side "set if absent" guard with a TTL; nothing is served from it |
| Gateway rate-limiter buckets | Counters in Redis, written on every request |
| BFF session (`spring-session-data-redis`, or `MemorySessionConfig.java`) | The record of the session itself, not a copy of other data |
| Signing keys (JWK set) in the resource servers | Cached inside Spring Security with its defaults; the platform neither configures nor measures it |

Known limit: when the eviction itself fails, a stale known fix can be served until the TTL ends; the failure is logged.
