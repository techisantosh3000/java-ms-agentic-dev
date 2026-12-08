# One correlation id: gateway, service, Kafka header, consumer

The path of one `X-Correlation-Id`, hop by hop, with the class that does the work and the unit test that asserts it.
This is evidence from unit tests with in-memory request and record objects. It is not a trace captured from a running
cluster.

| Hop | What happens | Class | Test that asserts it |
|---|---|---|---|
| 1. Edge | The gateway keeps the caller's id or creates one, forwards it, echoes it and writes it into its access log line | `CorrelationIdGlobalFilter.java` | `CorrelationIdGlobalFilterTest.java`; gateway `StructuredLoggingTest.java` |
| 2. Service (HTTP) | The servlet filter binds the header to the logging context for the request | `CorrelationIdFilter.java` | `CorrelationIdFilterTest.java`; `CorrelationPropagationTest.java` |
| 3. Producer | The event carries the id and the publisher writes it into the Kafka record header | `IngestionService.java`, `EventPublisher.java` | `EventPublisherTest.java`; `CorrelationPropagationTest.java` |
| 4. Consumer | The record interceptor binds the header to the logging context and removes it after the record | `CorrelationIdRecordInterceptor.java` | `CorrelationIdRecordInterceptorTest.java`; `CorrelationPropagationTest.java` |
| 5. Listener | Listeners bind `event.correlationId()` around their work and pass it to the next event | `DiagnosisEventListener.java` (also the incident, remediation and notification listeners) | `DiagnosisEventListenerTest.java` |

`triage-common/src/test/java/com/publicissapient/triage/common/messaging/CorrelationPropagationTest.java` follows one
random id through hops 2 to 4 in a single test: HTTP header, `CorrelationIdFilter`, `EventPublisher`, record header,
`CorrelationIdRecordInterceptor`, logging context. Hop 1 is asserted separately in the gateway module, because the
gateway does not depend on `triage-common`.

Source folders:
- gateway: `api-gateway/src/main/java/com/publicissapient/triage/gateway/filter/`
- shared: `triage-common/src/main/java/com/publicissapient/triage/common/web/` and `.../common/messaging/`

Run:

```
mvn -B -ntp -q test "-Dtest=Correlation*Test" "-Dsurefire.failIfNoSpecifiedTests=false"
```

Distributed tracing (W3C trace context over Kafka) is a separate mechanism; see `docs/OBSERVABILITY.md`.
