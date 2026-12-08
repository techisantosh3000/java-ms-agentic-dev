#!/usr/bin/env python3
"""Build ONE submission zip with all M1-M6 artifacts for Verdict AI (single .zip, max 20 MB, no build output, no secrets).

  python scripts/package_submission.py                       # -> dist/pipeline-triage-submission-<date>.zip
  python scripts/package_submission.py --bodhi my-workflow.json --run-id <bodhi run id>
  python scripts/package_submission.py --dry-run             # list what would be included, write nothing

What it does
  1. Collects project files (git tracked + new, honouring .gitignore), minus .env, tfstate, tfvars, target/, node_modules, caches, jars.
  2. Adds only the NEWEST live evidence logs (M5 deploy, M6 live) and a token-usage report under evidence/.
  3. Scans every included text file for real secret formats (API keys, private keys); refuses to zip if found.
  4. Writes SUBMISSION.md at the zip root: milestone-to-path map (found / missing), gate results parsed from docs/checkpoints,
     unit-test and coverage numbers read from target/ when present, known gaps. Nothing is invented: missing things are listed as missing.
  5. Fails if the zip is over the limit and shows the biggest files.
"""
from __future__ import annotations

import argparse
import datetime as dt
import fnmatch
import re
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TOP = "pipeline-triage"
EXCLUDE_DIRS = {".run", "logs", ".git", ".venv", "venv", "node_modules", "target", ".terraform", "__pycache__", ".idea", ".vscode", ".gradle", ".mvn-cache"}
EXCLUDE_TOP = {"dist", "build"}  # any logs/ folder is skipped; only the newest evidence logs are added separately
EXCLUDE_FILES = [".env", ".env.local", "*.tfstate", "*.tfstate.*", "terraform.tfvars", "*.auto.tfvars", "*.pyc", "*.class", "*.jar",
                 "*.war", "*.tfstate*", "*.tfvars", "emulator_credentials", "ca.pem", "*.pem", "*.key", "*.p12", "*.jks", ".DS_Store", "Thumbs.db", "settings.local.json", "*.zip", "selftest.log", "*.log"]
# Pattern text is assembled from fragments so this file never contains a literal that looks like a key
# (external scanners flag literals such as the key prefixes below).
def _p(*parts: str) -> "re.Pattern[str]":
    return re.compile("".join(parts))


SECRET_PATTERNS = {
    "Anthropic API key": _p("sk", "-ant-[A-Za-z0-9_\\-]{20,}"),
    "OpenAI-style key": _p("\\bsk", "-[A-Za-z0-9]{32,}\\b"),
    "AWS access key id": _p("\\bAK", "IA[0-9A-Z]{16}\\b"),
    "GitHub token": _p("\\bgh[pousr]", "_[A-Za-z0-9]{36,}\\b"),
    "Slack token": _p("\\bxox[abpr]", "-[A-Za-z0-9\\-]{10,}"),
    "Google API key": _p("\\bAI", "za[0-9A-Za-z_\\-]{35}\\b"),
    "Private key block": _p("-----BEGIN (?:RSA |EC |OPENSSH |DSA |)", "PRIVATE", " KEY-----"),
}
TEXT_EXT = {".log", ".md", ".txt", ".yml", ".yaml", ".json", ".xml", ".java", ".py", ".ps1", ".sh", ".tf", ".properties", ".csv", ".html", ".sql", ".feature", ".env", ".toml", ".cfg", ".conf", ".js", ".jsx", ".ts", ".tsx", ".mjs", ".cjs", ".kt", ".kts", ".gradle", ".tfvars", ".hcl", ".tpl", ".ini", ".bat", ".cmd", ".example", ".sample", ".template", ".env", ""}

# The same sentence as in README.md and docs/PROVENANCE.md (checked by scripts/test_provenance.py).
PROVENANCE = ("Tools used: Claude Code, the Antigravity advisor and local generator scripts. Not available: Slingshot "
              "(used as prompt templates), Backlog.ai (emulated locally), Jira (not reachable).")

