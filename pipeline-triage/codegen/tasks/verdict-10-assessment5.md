Goal: act on every "What to change" and "What to do next" item of assessment 5 that can be done from the repository, and pass `python scripts/check_verdict10.py` (it includes all verdict-9 checks). Edit in place; create a file only if it is missing. Never read or print `.env`. No git push. Do NOT start containers or run M4/M5/M6; the user runs one live run afterwards. Be factual: never write that something ran, was measured or verified unless a committed log or test proves it. Do not invent exports from Slingshot, Backlog.ai, Jira or AWS.
Order: A first (it blocks the level), then B to J. After each part run `python scripts/check_verdict10.py` and fix what it names.

PART A - SECRETS: make a real scanner say zero (item 1 and 3 of "what to do next")
The reviewer still flags the same files although the homemade scan was clean, so use an independent scanner as the measure.
1. `pip install detect-secrets==1.5.0` if missing. Run `python scripts/third_party_scan.py` (prints file:line:type, never values). Fix EVERY finding IN THE SOURCE (not by masking): remove the literal, read from env / Kubernetes Secret / Terraform sensitive or random value, generate test values at runtime (random UUID/bytes), build any AWS documentation example values at runtime instead of writing them out. Repeat until it prints `THIRD-PARTY SCAN PASS (0 findings)`.
2. Then `python scripts/package_submission.py --explain` must print `0 secret-like literal(s)` and `python scripts/secret_scan_evidence.py` must pass.
3. Named files from the report: `.github/workflows/ci.yml`, `bff/.../client/GatewayClient.java` (credentials fetched at runtime only, no literal, no fallback), `diagnosis-service/.../archive/SigV4Signer.java` (credentials are constructor/provider inputs from configuration, never literals, and tests build keys at runtime), `infra/terraform/aws/main.tf` and every module (no defaults for secrets, `sensitive = true`), all test fixtures, `scripts/smoke_test.py` and other helpers (read from env, fail with a clear message when unset).
4. Where a fixed credential is unavoidable for the emulator (e.g. S3 emulator), take it from env with NO default and document in `docs/SECRETS.md` where it is generated at start-up.
5. Add a regression test that runs the same check as `scripts/secret_scan_evidence.scan` over the repo and fails on any hit.

PART B - USE CASE
1. README: add `End-to-end example`: one failed pipeline run from ingestion to notification, step by step with the real endpoint, event name, service, topic and the resulting notification (use values from the seed data and tests).
2. README outcomes table: outcome -> user journey -> feature file -> test class -> code. Every outcome has all four.
3. Replayed workload: add a JUnit test `OutcomeReplayTest` (in the service that owns fingerprinting and rule diagnosis) that replays 200 generated failure events from deterministic seed data (fixed random seed) through the real fingerprint/categorise code, measures duplicate-alert reduction and rule-diagnosis coverage, and writes `docs/evidence/outcomes-replay.md`. The file must say the workload is REPLAYED and SYNTHETIC and show the formula. Replace "assumed baseline" wording in docs with that measured result and its limits.

PART C - ARCHITECTURE AND DOMAIN
1. `docs/CONTEXT_MAP.md`: table of every pair of contexts with the relationship named from {anti-corruption layer, open host service, conformist, shared kernel, customer/supplier}, the class that implements it (path), and the test that proves it. The text must contain the words "anti-corruption", "open host", "conformist", "shared kernel". Only claim what the code does; if a claimed relationship is not in the code, change the code minimally or change the claim.
2. `docs/BOUNDARIES.md`: one place for boundary trade-offs: why each service boundary exists against the context map, coupling and cohesion, and the cost of `triage-common` (shared library) and the shared platform dependencies (Kafka, PostgreSQL instance, Keycloak) with the rule that limits coupling (what may and may not go into triage-common) and the test or check that enforces it.
3. Trace: problem statement -> outcome -> epic -> story in `docs/TRACEABILITY.md` (add an Outcome column).

