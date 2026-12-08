# Backup and restore drill

Run 20261204074214 (UTC).

RESULT: PASS

| database | table | source rows | restored rows |
|---|---|---|---|
| incident | failure_occurrence | 0 | 0 |
| incident | flyway_schema_history | 2 | 2 |
| incident | incident | 0 | 0 |
| incident | processed_event | 0 | 0 |
| diagnosis | diagnosis | 0 | 0 |
| diagnosis | flyway_schema_history | 2 | 2 |
| diagnosis | known_fix | 0 | 0 |
| diagnosis | processed_event | 0 | 0 |
| remediation | flyway_schema_history | 2 | 2 |
| remediation | processed_event | 0 | 0 |
| remediation | remediation_action | 0 | 0 |
| remediation | remediation_policy | 1 | 1 |
| notification | flyway_schema_history | 2 | 2 |
| notification | notification_delivery | 0 | 0 |
| notification | processed_event | 0 | 0 |