MILESTONES = {
    "M1 Design and backlog": [
        "docs/01-problem-statement.md", "docs/02-domain-model.md", "docs/03-c4-architecture.md", "docs/04-data-storage.md",
        "docs/05-security.md", "docs/06-design-patterns.md", "api/openapi", "api/asyncapi/triage-events.yaml", "backlog/jira-import.csv", "backlog/BACKLOG.md"],
    "M2 Core implementation": [
        "pom.xml", "triage-common", "ingestion-service", "incident-service", "diagnosis-service", "remediation-service", "notification-service", "api-gateway"],
    "M3 Kafka and resilience": [
        "triage-common/src/main/java/com/publicissapient/triage/common/messaging", "codegen/prompts/14-m3-resilience.md"],
    "M4 Testing": [
        "docs/test-scenarios.md", "evidence/m4-verify-*.log", "incident-service/src/test", "diagnosis-service/src/test", "ingestion-service/src/test", "api-gateway/src/test"],
    "M5 Containers, IaC, CI/CD, deploy": [
        "docker-compose.yml", "k8s", "infra/terraform", ".github/workflows/ci.yml", "scripts/deploy-local.ps1", "scripts/smoke_test.py", "evidence/m5-deploy-*.log"],
    "M6 Observability and docs": [
        "infra/observability", "docs/07-architecture-final.md", "docs/ENDPOINTS.md", "README.md", "evidence/m6-live-*.log",
        "docs/evidence/live-run.md"],
    "AI toolchain and process": [
        "CLAUDE.md", "AGENTS.md", ".claude", "codegen/prompts", "codegen/contract.md", "codegen/usage.csv", "docs/STATUS.md", "docs/LESSONS.md", "SETUP.md", "LICENSE.md"],
    "Bodhi workflow (Gen AI)": ["bodhi/pipeline-failure-triage.workflow.json", "docs/BODHI_WORKFLOW.md"],
}


def excluded(rel: Path) -> bool:
    parts = rel.parts
    # Saved evidence is part of the submission, including its logs and logs/ folders.
    evidence = parts[0] == "evidence-archive" or parts[:2] == ("evidence", "emulator")
    dirs = EXCLUDE_DIRS - {"logs"} if evidence else EXCLUDE_DIRS
    if parts[0] in EXCLUDE_TOP or set(parts[:-1]) & dirs or parts[-1] in dirs:
        return True
    return any(fnmatch.fnmatch(parts[-1], pat) for pat in EXCLUDE_FILES if not (evidence and pat == "*.log"))


# Run identifiers in the sealed evidence archive that look like secrets but are not. Only these exact shapes.
_RUN_IDS = re.compile(r'"(?:traceId|spanId)":"[0-9a-f]{16,32}"'
                      r'|"correlationId":"[a-z]{2,8}-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"'
                      r'|\baws_iam_access_key\.\w+: (?:Creating|Refreshing state)\.\.\.')


def scan_view(rel: Path, text: str) -> str:
    """The text the secret rules judge. Everything outside evidence-archive/ is judged unchanged."""
    return _RUN_IDS.sub("", text) if rel.parts[0] == "evidence-archive" else text


def collect(root: Path) -> list[Path]:
    """Project files relative to root. Uses git when available so .gitignore is honoured."""
    files: list[Path] = []
    if (root / ".git").exists():
        try:
            out = subprocess.run(["git", "-C", str(root), "ls-files", "-co", "--exclude-standard", "-z"], capture_output=True, check=True).stdout
            files = [Path(p) for p in out.decode("utf-8", "replace").split("\0") if p]
        except (OSError, subprocess.CalledProcessError):
            files = []
    if not files:
        files = [p.relative_to(root) for p in root.rglob("*") if p.is_file()]
    return sorted(p for p in files if (root / p).is_file() and not excluded(p))


def newest(root: Path, pattern: str) -> Path | None:
    cand = sorted((root / "logs").glob(pattern), key=lambda p: p.stat().st_mtime) if (root / "logs").is_dir() else []
    return cand[-1] if cand else None


IGNORE_MARKER = "secret-scan:ignore"


def mask(text: str) -> str:
    return text[:6] + "..." + text[-2:] if len(text) > 10 else "***"


