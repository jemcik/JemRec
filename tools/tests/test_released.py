"""tools/released.sh: a release counts only with its APK; "not released" only
on GitHub's own 404, and anything else that fails - GitHub not reached, a
bad token, a rate limit - is "could not tell" (3), never "not released"
(1.16.1). Run against a stand-in gh on PATH that answers as gh 2.106.1 did
on 2026-12-07 (released.sh's header)."""
import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "released.sh"

NOT_FOUND = 'echo \'{"message":"Not Found","status":"404"}\'; echo "gh: Not Found (HTTP 404)" >&2; exit 1\n'
NOT_REACHED = ('echo \'Get "https://api.github.com/repos/jemcik/JemRec/releases/tags/1.16": '
               'proxyconnect tcp: dial tcp 127.0.0.1:9: connect: connection refused\' >&2; exit 1\n')


class ReleasedTest(unittest.TestCase):
    def run_with(self, version, gh_body):
        with tempfile.TemporaryDirectory() as tmp:
            gh = Path(tmp) / "gh"
            gh.write_text("#!/bin/sh\n" + gh_body)
            gh.chmod(gh.stat().st_mode | stat.S_IEXEC)
            env = dict(os.environ, PATH=f"{tmp}{os.pathsep}{os.environ['PATH']}")
            args = [str(SCRIPT)] + ([version] if version is not None else [])
            return subprocess.run(args, env=env, capture_output=True, text=True)

    def exit_with(self, version, gh_body):
        return self.run_with(version, gh_body).returncode

    def test_a_release_with_its_apk_is_released(self):
        self.assertEqual(self.exit_with("1.15", 'echo SHA256SUMS; echo jemrec-1.15.apk\n'), 0)

    def test_a_v_before_the_number_names_the_same_apk(self):
        self.assertEqual(self.exit_with("v1.15", 'echo jemrec-1.15.apk\n'), 0)

    def test_a_release_without_its_apk_is_not(self):
        self.assertEqual(self.exit_with("1.16", 'echo jemrec-1.15.apk\n'), 1)
        self.assertEqual(self.exit_with("1.16", 'exit 0\n'), 1)

    def test_an_apk_name_that_only_contains_it_is_not(self):
        self.assertEqual(self.exit_with("1.1", 'echo jemrec-1.15.apk\n'), 1)
        self.assertEqual(self.exit_with("1.15", 'echo old-jemrec-1.15.apk\n'), 1)

    def test_no_release_by_that_tag_is_not(self):
        self.assertEqual(self.exit_with("1.16", NOT_FOUND), 1)

    def test_github_not_reached_is_could_not_tell(self):
        done = self.run_with("1.16", NOT_REACHED)
        self.assertEqual(done.returncode, 3)
        self.assertIn("connection refused", done.stderr)

    def test_any_other_answer_from_github_is_could_not_tell(self):
        for said in ("gh: Bad credentials (HTTP 401)",
                     "gh: API rate limit exceeded for installation ID 1. (HTTP 403)",
                     "gh: Server Error (HTTP 502)"):
            with self.subTest(said=said):
                self.assertEqual(self.exit_with("1.16", f'echo "{said}" >&2; exit 1\n'), 3)

    def test_a_failed_answer_naming_the_apk_is_not_released(self):
        # gh prints the error's body on stdout: only exit 0 lists assets.
        self.assertEqual(self.exit_with("1.15", 'echo jemrec-1.15.apk; echo "gh: Not Found (HTTP 404)" >&2; exit 1\n'), 1)
        self.assertEqual(self.exit_with("1.15", 'echo jemrec-1.15.apk; echo "gh: Server Error (HTTP 500)" >&2; exit 1\n'), 3)

    def test_the_version_is_asked_for_by_its_tag(self):
        asked = '[ "$1" = api ] && [ "$2" = "repos/{owner}/{repo}/releases/tags/1.15" ] && echo jemrec-1.15.apk\n'
        self.assertEqual(self.exit_with("1.15", asked), 0)

    def test_no_version_is_a_usage_error(self):
        self.assertEqual(self.exit_with(None, 'echo jemrec-.apk\n'), 2)
        self.assertEqual(self.exit_with("", 'echo jemrec-.apk\n'), 2)
        self.assertEqual(self.exit_with("v", 'echo jemrec-.apk\n'), 2)

    # Either spelling (1.16.1's review): a release made as v1.15 is 1.15
    # released, and the other way round.
    ONLY = 'case "$2" in */tags/{tag}) echo jemrec-1.15.apk ;; *) {other} ;; esac\n'
    MISSING = 'echo "gh: Not Found (HTTP 404)" >&2; exit 1'
    UNREACHED = 'echo "dial tcp: lookup api.github.com: no such host" >&2; exit 1'

    def test_a_release_under_the_other_spelling_is_released(self):
        self.assertEqual(self.exit_with("1.15", self.ONLY.format(tag="v1.15", other=self.MISSING)), 0)
        self.assertEqual(self.exit_with("v1.15", self.ONLY.format(tag="1.15", other=self.MISSING)), 0)

    def test_one_spelling_released_is_released_whatever_the_other_said(self):
        self.assertEqual(self.exit_with("1.15", self.ONLY.format(tag="v1.15", other=self.UNREACHED)), 0)

    def test_one_spelling_unknown_and_the_other_no_is_could_not_tell(self):
        body = 'case "$2" in */tags/v1.15) {u} ;; *) {m} ;; esac\n'.format(u=self.UNREACHED, m=self.MISSING)
        done = self.run_with("1.15", body)
        self.assertEqual(done.returncode, 3)
        self.assertIn("could not tell whether v1.15 is released", done.stderr)

    def test_both_spellings_are_asked_before_a_no(self):
        asked = 'echo "$2" >>"$(dirname "$0")/asked"; echo "gh: Not Found (HTTP 404)" >&2; exit 1\n'
        with tempfile.TemporaryDirectory() as tmp:
            gh = Path(tmp) / "gh"
            gh.write_text("#!/bin/sh\n" + asked)
            gh.chmod(gh.stat().st_mode | stat.S_IEXEC)
            env = dict(os.environ, PATH=f"{tmp}{os.pathsep}{os.environ['PATH']}")
            done = subprocess.run([str(SCRIPT), "v1.16"], env=env, capture_output=True, text=True)
            self.assertEqual(done.returncode, 1)
            self.assertEqual((Path(tmp) / "asked").read_text().split(),
                             ["repos/{owner}/{repo}/releases/tags/1.16", "repos/{owner}/{repo}/releases/tags/v1.16"])


if __name__ == "__main__":
    unittest.main()
