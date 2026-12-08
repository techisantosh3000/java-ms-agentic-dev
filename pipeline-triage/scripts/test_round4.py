"""The round-4 static checks fail on the defect they exist for (each case builds a small repository in a temp folder)."""
import json
import tempfile
import unittest
from pathlib import Path

import check_boundaries
import check_containers
import check_docs


def write(root, name, text):
    path = Path(root) / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")
    return path


class Round4ChecksTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def test_boundary_check_finds_foreign_import_schema_and_dependency(self):
        base = "incident-service/src/main/"
        write(self.root, base + "java/A.java", "import com.publicissapient.triage.diagnosis.domain.Diagnosis;\n")
        write(self.root, base + "resources/V1.sql", "SELECT * FROM diagnosis.known_fix;\n")
        write(self.root, "incident-service/pom.xml", "<artifactId>diagnosis-service</artifactId>")
        found = check_boundaries.check_service(self.root, "incident-service")
        self.assertEqual({"imports": 1, "pom": 1, "sql": 1}, {k: len(v) for k, v in found.items()})

    def test_boundary_check_allows_the_shared_library_and_own_schema(self):
        base = "incident-service/src/main/"
        write(self.root, base + "java/A.java", "import com.publicissapient.triage.common.event.Topics;\n")
        write(self.root, base + "resources/V1.sql", "SELECT * FROM incident.incident WHERE incident_id = 1;\n")
        found = check_boundaries.check_service(self.root, "incident-service")
        self.assertEqual([], [hit for hits in found.values() for hit in hits])

    def test_container_check_fails_root_user_latest_tag_and_baked_secret(self):
        path = write(self.root, "svc/Dockerfile", "FROM alpine:latest\nENV API_TOKEN=x\nUSER root\n")
        self.assertEqual(["FAIL"] * 5, check_containers.dockerfile_row(self.root, path)[1:])

    def test_user_of_an_earlier_stage_does_not_count(self):
        path = write(self.root, "svc/Dockerfile", "FROM alpine:3.20 AS build\nUSER 10001\nFROM alpine:3.20\n")
        self.assertEqual("FAIL", check_containers.dockerfile_row(self.root, path)[1])

    def test_dashboard_without_datasource_or_query_fails(self):
        panels = [{"title": "empty", "targets": [{"expr": " "}]}]
        write(self.root, "infra/grafana/dashboards/d.json", json.dumps({"panels": panels}))
        self.assertEqual(2, len(check_docs.dashboard_problems(self.root)))

    def test_a_cited_path_that_does_not_exist_fails(self):
        write(self.root, "docs/06-design-patterns.md", "`svc/src/Missing.java`\n")
        self.assertEqual(1, len(check_docs.cited_paths(self.root)))


if __name__ == "__main__":
    unittest.main()
