---
id: 12
model: sonnet
title: notification-service: Observer fan-out with delivery log
context: triage-common/src/main/java/**/event/*.java, triage-common/src/main/java/**/messaging/*.java
verify: mvn -B -ntp -q -pl notification-service -am test
---
Create in `notification-service`, package `com.publicissapient.triage.notification`:
1. `NotificationApplication`.
2. Observer: `domain.Notification` record(UUID incidentId, String eventType, String title, String body, Severity severity /*nullable*/); `channel.Notifier` interface { String channel(); void send(Notification n); }; `channel.LogNotifier` (@Component, always on), `channel.SlackNotifier` (@ConditionalOnProperty triage.notify.slack.enabled=true; RestClient POST to `${SLACK_WEBHOOK_URL}` `{"text": ...}`; `@Retry(name="slack")` + `@CircuitBreaker(name="slack")`).
3. `service.NotificationFormatter`: builds human-readable messages for IncidentOpened, IncidentDiagnosed (category, confidence %, suggested fix), RemediationEvent (PENDING_APPROVAL → "Approval needed"), IncidentResolved.
4. `service.NotificationDispatcher`: publishes a Spring `NotificationRequested` application event; `@EventListener` dispatches to every Notifier; each delivery is saved as `domain.NotificationDelivery` entity (table notification_delivery: status SENT/FAILED, attempts, channel) — one failing channel must not stop the others.
5. `messaging.NotificationEventListener` for INCIDENT_OPENED, INCIDENT_DIAGNOSED, REMEDIATION_PROPOSED, REMEDIATION_EXECUTED, INCIDENT_RESOLVED (group notification-service, idempotent via processed_event).
6. Flyway V1 (schema notification), application.yml (port 8085), application-test.yml.
Tests: `NotificationFormatterTest`, `NotificationDispatcherTest` (two notifiers, one throws → other still called, two deliveries saved with SENT/FAILED), `SlackNotifierTest` with WireMock.
7. LESSON L5 (mandatory): `NotificationSecurityTest` (`@SpringBootTest` + MockMvc, test profile): `/actuator/health` and `/actuator/prometheus` return 200 without a token; any other path returns 401. Event-only services still need a security test.
