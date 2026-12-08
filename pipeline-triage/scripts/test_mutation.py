"""PIT configuration in the module POMs: thresholds and targets. PIT itself is not run here."""
import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import mutation  # noqa: E402


class MutationTest(unittest.TestCase):
    def test_every_module_runs_pit_with_a_threshold_of_at_least_60_on_existing_sources(self):
        for module in mutation.MODULES:
            pom = (mutation.ROOT / module / "pom.xml").read_text(encoding="utf-8")
            self.assertIn("<pit.skip>false</pit.skip>", pom)
            self.assertGreaterEqual(int(re.search(r"<pit.threshold>(\d+)<", pom).group(1)), 60)
            targets = re.findall(r"<param>([^<]+)</param>", pom)
            self.assertTrue(targets, module)
            for target in targets:
                pattern = target.split("$")[0].replace(".", "/")
                sources = mutation.ROOT / module / "src/main/java"
                self.assertTrue(list(sources.glob(pattern + ".java")), f"{module}: {target} matches no source")

    def test_the_command_uses_the_maven_plugin_on_both_modules(self):
        command = mutation.command("mvn")
        self.assertIn("org.pitest:pitest-maven:mutationCoverage", command)
        self.assertIn("diagnosis-service,incident-service", command)


if __name__ == "__main__":
    unittest.main()
