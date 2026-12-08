"""Regression gate: the repository itself must hold no secret-like literal, by both scanners."""
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import secret_scan_evidence as sse  # noqa: E402
import third_party_scan as tps  # noqa: E402


class RepositorySecretTest(unittest.TestCase):
    def test_packager_rules_find_nothing(self):
        hits = [f"{f}:{n}: {rule}" for f, n, rule in sse.scan(ROOT)]
        self.assertEqual([], hits)

    @unittest.skipUnless(tps.available(), "detect-secrets not installed: pip install detect-secrets==1.5.0")
    def test_independent_scanner_finds_nothing(self):
        self.assertEqual([], tps.third_party_hits(ROOT))


if __name__ == "__main__":
    unittest.main()
