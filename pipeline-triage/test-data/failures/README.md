# Failure webhook samples

Bodies for `POST /api/v1/webhooks/{orchestrator}`; the orchestrator is the second part of the file name
(`airflow`, `adf`, `databricks`, `generic`). `attributes.expectedCategory` is the category the rule classifier
(docs/06) should return; it is ignored by the service.

| File | Orchestrator | Expected category |
|---|---|---|
| 01-airflow-schema-drift.json | airflow | SCHEMA_DRIFT |
| 02-adf-data-quality.json | adf | DATA_QUALITY |
| 03-airflow-upstream-delay.json | airflow | UPSTREAM_DELAY |
| 04-databricks-transient-infra.json | databricks | TRANSIENT_INFRA (auto-retry) |
| 05-databricks-resource-exhaustion.json | databricks | RESOURCE_EXHAUSTION |
| 06-adf-auth-permission.json | adf | AUTH_PERMISSION (also contains fake secrets for redaction) |
| 07-airflow-code-defect.json | airflow | CODE_DEFECT |
| 08-databricks-code-defect.json | databricks | CODE_DEFECT |
| 09-airflow-duplicate-burst.json | airflow | TRANSIENT_INFRA — a JSON **array**: post each element; one is an exact re-delivery, all share one fingerprint → one incident |
| 10-generic-unclassifiable.json | generic | UNKNOWN (LLM or FALLBACK) |

All credentials, tokens and addresses are fake.
