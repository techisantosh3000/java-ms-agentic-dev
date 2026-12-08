"""One provenance statement, word for word, in README.md, docs/PROVENANCE.md and the generated SUBMISSION.md."""
import unittest

import package_submission as ps


class ProvenanceTest(unittest.TestCase):
    def test_readme_and_provenance_hold_the_packager_statement(self):
        for path in ("README.md", "docs/PROVENANCE.md"):
            self.assertIn(ps.PROVENANCE, (ps.ROOT / path).read_text(encoding="utf-8"), path)
        self.assertIn("(docs/PROVENANCE.md)", (ps.ROOT / "README.md").read_text(encoding="utf-8"))

    def test_submission_text_is_built_with_it(self):
        self.assertIn('{PROVENANCE} Details: `docs/PROVENANCE.md`', (ps.ROOT / "scripts/package_submission.py").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
