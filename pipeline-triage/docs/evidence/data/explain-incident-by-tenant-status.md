# EXPLAIN: incident-by-tenant-status

Captured 2026-12-03T20:06Z. Source: IncidentRepository.search(status, null, page).
Table rows: 0. Verdict: no sequential scan.

```sql
SELECT * FROM incident.incident WHERE tenant_id = 'default' AND status = 'OPEN' ORDER BY opened_at DESC LIMIT 20
```

```
Limit  (cost=0.14..8.16 rows=1 width=2408) (actual time=0.094..0.096 rows=0 loops=1)
  Buffers: shared hit=2
  ->  Index Scan using ix_incident_tenant_opened_at on incident  (cost=0.14..8.16 rows=1 width=2408) (actual time=0.092..0.092 rows=0 loops=1)
        Index Cond: ((tenant_id)::text = 'default'::text)
        Filter: ((status)::text = 'OPEN'::text)
        Buffers: shared hit=2
Planning:
  Buffers: shared hit=250 read=4
Planning Time: 5.006 ms
Execution Time: 1.495 ms
```
