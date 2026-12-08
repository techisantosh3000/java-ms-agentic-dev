"""check_quality.py on a small made-up repository."""
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_quality as cq  # noqa: E402


def make(root: Path, ci_extra: str = "", gaps: str = "- S1: x. Justified: y.", cited: str = "Real") -> None:
    files = {
        "pom.xml": " ".join(pom for pom, _ in cq.GATES.values()),
        ".github/workflows/ci.yml": "spotless checkstyle spotbugs dependency-check-maven ArchitectureTest jacoco "
                                    + ci_extra,
        "docs/06-design-patterns.md": f"| Pattern | Classes |\n|---|---|\n| **State** | `{cited}.java` |\n",
        "docs/TRACEABILITY.md": f"## Gaps\n\n{gaps}\n",
        "m/src/main/java/Real.java": "class Real {}",
        **{name: "RESULT: PASS" for name in cq.DOCS + cq.EVIDENCE},
    }
    for name, text in files.items():
        target = root / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")


class CheckQualityTest(unittest.TestCase):
    def found(self, **kwargs):
        with tempfile.TemporaryDirectory() as tmp:
            make(Path(tmp), **kwargs)
            return cq.problems(Path(tmp))

    def test_complete_repository_passes(self):
        self.assertEqual([], self.found(ci_extra="pitest"))

    def test_a_gate_missing_from_ci_fails_even_if_a_comment_names_it(self):
        self.assertEqual(["PIT: not in .github/workflows/ci.yml"], self.found(ci_extra="\n# pitest"))

    def test_unjustified_gap_and_unknown_class_fail(self):
        found = self.found(ci_extra="pitest", gaps="- S2: no feature file.", cited="Ghost")
        self.assertEqual(2, len(found), found)

    def test_the_image_scan_report_pipe_belongs_to_the_scan_command(self):
        lines = (cq.ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8").splitlines()
        pipes = [i for i, line in enumerate(lines) if line.lstrip().startswith("2>&1 | tee")]
        self.assertTrue(pipes)
        for i in pipes:
            self.assertTrue(lines[i - 1].endswith("\\"), f"ci.yml line {i}: missing line continuation")

    def test_the_powershell_script_never_writes_the_default_utf16(self):
        script = (cq.ROOT / "scripts/quality.ps1").read_text(encoding="utf-8")
        code = "\n".join(l for l in script.splitlines() if not l.lstrip().startswith("#"))
        self.assertNotIn("Tee-Object", code)
        self.assertNotIn("*>", code)


if __name__ == "__main__":
    unittest.main()