def scan_secrets(root: Path, files: list[Path], allow: list[str] | None = None) -> list[str]:
    """Report secret-looking strings with file:line. Skipped: lines marked `secret-scan:ignore`, well-known documentation
    examples (anything containing EXAMPLE, e.g. AWS documentation sample keys) and files matching an --allow glob."""
    hits = []
    for rel in files:
        if any(fnmatch.fnmatch(rel.as_posix(), g) for g in (allow or [])):
            continue
        p = root / rel
        if p.suffix.lower() not in TEXT_EXT or p.stat().st_size > 1_000_000:
            continue
        try:
            lines = p.read_text(encoding="utf-8", errors="ignore").splitlines()
        except OSError:
            continue
        for n, line in enumerate(lines, 1):
            if IGNORE_MARKER in line:
                continue
            for name, rx in SECRET_PATTERNS.items():
                for m in rx.finditer(line):
                    if "EXAMPLE" in m.group(0).upper():
                        continue
                    hits.append(f"{rel.as_posix()}:{n}: looks like a {name} ({mask(m.group(0))})")
    return hits


MASK_REPORT: dict[str, int] = {}
MASKED = "***MASKED***"
_KW = r"(?:password|passwd|pwd|passphrase|secret|token|api[_-]?key|access[_-]?key|private[_-]?key|credentials?|bearer|jwt|authorization|auth[_-]?key)"
_NAME = r"(?:[\w.\-]{0,40}" + _KW + r"[\w.\-]{0,40})"
# A value counts as a pure reference (not a literal) only when it STARTS like one. A literal hidden inside a
# default (${X:-abc}, getenv("X", "abc")) is handled by the default-value rules below.
_REF_START = ("${", "$(", "{{", "%(", "<", "var.", "random_", "data.", "aws_", "file(", "process.env", "secrets.", "env.", "local.", "module.")
_SAFE_VALUES = {"true", "false", "none", "null", "password", "secret", "token", "string", "changeme", "change-me", "required", "optional", "yes", "no", "on", "off", "***", "xxx"}
_QUOTED = re.compile(r"(?i)(" + _NAME + r"[\"']?\s*[:=]\s*)([\"'])([^\"'\n]{3,})\2")
# After "=" the value must be on the same line (an empty NAME= in an env file must not swallow the next line);
# after ":" YAML allows it on the following line.
_BARE = re.compile(r"(?im)^(\s*(?:-\s*)?" + _NAME + r"\s*(?:=[ \t]*|:\s*))([^\s\"'#{$<][^\s#]{2,})\s*$")
_JWT = re.compile(r"\beyJ[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]*")
_BEARER = re.compile(r"(?i)\bBearer\s+(?=[A-Za-z0-9._\-]*[\d._\-])[A-Za-z0-9._\-]{8,}")
_BEARER_CALL = re.compile(r"(?i)(\b(?:setBearerAuth|bearerAuth|bearerToken|withBearer|setBasicAuth)\(\s*)\"([^\"\n]{3,})\"")
# Credentials passed by position, to a *Creds / *Credentials / SigV4Signer constructor or a .credentials() call.
_CREDS_CALL = re.compile(r"((?:\bnew\s+[\w.]*(?:Creds|Credentials|SigV4Signer)\w*|\.credentials)\()([^()\n]*)\)")
_STRING_ARG = re.compile(r"\"([^\"\n]{3,})\"")
_REGION = re.compile(r"[a-z]{2}(?:-[a-z]+)+-\d")
_AUTH_HDR = re.compile(r"(?i)([\"']Authorization[\"']\s*[,:=]\s*)([\"'])([^\"'\n+]{8,})\2")
_SHELL_DEFAULT = re.compile(r"(?i)(\$\{[^}:\n]*" + _KW + r"[^}:\n]*(?::-|:=|-|:(?![?\-=])))([^}\n]+)\}")
_ENV_LINE = re.compile(r"(?i)(getenv|environ|get_env|getProperty|process\.env|System\.get|env\()")
_ENV_DEFAULT = re.compile(r"(,\s*|\bor\s+|\|\|\s*|\?\?\s*)([\"'])([^\"'\n]{3,})\2")
_SQL_PASSWORD = re.compile(r"(?i)(\bPASSWORD\s+')([^'\n]+)'")
_TF_DEFAULT = re.compile(r"(?is)(variable\s+\"[^\"]*" + _KW + r"[^\"]*\"\s*\{[^{}]*?default\s*=\s*)\"([^\"\n]+)\"")
_LONG_LITERAL = re.compile(r"([\"'])([A-Za-z0-9+/=_\-]{20,})\1")
_KW_LINE = re.compile(r"(?i)(?:token|secret|passw|api[_-]?key|bearer|authorization|credential|jwt)")


