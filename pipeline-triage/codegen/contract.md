# CONTRACT — Pipeline Failure Triage Platform (fixed; all steps must comply)

## Modules (Maven, groupId com.publicissapient.triage, Spring Boot 3.5.6, Spring Cloud 2025.0.0, Java 21)
| Module | Port | Base package | Classpath highlights |
|---|---|---|---|
| triage-common (library) | – | `com.publicissapient.triage.common` | web, validation, security, oauth2-resource-server, spring-kafka, actuator |
| ingestion-service | 8081 | `...triage.ingestion` | common + data-redis + micrometer-prometheus + otel |
| incident-service | 8082 | `...triage.incident` | common + data-jpa + flyway + postgresql |
| diagnosis-service | 8083 | `...triage.diagnosis` | common + data-jpa + flyway + data-redis + resilience4j-spring-boot3 + aop |
| remediation-service | 8084 | `...triage.remediation` | common + data-jpa + flyway + resilience4j |
| notification-service | 8085 | `...triage.notification` | common + data-jpa + flyway + resilience4j |
| api-gateway | 8080 | `...triage.gateway` | spring-cloud-starter-gateway-server-webflux (REACTIVE; must NOT use triage-common) + oauth2-resource-server + redis-reactive + reactor-resilience4j |
Test classpath (services): spring-boot-starter-test, spring-security-test, spring-kafka-test, testcontainers (junit-jupiter, postgresql, kafka), spring-boot-testcontainers, wiremock-standalone (`com.github.tomakehurst.wiremock.*`), cucumber-java/spring/junit-platform-engine, junit-platform-suite, awaitility.

Every service main class: `@SpringBootApplication(scanBasePackages = "com.publicissapient.triage")` so common beans are picked up.
JPA services also need `@EntityScan` / `@EnableJpaRepositories` only if entities live outside the service package (they must not).

## triage-common public API (other modules depend on these exact names)
Package `com.publicissapient.triage.common.event`:
- `enum Orchestrator { AIRFLOW, ADF, DATABRICKS, GENERIC; static Orchestrator fromPath(String s) }` (case-insensitive, unknown → IllegalArgumentException); JSON value lowercase via `@JsonValue String value()` and `@JsonCreator`.
- `enum RootCauseCategory { SCHEMA_DRIFT, DATA_QUALITY, UPSTREAM_DELAY, TRANSIENT_INFRA, RESOURCE_EXHAUSTION, AUTH_PERMISSION, CODE_DEFECT, UNKNOWN }`
- `enum Severity { LOW, MEDIUM, HIGH, CRITICAL }`
- `enum DiagnosisSource { KNOWN_FIX, RULE, LLM, FALLBACK }`
- `enum ActionType { AUTO_RETRY, MANUAL_FIX }`, `enum ActionStatus { PENDING_APPROVAL, APPROVED, REJECTED, EXECUTING, SUCCEEDED, FAILED }`
- `sealed interface TriageEvent permits <the 5 records>` with `UUID eventId(); String eventType(); Instant occurredAt(); String correlationId(); String source();`
- Records (envelope fields first, then payload; field names = AsyncAPI JSON names):
  - `FailureReceivedEvent(UUID eventId, String eventType, Instant occurredAt, String correlationId, String source, Orchestrator orchestrator, String pipelineId, String taskId, String runId, int attempt, Instant failedAt, String errorMessage, String logUrl, String fingerprint)`
  - `IncidentOpenedEvent(UUID eventId, String eventType, Instant occurredAt, String correlationId, String source, UUID incidentId, String fingerprint, Orchestrator orchestrator, String pipelineId, String taskId, String runId, String errorMessage, Severity severity)`
  - `IncidentDiagnosedEvent(UUID eventId, String eventType, Instant occurredAt, String correlationId, String source, UUID incidentId, String fingerprint, Orchestrator orchestrator, String pipelineId, String runId, RootCauseCategory category, double confidence, DiagnosisSource diagnosisSource, String explanation, String suggestedFix)`
  - `RemediationEvent(UUID eventId, String eventType, Instant occurredAt, String correlationId, String source, UUID actionId, UUID incidentId, ActionType actionType, ActionStatus status, int attempt, String suggestedFix, String reason)`
  - `IncidentResolvedEvent(UUID eventId, String eventType, Instant occurredAt, String correlationId, String source, UUID incidentId, String fingerprint, RootCauseCategory category, String resolution, String resolvedBy, boolean saveAsKnownFix)`
  - Each record has a static factory `of(...)` taking only payload fields + correlationId + source that fills eventId=random UUID, eventType=topic name, occurredAt=Instant.now().
- `final class Topics` constants: `FAILURE_RECEIVED="pipeline.failure.received.v1"`, `INCIDENT_OPENED="incident.opened.v1"`, `INCIDENT_DIAGNOSED="incident.diagnosed.v1"`, `REMEDIATION_PROPOSED="remediation.proposed.v1"`, `REMEDIATION_EXECUTED="remediation.executed.v1"`, `INCIDENT_RESOLVED="incident.resolved.v1"`, `static String dlq(String topic)` → topic + ".dlq".

