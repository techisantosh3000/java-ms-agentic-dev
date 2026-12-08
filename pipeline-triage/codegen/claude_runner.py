#!/usr/bin/env python3
"""
Drive Claude Code (headless `claude -p`) through the codegen steps, verify each step independently,
and log token usage + cost per call to codegen/usage.csv.

  python codegen/claude_runner.py --list
  python codegen/claude_runner.py                       # all pending steps
  python codegen/claude_runner.py --only 05 --force     # redo one step
  python codegen/claude_runner.py --task "incident-service tests fail, fix" --verify "mvn -B -ntp -q -pl incident-service -am test"
  python codegen/claude_runner.py --report              # usage summary

Python 3.10+ standard library only.
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import shlex
import shutil
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import triage_codegen as tc  # noqa: E402  (reuses step loading, verify, state)

CODEGEN = tc.CODEGEN
ROOT = tc.ROOT
USAGE_CSV = CODEGEN / "usage.csv"
FIELDS = ["timestamp", "step", "attempt", "session_id", "model", "input_tokens", "output_tokens",
          "cache_creation_tokens", "cache_read_tokens", "cost_usd", "num_turns", "duration_s", "is_error", "verify_passed"]
ALLOWED_TOOLS = ",".join([
    "Read", "Edit", "Write", "Glob", "Grep",
    "Bash(mvn *)", "Bash(mvnw *)", "Bash(./mvnw *)", "Bash(java *)",
    "Bash(docker compose *)", "Bash(docker build *)", "Bash(docker images *)",
    "Bash(docker manifest *)", "Bash(docker ps *)", "Bash(docker info *)",
    "Bash(powershell -File scripts/*)",
    "Bash(terraform *)", "Bash(kubectl kustomize *)", "Bash(kubectl get *)", "Bash(kubectl -n triage *)",
    "Bash(kubectl rollout *)", "Bash(kubectl logs *)", "Bash(kubectl describe *)", "mcp__context7",
    "Bash(python *)", "Bash(py *)",
    "Bash(git status *)", "Bash(git diff *)", "Bash(git log *)",
])

STEP_TEMPLATE = """/codegen-step {id}

(If the codegen-step skill is unavailable: implement codegen/prompts/{file} following codegen/contract.md,
then run `{verify}` until it passes and finish with "STEP {id} DONE" or "STEP {id} BLOCKED: <reason>".)
"""

TASK_TEMPLATE = """Pipeline Triage Platform repository. Conventions: codegen/contract.md (fixed APIs) and CLAUDE.md.

TASK
{task}

