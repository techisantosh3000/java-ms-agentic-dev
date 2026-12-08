"""L34: diagrams, runbook links and container hardening are checked from the repository itself (stdlib only)."""
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

import check_docs  # noqa: E402
import gen_c4  # noqa: E402
import test_hardening  # noqa: E402

HardeningTest = test_hardening.HardeningTest


class DiagramTest(unittest.TestCase):
    def test_every_service_has_diagrams_and_nothing_invented_or_stale(self):
        self.assertEqual([], check_docs.c4_problems(ROOT))

    def test_every_alert_links_to_a_runbook(self):
        self.assertEqual([], check_docs.runbook_problems(ROOT))

    def test_generator_is_deterministic_and_finds_the_event_flow(self):
        first = gen_c4.render(ROOT)
        self.assertEqual(first, gen_c4.render(ROOT))
        self.assertIn("| remediation-service | remediation.executed.v1, remediation.proposed.v1 | "
                      "incident.diagnosed.v1 |", first["docs/c4/C2-containers.md"])
        for service in ("ingestion-service", "bff", "frontend", "triage-common"):
            self.assertIn(f"docs/c4/C3-{service}.md", first)


if __name__ == "__main__":
    unittest.main()
