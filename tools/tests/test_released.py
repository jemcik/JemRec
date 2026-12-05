"""tools/released.sh: a release counts only with its APK, and an unreachable
GitHub counts as not released. Run against a stand-in gh on PATH that prints
the assets a release would have."""
import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "released.sh"


class ReleasedTest(unittest.TestCase):
    def run_with(self, version, gh_body):
        with tempfile.TemporaryDirectory() as tmp:
            gh = Path(tmp) / "gh"
            gh.write_text("#!/bin/sh\n" + gh_body)
            gh.chmod(gh.stat().st_mode | stat.S_IEXEC)
            env = dict(os.environ, PATH=f"{tmp}{os.pathsep}{os.environ['PATH']}")
            args = [str(SCRIPT)] + ([version] if version is not None else [])
            return subprocess.run(args, env=env, capture_output=True, text=True).returncode

    def test_a_release_with_its_apk_is_released(self):
        self.assertEqual(self.run_with("1.15", 'echo SHA256SUMS; echo jemrec-1.15.apk\n'), 0)

    def test_a_v_before_the_number_names_the_same_apk(self):
        self.assertEqual(self.run_with("v1.15", 'echo jemrec-1.15.apk\n'), 0)

    def test_a_release_without_its_apk_is_not(self):
        self.assertEqual(self.run_with("1.16", 'echo jemrec-1.15.apk\n'), 1)
        self.assertEqual(self.run_with("1.16", 'exit 0\n'), 1)

    def test_an_apk_name_that_only_contains_it_is_not(self):
        self.assertEqual(self.run_with("1.1", 'echo jemrec-1.15.apk\n'), 1)
        self.assertEqual(self.run_with("1.15", 'echo old-jemrec-1.15.apk\n'), 1)

    def test_no_release_or_github_not_reached_is_not(self):
        self.assertEqual(self.run_with("1.16", 'echo "release not found" >&2; exit 1\n'), 1)

    def test_the_version_is_asked_for_by_name(self):
        self.assertEqual(self.run_with("1.15", '[ "$3" = 1.15 ] && echo jemrec-1.15.apk\n'), 0)

    def test_no_version_is_a_usage_error(self):
        self.assertEqual(self.run_with(None, 'echo jemrec-.apk\n'), 2)
        self.assertEqual(self.run_with("", 'echo jemrec-.apk\n'), 2)


if __name__ == "__main__":
    unittest.main()
