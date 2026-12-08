"""Apply each probe resource separately; record what the emulator accepts via Terraform.
Run after: emulator started and `. .\\scripts\\emulator-env.ps1`. Writes docs/emulator/PROBE.md."""
from __future__ import annotations
import argparse, subprocess, sys
from pathlib import Path

TARGETS = [
    ("S3 bucket", "aws_s3_bucket.probe"),
    ("S3 versioning", "aws_s3_bucket_versioning.probe"),
    ("S3 encryption", "aws_s3_bucket_server_side_encryption_configuration.probe"),
    ("Secrets Manager secret", "aws_secretsmanager_secret.probe"),
    ("CloudWatch log group", "aws_cloudwatch_log_group.probe"),
    ("ECR repository", "aws_ecr_repository.probe"),
    ("SSM parameter", "aws_ssm_parameter.probe"),
    ("IAM role", "aws_iam_role.probe"),
    ("CloudTrail trail", "aws_cloudtrail.probe"),
    ("Budget", "aws_budgets_budget.probe"),
    ("VPC", "aws_vpc.probe"),
]


def run(cmd, cwd):
    p = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True, timeout=300)
    return p.returncode, (p.stdout + p.stderr)


def probe(tf_dir: Path, runner=run):
    rows = []
    rc, out = runner(["terraform", "init", "-input=false", "-no-color"], tf_dir)
    if rc != 0:
        return None, out
    for label, target in TARGETS:
        rc, out = runner(["terraform", "apply", "-auto-approve", "-input=false", "-no-color",
                          f"-target={target}"], tf_dir)
        err = [l.strip() for l in out.splitlines() if "Error" in l]
        rows.append((label, target, rc == 0, err[0][:140] if err else ""))
    return rows, ""


def write(rows, path: Path):
    ok = [r for r in rows if r[2]]
    lines = ["# Emulator probe: Terraform against the AWS emulator", "",
             f"{len(ok)} of {len(rows)} resource groups applied.", "",
             "| Resource | Result | First error |", "|---|---|---|"]
    lines += [f"| {l} | {'PASS' if k else 'FAIL'} | {e} |" for l, _, k, e in rows]
    lines += ["", "Labels: PASS = EMULATOR evidence only. FAIL = keep as validate-only (DESIGNED-ONLY)."]
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines) + "\n")


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default="infra/terraform/emulator-probe")
    ap.add_argument("--out", default="docs/emulator/PROBE.md")
    a = ap.parse_args(argv)
    rows, err = probe(Path(a.dir))
    if rows is None:
        print("terraform init failed:\n" + err[-800:]); return 2
    write(rows, Path(a.out))
    for l, _, k, e in rows:
        print(("PASS " if k else "FAIL ") + l + ("  " + e if e else ""))
    return 0


if __name__ == "__main__":
    sys.exit(main())
