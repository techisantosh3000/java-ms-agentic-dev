"""docs/TRACEABILITY.md is current, names every backlog id, and unmapped stories are reported as gaps."""
import re
import tempfile
import unittest
from pathlib import Path

import gen_traceability as gt


class TraceabilityTest(unittest.TestCase):
    def test_committed_document_is_current(self):
        self.assertEqual(0, gt.main(["--check"]))

    def test_every_backlog_id_appears_and_every_story_is_mapped(self):
        backlog = (gt.ROOT / "backlog/BACKLOG.md").read_text(encoding="utf-8")
        document = gt.render(gt.ROOT)
        ids = set(re.findall(r"(?m)^#{2,4} ((?:E|S)\d+|F\d+\.\d+) ", backlog))
        ids |= set(re.findall(r"\b[A-Z]{1,5}-\d+\b", backlog))
        self.assertTrue(ids)
        self.assertEqual([], sorted(i for i in ids if not re.search(rf"(?<![\w.]){re.escape(i)}(?![\w.])", document)))
        self.assertNotIn("is mapped (add it", document)

    def test_every_mapped_name_matches_a_file(self):
        missing = [f"{story}: {name}" for story, groups in gt.MAPPING.items() for names in groups for name in names
                   if not gt.resolve(gt.ROOT, [name])]
        self.assertEqual([], missing)

    def test_a_story_without_a_mapping_is_listed_under_gaps_with_a_reason(self):
        with tempfile.TemporaryDirectory() as d:
            backlog = Path(d) / "backlog" / "BACKLOG.md"
            backlog.parent.mkdir(parents=True)
            backlog.write_text("## E9 Extra (M9)\n#### S99 As a user I want more [1 pts]\nSee ABC-12.\n", encoding="utf-8")
            gaps = gt.render(Path(d)).split("## Gaps")[1]
            self.assertIn("S99: no feature file or test is mapped", gaps)
            self.assertIn("ABC-12: appears in the backlog text", gaps)


if __name__ == "__main__":
    unittest.main()
