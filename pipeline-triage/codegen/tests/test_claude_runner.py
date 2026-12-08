"""Tests for claude_runner.py using a fake `claude` executable. Run: python -m unittest discover -s codegen/tests -v"""
import csv
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

CODEGEN = Path(__file__).resolve().parents[1]


class ClaudeRunnerTest(unittest.TestCase):
    def setUp(self):
        self.repo = Path(tempfile.mkdtemp())
        cg = self.repo / "codegen"
        (cg / "prompts").mkdir(parents=True)
        (cg / "seed").mkdir()
        for f in ("triage_codegen.py", "claude_runner.py", "system-prompt.md", "contract.md"):
            shutil.copy(CODEGEN / f, cg / f)
        py = Path(sys.executable).as_posix()
        (cg / "prompts" / "01-hello.md").write_text(
            "---\nid: 01\nmodel: haiku\ntitle: hello\ncontext: docs/*.md\n"
            f"verify: \"{py}\" -c \"import pathlib;assert pathlib.Path('out/hello.txt').read_text()=='hi'\"\n"
            "---\nWrite out/hello.txt containing hi\n")
        self.logdir = Path(tempfile.mkdtemp())
        self.log = self.logdir / "fake.log"  # outside the repo so it doesn't count as a change
        self.env = dict(os.environ, FAKE_LOG=str(self.log),
                        CLAUDE_BIN=f'"{py}" "{(CODEGEN / "tests" / "fake_claude.py").as_posix()}"')

    def tearDown(self):
        shutil.rmtree(self.repo, ignore_errors=True)
        shutil.rmtree(self.logdir, ignore_errors=True)

    def run_cli(self, *extra, mode="good"):
        env = dict(self.env, FAKE_MODE=mode)
        return subprocess.run([sys.executable, str(self.repo / "codegen" / "claude_runner.py"), *extra],
                              cwd=self.repo, env=env, capture_output=True, text=True, timeout=120)

    def calls(self):
        return [json.loads(l) for l in self.log.read_text().splitlines()]

    def usage(self):
        with open(self.repo / "codegen" / "usage.csv") as f:
            return list(csv.DictReader(f))

    def test_step_runs_headless_with_json_and_logs_usage(self):
        r = self.run_cli("--max-budget-usd", "2", "--model", "sonnet")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        call = self.calls()[0]
        a = call["argv"]
        self.assertIn("-p", a)
        self.assertEqual(a[a.index("--output-format") + 1], "stream-json")
        self.assertIn("--verbose", a)
        self.assertIn("-> Write out/hello.txt", r.stdout)          # live progress
        self.assertIn("mcp context7:connected", r.stdout)
        self.assertEqual(a[a.index("--permission-mode") + 1], "acceptEdits")
        self.assertIn("Bash(mvn *)", a[a.index("--allowedTools") + 1])
        self.assertEqual(a[a.index("--max-budget-usd") + 1], "2.0")
        self.assertEqual(a[a.index("--model") + 1], "sonnet")
        self.assertTrue(call["stdin"].startswith("/codegen-step 01"))
        self.assertIn("codegen/prompts/01-hello.md", call["stdin"])
        rows = self.usage()
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["input_tokens"], "1000")
        self.assertEqual(rows[0]["cache_read_tokens"], "9000")
        self.assertEqual(rows[0]["cost_usd"], "0.12")
        self.assertEqual(rows[0]["verify_passed"], "True")
        self.assertIn('"01"', (self.repo / "codegen" / "state.json").read_text())
        self.assertIn("TOTAL", r.stdout)

    def test_step_model_used_when_no_override(self):
        r = self.run_cli()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        a = self.calls()[0]["argv"]
        self.assertEqual(a[a.index("--model") + 1], "haiku")

    def test_failed_verify_resumes_same_session_and_logs_cost_delta(self):
        r = self.run_cli(mode="fix-on-resume")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        calls = self.calls()
        self.assertEqual(len(calls), 2)
        a = calls[1]["argv"]
        self.assertEqual(a[a.index("--resume") + 1], "sess-123")
        self.assertIn("independent check failed", calls[1]["stdin"])
        rows = self.usage()
        self.assertEqual([x["verify_passed"] for x in rows], ["False", "True"])
        self.assertEqual(rows[1]["cost_usd"], "0.18")  # 0.30 cumulative - 0.12 already logged

    def test_stops_after_max_repairs(self):
        env_mode = "fix-on-resume"
        r = self.run_cli("--max-repairs", "0", mode=env_mode)
        self.assertEqual(r.returncode, 1)
        self.assertIn("STOPPED at step 01", r.stdout)

    def test_free_form_task_with_verify(self):
        py = Path(sys.executable).as_posix()
        r = self.run_cli("--task", "make hello say hi", "--verify",
                         f"\"{py}\" -c \"import pathlib;assert pathlib.Path('out/hello.txt').read_text()=='hi'\"")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("make hello say hi", self.calls()[0]["stdin"])
        self.assertTrue(self.usage()[0]["step"].startswith("task-"))

    def test_verify_output_is_streamed_live(self):
        r = self.run_cli()
        self.assertIn("  verify: ", r.stdout)

    def test_claude_error_fails_step_without_marking_done(self):
        r = self.run_cli(mode="error")
        self.assertEqual(r.returncode, 1)
        self.assertIn("Claude Code reported an error", r.stdout)
        self.assertFalse((self.repo / "codegen" / "state.json").exists())

    def test_no_file_changes_is_not_accepted_even_if_verify_would_pass(self):
        py = Path(sys.executable).as_posix()
        p = self.repo / "codegen" / "prompts" / "01-hello.md"
        p.write_text(p.read_text().replace(p.read_text().split("verify: ")[1].split("\n")[0], f'"{py}" -c "pass"'))
        r = self.run_cli("--max-repairs", "0", mode="noop")
        self.assertEqual(r.returncode, 1)
        self.assertIn("made no file changes", r.stdout)

    def test_no_changes_then_resume_does_the_work(self):
        r = self.run_cli(mode="noop-then-work")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("made no file changes", self.calls()[1]["stdin"])

    def test_report_without_data(self):
        r = self.run_cli("--report")
        self.assertIn("No usage recorded", r.stdout)


if __name__ == "__main__":
    unittest.main()
