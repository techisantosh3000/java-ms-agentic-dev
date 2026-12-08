# Emulator track: run in this order (PowerShell, repo root)

1. Save evidence FIRST: `python scripts\archive_evidence.py --require-m6`
   It writes `evidence-archive\<date>-compose\` with hashes. If it prints NONE FOUND for M6, tell Claude before doing anything else.
2. Cleanup once: `.\scripts\cleanup-docker.ps1`
   If it prints "Docker is not answering": open Rancher Desktop, wait for "running", run the script again. Nothing else.
3. Build and start the emulator: `.\scripts\emulator.ps1 build` then `.\scripts\emulator.ps1 start`
4. Point the shell at it: `. .\scripts\emulator-env.ps1`   (note the leading dot and space)
5. Probe: `python scripts\emulator_probe.py`  -> writes `docs\emulator\PROBE.md`
   Needs Terraform >= 1.6 (`winget install Hashicorp.Terraform`). Send me the PASS/FAIL list.
6. Claude tasks, in order: `codegen\tasks\verdict-13-emulator.md`, then `codegen\tasks\verdict-13-quality.md`:
   `.\codegen\run-claude.ps1 -Model sonnet -BudgetUsd 6 -TaskFile codegen\tasks\verdict-13-emulator.md -Verify "python scripts/check_verdict13.py"`
7. Stop when finished: `.\scripts\emulator.ps1 stop`  (all emulated resources vanish by design)

Never commit `~\.aws\emulator`, `ca.pem`, `*.tfstate`. They are outside the repo or excluded by the packager.
