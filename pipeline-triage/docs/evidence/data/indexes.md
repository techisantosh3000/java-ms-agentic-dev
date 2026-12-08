# Indexes per table

Captured 2026-12-03T20:06Z.

## incident

```
failure_occurrence|failure_occurrence_pkey|CREATE UNIQUE INDEX failure_occurrence_pkey ON incident.failure_occurrence USING btree (event_id)
failure_occurrence|ix_failure_occurrence_incident_failed_at|CREATE INDEX ix_failure_occurrence_incident_failed_at ON incident.failure_occurrence USING btree (incident_id, failed_at DESC)
flyway_schema_history|flyway_schema_history_pk|CREATE UNIQUE INDEX flyway_schema_history_pk ON incident.flyway_schema_history USING btree (installed_rank)
flyway_schema_history|flyway_schema_history_s_idx|CREATE INDEX flyway_schema_history_s_idx ON incident.flyway_schema_history USING btree (success)
incident|incident_pkey|CREATE UNIQUE INDEX incident_pkey ON incident.incident USING btree (id)
incident|ix_incident_pipeline_opened_at|CREATE INDEX ix_incident_pipeline_opened_at ON incident.incident USING btree (pipeline_id, opened_at DESC)
incident|ix_incident_status_opened_at|CREATE INDEX ix_incident_status_opened_at ON incident.incident USING btree (status, opened_at DESC)
incident|ix_incident_tenant_opened_at|CREATE INDEX ix_incident_tenant_opened_at ON incident.incident USING btree (tenant_id, opened_at DESC)
incident|ux_incident_active_fingerprint|CREATE UNIQUE INDEX ux_incident_active_fingerprint ON incident.incident USING btree (tenant_id, fingerprint) WHERE ((status)::text = ANY ((ARRAY['OPEN'::character varying, 'DIAGNOSED'::character varying, 'REMEDIATING'::character varying])::text[]))
processed_event|processed_event_pkey|CREATE UNIQUE INDEX processed_event_pkey ON incident.processed_event USING btree (event_id)
```

## diagnosis

```
diagnosis|diagnosis_pkey|CREATE UNIQUE INDEX diagnosis_pkey ON diagnosis.diagnosis USING btree (id)
diagnosis|ix_diagnosis_fingerprint|CREATE INDEX ix_diagnosis_fingerprint ON diagnosis.diagnosis USING btree (fingerprint)
diagnosis|ix_diagnosis_tenant|CREATE INDEX ix_diagnosis_tenant ON diagnosis.diagnosis USING btree (tenant_id, created_at)
diagnosis|ux_diagnosis_incident|CREATE UNIQUE INDEX ux_diagnosis_incident ON diagnosis.diagnosis USING btree (incident_id)
flyway_schema_history|flyway_schema_history_pk|CREATE UNIQUE INDEX flyway_schema_history_pk ON diagnosis.flyway_schema_history USING btree (installed_rank)
flyway_schema_history|flyway_schema_history_s_idx|CREATE INDEX flyway_schema_history_s_idx ON diagnosis.flyway_schema_history USING btree (success)
known_fix|ix_known_fix_category|CREATE INDEX ix_known_fix_category ON diagnosis.known_fix USING btree (category)
known_fix|known_fix_pkey|CREATE UNIQUE INDEX known_fix_pkey ON diagnosis.known_fix USING btree (tenant_id, fingerprint)
processed_event|processed_event_pkey|CREATE UNIQUE INDEX processed_event_pkey ON diagnosis.processed_event USING btree (event_id)
```

## remediation

```
flyway_schema_history|flyway_schema_history_pk|CREATE UNIQUE INDEX flyway_schema_history_pk ON remediation.flyway_schema_history USING btree (installed_rank)
flyway_schema_history|flyway_schema_history_s_idx|CREATE INDEX flyway_schema_history_s_idx ON remediation.flyway_schema_history USING btree (success)
processed_event|processed_event_pkey|CREATE UNIQUE INDEX processed_event_pkey ON remediation.processed_event USING btree (event_id)
remediation_action|ix_remediation_action_incident|CREATE INDEX ix_remediation_action_incident ON remediation.remediation_action USING btree (incident_id, created_at)
remediation_action|ix_remediation_action_pending|CREATE INDEX ix_remediation_action_pending ON remediation.remediation_action USING btree (status) WHERE ((status)::text = 'PENDING_APPROVAL'::text)
remediation_action|ix_remediation_action_tenant|CREATE INDEX ix_remediation_action_tenant ON remediation.remediation_action USING btree (tenant_id, status)
remediation_action|remediation_action_pkey|CREATE UNIQUE INDEX remediation_action_pkey ON remediation.remediation_action USING btree (id)
remediation_policy|remediation_policy_pkey|CREATE UNIQUE INDEX remediation_policy_pkey ON remediation.remediation_policy USING btree (tenant_id, id)
```

## notification

```
flyway_schema_history|flyway_schema_history_pk|CREATE UNIQUE INDEX flyway_schema_history_pk ON notification.flyway_schema_history USING btree (installed_rank)
flyway_schema_history|flyway_schema_history_s_idx|CREATE INDEX flyway_schema_history_s_idx ON notification.flyway_schema_history USING btree (success)
notification_delivery|ix_notification_delivery_incident|CREATE INDEX ix_notification_delivery_incident ON notification.notification_delivery USING btree (incident_id, created_at)
notification_delivery|ix_notification_delivery_tenant|CREATE INDEX ix_notification_delivery_tenant ON notification.notification_delivery USING btree (tenant_id, created_at)
notification_delivery|notification_delivery_pkey|CREATE UNIQUE INDEX notification_delivery_pkey ON notification.notification_delivery USING btree (id)
processed_event|processed_event_pkey|CREATE UNIQUE INDEX processed_event_pkey ON notification.processed_event USING btree (event_id)
```
