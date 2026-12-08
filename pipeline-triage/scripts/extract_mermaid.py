#!/usr/bin/env python3
"""Extract ```mermaid blocks from docs/*.md into <outdir>/<doc>-<n>.mmd"""
import pathlib, re, sys
out = pathlib.Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
n = 0
for md in sorted(pathlib.Path("docs").rglob("*.md")):
    for i, block in enumerate(re.findall(r"```mermaid\n(.*?)```", md.read_text(encoding="utf-8-sig"), re.S), 1):
        (out / f"{md.stem}-{i}.mmd").write_text(block); n += 1
print(f"extracted {n} diagrams")
