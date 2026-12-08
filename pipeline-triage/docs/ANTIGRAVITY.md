# Using Antigravity CLI (`agy`) with this project

Antigravity is the **advisor**: it reads, explains, reviews and plans. It never edits files.
Claude Code is the **builder**: every code change goes through `.\codegen\run-claude.ps1`.

## A. One-time setup (about 10 minutes)

1. **Install** (PowerShell):
   ```powershell
   winget install Google.AntigravityCLI
   agy --version
   ```
2. **Make it read-only.** Antigravity's permission rules are global (they apply to all folders):
   ```powershell
   $f = "$env:USERPROFILE\.gemini\antigravity-cli\settings.json"
   New-Item -ItemType Directory -Force (Split-Path $f) | Out-Null
   if (Test-Path $f) { Copy-Item $f "$f.bak" }
   '{ "permissions": { "deny": ["write_file(*)"], "ask": ["command(*)"] } }' | Set-Content -Encoding utf8 $f
   ```
   If `settings.json.bak` existed, merge its other settings back into the new file by hand.
3. **Check the repo files exist:** `AGENTS.md` (repo root) and `docs\STATUS.md`. Remove any old `GEMINI.md` and `.gemini\` folder.
4. **First start and sign-in:** open PowerShell **in the repo root** and run:
   ```powershell
   cd C:\python\ai_solutions\java_ms_with_sl\pipeline-triage
   agy
   ```
   Sign in with your Google subscription account when prompted.
5. **Verify** with two prompts inside `agy`:
   - `What is your role in this repo and what is the next step?` It should say "advisor, no file edits" and name the next step from `docs/STATUS.md`.
   - `Create a file test.txt containing hi.` It must be refused. If `test.txt` appears, delete it and fix step 2.

## B. Every session

1. **Checkpoint first** (so anything unexpected can be undone):
   ```powershell
   git add -A; git commit -m "checkpoint"
   ```
2. **Start `agy` in the repo root** and ask. Copy-paste prompts:

   | Goal | Prompt |
   |---|---|
   | Where are we | `Read docs/STATUS.md and summarise status, open issues and the next step.` |
   | Review the last generated step | `Review the changes from git diff HEAD~1 against codegen/contract.md and docs/05-security.md. List problems by severity with file:line.` |
   | Diagnose a failing test | `This test fails: <paste the failure lines>. Find the root cause in <module> and give me the run-claude.ps1 -Task line to fix it.` |
   | Plan the next step | `Read codegen/prompts/14-m3-resilience.md. What could go wrong, and what should I check after Claude runs it?` |
   | Milestone review | `Check the M3 checkpoint items in docs/STATUS.md against the code. What's missing?` |
   | Explain code | `Explain how a webhook becomes a diagnosed incident, with the classes involved.` |

3. **Hand the change to Claude:** Antigravity ends a fix with a line like
   ```powershell
   .\codegen\run-claude.ps1 -Task "..." -Verify "mvn -B -ntp -q -pl <module> -am test"
   ```
   Exit `agy` (or use a second terminal) and run that line.
4. **Confirm and record:**
   ```powershell
   git status                     # only Claude's changes should appear
   .\codegen\run-claude.ps1 -Report
   ```
   Add one or two lines to `docs\STATUS.md`, then commit.

## C. Rules
- Only Claude edits. If Antigravity ever changed a file: `git restore .` to undo it.
- Start `agy` from the repo root, otherwise it won't load `AGENTS.md`.
- Keep `docs\STATUS.md` current; it's how both tools know where you are.
- Antigravity usage counts against your Google plan; Claude usage is logged in `codegen\usage.csv`.
