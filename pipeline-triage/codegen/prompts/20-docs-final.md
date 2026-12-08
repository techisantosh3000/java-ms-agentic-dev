---
id: 20
model: sonnet
title: Final README and architecture document
context: README.md, SETUP.md, docs/STATUS.md, docs/*.md, docker-compose.yml
verify: python -c "import pathlib;t=pathlib.Path('README.md').read_text(encoding='utf-8');assert len(t)>15000 and t.count('```mermaid')>=4"
---
1. UPDATE (do not rewrite) `README.md`: keep every existing section, diagram and table; only correct facts that changed, fill in real ports/URLs/users/report paths from the generated code, and mark M2-M6 as done in the end-to-end table. Also update `SETUP.md` troubleshooting if new issues were found, and tick M1-M6 in `docs/STATUS.md`.
2. `docs/07-architecture-final.md`: consolidated architecture document — decisions (ADR-style: context, decision, consequences) for: event-driven + Kafka, database per service, chain-of-responsibility diagnosis with local LLM, idempotent consumers, gateway + JWT defence in depth, structured logging + OTel; known limitations; future work (auto-fix PRs, multi-tenant).
3. LESSONS: link `docs/ENDPOINTS.md` (all browser URLs, credentials, API table), `docs/LESSONS.md`, `docs/RERUN.md` and the API explorer (`.\scripts\explorer.ps1`) from README.md; run `python scripts/gen_endpoints.py` and keep `docs/ENDPOINTS.md` in sync with the real ports.
