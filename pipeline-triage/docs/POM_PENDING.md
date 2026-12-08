# Pending `pom.xml` changes: resolved

Resolved on 2026-12-04. The owner lifted the `Edit(./**/pom.xml)` deny with `scripts/allow-pom.ps1`; the lines in the
parent `pom.xml` were kept, Spotless was corrected (2.46.1, `lineEndings` PRESERVE), ArchUnit tests were written and PIT
moved to `pitest-maven` ([code quality](CODE_QUALITY.md)).

History: an earlier run wrote to the parent `pom.xml` with a script before reading the deny rule. Review
`git diff -- pom.xml */pom.xml` before committing. Restore the deny with `scripts/allow-pom.ps1 -Restore`.