def _literal_ok(value: str) -> bool:
    v = value.strip()
    return ((not v) or v.lower() in _SAFE_VALUES or MASKED in v or v.startswith(_REF_START)
            or v.lower() in {"bearer", "basic"} or bool(re.match(r"(?i)[\w.]*(?:getenv|environ|process\.env|System\.get)", v)))


# --- Code references that look like assignments. Each exemption is narrow, depends on the file type where it can, and
# scripts/test_secret_hygiene.py proves that a real literal next to it is still found.
_CODE_EXT = {".java", ".kt", ".py", ".js", ".jsx", ".ts", ".tsx", ".mjs", ".cjs", ".html"}
_ENV_NAME = re.compile(r"[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+")                # the NAME of an environment variable
_URL_PATH = re.compile(r"(?:/[a-z][a-z0-9\-]{0,30}){1,6}/?")             # a route such as /oauth2/authorization/x
_VARIABLE = re.compile(r"(?:Bearer )?\$\{?[A-Za-z_]\w*\}?")                # shell or PowerShell variable
_SEMVER = re.compile(r"[\^~<>= ]*\d+\.\d+\.\d+[\w.\-+ |^~<>=]*")
_HEADER_NAME = re.compile(r"Content-Type|Accept|Authorization|X(?:-[A-Z][A-Za-z]*)+")
_PLAIN_SETTING = re.compile(r"(?i)(?:[_\-](?:uri|url)|audiences?|grant-type)[\"']?\s*[:=]\s*$")
_HCL_CALL = re.compile(r"(?:sha256|substr|jsonencode|base64encode)\(")
_TF_LABEL = re.compile(r'\s*(?:resource|data|variable|output|module)\s+"')


def _bare_is_code(name: str, value: str, suffix: str) -> bool:
    """An unquoted right-hand side that cannot be a string literal in this kind of file."""
    quoted = re.search(r"[\"']", value)
    if re.search(r"_FILE\s*[:=]\s*$", name) and re.fullmatch(r"/run/secrets/[A-Z0-9_]+", value):
        return True  # where a secret file is mounted
    if suffix in _CODE_EXT:
        strings = re.findall(r"[\"']([^\"']*)[\"']", value)
        return (not quoted or value.startswith("re.compile(")
                or (bool(strings) and all(_ENV_NAME.fullmatch(x) for x in strings)))
    if suffix == ".tf":
        return not quoted or (bool(_HCL_CALL.match(value)) and "${" in value)
    if suffix in {".yml", ".yaml", ".properties"} and _PLAIN_SETTING.search(name):
        return "@" not in value and "?" not in value  # a URL without credentials, or a public setting
    return False


def _quoted_is_code(prefix: str, value: str, suffix: str) -> bool:
    if _VARIABLE.fullmatch(value) or _ENV_NAME.fullmatch(value):
        return True
    if suffix in _CODE_EXT and re.match(r"\s*\+", value):  # the code between two strings that are concatenated
        return True
    if suffix == ".sql" and prefix.rstrip().endswith(":"):  # psql variable interpolation :'name'
        return bool(re.fullmatch(r"[a-z_][a-z0-9_]*", value))
    if suffix == ".json" and _SEMVER.fullmatch(value):  # dependency versions in lock files
        return True
    return suffix in _CODE_EXT | {".md"} and "credentials" in prefix.lower() and value in {"include", "same-origin", "omit"}


