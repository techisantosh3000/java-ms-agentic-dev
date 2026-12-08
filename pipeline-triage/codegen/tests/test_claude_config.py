"""Checks the Claude Code project config: skills, subagent, hooks, settings, MCP. Run: python -m unittest discover -s codegen/tests -v"""
import json
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
HOOK = ROOT / ".claude" / "hooks" / "guard_read.py"


def run_hook(tool_input):
    p = subprocess.run([sys.executable, str(HOOK)], input=json.dumps({"tool_name": "Read", "tool_input": tool_input}),
                       capture_output=True, text=True)
    return p.returncode, p.stderr


class ClaudeConfigTest(unittest.TestCase):
    def test_settings_and_mcp_are_valid_json_with_expected_keys(self):
        s = json.loads((ROOT / ".claude/settings.json").read_text(encoding="utf-8-sig"))
        self.assertIn("Bash(mvn *)", s["permissions"]["allow"])
        self.assertIn("Read(./.env)", s["permissions"]["deny"])
        self.assertEqual(s["hooks"]["PreToolUse"][0]["matcher"], "Read")
        m = json.loads((ROOT / ".mcp.json").read_text(encoding="utf-8-sig"))
        self.assertIn("context7", m["mcpServers"])

    def test_seven_skills_with_front_matter(self):
        skills = sorted((ROOT / ".claude/skills").glob("*/SKILL.md"))
        self.assertEqual(len(skills), 7)
        for f in skills:
            text = f.read_text()
            m = re.match(r"---\nname: ([a-z0-9-]+)\ndescription: (.+?)\n---\n", text, re.S)
            self.assertIsNotNone(m, f)
            self.assertEqual(m.group(1), f.parent.name)
            self.assertLess(len(m.group(2)), 1024)

    def test_subagent_uses_haiku(self):
        text = (ROOT / ".claude/agents/test-runner.md").read_text()
        self.assertIn("model: haiku", text)
        self.assertIn("name: test-runner", text)

    def test_hook_blocks_build_output_logs_and_big_files(self):
        self.assertEqual(run_hook({"file_path": "C:\\repo\\incident-service\\target\\classes\\A.class"})[0], 2)
        self.assertEqual(run_hook({"file_path": "/repo/.git/HEAD"})[0], 2)
        self.assertEqual(run_hook({"file_path": "/repo/codegen/logs/step-05-verify-0.log"})[0], 2)
        with tempfile.NamedTemporaryFile("w", suffix=".java", delete=False) as f:
            f.write("x" * 250_000)
        code, err = run_hook({"file_path": f.name})
        self.assertEqual(code, 2)
        self.assertIn("larger than", err)
        Path(f.name).unlink()

    def test_hook_allows_sources_reports_and_ranged_reads(self):
        self.assertEqual(run_hook({"file_path": "/repo/incident-service/src/main/java/A.java"})[0], 0)
        self.assertEqual(run_hook({"file_path": "/repo/incident-service/target/surefire-reports/ATest.txt"})[0], 0)
        self.assertEqual(run_hook({"file_path": "/repo/big.log", "limit": 50})[0], 0)

    def test_statusline_tolerates_missing_fields(self):
        p = subprocess.run([sys.executable, str(ROOT / ".claude/hooks/statusline.py")],
                           input=json.dumps({"model": {"display_name": "Sonnet"}, "cost": {"total_cost_usd": 1.234}}),
                           capture_output=True, text=True)
        self.assertEqual(p.stdout.strip(), "Sonnet · $1.23")


if __name__ == "__main__":
    unittest.main()
