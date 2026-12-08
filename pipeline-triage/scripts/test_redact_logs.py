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

    def test_short_trace_and_span_ids_are_masked(self):
        f = Path(tempfile.mkdtemp()) / "j.log"
        span, trace = blob()[:16], blob()[:32]
        f.write_text('{"spanId":"%s","traceId":"%s","pid":10056}\n' % (span, trace))
        self.assertEqual(R.redact_file(f), 2)
        self.assertNotIn(span, f.read_text())
        self.assertIn('"pid":10056', f.read_text())
        self.assertEqual(R.redact_file(f), 0)

    def test_clean_file_untouched(self):
        d = Path(tempfile.mkdtemp())
        f = d / "c.log"
        f.write_text("all good\n")
        self.assertEqual(R.redact_file(f), 0)
        self.assertEqual(f.read_text(), "all good\n")


if __name__ == "__main__":
    unittest.main()