def mask_secrets(text: str, hits: list | str | None = None, suffix: str = "") -> tuple[str, int]:
    """Replace secret-looking literals with a marker. Used on the COPY that goes into the zip; source files are never changed.
    When `hits` is a list it receives (line_number, rule) for each literal, never the value. `suffix` (also accepted as
    the second argument) is the file type; without it the strictest rules apply."""
    if isinstance(hits, str):
        suffix, hits = hits, None
    suffix = suffix.lower()
    count = 0

    def rec(rule, m, txt):
        nonlocal count
        count += 1
        if hits is not None:
            hits.append((txt.count("\n", 0, m.start()) + 1, rule))

    def run(rx, rule, build):
        nonlocal text
        cur = text

        def f(m):
            out = build(m)
            if out is None:
                return m.group(0)
            rec(rule, m, cur)
            return out
        text = rx.sub(f, cur)

    run(_QUOTED, "name = literal", lambda m: None if _literal_ok(m.group(3)) or _quoted_is_code(m.group(1), m.group(3), suffix)
        else f"{m.group(1)}{m.group(2)}{MASKED}{m.group(2)}")
    run(_BARE, "name: literal", lambda m: None if _literal_ok(m.group(2)) or _bare_is_code(m.group(1), m.group(2), suffix)
        else f"{m.group(1)}{MASKED}")
    run(_SHELL_DEFAULT, "${VAR:-literal} default", lambda m: None if _literal_ok(m.group(2)) else f"{m.group(1)}{MASKED}}}")
    if suffix == ".sql":
        run(_SQL_PASSWORD, "sql password literal", lambda m: None if _literal_ok(m.group(2)) else f"{m.group(1)}{MASKED}'")
    run(_TF_DEFAULT, "terraform default", lambda m: None if _literal_ok(m.group(2)) else f'{m.group(1)}"{MASKED}"')
    run(_BEARER_CALL, "bearer call literal", lambda m: None if _literal_ok(m.group(2)) else f'{m.group(1)}"{MASKED}"')
    def creds(m):
        def arg(a):
            v = a.group(1)
            return a.group(0) if _literal_ok(v) or _REGION.fullmatch(v) or _ENV_NAME.fullmatch(v) else f'"{MASKED}"'
        args = _STRING_ARG.sub(arg, m.group(2))
        return None if args == m.group(2) else f"{m.group(1)}{args})"

    run(_CREDS_CALL, "positional credential literal", creds)
    run(_AUTH_HDR, "Authorization literal", lambda m: None if _literal_ok(m.group(3)) or _VARIABLE.fullmatch(m.group(3))
        or _HEADER_NAME.fullmatch(m.group(3)) else f"{m.group(1)}{m.group(2)}{MASKED}{m.group(2)}")
    run(_JWT, "jwt", lambda m: MASKED)
    run(_BEARER, "bearer", lambda m: "Bearer " + MASKED)

    out_lines = []
    for ln, line in enumerate(text.split("\n"), 1):
        if _KW_LINE.search(line) and MASKED not in line:
            if _ENV_LINE.search(line):
                def d(m, ln=ln):
                    nonlocal count
                    if _literal_ok(m.group(3)) or _ENV_NAME.fullmatch(m.group(3)):
                        return m.group(0)
                    count += 1
                    if hits is not None:
                        hits.append((ln, "env lookup with literal default"))
                    return f"{m.group(1)}{m.group(2)}{MASKED}{m.group(2)}"
                line = _ENV_DEFAULT.sub(d, line)
            if MASKED not in line and not (suffix == ".tf" and _TF_LABEL.match(line)):
                def lg(m, ln=ln):
                    nonlocal count
                    v = m.group(2)
                    if (not (re.search(r"\d", v) and re.search(r"[A-Za-z]", v)) or v.lower().startswith(("sha", "http"))
                            or _ENV_NAME.fullmatch(v) or _URL_PATH.fullmatch(v)):
                        return m.group(0)
                    count += 1
                    if hits is not None:
                        hits.append((ln, "long token-like literal"))
                    return f"{m.group(1)}{MASKED}{m.group(1)}"
                line = _LONG_LITERAL.sub(lg, line)
        out_lines.append(line)
    text = "\n".join(out_lines)

    cur = text

    def known(m):  # documentation sample keys count too: scanners flag them, so build them at run time
        nonlocal count
        count += 1
        if hits is not None:
            hits.append((cur.count("\n", 0, m.start()) + 1, "key-shaped value"))
        return MASKED

    for rx in SECRET_PATTERNS.values():
        text = rx.sub(known, text)
    return text, count


def audit_zip(path: Path) -> list[str]:
    """Re-open the finished zip and look again with the same rules. Anything found here would reach the reviewer."""
    found = []
    with zipfile.ZipFile(path) as z:
        for info in z.infolist():
            if info.is_dir() or info.file_size > 1_000_000:
                continue
            if Path(info.filename).suffix.lower() not in TEXT_EXT:
                continue
            h: list = []
            mask_secrets(z.read(info).decode("utf-8", errors="ignore"), h, Path(info.filename).suffix)
            for ln, rule in h:
                found.append(f"{info.filename}:{ln}: {rule}")
    return found


