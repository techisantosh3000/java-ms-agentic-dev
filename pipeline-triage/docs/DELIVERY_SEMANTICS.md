# Delivery semantics, event guarantees and degradation

## Claims and the tests that demonstrate them

| Claim | Test class | What the test shows, and what it does not |
|---|---|---|
| Ordering: events of one pipeline or incident share a record key, so they share a partition | `IngestionServiceTest`, `DiagnosisServiceTest`, `EventPublisherTest` | the key each producer sets and that it is sent; per-partition ordering itself is Kafka's guarantee and no test exercises it |
| Ordering and parallelism: every topic is declared with a fixed partition count | `KafkaTopicsConfigTest` | partitions and retention of each topic and its dead-letter twin |
| Retry with backoff: 3 retries after 1 s, 2 s and 4 s | `KafkaErrorHandlingConfigTest` | three redeliveries before dead-lettering, and the configured delays; delays are not timed against a broker |
| Dead-letter: permanent failures go there at once, others after the retries | `KafkaErrorHandlingConfigTest`, `DeadLetterIT` | unit test of the handler; `DeadLetterIT` shows it with a real broker (needs Docker) |
| Idempotent consumer: an event id already processed is not applied again | `IdempotentConsumerTest`, `IncidentEventListenerTest` | one `IdempotentConsumerTest` in each of the four consuming services, including a concurrent insert |
| Duplicate webhooks are published once within 24 hours | `IngestionServiceTest`, `RedisIdempotencyStoreTest` | the key and its expiry; the behaviour when Redis is down |

Topic names: `triage-common/.../event/Topics.java`. Declared in `KafkaTopicsConfig` (retention 7 days, DLQ 14 days;
replication factor `triage.kafka.replicas`, default 1).

## Common rules
- Producers: `acks=all`, idempotent producer.
- Delivery: at-least-once. Consumers record processed event ids (`processed_event` tables) in the same transaction as
  their change, or are naturally idempotent.
- Ordering: per partition, so per key. No ordering across topics.
- Retry: 3 retries with 1 s, 2 s, 4 s backoff, then `<topic>.dlq`. Serialization errors and
  `IllegalArgumentException` go to the DLQ at once (`KafkaErrorHandlingConfig`).

## Topics
| Topic constant | Partitions | Key | Producer | Consumers (group) |
|---|---|---|---|---|
| `FAILURE_RECEIVED` | 6 | `pipelineId` | ingestion | incident |
| `INCIDENT_OPENED` | 6 | incident id | incident | diagnosis, diagnosis-service-log-archive, notification |
| `INCIDENT_DIAGNOSED` | 6 | incident id | diagnosis | incident, remediation, notification |
| `REMEDIATION_PROPOSED` | 3 | incident id | remediation | notification |
| `REMEDIATION_EXECUTED` | 3 | incident id | remediation | incident, notification |
| `INCIDENT_RESOLVED` | 3 | incident id | incident | diagnosis, notification |

Event schemas: `api/asyncapi/triage-events.yaml`. Each topic has a `.dlq` twin with the same partition count.

## Degradation
| Service | Kafka down | Redis down | PostgreSQL down |
|---|---|---|---|
| ingestion | the send is asynchronous: answers 202 while the producer has cluster metadata (a fresh instance may block and fail instead); the event can be lost (see below) | accepts every webhook, no duplicate suppression | not used |
| incident | consumes nothing, resumes from committed offsets; API still reads | not used | API fails with 500; listeners retry, then dead-letter |
| diagnosis | idle until the broker returns | known fixes read from the database | listeners retry, then dead-letter; API fails |
| remediation | idle; approvals change state but their events may not be published | not used | approvals and listener fail; listener dead-letters after retries |
| notification | idle | not used | listener retries, then dead-letters |
| api-gateway | unaffected | rate limit not applied, requests pass | unaffected (backends answer errors) |
| bff | unaffected | sessions unavailable: UI sign-in and calls fail | unaffected (downstream errors become problems or a degraded view) |

These rows follow the code and configuration; no broker, cache or database outage has been injected in a live test.

## Known gaps
- **No transactional outbox.** Publishing is not atomic with the database change. `IngestionService.publish` does not
  wait for the broker: if the send finally fails it is only logged, and the idempotency key already set makes a
  re-delivered webhook count as a duplicate for 24 h. For ingestion the at-least-once guarantee therefore starts when
  the broker has acknowledged the record. Fix: wait for the acknowledgement and release the key on failure, or add an
  outbox.
- A database outage longer than the retry window moves records to the DLQ; replay them (see
  [runbooks](RUNBOOKS.md#dlt-replay)).
