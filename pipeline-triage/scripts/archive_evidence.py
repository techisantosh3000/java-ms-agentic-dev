"""Copy existing evidence into evidence-archive/<label>/ with a plain-text SHA-256 manifest.
Copied text files are masked (secret-looking literals replaced); the manifest keeps the hash of the ORIGINAL.
Read-only on sources. Never overwrites an existing archive. Does not read .env."""
from __future__ import annotations
import argparse, datetime, hashlib, json, re, shutil, subprocess, sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import package_submission as P  # noqa: E402

DEFAULT_GLOBS = [
    "docs/evidence/**/*", "docs/**/live-run.md", "docs/aws/**/*.md",
    "logs/**/*.log", "dist/*.log", "dist/**/*.json", "evidence/**/*",
    "**/*m4*.log", "**/*m5*.log", "**/*m6*.log", "**/*M4*.log", "**/*M5*.log", "**/*M6*.log",
]
SKIP_PARTS = {".git", "node_modules", "target", ".terraform", "evidence-archive", "__pycache__", ".run"}
TEXT_SUFFIXES = {".log", ".md", ".txt", ".json", ".yml", ".yaml", ".csv", ".xml", ".html", ".ps1", ".py", ".sh"}
MAX_BYTES = 20 * 1024 * 1024


def _skip(p: Path, root: Path) -> bool:
    rel = p.relative_to(root)
    if set(rel.parts) & SKIP_PARTS or p.name.startswith(".env"):
        return True
    return p.suffix.lower() in {".zip", ".jar", ".pem", ".key", ".tfstate"}


def collect(root: Path, globs: list[str]) -> list[Path]:
    seen: dict[str, Path] = {}
    for g in globs:
        for p in root.glob(g):
            if p.is_file() and not _skip(p, root) and p.stat().st_size <= MAX_BYTES:
                seen[str(p.relative_to(root))] = p
    return [seen[k] for k in sorted(seen)]


