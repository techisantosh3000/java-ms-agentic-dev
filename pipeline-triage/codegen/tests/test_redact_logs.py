import hashlib, sys, tempfile, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import redact_logs as R
import package_submission as P


def blob():
    return hashlib.sha256(b"fixture").hexdigest()[:40]


class RedactTest(unittest.TestCase):
    def test_masks_and_is_idempotent(self):
        d = Path(tempfile.mkdtemp())
        f = d / "t.log"
        f.write_text('ok line\nsetting = "%s"\n' % blob())
        n = R.redact_file(f)
        self.assertGreaterEqual(n, 1)
        txt = f.read_text()
        self.assertNotIn(blob(), txt)
        self.assertIn(P.MASKED, txt)
        self.assertEqual(R.redact_file(f), 0)

    def test_clean_file_untouched(self):
        d = Path(tempfile.mkdtemp())
        f = d / "c.log"
        f.write_text("all good\n")
        self.assertEqual(R.redact_file(f), 0)
        self.assertEqual(f.read_text(), "all good\n")


class HexTest(unittest.TestCase):
    def test_bare_hex_and_digest_lines_are_masked(self):
        d = Path(tempfile.mkdtemp())
        f = d / "h.log"
        h = hashlib.sha256(b"x").hexdigest()
        plain = "7" * 23
        f.write_text("Digest: sha256:%s\nbuilt image %s done\nlong number %s\n" % (h, h[:40], plain))
        n = R.redact_file(f)
        txt = f.read_text()
        self.assertEqual(n, 2)
        self.assertNotIn(h[:20], txt)
        self.assertIn(plain, txt)
        self.assertEqual(R.redact_file(f), 0)


if __name__ == "__main__":
    unittest.main()
