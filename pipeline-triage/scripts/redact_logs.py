"""Mask secret-looking literals in evidence logs IN PLACE (idempotent). Prints counts, never values.
Usage: python scripts/redact_logs.py [paths or globs ...]   (default: evidence/**/*.log, evidence/**/*.txt)"""
from __future__ import annotations
import sys
import re
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import package_submission as P  # noqa: E402

# Bare hex runs (checksums, image digests, commit hashes) look like secrets to scanners; mask them in logs.
HEX_RUN = re.compile(r"(?<![0-9A-Za-z])[0-9a-fA-F]{20,}(?![0-9A-Za-z])")


def mask_hex(text: str) -> tuple[str, int]:
    count = 0

    def sub(m):
        nonlocal count
        v = m.group(0)
        if not (any(c.isdigit() for c in v) and any(c in "abcdefABCDEF" for c in v)):
            return v  # long plain numbers are not hashes
        count += 1
        return P.MASKED

    return HEX_RUN.sub(sub, text), count


# Trace and span ids of JSON log lines are shorter than HEX_RUN, but scanners report them too.
TRACE_ID = re.compile(r'("(?:trace|span)[._]?[Ii]d"\s*:\s*")[0-9a-fA-F]{16,}(?=")')


DEFAULTS = ["evidence/**/*.log", "evidence/**/*.txt", "docs/evidence/**/*.log"]


def redact_file(path: Path) -> int:
    try:
        text = path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return 0
    new, count = P.mask_secrets(text)
    new, hex_count = mask_hex(new)
    new, id_count = TRACE_ID.subn(lambda m: m.group(1) + P.MASKED, new)
    count += hex_count + id_count
    if count and new != text:
        path.write_text(new, encoding="utf-8")
    return count


def main(argv=None) -> int:
    root = Path(".").resolve()
    pats = list(argv if argv is not None else sys.argv[1:]) or DEFAULTS
    total = files = 0
    seen: set[Path] = set()
    for pat in pats:
        p = Path(pat)
        found = [p] if p.is_file() else list(root.glob(pat))
        for f in found:
            f = f.resolve()
            if f in seen or not f.is_file():
                continue
            seen.add(f)
            n = redact_file(f)
            if n:
                files += 1
                total += n
                print(f"masked {n} literal(s) in {f.relative_to(root)}")
    print(f"redact_logs: {total} literal(s) masked in {files} file(s)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
