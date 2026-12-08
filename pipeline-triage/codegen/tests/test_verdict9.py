import sys
import tempfile
import unittest
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import check_verdict9 as cv  # noqa: E402
import secret_scan_evidence as sse  # noqa: E402


def fx(text):
    """Fixtures carry a ~ inside keywords, so this source holds no secret-like literal; removed at run time."""
    return text.replace("~", "")


def w(root, rel, text):
    f = Path(root) / rel
    f.parent.mkdir(parents=True, exist_ok=True)
    f.write_text(text, encoding="utf-8")


class SecretScanTest(unittest.TestCase):
    def test_dirty_then_clean(self):
        with tempfile.TemporaryDirectory() as d:
            value = "k9" + uuid.uuid4().hex
            w(d, "a/App.java", fx('String t~oken = "%s";\n') % value)
            self.assertEqual(sse.main(["--root", d]), 1)
            body = (Path(d) / "docs/evidence/secret-scan.md").read_text()
            self.assertIn("a/App.java", body)
            self.assertNotIn(value, body)
            w(d, "a/App.java", fx('String t~oken = System.getenv("T");\n'))
            self.assertEqual(sse.main(["--root", d]), 0)
            self.assertIn("CLEAN - 0 literals", (Path(d) / "docs/evidence/secret-scan.md").read_text())


class GateTest(unittest.TestCase):
    def test_empty_tree_fails_and_names_checks(self):
        with tempfile.TemporaryDirectory() as d:
            res = cv.check(Path(d), False)
            failed = {n for n, ok, _ in res if not ok}
            self.assertIn("A3 docs/SECRETS.md", failed)
            self.assertIn("H2 scripts/cloud-evidence.ps1", failed)
            self.assertEqual(cv.main(["--root", d]), 1)

    def test_final_requires_cloud_log(self):
        with tempfile.TemporaryDirectory() as d:
            names = [n for n, _, _ in cv.check(Path(d), True)]
            self.assertTrue(any(n.startswith("H4") for n in names))

    def test_individual_checks_pass_when_satisfied(self):
        with tempfile.TemporaryDirectory() as d:
            w(d, "docs/SECRETS.md", "compose kubernetes terraform ci")
            w(d, ".github/workflows/ci.yml", "jobs:\n  build:\n    steps:\n      - run: contract\n  scan:\n    steps: []\n")
            w(d, "docs/CI_CD.md", "build scan")
            w(d, "pom.xml", "<plugin>jacoco-maven-plugin</plugin><minimum>0.8</minimum><goal>check</goal>")
            w(d, "backlog/BACKLOG.md", "US-1 story\nUS-2 story\n")
            w(d, "docs/TRACEABILITY.md", "US-1 US-2")
            w(d, "docs/06-design-patterns.md", "`Foo.java`")
            w(d, "x/Foo.java", "class Foo {}")
            ok = {n for n, o, _ in cv.check(Path(d), False) if o}
            for n in ("A3 docs/SECRETS.md", "C1 docs/CI_CD.md names every ci.yml job", "C2 contract check is a build step",
                      "E1 pom.xml enforces JaCoCo minimum", "E2 docs/TRACEABILITY.md covers every backlog id",
                      "F2 every .java cited in design-patterns exists"):
                self.assertIn(n, ok)
            w(d, "docs/TRACEABILITY.md", "US-1")
            self.assertNotIn("E2 docs/TRACEABILITY.md covers every backlog id", {n for n, o, _ in cv.check(Path(d), False) if o})


if __name__ == "__main__":
    unittest.main()