PART D - PLANNING
1. `docs/PLAN.md`: add `Risk register` table: risk, likelihood, impact, mitigation, status (open/mitigated), evidence link, date.
2. `scripts/gen_actuals.py` (+ a unit test) builds `docs/ESTIMATES_VS_ACTUALS.md` from the backlog estimates, `git log` dates per milestone and `codegen/usage.csv` (dated cost/time per task): estimate vs actual, variance, and what changed, with ISO dates. State plainly that the planning tool was emulated (backlog generator) and that actuals come from git and the codegen usage log.

PART E - BFF
1. Negative test in `bff/src/test`: expired or logged-out session returns 401 to an API call, the session cookie is cleared, no token is leaked, a new login works (assert the 401 status).
2. Frontend test (existing test runner): a 401 from the BFF sends the user to the login route and clears client state.
3. `docs/BFF_SESSION.md`: add the exact reviewer steps for a browser flow (login, DevTools check that only an HttpOnly session cookie exists, logout, expiry) and name the test for each step.

PART F - SECURITY
1. `docs/AUDIT.md`: what is audited, where it is stored, retention period, who can read it (roles), how tampering is limited, how personal data and tokens are kept out. Words "retention" and "access" must appear.
2. Internal-only access: Kubernetes `NetworkPolicy` resources: a default-deny (`podSelector: {}`) per namespace and allow rules so service pods accept traffic only from the api-gateway and bff pods (and Prometheus scrape); in compose put services on an internal network and publish ports only for gateway, bff, frontend. Keep it working (do not run it). `docs/INTERNAL_ACCESS.md` explains this and links the manifests and the tests/checks; add a static test that parses the manifests and asserts the rules.
3. Reconcile with `docs/SECRETS.md`: secret retrieval is runtime-only on local, Kubernetes and cloud paths (External Secrets path already defined).

PART G - MESSAGING AND TESTING
1. Delivery-semantics document (find the existing one, name must contain "semantics"): a table claim -> test class that demonstrates it (ordering, retry with backoff, dead-letter, idempotent consumer). Each row names a test. Words "Test", "retry", "ordering" appear.
2. `docs/test-scenarios.md`: add a risk basis: scenario -> risk -> likelihood -> impact -> why prioritised. Words "risk", "likelihood", "impact".
3. Pipeline execution evidence: nothing to fabricate. Document in `docs/CI_CD.md` that CI runs are not available locally, and add a step to the workflow that uploads test and coverage reports as artifacts so a real run produces evidence.

PART H - DELIVERY AND LIVE EVIDENCE
1. `scripts/evidence.ps1`: at the end of each of the -M4, -M5, -M6 blocks, before `Stop-Transcript`, write a line `RESULT: PASS (exit 0)` or `RESULT: FAIL (exit N)` with `Write-Host` based on `$code`. ASCII only. Do not otherwise change the script.
2. `docs/DEPLOY.md`: name ONE primary route (the local k3s/compose route the user actually runs) with start, verify (post-deploy smoke via `scripts/smoke_test.py`), recover and teardown, then a short section "Other routes" saying which are designed only. Words "primary" must appear.
3. `docs/DATA.md` and the hardening docs: replace any sentence saying parts "have not been exercised" with a pointer to the generated `docs/evidence/live-run.md`. That file is produced by `python scripts/stamp_live_run.py` after the user's live run; do not hand-write results.
4. Packager: add `docs/evidence/live-run.md` to the milestone map if not covered.

PART I - CLOUD NATIVE (honest)
Keep the emulator S3 path from verdict-9. In `docs/CLOUD_NATIVE.md` add a section "Real managed service: how to run it" with the exact steps and the Terraform command for the object-store module with `endpoint_url` unset, and the expected smoke output, labelled DESIGNED-ONLY until a real log exists in `evidence/`. Never label anything REAL without a committed real log.

PART J - PROVENANCE
Keep `docs/PROVENANCE.md` and `docs/TOOLCHAIN.md` consistent. Do not add claims about tools that were not used.

FINISH
Run: `python scripts/check_verdict10.py`, `python scripts/third_party_scan.py`, `python -m pytest -q codegen/tests`, and `mvn -B -ntp -q -pl bff,diagnosis-service,incident-service -am test`. Print each PART as done / not done with the files changed, then the full gate output. If an edit to a protected file was blocked, print the exact snippet for the user.
