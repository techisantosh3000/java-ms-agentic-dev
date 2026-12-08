# ADR-0001: Kafka as the event backbone

**Status:** Accepted

## Context
Ingestion, incident handling, diagnosis, remediation and notification run at different speeds; an LLM or orchestrator outage must not block webhooks.

## Options considered
1. Synchronous REST chain.
2. RabbitMQ work queues.
3. Kafka topics with consumer groups.

## Decision
Option 3. One topic per event type, JSON, versioned names (`*.v1`), a `.dlq` topic per source topic (`KafkaTopicsConfig`).

## Consequences
- Services are decoupled and can replay within the 7-day retention.
- Delivery is at-least-once: every consumer must be idempotent.
- Ordering holds per partition only.
- Locally one broker with replication factor 1: no broker fault tolerance.
- Producers publish after the state change without an outbox, so a broker outage can lose an event ([DELIVERY_SEMANTICS](../DELIVERY_SEMANTICS.md#known-gaps)).
