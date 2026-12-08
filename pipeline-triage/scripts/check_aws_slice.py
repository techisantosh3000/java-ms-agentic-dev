#!/usr/bin/env python3
"""Static gate for the Terraform slice. Usage: python scripts/check_aws_slice.py --mode emulator"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PROBE_LABEL = dict([
    ("aws_s3_bucket", "S3 bucket"),
    ("aws_s3_bucket_versioning", "S3 versioning"),
    ("aws_s3_bucket_server_side_encryption_configuration", "S3 encryption"),
    ("aws_secretsmanager_secret", "Secrets Manager secret"),
    ("aws_cloudwatch_log_group", "CloudWatch log group"),
    ("aws_ecr_repository", "ECR repository"),
    ("aws_ssm_parameter", "SSM parameter"),
    ("aws_iam_role", "IAM role"),
    ("aws_cloudtrail", "CloudTrail trail"),
    ("aws_budgets_budget", "Budget"),
    ("aws_vpc", "VPC"),
])
EMULATOR_ACCOUNT = "000000000000"


def passed(probe_text: str) -> set[str]:
    return {m.group(1).strip() for m in re.finditer(r"^\|([^|\n]+)\|\s*PASS\s*\|", probe_text, re.M)}


def blocks(text: str, header: str):
    """Yields (match, body) for each block whose header matches."""
    for m in re.finditer(header + r"\s*\{", text):
        depth, i = 1, m.end()
        while depth and i < len(text):
            depth += {"{": 1, "}": -1}.get(text[i], 0)
            i += 1
        yield m, text[m.end():i - 1]


def check(root: Path) -> list[str]:
    stack = root / "infra" / "terraform" / "emulator"
    probe = root / "docs" / "emulator" / "PROBE.md"
    if not probe.is_file():
        return ["docs/emulator/PROBE.md is missing"]
    if not list(stack.glob("*.tf")):
        return ["infra/terraform/emulator has no .tf files"]
    ok = passed(probe.read_text(encoding="utf-8-sig"))
    out: list[str] = []
    main_text = ""
    for f in sorted(stack.rglob("*.tf")):
        if ".terraform" in f.parts:
            continue
        lines = f.read_text(encoding="utf-8").splitlines()
        text = "\n".join(x for x in lines if not x.lstrip().startswith("#"))
        rel = f.relative_to(root).as_posix()
        if re.search(r"\b(AKIA|ASIA)[0-9A-Z]{16}\b|^\s*(access_key|secret_key|token)\s*=", text, re.M):
            out.append(f"{rel}: literal credential")
        if any(a != EMULATOR_ACCOUNT for a in re.findall(r"arn:aws[\w-]*:[\w-]*:[\w-]*:(\d{12}):", text)):
            out.append(f"{rel}: ARN with an account id")
        if any(re.search(r"\bendpoints\s*\{", body) for _, body in blocks(text, r'provider\s+"aws"')):
            out.append(f"{rel}: provider has an endpoints block")
        if f.parent == stack:
            main_text += text + "\n"
    if "designed-only" in main_text:
        out.append("main stack references designed-only")
    for m, body in blocks(main_text, r'resource\s+"(\w+)"\s+"(\w+)"'):
        kind, name = m.group(1), m.group(2)
        if PROBE_LABEL.get(kind) not in ok:
            out.append(f"{kind}.{name}: applied but not PASS in PROBE.md")
        if kind == "aws_ecr_repository":
            if not re.search(r'image_tag_mutability\s*=\s*"IMMUTABLE"', body):
                out.append(f"{kind}.{name}: tags are not immutable")
            if not re.search(r"scan_on_push\s*=\s*true", body):
                out.append(f"{kind}.{name}: scan on push is off")
        if kind == "aws_cloudwatch_log_group" and not re.search(r"retention_in_days\s*=\s*7\b", body):
            out.append(f"{kind}.{name}: retention is not 7 days")
    return out


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--mode", choices=["emulator"], required=True)
    ap.add_argument("--root", default=str(ROOT))
    a = ap.parse_args(argv)
    findings = check(Path(a.root))
    for f in findings:
        print("FAIL " + f)
    print("AWS SLICE (emulator) " + ("FAIL" if findings else "PASS"))
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
