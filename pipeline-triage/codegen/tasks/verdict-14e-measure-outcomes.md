Measured outcomes. Never read or print `.env`. No git push. Do not edit pom.xml. Nothing may be fabricated: every number comes from a real run. Do not add scripts beyond the one named here.

PART F - MEASURED OUTCOMES (reviewer: replace synthetic outcome statements with repeatable measured runs)
1. `scripts/measure_outcomes.py` (+ test with a fake client): seeded and repeatable (`--seed 42 --failures 200`). Against the running Compose stack it posts a fixed set of synthetic failures (with a known share of duplicates and known categories) through the gateway, then measures: duplicate-noise reduction (incidents created vs failures posted), time from ingestion to a diagnosis (p50, p95), share of failures auto-categorised with the correct category, notification delivery latency. Writes `docs/evidence/outcomes.md` (table, seed, date, commit, command) and a JSON file next to it. The script never invents numbers: if the stack is down it exits with an error.
2. README `Success outcomes` and `docs/REVIEWER.md` quote ONLY numbers from that file and say they come from a seeded synthetic workload (LOCAL). Anything unmeasured stays a target, in the "design target" column.
3. The human runs it once: `python scripts\measure_outcomes.py --seed 42 --failures 200`.

FINISH: run `python -m pytest -q codegen/tests`. Print what is done and the one command the human runs, then stop.
