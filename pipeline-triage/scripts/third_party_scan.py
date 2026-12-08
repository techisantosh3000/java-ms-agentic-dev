#!/usr/bin/env python3
"""Independent secret scan with detect-secrets (pinned 1.5.0) over exactly the files that go into the submission.

  python scripts/third_party_scan.py            # exit 0 = no findings, 1 = findings, 2 = scanner missing

Prints only file:line:type, never a value. Two default behaviours of the scanner are switched off:
  * inline allow-list pragmas are NOT honoured, so a finding cannot be silenced with a comment;
  * online verification is disabled, so nothing that is found is ever sent to a third party.
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import package_submission as ps  # noqa: E402

PINNED = "1.5.0"
DISABLED_FILTERS = (
    "detect_secrets.filters.allowlist.is_line_allowlisted",
    "detect_secrets.filters.common.is_ignored_due_to_verification_policies",
)


def scan(root: Path, files: list[Path] | None = None) -> list[tuple[str, int, str]]:
    """(relative path, line, detector type) for every finding. Raises ImportError when detect-secrets is missing."""
    from detect_secrets.core.scan import scan_file
    from detect_secrets.settings import default_settings, get_settings

    rows: set[tuple[str, int, str]] = set()
    with default_settings():
        get_settings().disable_filters(*DISABLED_FILTERS)
        for rel in files if files is not None else ps.collect(root):
            for found in scan_file(str(root / rel)):
                rows.add((rel.as_posix(), found.line_number, found.type))
    return sorted(rows)


def available() -> bool:
    try:
        import detect_secrets  # noqa: F401
    except ImportError:
        return False
    return True


def third_party_hits(root: Path) -> list[str]:
    return [f"{f}:{n}: {kind}" for f, n, kind in scan(Path(root).resolve())]


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(ps.ROOT))
    a = ap.parse_args(argv)
    root = Path(a.root).resolve()
    try:
        from detect_secrets.__version__ import VERSION
        rows = scan(root)
    except ImportError:
        print(f"THIRD-PARTY SCAN NOT RUN: install the scanner with  pip install detect-secrets=={PINNED}")
        return 2
    for f, n, kind in rows:
        print(f"{f}:{n}: {kind}")
    print(f"scanner: detect-secrets {VERSION}")
    print("THIRD-PARTY SCAN PASS (0 findings)" if not rows else f"THIRD-PARTY SCAN FAIL ({len(rows)} findings)")
    return 0 if not rows else 1


if __name__ == "__main__":
    sys.exit(main())
