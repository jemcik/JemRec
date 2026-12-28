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


def unread(text, uri="app/src/main/java/com/jemcik/jemrec/recorder/StartWithoutWifi.kt"):
    """java/local-variable-is-never-read as CodeQL writes it: no region, the
    variable's type and name in the message."""
    return dict(result(sw.UNREAD, uri), message={"text": text})


class WithoutCompilerMade(unittest.TestCase):
    """The data-object variable the Kotlin compiler makes (alerts 39 to 153,
    github/codeql#22987), and nothing that the source declares."""

    def test_the_compilers_variable_goes(self):
        made = unread("Variable 'NotSet tmp0_other_with_cast' is never read.")
        out, gone = sw.without_compiler_made(sarif(made))
        self.assertEqual(out["runs"][0]["results"], [])
        self.assertEqual(gone, {sw.UNREAD: 1})

    def test_githubs_joined_lines_go_when_every_one_is_the_compilers(self):
        # Alert 77's message as GitHub's SARIF gives it, nine data objects.
        joined = unread("\n".join(f"Variable '{name} tmp0_other_with_cast' is never read." for name in (
            "Empty", "Gone", "Busy", "Skipped", "NotAnswered", "GreetingHangUp", "GreetingFailed",
            "SaveAgain", "Later")))
        out, _ = sw.without_compiler_made(sarif(joined, unread("Variable 'Unknown tmp1_other_with_cast' is never read.")))
        self.assertEqual(out["runs"][0]["results"], [])

    def test_a_variable_the_source_declares_stays(self):
        kotlin = unread("Variable 'int plantA' is never read.")
        java = unread("Variable 'int plantA' is never read.", "shellserver/src/com/jemcik/jemrec/shell/Calls.java")
        # A name like the compiler's, written by hand without its tmp prefix.
        like = unread("Variable 'NotSet other_with_cast' is never read.")
        out, gone = sw.without_compiler_made(sarif(kotlin, java, like))
        self.assertEqual(out["runs"][0]["results"], [kotlin, java, like])
        self.assertEqual(sum(gone.values()), 0)

    def test_one_declared_variable_among_the_compilers_keeps_the_whole_result(self):
        mixed = unread("Variable 'NotSet tmp0_other_with_cast' is never read.\n"
                       "Variable 'String unused' is never read.")
        out, _ = sw.without_compiler_made(sarif(mixed))
        self.assertEqual(out["runs"][0]["results"], [mixed])

    def test_only_the_unread_variable_query_is_read_so(self):
        other = dict(result("java/unused-parameter", "app/A.kt"),
                     message={"text": "Variable 'NotSet tmp0_other_with_cast' is never read."})
        out, _ = sw.without_compiler_made(sarif(other))
        self.assertEqual(out["runs"][0]["results"], [other])

    def test_a_message_it_cannot_read_is_kept(self):
        none = result(sw.UNREAD, "app/A.kt")
        empty = unread("")
        odd = dict(result(sw.UNREAD, "app/A.kt"), message="Variable 'NotSet tmp0_other_with_cast' is never read.")
        tail = unread("Variable 'NotSet tmp0_other_with_cast' is never read. And more")
        out, _ = sw.without_compiler_made(sarif(none, empty, odd, tail))
        self.assertEqual(out["runs"][0]["results"], [none, empty, odd, tail])


