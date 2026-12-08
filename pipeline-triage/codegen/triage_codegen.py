#!/usr/bin/env python3
"""
Local-LLM code generator for the Pipeline Triage Platform.

For each prompt in codegen/prompts (in order):
  1. builds  system-prompt.md + contract.md + context files + task
  2. calls a local LLM (Ollama native API or any OpenAI-compatible server, e.g. LM Studio)
  3. parses === FILE: path === blocks and writes them (safely, inside the repo only)
  4. runs the step's `verify` command (Maven build/tests etc.)
  5. on failure sends the error output back to the model for repair (up to --max-repairs)
  6. records success in codegen/state.json (resumable) and optionally git-commits

Python 3.10+ standard library only. Works on Windows, macOS and Linux.
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import re
import shutil
import subprocess
import queue
import sys
import threading
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field
from pathlib import Path

CODEGEN = Path(__file__).resolve().parent
ROOT = CODEGEN.parent
FILE_RE = re.compile(r"^=== FILE: (?P<path>[^\n]+?) ===[ \t]*\r?\n(?P<body>.*?)\r?\n=== END FILE ===", re.S | re.M)
FENCE_RE = re.compile(r"^\s*```[\w+-]*\s*\n(.*?)\n\s*```\s*$", re.S)


# ---------------------------------------------------------------- prompt files
@dataclass
class Step:
    path: Path
    id: str
    title: str
    kind: str = "llm"  # llm | seed
    model: str = ""
    context: list[str] = field(default_factory=list)
    verify: str = ""
    body: str = ""


def parse_step(path: Path, variables: dict[str, str]) -> Step:
    text = path.read_text(encoding="utf-8")
    for k, v in variables.items():
        text = text.replace("{{" + k + "}}", v)
    if not text.startswith("---"):
        raise ValueError(f"{path.name}: missing front matter")
    _, fm, body = text.split("---", 2)
    meta: dict[str, str] = {}
    for line in fm.strip().splitlines():
        if ":" in line:
            k, v = line.split(":", 1)
            meta[k.strip()] = v.strip()
    missing = [k for k in ("id", "title") if k not in meta]
    if missing:
        raise ValueError(f"{path.name}: front matter missing {missing}")
    ctx = [c.strip() for c in meta.get("context", "").split(",") if c.strip()]
    return Step(path, meta["id"], meta["title"], meta.get("kind", "llm"), meta.get("model", ""), ctx, meta.get("verify", ""), body.strip())


def normalise_ids(value: str | None) -> list[str]:
    """'00,01' | '0,1' | '0 1' | '5;7' -> ['00', '01'] (PowerShell turns unquoted 00,01 into 0,1 / '0 1')."""
    if not value:
        return []
    return [p.strip().zfill(2) for p in re.split(r"[\s,;]+", str(value)) if p.strip()]


def select_steps(steps: list[Step], only: str | None, start: str | None) -> list[Step]:
    if only:
        wanted = set(normalise_ids(only))
        steps = [s for s in steps if s.id in wanted]
    if start:
        first = normalise_ids(start)[0]
        steps = [s for s in steps if s.id >= first]
    if not steps:
        print(f"No steps matched --only {only!r} --from {start!r}. Valid ids: 00-{len(load_steps({})) - 1:02d}")
    return steps


def load_steps(variables: dict[str, str]) -> list[Step]:
    return [parse_step(p, variables) for p in sorted((CODEGEN / "prompts").glob("*.md"))]


# ---------------------------------------------------------------- context
def expand_context(patterns: list[str]) -> list[Path]:
    out: list[Path] = []
    for pat in patterns:
        matches = sorted(Path(p) for p in glob.glob(str(ROOT / pat), recursive=True))
        for m in matches:
            if m.is_file() and m not in out:
                out.append(m)
    return out


def render_context(files: list[Path]) -> str:
    parts = []
    for f in files:
        rel = f.relative_to(ROOT).as_posix()
        parts.append(f"--- {rel} ---\n{f.read_text(encoding='utf-8', errors='replace')}\n--- end {rel} ---")
    return "\n\n".join(parts)


def build_messages(step: Step) -> list[dict]:
    system = (CODEGEN / "system-prompt.md").read_text(encoding="utf-8")
    contract = (CODEGEN / "contract.md").read_text(encoding="utf-8")
    ctx_files = expand_context(step.context)
    user = (
        f"# PROJECT CONTRACT\n{contract}\n\n"
        f"# CONTEXT FILES ({len(ctx_files)})\n{render_context(ctx_files) or '(none)'}\n\n"
        f"# TASK: step {step.id} — {step.title}\n{step.body}\n\n"
        "Reply with file blocks only (=== FILE: path === ... === END FILE ===)."
    )
    return [{"role": "system", "content": system}, {"role": "user", "content": user}]


def estimate_tokens(messages: list[dict]) -> int:
    return sum(len(m["content"]) for m in messages) // 3  # conservative for code


# ---------------------------------------------------------------- LLM client
class LlmClient:
    def __init__(self, base_url: str, model: str, api: str, num_ctx: int, max_tokens: int, timeout: int, api_key: str | None):
        self.base_url, self.model, self.api = base_url.rstrip("/"), model, api
        self.num_ctx, self.max_tokens, self.timeout, self.api_key = num_ctx, max_tokens, timeout, api_key

    def chat(self, messages: list[dict]) -> str:
        if self.api == "ollama":
            url = f"{self.base_url}/api/chat"
            payload = {"model": self.model, "messages": messages, "stream": False,
                       "options": {"temperature": 0.1, "num_ctx": self.num_ctx, "num_predict": self.max_tokens}}
        else:
            url = f"{self.base_url}/v1/chat/completions"
            payload = {"model": self.model, "messages": messages, "temperature": 0.1, "max_tokens": self.max_tokens}
        headers = {"Content-Type": "application/json"}
        if self.api_key:
            headers["Authorization"] = f"Bearer {self.api_key}"
        req = urllib.request.Request(url, data=json.dumps(payload).encode(), headers=headers, method="POST")
        for attempt in range(1, 4):
            try:
                with urllib.request.urlopen(req, timeout=self.timeout) as r:
                    data = json.loads(r.read().decode("utf-8"))
                if self.api == "ollama":
                    return data["message"]["content"]
                return data["choices"][0]["message"]["content"]
            except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
                if attempt == 3:
                    raise RuntimeError(f"LLM call failed after 3 attempts: {e}") from e
                time.sleep(2 ** attempt)
        raise AssertionError("unreachable")


# ---------------------------------------------------------------- parsing / writing
def strip_think(text: str) -> str:
    return re.sub(r"<think>.*?</think>", "", text, flags=re.S)


def parse_files(text: str) -> dict[str, str]:
    files: dict[str, str] = {}
    for m in FILE_RE.finditer(strip_think(text)):
        path = m.group("path").strip().strip("`").replace("\\", "/")
        body = m.group("body")
        fenced = FENCE_RE.match(body)
        if fenced:  # model wrapped content in ``` despite instructions
            body = fenced.group(1)
        files[path] = body.rstrip() + "\n"
    return files


def safe_target(rel: str) -> Path:
    if not rel or rel.startswith("/") or re.match(r"^[A-Za-z]:", rel) or ".." in Path(rel).parts:
        raise ValueError(f"unsafe path rejected: {rel!r}")
    target = (ROOT / rel).resolve()
    if ROOT not in target.parents:
        raise ValueError(f"path escapes repo: {rel!r}")
    if target.name == "pom.xml" or rel.startswith("codegen/"):
        raise ValueError(f"protected path rejected: {rel!r}")
    return target


def write_files(files: dict[str, str]) -> list[str]:
    written = []
    for rel, content in files.items():
        target = safe_target(rel)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content, encoding="utf-8", newline="\n")
        written.append(rel)
    return written


# ---------------------------------------------------------------- verify
def stream_process(cmd, timeout: int, *, shell: bool = False, input_text: str | None = None,
                   on_line=None, heartbeat: int = 30, label: str = "") -> tuple[int, str]:
    """Run a process, show its output live (via on_line), print a heartbeat when silent, enforce a timeout.
    Returns (exit code, full output). Exit code -1 = timed out (process killed)."""
    show = on_line or (lambda line: print(f"    | {line}"))
    p = subprocess.Popen(cmd, shell=shell, cwd=ROOT, stdin=subprocess.PIPE if input_text is not None else None,
                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
    if input_text is not None:
        try:
            p.stdin.write(input_text)
            p.stdin.close()
        except (BrokenPipeError, OSError):
            pass
    q: queue.Queue = queue.Queue()
    threading.Thread(target=lambda: ([q.put(l) for l in p.stdout], q.put(None)), daemon=True).start()
    lines: list[str] = []
    start = last = time.time()
    while True:
        try:
            line = q.get(timeout=5)
        except queue.Empty:
            now = time.time()
            if now - start > timeout:
                p.kill()
                lines.append(f"timed out after {timeout}s")
                print(f"    ! {label or 'command'} timed out after {timeout}s (killed)")
                return -1, "\n".join(lines)
            if now - last >= heartbeat:
                print(f"    ... {label or 'still running'} ({int(now - start)}s elapsed, no new output)")
                last = now
            continue
        if line is None:
            break
        line = line.rstrip("\r\n")
        lines.append(line)
        last = time.time()
        if line.strip():
            show(line)
    return p.wait(), "\n".join(lines)


def run_verify(cmd: str, timeout: int) -> tuple[bool, str]:
    if not cmd:
        return True, "(no verify command)"
    print(f"  verify: {cmd}")
    code, out = stream_process(cmd, timeout, shell=True, label="verify running")
    return code == 0, out


def summarise_errors(output: str, max_lines: int = 160) -> str:
    lines = output.splitlines()
    keep = [l for l in lines if re.search(r"ERROR|FAIL|Exception|expected|cannot find symbol|error:|Caused by|\.java:\[\d+", l)]
    if len(keep) < 20:
        keep = lines[-max_lines:]
    return "\n".join(keep[:max_lines])


def repair_messages(base: list[dict], last_reply: str, written: list[str], errors: str) -> list[dict]:
    current = render_context([ROOT / w for w in written if (ROOT / w).exists()])
    user = (
        "The verify command failed. Fix the code.\n\n"
        f"# ERRORS\n{errors}\n\n# CURRENT VERSION OF THE FILES YOU WROTE\n{current}\n\n"
        "Return the COMPLETE corrected content of every file that must change (file blocks only). "
        "You may add missing files. Do not change pom.xml; use only dependencies in the contract."
    )
    return base + [{"role": "assistant", "content": last_reply[:4000]}, {"role": "user", "content": user}]


# ---------------------------------------------------------------- state
STATE = CODEGEN / "state.json"


def load_state() -> dict:
    return json.loads(STATE.read_text()) if STATE.exists() else {"completed": []}


def save_state(state: dict) -> None:
    STATE.write_text(json.dumps(state, indent=2))


def git_commit(step: Step) -> None:
    if shutil.which("git") and (ROOT / ".git").exists():
        subprocess.run("git add -A", shell=True, cwd=ROOT)
        subprocess.run(["git", "commit", "-q", "-m", f"codegen step {step.id}: {step.title}"], cwd=ROOT)


# ---------------------------------------------------------------- main
def run_step(step: Step, llm: LlmClient | None, args) -> bool:
    log_dir = CODEGEN / "logs"
    log_dir.mkdir(exist_ok=True)
    print(f"\n=== Step {step.id}: {step.title} ===")
    if step.kind == "seed":
        for src in (CODEGEN / "seed").rglob("*"):
            if src.is_file():
                dst = ROOT / src.relative_to(CODEGEN / "seed")
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(src, dst)
        print("  seed files copied")
    else:
        messages = build_messages(step)
        tokens = estimate_tokens(messages)
        print(f"  prompt ~{tokens} tokens (num_ctx {args.num_ctx})")
        if tokens + args.max_tokens > args.num_ctx:
            print(f"  WARNING: prompt + output may exceed num_ctx; raise --num-ctx or reduce context")
        if args.dry_run:
            (log_dir / f"step-{step.id}-prompt.md").write_text(messages[0]["content"] + "\n\n" + messages[1]["content"], encoding="utf-8")
            print(f"  dry-run: prompt saved to codegen/logs/step-{step.id}-prompt.md")
            return True
        reply = llm.chat(messages)
        written: list[str] = []
        for attempt in range(0, args.max_repairs + 1):
            (log_dir / f"step-{step.id}-attempt-{attempt}.md").write_text(reply, encoding="utf-8")
            files = parse_files(reply)
            if not files:
                print("  model returned no file blocks")
                ok, out = False, "Your reply contained no '=== FILE: path ===' blocks. Use the mandatory output format."
            else:
                try:
                    written = sorted(set(written) | set(write_files(files)))
                    print(f"  attempt {attempt}: wrote {len(files)} file(s)")
                    ok, out = run_verify(step.verify, args.verify_timeout)
                except ValueError as e:  # unsafe/protected path: nothing written for that file
                    print(f"  {e}")
                    ok, out = False, f"{e}. Only write files inside the repository; never pom.xml or codegen/."
            (log_dir / f"step-{step.id}-verify-{attempt}.log").write_text(out, encoding="utf-8")
            if ok:
                break
            print(f"  verify FAILED (attempt {attempt}); see codegen/logs/step-{step.id}-verify-{attempt}.log")
            if attempt == args.max_repairs:
                return False
            reply = llm.chat(repair_messages(messages, reply, written, summarise_errors(out)))
        else:
            return False
    if step.kind == "seed":
        ok, out = run_verify(step.verify, args.verify_timeout)
        (log_dir / f"step-{step.id}-verify-0.log").write_text(out, encoding="utf-8")
        if not ok:
            print(f"  verify FAILED; see codegen/logs/step-{step.id}-verify-0.log")
            return False
    print("  verify PASSED")
    return True


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--model", default=os.getenv("CODEGEN_MODEL", "qwen3-coder:30b"))
    ap.add_argument("--base-url", default=os.getenv("CODEGEN_BASE_URL", "http://localhost:11434"))
    ap.add_argument("--api", choices=["ollama", "openai"], default=os.getenv("CODEGEN_API", "ollama"))
    ap.add_argument("--api-key", default=os.getenv("CODEGEN_API_KEY"))
    ap.add_argument("--num-ctx", type=int, default=int(os.getenv("CODEGEN_NUM_CTX", "32768")))
    ap.add_argument("--max-tokens", type=int, default=12288)
    ap.add_argument("--max-repairs", type=int, default=4)
    ap.add_argument("--llm-timeout", type=int, default=1800, help="seconds per LLM call")
    ap.add_argument("--verify-timeout", type=int, default=1800)
    ap.add_argument("--only", help="comma-separated step ids to run, e.g. 03,04")
    ap.add_argument("--from", dest="start", help="run from this step id onward")
    ap.add_argument("--force", action="store_true", help="re-run steps already completed")
    ap.add_argument("--dry-run", action="store_true", help="write prompts to codegen/logs without calling the LLM")
    ap.add_argument("--commit", action="store_true", help="git commit after each successful step")
    ap.add_argument("--var", action="append", default=[], help="template variable NAME=value for {{NAME}} in prompts")
    ap.add_argument("--list", action="store_true", help="list steps and exit")
    args = ap.parse_args(argv)

    variables: dict[str, str] = {}
    for v in args.var:
        k, _, val = v.partition("=")
        variables[k] = val
    steps = load_steps(variables)
    if args.list:
        for s in steps:
            print(f"{s.id}  [{s.kind}]  {s.title}\n      verify: {s.verify or '-'}")
        return 0
    steps = select_steps(steps, args.only, args.start)
    if not steps:
        return 1

    state = load_state()
    llm = None if args.dry_run else LlmClient(args.base_url, args.model, args.api, args.num_ctx, args.max_tokens, args.llm_timeout, args.api_key)
    for step in steps:
        if step.id in state["completed"] and not args.force:
            print(f"skip step {step.id} (done; use --force to redo)")
            continue
        if not run_step(step, llm, args):
            print(f"\nSTOPPED at step {step.id}. Fix manually or re-run with --only {step.id} --force.")
            return 1
        if not args.dry_run:
            state["completed"] = sorted(set(state["completed"]) | {step.id})
            save_state(state)
            if args.commit:
                git_commit(step)
    print("\nAll requested steps completed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