Package `com.publicissapient.triage.common.messaging`:
- Kafka values are JSON **strings** (`KafkaTemplate<String,String>`, String (de)serializers). Never use Spring JsonSerializer type headers.
- `@Component EventJson` (wraps the Spring `ObjectMapper`, JavaTimeModule, ISO dates): `String write(TriageEvent e)`, `<T extends TriageEvent> T read(String json, Class<T> type)` (wraps checked exceptions in `EventSerializationException extends RuntimeException`).
- `@Component EventPublisher(KafkaTemplate<String,String>, EventJson)`: `void publish(String topic, String key, TriageEvent event)`; adds Kafka header `X-Correlation-Id`.

Package `com.publicissapient.triage.common.web`:
- `CorrelationIdFilter extends OncePerRequestFilter` (`@Component`, highest precedence): reads/creates `X-Correlation-Id`, puts it in MDC key `correlationId`, echoes it in the response, clears MDC after. `static String current()` returns MDC value or a new UUID.
- `@RestControllerAdvice GlobalExceptionHandler` returning `ProblemDetail` (`application/problem+json`) with property `correlationId`: `MethodArgumentNotValidException`→400 with `errors[{field,message}]`, `NotFoundException`→404, `IllegalStateTransitionException`→409, `ConflictException`→409, `AccessDeniedException`→403, `PayloadTooLargeException`→413, other→500 (generic message).
Package `com.publicissapient.triage.common.exception`: `NotFoundException`, `ConflictException`, `IllegalStateTransitionException`, `PayloadTooLargeException` (all extend RuntimeException).

Package `com.publicissapient.triage.common.security`:
- `@Configuration @EnableMethodSecurity SecurityConfig`: stateless, CSRF off, `/actuator/health/**`, `/actuator/info`, `/actuator/prometheus` permitAll, everything else authenticated, `oauth2ResourceServer(jwt)` with `JwtRoleConverter`; `RoleHierarchy` bean via `RoleHierarchyImpl.fromHierarchy("ROLE_ADMIN > ROLE_ENGINEER\nROLE_ENGINEER > ROLE_VIEWER")` (INGESTOR is outside the hierarchy). JSON 401/403 bodies as ProblemDetail.
- `JwtRoleConverter implements Converter<Jwt, AbstractAuthenticationToken>`: maps `realm_access.roles` → `ROLE_<UPPER>` authorities; principal name = `preferred_username` else `sub`.
- Roles: `VIEWER`, `ENGINEER`, `ADMIN`, `INGESTOR`. Expressions: `hasRole('VIEWER')` (VIEWER+ via hierarchy), `hasRole('ENGINEER')`, `hasRole('ADMIN')`, `hasRole('INGESTOR')`.

## Configuration conventions (application.yml per service)
- `spring.kafka.bootstrap-servers: ${KAFKA_BOOTSTRAP:localhost:9092}`; producer/consumer String (de)serializers; consumer `group-id: <service-name>`, `auto-offset-reset: earliest`; producer `acks: all`, `enable.idempotence: true`.
- `spring.datasource.url: ${DB_URL:jdbc:postgresql://localhost:5432/triage}` the user comes from `DB_USER` (default: the service name) and the database credential from `DB_PASSWORD`, which has no default value; `spring.jpa.hibernate.ddl-auto: validate`; `spring.jpa.open-in-view: false`; Flyway schema = service name (`spring.flyway.schemas`, `spring.jpa.properties.hibernate.default_schema`).
- `spring.data.redis.host: ${REDIS_HOST:localhost}`.
- `spring.security.oauth2.resourceserver.jwt.issuer-uri: ${OIDC_ISSUER:http://localhost:8180/realms/triage}`.
- `management.endpoints.web.exposure.include: health,info,prometheus`; `management.tracing.sampling.probability: ${TRACE_SAMPLING:1.0}`; `management.otlp.tracing.endpoint: ${OTLP_ENDPOINT:http://localhost:4318/v1/traces}`.
- `logging.structured.format.console: ${LOG_FORMAT:ecs}` (JSON logs; Spring Boot 3.4+ built-in).
- Every service has `src/test/resources/application-test.yml` that disables external connections for unit/slice tests.

## Domain rules (from docs)
- Fingerprint = lowercase hex SHA-256 of `orchestrator|pipelineId|taskId|normalisedError`; normalisation: lowercase, replace UUIDs→`<uuid>`, ISO timestamps→`<ts>`, hex ≥8 chars→`<hex>`, numbers→`<n>`, collapse whitespace, first 500 chars.
- Incident status: `OPEN → DIAGNOSED → REMEDIATING → RESOLVED`, `DIAGNOSED → RESOLVED`, `OPEN|DIAGNOSED|REMEDIATING → DISMISSED`; others throw IllegalStateTransitionException. Severity: occurrenceCount ≥10 CRITICAL, ≥5 HIGH, ≥2 MEDIUM, else LOW.
- Auto-retry policy defaults: categories {TRANSIENT_INFRA, UPSTREAM_DELAY}, minConfidence 0.80, maxAttempts 3.
- Rule classifier regex table and Chain of Responsibility: see docs/06-design-patterns.md.
- Error messages are redacted (emails, bearer/JWT tokens, `password=...`, JDBC credentials, AWS keys → `[REDACTED]`) and truncated to 8192 chars before publishing.
