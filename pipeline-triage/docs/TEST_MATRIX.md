# Test strategy and matrix

## Strategy

- **Pyramid**: many unit tests (JUnit 5, AssertJ, Mockito; no Docker or network), controller and security slice tests,
  Cucumber scenarios for the three core rules, few container tests (`*IT`, Testcontainers), one smoke test against a
  running stack.
- **Data**: builder helpers in a `TestData` class per Java module and webhook samples in `test-data/failures/`.
  Secrets in tests are generated at run time.
- **Fakes or containers**: ports have deterministic fakes (`StubLlmClient`, `SimulatedOrchestratorClient`,
  `LogNotifier`, `TestIdentityProvider`). Containers are used where behaviour depends on the real product:
  PostgreSQL, Kafka.
- **Coverage floor**: 60 % line coverage per module (`coverage.minimum` in `pom.xml`), enforced by `mvn verify`.

## Highest-risk flows

| Risk | Suites | Level | Command (add `mvn -B -ntp -q`) |
|---|---|---|---|
| Unsafe automatic retry | `RemediationPolicyTest`, `RemediationPolicyEdgeTest`, `RemediationServiceTest`, `features/auto_remediation.feature` | unit, BDD | `-pl remediation-service -am test` |
| Approval by the wrong role | `RemediationControllerTest`, `RemediationSecurityTest` | security | `-pl remediation-service -am test` |
| Duplicate incidents | `FingerprinterTest`, `IncidentDedupTest`, `features/incident_dedup.feature`, `IncidentFlowIT` | unit, BDD, integration | `-pl ingestion-service,incident-service -am verify` |
| Lost or twice processed events | `IdempotentConsumerTest`, `KafkaErrorHandlingConfigTest`, `DeadLetterIT` | unit, integration | `-pl incident-service -am verify` |
| Wrong or missing diagnosis | `DiagnosisChainTest`, `RuleClassifierTest`, `RuleClassifierEdgeTest`, `OllamaLlmClientTest`, `features/diagnosis_chain.feature`, `DiagnosisFlowIT` | unit, BDD, integration | `-pl diagnosis-service -am verify` |
| Remediation end to end | `RemediationFlowIT`, `AirflowOrchestratorClientTest` | integration | `-pl remediation-service -am verify` |
| Cross-tenant access | `TenantFilterTest`, `TenantPropagationTest`, `TenantIsolationIT` | tenant | `-pl incident-service -am verify` |
| Edge bypass | `GatewaySecurityTest`, `InternalHeaderEdgeTest`, `PublicEdgeTest`, `SecurityConfigTest`, `JwtRoleConverterTest`, every `*SecurityTest` | security | `test` |
| Token exposure in the browser | `BffApiTest`, `BffTokenRelayE2ETest`, `frontend/src/api.test.ts` | security, UI | `-pl bff -am test`; `npm test` in `frontend` |
| Secrets in logs or repository | `LogRedactorTest`, `scripts/test_secret_hygiene.py`, gitleaks job | unit, static | `python -m unittest discover -s scripts -p "test_*.py"` |
| Lost trace or correlation | `KafkaTracePropagationTest`, `KafkaTraceContinuationTest`, `CorrelationIdRecordInterceptorTest` | unit | `test` |
| Notification failure | `NotificationDispatcherTest`, `SlackNotifierResilienceTest`, `NotificationEdgeTest` | unit | `-pl notification-service -am test` |
| Deployment drift | `codegen/tests`, `scripts/test_bff_wiring.py`, `scripts/test_image_tags.py`, `scripts/test_hardening.py`, `scripts/check_docs.py` | static | `python -m pytest -q codegen/tests` |
| Whole platform | `scripts/smoke_test.py`, `scripts/check_traces.py` | smoke | needs a running stack |

CI runs these in [separate jobs](CI_CD.md). Gaps: no load, soak or chaos tests; no browser end-to-end test; diagnosis
accuracy is not measured.