RULES
- Find the root cause before editing; change the minimum needed; add or adjust a unit test that proves the fix.
- Do not modify pom.xml unless the task says so.
{verify_rule}
- Finish with ONE line: "TASK DONE" or "TASK BLOCKED: <reason>".
"""


# ---------------------------------------------------------------- claude invocation
def claude_cmd(args) -> list[str]:
    if args.claude_bin:
        parts = shlex.split(args.claude_bin, posix=os.name != "nt")
        return [p[1:-1] if len(p) > 1 and p[0] == p[-1] == '"' else p for p in parts]  # Windows keeps quotes
    exe = shutil.which("claude")
    if not exe:
        raise SystemExit("`claude` not found on PATH. Install: irm https://claude.ai/install.ps1 | iex  (then open a new terminal)")
    return [exe]


def describe_event(ev: dict) -> str | None:
    """One short console line per interesting stream-json event (tool calls, short text), else None."""
    if ev.get("type") == "system" and ev.get("subtype") == "init":
        tools = ev.get("mcp_servers") or []
        mcp = ", ".join(f"{m.get('name')}:{m.get('status')}" for m in tools if isinstance(m, dict))
        return f"session started (model {ev.get('model', '?')}{'; mcp ' + mcp if mcp else ''})"
    if ev.get("type") != "assistant":
        return None
    out = []
    for c in (ev.get("message") or {}).get("content") or []:
        if c.get("type") == "tool_use":
            name, inp = c.get("name", "?"), c.get("input") or {}
            detail = inp.get("command") or inp.get("file_path") or inp.get("pattern") or inp.get("description") \
                or inp.get("skill") or inp.get("subagent_type") or ""
            out.append(f"-> {name} {str(detail).splitlines()[0][:110] if detail else ''}".rstrip())
        elif c.get("type") == "text" and c.get("text", "").strip():
            out.append("   " + c["text"].strip().splitlines()[0][:110])
    return "\n    ".join(out) or None


def run_claude(args, prompt: str, resume: str | None) -> dict:
    cmd = claude_cmd(args) + ["-p", "Carry out the instructions given on stdin.", "--output-format", "stream-json",
                              "--verbose", "--permission-mode", "acceptEdits", "--allowedTools", ALLOWED_TOOLS]
    if args.model:
        cmd += ["--model", args.model]
    if args.max_budget_usd:
        cmd += ["--max-budget-usd", str(args.max_budget_usd)]
    if resume:
        cmd += ["--resume", resume]
    result: dict = {}
    t0 = time.time()

    def on_line(line: str) -> None:
        nonlocal result
        try:
            ev = json.loads(line)
        except json.JSONDecodeError:
            print(f"    | {line[:160]}")  # non-JSON output (errors, warnings)
            return
        if ev.get("type") == "result":
            result = ev
            return
        msg = describe_event(ev)
        if msg:
            print(f"    {msg}")

    code, out = tc.stream_process(cmd, args.claude_timeout, input_text=prompt, on_line=on_line, label="claude working")
    data = dict(result) if result else {"is_error": True, "result": out[-2000:]}
    data.setdefault("duration_ms", int((time.time() - t0) * 1000))
    data["_exit"] = code
    return data


# ---------------------------------------------------------------- usage log
def append_usage(step: str, attempt: int, data: dict, model: str, prev_cost: float, verify_passed: bool | None) -> float:
    """Returns cumulative session cost. --resume reports the whole conversation's total, so we log the delta."""
    usage = data.get("usage") or {}
    total_cost = float(data.get("total_cost_usd") or 0.0)
    row = {
        "timestamp": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "step": step, "attempt": attempt, "session_id": data.get("session_id", ""), "model": model or "default",
        "input_tokens": usage.get("input_tokens", 0), "output_tokens": usage.get("output_tokens", 0),
        "cache_creation_tokens": usage.get("cache_creation_input_tokens", 0),
        "cache_read_tokens": usage.get("cache_read_input_tokens", 0),
        "cost_usd": round(max(total_cost - prev_cost, 0.0), 4),
        "num_turns": data.get("num_turns", 0), "duration_s": round(data.get("duration_ms", 0) / 1000, 1),
        "is_error": bool(data.get("is_error")), "verify_passed": "" if verify_passed is None else verify_passed,
    }
    new = not USAGE_CSV.exists()
    with open(USAGE_CSV, "a", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=FIELDS)
        if new:
            w.writeheader()
        w.writerow(row)
    print(f"  tokens in/out {row['input_tokens']}/{row['output_tokens']} cache r/w {row['cache_read_tokens']}/"
          f"{row['cache_creation_tokens']}  cost ${row['cost_usd']}  turns {row['num_turns']}  {row['duration_s']}s")
    return total_cost


