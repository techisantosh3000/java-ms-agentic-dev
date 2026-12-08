"""Reader for config/secrets.manifest.yaml (names only, no values)."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MANIFEST = ROOT / "config" / "secrets.manifest.yaml"


def local(entries):
    """The secrets of the local paths (`only` marks one that exists in the AWS design alone)."""
    return [e for e in entries if not e.get("only")]


def parse(line):
    name, owner, consumers, days, source, k8s, scope, purpose = line.strip()[2:].split(" ; ")
    k8s_object, k8s_key = k8s.split("/")
    entry = {"name": name, "owner": owner, "consumers": dict(c.split(">") for c in consumers.split(",") if c),
             "rotation_days": int(days), "source": source, "k8s_secret": k8s_object, "k8s_key": k8s_key,
             "purpose": purpose}
    if scope != "local":
        entry["only"] = scope
    return entry


def load(path=MANIFEST):
    entries = [parse(line) for line in Path(path).read_text(encoding="utf-8").splitlines()
               if line.strip().startswith("- ")]
    if not entries:
        raise ValueError(f"no secret entries in {path}")
    return entries
