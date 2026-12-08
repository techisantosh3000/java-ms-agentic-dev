"""Static test of docs/INTERNAL_ACCESS.md: parses the NetworkPolicy manifests and the Compose file. Needs PyYAML."""
import unittest
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[2]
SERVICES = {"ingestion-service", "incident-service", "diagnosis-service", "remediation-service", "notification-service"}
CALLERS = {"api-gateway", "bff", "prometheus"}
APP = "app.kubernetes.io/name"


def policies():
    found = []
    for name in ("networkpolicy.yaml", "networkpolicy-ui.yaml"):
        text = (ROOT / "k8s/base" / name).read_text(encoding="utf-8")
        found += [d for d in yaml.safe_load_all(text) if d]
    return found


def apps(selector):
    """The application names a pod selector matches; None when it matches every pod."""
    if selector == {}:
        return None
    names = set()
    if APP in selector.get("matchLabels", {}):
        names.add(selector["matchLabels"][APP])
    for expression in selector.get("matchExpressions", []):
        if expression["key"] == APP and expression["operator"] == "In":
            names |= set(expression["values"])
    return names


class NetworkPolicyTest(unittest.TestCase):
    def test_default_deny_covers_every_pod_in_both_directions(self):
        deny = [p for p in policies() if p["spec"]["podSelector"] == {}
                and "ingress" not in p["spec"] and "egress" not in p["spec"]]
        self.assertEqual(1, len(deny))
        self.assertEqual({"Ingress", "Egress"}, set(deny[0]["spec"]["policyTypes"]))
        base = yaml.safe_load((ROOT / "k8s/base/kustomization.yaml").read_text(encoding="utf-8"))
        self.assertTrue({"networkpolicy.yaml", "networkpolicy-ui.yaml"} <= set(base["resources"]))

    def test_services_accept_only_gateway_bff_and_prometheus(self):
        admitted = {service: set() for service in SERVICES}
        for policy in policies():
            targets = apps(policy["spec"]["podSelector"])
            for rule in policy["spec"].get("ingress", []):
                self.assertIsNotNone(targets, "an ingress rule must not select every pod")
                for service in targets & SERVICES:
                    self.assertTrue(rule.get("from"), "a rule without 'from' admits everyone")
                    for source in rule["from"]:
                        self.assertEqual({"podSelector"}, set(source), "only pods of this namespace")
                        callers = apps(source["podSelector"])
                        self.assertTrue(callers, "the caller must be selected by name")
                        admitted[service] |= callers
        for service, callers in admitted.items():
            self.assertEqual(CALLERS, callers, service)


class ComposeNetworkTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.compose = yaml.safe_load((ROOT / "docker-compose.yml").read_text(encoding="utf-8"))

    def test_services_and_data_stores_publish_nothing_and_stay_inside(self):
        self.assertFalse((self.compose["networks"]["backend"] or {}).get("internal", False))  # Windows port forwarding needs a route
        for name in SERVICES | {"postgres", "kafka", "redis"}:
            service = self.compose["services"][name]
            self.assertNotIn("ports", service, name)
            self.assertIn("backend", service["networks"], name)
            self.assertNotIn("edge", service["networks"], name)

    def test_only_documented_containers_publish_loopback_ports(self):
        published = {name for name, s in self.compose["services"].items() if s.get("ports")}
        self.assertEqual({"api-gateway", "bff", "frontend", "keycloak", "s3-emulator", "jaeger", "prometheus", "grafana"},
                         published)
        for name in published:
            service = self.compose["services"][name]
            self.assertIn("edge", service["networks"], name)
            self.assertTrue(all(str(p).startswith("127.0.0.1:") for p in service["ports"]), name)

    def test_every_pair_that_talks_shares_a_network(self):
        pairs = [("api-gateway", s) for s in SERVICES - {"notification-service"}] + [
            ("api-gateway", "redis"), ("api-gateway", "keycloak"), ("bff", "api-gateway"), ("bff", "redis"),
            ("bff", "keycloak"), ("frontend", "bff"), ("diagnosis-service", "s3-emulator"), ("grafana", "prometheus"),
            ("grafana", "jaeger")]
        pairs += [("prometheus", s) for s in SERVICES | {"api-gateway", "bff"}]
        pairs += [(s, d) for s in SERVICES for d in ("kafka", "keycloak", "jaeger")]
        for first, second in pairs:
            shared = set(self.compose["services"][first]["networks"]) & set(self.compose["services"][second]["networks"])
            self.assertTrue(shared, f"{first} cannot reach {second}")


if __name__ == "__main__":
    unittest.main()
