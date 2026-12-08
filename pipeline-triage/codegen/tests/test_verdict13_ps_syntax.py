"""PowerShell scripts of the emulator pipeline parse, and the stages run in the required order."""
import re
import shutil
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
ORDER = ["guard", "emulator-start", "terraform", "seed-secrets", "test", "build", "scan", "push", "deploy", "smoke", "evidence"]


def test_both_pipelines_run_the_same_stages_in_order():
    ps = (ROOT / "scripts/emulator_pipeline.ps1").read_text(encoding="utf-8")
    sh = (ROOT / "scripts/emulator_pipeline.sh").read_text(encoding="utf-8")
    assert re.findall(r'^\s*Stage "([\w-]+)"', ps, re.M) == ORDER
    assert re.findall(r"^run ([\w-]+) stage_", sh, re.M) == ORDER


@pytest.mark.skipif(not shutil.which("powershell"), reason="Windows PowerShell not available")
@pytest.mark.parametrize("name", ["emulator_pipeline.ps1", "emulator_failure_demo.ps1"])
def test_powershell_parses(name):
    path = ROOT / "scripts" / name
    command = ("$e=$null; [void][System.Management.Automation.Language.Parser]::ParseFile("
               f"'{path}', [ref]$null, [ref]$e); $e | ForEach-Object {{ $_.Message }}; exit $e.Count")
    done = subprocess.run(["powershell", "-NoProfile", "-Command", command], capture_output=True, text=True, timeout=60)
    assert done.returncode == 0, done.stdout + done.stderr
