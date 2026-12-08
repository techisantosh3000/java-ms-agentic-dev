import hashlib, sys, tempfile, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import archive_evidence as A


def blob():
    return hashlib.sha256(b"fixture").hexdigest()[:40]


class ArchiveTest(unittest.TestCase):
    def mk(self):
        d = Path(tempfile.mkdtemp())
        (d / "docs/evidence").mkdir(parents=True)
        (d / "docs/evidence/live-run.md").write_text("M6\nRESULT: PASS\n")
        (d / "logs").mkdir()
        (d / "logs/m4.log").write_text("ok")
        (d / ".env").write_text("X=1")
        (d / "docs/evidence/.env.local").write_text("X=2")
        return d

    def test_archive_and_text_manifest(self):
        d = self.mk()
        rc, msg = A.archive(d, "t1", A.DEFAULT_GLOBS)
        self.assertEqual(rc, 0, msg)
        mf = (d / "evidence-archive/t1/MANIFEST.txt").read_text()
        self.assertIn("docs/evidence/live-run.md", mf)
        self.assertNotIn(".env", mf)
        self.assertIn("m6_pass_files: live-run.md", mf)
        self.assertFalse((d / "evidence-archive/t1/MANIFEST.json").exists())
        self.assertNotIn('"', mf)

    def test_no_overwrite_empty_and_no_rearchive(self):
        d = self.mk()
        self.assertEqual(A.archive(d, "t1", A.DEFAULT_GLOBS)[0], 0)
        self.assertEqual(A.archive(d, "t1", A.DEFAULT_GLOBS)[0], 2)
        self.assertEqual(A.archive(d, "t2", A.DEFAULT_GLOBS)[0], 0)
        self.assertNotIn("evidence-archive", (d / "evidence-archive/t2/MANIFEST.txt").read_text())
        self.assertEqual(A.archive(Path(tempfile.mkdtemp()), "x", A.DEFAULT_GLOBS)[0], 1)

    def test_copies_are_masked_but_hash_is_of_original(self):
        d = self.mk()
        (d / "logs/m6-live-1.log").write_text('SMOKE TEST PASS\nTRACE PASS: x\nvalue = "%s"\n' % blob())
        rc, msg = A.archive(d, "t", A.DEFAULT_GLOBS)
        self.assertEqual(rc, 0)
        copy = (d / "evidence-archive/t/files/logs/m6-live-1.log").read_text()
        self.assertNotIn(blob(), copy)
        self.assertEqual(A.sha256(d / "logs/m6-live-1.log") in
                         (d / "evidence-archive/t/MANIFEST.txt").read_text(), True)
        self.assertIn("m6-live-1.log", msg)

    def test_reindex_converts_old_json_manifest(self):
        import json
        d = self.mk()
        t = d / "evidence-archive/old"
        (t / "files/logs").mkdir(parents=True)
        (t / "files/logs/m6-live-1.log").write_text('SMOKE TEST PASS\nTRACE PASS: x\nvalue = "%s"\n' % blob())
        h = "f" * 64
        (t / "MANIFEST.json").write_text(json.dumps({"label": "old", "created": "c", "git_commit": "g",
            "files": [{"path": "logs/m6-live-1.log", "bytes": 5, "sha256": h}]}))
        rc, msg = A.reindex(d, "old")
        self.assertEqual(rc, 0, msg)
        self.assertFalse((t / "MANIFEST.json").exists())
        mf = (t / "MANIFEST.txt").read_text()
        self.assertIn(h, mf)
        self.assertNotIn(blob(), (t / "files/logs/m6-live-1.log").read_text())
        self.assertIn("m6-live-1.log", (t / "README.md").read_text())


if __name__ == "__main__":
    unittest.main()
