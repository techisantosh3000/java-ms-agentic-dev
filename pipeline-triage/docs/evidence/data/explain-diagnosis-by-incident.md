# EXPLAIN: diagnosis-by-incident

Captured 2026-12-03T20:06Z. Source: DiagnosisRepository.findByIncidentId.
Table rows: 0. Verdict: no sequential scan.

```sql
SELECT * FROM diagnosis.diagnosis WHERE tenant_id = 'default' AND incident_id = '00000000-0000-0000-0000-000000000000'
```

```
Index Scan using ix_diagnosis_tenant on diagnosis  (cost=0.14..8.16 rows=1 width=2382) (actual time=0.025..0.026 rows=0 loops=1)
  Index Cond: ((tenant_id)::text = 'default'::text)
  Filter: (incident_id = '00000000-0000-0000-0000-000000000000'::uuid)
  Buffers: shared hit=2
Planning:
  Buffers: shared hit=147 read=2
Planning Time: 4.174 ms
Execution Time: 0.223 ms
```