def gate_results(root: Path) -> list[tuple[str, int, int, int]]:
    rows = []
    for m in ("M1", "M2", "M3", "M4", "M5", "M6"):
        f = root / "docs" / "checkpoints" / f"{m}.md"
        if not f.exists():
            continue
        p = fl = nr = 0
        for line in f.read_text(encoding="utf-8", errors="ignore").splitlines():
            if not line.startswith("|") or set(line.replace("|", "").strip()) <= set("-: "):
                continue
            cells = [c.strip().strip("*").upper() for c in line.strip("|").split("|")]
            if any(c == "PASS" or c.startswith("PASS ") for c in cells):
                p += 1
            elif any(c == "FAIL" or c.startswith("FAIL ") for c in cells):
                fl += 1
            elif any(c == "NOT RUN" or c == "INCONCLUSIVE" for c in cells):
                nr += 1
        rows.append((m, p, fl, nr))
    return rows


def test_and_coverage(root: Path) -> list[str]:
    lines = []
    total = fails = errs = skipped = 0
    found = False
    for rep in root.glob("*/target/surefire-reports/*.txt"):
        m = re.search(r"Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)", rep.read_text(encoding="utf-8", errors="ignore"))
        if m:
            found = True
            t, f, e, s = map(int, m.groups())
            total += t; fails += f; errs += e; skipped += s
    lines.append(f"- Unit and integration tests (surefire/failsafe reports found locally): {total} run, {fails} failures, {errs} errors, {skipped} skipped" if found
                 else "- Test reports: not found locally (run `mvn -B verify` to produce them); gate reports below list the results")
    for csv in sorted(root.glob("*/target/site/jacoco/jacoco.csv")):
        cov = miss = 0
        for row in csv.read_text(encoding="utf-8", errors="ignore").splitlines()[1:]:
            c = row.split(",")
            if len(c) > 4 and c[3].isdigit() and c[4].isdigit():
                miss += int(c[3]); cov += int(c[4])
        if cov + miss:
            lines.append(f"- JaCoCo instruction coverage {csv.parts[-5]}: {100 * cov / (cov + miss):.1f}%")
    return lines


def exists_pattern(root: Path, arcset: set[str], pattern: str) -> bool:
    if pattern.startswith("evidence/"):
        return any(fnmatch.fnmatch(a, pattern) for a in arcset)
    p = root / pattern
    if p.is_dir():
        return any(a.startswith(pattern.rstrip("/") + "/") for a in arcset)
    return pattern in arcset


def token_report(root: Path) -> str | None:
    runner = root / "codegen" / "claude_runner.py"
    if not runner.exists() or not (root / "codegen" / "usage.csv").exists():
        return None
    try:
        r = subprocess.run([sys.executable, str(runner), "--report"], capture_output=True, text=True, timeout=60, cwd=root)
        return r.stdout.strip() or None
    except (OSError, subprocess.TimeoutExpired):
        return None


