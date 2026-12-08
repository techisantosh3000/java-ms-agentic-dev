"""Run: python -m unittest discover -s scripts -p "test_check_docs.py" """
import tempfile
import unittest
from pathlib import Path

import check_docs
import gen_c4


class CheckDocsTest(unittest.TestCase):
    def test_reports_broken_links_and_missing_listed_files_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "docs").mkdir()
            (root / "README.md").write_text(
                "[ok](docs/ENDPOINTS.md#x) [web](https://example.com) [bad](docs/none.md)\n"
                "```\n[in code](nowhere.md)\n```\n", encoding="utf-8")
            (root / "docs" / "ENDPOINTS.md").write_text("`docs/ENDPOINTS.md` `api/none.yaml`", encoding="utf-8")
            self.assertEqual(["README.md: broken link docs/none.md"], check_docs.broken_links(root))
            self.assertEqual(["docs/ENDPOINTS.md: listed file api/none.yaml is missing"],
                             check_docs.missing_endpoint_files(root))

    def test_fails_when_a_service_is_missing_or_a_diagram_invents_one(self):
        good = {"C2-containers.md": '```mermaid\na["a-service<br/>x"]\nb[("redis<br/>x")]\n```',
                "C5-deployment.md": '```mermaid\na["a-service<br/>x"]\nr["StatefulSet redis<br/>x"]\n```',
                "C3-a-service.md": "", "C4-a-service.md": ""}
        self.assertEqual([], check_docs.coverage_problems(["a-service"], [], ["redis"], good))
        bad = dict(good, **{"C5-deployment.md": good["C5-deployment.md"] + '\n```mermaid\nghost-service mongodb\n```'})
        found = check_docs.coverage_problems(["a-service", "b-service"], [], ["redis"], bad)
        for expected in ("C2-containers.md: b-service is missing", "C3-b-service.md is missing",
                         "names ghost-service", "names mongodb"):
            self.assertTrue(any(expected in p for p in found), expected)

    def test_components_include_the_unannotated_classes_of_a_chain(self):
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "m" / "src" / "main" / "java"
            source.mkdir(parents=True)
            files = {"ChainConfig": "@Configuration\nclass ChainConfig { Object c() { return new RuleStep(); } }",
                     "Step": "abstract class Step { }",
                     "RuleStep": "class RuleStep extends Step { Classifier c; Result r; BadInput e; }",
                     "Classifier": "class Classifier { }",
                     "Result": "record Result(String value) { }",
                     "BadInput": "class BadInput extends RuntimeException { }",
                     "Unused": "class Unused { }"}
            for name, code in files.items():
                (source / f"{name}.java").write_text(code + "\n", encoding="utf-8")
            types = gen_c4.java_types(Path(tmp), "m")
            self.assertEqual({"ChainConfig", "RuleStep", "Step", "Classifier"},
                             set(gen_c4.components(types, types)))

    def test_gateway_routes_are_listed_as_its_api(self):
        with tempfile.TemporaryDirectory() as tmp:
            resources = Path(tmp) / "gw" / "src" / "main" / "resources"
            resources.mkdir(parents=True)
            (resources / "application.yml").write_text(
                "routes:\n  - id: diagnoses\n    uri: ${DIAGNOSIS_URL:http://localhost:8083}\n"
                "    predicates:\n      - Path=/api/a/**,/api/b/**\n", encoding="utf-8")
            self.assertEqual(["| diagnoses | `/api/a/**`, `/api/b/**` | `DIAGNOSIS_URL` |"],
                             gen_c4.routes(Path(tmp), "gw"))

    def test_every_alert_needs_a_runbook_anchor(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "docs").mkdir()
            (root / "infra").mkdir()
            (root / "docs" / "RUNBOOKS.md").write_text("## Service down\n", encoding="utf-8")
            (root / "infra" / "rules.yml").write_text(
                "- alert: Down\n  annotations:\n    runbook_url: docs/RUNBOOKS.md#service-down\n"
                "- alert: Slow\n  annotations:\n    summary: slow\n", encoding="utf-8")
            self.assertEqual(["infra/rules.yml: alert Slow has no runbook_url"], check_docs.runbook_problems(root))


if __name__ == "__main__":
    unittest.main()