def mark_last_verify(passed: bool) -> None:
    with open(USAGE_CSV, encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    rows[-1]["verify_passed"] = passed
    with open(USAGE_CSV, "w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=FIELDS)
        w.writeheader()
        w.writerows(rows)


def report() -> int:
    if not USAGE_CSV.exists():
        print("No usage recorded yet (codegen/usage.csv).")
        return 0
    with open(USAGE_CSV, encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    by: dict[str, dict] = {}
    for r in rows:
        s = by.setdefault(r["step"], {"calls": 0, "in": 0, "out": 0, "cr": 0, "cw": 0, "cost": 0.0, "secs": 0.0, "ok": ""})
        s["calls"] += 1
        s["in"] += int(r["input_tokens"]); s["out"] += int(r["output_tokens"])
        s["cr"] += int(r["cache_read_tokens"]); s["cw"] += int(r["cache_creation_tokens"])
        s["cost"] += float(r["cost_usd"]); s["secs"] += float(r["duration_s"])
        if r["verify_passed"] != "":
            s["ok"] = r["verify_passed"]
    hdr = f"{'step':<10}{'calls':>6}{'input':>10}{'output':>10}{'cache rd':>12}{'cache wr':>11}{'cost $':>10}{'min':>7}  verified"
    print(hdr); print("-" * len(hdr))
    tot = {"calls": 0, "in": 0, "out": 0, "cr": 0, "cw": 0, "cost": 0.0, "secs": 0.0}
    for step, s in by.items():
        print(f"{step:<10}{s['calls']:>6}{s['in']:>10}{s['out']:>10}{s['cr']:>12}{s['cw']:>11}{s['cost']:>10.2f}{s['secs']/60:>7.1f}  {s['ok']}")
        for k in tot:
            tot[k] += s[k]
    print("-" * len(hdr))
    print(f"{'TOTAL':<10}{tot['calls']:>6}{tot['in']:>10}{tot['out']:>10}{tot['cr']:>12}{tot['cw']:>11}{tot['cost']:>10.2f}{tot['secs']/60:>7.1f}")
    print("\ncost_usd = Claude Code's client-side estimate (on Pro/Max plans usage is included in the subscription).")
    return 0


# ---------------------------------------------------------------- orchestration
SKIP_DIRS = {".git", "target", "codegen", "node_modules", ".terraform", ".idea", "__pycache__", ".claude"}


def snapshot() -> dict[str, tuple[float, int]]:
    """mtime/size of every project file outside build/VCS/tooling folders, to detect whether Claude changed anything."""
    snap = {}
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for name in filenames:
            p = Path(dirpath) / name
            try:
                st = p.stat()
                snap[p.relative_to(ROOT).as_posix()] = (st.st_mtime, st.st_size)
            except OSError:
                pass
    return snap


def changed_files(before: dict, after: dict) -> list[str]:
    return sorted(k for k in after if before.get(k) != after[k]) + sorted(k for k in before if k not in after)


def claude_problem(data: dict, label: str) -> str | None:
    """Reasons to distrust a Claude run regardless of what the verify command says."""
    text = str(data.get("result") or "")
    if data.get("is_error") or data.get("_exit") not in (0, None):
        return f"Claude Code reported an error (exit {data.get('_exit')}): {text[:300]}"
    if "BLOCKED" in text:
        return f"Claude reported it is blocked: {text[-300:]}"
    return None


def execute(args, label: str, prompt: str, verify: str, done_marker: str | None = None) -> bool:
    before = snapshot()
    data = run_claude(args, prompt, None)
    session, cost = data.get("session_id"), 0.0
    for attempt in range(0, args.max_repairs + 1):
        cost = append_usage(label, attempt, data, args.model, cost, None)
        problem = claude_problem(data, label)
        if problem and not session:  # e.g. not logged in: retrying cannot help
            print(f"  FAILED: {problem}")
            print("  Check: run `claude` once interactively (login), then `claude -p \"say ok\"` must print ok.")
            mark_last_verify(False)
            return False
        changes = changed_files(before, snapshot())
        if not changes:
            problem = problem or "Claude Code made no file changes."
        if problem:
            print(f"  FAILED (attempt {attempt}): {problem}")
            ok, out = False, problem
        else:
            print(f"  {len(changes)} file(s) changed, e.g. {', '.join(changes[:3])}")
            ok, out = tc.run_verify(verify, args.verify_timeout) if verify else (True, "")
            if ok and done_marker and done_marker not in str(data.get("result") or ""):
                print(f"  note: final message lacks '{done_marker}' but files changed and verify passed; accepting.")
        log = CODEGEN / "logs" / f"claude-{label}-verify-{attempt}.log"
        log.parent.mkdir(exist_ok=True)
        log.write_text(out, encoding="utf-8")
        mark_last_verify(ok)
        if ok:
            print(f"  verify PASSED ({verify or 'none'})")
            return True
        print(f"  not accepted (attempt {attempt}); see {log.relative_to(ROOT)}")
        if attempt == args.max_repairs or not session:
            return False
        fix = (f"The step is not complete. Problem: {problem or 'the independent check failed'}.\n"
               + (f"Check `{verify}` output:\n{tc.summarise_errors(out, 120)}\n" if not problem else "")
               + "Do the work (create/modify the files), run the check, then finish with the DONE/BLOCKED line.")
        data = run_claude(args, fix, session)
    return False


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--model", default=os.getenv("CLAUDE_MODEL", ""), help="override every step's model (default: the step's `model:` line)")
    ap.add_argument("--max-budget-usd", type=float, default=float(os.getenv("CLAUDE_STEP_BUDGET", "0") or 0),
                    help="per-call spend cap passed to claude (API billing); 0 = none")
    ap.add_argument("--max-repairs", type=int, default=2, help="extra resume rounds if the independent verify fails")
    ap.add_argument("--claude-bin", default=os.getenv("CLAUDE_BIN", ""), help="override the claude executable (tests)")
    ap.add_argument("--claude-timeout", type=int, default=3600)
    ap.add_argument("--verify-timeout", type=int, default=1800)
    ap.add_argument("--only"); ap.add_argument("--from", dest="start"); ap.add_argument("--force", action="store_true")
    ap.add_argument("--var", action="append", default=[])
    ap.add_argument("--task", help="free-form bug fix / change instead of plan steps")
    ap.add_argument("--task-file", help="read the --task text from a file (avoids Windows command-line quoting problems)")
    ap.add_argument("--verify", default="", help="check command for --task")
    ap.add_argument("--list", action="store_true"); ap.add_argument("--report", action="store_true")
    ap.add_argument("--print-allowed-tools", action="store_true", help="print the --allowedTools value (used by scripts that call `claude -p` directly)")
    args = ap.parse_args(argv)
    if args.print_allowed_tools:
        print(ALLOWED_TOOLS)
        return 0
    if args.task_file:
        args.task = Path(args.task_file).read_text(encoding="utf-8-sig")

    if args.report:
        return report()
    variables: dict[str, str] = {}
    for v in args.var:
        k, _, val = v.partition("="); variables[k] = val

    if args.task:
        label = "task-" + datetime.now().strftime("%m%d-%H%M")
        rule = f"- When done, run exactly: {args.verify} and iterate until it passes." if args.verify else "- Run the relevant module's tests before finishing."
        print(f"=== {label}: {args.task[:80]} ===")
        ok = execute(args, label, TASK_TEMPLATE.format(task=args.task, verify_rule=rule), args.verify)
        report()
        return 0 if ok else 1

    steps = tc.load_steps(variables)
    if args.list:
        for s in steps:
            print(f"{s.id}  {s.title}\n      verify: {s.verify}")
        return 0
    steps = tc.select_steps(steps, args.only, args.start)
    if not steps:
        return 1
    state = tc.load_state()
    for step in steps:
        if step.id in state["completed"] and not args.force:
            print(f"skip step {step.id} (done)"); continue
        print(f"\n=== Step {step.id}: {step.title} ===")
        if step.kind == "seed":
            ns = argparse.Namespace(dry_run=False, verify_timeout=args.verify_timeout, num_ctx=0, max_tokens=0)
            ok = tc.run_step(step, None, ns)
        else:
            prompt = STEP_TEMPLATE.format(id=step.id, file=step.path.name, verify=step.verify)
            run_args = argparse.Namespace(**{**vars(args), "model": args.model or step.model})
            print(f"  model: {run_args.model or 'default'}")
            ok = execute(run_args, f"step-{step.id}", prompt, step.verify, done_marker=f"STEP {step.id} DONE")
        if not ok:
            print(f"\nSTOPPED at step {step.id}. Inspect, then: python codegen/claude_runner.py --only {step.id} --force")
            report()
            return 1
        state["completed"] = sorted(set(state["completed"]) | {step.id}); tc.save_state(state)
        if shutil.which("git") and (ROOT / ".git").exists():
            tc.git_commit(step)
    report()
    return 0


if __name__ == "__main__":
    sys.exit(main())