def sha256(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def _is_pass(text: str) -> bool:
    return "RESULT: PASS" in text or ("SMOKE TEST PASS" in text and "TRACE PASS" in text)


def m6_pass(files: list[Path]) -> list[str]:
    out = []
    for p in files:
        if "m6" in p.name.lower() or p.name.lower() == "live-run.md":
            try:
                if _is_pass(p.read_text(errors="ignore")):
                    out.append(p.name)
            except OSError:
                pass
    return out


def commit(root: Path) -> str:
    try:
        return subprocess.run(["git", "rev-parse", "HEAD"], cwd=root, capture_output=True,
                              text=True, timeout=10).stdout.strip() or "unknown"
    except Exception:
        return "unknown"


def mask_copy(p: Path) -> int:
    """Mask secret-looking literals in a copied text file; returns the number masked."""
    if p.suffix.lower() not in TEXT_SUFFIXES:
        return 0
    text = p.read_text(encoding="utf-8", errors="replace")
    new, n = P.mask_secrets(text)
    if n and new != text:
        p.write_text(new, encoding="utf-8")
    return n


def write_manifest(dest: Path, label: str, created: str, commit_id: str, passes: list[str],
                   entries: list[dict]) -> None:
    lines = [f"label: {label}", f"created: {created}", f"git_commit: {commit_id}",
             f"file_count: {len(entries)}",
             f"m6_pass_files: {', '.join(passes) if passes else 'NONE FOUND'}",
             "hash_of: original file before masking", "", "# sha256  bytes  masked  path"]
    lines += [f"{e['sha256']}  {e['bytes']}  {e['masked']}  {e['path']}" for e in entries]
    (dest / "MANIFEST.txt").write_text("\n".join(lines) + "\n")


def write_readme(dest: Path, label: str, commit_id: str, passes: list[str], entries: list[dict]) -> None:
    lines = [f"# Evidence archive {label}", "",
             f"Files: {len(entries)}. Commit: {commit_id}.",
             "These are the results of the Docker Compose / local runs recorded before the move to the AWS emulator.",
             "Labels: LOCAL. Nothing here is REAL AWS. Secret-looking literals in copied logs are masked.", "",
             f"M6 PASS logs: {', '.join(passes) if passes else 'NONE FOUND'}", "",
             "Hashes are in MANIFEST.txt (sha256 of each original file)."]
    (dest / "README.md").write_text("\n".join(lines) + "\n")


def archive(root: Path, label: str, globs: list[str]) -> tuple[int, str]:
    dest = root / "evidence-archive" / label
    if dest.exists():
        return 2, f"{dest} already exists; refusing to overwrite. Choose another --label."
    files = collect(root, globs)
    if not files:
        return 1, "No evidence files found. Nothing archived."
    entries = []
    for p in files:
        rel = p.relative_to(root)
        t = dest / "files" / rel
        t.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(p, t)
        orig = sha256(p)
        if sha256(t) != orig:
            return 3, f"copy verification failed for {rel}"
        masked = mask_copy(t)
        entries.append({"path": str(rel).replace("\\", "/"), "bytes": p.stat().st_size,
                        "sha256": orig, "masked": masked})
    passes = m6_pass(files)
    cid = commit(root)
    write_manifest(dest, label, datetime.datetime.now(datetime.timezone.utc).isoformat(), cid, passes, entries)
    write_readme(dest, label, cid, passes, entries)
    return 0, f"Archived {len(entries)} files to {dest}. M6 PASS: {', '.join(passes) or 'NONE FOUND'}"


def reindex(root: Path, label: str) -> tuple[int, str]:
    """Upgrade an existing archive: plain-text manifest, masked copies, fresh M6 PASS list. Copies nothing new."""
    dest = root / "evidence-archive" / label
    old = dest / "MANIFEST.json"
    txt = dest / "MANIFEST.txt"
    if not (old.exists() or txt.exists()):
        return 1, f"No manifest found in {dest}."
    meta = {"label": label, "created": "unknown", "git_commit": "unknown"}
    hashes: dict[str, tuple[str, int]] = {}
    if old.exists():
        m = json.loads(old.read_text())
        meta.update({k: m.get(k, meta[k]) for k in meta})
        hashes = {e["path"]: (e["sha256"], e["bytes"]) for e in m.get("files", [])}
    else:
        for line in txt.read_text().splitlines():
            if line.startswith("created:"):
                meta["created"] = line.split(":", 1)[1].strip()
            elif line.startswith("git_commit:"):
                meta["git_commit"] = line.split(":", 1)[1].strip()
            elif re.match(r"^[0-9a-f]{64}  ", line):
                h, b, _mk, path = line.split("  ", 3)
                hashes[path] = (h, int(b))
    entries, files = [], []
    base = dest / "files"
    for p in sorted(x for x in base.rglob("*") if x.is_file()):
        rel = str(p.relative_to(base)).replace("\\", "/")
        h, b = hashes.get(rel, ("unknown" + "0" * 57, p.stat().st_size))
        entries.append({"path": rel, "bytes": b, "sha256": h, "masked": mask_copy(p)})
        files.append(p)
    passes = m6_pass(files)
    write_manifest(dest, label, meta["created"], meta["git_commit"], passes, entries)
    write_readme(dest, label, meta["git_commit"], passes, entries)
    if old.exists():
        old.unlink()
    masked = sum(e["masked"] for e in entries)
    return 0, f"Reindexed {label}: {len(entries)} files, {masked} literal(s) masked. M6 PASS: {', '.join(passes) or 'NONE FOUND'}"


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=".")
    ap.add_argument("--label", default=datetime.date.today().isoformat() + "-compose")
    ap.add_argument("--glob", action="append", help="extra glob (repeatable)")
    ap.add_argument("--require-m6", action="store_true", help="fail unless an M6 PASS file is archived")
    ap.add_argument("--reindex", action="store_true",
                    help="upgrade the archive named by --label (text manifest, masked copies)")
    a = ap.parse_args(argv)
    root = Path(a.root).resolve()
    if a.reindex:
        rc, msg = reindex(root, a.label)
        print(msg)
        return rc
    rc, msg = archive(root, a.label, DEFAULT_GLOBS + (a.glob or []))
    print(msg)
    if rc == 0 and a.require_m6 and "NONE FOUND" in msg:
        print("No M6 PASS file archived.")
        return 4
    return rc


if __name__ == "__main__":
    sys.exit(main())