class WithoutOutOfPlace(unittest.TestCase):
    """Two queries in the code they cannot judge: spacing in Kotlin, null
    checks in the recorder that NullAway asks for. Elsewhere they stay."""
    SPACING = "java/whitespace-contradicts-precedence"
    NULL_CHECK = "java/useless-null-check"
    KOTLIN = "app/src/main/java/com/jemcik/jemrec/system/UsbDefault.kt"
    RECORDER = "shellserver/src/com/jemcik/jemrec/shell/Calls.java"

    def left(self, *results):
        out, gone = sw.without_out_of_place(sarif(*results))
        return out["runs"][0]["results"], gone

    def test_they_go_where_they_are_wrong(self):
        # Alerts 175, 176 and 172.
        kept, gone = self.left(result(self.SPACING, self.KOTLIN), result(self.SPACING, self.KOTLIN),
                               result(self.NULL_CHECK, self.RECORDER))
        self.assertEqual(kept, [])
        self.assertEqual(gone, {self.SPACING: 2, self.NULL_CHECK: 1})

    def test_kotlin_is_kotlin_in_any_folder_and_a_dotted_path_the_same_path(self):
        kept, gone = self.left(result(self.SPACING, "probes/src/A.kt"), result(self.NULL_CHECK, "./" + self.RECORDER))
        self.assertEqual(kept, [])
        self.assertEqual(sum(gone.values()), 2)

    def test_they_stay_everywhere_else(self):
        stay = [result(self.SPACING, self.RECORDER), result(self.NULL_CHECK, self.KOTLIN),
                # scrcpy's file in the recorder: NullAway does not read it.
                result(self.NULL_CHECK, "shellserver/src/com/genymobile/scrcpy/util/IO.java"),
                # Nor any other folder that only begins or ends like its own.
                result(self.NULL_CHECK, "shellserver/src/com/jemcik/jemrec/Other.java"),
                result(self.NULL_CHECK, "shellserver/src/com/jemcik/jemrec/shellother/A.java"),
                result(self.NULL_CHECK, "shellserver/tests/com/jemcik/jemrec/shell/CallsTest.java"),
                result(self.SPACING, "app/build.gradle.kts"),
                result(self.SPACING, "app/src/main/java/A.kt.java")]
        kept, gone = self.left(*stay)
        self.assertEqual(kept, stay)
        self.assertEqual(sum(gone.values()), 0)

    def test_other_queries_stay_in_those_files(self):
        stay = [result("java/log-injection", self.KOTLIN), result("java/toctou-race-condition", self.RECORDER)]
        self.assertEqual(self.left(*stay)[0], stay)

    def test_a_result_it_cannot_place_is_kept(self):
        stay = [{"ruleId": self.SPACING, "message": {"text": "no location"}}, {"message": {"text": "no rule"}}]
        self.assertEqual(self.left(*stay)[0], stay)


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

    def test_a_run_with_null_or_no_results_is_left_as_it_is(self):
        runs = {"version": "2.1.0", "runs": [{"results": None}, {"tool": {}}]}
        out, gone = sw.without(runs, sw.folders_of(["libadb"]))
        out, made = sw.without_compiler_made(out)
        out, wrong = sw.without_out_of_place(out)
        self.assertEqual(out["runs"], [{"results": None}, {"tool": {}}])
        self.assertEqual(sum(gone.values()) + sum(made.values()) + sum(wrong.values()), 0)

    def test_a_dotted_path_is_read_as_the_same_path(self):
        out, gone = sw.without(sarif(result("r", "./libadb/A.java")), sw.folders_of(["libadb"]))
        self.assertEqual(out["runs"][0]["results"], [])
        self.assertEqual(gone, {"r": 1})


class Main(unittest.TestCase):
    def test_each_file_rewritten_and_said(self):
        with tempfile.TemporaryDirectory() as folder:
            path = os.path.join(folder, "java.sarif")
            with open(path, "w") as f:
                json.dump(sarif(result("a", "app/A.kt"), result("b", "libadb/B.java"),
                                unread("Variable 'Unknown tmp0_other_with_cast' is never read."),
                                unread("Variable 'int plantA' is never read."),
                                result("java/whitespace-contradicts-precedence", "app/A.kt")), f)
            said = io.StringIO()
            with contextlib.redirect_stdout(said):
                self.assertEqual(sw.main(["sarif_without.py", folder, "libadb/"]), 0)
            with open(path) as f:
                kept = json.load(f)["runs"][0]["results"]
            self.assertEqual([r["ruleId"] for r in kept], ["a", sw.UNREAD])
            self.assertEqual(kept[1]["message"]["text"], "Variable 'int plantA' is never read.")
            self.assertIn("java.sarif: 1 result(s) in libadb/ taken out (b 1)", said.getvalue())
            self.assertIn("java.sarif: 1 result(s) about the Kotlin compiler's own variables taken out "
                          "(java/local-variable-is-never-read 1)", said.getvalue())
            self.assertIn("java.sarif: 1 result(s) of queries that cannot judge the file taken out "
                          "(java/whitespace-contradicts-precedence 1)", said.getvalue())

    def test_none_said_as_none(self):
        with tempfile.TemporaryDirectory() as folder:
            with open(os.path.join(folder, "java.sarif"), "w") as f:
                json.dump(sarif(result("a", "app/A.kt")), f)
            said = io.StringIO()
            with contextlib.redirect_stdout(said):
                self.assertEqual(sw.main(["sarif_without.py", folder, "libadb/"]), 0)
            self.assertIn("compiler's own variables taken out (none)", said.getvalue())
            self.assertIn("cannot judge the file taken out (none)", said.getvalue())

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
