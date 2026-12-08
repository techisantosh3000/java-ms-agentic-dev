import json
import tempfile
import unittest
from pathlib import Path

import measure_outcomes as mo

TEMPLATES = [("airflow", {"pipelineId": "a", "runId": "r", "taskId": "t", "errorMessage": "x"}, "TRANSIENT_INFRA"),
             ("adf", {"pipelineId": "b", "runId": "r", "taskId": "t", "errorMessage": "y"}, "DATA_QUALITY")]


class Clock:
    def __init__(self):
        self.now = 0.0

    def __call__(self):
        return self.now

    def sleep(self, seconds):
        self.now += seconds


class FakeClient:
    """Accepts every post; reports one incident per pipeline, diagnosed with the expected category."""

    def __init__(self, seed, failures, suffix, wrong=0):
        self.work = mo.build_workload(seed, failures, suffix, TEMPLATES)
        self.expected = {w["payload"]["pipelineId"]: w["expected"] for w in self.work}
        self.wrong = wrong
        self.posted = []

    def post(self, orchestrator, payload):
        self.posted.append(payload["pipelineId"])
        return 202

    def incidents(self):
        out = []
        for index, pipeline in enumerate(sorted(set(self.posted))):
            category = "UNKNOWN" if index < self.wrong else self.expected[pipeline]
            out.append({"pipelineId": pipeline, "status": "DIAGNOSED", "rootCauseCategory": category})
        return out


class MeasureOutcomesTest(unittest.TestCase):
    def test_workload_is_repeatable_and_has_known_duplicates(self):
        one = mo.build_workload(42, 200, "-s", TEMPLATES)
        self.assertEqual(one, mo.build_workload(42, 200, "-s", TEMPLATES))
        self.assertNotEqual(one, mo.build_workload(7, 200, "-s", TEMPLATES))
        self.assertEqual(len(one), 200)
        self.assertEqual(len({w["payload"]["pipelineId"] for w in one}), 40)
        self.assertEqual(len({(w["payload"]["pipelineId"], w["payload"]["runId"]) for w in one}), 200)

    def test_percentile_nearest_rank(self):
        self.assertEqual(mo.percentile([1, 2, 3, 4], 50), 2)
        self.assertEqual(mo.percentile([1, 2, 3, 4], 95), 4)

    def test_measure_reports_reduction_and_accuracy(self):
        clock = Clock()
        client = FakeClient(42, 50, "-s")
        results = mo.measure(client, 42, 50, "-s", TEMPLATES, clock=clock, sleep=clock.sleep)
        self.assertEqual(results["failures_posted"], 50)
        self.assertEqual(results["incidents_created"], 10)
        self.assertEqual(results["duplicate_noise_reduction_pct"], 80.0)
        self.assertEqual(results["categorised_correctly_pct"], 100.0)
        self.assertEqual(results["faults_diagnosed"], 10)
        self.assertIsNone(results["notification_latency_seconds_p50"])

    def test_wrong_category_lowers_accuracy(self):
        client = FakeClient(1, 10, "-s", wrong=1)
        clock = Clock()
        results = mo.measure(client, 1, 10, "-s", TEMPLATES, clock=clock, sleep=clock.sleep)
        self.assertLess(results["categorised_correctly_pct"], 100.0)

    def test_undiagnosed_faults_are_counted_not_hidden(self):
        clock = Clock()
        client = FakeClient(1, 10, "-s")
        client.incidents = lambda: []
        results = mo.measure(client, 1, 10, "-s", TEMPLATES, clock=clock, sleep=clock.sleep, wait_seconds=3)
        self.assertEqual(results["faults_diagnosed"], 0)
        self.assertIsNone(results["diagnosis_latency_seconds_p50"])

    def test_rejected_post_is_an_error(self):
        client = FakeClient(1, 5, "-s")
        client.post = lambda o, p: 401
        with self.assertRaises(mo.StackDown):
            mo.measure(client, 1, 5, "-s", TEMPLATES)

    def test_stack_down_writes_nothing(self):
        class Down:
            def post(self, o, p):
                raise mo.StackDown("connection refused")

        with tempfile.TemporaryDirectory() as out:
            self.assertEqual(mo.main(["--out-dir", out], client=Down()), 2)
            self.assertEqual(list(Path(out).iterdir()), [])

    def test_main_writes_markdown_and_json(self):
        class Any(FakeClient):
            def __init__(self):
                super().__init__(42, 20, "-s")
                self.expected = {}

            def post(self, orchestrator, payload):
                self.posted.append(payload["pipelineId"])
                self.expected[payload["pipelineId"]] = "UNKNOWN"
                return 202

        with tempfile.TemporaryDirectory() as out:
            self.assertEqual(mo.main(["--seed", "42", "--failures", "20", "--out-dir", out], client=Any()), 0)
            text = (Path(out) / "outcomes.md").read_text(encoding="utf-8")
            self.assertIn("| Seed | 42 |", text)
            self.assertIn("not measured", text)
            data = json.loads((Path(out) / "outcomes.json").read_text(encoding="utf-8"))
            self.assertEqual(data["results"]["failures_posted"], 20)


if __name__ == "__main__":
    unittest.main()
