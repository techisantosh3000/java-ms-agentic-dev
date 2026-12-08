# Outcome measurement on a replayed workload

The workload is **REPLAYED** and **SYNTHETIC**: 200 failure events generated from a fixed random seed
(`test-data/replay/failures-200.tsv`), fed through the real code in unit tests. No production or customer data, no
running platform and no LLM is involved. The tables between the markers are written by the tests; do not edit them.

Run again (ingestion first: it owns the data set):

```
mvn -B -ntp -q -pl ingestion-service,diagnosis-service -am test "-Dtest=OutcomeReplayTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

## Formula

- Duplicate-alert reduction = (events - distinct fingerprints) / events x 100. Without the platform every event is one
  alert; with it, events that share a fingerprint roll up into one incident.
- Rule-diagnosis coverage = events categorised by a rule / events x 100.

## Duplicate alerts (outcome O1)

Real code: `ingestion-service/src/main/java/com/publicissapient/triage/ingestion/domain/LogRedactor.java` and
`ingestion-service/src/main/java/com/publicissapient/triage/ingestion/domain/Fingerprinter.java`.
Test: `ingestion-service/src/test/java/com/publicissapient/triage/ingestion/OutcomeReplayTest.java`.

<!-- replay:fingerprint -->
| Measure | Value |
|---|---|
| Random seed | 20261201 |
| Events replayed (SYNTHETIC) | 200 |
| Distinct underlying faults in the sample | 19 |
| Distinct fingerprints (incidents that would be opened) | 33 |
| Fingerprints from the 18 faults with only numeric, id or time variation | 18 |
| Different faults merged into one fingerprint | 0 |
| Duplicate-alert reduction | 83.5 % |
<!-- /replay:fingerprint -->

## Rule diagnosis

Real code: `diagnosis-service/src/main/java/com/publicissapient/triage/diagnosis/domain/RuleClassifier.java`.
Test: `diagnosis-service/src/test/java/com/publicissapient/triage/diagnosis/OutcomeReplayTest.java`.

<!-- replay:rules -->
| Measure | Value |
|---|---|
| Events replayed (SYNTHETIC) | 200 |
| Categorised by a rule | 156 |
| Left for the LLM or the fallback | 44 |
| Rule-diagnosis coverage | 78.0 % |
| Rule category equal to the generator's own label, among matched events | 156 of 156 |

| Generator label | Events | Matched by a rule |
|---|---|---|
| AUTH_PERMISSION | 19 | 19 |
| CODE_DEFECT | 17 | 17 |
| DATA_QUALITY | 22 | 22 |
| RESOURCE_EXHAUSTION | 20 | 20 |
| SCHEMA_DRIFT | 22 | 22 |
| TRANSIENT_INFRA | 29 | 29 |
| UNCLASSIFIED | 44 | 0 |
| UPSTREAM_DELAY | 27 | 27 |
<!-- /replay:rules -->

## Limits

- Both percentages are set largely by choices in the generator: how many distinct faults exist for 200 events, and how
  many of the templates were written with a rule in mind. A different mix gives different numbers. They show how the
  code behaves on this mix, not what a real estate of pipelines would see.
- The reduction assumes every incident stays open for the whole replay. A resolved incident that recurs opens a new one.
- The idempotency check for re-delivered webhooks is not part of the replay.
- One template varies by a random word on purpose: the normaliser does not collapse it, so each such event counts as a
  separate incident.
- Agreement with the generator's own label is a consistency check, not diagnosis accuracy (outcome O5), which needs
  labels from engineers on real failures.
- No manual process was measured, so no before-and-after comparison with real teams is claimed.
