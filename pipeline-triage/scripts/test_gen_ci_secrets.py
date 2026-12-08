"""scripts/ci/gen_ci_secrets.sh: masked before use, one value per generated secret, fed into the secret files."""
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts" / "secrets"))
import manifest  # noqa: E402
import triage_secrets as ts  # noqa: E402

SCRIPT = "scripts/ci/gen_ci_secrets.sh"
GENERATED = [e["name"] for e in manifest.local(manifest.load()) if e["source"] == "generated"]


def find_bash():
    """On Windows the bash of Git, not the WSL launcher in System32."""
    if os.name != "nt":
        return shutil.which("bash")
    git = shutil.which("git")
    found = [p / "bin" / "bash.exe" for p in Path(git).resolve().parents] if git else []
    return next((str(p) for p in found if p.is_file()), None)


class GenCiSecretsTest(unittest.TestCase):
    @unittest.skipUnless(find_bash() and shutil.which("openssl"), "needs bash and openssl")
    def test_every_generated_secret_is_masked_and_exported(self):
        with tempfile.TemporaryDirectory() as d:
            env_file = Path(d, "env")
            out = subprocess.run([find_bash(), SCRIPT], cwd=ROOT, capture_output=True, text=True, check=True,
                                 env={**os.environ, "GITHUB_ENV": env_file.as_posix()}).stdout
            pairs = dict(line.split("=", 1) for line in env_file.read_text(encoding="utf-8").split())
        self.assertEqual(sorted(GENERATED), sorted(pairs))
        self.assertEqual([f"::add-mask::{v}" for v in pairs.values()], out.split())
        self.assertEqual(len(pairs), len(set(pairs.values())))
        self.assertTrue(all(ts.strong(v) for v in pairs.values()))

    def test_secret_files_take_the_job_values(self):
        values = {name: ts.generate() for name in GENERATED}
        with tempfile.TemporaryDirectory() as d, mock.patch.dict(os.environ, values):
            store = Path(d, "secrets")
            ts.init(store, from_env=True)
            self.assertEqual(values, {n: (store / n).read_text(encoding="utf-8") for n in GENERATED})

    def test_a_missing_job_value_stops_the_run(self):
        with tempfile.TemporaryDirectory() as d, mock.patch.dict(os.environ):
            os.environ.pop(GENERATED[0], None)
            with self.assertRaises(ValueError):
                ts.init(Path(d, "secrets"), from_env=True)

    def test_workflows_generate_before_they_use(self):
        for name, jobs in (("ci.yml", 2), ("emulator-pipeline.yml", 1)):
            text = (ROOT / ".github" / "workflows" / name).read_text(encoding="utf-8")
            self.assertEqual(jobs, text.count(f"bash {SCRIPT}"), name)
            self.assertEqual(jobs, text.count("triage_secrets.py init --from-env"), name)


if __name__ == "__main__":
    unittest.main()
