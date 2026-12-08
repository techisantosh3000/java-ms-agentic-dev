"""Reviewer pack: the test index, the backlog-to-commit links and the verdict 14 gate."""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import check_verdict14 as gate  # noqa: E402
import gen_execution_links as links  # noqa: E402
import gen_test_index as index  # noqa: E402


def put(root: Path, name: str, text: str) -> Path:
    path = root / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")
    return path


def test_index_reports_what_the_files_say_and_nothing_else(tmp_path):
    put(tmp_path, "svc/pom.xml", "<project/>")
    put(tmp_path, "svc/target/surefire-reports/TEST-a.OpenApiContractTest.xml",
        '<testsuite name="a.OpenApiContractTest" tests="3" failures="1" errors="1" skipped="0"/>')
    put(tmp_path, "svc/target/site/jacoco/jacoco.csv", "LINE_MISSED,LINE_COVERED\n1,3\n")
    put(tmp_path, "logs/m6-live-20260101-1000.log", "12 passed, 0 failed\nSMOKE TEST PASS\n")
    put(tmp_path, "logs/m6-live-20260102-1000.log", "0 passed, 1 failed\nSMOKE TEST FAIL\n")

    text = index.render(tmp_path)

    assert "| svc unit (surefire) | `mvn -B -ntp -q test -pl svc -am` | 3 | 2 |" in text
    assert "Contract tests: svc OpenApiContractTest" in text
    assert "| Migration tests | `mvn -B -ntp -q verify` | no report file |" in text
    assert "| svc | 75.0 % | 3 of 4 |" in text
    assert "M6 newest: SMOKE TEST FAIL" in text and "| 1 | 1 | 2026-01-02 |" in text
    assert "M6 newest without a FAIL line: SMOKE TEST PASS" in text
    assert "M4 log | `scripts/evidence.ps1 -M4` | no log" in text
    assert "No `evidence-archive/*/MANIFEST.json` exists" in text


def test_execution_links_match_whole_ids_only():
    history = links.commits("\x01abc\x02S11: approvals\x02\nA.java\n\x01def\x02task for S1-T1\x02\nB.java\n")
    ids = [("S1", "Story", "one"), ("S11", "Story", "eleven"), ("S1-T1", "Sub-task", "task")]

    text = links.render(ids, history)

    assert "| S1 | Story | no commit reference |" in text
    assert "3 backlog ids: 2 with a commit reference, 1 without" in text
    assert "`abc` S11: approvals" in text and "`A.java`" in text


CACHE_TABLE = "| Path | Case | Proving test |\n|---|---|---|\n| `A.find` | hit | `readsTheCache` |\n"


def passing(root: Path) -> None:
    matrix = "<!-- risk-matrix -->\n| [s](TESTING.md) |\n<!-- /risk-matrix -->\n"
    put(root, "README.md", "[pack](docs/REVIEWER.md)\n")
    put(root, "docs/REVIEWER.md", "".join(f"## {n}. Part\n" + (CACHE_TABLE if n == 4 else "") for n in range(1, 9)) + matrix)
    put(root, "docs/evidence/cache-paths.md", "| Read path | TTL |\n|---|---|\n| Lookup (`A.find`) | 1 day |\n")
    put(root, "docs/TESTING.md", matrix)
    for name in gate.REQUIRED:
        put(root, name, "x\n")
    for name in gate.DB_DOCS:
        put(root, name, "intentionally not used\n")


def test_gate_passes_a_complete_pack_and_names_each_gap(tmp_path):
    passing(tmp_path)
    assert gate.check(tmp_path, workflows=lambda _: True) == []

    put(tmp_path, "README.md", "no link\n")
    put(tmp_path, "docs/RISKS.md", "| REAL |\nThe word real, and REAL in a sentence, are not labels.\n")
    (tmp_path / "docs/FAILURE_WALKTHROUGH.md").unlink()
    put(tmp_path, "docs/DB_TUNING.md", "x\n")
    put(tmp_path, "docs/TESTING.md", "no matrix\n")
    reviewer = tmp_path / "docs/REVIEWER.md"
    reviewer.write_text(reviewer.read_text(encoding="utf-8").replace("## 7. Part\n", ""), encoding="utf-8")

    found = "\n".join(gate.check(tmp_path, workflows=lambda _: False))

    for expected in ("does not link", "lacks section 7", "FAILURE_WALKTHROUGH.md is missing", "intentionally not used",
                     "risk matrix differs", "docs/RISKS.md:1: uses the label REAL", "check_workflows.py fails"):
        assert expected in found
    assert "RISKS.md:2" not in found


def test_reviewer_config_line_references_point_at_the_limits():
    """REVIEWER.md section 7 cites file and line; the nginx limit has no other test."""
    reviewer = (ROOT / "docs/REVIEWER.md").read_text(encoding="utf-8")
    cited = (
        ("api-gateway/src/main/resources/application.yml", 33, "maxSize: 256KB"),
        ("triage-common/src/main/java/com/publicissapient/triage/common/web/RequestGuardFilter.java", 41,
         "triage.web.max-request-bytes:262144"),
        ("frontend/nginx.conf.template", 5, "client_max_body_size 256k;"),
    )
    for name, number, key in cited:
        assert f"`{name}` line {number}" in reviewer
        assert key in (ROOT / name).read_text(encoding="utf-8").splitlines()[number - 1], name


def test_gate_requires_the_migration_policy_and_a_test_for_every_cache_path(tmp_path):
    passing(tmp_path)
    (tmp_path / "docs/MIGRATIONS.md").unlink()
    reviewer = tmp_path / "docs/REVIEWER.md"
    reviewer.write_text(reviewer.read_text(encoding="utf-8").replace("`readsTheCache`", "none"), encoding="utf-8")

    found = gate.check(tmp_path, workflows=lambda _: True)

    assert "docs/MIGRATIONS.md is missing" in found
    assert "cache path A.find: no test in the cache summary table" in found


def test_cache_summary_names_tests_and_metrics_that_exist():
    section = (ROOT / "docs/REVIEWER.md").read_text(encoding="utf-8").split("## 4. ")[1].split("\n## ")[0]
    source = ROOT / "diagnosis-service/src/test/java/com/publicissapient/triage/diagnosis/service/KnownFixServiceTest.java"
    tests = source.read_text(encoding="utf-8")
    rows = [line for line in section.splitlines() if re.match(r"\| `KnownFixService.find` \| [a-z ]+ \| `triage", line)]

    assert [row.split("|")[2].strip() for row in rows] == ["hit", "miss", "invalidation", "cache unavailable"]
    for row in rows:
        for name in re.findall(r"`([a-z]\w+)`", row):
            assert f"void {name}()" in tests, name
    for metric in ("triage.knownfix.cache", "triage.knownfix.cache.evictions", "triage.knownfix.cache.fallbacks"):
        assert metric in section and f'"{metric}"' in tests, metric


def test_review_artifacts_are_generated_only_after_a_passing_smoke_run():
    local = (ROOT / "scripts/deploy_local.ps1").read_text(encoding="utf-8-sig")
    assert local.index('if ($result -ne "PASS") { exit 1 }') < local.index("python scripts/gen_test_index.py")
    cd = (ROOT / ".github/workflows/cd-local.yml").read_text(encoding="utf-8-sig")
    smoke, upload = cd.split("- name: Smoke test")[1].split("- name: Upload the smoke test result")
    assert smoke.index("} finally {") < smoke.index("python scripts/gen_test_index.py")
    assert "evidence/deploy/smoke-" in upload and "evidence/deploy/test-index-" in upload
