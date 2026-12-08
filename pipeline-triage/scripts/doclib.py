"""Shared helpers of the generated-documentation scripts: markdown tables, marker blocks and the --check mode."""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(path):
    return Path(path).read_text(encoding="utf-8-sig").replace("\r\n", "\n") if Path(path).is_file() else ""


def table(headers, rows):
    lines = ["| " + " | ".join(headers) + " |", "|" + "---|" * len(headers)]
    lines += ["| " + " | ".join(str(c).replace("|", "\\|") for c in row) + " |" for row in rows]
    return "\n".join(lines)


def block(root, doc, name, content, check):
    """Writes `content` between <!-- gen:name --> markers of `doc`. With check=True only reports a difference."""
    path = Path(root) / doc
    text = read(path)
    start, end = f"<!-- gen:{name} -->", f"<!-- /gen:{name} -->"
    if start not in text or end not in text:
        return [f"{doc}: markers {start} ... {end} are missing"]
    new = re.sub(re.escape(start) + r".*?" + re.escape(end), lambda _: f"{start}\n{content}\n{end}", text, flags=re.S)
    if new == text:
        return []
    if check:
        return [f"{doc}: block '{name}' is stale (run the generator and commit the result)"]
    path.write_text(new, encoding="utf-8", newline="\n")
    return []


def finish(label, problems):
    for problem in problems:
        print("FAIL " + problem)
    print(f"{'FAIL' if problems else 'PASS'}: {label}, {len(problems)} problem(s)")
    sys.exit(1 if problems else 0)
