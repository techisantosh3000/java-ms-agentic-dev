"""One-time, idempotent patch: keep the raw evidence-archive copies (evidence-archive/<label>/files/**) out of the
submission zip and out of the secret scans. MANIFEST.txt and README.md of each archive stay in. Prints what it did."""
from __future__ import annotations
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent


def patch_packager(p: Path) -> str:
    s = p.read_text(encoding="utf-8")
    if 'parts[0] == "evidence-archive"' in s:
        return "package_submission.py: already patched"
    new, n = re.subn(r"(def excluded\(rel: Path\) -> bool:\n    parts = rel\.parts\n)",
                     r'\1    if parts[0] == "evidence-archive" and "files" in parts[:-1]:\n        return True  # raw archived copies stay local\n',
                     s, count=1)
    if not n:
        return "package_submission.py: could not find excluded(); send me lines containing 'def excluded'"
    p.write_text(new, encoding="utf-8")
    return "package_submission.py: patched"


def patch_scan(p: Path) -> str:
    s = p.read_text(encoding="utf-8")
    if "evidence-archive/[^/]+/files" in s:
        return "third_party_scan.py: already patched"
    new, n = re.subn(r"logs/\.\*\)\$\"", 'logs/.*|evidence-archive/[^/]+/files/.*)$"', s, count=1)
    if not n:
        return "third_party_scan.py: could not find the EXCLUDE pattern; send me the line starting with 'EXCLUDE ='"
    p.write_text(new, encoding="utf-8")
    return "third_party_scan.py: patched"


if __name__ == "__main__":
    print(patch_packager(HERE / "package_submission.py"))
    print(patch_scan(HERE / "third_party_scan.py"))
    sys.exit(0)
