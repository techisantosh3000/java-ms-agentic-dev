Assessment 7 reviewer-facing pack. Never read or print `.env`. No git push. Do not edit pom.xml. Nothing may be fabricated: every number comes from a real file or log, and anything not proven is labelled DESIGNED-ONLY. If a source file for a statement does not exist, say so in the doc instead of inventing it.

PART A - `docs/REVIEWER.md` (one page, linked from the top of README)
1. Table "Demonstrated vs design target": each major claim -> label (LOCAL / EMULATOR / DESIGNED-ONLY; never REAL) -> evidence file.
2. Latest test status index: `scripts/gen_test_index.py` (+ test) reads surefire/failsafe XML, the Cucumber report, jacoco, the contract tests, the migration tests, the data evidence and the M4/M5/M6 logs (including `evidence-archive/*/MANIFEST.json`) and writes `docs/evidence/test-index.md`: suite, command, tests, failures, date from the file, link. REVIEWER.md embeds or links it.
3. Risk -> scenario -> suite table (top 10 risks), with the automated suite path for each.
4. Cache summary: one table (path, placement, TTL, invalidation trigger, metric, proving test) built from `docs/evidence/cache-paths.md`; link, don't duplicate prose.
5. Service-boundary trade-offs: a short section linking the context map, the boundary notes, the ADRs and each service's responsibility doc.
6. BFF reviewer path: one trace walkthrough: browser action -> BFF call -> gateway hop -> service response, using a real trace or request id captured from a log under `evidence/` (say which file). Degraded behaviour table: for each BFF downstream call, what the UI shows when the gateway or a service is down, with the test that proves it (add the test if missing).
7. Public-endpoint protection table: endpoint -> max payload size -> accepted content types -> config key file:line -> test that proves it. If a protection is missing for an endpoint, implement it with a small change and a test.
8. Generated API reference: say exactly where it is (path or URL after startup), how it is generated and the one command to open it from a cold start.

PART B - DATA DESIGN
1. In `docs/DB_TUNING.md` and `docs/04-data-storage.md` add "Partitioning and sharding: intentionally not used". Give the reasoning with real numbers from `docs/evidence/data/` (row counts, table and index sizes, query plans) and the expected ingest rate stated as an assumption, name the triggers that would justify partitioning (for example incident table above N rows or p95 of the hot query above X ms) and what would be partitioned (range by created_at, then by tenant), plus the archival path already in place. Do not invent measurements.
2. Link the backup/restore drill result and the EXPLAIN files from both docs.

PART C - PLANNING
1. `docs/RISKS.md`: risk register (id, risk, likelihood, impact, mitigation, owner, status) of 8 to 12 real risks of this project; link from the planning docs.
2. `scripts/gen_execution_links.py` (+ test): for every backlog id, list git commits whose message contains the id and the files they touched; ids without a commit reference are listed honestly as "no commit reference". Writes `docs/EXECUTION_LINKS.md`. (Read only `git log`; no other git commands.)
3. Planning tool evidence: `docs/evidence/tools/README.md` says which exports (Slingshot, Backlog.ai, Jira) are NOT available and why, and what the local equivalents are. Do not create fake exports.

PART D - TESTING
1. Convert at least three existing BDD scenarios into `Scenario Outline` with an `Examples` table of 4+ rows (for example severity x category, tenant x role, payload size x content type) and bind them to the existing steps.
2. In `docs/TESTING.md` add the risk -> scenario -> suite table (same as REVIEWER.md, one source) and link the test index.

PART E - TOOLING AND CLOUD HONESTY
1. README top: "Tooling: product use vs local emulation" table (Slingshot, Backlog.ai, Jira, Claude Code, agy: used directly / emulated locally / not used), and `docs/TOOLING_EVIDENCE.md` collecting the exact prompt files (`codegen/prompts/`), the backlog outputs and where the planning-board evidence would go.
2. `docs/CLOUD_NATIVE.md`: add "Terraform state": state is local on purpose for the emulator path (it is recreated each run; remote state would only add a managed bucket and locking with nothing to protect); the S3 backend block is present as a commented, DESIGNED-ONLY example. Narrow every cloud claim to what a log under `evidence/` proves.
3. Failure walkthrough for an unavailable external platform dependency: `docs/FAILURE_WALKTHROUGH.md` for the case where the downstream notification or archive dependency is down (what the user sees, retries, dead letters, metrics, alerts, recovery), citing the existing tests; mark any step without a test as DESIGNED-ONLY.

Add `scripts/check_verdict14.py` (+ test) that fails if: README does not link `docs/REVIEWER.md`; REVIEWER.md lacks any of the 8 sections; `docs/evidence/test-index.md`, `docs/RISKS.md`, `docs/EXECUTION_LINKS.md`, `docs/FAILURE_WALKTHROUGH.md`, `docs/TOOLING_EVIDENCE.md` are missing; DB docs lack "intentionally not used"; any doc contains the word REAL as a label; `python scripts/check_workflows.py` fails.
FINISH: run `python -m pytest -q codegen/tests`, `python scripts/check_verdict14.py`, `python scripts/third_party_scan.py`. Print per part done / not done and what only the human can supply.
