"""Self-tests for triage_codegen.py against a mock LLM server (no real model needed).
Run: python -m unittest discover -s codegen/tests -v
"""
import json
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

CODEGEN = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(CODEGEN))
import triage_codegen as tc  # noqa: E402


class MockLlm(BaseHTTPRequestHandler):
    replies: list[str] = []
    requests: list[dict] = []

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        MockLlm.requests.append({"path": self.path, "body": body})
        content = MockLlm.replies.pop(0) if MockLlm.replies else ""
        if self.path == "/api/chat":
            data = {"message": {"role": "assistant", "content": content}}
        else:
            data = {"choices": [{"message": {"role": "assistant", "content": content}}]}
        raw = json.dumps(data).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def log_message(self, *a):
        pass


def block(path, content):
    return f"=== FILE: {path} ===\n{content}\n=== END FILE ==="


class CodegenRunnerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), MockLlm)
        cls.url = f"http://127.0.0.1:{cls.server.server_port}"
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()

    def setUp(self):
        MockLlm.replies, MockLlm.requests = [], []
        self.repo = Path(tempfile.mkdtemp())
        cg = self.repo / "codegen"
        (cg / "prompts").mkdir(parents=True)
        (cg / "seed").mkdir()
        for f in ("triage_codegen.py", "system-prompt.md", "contract.md"):
            shutil.copy(CODEGEN / f, cg / f)
        (self.repo / "docs").mkdir()
        (self.repo / "docs" / "ctx.md").write_text("CONTEXT-MARKER")
        py = Path(sys.executable).as_posix()
        (cg / "prompts" / "01-hello.md").write_text(
            "---\nid: 01\ntitle: hello\ncontext: docs/*.md\n"
            f"verify: \"{py}\" -c \"import pathlib;assert pathlib.Path('out/hello.txt').read_text().strip()=='hi'\"\n"
            "---\nWrite out/hello.txt containing hi\n")

    def tearDown(self):
        shutil.rmtree(self.repo, ignore_errors=True)

    def run_cli(self, *extra):
        return subprocess.run([sys.executable, str(self.repo / "codegen" / "triage_codegen.py"),
                               "--base-url", self.url, "--max-repairs", "2", *extra],
                              capture_output=True, text=True, timeout=120)

    def test_happy_path_writes_file_verifies_and_records_state(self):
        MockLlm.replies = [block("out/hello.txt", "hi")]
        r = self.run_cli()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual((self.repo / "out/hello.txt").read_text().strip(), "hi")
        state = json.loads((self.repo / "codegen/state.json").read_text())
        self.assertEqual(state["completed"], ["01"])
        sent = MockLlm.requests[0]["body"]
        self.assertEqual(sent["options"]["num_ctx"], 32768)
        self.assertIn("CONTEXT-MARKER", sent["messages"][1]["content"])
        self.assertIn("# PROJECT CONTRACT", sent["messages"][1]["content"])

    def test_repair_loop_sends_errors_back_and_recovers(self):
        MockLlm.replies = [block("out/hello.txt", "wrong"), block("out/hello.txt", "hi")]
        r = self.run_cli()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(len(MockLlm.requests), 2)
        repair = MockLlm.requests[1]["body"]["messages"][-1]["content"]
        self.assertIn("# ERRORS", repair)
        self.assertIn("AssertionError", repair)
        self.assertIn("wrong", repair)  # current file content is shown

    def test_gives_up_after_max_repairs(self):
        MockLlm.replies = [block("out/hello.txt", "wrong")] * 3
        r = self.run_cli()
        self.assertEqual(r.returncode, 1)
        self.assertIn("STOPPED at step 01", r.stdout)
        self.assertFalse((self.repo / "codegen/state.json").exists())

    def test_rejects_path_traversal_and_pom_then_recovers(self):
        MockLlm.replies = [block("../evil.txt", "x"), block("pom.xml", "<x/>"), block("out/hello.txt", "hi")]
        r = self.run_cli()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertFalse((self.repo.parent / "evil.txt").exists())
        self.assertFalse((self.repo / "pom.xml").exists())

    def test_completed_steps_are_skipped_unless_forced(self):
        MockLlm.replies = [block("out/hello.txt", "hi")]
        self.run_cli()
        r = self.run_cli()
        self.assertIn("skip step 01", r.stdout)
        self.assertEqual(len(MockLlm.requests), 1)

    def test_openai_compatible_api(self):
        MockLlm.replies = [block("out/hello.txt", "hi")]
        r = self.run_cli("--api", "openai", "--model", "local-model")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(MockLlm.requests[0]["path"], "/v1/chat/completions")

    def test_dry_run_writes_prompt_without_calling_llm(self):
        r = self.run_cli("--dry-run")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(MockLlm.requests, [])
        self.assertTrue((self.repo / "codegen/logs/step-01-prompt.md").exists())


class StepSelectionTest(unittest.TestCase):
    def test_powershell_mangled_ids_are_normalised(self):
        for raw in ("00,01", "0,1", "0 1", " 0 ; 1 "):
            self.assertEqual(tc.normalise_ids(raw), ["00", "01"], raw)

    def test_select_only_and_from(self):
        steps = tc.load_steps({})
        self.assertEqual([s.id for s in tc.select_steps(steps, "0 1", None)], ["00", "01"])
        self.assertEqual([s.id for s in tc.select_steps(steps, None, "19")], ["19", "20"])
        self.assertEqual(tc.select_steps(steps, "99", None), [])


class StreamProcessTest(unittest.TestCase):
    def test_streams_lines_and_returns_exit_code(self):
        seen = []
        code, out = tc.stream_process([sys.executable, "-c", "print('a');print('b');import sys;sys.exit(3)"], 30, on_line=seen.append)
        self.assertEqual((code, seen), (3, ["a", "b"]))

    def test_passes_stdin_and_times_out(self):
        code, out = tc.stream_process([sys.executable, "-c", "import sys;print(sys.stdin.read().upper())"], 30,
                                      input_text="hi", on_line=lambda l: None)
        self.assertEqual((code, out.strip()), (0, "HI"))
        code, out = tc.stream_process([sys.executable, "-c", "import time;time.sleep(30)"], 1, on_line=lambda l: None)
        self.assertEqual(code, -1)
        self.assertIn("timed out", out)


class ParserTest(unittest.TestCase):
    def test_parses_multiple_blocks_strips_fences_and_think(self):
        text = "<think>plan</think>\n" + block("a/A.java", "```java\nclass A {}\n```") + "\n" + block("b.yml", "k: v")
        files = tc.parse_files(text)
        self.assertEqual(files, {"a/A.java": "class A {}\n", "b.yml": "k: v\n"})

    def test_windows_backslash_paths_are_normalised(self):
        self.assertIn("x/y.txt", tc.parse_files(block("x\\y.txt", "1")))

    def test_all_real_prompts_parse(self):
        steps = tc.load_steps({})
        self.assertEqual([s.id for s in steps], [f"{i:02d}" for i in range(len(steps))])
        for s in steps:
            self.assertTrue(s.verify, s.id)
            self.assertIsNone(re.search(r"\{\{[A-Z_]+\}\}", s.body), s.id)  # unresolved template vars
        self.assertIn("Rancher", steps[18].title)
        self.assertEqual({s.id for s in steps if s.model == "opus"}, {"07", "13", "15"})
        self.assertTrue(all(s.model == "sonnet" for s in steps if s.kind == "llm" and s.id not in {"07", "13", "15"}))


if __name__ == "__main__":
    unittest.main()
