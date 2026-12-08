import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import gen_actuals as ga  # noqa: E402

BACKLOG = """## E1 Intake (M2) - 1 features, 2 stories, 6 pts
## E2 Alerts (M3) - 1 features, 1 stories, 2 pts
## E3 Quality (M4-M6) - 1 features, 1 stories, 2 pts
"""
LOG = """2026-11-26|baseline
2026-11-26|codegen step 01: events
2026-11-27|codegen step 02: security
2026-11-28|codegen step 14: topics
2026-11-29|Heal the deployment
"""
HEADER = ("timestamp,step,attempt,session_id,model,input_tokens,output_tokens,cache_creation_tokens,cache_read_tokens,"
          "cost_usd,num_turns,duration_s,is_error,verify_passed\n")


def run(day, task, cost, seconds, error="False", passed="True"):
    return f"{day}T10:00:00+00:00,{task},0,s,m,0,0,0,0,{cost},1,{seconds},{error},{passed}\n"


USAGE = HEADER + run("2026-11-26", "step-01", 1.0, 1800) + run("2026-11-27", "step-02", 0.5, 1800, "True") \
    + run("2026-11-28", "step-14", 0.5, 3600) + run("2026-11-29", "task-1129-1000", 2.0, 7200, passed="False")


class ActualsTest(unittest.TestCase):
    def test_backlog_totals_per_milestone_label(self):
        self.assertEqual({"M2": (2, 6), "M3": (1, 2), "M4-M6": (1, 2)}, ga.parse_backlog(BACKLOG))

    def test_estimate_actual_variance_and_changes(self):
        text = ga.render(BACKLOG, LOG, USAGE)
        # M2: 6 of 10 points, half of the planned agent time, one failed run.
        self.assertIn("| M2 | 2 | 6 | 60 % | 2026-11-26 to 2026-11-27 | 2 (1) | 1.00 | 1.50 | 50 % | -10 points |", text)
        self.assertIn("| M3 | 1 | 2 | 20 % | 2026-11-28 | 1 (0) | 1.00 | 0.50 | 50 % | +30 points |", text)
        self.assertIn("| M4-M6 | 1 | 2 | 20 % | no record | 0 (0) | 0.00 | 0.00 | 0 % | -20 points |", text)
        self.assertIn("| 2026-11-29 | 1 | 1 (1) | 2.00 | 2.00 |", text)
        self.assertIn("- 2026-11-29: Heal the deployment", text)
        self.assertIn("emulated", text)
        self.assertNotIn("- 2026-11-26: baseline", text)

    def test_missing_usage_log_changes_nothing(self):
        import tempfile
        with tempfile.TemporaryDirectory() as d:
            self.assertEqual(1, ga.main(["--root", d]))
            self.assertFalse((Path(d) / ga.OUT).exists())


if __name__ == "__main__":
    unittest.main()
