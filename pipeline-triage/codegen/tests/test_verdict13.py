"""Emulator track: the gates, the secret seeding and the packager rules."""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT / "scripts"), str(ROOT / "scripts" / "aws")]

import check_aws_slice  # noqa: E402
import check_verdict13  # noqa: E402
import package_submission  # noqa: E402
import seed_secrets  # noqa: E402


def write(root: Path, rel: str, text: str = "x") -> None:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def good_tree(root: Path) -> None:
    write(root, "README.md", "## AWS emulator IaC\n")
    write(root, "evidence-archive/d/MANIFEST.json", "{}")


def test_slice_gate_passes_on_the_repository():
    assert check_aws_slice.check(ROOT) == []


def test_slice_gate_rejects_bad_stack(tmp_path):
    write(tmp_path, "docs/emulator/PROBE.md", "| ECR repository | PASS |  |\n| VPC | FAIL | boom |\n")
    write(tmp_path, "infra/terraform/emulator/main.tf",
          'provider "aws" {\n  endpoints {\n    s3 = "x"\n  }\n}\n'
          'resource "aws_vpc" "v" {\n}\n'
          'resource "aws_ecr_repository" "r" {\n  name = "n"\n}\n'
          'locals {\n  a = "arn:aws:iam::123456789012:role/x"\n  d = "./designed-only"\n}\n')
    found = " ".join(check_aws_slice.check(tmp_path))
    for expected in ("endpoints", "aws_vpc.v: applied but not PASS", "immutable", "scan on push", "account id",
                     "designed-only"):
        assert expected in found


def test_seed_never_prints_or_passes_values(capsys):
    calls = []

    def runner(cmd):
        calls.append(cmd)
        value = Path(cmd[-1].removeprefix("file://")).read_text()
        calls.append(value)
        return 0, ""

    assert seed_secrets.seed(["triage/a"], runner=runner) == 0
    command, value = calls
    assert len(value) >= 32 and value not in command and value not in capsys.readouterr().out
    assert not Path(command[-1].removeprefix("file://")).exists()


def test_seed_dry_run_and_non_emulator_refusal(monkeypatch):
    def never(cmd):
        raise AssertionError("no command expected")

    assert seed_secrets.main(["--dry-run", "triage/a"], runner=never) == 0
    monkeypatch.delenv("AWS_ENDPOINT_URL", raising=False)
    assert seed_secrets.main(["triage/a"], runner=never) == 2


def test_verdict13_gate(tmp_path):
    good_tree(tmp_path)
    assert check_verdict13.check(tmp_path) == []
    row = "| bucket | `aws_s3_bucket.artifacts` | EMULATOR | evidence/emulator/terraform.log |\n"
    write(tmp_path, "docs/a.md", "**REAL**\n" + row)
    write(tmp_path, "x/terraform.tfstate")
    write(tmp_path, "ca.pem")
    found = " ".join(check_verdict13.check(tmp_path))
    for expected in ("REAL", "without an apply log", "terraform.tfstate", "ca.pem"):
        assert expected in found


def test_verdict13_accepts_a_proven_row(tmp_path):
    good_tree(tmp_path)
    write(tmp_path, "docs/a.md", "| b | `aws_s3_bucket.artifacts` | EMULATOR | evidence/emulator/terraform.log |\n")
    write(tmp_path, "evidence/emulator/terraform.log", "aws_s3_bucket.artifacts: Creation complete after 0s\n")
    assert check_verdict13.check(tmp_path) == []


def test_verdict13_needs_readme_section_and_manifest(tmp_path):
    write(tmp_path, "README.md", "nothing")
    found = " ".join(check_verdict13.check(tmp_path))
    assert "AWS emulator IaC" in found and "MANIFEST.json" in found


def test_packager_includes_evidence_and_excludes_state_and_keys():
    excluded = package_submission.excluded
    for keep in ("evidence/emulator/terraform.log", "evidence-archive/d/files/logs/m6.log",
                 "evidence-archive/d/MANIFEST.json"):
        assert not excluded(Path(keep)), keep
    for drop in ("infra/terraform/emulator/terraform.tfstate", "evidence/emulator/terraform.tfstate.backup",
                 "infra/terraform/emulator/.terraform/x", "a/prod.tfvars", "a/ca.pem",
                 "evidence-archive/d/emulator_credentials", "logs/other.log"):
        assert excluded(Path(drop)), drop


def test_only_run_identifiers_are_exempt_and_only_in_the_archive():
    line = '"traceId":"' + "0a1b" * 8 + '"'
    assert package_submission.scan_view(Path("evidence-archive/d/files/logs/a.log"), line) == ""
    assert package_submission.scan_view(Path("logs/a.log"), line) == line
    other = '"clientKey":"' + "0a1b" * 8 + '"'
    assert package_submission.scan_view(Path("evidence-archive/d/a.log"), other) == other
