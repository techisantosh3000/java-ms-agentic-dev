---
name: fix-failing-tests
description: Diagnose and fix failing Maven builds or tests with minimal token use. Use when a mvn build/test fails, a step's verify fails, or the user reports a bug with a failing test.
---
# Fix failing tests

1. Reproduce with the narrowest command: `mvn -B -ntp -q -pl <module> -am test` (add `-Dtest=<Class>#<method>` once known).
2. Read only the evidence:
   - compile errors: the `[ERROR] ... .java:[line,col]` lines;
   - test failures: `<module>/target/surefire-reports/<FailingClass>.txt` (failsafe-reports for `*IT`);
   - never read whole build logs or `target/` trees.
3. State the root cause in one sentence before editing. Fix the production code unless the test contradicts the contract/OpenAPI spec.
4. Re-run the single test, then the module. When fixing a bug, add or adjust a test that would have caught it.
5. Report: root cause, files changed, final command + result. No pasted logs.
