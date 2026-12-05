"""tools/sarif_without.py: what goes out of CodeQL's SARIF, and what stays.

The shape is CodeQL's own (SARIF 2.1.0): a result's first location's
artifactLocation.uri is a path from the repository's root, with
uriBaseId %SRCROOT%.
"""
import contextlib
import io
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import sarif_without as sw  # noqa: E402


def result(rule, uri):
    return {"ruleId": rule, "locations": [{"physicalLocation": {
        "artifactLocation": {"uri": uri, "uriBaseId": "%SRCROOT%"}}}]}


def sarif(*results):
    return {"version": "2.1.0", "runs": [{"tool": {"driver": {"name": "CodeQL"}}, "results": list(results)}]}


class Without(unittest.TestCase):
    def test_the_folders_results_go_and_the_apps_stay(self):
        app = result("java/insecure-trustmanager", "app/src/main/java/com/jemcik/jemrec/adb/AdbTransport.kt")
        lib = result("java/insecure-trustmanager", "libadb/src/main/java/io/github/muntashirakon/adb/SslUtils.java")
        out, gone = sw.without(sarif(app, lib, result("java/unused-parameter", "libadb/x/A.java")),
                               sw.folders_of(["libadb"]))
        self.assertEqual(out["runs"][0]["results"], [app])
        self.assertEqual(gone, {"java/insecure-trustmanager": 1, "java/unused-parameter": 1})

    def test_a_folder_is_a_folder_not_a_prefix_of_a_name(self):
        other = result("r", "libadb-other/A.java")
        out, gone = sw.without(sarif(other), sw.folders_of(["libadb/"]))
        self.assertEqual(out["runs"][0]["results"], [other])
        self.assertEqual(sum(gone.values()), 0)

    def test_a_result_it_cannot_place_is_kept(self):
        nowhere = {"ruleId": "r", "message": {"text": "no location"}}
        absolute = result("r", "file:///home/runner/work/JemRec/JemRec/libadb/A.java")
        out, _ = sw.without(sarif(nowhere, absolute), sw.folders_of(["libadb"]))
        self.assertEqual(out["runs"][0]["results"], [nowhere, absolute])

    def test_a_dotted_path_is_read_as_the_same_path(self):
        out, gone = sw.without(sarif(result("r", "./libadb/A.java")), sw.folders_of(["libadb"]))
        self.assertEqual(out["runs"][0]["results"], [])
        self.assertEqual(gone, {"r": 1})


class Main(unittest.TestCase):
    def test_each_file_rewritten_and_said(self):
        with tempfile.TemporaryDirectory() as folder:
            path = os.path.join(folder, "java.sarif")
            with open(path, "w") as f:
                json.dump(sarif(result("a", "app/A.kt"), result("b", "libadb/B.java")), f)
            said = io.StringIO()
            with contextlib.redirect_stdout(said):
                self.assertEqual(sw.main(["sarif_without.py", folder, "libadb/"]), 0)
            with open(path) as f:
                self.assertEqual([r["ruleId"] for r in json.load(f)["runs"][0]["results"]], ["a"])
            self.assertIn("java.sarif: 1 result(s) in libadb/ taken out (b 1)", said.getvalue())

    def test_too_few_arguments_say_the_usage(self):
        said = io.StringIO()
        with contextlib.redirect_stderr(said):
            self.assertEqual(sw.main(["sarif_without.py", "sarif"]), 2)
        self.assertTrue(said.getvalue().startswith("Usage: python3 tools/sarif_without.py"))

    def test_no_sarif_at_all_fails(self):
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(sw.main(["sarif_without.py", folder, "libadb/"]), 1)


if __name__ == "__main__":
    unittest.main()
