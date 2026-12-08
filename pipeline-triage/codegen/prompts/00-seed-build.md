---
id: 00
title: Copy fixed Maven build files (no LLM)
kind: seed
verify: mvn -B compile
---
Copies codegen/seed/** (parent pom + module poms with pinned versions) to the repo root. Verify proves every dependency resolves. First run downloads several hundred MB into ~/.m2 (progress is shown live).
