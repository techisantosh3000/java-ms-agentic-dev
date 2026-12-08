# EXPLAIN: remediation-by-incident

Captured 2026-12-03T20:06Z. Source: RemediationActionRepository.findByIncidentId.
Table rows: 0. Verdict: no sequential scan.

```sql
SELECT * FROM remediation.remediation_action WHERE tenant_id = 'default' AND incident_id = '00000000-0000-0000-0000-000000000000'
```

```
Index Scan using ix_remediation_action_tenant on remediation_action  (cost=0.14..8.16 rows=1 width=2030) (actual time=0.019..0.020 rows=0 loops=1)
  Index Cond: ((tenant_id)::text = 'default'::text)
  Filter: (incident_id = '00000000-0000-0000-0000-000000000000'::uuid)
  Buffers: shared hit=2
Planning:
  Buffers: shared hit=144 read=2
Planning Time: 2.501 ms
Execution Time: 0.116 ms
```
