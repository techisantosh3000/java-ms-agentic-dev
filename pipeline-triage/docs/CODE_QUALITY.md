# Code quality gates

Last local run: 2026-12-04, JDK 21.0.11, Maven 3.8.8.

## Rules, commands and reports

| Gate | Rules | Command | Report |
|---|---|---|---|
| Spotless | no unused imports, no trailing whitespace, final newline, 4-space indentation; line endings preserved. It enforces the existing style and does not re-wrap lines | `mvn -B -ntp spotless:check` | console; evidence/quality/spotless.log |
| Checkstyle | `checkstyle.xml`: 120 columns, no tabs, no unused or star imports, naming, braces, `default` in switches, no `==` on strings | `mvn -B -ntp test-compile checkstyle:check` | `*/target/checkstyle-result.xml`; evidence/quality/checkstyle.log |
| SpotBugs | threshold Medium, effort Default, exclusions with reasons in `spotbugs-exclude.xml` | `mvn -B -ntp test-compile spotbugs:check` | `*/target/spotbugsXml.xml`; evidence/quality/spotbugs.log |
| ArchUnit | listed below | `mvn -B -ntp test "-Dtest=*ArchitectureTest" "-Dsurefire.failIfNoSpecifiedTests=false"` | `*/target/surefire-reports/`; evidence/quality/architecture.log |
| Mutation testing | diagnosis rules and incident state machine ([testing](TESTING.md)) | `python scripts/mutation.py` | evidence/quality/pit/; evidence/quality/mutation.log |
| JaCoCo | line coverage floor per module ([testing](TESTING.md)) | `mvn -B -ntp verify` | `*/target/site/jacoco/` |
| Contract tests | controllers match the OpenAPI files | `mvn -B -ntp -q test "-Dtest=*Contract*" "-Dsurefire.failIfNoSpecifiedTests=false"` | `*/target/surefire-reports/` |
| dependency-check | `pom.xml` default fails at CVSS 9; CI and the scripts pass 7; suppressions in `dependency-check-suppressions.xml` (none) | `scripts/quality.ps1 -DependencyCheck` | `target/dependency-check-report.html` |

`scripts/quality.ps1` (or `scripts/quality.sh`) runs Spotless, Checkstyle, SpotBugs, ArchUnit and PIT and writes
evidence/quality/summary.txt. Spotless, Checkstyle and SpotBugs are also bound to `verify`. dependency-check is not
bound to a phase: its first run downloads the NVD data, which needs a network and is slow without `NVD_API_KEY`.
Later runs reuse the local data.

## Result of the last run

| Check | Result |
|---|---|
| `mvn -B -ntp verify` (no gate skipped) | `BUILD SUCCESS`, 9 min 41 s (log: evidence/quality/verify.log) |
| Unit tests (surefire) | 737 run, 0 failures, 0 errors, 1 skipped (`S3CloudSmokeTest`) |
| Integration tests (failsafe) | 12 run, 0 failures, 0 errors, 0 skipped |
| `scripts/quality.ps1` | spotless: PASS; checkstyle: PASS; spotbugs: PASS; architecture: PASS; mutation: PASS; dependency-check: NOT RUN |
| `scripts/quality.sh` | **not run** |
| dependency-check | **not run** |
| GitHub Actions | **not run** |
| `python -m pytest -q scripts codegen/tests` | 209 passed, **2 failed**: `test_independent_scanner_finds_nothing` (the scan below) and `test_repo_itself_is_healthy` (byte-order mark in `.claude/settings.json`, written by `scripts/allow-pom.ps1`) |
| `python scripts/secret_scan_evidence.py` | PASS, 0 literals |
| `python scripts/third_party_scan.py` | **FAIL, 58 findings**, all "Hex High Entropy String" in `MANIFEST.json` files under `evidence-archive/` (not reviewed one by one) |
| `python scripts/check_quality.py` | **FAIL, 7 problems**: the data evidence files, which need a [human run](DATA.md) |

## Architecture rules
`arch-rules/src/test/java` holds the rules; every module has one `*ArchitectureTest` that applies them to its bytecode
(`triage-common` checks the two coding rules and that a broken rule fails).
- `web` does not depend on `persistence`; `service` does not depend on `web`; `persistence` and `domain` depend on
  neither `web` nor `service`.
- No service depends on another service's packages.
- A controller does not depend on a repository.
- No standard streams; no field injection; neither a `web` type nor a record is an entity.

Allowed exception: any layer may use `common.web.CorrelationIdFilter`, because services call its static `current()` to
copy the correlation id from the logging context into events; no servlet type or request handling is involved.

Limit: a controller that returns an entity type is not detected. `scripts/test_architecture.py`, an earlier source-text
check, still runs with the script tests.

## Fixed while turning the gates on
- Architecture: `FailureWebhookRequest` and `WebhookAccepted` moved from `ingestion.web` to `ingestion.domain`, and
  `IncidentView` from `bff.web` to `bff.service` (lower layers imported them).
- Checkstyle: long lines, two unused imports, one switch without `default`.
- SpotBugs: nullable `TransactionTemplate` results in `RemediationService`; a refresh token read twice in
  `KeycloakLogoutHandler`; response records now copy their collections; the lazy load in incident-service moved to
  `Incident.loadOccurrences()` (a first attempt broke `TenantIsolationIT` with a lazy-initialisation error, which is
  why that test is the proof of the final version).
- CI: the Trivy command in `image-scan` lacked a line continuation, so the uploaded report would have been empty.