def manifest(root: Path, arcnames: set[str], bodhi: str | None, run_id: str | None) -> str:
    today = dt.date.today().isoformat()
    out = [f"# Submission: Pipeline Failure Triage Platform ({today})", "",
           "Event-driven Java 21 / Spring Boot 3.5 microservices that ingest data-pipeline failures, de-duplicate them into incidents, "
           "diagnose the root cause (known fix, rules, LLM with fallback), remediate with approval gates and notify. "
           "Start with `README.md` (diagrams, folder map, how to run) and `SETUP.md`.", "",
           "## Where each milestone lives", "", "| Milestone | Artifact | In this zip |", "|---|---|---|"]
    missing = []
    for ms, paths in MILESTONES.items():
        for path in paths:
            ok = exists_pattern(root, arcnames, path)
            out.append(f"| {ms} | `{path}` | {'yes' if ok else '**missing**'} |")
            if not ok:
                missing.append(f"{ms}: {path}")
    out += ["", "## Provenance", "", f"{PROVENANCE} Details: `docs/PROVENANCE.md`."]
    out += ["", "## Milestone gate results (docs/checkpoints)", ""]
    gates = gate_results(root)
    if gates:
        out += ["| Milestone | PASS | FAIL | NOT RUN or INCONCLUSIVE |", "|---|---|---|---|"] + [f"| {m} | {p} | {f} | {n} |" for m, p, f, n in gates]
    else:
        out.append("No gate reports found.")
    out += ["", "## Tests and coverage", ""] + test_and_coverage(root)
    out += ["", "## Evidence", "", "- `evidence/` holds the newest live logs (M5 deploy and smoke test, M6 targets, credentials and Jaeger trace) and the token-usage report.",
            "- Dev-only accounts (viewer, engineer, admin, machine client) are listed in `docs/ENDPOINTS.md`; their secrets are generated locally and are not in this archive.",
            "- Run locally: `.\\scripts\\up.ps1` (Docker Compose) or `.\\scripts\\deploy-local.ps1` (Rancher Desktop k3s); API explorer: `.\\scripts\\explorer.ps1`."]
    if bodhi:
        out += ["", "## Bodhi workflow", "", f"- Workflow artefact: `bodhi/{Path(bodhi).name}`"] + ([f"- Workflow run ID: `{run_id}`"] if run_id else [])
    if MASK_REPORT:
        out += ["", "## Secret masking", "",
                f"- {sum(MASK_REPORT.values())} secret-like literal(s) in {len(MASK_REPORT)} file(s) are replaced by `{MASKED}` in this archive only; the project sources keep environment-driven configuration and local-only dev values. Files: "
                + ", ".join(f"`{f}` ({n})" for f, n in sorted(MASK_REPORT.items())[:30]) + (" ..." if len(MASK_REPORT) > 30 else "")]
    out += ["", "## Known gaps (generated automatically)", ""]
    out += [f"- Missing from this zip: {m}" for m in missing] or ["- None of the listed artifacts are missing."]
    if not bodhi:
        out.append("- No Bodhi Workflow Builder artefact included.")
    elif not run_id:
        out.append("- Bodhi workflow included but no run ID yet (pass --run-id or write bodhi/run-id.txt).")
    return "\n".join(out) + "\n"


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", help="output zip (default dist/pipeline-triage-submission-<date>.zip)")
    ap.add_argument("--max-mb", type=float, default=20.0)
    ap.add_argument("--bodhi", help="Bodhi workflow export file to include under bodhi/")
    ap.add_argument("--run-id", help="Bodhi workflow run id to record in SUBMISSION.md")
    ap.add_argument("--no-mask", action="store_true", help="do not mask secret-like literals in the zipped copy (default: mask; sources are never modified)")
    ap.add_argument("--allow", action="append", default=[], metavar="GLOB", help="skip the secret scan for files matching this glob, e.g. '**/LogRedactorTest.java' (repeatable)")
    ap.add_argument("--allow-masks", action="store_true", help="package even though the source needs masking (gate: source needs zero masks)")
    ap.add_argument("--explain", action="store_true", help="list file:line and rule of every secret-like literal in the SOURCE (values are never printed), then exit")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--root", default=str(ROOT))
    a = ap.parse_args(argv)
    root = Path(a.root)
    if not a.bodhi:  # default: the generated workflow, if present
        d = root / "bodhi" / "pipeline-failure-triage.workflow.json"
        if d.is_file():
            a.bodhi = str(d)
    if not a.run_id:
        rf = root / "bodhi" / "run-id.txt"
        if rf.is_file():
            a.run_id = rf.read_text(encoding="utf-8").strip() or None
    files = collect(root)
    if a.explain:
        total = 0
        for rel in files:
            src = root / rel
            if src.suffix.lower() in TEXT_EXT and src.stat().st_size <= 1_000_000:
                h: list = []
                mask_secrets(src.read_text(encoding="utf-8", errors="ignore"), h, src.suffix)
                for ln, rule in h:
                    print(f"{rel.as_posix()}:{ln}: {rule}")
                    total += 1
        print(f"{total} secret-like literal(s) in source")
        return 0
    extra: dict[str, bytes | Path] = {}
    for pat in ("m4-verify-*.log", "m5-deploy-*.log", "m6-live-*.log"):
        n = newest(root, pat)
        if n:
            extra[f"evidence/{n.name}"] = n
    usage = root / "codegen" / "usage.csv"  # token log is evidence even when .gitignore hides it
    if usage.is_file() and Path("codegen/usage.csv") not in files:
        extra["codegen/usage.csv"] = usage
    tr = token_report(root)
    if tr:
        extra["evidence/token-usage-report.txt"] = (tr + "\n").encode("utf-8")
    if a.bodhi:
        b = Path(a.bodhi)
        if not b.is_file():
            print(f"ERROR: --bodhi file not found: {b}")
            return 2
        if Path(f"bodhi/{b.name}") not in files:
            extra[f"bodhi/{b.name}"] = b

    hits = scan_secrets(root, files, a.allow) + [h for k, v in extra.items() if isinstance(v, Path) for h in scan_secrets(v.parent, [Path(v.name)])]
    if hits and a.no_mask:
        print("REFUSING to package: possible secrets found:")
        for h in hits:
            print("  " + h)
        print("Real keys: rotate them and remove them from the code (keep keys in .env, which is never included).")
        print("Fake test values: add the comment  secret-scan:ignore  on that line, or rerun with  --allow '<glob of the file>'.")
        return 1
    if hits:
        print(f"NOTE: {len(hits)} key-shaped value(s) will be masked in the zip copy (sources untouched). If any is a REAL key, rotate it:")
        for h in hits[:20]:
            print("  " + h)

    masked: dict[str, bytes] = {}
    mask_report: dict[str, int] = {}
    if not a.no_mask:
        for rel in files:
            src = root / rel
            if src.suffix.lower() in TEXT_EXT and src.stat().st_size <= 1_000_000:
                raw = src.read_text(encoding="utf-8", errors="ignore")
                if scan_view(rel, raw) != raw and not mask_secrets(scan_view(rel, raw), suffix=src.suffix)[1]:
                    continue  # only run identifiers: ship the file as sealed, so its MANIFEST hash still holds
                new, n = mask_secrets(raw, suffix=src.suffix)
                if n:
                    masked[rel.as_posix()] = new.encode("utf-8")
                    mask_report[rel.as_posix()] = n
    MASK_REPORT.clear()
    MASK_REPORT.update(mask_report)
    if mask_report:
        print(f"SOURCE STILL HOLDS {sum(mask_report.values())} secret-like literal(s) in {len(mask_report)} file(s) (masked in the zip, but fix them in the source):")
        for f, n in sorted(mask_report.items()):
            print(f"  {f}: {n}")
        if not a.allow_masks:
            print("REFUSING: gate 'source needs zero masks' failed. Remove the literals, or rerun with --allow-masks.")
            return 5
    arcnames = {p.as_posix() for p in files} | set(extra)
    arcnames |= {f"bodhi/{Path(a.bodhi).name}"} if a.bodhi else set()
    man = manifest(root, arcnames, a.bodhi, a.run_id)
    if a.dry_run:
        print(f"{len(arcnames)} files would be included. Extra: {', '.join(sorted(extra)) or 'none'}")
        print(man)
        return 0

    out = Path(a.out) if a.out else root / "dist" / f"pipeline-triage-submission-{dt.date.today():%Y%m%d}.zip"
    out.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for rel in files:
            if rel.as_posix() in masked:
                z.writestr(f"{TOP}/{rel.as_posix()}", masked[rel.as_posix()])
            else:
                z.write(root / rel, f"{TOP}/{rel.as_posix()}")
        for arc, src in extra.items():
            z.writestr(f"{TOP}/{arc}", src if isinstance(src, bytes) else Path(src).read_bytes())
        z.writestr(f"{TOP}/SUBMISSION.md", man)
    left = [] if a.no_mask else audit_zip(out)
    if left:
        out.unlink()
        print(f"REFUSING: the zip still holds {len(left)} secret-like literal(s) after masking; zip deleted:")
        for x in left[:40]:
            print("  " + x)
        return 4
    size = out.stat().st_size / 1_048_576
    print(f"wrote {out}  ({size:.1f} MB, {len(arcnames) + 1} files)")
    if size > a.max_mb:
        print(f"TOO BIG: limit is {a.max_mb:.0f} MB. Largest files:")
        sizes = sorted(((root / p).stat().st_size, p.as_posix()) for p in files)[-10:]
        for s, p in reversed(sizes):
            print(f"  {s / 1_048_576:7.2f} MB  {p}")
        out.unlink()
        return 3
    print("OK: single .zip within the size limit, no build output, no secrets. See SUBMISSION.md inside for the artifact map.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
