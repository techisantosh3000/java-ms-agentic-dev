#!/usr/bin/env python3
"""Status line: model · session cost · context use (reads Claude Code's status JSON on stdin; tolerant of missing fields)."""
import json, sys

try:
    d = json.load(sys.stdin)
except Exception:
    d = {}
model = (d.get("model") or {}).get("display_name", "?")
cost = (d.get("cost") or {}).get("total_cost_usd")
ctx = d.get("context_window") or {}
used = ctx.get("used_percentage")
parts = [model]
if cost is not None:
    parts.append(f"${cost:.2f}")
if used is not None:
    parts.append(f"ctx {used:.0f}%")
print(" · ".join(parts))
