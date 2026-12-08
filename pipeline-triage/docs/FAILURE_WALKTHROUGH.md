# Walkthrough: an external dependency is down

All tests cited are unit tests with in-process stubs (LOCAL). **No outage of Slack or of the object store has been
injected into a running stack.**

## A. Notification channel (Slack) is down
Slack is off by default (`SLACK_ENABLED=false`); the log channel is then the only one.

| Step | What happens | Proof |
|---|---|---|
| What the user sees | No Slack message; other channels are still served | `NotificationDispatcherTest.aFailingChannelDoesNotStopTheOthers` |
| Effect on the UI | Incidents and approvals are unaffected: notification is a separate consumer | DESIGNED-ONLY (no test) |
| Retries | A server error is tried 3 times; a rejection (client error) is not retried | `SlackNotifierResilienceTest.aServerErrorIsTriedThreeTimes`, `aRejectedMessageIsNotRetriedOrCountedByTheCircuitBreaker` |
| Slow answer | The call times out (configured 5 s); the webhook address is not revealed | `SlackNotifierTest.aSlowResponseTimesOutWithoutRevealingTheWebhook` |
| Circuit | Opens and Slack is no longer called (configured: 50 % of 10 calls, 30 s open) | `SlackNotifierResilienceTest.anOpenCircuitStopsCallingSlack`; the configured numbers are DESIGNED-ONLY |
| Dead letters | **None.** The failure is caught and saved as a FAILED row in `notification_delivery`; the Kafka record is acknowledged | `NotificationDispatcherTest.aFailingChannelDoesNotStopTheOthers` |
| Metrics | No platform counter for failed deliveries. Circuit breaker metrics for `slack` are not asserted by any test | DESIGNED-ONLY |
| Alerts | **No alert rule** covers failed notifications | DESIGNED-ONLY |
| Recovery | The circuit lets calls through again after the wait. Failed notifications are **not** re-sent; find them by status FAILED | DESIGNED-ONLY |

## B. Log archive (S3-compatible store) is down
Off by default (`LOG_ARCHIVE_ENABLED=false`). Details: [object storage evidence](evidence/cloud-native.md).

| Step | What happens | Proof |
|---|---|---|
| What the user sees | No download link is offered | `ObjectStoreFailureTest.deniedAccessFailsTheWriteHidesTheDownloadAndIsCounted` |
| Effect on diagnosis | Not delayed: the archive listener has its own consumer group | DESIGNED-ONLY (no test) |
| Timeout | A hanging store is cut off after 3 s | `ObjectStoreFailureTest.aHangingStoreIsCutOffByTheRequestTimeout` |
| Circuit | `logArchive` opens and the store is not called | `ObjectStoreFailureTest.anOpenCircuitStopsCallingTheStore` |
| Retries and dead letters | 3 retries after 1, 2 and 4 s, then `incident.opened.v1.dlq` | `ObjectStoreFailureTest.theRecordIsRetriedAndThenKeptOnTheDeadLetterTopic` |
| Metrics | `triage.logarchive.failures`, tags `operation` and `reason` | `ObjectStoreFailureTest` |
| Alerts | **No alert rule** uses this metric | DESIGNED-ONLY |
| Recovery | Restore the store, then replay the dead-letter records by hand ([runbook](RUNBOOKS.md#dlt-replay)) within the topic retention | DESIGNED-ONLY |
