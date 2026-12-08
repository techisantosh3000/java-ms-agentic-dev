# EXPLAIN: notification-by-incident

Captured 2026-12-03T20:06Z. Source: no repository finder; notification_delivery has no recipient column.
Table rows: 0. Verdict: no sequential scan.

```sql
SELECT * FROM notification.notification_delivery WHERE tenant_id = 'default' AND incident_id = '00000000-0000-0000-0000-000000000000' ORDER BY created_at
```

```
Index Scan using ix_notification_delivery_tenant on notification_delivery  (cost=0.14..8.16 rows=1 width=474) (actual time=0.058..0.059 rows=0 loops=1)
  Index Cond: ((tenant_id)::text = 'default'::text)
  Filter: (incident_id = '00000000-0000-0000-0000-000000000000'::uuid)
  Buffers: shared hit=2
Planning:
  Buffers: shared hit=134 read=4
Planning Time: 10.727 ms
Execution Time: 0.201 ms
```
