"""Regression test for container image tags in docker-compose.yml, k8s/base and the Dockerfiles.

jaegertracing/all-in-one publishes only full x.y.z tags (1.62 does not exist, 1.62.0 does).
Run: python -m unittest discover -s scripts -p "test_image_tags.py"
"""
import contextlib
import io
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import check_images


def external_images() -> dict[str, list[str]]:
    return {i: where for i, where in check_images.find_images().items() if check_images.is_external(i)}


class ImageTagTest(unittest.TestCase):
    def test_jaeger_uses_full_patch_tag(self):
        found = [i for i in external_images() if i.startswith("jaegertracing/all-in-one")]
        self.assertEqual(["jaegertracing/all-in-one:1.62.0"], found)

    def test_third_party_images_pinned_and_consistent(self):
        tags: dict[str, set[str]] = {}
        for image, where in external_images().items():
            self.assertIsNone(check_images.format_problem(image), f"{image} in {where}")
            # Terraform and infra/ may pin their own versions; compose, k8s and the Dockerfiles must agree.
            if any(w.startswith(("docker-compose.yml", "k8s/base/")) or "/Dockerfile:" in w for w in where):
                name, _, tag = image.rpartition(":")
                tags.setdefault(name, set()).add(tag)
        for name, t in tags.items():
            self.assertEqual(1, len(t), f"{name} has differing tags: {t}")


class CheckImagesTest(unittest.TestCase):
    """The pre-deploy check, with the registry lookup replaced (no Docker or network)."""

    def run_main(self, images, missing=()):
        """Runs the check on a compose file holding {images}; returns (exit code, FAIL lines)."""
        out = io.StringIO()
        with tempfile.TemporaryDirectory() as root:
            services = "".join(f"  s{n}:\n    image: {image}\n" for n, image in enumerate(images))
            (Path(root) / "docker-compose.yml").write_text("services:\n" + services, encoding="utf-8")
            lookup = mock.patch.object(
                check_images, "exists",
                lambda image, docker: (False, "no such manifest") if image in missing else (True, ""))
            with lookup, contextlib.redirect_stdout(out):
                code = check_images.main(["--root", root])
        return code, [line for line in out.getvalue().splitlines() if line.startswith("FAIL")]

    def test_collects_third_party_images_only(self):
        found = external_images()
        self.assertIn("jaegertracing/all-in-one:1.62.0", found)
        self.assertFalse([i for i in found if i.startswith("triage/")])

    def test_fails_and_names_the_bad_image(self):
        bad = "jaegertracing/all-in-one:1.62"
        code, failures = self.run_main(["redis:7-alpine", bad], missing=[bad])
        self.assertEqual(1, code)
        self.assertEqual(1, len(failures))
        self.assertIn(bad, failures[0])
        self.assertIn("no such manifest", failures[0])

    def test_passes_when_every_image_exists(self):
        self.assertEqual((0, []), self.run_main(["redis:7-alpine"]))

    def test_fails_when_nothing_to_check(self):
        self.assertEqual(1, self.run_main([])[0])


if __name__ == "__main__":
    unittest.main()
