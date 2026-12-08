"""Stand-in for the `claude` CLI used by test_claude_runner.py.
Behaviour via env FAKE_MODE: 'good' writes out/hello.txt=hi; 'fix-on-resume' writes 'wrong' first, 'hi' when --resume is passed.
Records argv + stdin to $FAKE_LOG (JSON lines). Emits Claude Code-style JSON result (cumulative cost on resume)."""
import json, os, pathlib, sys

argv = sys.argv[1:]
prompt = sys.stdin.read()
with open(os.environ["FAKE_LOG"], "a") as f:
    f.write(json.dumps({"argv": argv, "stdin": prompt}) + "\n")
resume = "--resume" in argv
mode = os.environ.get("FAKE_MODE", "good")
out = pathlib.Path("out"); out.mkdir(exist_ok=True)
if mode in ("good", "fix-on-resume"):
    (out / "hello.txt").write_text("hi" if (mode == "good" or resume) else "wrong")
elif mode == "noop-then-work" and resume:
    (out / "hello.txt").write_text("hi")
events = [
    {"type": "system", "subtype": "init", "model": "fake-model", "mcp_servers": [{"name": "context7", "status": "connected"}]},
    {"type": "assistant", "message": {"content": [{"type": "tool_use", "name": "Write", "input": {"file_path": "out/hello.txt"}}]}},
    {"type": "assistant", "message": {"content": [{"type": "text", "text": "STEP DONE"}]}},
    {"type": "result", "subtype": "success", "is_error": mode == "error",
     "result": "Invalid API key - please run /login" if mode == "error" else "STEP 01 DONE",
     "session_id": "sess-123", "num_turns": 4, "duration_ms": 1500,
     "total_cost_usd": 0.30 if resume else 0.12,
     "usage": {"input_tokens": 1000, "output_tokens": 200, "cache_creation_input_tokens": 3000, "cache_read_input_tokens": 9000}},
]
for e in events:
    print(json.dumps(e), flush=True)
