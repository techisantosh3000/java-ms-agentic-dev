"""Architecture rules checked on the Java sources: imports and annotations, not bytecode.

This is not ArchUnit (that needs a pom.xml dependency, see docs/POM_PENDING.md). It reads import statements, so a
fully qualified name written inline is only caught for the cross-service rule.
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASE = "com.publicissapient.triage."
SERVICES = {"ingestion-service": "ingestion", "incident-service": "incident", "diagnosis-service": "diagnosis",
            "remediation-service": "remediation", "notification-service": "notification",
            "api-gateway": "gateway", "bff": "bff"}
# layer -> layers it must not import
FORBIDDEN = {"web": {"persistence"}, "service": {"web"}, "persistence": {"web", "service"},
             "domain": {"web", "service"}}
# (module, file name, imported layer) -> reason the import is allowed
ALLOWED: dict[tuple[str, str, str], str] = {}


def violations(module: str, package: str, relative: str, source: str) -> list[str]:
    """Broken rules of one main source file; relative is its path below the service package."""
    code = re.sub(r"/\*.*?\*/|//[^\n]*", "", source, flags=re.S)
    name, layer = relative.rsplit("/", 1)[-1], relative.split("/")[0]
    found = []
    for target in re.findall(rf"^import (?:static )?{re.escape(BASE + package)}\.(\w+)\.", code, re.M):
        if target in FORBIDDEN.get(layer, set()) and (module, name, target) not in ALLOWED:
            found.append(f"{module}/{relative}: {layer} imports {target}")
    others = set(SERVICES.values()) - {package}
    found += [f"{module}/{relative}: imports service {other}" for other in sorted(others)
              if re.search(rf"\b{re.escape(BASE + other)}\.", code)]
    if re.search(r"\bSystem\.(out|err)\b", code):
        found.append(f"{module}/{relative}: uses System.out or System.err")
    # A field is an annotated declaration that ends in ';' without a parameter list.
    if re.search(r"@(Autowired|Inject|Value\([^)]*\))\s+(?:(?:private|protected|public|final)\s+)*[\w<>, ]+\s+\w+\s*;",
                 code):
        found.append(f"{module}/{relative}: field injection")
    if layer == "web" and re.search(r"@(Entity|Table)\b", code):
        found.append(f"{module}/{relative}: a web type is declared as an entity")
    if name.endswith("Controller.java") and re.search(r"\b\w+Repository\b", code):
        found.append(f"{module}/{relative}: a controller refers to a repository")
    return found


class ArchitectureTest(unittest.TestCase):
    def test_every_service_follows_the_rules(self):
        found = []
        for module, package in SERVICES.items():
            base = ROOT / module / "src/main/java" / (BASE + package).replace(".", "/")
            files = sorted(base.rglob("*.java"))
            self.assertTrue(files, f"no sources found for {module}")
            for path in files:
                found += violations(module, package, path.relative_to(base).as_posix(),
                                    path.read_text(encoding="utf-8"))
        self.assertEqual([], found, "\n".join(found))

    def test_the_rules_catch_what_they_claim_to(self):
        bad = {
            "web/AController.java": f"import {BASE}incident.persistence.IncidentRepository;",
            "service/B.java": f"import {BASE}incident.web.IncidentResponse;",
            "service/C.java": f"import {BASE}diagnosis.domain.Diagnosis;",
            "domain/D.java": 'void f() { System.out.println("x"); }',
            "service/E.java": "@Autowired\n    private Clock clock;",
            "web/F.java": "@Entity\npublic class F {}",
        }
        for relative, source in bad.items():
            self.assertTrue(violations("incident-service", "incident", relative, source), relative)

    def test_constructor_injection_and_comments_are_accepted(self):
        source = '// System.out\nA(@Value("${a}") String a) {}\n@Autowired\n    A(Clock clock) {}'
        self.assertEqual([], violations("incident-service", "incident", "service/A.java", source))


if __name__ == "__main__":
    unittest.main()
