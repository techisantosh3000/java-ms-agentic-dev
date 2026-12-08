---
name: codegen-step
description: Implement one numbered step of the codegen plan (codegen/prompts/NN-*.md) and verify it. Use when asked to run, build or redo step NN, or invoked as /codegen-step NN.
---
# Codegen step

Argument: a two-digit step id (e.g. `05`).

1. Open `codegen/prompts/<id>-*.md`. Front matter gives `title`, `context` (globs) and `verify` (the exact check command). The body is the task.
2. Read `codegen/contract.md` (fixed names, packages, events, config keys) and only the context files the step lists. Read other files only when a compile error points to them.
3. Implement the task by editing files directly. Follow the CODING RULES in `codegen/system-prompt.md`; ignore its OUTPUT FORMAT section.
   - Never edit `pom.xml` or anything under `codegen/`.
   - When library or framework behaviour is uncertain (Spring Boot 3.5, Spring Cloud Gateway 2025.0, Resilience4j, Testcontainers), look it up with the Context7 MCP tools instead of guessing.
4. Run the `verify` command. If it fails, delegate the diagnosis to the **test-runner** subagent or follow the `fix-failing-tests` skill. At most 5 fix cycles.
5. Do not print whole files or long logs in your replies.
6. Finish with exactly one line: `STEP <id> DONE` or `STEP <id> BLOCKED: <reason>`.
