"""Tests of tools/emulator_checks.py's own decisions, off any emulator: which
checks a change takes, the readers of the emulator's faults, the history.

    python3 -m unittest discover -s tools/tests

The readers are held to real lines, kept in fixtures/ from runs on the
Android 17 AVD (2026-11-29): the radio race of tmp/emu17-call-loss, and
1.13.1's run's audio server crashes, with one under a CFI check (2026-11-30);
and on the Android 16 AVD (2026-11-30), the save line logcat lost."""
import ast
import contextlib
import datetime
import gzip
import importlib.util
import inspect
import io
import os
import shlex
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import unittest.mock

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
spec = importlib.util.spec_from_file_location("emulator_checks", os.path.join(ROOT, "tools", "emulator_checks.py"))
ec = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ec)


def fixture(name):
    with open(os.path.join(HERE, "fixtures", name)) as f:
        return f.read().splitlines()


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True, cwd=ROOT, check=True).stdout


NAMES = [c.__name__ for c in ec.CHECKS]


class Imports(unittest.TestCase):
    """The script loads everything as it starts: Python may be replaced
    under a run that takes hours (Homebrew's upgrade of 2026-12-11)."""

    def test_nothing_is_imported_later(self):
        with open(ec.__file__) as f:
            tree = ast.parse(f.read())
        at_the_start = {id(node) for top in tree.body if not isinstance(top, (ast.FunctionDef, ast.ClassDef))
                        for node in ast.walk(top)}
        late = [f"line {node.lineno}: {ast.unparse(node)}" for node in ast.walk(tree)
                if isinstance(node, (ast.Import, ast.ImportFrom)) and id(node) not in at_the_start]
        self.assertEqual([], late)

    def test_nor_by_what_it_calls(self):
        # With every import refused once the script is loaded, as with
        # Python's files gone: a time read, a zip written and read, and a
        # check's failure printed, as a run does hours in.
        said = subprocess.run([sys.executable, "-c", f"""
import importlib.util, sys
spec = importlib.util.spec_from_file_location("ec", {ec.__file__!r})
ec = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ec)
import io
class Gone:
    def find_spec(self, name, path=None, target=None):
        print("loaded late:", name)
sys.meta_path.insert(0, Gone())
ec.datetime.datetime.strptime("2026-12-11 14:40", "%Y-%m-%d %H:%M")
kept = io.BytesIO()
with ec.zipfile.ZipFile(kept, "w") as z:
    z.writestr("classes.dex", b"dex")
ec.zipfile.ZipFile(kept).read("classes.dex")
try:
    ec.re.serch
except AttributeError:
    ec.traceback.print_exc()
"""], capture_output=True, text=True, cwd=ROOT)
        self.assertEqual("", said.stdout)
        self.assertEqual(0, said.returncode, said.stderr)


class RunAs(unittest.TestCase):
    """Nothing is read or written with run-as: the checks run the shrunk
    build, which is not debuggable, and run-as refuses it - the app's files
    are reached as root (su, app_file). folder_out_of_reach used it in
    1.19.1's first draft, and would have failed on every AVD."""

    def test_no_command_uses_run_as(self):
        with open(ec.__file__) as f:
            tree = ast.parse(f.read())
        docstrings = {id(node.body[0].value) for node in ast.walk(tree)
                      if isinstance(node, (ast.Module, ast.FunctionDef, ast.ClassDef)) and node.body
                      and isinstance(node.body[0], ast.Expr) and isinstance(node.body[0].value, ast.Constant)}
        used = [f"line {node.lineno}" for node in ast.walk(tree)
                if isinstance(node, ast.Constant) and isinstance(node.value, str) and "run-as" in node.value
                and id(node) not in docstrings]
        self.assertEqual([], used)


class MissedNotice(unittest.TestCase):
    def test_the_notices_id_is_the_apps(self):
        # MissedCallNotice.idFor: 70000 and String.hashCode's low 16 bits.
        # "abc".hashCode() is 96354 in Java; a recorder's name wraps past
        # 32 bits, as Java's int does.
        self.assertEqual(ec.missed_notice_id("abc"), 70_000 + (96354 & 0xFFFF))
        name = "jemrec_rec_1796562227900_msgnone_in.dat"
        h = 0
        for ch in name:
            h = (h * 31 + ord(ch)) % (1 << 32)
        self.assertEqual(ec.missed_notice_id(name), 70_000 + (h & 0xFFFF))
        self.assertTrue(70_000 <= ec.missed_notice_id(name) < 70_000 + 65_536)

    def test_new_files_take_the_answering_checks(self):
        for path in ("shellserver/src/com/jemcik/jemrec/shell/MissedMark.java",
                     "shellserver/src/com/jemcik/jemrec/shell/Calls.java",
                     "app/src/main/java/com/jemcik/jemrec/calls/MissedCallNotice.kt",
                     "app/src/main/java/com/jemcik/jemrec/recordings/AfterSave.kt",
                     "app/src/main/java/com/jemcik/jemrec/recordings/AfterSaveReaction.kt",
                     "app/src/main/java/com/jemcik/jemrec/calls/AfterCall.kt",
                     "app/src/debug/java/com/jemcik/jemrec/diag/ops/HangUpOp.kt"):
            self.assertIn("answer", ec.tags_of(path), path)
        # AfterCall makes the Missed calls channel greeting_hangup reads.
        self.assertIn("greeting_hangup_by_user", ec.TAGS["answer"])

    def test_the_notification_icons_take_every_check_that_posts_one(self):
        # Drawn by the call, message, question, playback and pairing
        # notifications: a change to one runs those, not the screens alone.
        for name in ("ic_notify_mic.xml", "ic_notify_missed_call.xml", "ic_notify_send.xml"):
            tags = ec.tags_of("app/src/main/res/drawable/" + name)
            for tag in ("call", "answer", "ask", "play", "debugging", "screens"):
                self.assertIn(tag, tags, name)
        self.assertEqual(ec.tags_of("app/src/main/res/values/strings.xml"), ("screens",))


class Tags(unittest.TestCase):
    def test_every_check_has_a_tag_and_every_tag_names_checks(self):
        tagged = set(ec.CORE).union(*ec.TAGS.values())
        self.assertEqual(sorted(set(NAMES) - tagged), [])
        self.assertEqual(sorted(tagged - set(NAMES)), [])
        self.assertEqual(len(NAMES), len(set(NAMES)))

    def test_the_core_is_about_ten_checks(self):
        self.assertTrue(8 <= len(ec.CORE) <= 12, ec.CORE)

    def test_every_pattern_names_known_tags(self):
        for pattern, tags in ec.FILE_TAGS:
            for tag in tags:
                self.assertIn(tag, set(ec.TAGS) | {"core", "full"}, pattern)

    def test_every_source_file_is_mapped(self):
        # A file no pattern maps takes every check: a new one is mapped here,
        # where its tags are thought about, not by the fallback.
        files = git("ls-files", "app/src/main", "app/src/debug", "shellserver/src", "shellserver/probe").split()
        self.assertGreater(len(files), 300)
        self.assertEqual([f for f in files if ec.tags_of(f) is None], [])

    def test_every_tracked_file_is_mapped(self):
        files = git("ls-files").split()
        self.assertEqual([f for f in files if ec.tags_of(f) is None], [])

    def test_the_adb_client_takes_every_check_and_its_papers_none(self):
        # Its code is the transport every check starts through (1.14); its
        # tests, lint rules, hashes, notes and licences reach no phone.
        for f in ("libadb/src/main/java/io/github/muntashirakon/adb/AdbConnection.java",
                  "libadb/src/main/AndroidManifest.xml", "libadb/build.gradle.kts"):
            self.assertEqual(ec.tags_of(f), ("full",), f)
        for f in ("libadb/src/test/java/io/github/muntashirakon/adb/OpenTest.java", "libadb/lint.xml",
                  "libadb/UPSTREAM.sha256", "libadb/COPYING", "libadb/LICENSES/MIT", "libadb/PATCHES.md"):
            self.assertEqual(ec.tags_of(f), (), f)

    def test_what_reaches_neither_the_apk_nor_a_check_takes_nothing(self):
        # 2026-12-12: an Ideas form and an FAQ entry booted the Android 12
        # AVD for four core checks of an APK they had not changed.
        for f in ("README.md", "CLAUDE.md", "docs/index.html", "docs/DEVELOPMENT.md", "docs/jemrec.css",
                  "fastlane/metadata/android/en-US/changelogs/1.txt", ".github/DISCUSSION_TEMPLATE/ideas.yml",
                  ".github/workflows/build.yml", ".gitignore", "LICENSE", "tools/build_site.py", "tools/shoot.py",
                  "tools/hooks/jemrec_guard.py", "tools/tests/test_emulator_checks.py",
                  "app/src/test/java/com/jemcik/jemrec/ui/screens/SettingsScreenTest.kt",
                  "app/pure-tests/build.gradle.kts", "shellserver/tests/build.gradle.kts",
                  "shellserver/lint/build.gradle.kts", "app/lint.xml", "shellprobe/README.md"):
            self.assertEqual(ec.tags_of(f), (), f)
        names, platform, why = ec.pick(["README.md", "docs/index.html", "tools/build_site.py",
                                        ".github/DISCUSSION_TEMPLATE/ideas.yml"])
        self.assertEqual((names, platform), ([], False))
        self.assertEqual(len(why), 4, why)

    def test_the_licence_texts_the_app_ships_take_the_core(self):
        # In the APK, though no check reads them: mapped before *.md and
        # *LICENSE*, which take nothing.
        files = git("ls-files", "app/src/main/assets/licenses").split()
        self.assertGreater(len(files), 3)
        for f in files:
            self.assertEqual(ec.tags_of(f), ("core",), f)

    def test_a_doc_beside_an_app_file_takes_what_the_app_file_takes(self):
        settings = "app/src/main/java/com/jemcik/jemrec/ui/SettingsScreen.kt"
        both, _, _ = ec.pick(["README.md", settings])
        alone, _, _ = ec.pick([settings])
        self.assertEqual(both, alone)
        self.assertTrue(set(ec.CORE) <= set(both))

    def test_a_change_to_this_script_that_reaches_no_check_takes_nothing(self):
        self.assertEqual(ec.pick([ec.SCRIPT], script=set())[0], [])
        names, _, _ = ec.pick([ec.SCRIPT], script={"ringing"})
        self.assertEqual(set(names), set(ec.CORE) | {"ringing"})

    def test_nothing_to_run_stops_before_the_build(self):
        # --serial with no emulator behind it: a run that went on would be
        # refused there (only_an_emulator), not build or boot anything.
        with tempfile.TemporaryDirectory() as tmp:
            listed = os.path.join(tmp, "files")
            with open(listed, "w") as out:
                out.write("README.md\ndocs/index.html\n")
            said = subprocess.run([sys.executable, "-I", os.path.join(ROOT, "tools", "emulator_checks.py"),
                                   "--files", listed, "--serial", "not-an-emulator"],
                                  capture_output=True, text=True, cwd=ROOT, timeout=60)
        self.assertEqual(said.returncode, 0, said.stdout + said.stderr)
        self.assertIn("nothing to run: no change reaches the APK or a check", said.stdout)
        self.assertNotIn("building", said.stdout)

    def test_greeting_moves_is_quarantined_on_17_alone(self):
        self.assertEqual([k for k in ec.QUARANTINE if k[0] == "greeting_moves"], [("greeting_moves", "37")])

    def test_quarantine_names_checks_and_versions(self):
        for (name, sdk), (since, why) in ec.QUARANTINE.items():
            self.assertIn(name, NAMES)
            self.assertIn(sdk, ec.SDKS)
            datetime.date.fromisoformat(since)
            self.assertTrue(why)


def have(sha):
    """Whether the history holds [sha]: a shallow clone may not."""
    return subprocess.run(["git", "cat-file", "-e", f"{sha}^{{commit}}"], cwd=ROOT).returncode == 0


RELEASES = ("5935f07", "46acb30", "3dd0a02", "87bab4b", "cb48808", "6fb160c")


def release(sha):
    """A release commit's files; those whose one change is the version; the
    checks its change of the script reaches."""
    files = git("show", "--name-only", "--format=", sha).split()
    diff = git("show", "--format=", sha, "--", "gradle.properties")
    script = None
    if ec.SCRIPT in files:
        script = ec.script_checks(git("show", f"{sha}^:{ec.SCRIPT}"), git("show", f"{sha}:{ec.SCRIPT}"))
    return files, ({"gradle.properties"} if ec.version_only_change(diff) else set()), script


@unittest.skipUnless(all(have(sha) for sha in RELEASES), "the history does not reach the releases picked from")
class Picks(unittest.TestCase):
    """What the tiers would have taken for releases that are on main."""

    def test_a_settings_line_takes_the_screens_on_two_avds(self):
        files, version_only, script = release("5935f07")  # 1.10: Settings, and its new check
        names, four, _ = ec.pick(files, version_only, script)
        self.assertFalse(four)
        self.assertIn("port_opened_elsewhere", script)
        # Checks of that release since cut or merged are no checks now.
        self.assertEqual(set(names), set(ec.CORE) | set(ec.TAGS["screens"]) | script & set(NAMES))

    def test_a_new_check_and_a_changed_one_are_taken_with_what_uses_them(self):
        files, _, script = release("46acb30")  # 1.13.1: side_capture changed
        self.assertEqual(script, {"side_capture"})

    def test_a_change_to_the_runner_takes_every_check(self):
        _, _, script = release("3dd0a02")  # 1.11: set_up follows a port left open
        self.assertIsNone(script)

    def test_words_alone_take_no_check(self):
        old = 'def ringing():\n    """An outgoing call."""\n    return 1\n\nCHECKS = [ringing]\n'
        new = 'def ringing():\n    """An outgoing call, saved."""\n    # why\n    return 1\n\nCHECKS = [ringing]\n'
        self.assertEqual(ec.script_checks(old, new), set())

    def test_a_statement_no_name_holds_takes_every_check(self):
        old = "def a():\n    return 1\n\nCHECKS = [a]\n"
        self.assertIsNone(ec.script_checks(old, old + "X, Y = 1, 2\n"))
        self.assertIsNone(ec.script_checks(old, old + "a.told = False\n"))

    def test_a_helper_takes_the_checks_that_use_it(self):
        old = "def helper():\n    return 1\n\ndef a():\n    return helper()\n\ndef b():\n    return 2\n\nCHECKS = [a, b]\n"
        new = old.replace("return 1", "return 3")
        self.assertEqual(ec.script_checks(old, new), {"a"})
        self.assertEqual(ec.script_checks(old, new.replace("CHECKS = [a, b]", "def c():\n    return 4\n\nCHECKS = [a, b, c]")),
                         {"a", "c"})

    def test_a_call_path_change_takes_its_tags_on_all_six_versions(self):
        names, platform, why = ec.pick(*release("46acb30"))  # 1.13.1
        self.assertTrue(platform)
        self.assertTrue(set(ec.TAGS["call"]) | set(ec.TAGS["answer"]) <= set(names))
        self.assertLess(len(names), len(NAMES), why)
        plan = ec.spread(names, platform)
        self.assertEqual(sorted(plan), sorted(ec.SDKS))
        for sdk in ec.DEPTH_SDKS:
            self.assertEqual(set(plan[sdk]) | (set(names) & set(ec.COVERED_BY)), set(names), sdk)
        for sdk in ec.TWO_SDKS + ec.BETWEEN_SDKS:
            self.assertTrue(set(plan[sdk]) <= set(ec.CORE) | set(ec.VERSIONED) | set(ec.KEPT_ON.get(sdk, ())), sdk)
            self.assertTrue(set(ec.CORE) <= set(plan[sdk]), sdk)

    def test_a_build_file_takes_every_check(self):
        for sha in ("87bab4b", "cb48808", "6fb160c"):  # 1.3: Gradle; 1.9.1: a build file; 1.12: the manifest
            names, four, _ = ec.pick(*release(sha))
            self.assertEqual(names, NAMES, sha)
            self.assertTrue(four, sha)

    def test_the_picks_keep_the_checks_order(self):
        names, _, _ = ec.pick(*release("46acb30"))
        self.assertEqual(names, [n for n in NAMES if n in names])

    def test_a_version_bump_alone_is_no_build_change(self):
        _, version_only, _ = release("46acb30")
        self.assertEqual(version_only, {"gradle.properties"})
        names, four, _ = ec.pick(["gradle.properties"], version_only)
        self.assertEqual(set(names), set(ec.CORE))
        self.assertFalse(four)

    def test_a_property_beside_the_version_is(self):
        diff = "+++ b/gradle.properties\n-jemrecVersionCode=11301\n+jemrecVersionCode=11302\n+org.gradle.jvmargs=-Xmx4g\n"
        self.assertFalse(ec.version_only_change(diff))

    def test_an_unmapped_file_takes_every_check(self):
        names, four, why = ec.pick(["somewhere/new.thing"])
        self.assertEqual(names, NAMES)
        self.assertTrue(four)
        self.assertIn("no pattern", why[0])

    def test_this_script_takes_every_check(self):
        names, _, _ = ec.pick(["tools/emulator_checks.py"])
        self.assertEqual(names, NAMES)

    @unittest.skipUnless(have("309e40a"), "the history does not reach 1.16.1")
    def test_1_16_1s_comments_beside_the_version_are_no_build_change(self):
        self.assertTrue(ec.version_only_change(git("diff", "945dba7", "309e40a", "--", "gradle.properties")))

    def test_comments_and_blank_lines_alone_are_no_build_change(self):
        diff = "+++ b/gradle.properties\n-# old words\n+# new words\n+\n+! another comment\n"
        self.assertTrue(ec.version_only_change(diff))

    def test_a_continued_line_is_no_comment(self):
        diff = ("+++ b/gradle.properties\n org.gradle.jvmargs=-Xmx3g \\\n-# -Dfile.encoding=UTF-8\n"
                "+# -Dfile.encoding=UTF-16\n")
        self.assertFalse(ec.version_only_change(diff))


def checks_source(helper="return 1", other="return 2", env="return 0", doc="An outgoing call."):
    """A made script: check [a] reaches [helper]; check b reaches nothing
    of its own; set_up is what every check runs inside (ENV_ROOTS), and
    [other] is reached by nothing."""
    return (f'def set_up():\n    {env}\n\n'
            f'def helper():\n    {helper}\n\n'
            f'def other():\n    {other}\n\n'
            f'def a():\n    """{doc}"""\n    return helper()\n\n'
            f'def b():\n    return 3\n\n'
            f'CHECKS = [a, b]\n')


class CodeKeys(unittest.TestCase):
    """A check's code key (code_keys): its own code, every helper it reaches,
    and what every check runs inside (ENV_ROOTS) - and nothing else."""

    def keys(self, source):
        return ec.code_keys(source)[0]

    def test_a_helper_changes_the_checks_that_reach_it_and_no_other(self):
        before, after = self.keys(checks_source()), self.keys(checks_source(helper="return 4"))
        self.assertNotEqual(before["a"], after["a"])
        self.assertEqual(before["b"], after["b"])

    def test_a_change_no_check_reaches_changes_no_key(self):
        self.assertEqual(self.keys(checks_source()), self.keys(checks_source(other="return 5")))
        self.assertEqual(ec.script_checks(checks_source(), checks_source(other="return 5")), set())

    def test_words_change_no_key(self):
        self.assertEqual(self.keys(checks_source()), self.keys(checks_source(doc="An outgoing call, saved.")))

    def test_what_every_check_runs_inside_changes_every_key(self):
        before, after = self.keys(checks_source()), self.keys(checks_source(env="return 9"))
        self.assertTrue(all(before[c] != after[c] for c in ("a", "b")))
        self.assertIsNone(ec.script_checks(checks_source(), checks_source(env="return 9")))

    def test_an_attribute_is_no_use_of_a_name(self):
        # adb's subprocess.run took every check to the runner's run (1.16.1).
        source = ("def wait():\n    return {}\n\n"
                  "def a(proc):\n    return proc.wait()\n\n"
                  "CHECKS = [a]\n")
        self.assertEqual(self.keys(source), self.keys(source.replace("return {}", "return []")))

    def test_a_global_set_at_run_time_reaches_what_it_is_set_to(self):
        source = ("KEEPER = None\n\n"
                  "class Keeper:\n    def lines(self):\n        return 1\n\n"
                  "def main():\n    global KEEPER\n    KEEPER = Keeper()\n\n"
                  "def a():\n    return KEEPER.lines()\n\n"
                  "CHECKS = [a]\n")
        self.assertNotEqual(self.keys(source)["a"], self.keys(source.replace("return 1", "return 2"))["a"])

    def test_another_check_is_reached_where_called_not_where_compared(self):
        source = ("def b():\n    return 1\n\n"
                  "def order(check):\n    return check is b\n\n"
                  "def a():\n    return order(a)\n\n"
                  "def c():\n    return b()\n\n"
                  "CHECKS = [a, b, c]\n")
        before, after = self.keys(source), self.keys(source.replace("return 1", "return 2"))
        self.assertEqual(before["a"], after["a"])
        self.assertNotEqual(before["c"], after["c"])

    def test_a_statement_no_name_holds_changes_every_key(self):
        # pick takes every check for it (script_checks: None), and the skip
        # must not then leave them all out (review round 1).
        before = checks_source() + "a.told = False\n"
        after = checks_source() + "a.told = True\n"
        self.assertIsNone(ec.script_checks(before, after))
        self.assertTrue(all(self.keys(before)[c] != self.keys(after)[c] for c in ("a", "b")))

    def test_the_files_a_name_stands_for_are_in_the_key_of_the_checks_reaching_it(self):
        source = ("PROBES = 'shellserver/probe'\n\n"
                  "def a():\n    return PROBES\n\n"
                  "def b():\n    return 3\n\n"
                  "CHECKS = [a, b]\n")
        before = ec.code_keys(source, {"PROBES": "1111"})[0]
        after = ec.code_keys(source, {"PROBES": "2222"})[0]
        self.assertNotEqual(before["a"], after["a"])
        self.assertEqual(before["b"], after["b"])

    def test_the_stand_ins_sources_are_what_they_are_built_from(self):
        sources = [os.path.relpath(p, ROOT) for p in ec.probe_sources()]
        self.assertIn("shellserver/probe/build-probe.sh", sources)
        self.assertTrue(any(p.startswith("shellserver/probe/standin/") and p.endswith(".java") for p in sources))
        self.assertTrue(any(p.startswith("shellserver/src/") for p in sources))
        self.assertFalse([p for p in sources if p.endswith(".jar") or "/build/" in p])
        self.assertEqual(set(ec.INPUT_FILES), {"PROBE_DIR"})
        # Every check that builds a stand-in reaches it.
        uses = {name: used for name, (_, used) in ec._defined(self.source()).items()}
        for name in ("prepare_fake_call", "standin_apk"):
            self.assertIn("PROBE_DIR", ec._reach(uses, name), name)

    def test_the_quarantine_and_the_tags_reach_no_check(self):
        source = self.source()
        for old, new in (('("greeting_moves", "37"): (', '("ringing", "31"): ("2026-12-09", "x"), ("greeting_moves", "37"): ('),
                         ('"call": ("ringing", ', '"call": ("incoming", "ringing", ')):
            self.assertEqual(source.count(old), 1, old)
            self.assertEqual(ec.script_checks(source, source.replace(old, new)), set(), old)

    @unittest.skipUnless(have("309e40a"), "the history does not reach 1.16.1")
    def test_1_16_1s_runner_change_takes_every_check(self):
        # _tries learnt to run again a pass the audio server's crash may
        # have reached, and to wait before every try.
        self.assertIsNone(ec.script_checks(git("show", f"945dba7:{ec.SCRIPT}"), git("show", f"309e40a:{ec.SCRIPT}")))

    def source(self):
        with open(os.path.join(ROOT, ec.SCRIPT)) as f:
            return f.read()

    def test_no_check_is_part_of_what_every_check_runs_inside(self):
        uses = {name: used for name, (_, used) in ec._defined(self.source()).items()}
        env = set().union(*(ec._reach(uses, root) for root in ec.ENV_ROOTS))
        self.assertTrue(set(ec.ENV_ROOTS) <= set(uses), set(ec.ENV_ROOTS) - set(uses))
        self.assertEqual(sorted(env & set(NAMES)), [])
        # Its helpers are: a check reaches the runner's adb through them.
        self.assertTrue({"set_up", "_tries", "adb", "audioserver_in_pass", "EMULATOR_FLAGS"} <= env)

    def test_every_name_main_run_avds_and_check_here_use_is_placed(self):
        uses = {name: used for name, (_, used) in ec._defined(self.source()).items()}
        env = set().union(*(ec._reach(uses, root) for root in ec.ENV_ROOTS))
        named = set()
        for runner in ("main", "run_avds", "check_here"):
            self.assertEqual(sorted(uses[runner] - env - set(ec.NOT_ENV)), [], runner)
            named |= uses[runner]
        self.assertEqual(sorted(set(ec.NOT_ENV) - named), [], "NOT_ENV names what none of the three uses")
        self.assertEqual(sorted(set(ec.NOT_ENV) & env), [], "NOT_ENV names what every check runs inside")

    def test_nothing_is_looked_up_by_name_at_run_time(self):
        # What static selection missed in STARTS (FSE 2016, 4.3): reflection,
        # a use by a name made at run time.
        import ast
        for node in ast.walk(ast.parse(self.source())):
            if isinstance(node, ast.Call) and isinstance(node.func, ast.Name):
                self.assertNotIn(node.func.id, {"globals", "vars", "locals", "eval", "exec", "__import__"},
                                 ast.unparse(node))
                if node.func.id in ("getattr", "setattr", "hasattr"):
                    self.assertTrue(len(node.args) > 1 and isinstance(node.args[1], ast.Constant), ast.unparse(node))
            if isinstance(node, ast.Attribute):
                self.assertNotIn(node.attr, {"modules", "__dict__", "import_module"}, ast.unparse(node))


class ApkKey(unittest.TestCase):
    """The APK's content key: what Android installs, not the commit AGP
    writes into it."""

    def apk(self, entries, stored=(), pad=0):
        """A made APK of [entries], deflated but those named in [stored],
        after the commit's entry (VCS_ENTRY, left out of the key), [pad]
        bytes stored, when [pad]: it moves the rest, as in a real build."""
        import zipfile
        path = os.path.join(tempfile.mkdtemp(prefix="jemrec-apk-"), "app.apk")
        self.addCleanup(shutil.rmtree, os.path.dirname(path), ignore_errors=True)
        with zipfile.ZipFile(path, "w") as z:
            if pad:
                z.writestr(zipfile.ZipInfo(ec.VCS_ENTRY), b"p" * pad)
            for name, data in entries:
                info = zipfile.ZipInfo(name)
                info.compress_type = zipfile.ZIP_STORED if name in stored else zipfile.ZIP_DEFLATED
                z.writestr(info, data)
        return path

    ENTRIES = [("classes.dex", b"dex"), ("AndroidManifest.xml", b"manifest"), (ec.VCS_ENTRY, b"revision: 945dba7")]

    def test_the_commit_written_in_is_no_change(self):
        other = [(n, b"revision: 309e40a" if n == ec.VCS_ENTRY else d) for n, d in self.ENTRIES]
        self.assertEqual(ec.apk_key(self.apk(self.ENTRIES)), ec.apk_key(self.apk(other)))
        self.assertEqual(ec.apk_key(self.apk(self.ENTRIES)), ec.apk_key(self.apk(self.ENTRIES[:2])))

    def test_the_order_of_entries_is_no_change(self):
        self.assertEqual(ec.apk_key(self.apk(self.ENTRIES)), ec.apk_key(self.apk(self.ENTRIES[::-1])))

    def test_a_byte_or_a_name_is(self):
        key = ec.apk_key(self.apk(self.ENTRIES))
        self.assertNotEqual(key, ec.apk_key(self.apk([("classes.dex", b"dey")] + self.ENTRIES[1:])))
        self.assertNotEqual(key, ec.apk_key(self.apk([("classes2.dex", b"dex")] + self.ENTRIES[1:])))

    def test_how_an_entry_is_packed_is(self):
        # Android loads a native library stored at a page boundary straight
        # from the APK: stored or deflated, and where a stored one starts,
        # are what it installs. The commit's entry: a 30-byte header and its
        # 39-byte name before its data, and the library's header and name
        # after it, so 16384 - 69 - 30 - len(name) puts the library's data
        # at 16 KB.
        lib = "lib/arm64-v8a/libjemrec.so"
        entries = [(lib, b"elf")]
        aligned = ec.apk_key(self.apk(entries, stored={lib}, pad=16384 - 69 - 30 - len(lib)))
        self.assertNotEqual(aligned, ec.apk_key(self.apk(entries, stored={lib}, pad=16384 - 69 - 30 - len(lib) + 2)))
        self.assertNotEqual(aligned, ec.apk_key(self.apk(entries, pad=16384 - 69 - 30 - len(lib))))
        import zipfile
        with zipfile.ZipFile(self.apk(entries, stored={lib}, pad=16384 - 69 - 30 - len(lib))) as z, \
                open(z.filename, "rb") as raw:
            self.assertEqual(ec.packed(raw, z.getinfo(lib)), "stored, at 16384")

    def test_where_a_file_lands_beyond_its_alignment_is_no_change(self):
        # The commit's entry comes before every stored one, and its size
        # moves them: a file stored at 4 bytes that lands on 4 KB by chance
        # is the same APK (review round 2). Off 4 bytes is not.
        arsc = "resources.arsc"
        entries = [(arsc, b"table")]
        at_4096 = 4096 - 69 - 30 - len(arsc)
        key = ec.apk_key(self.apk(entries, stored={arsc}, pad=at_4096))
        self.assertEqual(key, ec.apk_key(self.apk(entries, stored={arsc}, pad=at_4096 + 4)))
        self.assertNotEqual(key, ec.apk_key(self.apk(entries, stored={arsc}, pad=at_4096 + 2)))


def row(check, verdict, apk="apk1", code=None, image="img1", run="20261209-145020", avd="jemrec-api36"):
    """A row of PASSES."""
    return ["2026-12-09 14:50", run, "309e40a", avd, check, verdict, apk, code or f"code-{check}", image]


CODES = {"ringing": "code-ringing", "unanswered": "code-unanswered", "caller_id": "code-caller_id"}


class Passes(unittest.TestCase):
    """The verdicts kept and what they leave out of a run: a check that
    passed on the same APK, code and image is not run again; a failure
    always is (Bazel's cached test results, TestRunnerAction)."""

    def test_a_pass_on_the_same_keys_is_not_run_again(self):
        self.assertEqual(ec.passed_already([row("ringing", "PASS")], ["ringing", "unanswered"], "apk1", CODES, "img1"),
                         {"ringing": "20261209-145020"})

    def test_another_apk_code_or_image_runs_it(self):
        rows = [row("ringing", "PASS")]
        self.assertEqual(ec.passed_already(rows, ["ringing"], "apk2", CODES, "img1"), {})
        self.assertEqual(ec.passed_already(rows, ["ringing"], "apk1", {"ringing": "code-new"}, "img1"), {})
        self.assertEqual(ec.passed_already(rows, ["ringing"], "apk1", CODES, "img2"), {})
        self.assertEqual(ec.passed_already(rows, ["ringing"], "apk1", CODES, None), {})

    def test_a_failure_on_the_keys_runs_it_every_time(self):
        # Pass, fail, pass: flaky on these keys, so never left out on them.
        rows = [row("ringing", "PASS"), row("ringing", "FAIL", run="20261209-160000")]
        self.assertEqual(ec.passed_already(rows, ["ringing"], "apk1", CODES, "img1"), {})
        rows.append(row("ringing", "PASS", run="20261209-170000"))
        self.assertEqual(ec.passed_already(rows, ["ringing"], "apk1", CODES, "img1"), {})
        # One on other keys is no part of these.
        rows = [row("ringing", "FAIL", apk="apk0"), row("ringing", "PASS"), row("ringing", "PASS", run="20261209-170000")]
        self.assertEqual(ec.passed_already(rows, ["ringing"], "apk1", CODES, "img1"), {"ringing": "20261209-170000"})

    def test_a_failure_on_keys_that_passed_is_named(self):
        rows = [row("ringing", "PASS"), row("unanswered", "PASS", apk="apk0")]
        said = {"ringing": "FAIL", "unanswered": "FAIL", "caller_id": "PASS"}
        self.assertEqual(ec.audit(rows, said, "apk1", CODES, "img1"), [("ringing", "20261209-145020")])

    def test_verdicts(self):
        saved = list(ec.CRASHED), list(ec.LEFT_UP)
        try:
            ec.CRASHED[:], ec.LEFT_UP[:] = ["crashed"], ["left"]
            said = ec.verdicts([("ok", tries("PASS")), ("emu_then_pass", tries("EMU", "PASS")), ("failed", tries("FAIL")),
                                ("lost", tries("LOST")), ("crashed", tries("PASS")), ("left", tries("PASS")),
                                ("unrun", tries("EMU"))])
        finally:
            ec.CRASHED[:], ec.LEFT_UP[:] = saved
        # A pass after an emulator fault's repair is a pass, as Bazel keeps
        # a FLAKY pass; an emulator fault left as it was (--no-retry) is no
        # verdict.
        self.assertEqual(said, {"ok": "PASS", "emu_then_pass": "PASS", "failed": "FAIL", "lost": "FAIL",
                                "crashed": "FAIL", "left": "FAIL"})

    def test_a_check_a_failed_boot_left_unrun_keeps_no_verdict(self):
        unrun = [dict(status="FAIL", fault=None, seconds=0.0, message="not run: no boot", ran=False)]
        self.assertEqual(ec.own_verdicts([("ok", tries("PASS")), ("left", unrun), ("failed", tries("FAIL"))]),
                         {"ok": "PASS", "failed": "FAIL"})

    def test_but_its_own_crash_or_call_left_up_is_kept(self):
        # A try that passed but left a call up, the boot after it failing:
        # the call left up is the check's own failure (review round 2).
        unrun = [dict(status="PASS", fault=None, seconds=9.0, message=""),
                 dict(status="FAIL", fault=None, seconds=0.0, message="no boot", ran=False)]
        saved = list(ec.CRASHED), list(ec.LEFT_UP)
        try:
            ec.CRASHED[:], ec.LEFT_UP[:] = ["crashed"], ["left"]
            said = ec.own_verdicts([("left", unrun), ("crashed", unrun), ("other", unrun)])
        finally:
            ec.CRASHED[:], ec.LEFT_UP[:] = saved
        self.assertEqual(said, {"left": "FAIL", "crashed": "FAIL"})

    def test_a_check_run_apart_keeps_no_verdict(self):
        # --with-quarantined: no history or count keeps one, and a kept FAIL
        # would end a first stage on a known fault (review round 2).
        self.assertEqual(ec.own_verdicts([("ok", tries("PASS")), ("quarantined", tries("FAIL"))], {"quarantined"}),
                         {"ok": "PASS"})

    def test_the_last_lines_hold_every_part_and_the_audit(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            ec.check_avds([], "app.apk", idle=[("jemrec-api33", "2 passed already")], last=False,
                          table=(["jemrec-api31-0.14   API 31: 1 of 1 passed   4 min   (new and changed checks first)"],
                                 ["jemrec-api31-0.14   ringing: failed where it passed on this build and code (run x)"]))
        self.assertEqual(out.getvalue().splitlines()[2:], [
            "jemrec-api31-0.14   API 31: 1 of 1 passed   4 min   (new and changed checks first)",
            "jemrec-api33         nothing to run   (2 passed already)",
            "jemrec-api31-0.14   ringing: failed where it passed on this build and code (run x)"])

    def test_kept_and_read_back(self):
        folder = tempfile.mkdtemp(prefix="jemrec-passes-")
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
        with unittest.mock.patch.object(ec, "PASSES", os.path.join(folder, "jemrec", "passes.tsv")):
            self.assertEqual(ec.pass_rows(), [])
            ec.keep_verdicts([row("ringing", "PASS")])
            ec.keep_verdicts([row("ringing", "FAIL")])
            self.assertEqual(ec.pass_rows(), [row("ringing", "PASS"), row("ringing", "FAIL")])

    def avd_home(self, config="image.sysdir.1=system-images/android-36.1/google_apis/arm64-v8a/\nhw.ramSize=2G\n"):
        """A made AVD home, SDK and emulator; returns (home, sdk)."""
        root = tempfile.mkdtemp(prefix="jemrec-avd-")
        self.addCleanup(shutil.rmtree, root, ignore_errors=True)
        home, sdk = os.path.join(root, "avd"), os.path.join(root, "sdk")
        os.makedirs(os.path.join(home, "jemrec-api36.avd"))
        with open(os.path.join(home, "jemrec-api36.avd", "config.ini"), "w") as f:
            f.write(config)
        image = os.path.join(sdk, "system-images", "android-36.1", "google_apis", "arm64-v8a")
        os.makedirs(image)
        os.makedirs(os.path.join(sdk, "emulator"))
        for path, text in ((os.path.join(image, "source.properties"), "Pkg.Revision=4\n"),
                           (os.path.join(image, "build.prop"), "ro.build.version.incremental=14574095\n"),
                           (os.path.join(sdk, "emulator", "source.properties"), "Pkg.Revision=37.2.13\n"),
                           (os.path.join(sdk, "emulator", "emulator"), "")):
            with open(path, "w") as f:
                f.write(text)
        return home, sdk

    def image_key(self, home, sdk):
        with unittest.mock.patch.dict(os.environ, {"ANDROID_AVD_HOME": home, "ANDROID_HOME": sdk}), \
                unittest.mock.patch.object(ec.shutil, "which", lambda name: None):
            return ec.image_key("jemrec-api36")

    def test_the_image_key_follows_the_image_the_emulator_and_the_avds_settings(self):
        home, sdk = self.avd_home()
        key = self.image_key(home, sdk)
        self.assertTrue(key)
        self.assertEqual(key, self.image_key(home, sdk))
        image = os.path.join(sdk, "system-images", "android-36.1", "google_apis", "arm64-v8a")
        for path, text in ((os.path.join(image, "source.properties"), "Pkg.Revision=5\n"),
                           (os.path.join(image, "build.prop"), "ro.build.version.incremental=14600000\n"),
                           (os.path.join(sdk, "emulator", "source.properties"), "Pkg.Revision=37.3.1\n"),
                           (os.path.join(home, "jemrec-api36.avd", "config.ini"),
                            "image.sysdir.1=system-images/android-36.1/google_apis/arm64-v8a/\nhw.ramSize=4G\n")):
            with open(path) as f:
                kept = f.read()
            with open(path, "w") as f:
                f.write(text)
            self.assertNotEqual(key, self.image_key(home, sdk), path)
            with open(path, "w") as f:
                f.write(kept)
        # What the emulator writes at every boot is no part of it.
        with open(os.path.join(home, "jemrec-api36.avd", "hardware-qemu.ini"), "w") as f:
            f.write("hw.cpu.ncore = 4\n")
        self.assertEqual(key, self.image_key(home, sdk))

    def test_no_image_key_where_the_avd_is_not_found(self):
        home, sdk = self.avd_home(config="hw.ramSize=2G\n")
        self.assertIsNone(self.image_key(home, sdk))
        self.assertIsNone(ec.image_key(""))

    def test_an_avd_folder_named_by_its_ini(self):
        root = tempfile.mkdtemp(prefix="jemrec-avd-")
        self.addCleanup(shutil.rmtree, root, ignore_errors=True)
        with open(os.path.join(root, "jemrec-api36.ini"), "w") as f:
            f.write("avd.ini.encoding=UTF-8\npath=/elsewhere/jemrec-api36.avd\n")
        with unittest.mock.patch.dict(os.environ, {"ANDROID_AVD_HOME": root}):
            self.assertEqual(ec.avd_dir("jemrec-api36"), "/elsewhere/jemrec-api36.avd")
            self.assertEqual(ec.avd_dir("jemrec-api33"), os.path.join(root, "jemrec-api33.avd"))


class Flush(unittest.TestCase):
    """What was saved just before an emulator is ended is put on its disk
    first: `emu kill` writes nothing out, and a call's row in Android's
    media index was gone at the next boot (2026-12-28). But not before
    power_cut's cut."""

    def stubbed(self, stack, **stubs):
        for name, stub in stubs.items():
            stack.enter_context(unittest.mock.patch.object(ec, name, stub))
        printed = io.StringIO()
        stack.enter_context(contextlib.redirect_stdout(printed))
        return printed

    def test_a_flush_is_said_only_where_it_did_not_happen(self):
        def lost(command):
            raise subprocess.TimeoutExpired(["adb", "shell", command], 60)

        asked = []
        for shell, said in ((lambda command: asked.append(command) or "flushed\n", False),
                            (lambda command: "", True), (lambda command: None, True), (lost, True)):
            printed = io.StringIO()
            with contextlib.redirect_stdout(printed):
                ec.flush(shell)
            self.assertEqual("was not flushed" in printed.getvalue(), said)
        self.assertEqual(asked, ["sync && echo flushed"])

    def test_app_call_not_listed_flushes_once_its_last_call_is_saved(self):
        # It asks for a boot every time, seconds after its last call - ended
        # only in its cleanup, where the check failed with the call up.
        events = []
        listed = ["jemrec_rec_1_in.dat", "jemrec_rec_1_in.dat", ""]

        def sh(command):
            if command == "ls /data/local/tmp":
                events.append("saved" if listed[0] == "" else "not yet saved")
                return listed.pop(0)
            if command == "sync && echo flushed":
                events.append("flush")
                return "flushed"
            return "36"

        def refused():
            raise RuntimeError("the stand-in would not ring")

        with contextlib.ExitStack() as stack:
            self.stubbed(stack, sh=sh, prepare_fake_call=refused, what_happened=lambda: "", set_prefs=lambda **prefs: None,
                         diag=lambda *args, **kwargs: "", fake_call_down=lambda: None, phone_idle=lambda: True,
                         boot_after_check=lambda why: events.append("boot asked"),
                         adb=lambda *args, **kwargs: events.append(" ".join(args[1:3])))
            with self.assertRaisesRegex(RuntimeError, "would not ring"):
                ec.app_call_not_listed()
        self.assertEqual(events, ["boot asked", "gsm cancel", "not yet saved", "not yet saved", "saved", "flush"])

    def test_app_call_not_listeds_last_steps_leave_its_own_failure_said(self):
        # adb hung at the hang-up, the call never ending, its file never
        # collected: the check's failure is raised, and the flush still comes.
        flushed = []

        def sh(command):
            if command == "sync && echo flushed":
                flushed.append(command)
                return "flushed"
            return "jemrec_rec_1_in.dat" if command == "ls /data/local/tmp" else "36"

        def refused():
            raise RuntimeError("the stand-in would not ring")

        def adb(*args, **kwargs):
            raise subprocess.TimeoutExpired(["adb", *args], 60)

        def wait_for(predicate, timeout, what, step=0.5):
            if not predicate():
                raise TimeoutError(f"waited {timeout} s for {what}")

        with contextlib.ExitStack() as stack:
            printed = self.stubbed(
                stack, sh=sh, prepare_fake_call=refused, what_happened=lambda: "", set_prefs=lambda **prefs: None,
                diag=lambda *args, **kwargs: "", fake_call_down=lambda: None, phone_idle=lambda: False, adb=adb,
                wait_for=wait_for, boot_after_check=lambda why: None)
            with self.assertRaisesRegex(RuntimeError, "would not ring"):
                ec.app_call_not_listed()
        self.assertEqual(flushed, ["sync && echo flushed"])
        self.assertIn("the call to end after app_call_not_listed", printed.getvalue())
        self.assertIn("the last call to be saved", printed.getvalue())

    def test_a_wifi_not_allowed_again_flushes_with_the_boot_it_asks(self):
        for given, expected in ((True, []), (None, ["boot asked", "flush"])):
            events = []
            with contextlib.ExitStack() as stack:
                self.stubbed(stack, _allow_again_after_restart=lambda why: given,
                             boot_after_check=lambda why: events.append("boot asked"),
                             flush_saved=lambda: events.append("flush"))
                ec._allowed_again_or_boot("a restart")
            self.assertEqual(events, expected)

    def test_whoever_asks_a_boot_flushes_or_asks_long_after_any_call(self):
        # A new one that asks is placed here, not missed.
        long_after = {
            "_forget_wifi_allowed": "adb hung its full time, or Android's framework started again since",
            "framework_restart_reads": "Android, its storage or Wi-Fi waited for in vain, 60 s and more",
            "_framework_stopped_under": "the same; a call its check ends after that, no later check looks for",
            "off_reminder": "the phone restarted since, by a shutdown that writes all out",
        }

        def calls(function, name):
            return [node.lineno for node in ast.walk(function)
                    if isinstance(node, ast.Call) and isinstance(node.func, ast.Name) and node.func.id == name]

        with open(ec.__file__) as script:
            functions = [node for node in ast.parse(script.read()).body if isinstance(node, ast.FunctionDef)]
        asking = {f.name: (calls(f, "boot_after_check"), calls(f, "flush_saved")) for f in functions
                  if calls(f, "boot_after_check")}
        flushing = {name for name, (asked, flushed) in asking.items() if flushed and max(flushed) > max(asked)}
        self.assertEqual(flushing, {"app_call_not_listed", "_allowed_again_or_boot", "unlocking_start"})
        self.assertEqual(set(asking) - flushing, set(long_after))

    def test_the_cut_of_power_cut_is_not_flushed(self):
        # power_cut boots through cold_boot, and cold_boot ends the emulator
        # by shut_down, which a run's end uses too: neither may flush.
        commands = []

        def ran(args, **kwargs):
            commands.append(" ".join(args))
            return unittest.mock.Mock(stdout="", returncode=0)

        with contextlib.ExitStack() as stack:
            self.stubbed(stack, unfollow_port=lambda: None, avd="jemrec-api36", home_serial="emulator-5554",
                         emulator_binary=lambda: "emulator", note_avd=lambda: None, follow_left_open=lambda: None,
                         avd_stopped=lambda name: True, adb_devices=lambda: "",
                         boot=lambda name, port: commands.append("boot"))
            stack.enter_context(unittest.mock.patch.object(ec.subprocess, "run", ran))
            ec.cold_boot()
        self.assertEqual(commands, ["adb -s emulator-5554 emu kill", "boot"])

    def test_a_run_flushes_each_emulator_before_it_shuts_it_down(self):
        # The one it finds up, and the one it booted, whatever its checks
        # did; and one that would not flush is shut down all the same.
        for checks_fail, answer in ((False, "flushed\n"), (True, "flushed\n"), (False, "")):
            events = []
            folder = tempfile.mkdtemp(prefix="jemrec-run-")
            self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
            up = {"emulator-5560": "jemrec-api36"}

            def shut_down(emulator, name):
                events.append(f"kill {emulator}")
                up.pop(emulator, None)

            def on(emulator, command, timeout=15):
                self.assertEqual(command, "sync && echo flushed")
                events.append(f"flush {emulator}")
                return answer

            def popen(*args, **kwargs):
                if checks_fail:
                    raise OSError("no python")
                return unittest.mock.Mock(stdout=["API 36: 1 of 1 passed\n"], wait=lambda: 0)

            with contextlib.ExitStack() as stack:
                printed = self.stubbed(
                    stack, known_avds=lambda names: None, running_emulators=lambda: dict(up),
                    avd_stopped=lambda name: True, run_folder=lambda: folder, shut_down=shut_down, on=on,
                    boot=lambda name, port, wipe=False: events.append(f"boot emulator-{port}"))
                stack.enter_context(unittest.mock.patch.object(ec.subprocess, "Popen", popen))
                ec.check_avds([("jemrec-api36", ["--only", "ringing"], "")], "app.apk", last=False)
            self.assertEqual(events, ["flush emulator-5560", "kill emulator-5560",
                                      "boot emulator-5554", "flush emulator-5554", "kill emulator-5554"])
            said = [line for line in printed.getvalue().splitlines() if "was not flushed" in line]
            self.assertEqual(len(said), 0 if answer else 2)
            # Two AVDs run side by side: the run's end says whose it was.
            self.assertTrue(not said or said[1].startswith("[jemrec-api36] "), said)


class FirstStage(unittest.TestCase):
    """The checks whose code passed nowhere yet run first, on the two AVDs
    that hold the most of them."""

    def test_new_and_changed_checks_on_the_two_avds_with_most(self):
        rows = [row("ringing", "PASS", avd="jemrec-api33", apk="old"), row("unanswered", "FAIL")]
        runs = [("jemrec-api31-0.14", ["ringing", "unanswered", "caller_id"]), ("jemrec-api36", ["ringing", "unanswered", "caller_id"]),
                ("jemrec-api33", ["ringing", "unanswered"]), ("jemrec-api37.2", ["ringing"])]
        # ringing's code passed, on another AVD and APK: not new.
        self.assertEqual(ec.first_stage(runs, rows, CODES),
                         [("jemrec-api31-0.14", ["unanswered", "caller_id"]), ("jemrec-api36", ["unanswered", "caller_id"])])

    def test_none_when_every_checks_code_passed_somewhere(self):
        rows = [row(name, "PASS") for name in CODES]
        self.assertEqual(ec.first_stage([("jemrec-api31-0.14", list(CODES))], rows, CODES), [])


class RunAvds(unittest.TestCase):
    """run_avds with the AVDs faked (check_avds): what passed already is
    left out, an AVD with nothing left - or quarantined checks alone - is
    not booted, and the first stage comes first and ends the run when one
    of its checks fails."""

    def go(self, runs, rows, stage="pass", full=False, no_skip=False, tier=lambda checks: "changed", rank=None,
           with_quarantined=False):
        """[runs] given to run_avds, [rows] kept; the first stage's checks
        [stage]: "pass", "fail" or "unbooted" (no verdict kept). Returns
        (each check_avds call: [(AVD, its --only, its --tier)], its idle;
        the exit status; what was printed)."""
        calls = []
        kept = list(rows)

        def check_avds(given, apk, wipe=False, idle=(), last=True, table=None):
            calls.append(([(a, args[args.index("--only") + 1].split(","), args[args.index("--tier") + 1])
                           for a, args, _ in given], list(idle)))
            if len(calls) == 1 and not last:
                if stage == "unbooted":
                    return 1
                for a, args, _ in given:
                    kept.extend(row(n, "PASS" if stage == "pass" else "FAIL", avd=a, image=f"img-{a}", run="stage")
                                for n in args[args.index("--only") + 1].split(","))
                return 0 if stage == "pass" else 1
            return 0

        args = unittest.mock.Mock(full=full, no_skip=no_skip, apk="app.apk", wipe=False,
                                  with_quarantined=with_quarantined)
        out = io.StringIO()
        with unittest.mock.patch.object(ec, "check_avds", check_avds), \
                unittest.mock.patch.object(ec, "known_avds", lambda names: None), \
                unittest.mock.patch.object(ec, "say_if_full_run_due", lambda: None), \
                unittest.mock.patch.object(ec, "pass_rows", lambda: list(kept)), \
                unittest.mock.patch.object(ec, "run_keys", lambda apk: ("apk1", CODES)), \
                unittest.mock.patch.object(ec, "image_key", lambda avd: f"img-{avd}"), \
                contextlib.redirect_stdout(out):
            code = ec.run_avds(runs, {a: "part" for a, _ in runs}, args, [], tier, rank=rank)
        return [([(a, only) for a, only, _ in given], idle) for given, idle in calls], code, out.getvalue(), calls

    def test_what_passed_already_is_not_run_and_an_avd_left_with_nothing_not_booted(self):
        rows = [row("ringing", "PASS", avd="a", image="img-a"), row("unanswered", "PASS", avd="a", image="img-a"),
                row("ringing", "PASS", avd="b", image="img-b")]
        calls, code, said, _ = self.go([("a", ["ringing", "unanswered"]), ("b", ["ringing", "unanswered"])], rows)
        self.assertEqual(code, 0)
        self.assertEqual(calls, [([("b", ["unanswered"])], [("a", "part; 2 passed already")])])
        self.assertIn("a: passed already on this build and code, not run: 2 (run 20261209-145020: ringing, unanswered)",
                      said)

    def test_the_tier_is_of_the_checks_left(self):
        # A run that left checks out is no full run (full_run_due).
        rows = [row("ringing", "PASS", avd="a", image="img-a")]
        _, _, _, raw = self.go([("a", ["ringing", "unanswered"])], rows,
                               tier=lambda checks: "full" if {"ringing", "unanswered"} <= set(checks) else "changed")
        self.assertEqual(raw[0][0], [("a", ["unanswered"], "changed")])

    def test_an_avd_left_with_quarantined_checks_alone_is_not_booted(self):
        rows = [row("ringing", "PASS", avd="jemrec-api37.2", image="img-jemrec-api37.2")]
        with unittest.mock.patch.object(ec, "QUARANTINE", {("unanswered", "37"): ("2026-12-09", "a fault")}):
            calls, _, _, _ = self.go([("jemrec-api37.2", ["ringing", "unanswered"]), ("b", ["unanswered"])], rows)
        self.assertEqual(calls, [([("b", ["unanswered"])],
                                  [("jemrec-api37.2", "part; 1 passed already; quarantined, not run: unanswered "
                                                      "(since 2026-12-09: a fault)")])])

    def test_the_first_stage_leaves_quarantined_checks_out_and_after_it_too(self):
        # unanswered is new but quarantined on 17: no reason to boot 17
        # first, nor again once its other check passed there (review
        # round 2).
        runs = [("jemrec-api37.2", ["unanswered", "caller_id"]), ("a", ["caller_id", "ringing"]),
                ("b", ["caller_id", "ringing"])]
        rows = [row("ringing", "PASS", apk="old")]
        with unittest.mock.patch.object(ec, "QUARANTINE", {("unanswered", "37"): ("2026-12-09", "a fault")}):
            calls, code, _, _ = self.go(runs, rows)
        self.assertEqual(code, 0)
        self.assertEqual(calls[0][0], [("jemrec-api37.2", ["caller_id"]), ("a", ["caller_id"])])
        self.assertEqual(calls[1], ([("a", ["ringing"]), ("b", ["caller_id", "ringing"])],
                                    [("jemrec-api37.2", "part; 1 passed already; quarantined, not run: unanswered "
                                                        "(since 2026-12-09: a fault)")]))

    def test_with_quarantined_too_no_quarantined_check_runs_first(self):
        # Run apart, it keeps no row and would be new at every run (review
        # of the lows' fixes).
        runs = [("jemrec-api37.2", ["unanswered", "caller_id"]), ("a", ["caller_id", "ringing"]),
                ("b", ["caller_id", "ringing"])]
        with unittest.mock.patch.object(ec, "QUARANTINE", {("unanswered", "37"): ("2026-12-09", "a fault")}):
            calls, _, _, _ = self.go(runs, [row("ringing", "PASS", apk="old")], with_quarantined=True)
        self.assertEqual(calls[0][0], [("jemrec-api37.2", ["caller_id"]), ("a", ["caller_id"])])
        self.assertEqual(calls[1][0][0], ("jemrec-api37.2", ["unanswered"]))

    def test_the_stop_counts_no_quarantined_check_as_left(self):
        runs = [("jemrec-api37.2", ["unanswered", "caller_id"]), ("a", ["caller_id", "ringing"]),
                ("b", ["caller_id", "ringing"])]
        with unittest.mock.patch.object(ec, "QUARANTINE", {("unanswered", "37"): ("2026-12-09", "a fault")}):
            _, code, said, _ = self.go(runs, [row("ringing", "PASS", apk="old")], stage="fail")
        self.assertEqual(code, 1)
        self.assertIn("the rest not run - jemrec-api37.2: 0 checks; a: 1 checks; b: 2 checks", said)

    def test_full_and_no_skip_run_all(self):
        rows = [row("ringing", "PASS", avd="a", image="img-a")]
        for flags in (dict(full=True), dict(no_skip=True)):
            calls, _, _, _ = self.go([("a", ["ringing"])], rows, **flags)
            self.assertEqual(calls, [([("a", ["ringing"])], [])], flags)

    def test_the_notes_are_said_with_the_last_lines_of_each_part(self):
        tables = []

        def check_avds(given, apk, wipe=False, idle=(), last=True, table=None):
            tables.append(list(table[1]))
            return 0
        args = unittest.mock.Mock(full=True, no_skip=False, apk="app.apk", wipe=False)
        with unittest.mock.patch.object(ec, "check_avds", check_avds), \
                unittest.mock.patch.object(ec, "known_avds", lambda names: None):
            ec.run_avds([("a", ["ringing"])], {"a": ""}, args, [], lambda checks: "full", notes=["narrowed: x"])
        self.assertEqual(tables, [["narrowed: x"]])

    def test_the_notes_are_said_after_a_first_part_that_failed(self):
        # By the real check_avds' last lines, whose table the first part is
        # given too: its own are the run's, where it ends it.
        given = []

        def check_avds(runs, apk, wipe=False, idle=(), last=True, table=None):
            given.append((last, table and list(table[1])))
            return 1
        rows = [row("ringing", "PASS", apk="old"), row("unanswered", "PASS", apk="old")]
        failed = [row("caller_id", "FAIL", avd=a, image=f"img-{a}", run="stage") for a in ("a", "b")]
        args = unittest.mock.Mock(full=False, no_skip=False, apk="app.apk", wipe=False, with_quarantined=False)
        with unittest.mock.patch.object(ec, "check_avds", check_avds), \
                unittest.mock.patch.object(ec, "known_avds", lambda names: None), \
                unittest.mock.patch.object(ec, "say_if_full_run_due", lambda: None), \
                unittest.mock.patch.object(ec, "pass_rows", lambda: rows + (failed if given else [])), \
                unittest.mock.patch.object(ec, "run_keys", lambda apk: ("apk1", CODES)), \
                unittest.mock.patch.object(ec, "image_key", lambda avd: f"img-{avd}"), \
                contextlib.redirect_stdout(io.StringIO()):
            code = ec.run_avds(self.RUNS, {a: "" for a, _ in self.RUNS}, args, [], lambda checks: "changed",
                               notes=["narrowed: x"])
        self.assertEqual((code, given), (1, [(False, ["narrowed: x"])]))

    def test_what_is_left_is_sorted_again(self):
        calls, _, _, _ = self.go([("a", ["ringing"]), ("b", ["ringing", "unanswered"])], [],
                                 rank=lambda run: -len(run[1]))
        self.assertEqual(calls[0][0], [("b", ["ringing", "unanswered"]), ("a", ["ringing"])])

    RUNS = [("a", ["ringing", "unanswered", "caller_id"]), ("b", ["ringing", "unanswered", "caller_id"]),
            ("c", ["ringing", "unanswered"])]
    # Every check's code passed before, on another APK, but caller_id's:
    # it is new.
    ROWS = [row("ringing", "PASS", apk="old"), row("unanswered", "PASS", apk="old")]

    def test_new_and_changed_checks_first_then_the_rest_without_them(self):
        calls, code, said, _ = self.go(self.RUNS, self.ROWS)
        self.assertEqual(code, 0)
        self.assertEqual(calls, [([("a", ["caller_id"]), ("b", ["caller_id"])], []),
                                 ([("a", ["ringing", "unanswered"]), ("b", ["ringing", "unanswered"]),
                                   ("c", ["ringing", "unanswered"])], [])])
        self.assertIn("== first, the checks whose code passed nowhere yet", said)

    def test_a_failure_in_the_first_stage_ends_the_run(self):
        calls, code, said, _ = self.go(self.RUNS, self.ROWS, stage="fail")
        self.assertEqual(code, 1)
        self.assertEqual(len(calls), 1)
        self.assertIn("== a new or changed check failed (caller_id on a, caller_id on b): the rest not run - "
                      "a: 2 checks; b: 2 checks; c: 2 checks", said)

    def test_a_first_stage_with_no_verdict_goes_on_with_its_checks(self):
        # An AVD not booted, or a run cut short: no check of the first part
        # failed, so they run with the rest.
        calls, code, said, _ = self.go(self.RUNS, self.ROWS, stage="unbooted")
        self.assertEqual(code, 0)
        self.assertEqual(calls[1][0], [("a", ["ringing", "unanswered", "caller_id"]),
                                       ("b", ["ringing", "unanswered", "caller_id"]), ("c", ["ringing", "unanswered"])])
        self.assertIn("they run with the rest", said)

    def test_no_first_stage_on_two_avds(self):
        calls, _, _, _ = self.go(self.RUNS[:2], self.ROWS)
        self.assertEqual(len(calls), 1)


class RangeEdge(unittest.TestCase):
    """ear_echo's echo just out of the recorder's range, at either end."""

    def test_found_now_and_then_at_either_end(self):
        # The Android 16 AVD, 2026-12-25: the echo 201.6 ms before their copy.
        self.assertTrue(ec.at_range_edge(-199.4, 8, 29))
        self.assertTrue(ec.at_range_edge(-195, 8, 29))
        # loud_enough's calls, 2026-12-21.
        self.assertTrue(ec.at_range_edge(247, 6, 17))
        self.assertTrue(ec.at_range_edge(245, 8, 18))

    def test_an_echo_in_reach_is_no_edge(self):
        self.assertFalse(ec.at_range_edge(-194.9, 8, 29))
        self.assertFalse(ec.at_range_edge(244.9, 8, 29))
        self.assertFalse(ec.at_range_edge(59.5, 8, 29))

    def test_one_found_often_and_never_lined_up_is_a_failure(self):
        self.assertFalse(ec.at_range_edge(-199.4, 15, 29))
        self.assertFalse(ec.at_range_edge(-199.4, 4, 8))
        self.assertFalse(ec.at_range_edge(249, 29, 29))


class TapUntil(unittest.TestCase):
    """tap_until on a made screen, by a clock the waits read: before the tap
    each look takes 1.2 s and sees [before], "Change" unless a test says - a dump on the 12 AVD took
    about that, its failed tries 1.7 s apart with the half second between
    them (run 20261204-152802) - and after it, [looks] says each look's
    seconds and what it sees, or that it failed; the last again from then
    on."""

    FAILED = object()

    def run_with(self, looks, before="Change"):
        clock, tapped, left = [0.0], [], list(looks)

        def screen():
            if not tapped:
                clock[0] += 1.2
                return before
            took, seen = left.pop(0) if len(left) > 1 else left[0]
            clock[0] += took
            if seen is self.FAILED:
                raise ec.DumpFailed("no screen in 3 tries: Killed")
            return seen

        def tap(label):
            if label in screen():
                tapped.append(clock[0])
                return True
            return False

        def sleep(seconds):
            clock[0] += seconds

        with unittest.mock.patch.object(ec, "tap", tap), \
                unittest.mock.patch.object(ec, "on_screen", lambda label, dump=None: label in screen()), \
                unittest.mock.patch.object(ec, "_screen_words", lambda: "the screen"), \
                unittest.mock.patch.object(ec.time, "monotonic", lambda: clock[0]), \
                unittest.mock.patch.object(ec.time, "sleep", sleep):
            try:
                return ec.tap_until("Change", "Use this folder", 15, "the picker"), tapped
            except TimeoutError as e:
                return e, tapped

    def test_one_windows_picker_of_2026_12_04(self):
        # The 12 AVD: the one look in the tap's 3 s failed in all three of its
        # tries, 6 s in all; the picker was up after it, its button kept,
        # disabled, at the storage's top (DocumentsUI's PickFragment).
        found, tapped = self.run_with([(6.2, self.FAILED), (1.2, "Files | Use this folder")])
        self.assertIs(True, found)
        self.assertEqual(1, len(tapped))

    def test_a_screen_that_comes_after_the_taps_wait(self):
        # Two looks in the 3 s see the screen still coming; the third, after.
        found, tapped = self.run_with([(1.2, "Files"), (1.2, "Files"), (1.2, "Use this folder")])
        self.assertIs(True, found)
        self.assertEqual(1, len(tapped))

    def test_a_look_after_the_wait_that_fails(self):
        # The wait over, the next look itself fails: looked at again, not
        # raised out of tap_until.
        found, tapped = self.run_with([(1.2, "Files"), (1.2, "Files"), (1.2, self.FAILED), (1.2, "Use this folder")])
        self.assertIs(True, found)
        self.assertEqual(1, len(tapped))

    def test_a_screen_there_before_the_tap_still_takes_one(self):
        # Back to home on the Calls tab: a Calls tab picked already proves no
        # Back, so the tap comes first, once.
        found, tapped = self.run_with([(1.2, "Use this folder")], before="Change | Use this folder")
        self.assertIs(True, found)
        self.assertEqual(1, len(tapped))

    def test_a_screen_that_never_comes(self):
        found, tapped = self.run_with([(1.2, "Files")])
        self.assertIsInstance(found, TimeoutError)
        self.assertEqual("the picker; on screen then: the screen", str(found))
        self.assertEqual(1, len(tapped))


class LeaveAndroidsScreens(unittest.TestCase):
    """leave_androids_screens stops the apps of Android's folder picker and
    permission question wherever they are, as `dumpsys activity activities`
    lists them: its Hist lines, as windows() reads them - the package named
    once, whatever other lines name it."""

    PICKER = ("      * Hist #1: ActivityRecord{541dfa9 u0 com.google.android.documentsui/"
              "com.android.documentsui.picker.PickActivity t11564}\n"
              "        Intent { act=android.intent.action.OPEN_DOCUMENT_TREE "
              "cmp=com.google.android.documentsui/com.android.documentsui.picker.PickActivity }\n"
              "        realActivity=com.google.android.documentsui/com.android.documentsui.picker.PickActivity\n"
              "        app=ProcessRecord{9f1c2 6708:com.google.android.documentsui/u0a64}\n")
    JEMREC = "      * Hist #0: ActivityRecord{c6f5e1 u0 com.jemcik.jemrec/.MainActivity t11564}\n"
    # Another picker, in a task of its own, as Android 13 prints it: two
    # spaces before the #, and the record closed before its task.
    PICKER_13 = ("      * Hist  #0: ActivityRecord{2b7e0c4 u0 com.google.android.documentsui/"
                 "com.android.documentsui.picker.PickActivity} t11570}\n")

    def run_with(self, activities):
        said = []

        def sh(command):
            said.append(command)
            return activities if command == "dumpsys activity activities" else ""

        with unittest.mock.patch.object(ec, "sh", sh):
            ec.leave_androids_screens()
        return said[1:]

    def test_a_picker_over_jemrecs_screen(self):
        self.assertEqual(["am force-stop com.google.android.documentsui"], self.run_with(self.PICKER + self.JEMREC))

    def test_two_pickers_and_a_question(self):
        question = ("      * Hist #2: ActivityRecord{77a1 u0 com.google.android.permissioncontroller/"
                    "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity t11564}\n")
        self.assertEqual(["am force-stop com.google.android.documentsui",
                          "am force-stop com.google.android.permissioncontroller"],
                         self.run_with(question + self.PICKER + self.JEMREC + self.PICKER_13))

    def test_the_package_named_elsewhere_alone(self):
        # Its process, or a picker's intent in a task's history: no picker up.
        self.assertEqual([], self.run_with(self.PICKER.split("\n", 1)[1] + self.JEMREC))

    def test_no_picker(self):
        self.assertEqual([], self.run_with(self.JEMREC))


class RadioRace(unittest.TestCase):
    def test_the_answer_race_of_2026_11_29(self):
        found = ec.radio_race(fixture("radio-race-17.txt"))
        self.assertIsNotNone(found)
        stamp, what, kind = found
        self.assertEqual(stamp, "11-29 12:34:07.255")
        self.assertEqual(kind, "answer")
        self.assertIn("as it was answered", what)
        self.assertIn("listed again", what)

    def test_as_the_check_fails_before_the_log_shows_the_call_again(self):
        # 15 s after the answer: the empty read right after it is enough.
        lines = [entry for entry in fixture("radio-race-17.txt") if entry[6:18] < "12:34:20"]
        stamp, what, kind = ec.radio_race(lines)
        self.assertEqual(kind, "answer")
        self.assertNotIn("listed again", what)

    def test_calls_hung_up_one_at_a_time_are_no_race(self):
        # Each hang-up of the only call up reads an empty list, rightly.
        self.assertIsNone(ec.radio_race(fixture("radio-plain-17.txt")))

    def test_an_answer_whose_list_holds_the_call_is_no_race(self):
        lines = [entry.replace("GET_CURRENT_CALLS {}", "GET_CURRENT_CALLS {[id=1,ACTIVE,toa=129] }")
                 for entry in fixture("radio-race-17.txt")]
        self.assertIsNone(ec.radio_race(lines))

    def test_an_empty_list_long_after_the_answer_is_a_hang_up(self):
        lines = ["11-29 12:34:07.255  1089  1252 D RILJ    : [0225]< ANSWER  [PHONE0]",
                 "11-29 12:34:13.259  1089  1252 D RILJ    : [0226]< GET_CURRENT_CALLS {} [PHONE0]"]
        self.assertIsNone(ec.radio_race(lines))

    def test_a_dial_dropped_beside_the_race_is_named_first(self):
        # Its call stays dialled out, which the race's repair neither ends
        # nor reads a list after: the dial's repair, a boot, puts both right,
        # and the try is said to have had it (1.19's lows, F2; 1.19.1's
        # review).
        kind, what = ec.radio_fault(fixture("radio-race-17.txt") + DialLost.LOST)
        self.assertEqual(kind, "dial_lost")
        self.assertIn("as it was dialled", what)
        self.assertEqual(ec.radio_fault(fixture("radio-race-17.txt"))[0], "radio_race")
        self.assertIsNone(ec.radio_fault(fixture("radio-plain-17.txt")))

    def test_the_race_alone_is_put_right_on_the_same_boot(self):
        # Its call cancelled on the console, the list read after it empty:
        # no boot.
        class TestOwn(Exception):
            pass

        class Keeper:
            def since(self, mark=None):
                if mark is not None:
                    return {"radio": ["the list read again"], "logcat": []}
                return {"radio": fixture("radio-race-17.txt"), "logcat": []}

            def mark(self):
                return 1
        done = []

        def boot(why):
            raise TestOwn(why)
        with unittest.mock.patch.object(ec, "KEEPER", Keeper()), \
                unittest.mock.patch.object(ec, "boot_afresh", boot), \
                unittest.mock.patch.object(ec, "phone_idle", lambda: True), \
                unittest.mock.patch.object(ec, "cancel_rings_in", lambda: done.append("cancelled")), \
                unittest.mock.patch.object(ec, "radio_lists_after", lambda mark: done.append(f"read after {mark}") or []), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertTrue(ec._repair("radio_race"))
        self.assertEqual(done, ["cancelled", "read after 1"])

    def test_a_hang_up_that_drops_the_other_call(self):
        lines = ["11-29 12:35:12.800  1089  1185 D RILJ    : [0300]< GET_CURRENT_CALLS {[id=1,HOLDING,toa=129] [id=2,ACTIVE,toa=129] } [PHONE0]",
                 "11-29 12:35:12.826  1089  1185 D RILJ    : [0301]< HANGUP  [PHONE0]",
                 "11-29 12:35:12.827  1089  1185 D RILJ    : [0302]< GET_CURRENT_CALLS {} [PHONE0]",
                 "11-29 12:35:37.000  1089  1185 D RILJ    : [0310]< GET_CURRENT_CALLS {[id=1,HOLDING,toa=129] } [PHONE0]"]
        stamp, what, kind = ec.radio_race(lines)
        self.assertEqual(stamp, "11-29 12:35:12.826")
        self.assertEqual(kind, "hangup")
        self.assertIn("hung up", what)


class DialLost(unittest.TestCase):
    # framework_restart_own_call on the 16 AVD, 2026-12-17.
    LOST = ["12-17 16:51:49.287 14532 14532 D RILJ    : [0139]> DIAL [PHONE0]",
            "12-17 16:51:49.289 14532 14558 D RILJ    : [0139]< DIAL  [PHONE0]",
            "12-17 16:51:50.134 14532 14532 D RILJ    : [0141]> GET_CURRENT_CALLS [PHONE0]",
            "12-17 16:51:51.318 14532 15473 D RILJ    : [0141]< GET_CURRENT_CALLS {} [PHONE0]"]

    def test_a_dial_whose_first_list_is_empty(self):
        stamp, what = ec.dial_lost(self.LOST)
        self.assertEqual(stamp, "12-17 16:51:49.289")
        self.assertIn("as it was dialled", what)

    def test_a_dial_listed_is_no_fault(self):
        lines = [entry.replace("GET_CURRENT_CALLS {}", "GET_CURRENT_CALLS {[id=1,ACTIVE,toa=129,norm,mo,0] }")
                 for entry in self.LOST]
        self.assertIsNone(ec.dial_lost(lines))

    def test_a_dial_hung_up_before_its_list_is_no_fault(self):
        hangup = "12-17 16:51:50.000 14532 14532 D RILJ    : [0140]> HANGUP gsmIndex = 1 [PHONE0]"
        self.assertIsNone(ec.dial_lost(self.LOST[:2] + [hangup] + self.LOST[2:]))

    def test_a_dial_the_console_ended_is_no_fault(self):
        told = "12-17 16:51:50.000 14532 14558 D RILJ    : [UNSL]< UNSOL_RESPONSE_CALL_STATE_CHANGED [PHONE0]"
        self.assertIsNone(ec.dial_lost(self.LOST[:2] + [told] + self.LOST[2:]))

    def test_a_list_asked_for_before_the_dial_is_not_its(self):
        lines = [self.LOST[0], self.LOST[1],
                 "12-17 16:51:51.318 14532 15473 D RILJ    : [0138]< GET_CURRENT_CALLS {} [PHONE0]"]
        self.assertIsNone(ec.dial_lost(lines))

    def test_a_dial_refused_is_not_a_call_dropped(self):
        refused = "12-17 16:51:49.289 14532 14558 D RILJ    : [0139]< DIAL error 2 [PHONE0]"
        self.assertIsNone(ec.dial_lost([self.LOST[0], refused] + self.LOST[2:]))

    def test_a_list_from_a_phone_process_started_since_is_not_its(self):
        # A restart of the phone process: its new RIL starts afresh.
        restarted = "12-17 16:51:51.318 15999 16010 D RILJ    : [0141]< GET_CURRENT_CALLS {} [PHONE0]"
        self.assertIsNone(ec.dial_lost(self.LOST[:3] + [restarted]))

    def test_serials_counted_past_9999(self):
        wrapped = [entry.replace("[0139]", "[9999]").replace("[0141]", "[0001]") for entry in self.LOST]
        self.assertIsNotNone(ec.dial_lost(wrapped))
        before = [entry.replace("[0139]", "[0002]").replace("[0141]", "[9998]") for entry in self.LOST]
        self.assertIsNone(ec.dial_lost(before))

    def test_an_answer_is_not_a_dial(self):
        self.assertIsNone(ec.dial_lost([entry.replace("DIAL", "ANSWER") for entry in self.LOST]))

    def test_named_as_the_emulators_fault_for_a_check_it_failed(self):
        class Keeper:
            data_answer = None

            def since(self):
                return {"radio": DialLost.LOST, "logcat": []}
        saved = ec.KEEPER, ec.sh
        ec.KEEPER, ec.sh = Keeper(), lambda command: ""  # no time read: no audio server crash named
        try:
            fault = ec._emulator_fault(AssertionError("the call the user placed was hung up"))
            self.assertEqual(fault[0], "dial_lost")
            self.assertIn("12-17 16:51:49.289", fault[1])
        finally:
            ec.KEEPER, ec.sh = saved

    def test_a_dial_of_the_same_run_that_listed_its_call(self):
        lines = ["12-17 16:12:18.401  1136  1268 D RILJ    : [0178]< DIAL  [PHONE0]",
                 "12-17 16:12:20.398  1136  1339 D RILJ    : [0179]< GET_CURRENT_CALLS {[id=1,ACTIVE,toa=129,norm,mo,0,nonvoc,noevp,,cli=1,,1,audioQuality=0] } [PHONE0]",
                 "12-17 16:12:27.177  1136  1136 D RILJ    : [0181]> HANGUP gsmIndex = 1 [PHONE0]",
                 "12-17 16:12:27.193  1136  1307 D RILJ    : [0182]< GET_CURRENT_CALLS {} [PHONE0]"]
        self.assertIsNone(ec.dial_lost(lines))


class CallLists(unittest.TestCase):
    def test_the_last_list_read(self):
        lines = ["11-29 22:05:36.343  1091  1130 D RILJ    : [0312]< GET_CURRENT_CALLS {[id=1,ACTIVE,toa=129,norm,mt,0] } [PHONE0]",
                 "11-29 22:05:37.100  1091  1130 D RILJ    : [0313]< GET_CURRENT_CALLS {} [PHONE0]"]
        self.assertEqual(ec.last_call_list(lines), [])
        self.assertEqual(ec.last_call_list(lines[:1]), [("1", "ACTIVE")])
        self.assertIsNone(ec.last_call_list(["11-29 22:05:36.343  1091  1130 D RILJ    : [0312]> GET_CURRENT_CALLS [PHONE0]"]))


class Readings(unittest.TestCase):
    """The Calls tab's readings of one call, judged (readings_fault)."""

    def test_pending_then_recorded(self):
        self.assertIsNone(ec.readings_fault(["0 none", "900 PENDING", "2400 RECORDED"], "RECORDED", True))

    def test_anything_else_on_the_way(self):
        self.assertEqual(ec.readings_fault(["0 none", "300 NOT_RECORDED", "2400 RECORDED"], "RECORDED", True),
                         "read NOT_RECORDED on the way: none at 0 ms, then NOT_RECORDED at 300 ms, then RECORDED at 2400 ms")

    def test_never_the_last(self):
        self.assertEqual(ec.readings_fault(["0 none", "900 PENDING"], "RECORDED", True),
                         "never read RECORDED: none at 0 ms, then PENDING at 900 ms")
        self.assertEqual(ec.readings_fault([], "RECORDED", True), "never read RECORDED: nothing")

    def test_no_pending_read_says_nothing_of_the_window(self):
        self.assertEqual(ec.readings_fault(["0 none", "2400 RECORDED"], "RECORDED", True),
                         "read nothing between the row's write and the save: none at 0 ms, then RECORDED at 2400 ms")

    def test_the_test_call_needs_no_pending(self):
        self.assertIsNone(ec.readings_fault(["0 none", "500 TEST_CALL"], "TEST_CALL", False))
        self.assertEqual(ec.readings_fault(["0 none", "500 RECORDED"], "TEST_CALL", False),
                         "read RECORDED on the way: none at 0 ms, then RECORDED at 500 ms")


class AudioServer(unittest.TestCase):
    def test_a_process_age_from_its_stat(self):
        # The start time, 1500 ticks, is the 20th field after the name's
        # ')': read so even for a name with spaces and a ')' of its own.
        self.assertEqual(ec.stat_age("123 (audio server) S 1 123 0 0 -1 4194560 1 2 3 4 5 6 7 8 20 0 9 0 1500 1 2\n"
                                     "42.50 10.00\r\n"), 27.5)
        self.assertEqual(ec.stat_age("1 (a)b) S 1 1 0 0 -1 0 0 0 0 0 0 0 0 0 20 0 1 0 100 1\n3.00 1.00"), 2.0)

    def test_the_patchtrack_crash(self):
        self.assertEqual(ec.audioserver_patchtrack(fixture("audioserver-patchtrack-17.txt")), "11-29 16:59:53.697")  # the last

    def test_a_cfi_check_failing_under_it(self):
        self.assertEqual(ec.audioserver_patchtrack(fixture("audioserver-cfi-17.txt")), "11-30 02:38:35.761")

    def test_other_crashes_are_not_it(self):
        self.assertIsNone(ec.audioserver_patchtrack(fixture("crash-other-17.txt")))

    def test_only_a_crash_shortly_before_the_failure(self):
        lines = fixture("audioserver-patchtrack-17.txt")  # crashes at 16:58:40 and 16:59:53
        self.assertEqual(ec.audioserver_patchtrack(lines, "11-29 17:00:10.000"), "11-29 16:59:53.697")
        self.assertIsNone(ec.audioserver_patchtrack(lines, "11-29 17:01:00.000"))
        self.assertIsNone(ec.audioserver_patchtrack(lines, "11-29 16:58:00.000"))


class ScreenBeforeEachCheck(unittest.TestCase):
    """JemRec comes back on the screen it was left on, even in a new process:
    battery_restricted, run right after new_messengers, looked for home's
    card on the Messenger calls screen (the 16 AVD, 2026-12-24)."""

    def opened(self, check, previous):
        said = []
        with unittest.mock.patch.object(ec, "sh", said.append), \
                unittest.mock.patch.object(ec, "set_prefs", lambda **_: None), \
                unittest.mock.patch.object(ec, "start_recorder", lambda: said.append("the recorder")):
            ec.order_prep(check, previous)
        return said

    def test_home_is_opened_anew_whatever_the_check_before_left(self):
        said = self.opened(ec.battery_restricted, ec.new_messengers)
        self.assertEqual([f"am start -W --activity-clear-task -n {ec.PKG}/.MainActivity"], said)

    def test_nothing_left_on_a_fresh_boot(self):
        self.assertEqual([], self.opened(ec.battery_restricted, None))

    def test_before_the_steps_an_order_asks_for(self):
        said = self.opened(ec.succession, ec.new_messengers)
        self.assertIn("--activity-clear-task", said[0])
        self.assertEqual("the recorder", said[1])


class PassWithAFault(unittest.TestCase):
    """A try that passed with the audio server's crash where it may have
    reached what the check read is run again; one at a call's end, the
    server back at once, stands (4b). Real lines of the 17 AVD's run of
    2026-12-07 15:35, cut to those the reader reads."""

    def test_a_crash_as_a_call_ended_is_no_fault(self):
        self.assertIsNone(ec.audioserver_in_pass(fixture("audioserver-call-end-17.txt")))

    def test_a_crash_mid_call_is(self):
        # The first, at a call's end, stands; the SIGTRAP 8.9 s after it does not.
        at, how = ec.audioserver_in_pass(fixture("audioserver-mid-call-17.txt"))
        self.assertEqual(at, "12-07 15:39:22.840")
        self.assertIn("no call ending before it", how)

    def test_a_crash_at_a_call_end_with_no_server_back_is(self):
        lines = [line for line in fixture("audioserver-call-end-17.txt") if "main: starting" not in line]
        at, how = ec.audioserver_in_pass(lines)
        self.assertEqual(at, "12-07 15:36:06.576")
        self.assertIn("no new server within 1 s", how)

    def test_other_crashes_are_not_it(self):
        self.assertIsNone(ec.audioserver_in_pass(fixture("crash-other-17.txt")))
        self.assertIsNone(ec.audioserver_in_pass([]))

    @staticmethod
    def _state(at, call, state):
        """Telecom's line for [call] going to [state] at [at], as the 17 AVD
        writes it (run 20261207-191131), cut after the id."""
        return (f"12-07 {at}   643  1983 I Telecom : CallsManager: setCallState X(X) -> {state}, "
                f"call: [Call id={call}, tId=1590, state=X")

    def _call_waiting(self, *before):
        """TC@2 ends at 15:36:05.553 and the server crashes 1 s on (the
        fixture's crash, restart and all), after [before]."""
        crash = fixture("audioserver-call-end-17.txt")
        return [*before, self._state("15:36:05.553", "TC@2", "DISCONNECTED"), *crash[1:]]

    def test_a_crash_as_one_call_ended_with_another_still_up_is(self):
        # Call waiting: TC@1 held while TC@2 talked; TC@2's end and the crash
        # after it reach TC@1's audio (PLAN 4c).
        lines = self._call_waiting(self._state("15:35:50.000", "TC@1", "ACTIVE"),
                                   self._state("15:35:55.000", "TC@2", "ACTIVE"),
                                   self._state("15:35:55.010", "TC@1", "ON_HOLD"))
        at, how = ec.audioserver_in_pass(lines)
        self.assertEqual(at, "12-07 15:36:06.576")
        self.assertIn("TC@1 still up", how)

    def test_a_crash_after_every_call_ended_or_with_one_only_ringing_is_not(self):
        ended = self._call_waiting(self._state("15:35:50.000", "TC@1", "ACTIVE"),
                                   self._state("15:35:58.000", "TC@1", "DISCONNECTED"),
                                   self._state("15:35:59.000", "TC@2", "ACTIVE"))
        self.assertIsNone(ec.audioserver_in_pass(ended))
        # succession: the next call rings in a moment after the drop.
        ringing = self._call_waiting(self._state("15:35:59.000", "TC@2", "ACTIVE"),
                                     self._state("15:36:05.900", "TC@3", "RINGING"))
        self.assertIsNone(ec.audioserver_in_pass(ringing))

    def test_only_a_crash_before_the_mark_is_judged_with_its_restart_after_it(self):
        crash = fixture("audioserver-call-end-17.txt")  # its restart the last line
        # Read as the check ended, the new server's line still to come.
        self.assertIsNotNone(ec.audioserver_in_pass(crash[:3]))
        self.assertIsNone(ec.audioserver_in_pass(crash, mark=3))
        # A crash after the check's end falls in the pause before the next.
        mid = fixture("audioserver-mid-call-17.txt")
        cut = next(i for i, line in enumerate(mid) if "15:39:22" in line)
        self.assertIsNone(ec.audioserver_in_pass(mid, mark=cut))

    class Keeper:
        """KEEPER with each try's window given."""

        def __init__(self, windows):
            self.windows, self.tries = list(windows), -1

        def begin(self):
            self.tries += 1

        def since(self, mark=None):
            lines = self.windows[min(self.tries, len(self.windows) - 1)]
            return {"logcat": list(lines), "radio": []}

    def _run(self, windows, left_up_after=(), failed=(), race_repair_ends_call=False, booting=(), no_rerun=False):
        """app_call_not_listed passing every try but those numbered in
        [failed] (from 1), which fail as the radio race does; each try's
        logcat from [windows] (the last again past its end), a call left up
        after each try in [left_up_after]: the order of tries, repairs, boots
        and hang-ups, and what the runner printed."""
        events = []
        call = {"up": False}

        def app_call_not_listed():
            events.append("try")
            n = events.count("try")
            call["up"] = n in left_up_after
            assert n not in failed, "the call never rang"
            return "passed"

        def wait_for(ready, *_):
            if not ready():
                raise TimeoutError

        def hang_up():
            events.append("hang up")
            call["up"] = False

        def repair(kind):
            events.append(f"repair {kind}")
            if race_repair_ends_call and kind == "radio_race":
                call["up"] = False  # as repair's hang-up of the race's call
            return kind not in booting  # [booting]: put right by a boot

        stubs = dict(
            emulator_gone=lambda: False, adb_answers=lambda *a, **k: True,
            cancel_rings_in=lambda: None, phone_idle=lambda: not call["up"], order_prep=lambda c, p: None,
            wait_for=wait_for, hang_up=hang_up, sh=lambda cmd: "    mCallState=2",
            emulator_fault=lambda e: ("radio_race", "the radio race"),
            nothing_pending=lambda: None, app_crashes=lambda: set(), keep_evidence=lambda *a: None,
            where_things_stood=lambda: "", what_happened=lambda: "", why_emulator_ended=lambda: "",
            KEEPER=self.Keeper(windows), CRASHED=[], LEFT_UP=[], fresh_boot_asked=None, ending_said=False,
            repair=repair,
            boot_afresh=lambda why: events.append("boot"), settle_audio_server=lambda ended: None, try_ended=None,
        )
        printed = io.StringIO()
        with contextlib.ExitStack() as stack:
            for name, stub in stubs.items():
                stack.enter_context(unittest.mock.patch.object(ec, name, stub))
            stack.enter_context(contextlib.redirect_stdout(printed))
            real_tries = ec._tries

            def tries(*args, **kwargs):
                out = real_tries(*args, **kwargs)
                self.booted_after = out[2]
                return out
            stack.enter_context(unittest.mock.patch.object(ec, "_tries", tries))
            results = ec.run([app_call_not_listed], no_rerun=no_rerun)
            self.left_up = list(ec.LEFT_UP)
        self.tries = results[0][1]
        return events, [t["status"] for t in results[0][1]], printed.getvalue()

    def test_a_call_left_up_by_a_pass_with_a_crash_fails_the_check(self):
        # Its cleanup left the call as a pass's would (1.16.1's review).
        events, statuses, printed = self._run([fixture("audioserver-mid-call-17.txt"), []], left_up_after={1})
        self.assertEqual(events, ["try", "repair audioserver_patchtrack", "hang up", "try"])
        self.assertEqual(self.left_up, ["app_call_not_listed"])
        self.assertIn("(a call left up before app_call_not_listed, by app_call_not_listed's own try before: ended)",
                      printed)

    def test_a_radio_race_in_a_pass_with_a_crash_is_put_right_not_laid_on_the_check(self):
        # Both faults in one try: the race's call is the race's (review round 2).
        window = fixture("audioserver-mid-call-17.txt") + fixture("radio-race-17.txt")
        events, statuses, printed = self._run([window, []], left_up_after={1}, race_repair_ends_call=True)
        self.assertEqual(events, ["try", "repair radio_race", "repair audioserver_patchtrack", "try"])
        self.assertEqual(statuses, ["EMU", "PASS"])
        self.assertEqual(self.left_up, [])
        self.assertIn(", in the same try: put right before the next)", printed)

    def test_a_dial_dropped_in_a_pass_is_put_right_before_the_next(self):
        # Its call stays in the modem, dialled out; left, it failed the next
        # check (unlocking_start, 2026-12-17).
        events, statuses, printed = self._run([DialLost.LOST, []])
        self.assertEqual(events[:2], ["try", "repair dial_lost"])
        self.assertEqual(statuses, ["PASS"])
        # Its history row says so (1.19's lows, F3).
        self.assertEqual(self.tries[-1]["fault"], "dial_lost")
        self.assertIn("as it was dialled", printed)
        self.assertIn(", in a check that passed: put right before the next)", printed)

    def test_a_call_left_up_by_a_failed_try_is_the_rerun_s_own(self):
        # A try that failed may leave its call: put right before the rerun,
        # no failure of its own (review round 2 of 1.13.5).
        events, statuses, printed = self._run([[]], left_up_after={1}, failed={1})
        self.assertEqual(events, ["try", "repair radio_race", "hang up", "try"])
        self.assertEqual(statuses, ["EMU", "PASS"])
        self.assertEqual(self.left_up, [])

    def test_a_pass_with_a_crash_mid_call_is_run_again(self):
        events, statuses, printed = self._run([fixture("audioserver-mid-call-17.txt"), []])
        self.assertEqual(events, ["try", "repair audioserver_patchtrack", "try"])
        self.assertEqual(statuses, ["EMU", "PASS"])
        self.assertIn("EMU  app_call_not_listed the emulator's audio server crashed in "
                      "PatchTrack::getNextBuffer (12-07 15:39:22.840, with no call ending before it", printed)
        self.assertIn("the check: passed, but the emulator's fault may have reached it: passed", printed)

    def test_a_pass_with_a_crash_as_a_call_ended_stands(self):
        events, statuses, printed = self._run([fixture("audioserver-call-end-17.txt")])
        self.assertEqual(events, ["try"])
        self.assertEqual(statuses, ["PASS"])

    def test_a_dial_dropped_with_the_third_fault_boots_once(self):
        # The dial's repair boots afresh: the third fault's boot after it
        # was a second cold boot (1.19's lows, F4).
        crash = fixture("audioserver-mid-call-17.txt")
        events, statuses, printed = self._run([crash, crash, crash + DialLost.LOST, []], booting={"dial_lost"})
        self.assertEqual(events, ["try", "repair audioserver_patchtrack", "try", "repair audioserver_patchtrack",
                                  "try", "repair dial_lost", "try"])
        self.assertEqual(statuses, ["EMU", "EMU", "EMU", "PASS"])

    def test_a_dial_dropped_beside_a_race_in_a_pass_is_the_one_put_right(self):
        # By a boot, which puts the race right too: the row says the dial
        # (1.19.1's review; it said radio_race).
        events, statuses, printed = self._run([fixture("radio-race-17.txt") + DialLost.LOST, []], booting={"dial_lost"})
        self.assertEqual(events[:2], ["try", "repair dial_lost"])
        self.assertNotIn("repair radio_race", events)
        self.assertEqual(statuses, ["PASS"])
        self.assertEqual(self.tries[-1]["fault"], "dial_lost")

    def test_a_boot_that_put_a_pass_right_is_said_with_no_retry(self):
        # --no-retry: no try after the fault, but the boot is the run's to
        # know - the next check is on a fresh emulator (1.19.1's review).
        crash = fixture("audioserver-mid-call-17.txt")
        events, statuses, printed = self._run([crash + DialLost.LOST], booting={"dial_lost"}, no_rerun=True)
        self.assertEqual(events, ["try", "repair dial_lost"])
        self.assertEqual(statuses, ["EMU"])
        self.assertTrue(self.booted_after)

    def test_after_a_dial_dropped_boots_the_trys_own_fault_is_not_repaired(self):
        crash = fixture("audioserver-mid-call-17.txt")
        events, statuses, printed = self._run([crash + DialLost.LOST, []], booting={"dial_lost"})
        self.assertEqual(events, ["try", "repair dial_lost", "try"])
        self.assertEqual(statuses, ["EMU", "PASS"])
        # Run again on that boot: the try after it is the last, and no boot
        # came after it - a call it leaves is laid at its door (1.19.1's
        # review, round 2).
        self.assertFalse(self.booted_after)
        # Its row names both: the crash, and the dial that boot put right.
        self.assertEqual(self.tries[0]["fault"], "audioserver_patchtrack+dial_lost")
        row = ec.history_row("s", "t", 37, "app_call_not_listed", self.tries, "changed").split("\t")
        self.assertEqual((row[4], row[5], row[7]), ("EMU", "PASS", "audioserver_patchtrack+dial_lost"))

    def test_a_crash_alone_is_named_alone(self):
        events, statuses, printed = self._run([fixture("audioserver-mid-call-17.txt"), []])
        self.assertEqual(statuses, ["EMU", "PASS"])
        self.assertEqual(self.tries[0]["fault"], "audioserver_patchtrack")

    def test_the_fault_in_every_try_fails_it_at_last(self):
        events, statuses, printed = self._run([fixture("audioserver-mid-call-17.txt")])
        self.assertEqual(events, ["try", "repair audioserver_patchtrack", "try", "repair audioserver_patchtrack",
                                  "try", "boot", "try"])
        self.assertEqual(statuses, ["EMU", "EMU", "EMU", "FAIL"])
        self.assertIn("FAIL app_call_not_listed passed, but the emulator's fault may have reached it", printed)


class SettleAudioServer(unittest.TestCase):
    """The pause before each try (4b): SETTLE_S since the try before
    ended, and the audio server running SETTLE_S - at most 15 s."""

    def _settle(self, ended, started):
        """settle_audio_server on a clock at 100 s: the try before ended at
        [ended], the audio server started at [started] (None: none runs).
        When it returned, and what it printed."""
        clock = {"now": 100.0}

        def sleep(s):
            clock["now"] += s

        def age():
            return None if started is None else clock["now"] - started

        printed = io.StringIO()
        with unittest.mock.patch.object(ec.time, "monotonic", lambda: clock["now"]), \
                unittest.mock.patch.object(ec.time, "sleep", sleep), \
                unittest.mock.patch.object(ec, "audio_server_age", age), \
                contextlib.redirect_stdout(printed):
            ec.settle_audio_server(ended)
        return clock["now"], printed.getvalue()

    def test_a_try_just_ended_waits_out_the_rest(self):
        # Ended 0.5 s before: 1.5 s more.
        self.assertEqual(self._settle(ended=99.5, started=0.0), (101.5, ""))

    def test_a_server_just_back_is_waited_for(self):
        now, printed = self._settle(ended=None, started=99.5)
        self.assertEqual(now, 101.5)

    def test_nothing_to_wait_for(self):
        self.assertEqual(self._settle(ended=50.0, started=0.0), (100.0, ""))

    def test_no_server_goes_ahead_after_15_s(self):
        now, printed = self._settle(ended=None, started=None)
        self.assertEqual(now, 115.0)
        self.assertIn("the audio server not running 2 s after 15 s: the try goes ahead", printed)


class OggProblem(unittest.TestCase):
    """ogg_problem says a packet RFC 6716 3.4 calls malformed, where it once
    raised "index out of range" from its own reading: the Android 17 AVD's
    20261201_131606_in_TestKept.ogg ended in 122 empty packets (2026-12-01)."""

    @staticmethod
    def stream(audio):
        """An Ogg Opus stream whose audio pages each end one of [audio]'s
        packets, positioned and marked as JemRec writes them."""
        import struct

        def crc(page):
            c = 0
            for b in page:
                c ^= b << 24
                for _ in range(8):
                    c = ((c << 1) ^ 0x04C11DB7) if c & 0x80000000 else c << 1
                c &= 0xFFFFFFFF
            return c

        def page(flags, position, sequence, packet):
            lacing = bytes([255] * (len(packet) // 255) + [len(packet) % 255])
            head = (b"OggS" + bytes([0, flags]) + struct.pack("<q", position) + struct.pack("<I", 7)
                    + struct.pack("<I", sequence) + b"\0\0\0\0" + bytes([len(lacing)]) + lacing)
            whole = bytearray(head + packet)
            whole[22:26] = struct.pack("<I", crc(bytes(whole)))
            return bytes(whole)

        head = b"OpusHead" + bytes([1, 2]) + struct.pack("<H", 0) + struct.pack("<I", 48000) + b"\0\0\0"
        tags = b"OpusTags" + struct.pack("<I", 6) + b"JemRec" + struct.pack("<I", 0)
        pages = [page(2, 0, 0, head), page(0, 0, 1, tags)]
        for n, packet in enumerate(audio):
            last = n == len(audio) - 1
            pages.append(page(4 if last else 0, (n + 1) * 960, n + 2, packet))
        return b"".join(pages)

    def problem(self, data):
        adb = ec.adb
        ec.adb = lambda *args, **kwargs: data
        try:
            return ec.ogg_problem("/sdcard/x.ogg")
        finally:
            ec.adb = adb

    def test_a_whole_stream_is_valid(self):
        frame = bytes([0xF8]) + bytes(10)  # a 20 ms CELT frame
        self.assertIsNone(self.problem(self.stream([frame, frame, frame])))

    def test_an_empty_packet_is_said(self):
        frame = bytes([0xF8]) + bytes(10)
        self.assertEqual(self.problem(self.stream([frame, b"", frame])),
                         "page 3: packet 4 is empty - RFC 6716 3.4 [R1]: at least one byte")

    def test_a_code_3_packet_of_no_frames_or_too_long_is_said(self):
        # RFC 6716 3.4 [R5]: at least one frame, 120 ms at most - six 20 ms ones.
        frame = bytes([0xF8]) + bytes(10)
        self.assertEqual(self.problem(self.stream([frame, bytes([0xFB, 0]) + bytes(4)])),
                         "page 3: packet 4 is code 3 with 0 frames - RFC 6716 3.4 [R5]: at least one, and 120 ms at most")
        self.assertEqual(self.problem(self.stream([frame, bytes([0xFB, 7]) + bytes(7)])),
                         "page 3: packet 4 is code 3 with 7 frames - RFC 6716 3.4 [R5]: at least one, and 120 ms at most")

    def test_a_code_3_packet_without_its_frame_count_is_said(self):
        frame = bytes([0xF8]) + bytes(10)
        self.assertEqual(self.problem(self.stream([frame, bytes([0xFB])])),
                         "page 3: packet 4 is code 3 without its frame count - RFC 6716 3.4 [R6], [R7]")


class SoundGap(unittest.TestCase):
    """The silence a move left, from the audio service's log of players:
    the Android 16 and 17 AVDs' own (2026-12-01, a call's ringtone), and a reopen
    in the words AOSP gives each version (android12-release's "state:",
    android15-release's "event:" and "releasing ..., uid:")."""

    REOPEN_15 = """Events log: playback activity as reported through PlayerBase
12-01 15:11:30:957 new player piid:231 uid/pid:10181/15928 package:com.jemcik.jemrec type:android.media.AudioTrack attr:AudioAttributes: usage=USAGE_MEDIA
12-01 15:11:31:020 player piid:231 event:started
12-01 15:11:35:160 player piid:231 event:stopped
12-01 15:11:35:170 releasing player piid:231, uid:10181
12-01 15:11:35:500 new player piid:239 uid/pid:10181/15928 package:com.jemcik.jemrec type:android.media.AudioTrack attr:AudioAttributes: usage=USAGE_MEDIA
12-01 15:11:35:612 player piid:239 event:started

  allowed capture policies:
"""

    def test_a_reopen_on_15_and_later(self):
        self.assertEqual(ec.sound_gap(self.REOPEN_15, {"231"}, "10181"), 452)

    def test_a_reopen_on_12(self):
        on_12 = self.REOPEN_15.replace("event:", "state:").replace(", uid:10181", "")
        self.assertEqual(ec.sound_gap(on_12, {"231"}, "10181"), 452)

    def test_released_before_any_stop_counts_from_the_release(self):
        released = self.REOPEN_15.replace("12-01 15:11:35:160 player piid:231 event:stopped\n", "")
        self.assertEqual(ec.sound_gap(released, {"231"}, "10181"), 442)

    def test_a_new_player_made_before_the_old_one_goes(self):
        early = self.REOPEN_15.replace(
            "12-01 15:11:35:500 new player piid:239", "12-01 15:11:35:100 new player piid:239")
        lines = early.splitlines()
        made = next(line for line in lines if "new player piid:239" in line)
        lines.remove(made)
        lines.insert(lines.index("12-01 15:11:35:160 player piid:231 event:stopped"), made)
        self.assertEqual(ec.sound_gap("\n".join(lines), {"231"}, "10181"), 452)

    def test_another_apps_player_is_not_the_new_one(self):
        other = self.REOPEN_15.replace("new player piid:239 uid/pid:10181/", "new player piid:239 uid/pid:1000/")
        self.assertIsNone(ec.sound_gap(other, {"231"}, "10181"))

    def test_the_old_player_playing_on_says_nothing(self):
        self.assertIsNone(ec.sound_gap(self.REOPEN_15, {"239"}, "10181"))

    def test_the_16_avds_own_log(self):
        dump = "\n".join(fixture("avd16-audio-player-events.txt"))
        # Its ringtone's player released with none after it: no gap.
        self.assertIsNone(ec.sound_gap(dump, {"87"}, "1000"))
        # Its lines read as times of the day: a stand-in new player after it.
        later = dump.replace("12-01 16:52:40:797 releasing player piid:87, uid:1000",
                             "12-01 16:52:40:797 releasing player piid:87, uid:1000\n"
                             "12-01 16:52:41:000 new player piid:95 uid/pid:1000/719 package:x\n"
                             "12-01 16:52:41:120 player piid:95 event:started")
        self.assertEqual(ec.sound_gap(later, {"87"}, "1000"), 323)

    def test_the_17_avds_own_log(self):
        # Headed otherwise, its lines indented: read all the same.
        dump = "\n".join(fixture("avd17-audio-player-events.txt"))
        self.assertIsNone(ec.sound_gap(dump, {"39"}, "1000"))
        later = dump.replace("  12-01 17:06:34:156 releasing player piid:39, uid:1000",
                             "  12-01 17:06:34:156 releasing player piid:39, uid:1000\n"
                             "  12-01 17:06:34:300 new player piid:47 uid/pid:1000/641 package:x\n"
                             "  12-01 17:06:34:410 player piid:47 event:started")
        self.assertEqual(ec.sound_gap(later, {"39"}, "1000"), 254)

    def test_a_late_start_is_no_going_back(self):
        ec.assert_went_on((10, -560, 452), "switched")
        with self.assertRaisesRegex(AssertionError, "went 560 ms back"):
            ec.assert_went_on((10, -560), "switched")
        with self.assertRaisesRegex(AssertionError, "went 400 ms back"):
            ec.assert_went_on((10, -560, 160), "switched")
        with self.assertRaisesRegex(AssertionError, "silent 1200 ms"):
            ec.assert_went_on((10, -1250, 1200), "switched")
        with self.assertRaisesRegex(AssertionError, "skipped"):
            ec.assert_went_on((10, 50, 160), "switched")


class AllowanceTakenBack(unittest.TestCase):
    """_forget_wifi_allowed takes the Wi-Fi's allowance back with
    system_server stopped; a step after that which fails puts Android's list
    back from the copy kept beside it before it throws, as its callers'
    cleanups begin only once it returns; after either restart the same
    waits - Android, shared storage, Wi-Fi - before the next check, and a
    fresh boot where the give-back does not bring it all back (1.14's
    reviews R9 to R12)."""

    KEYS = "/data/misc/adb/adb_temp_keys.xml"
    KEPT = "/data/local/tmp/jemrec-keys-kept.xml"
    AFTER = ("Android back after", "shared storage mounted again after", "Wi-Fi connected after")

    def _forget(self, failing=None, still_listed=False, give_back_fails=False, copy_lost=False, rm_fails=False,
                take_lost=False):
        """The take-back on a faked device that answers each wait as a
        settled emulator does: the allowance listed until the restart's
        command (or after it too, [still_listed]) and again once the copy
        goes back (not, [copy_lost]); a wait whose name holds [failing]
        times out, as wait_for does, and so does the give-back's first,
        [give_back_fails]; the copy's removal fails, [rm_fails]; the
        take-back's own command runs and its answer is lost, [take_lost].
        (what it raised, what it returned, every event in order, what it
        printed)."""
        state = {"taken": False, "given": False}
        events = []

        def su(command):
            if command.startswith("stop;") and command.endswith("; start"):
                if "grep -v '<wifiAP'" in command and f"cp -p {self.KEYS} {self.KEPT}" in command:
                    state["taken"] = True
                    events.append("take")
                    if take_lost:
                        raise subprocess.TimeoutExpired(["adb", "shell", "su", "0", command], 60)
                elif f"cp -p {self.KEPT} {self.KEYS}" in command:
                    state["given"] = True
                    events.append("give")
            elif command == f"rm -f {self.KEPT}":
                events.append("rm")
                if rm_fails:
                    raise TimeoutError("adb shell timed out")
            elif command == "ss -ltnp":
                # adbd's Wireless debugging port open: the network allowed,
                # asked nothing (_allow_again_after_restart).
                return 'LISTEN 0 4 *:37819 *:* users:(("adbd",pid=4645,fd=9))'
            return "<?xml" if command.startswith("head") else ""

        def sh(command):
            return {
                "service check activity": "Service activity: found",
                "pm path android": "package:/system/framework/framework-res.apk",
                "test -d /storage/emulated/0/Android && echo up": "up",
                "cmd wifi status": 'Wifi is enabled\nWifi is connected to "AndroidWifi"',
                "settings get global adb_wifi_enabled": "0",
            }.get(command, "")

        def wait_for(predicate, timeout, what, step=0.5):
            events.append(what)
            if (failing and failing in what) or (give_back_fails and "given back" in what):
                raise TimeoutError(what)
            value = predicate()
            if not value:
                raise TimeoutError(what)
            return value

        def listed():
            events.append("read")
            if state["given"]:
                return "" if copy_lost else "<wifiAP/>"
            return "" if state["taken"] and not still_listed else "<wifiAP/>"

        stubs = {
            "su": su,
            "sh": sh,
            "_adb_keys": listed,
            "wait_for": wait_for,
            "boot_after_check": lambda why: events.append("boot"),
        }
        printed = io.StringIO()
        with contextlib.ExitStack() as stack:
            for name, stub in stubs.items():
                stack.enter_context(unittest.mock.patch.object(ec, name, stub))
            stack.enter_context(unittest.mock.patch.object(ec.time, "sleep", lambda s: None))
            stack.enter_context(contextlib.redirect_stdout(printed))
            try:
                return None, ec._forget_wifi_allowed(), events, printed.getvalue()
            except Exception as e:
                return e, None, events, printed.getvalue()

    def test_a_take_back_whose_answer_is_lost_asks_a_fresh_boot_and_gives_nothing_back(self):
        # adb's answer lost with the command run: the copy may be missing or
        # an older one, so it is not put back (1.14's review R13, L2).
        raised, _, events, _ = self._forget(take_lost=True)
        self.assertIsInstance(raised, subprocess.TimeoutExpired)
        self.assertEqual(events, ["read", "take", "boot"])

    def _restart(self, why):
        return [f"{a} {why}" for a in self.AFTER]

    def _again(self, why):
        """The Wi-Fi allowed again after a restart (_allow_again_after_restart)."""
        return [f"Wi-Fi connected, to allow it again after {why}", f"Wireless debugging allowed again after {why}",
                "Wireless debugging off"]

    def test_taken_back_restarted_waited_for_and_read_back_in_that_order(self):
        raised, taken, events, _ = self._forget()
        self.assertIsNone(raised)
        self.assertTrue(taken)
        # The first read is the look for an allowance to take back.
        self.assertEqual(events, ["read", "take", *self._restart("system_server's restart"), "read", "rm"])

    def test_a_failed_step_gives_the_list_back_waits_for_android_and_still_fails(self):
        # The 15 AVD, 2026-12-04: shared storage not mounted after the
        # restart; had it stayed so, the allowance stayed gone for the
        # checks after it, as the three after allow_this_wifi failed.
        waits = self._restart("system_server's restart")
        for i, step in enumerate(waits):
            raised, _, events, _ = self._forget(failing=step)
            self.assertIsInstance(raised, TimeoutError, step)
            self.assertEqual(str(raised), step)
            self.assertEqual(events, ["read", "take", *waits[:i + 1],
                                      "give", *self._restart("the allowance was given back"),
                                      *self._again("the allowance was given back"), "read"], step)
        raised, _, events, _ = self._forget(still_listed=True)
        self.assertIsInstance(raised, AssertionError)
        self.assertEqual(events, ["read", "take", *waits, "read",
                                  "give", *self._restart("the allowance was given back"),
                                      *self._again("the allowance was given back"), "read"])

    def test_a_give_back_that_fails_too_asks_a_fresh_boot_and_leaves_the_steps_own_failure(self):
        raised, _, events, printed = self._forget(failing="shared storage mounted again after system_server",
                                                  give_back_fails=True)
        self.assertEqual(str(raised), "shared storage mounted again after system_server's restart")
        self.assertIn("Android back after the allowance was given back", printed)
        self.assertEqual(events[-1], "boot")

    def test_a_copy_that_did_not_go_back_is_said_and_asks_a_fresh_boot(self):
        raised, _, events, printed = self._forget(failing="Wi-Fi connected after system_server", copy_lost=True)
        self.assertIsInstance(raised, TimeoutError)
        self.assertIn("the Wi-Fi's allowance not given back", printed)
        self.assertEqual(events[-1], "boot")

    def test_a_give_back_that_holds_asks_no_fresh_boot(self):
        _, _, events, _ = self._forget(failing="Android back after system_server")
        self.assertNotIn("boot", events)

    def test_a_copy_not_removed_leaves_the_take_back_done(self):
        raised, taken, events, printed = self._forget(rm_fails=True)
        self.assertIsNone(raised)
        self.assertTrue(taken)
        self.assertIn("rm", events)
        self.assertIn("adb shell timed out", printed)


class AllowedAgainAfterRestart(unittest.TestCase):
    """After a restart of Android's framework the Wi-Fi is allowed again by
    Android's own question, not read from the file: Android 12 forgets
    every allowed network as its framework starts, while the file still
    lists it (the 12 AVD, 2026-12-08). A question is answered Always allow;
    a port open with none asked is the network still allowed; neither by
    the cap fails, and in a check's cleanup asks a fresh boot."""

    def _allow(self, asked=0, port=False, listed=True):
        """On a faked device: [asked] questions Android puts up, one at a
        time, each gone once answered; adbd's port open from the start,
        [port]; the network in Android's list after an answer, [listed].
        (what it raised, every event in order)."""
        state = {"asked": asked}
        events = []

        def sh(command):
            if command.startswith("settings put global adb_wifi_enabled"):
                events.append("switch " + command[-1])
            return {
                "cmd wifi status": 'Wifi is enabled\nWifi is connected to "AndroidWifi"',
                "settings get global adb_wifi_enabled": "0",
            }.get(command, "")

        def su(command):
            if command == "ss -ltnp" and port:
                return 'LISTEN 0 4 *:37819 *:* users:(("adbd",pid=4645,fd=9))'
            return ""

        def answer(allow):
            if state["asked"]:
                events.append("allow" if allow else "cancel")
                state["asked"] -= 1

        def wait_for(predicate, timeout, what, step=0.5):
            events.append(what)
            for _ in range(5):
                value = predicate()
                if value:
                    return value
            raise TimeoutError(what)

        stubs = {"sh": sh, "su": su, "_questions": lambda: 1 if state["asked"] else 0,
                 "_answer_questions": answer, "wait_for": wait_for,
                 "_wifi_allowed": lambda: listed,
                 "boot_after_check": lambda why: events.append("boot")}
        with contextlib.ExitStack() as stack:
            for name, stub in stubs.items():
                stack.enter_context(unittest.mock.patch.object(ec, name, stub))
            stack.enter_context(unittest.mock.patch.object(ec.time, "sleep", lambda s: None))
            stack.enter_context(contextlib.redirect_stdout(io.StringIO()))
            try:
                return ec._allow_again_after_restart("a restart"), events
            except Exception as e:
                return e, events

    def test_a_question_asked_is_answered_always_allow_and_the_switch_left_off(self):
        done, events = self._allow(asked=1)
        self.assertIs(done, True)
        self.assertEqual(events, ["Wi-Fi connected, to allow it again after a restart", "switch 1",
                                  "Wireless debugging allowed again after a restart", "allow",
                                  "the Wi-Fi listed as allowed again after a restart", "switch 0",
                                  "Wireless debugging off"])

    def test_an_answer_that_did_not_take_fails(self):
        raised, events = self._allow(asked=1, listed=False)
        self.assertIsInstance(raised, TimeoutError)
        self.assertEqual(str(raised), "the Wi-Fi listed as allowed again after a restart")
        self.assertNotIn("switch 0", events)

    def test_no_question_and_the_port_open_is_the_network_still_allowed(self):
        done, events = self._allow(port=True)
        self.assertIs(done, True)
        self.assertNotIn("allow", events)
        self.assertNotIn("the Wi-Fi listed as allowed again after a restart", events)
        self.assertEqual(events[-2:], ["switch 0", "Wireless debugging off"])

    def test_no_question_and_no_port_fails_and_a_cleanup_asks_a_fresh_boot(self):
        raised, events = self._allow()
        self.assertIsInstance(raised, TimeoutError)
        self.assertEqual(str(raised), "Wireless debugging allowed again after a restart")
        boots = []
        with unittest.mock.patch.object(ec, "_allow_again_after_restart", lambda why: (_ for _ in ()).throw(
                TimeoutError(why))), \
                unittest.mock.patch.object(ec, "boot_after_check", lambda why: boots.append(why)), \
                unittest.mock.patch.object(ec, "flush_saved", lambda: None), \
                contextlib.redirect_stdout(io.StringIO()):
            ec._allowed_again_or_boot("a restart")
        self.assertEqual(len(boots), 1)
        self.assertIn("not given again after a restart", boots[0])

    def test_every_framework_restart_check_allows_it_again_in_its_cleanup(self):
        import inspect
        for check in (ec.framework_restart_reads, ec.framework_restart_message, ec.framework_restart_own_call):
            self.assertIn("_allowed_again_or_boot(", inspect.getsource(check), check.__name__)
        self.assertIn("_allow_again_after_restart(", inspect.getsource(ec._give_keys_back))


class FreshBootAsked(unittest.TestCase):
    """A fresh boot a check asks for (boot_after_check) comes before the
    emulator is used again: before the asking check's rerun after a repair
    on the same boot, not after it; and one fresh boot answers it, whatever
    made it (1.14's review R13, L1). And an emulator that ended is said
    once, its crash report named once, whichever path finds it: the check
    it ended during (LOST), or the boot after it (GONE) - a check's start,
    a repair's - or the run's end (R15, n3; R16, n1 and n2; R17, n2; R18,
    n2)."""

    def _run(self, fault, first_try_asks=True, no_rerun=False, alone=False, boot_fails=False):
        """The runner with the device faked: allow_this_wifi's first try
        asks a fresh boot and fails with [fault] - "adb_lost", repaired on
        the same boot; "gone", the emulator ending; "after repair", adb_lost
        and the emulator ending after the repair, before the rerun;
        "during the look", the emulator ending as the fault is read, and
        the repair booting it - and its second passes; or, "after", it
        passes and the emulator ends after it; or, "gone, then after", the
        first ends with the emulator and the second passes and the
        emulator ends again after it. Then the next check - none if
        [alone]. [no_rerun]: --no-retry, no try after a fault. [boot_fails]:
        every fresh boot fails.
        Returns the order of tries, repairs and boots, the ask left, and
        what the runner printed."""
        events = []
        tries = {"n": 0}
        state = {"gone": False}

        def allow_this_wifi():
            tries["n"] += 1
            events.append(f"try {tries['n']}")
            if tries["n"] == 1:
                if first_try_asks:
                    ec.boot_after_check("the give-back did not hold")
                if fault in ("gone", "after"):
                    state["gone"] = True
                if fault == "gone, then after":
                    state["gone"] = True
                if fault != "after":
                    raise subprocess.TimeoutExpired(["adb", "shell", "service check activity"], 60)
            elif fault == "gone, then after":
                state["gone"] = True
            return "passed"

        def wireless_between_starts():
            events.append("next check")
            return "passed"

        def cold_boot():
            if boot_fails:
                events.append("boot failed")
                raise RuntimeError("the emulator did not come up")
            state["gone"] = False
            events.append("boot")

        def emulator_fault(e):
            if fault == "during the look":
                state["gone"] = True
            return "adb_lost", "adb stopped reaching the emulator"

        def repair(kind):
            events.append(f"repair {kind}")
            if fault == "after repair":
                state["gone"] = True
            if fault == "during the look":
                ec.boot_afresh("adb did not come back")
                return False
            return True

        stubs = dict(
            emulator_gone=lambda: state["gone"], adb_answers=lambda *a, **k: True,
            cancel_rings_in=lambda: None, phone_idle=lambda: True, order_prep=lambda c, p: None,
            nothing_pending=lambda: None, app_crashes=lambda: set(), keep_evidence=lambda *a: None,
            where_things_stood=lambda: "", what_happened=lambda: "", why_emulator_ended=lambda: "",
            KEEPER=None, CRASHED=[], LEFT_UP=[], fresh_boot_asked=None, ending_said=False,
            emulator_fault=emulator_fault, repair=repair,
            cold_boot=cold_boot, only_an_emulator=lambda: None, set_up=lambda apk: None,
            settle_audio_server=lambda ended: None, try_ended=None,
        )
        printed = io.StringIO()
        with contextlib.ExitStack() as stack:
            for name, stub in stubs.items():
                stack.enter_context(unittest.mock.patch.object(ec, name, stub))
            stack.enter_context(contextlib.redirect_stdout(printed))
            ec.run([allow_this_wifi] if alone else [allow_this_wifi, wireless_between_starts], no_rerun=no_rerun)
            left = ec.fresh_boot_asked
        return events, left, printed.getvalue()

    def test_a_rerun_on_the_same_boot_comes_after_the_asked_boot(self):
        events, left, _ = self._run("adb_lost")
        self.assertEqual(events, ["try 1", "repair adb_lost", "boot", "try 2", "next check"])
        self.assertIsNone(left)

    def test_an_emulator_that_ended_is_booted_once_for_both(self):
        events, left, printed = self._run("gone")
        self.assertEqual(events, ["try 1", "boot", "try 2", "next check"])
        self.assertIsNone(left)
        # Said once, as the try that ended with it, its crash report looked
        # for once; the boot names the ask with it (R14, N1; R15, n3).
        self.assertIn("LOST allow_this_wifi", printed)
        self.assertNotIn("GONE", printed)
        self.assertEqual(printed.count("no crash report found"), 1)
        self.assertIn("(the emulator ended before allow_this_wifi; and asked: the give-back did not hold:", printed)

    def test_an_ending_said_by_a_check_left_failed_is_not_said_again(self):
        # --no-retry: the check that ended with it is left failed, and the
        # next check's boot is for the same ending (R16, n1).
        events, left, printed = self._run("gone", no_rerun=True)
        self.assertEqual(events, ["try 1", "boot", "next check"])
        self.assertIsNone(left)
        self.assertIn("LOST allow_this_wifi", printed)
        self.assertNotIn("GONE", printed)
        self.assertEqual(printed.count("no crash report found"), 1)
        self.assertIn("(the emulator ended before wireless_between_starts; and asked: the give-back did not hold:",
                      printed)

    def test_a_second_ending_after_the_boot_is_said(self):
        # The boot after a LOST clears what it said: the next ending is a
        # new one (R16, n1).
        events, left, printed = self._run("gone, then after")
        self.assertEqual(events, ["try 1", "boot", "try 2", "boot", "next check"])
        self.assertIsNone(left)
        self.assertEqual(printed.count("LOST allow_this_wifi"), 1)
        self.assertEqual(printed.count("GONE        the emulator ended: no crash report found"), 1)
        self.assertEqual(printed.count("no crash report found"), 2)

    def test_an_emulator_that_ended_between_checks_is_said_gone(self):
        events, left, printed = self._run("after")
        self.assertEqual(events, ["try 1", "boot", "next check"])
        self.assertIsNone(left)
        self.assertIn("GONE        the emulator ended: no crash report found", printed)
        self.assertEqual(printed.count("no crash report found"), 1)
        self.assertIn("(the emulator ended before wireless_between_starts; and asked: the give-back did not hold:",
                      printed)

    def test_an_emulator_that_ended_before_a_rerun_is_said_gone(self):
        # The try before failed as a fault of the emulator's, not with it:
        # this ending is new and said (R15, n3).
        events, left, printed = self._run("after repair")
        self.assertEqual(events, ["try 1", "repair adb_lost", "boot", "try 2", "next check"])
        self.assertIsNone(left)
        self.assertIn("GONE        the emulator ended: no crash report found", printed)
        self.assertEqual(printed.count("no crash report found"), 1)
        self.assertIn("(the emulator ended before allow_this_wifi; and asked: the give-back did not hold:", printed)

    def test_an_emulator_that_ended_as_its_fault_was_read_is_said_by_the_repair_boot(self):
        # Gone only after the check's own look: its try an EMU, the
        # repair's boot the first to find it (R16, n2).
        events, left, printed = self._run("during the look")
        self.assertEqual(events, ["try 1", "repair adb_lost", "boot", "try 2", "next check"])
        self.assertIsNone(left)
        self.assertNotIn("LOST", printed)
        self.assertIn("GONE        the emulator ended: no crash report found", printed)
        self.assertEqual(printed.count("no crash report found"), 1)
        self.assertIn("(adb did not come back:", printed)

    def test_an_emulator_that_ended_after_the_last_check_is_said_at_the_end(self):
        # No boot comes after it (R17, n2).
        events, left, printed = self._run("after", alone=True)
        self.assertEqual(events, ["try 1"])
        self.assertEqual(left, "the give-back did not hold")
        self.assertEqual(printed.count("GONE        the emulator ended: no crash report found"), 1)

    def test_an_ending_whose_boot_failed_is_said_once(self):
        # The run ends at the failed boot: its end does not say again what
        # the LOST line said (R18, n2).
        events, _, printed = self._run("gone", boot_fails=True)
        self.assertEqual(events, ["try 1", "boot failed", "boot failed"])
        self.assertEqual(printed.count("no crash report found"), 1)
        self.assertNotIn("GONE", printed)
        self.assertIn("FAIL wireless_between_starts not run:", printed)

    def test_nothing_asked_no_boot(self):
        events, left, _ = self._run("adb_lost", first_try_asks=False)
        self.assertEqual(events, ["try 1", "repair adb_lost", "try 2", "next check"])
        self.assertIsNone(left)


class EndingsReport(unittest.TestCase):
    """The Mac's crash report named for an ending is the running boot's: a
    report of an earlier boot in the same run, written before this one's,
    is not it (1.14's review R17, L1)."""

    def setUp(self):
        self.folder = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.folder)
        reports = os.path.join(self.folder, "Library", "Logs", "DiagnosticReports")
        os.makedirs(reports)
        self.reports = reports
        real = os.path.expanduser
        patch = unittest.mock.patch.object(ec.os.path, "expanduser",
                                           lambda path: path.replace("~", self.folder, 1) if path.startswith("~")
                                           else real(path))
        patch.start()
        self.addCleanup(patch.stop)
        for name, value in (("avd_pids", set()), ("booted_at", 0.0), ("avd", "Pixel_16"), ("avd_watched", False)):
            keep = unittest.mock.patch.object(ec, name, value)
            keep.start()
            self.addCleanup(keep.stop)

    def _report(self, name, pid, when, thread="GenerateDumpAndDie HangDetector"):
        path = os.path.join(self.reports, f"qemu-system-aarch64-{name}.ips")
        with open(path, "w") as f:
            f.write('{"app_name":"qemu-system-aarch64"}\n')
            f.write('{"pid": %d, "faultingThread": 0, "threads": [{"frames": [{"symbol": "%s"}]}]}' % (pid, thread))
        os.utime(path, (when, when))
        return path

    def _noted(self, pids, at):
        found = subprocess.CompletedProcess([], 0, stdout="".join(f"{p}\n" for p in pids), stderr="")
        with unittest.mock.patch.object(ec.subprocess, "run", lambda *a, **k: found), \
                unittest.mock.patch.object(ec.time, "time", lambda: at):
            ec.note_avd()

    def test_a_boot_keeps_its_own_ids_and_time(self):
        self._noted([111, 112], 1000.0)
        self._noted([222], 2000.0)
        self.assertEqual(ec.avd_pids, {222})
        self.assertEqual(ec.booted_at, 2000.0)
        self.assertTrue(ec.avd_watched)

    def test_an_earlier_boots_report_is_not_this_endings(self):
        now = time.time()
        self._report("first", 111, now - 100)
        self._noted([111], now - 300)
        self._noted([222], now - 50)
        self.assertIsNone(ec.why_emulator_ended(wait=0))

    def test_an_earlier_boots_report_is_not_named_even_by_a_pid_it_shares(self):
        # A pid the Mac gave again: the time still tells the boots apart.
        now = time.time()
        self._report("first", 222, now - 100)
        self._noted([222], now - 50)
        self.assertIsNone(ec.why_emulator_ended(wait=0))

    def test_another_emulators_report_is_not_this_ones(self):
        # Two AVDs at once: the newest report, written since this boot, is
        # the other's (review round 10).
        now = time.time()
        self._noted([222], now - 50)
        self._report("other", 333, now - 5)
        self.assertIsNone(ec.why_emulator_ended(wait=0))

    def test_this_boots_report_is_found_past_anothers_newer_one(self):
        # The other AVD's report, newer, passed over, not the look's end
        # (R19, n2).
        now = time.time()
        self._noted([222], now - 50)
        own = self._report("own", 222, now - 10, thread="cleanupProcGLObjects")
        self._report("other", 333, now - 5)
        self.assertEqual(ec.why_emulator_ended(wait=0),
                         "its GPU renderer crashed freeing what a process that ended had drawn with (gfxstream)"
                         f" - {own}")

    def test_this_boots_report_is_named(self):
        now = time.time()
        self._report("first", 111, now - 100)
        self._noted([222], now - 50)
        path = self._report("second", 222, now - 5)
        said = ec.why_emulator_ended(wait=0)
        self.assertEqual(said, f"its hang detector ended it: a thread stopped answering - {path}")


class RulesPutBack(unittest.TestCase):
    """The rules' setting put back after the checks never stands in for the
    count: an emulator that ended, or any failure, said (1.14's review R17,
    L2)."""

    def _put(self, gone, fails=None):
        calls, printed = [], io.StringIO()

        def set_prefs(**values):
            calls.append(values)
            if fails:
                raise fails

        with unittest.mock.patch.object(ec, "emulator_gone", lambda: gone), \
                unittest.mock.patch.object(ec, "set_prefs", set_prefs), contextlib.redirect_stdout(printed):
            ec.put_rules_back()
        return calls, printed.getvalue()

    def test_an_emulator_that_ended_is_not_asked(self):
        calls, printed = self._put(gone=True)
        self.assertEqual(calls, [])
        self.assertIn("(the rules not put back: the emulator ended)", printed)

    def test_any_failure_is_said_not_raised(self):
        calls, printed = self._put(gone=False, fails=RuntimeError("adb: device 'emulator-5554' not found"))
        self.assertEqual(calls, [dict(rules_other_numbers=True)])
        self.assertIn("(the rules could not be put back: adb: device 'emulator-5554' not found)", printed)

    def test_the_run_puts_them_back_after_the_checks_before_the_count(self):
        # The two functions' syntax read: in set_up_and_run, the call at the
        # body's top level after the run, and only the results returned
        # after it; in check_here, nothing between that run and the summary
        # that could stand for the count - no return or raise, no call but
        # the history's; no set_prefs of either's own (R18, n1; R19, n1;
        # R20, n1).
        import ast
        import inspect
        put = ast.dump(ast.parse("put_rules_back()").body[0])

        def calls(node):
            return [n.func for n in ast.walk(node) if isinstance(n, ast.Call)]

        def at(body, name):
            return next(i for i, node in enumerate(body)
                        if any(isinstance(f, ast.Name) and f.id == name for f in calls(node)))

        def body_of(function):
            body = ast.parse(inspect.getsource(function)).body[0].body
            self.assertNotIn("set_prefs", {f.id for node in body for f in calls(node) if isinstance(f, ast.Name)})
            return body

        runs = body_of(ec.set_up_and_run)
        put_at = [i for i, node in enumerate(runs) if ast.dump(node) == put]
        self.assertEqual(len(put_at), 1)
        self.assertLess(at(runs, "run"), put_at[0])
        self.assertEqual([ast.dump(node) for node in runs[put_at[0] + 1:]],
                         [ast.dump(ast.parse("def f():\n    return results").body[0].body[0])])
        here = body_of(ec.check_here)
        ran, counted = at(here, "set_up_and_run"), at(here, "summary")
        self.assertLess(ran, counted)
        for node in here[ran + 1:counted]:
            self.assertFalse([n for n in ast.walk(node) if isinstance(n, (ast.Return, ast.Raise))], ast.dump(node)[:80])
            for f in calls(node):
                self.assertIsInstance(f, ast.Name, ast.dump(node)[:80])
                self.assertIn(f.id, {"remember"})

    def test_put_back(self):
        calls, printed = self._put(gone=False)
        self.assertEqual(calls, [dict(rules_other_numbers=True)])
        self.assertEqual(printed, "")


class StartWithoutWifiOffInFile(unittest.TestCase):
    """set_up's switch-off of Start without Wi-Fi in JemRec's own file, before
    it opens the app: a check that lost adb before its cleanup left it on, and
    the open's revive took adb away (the Android 12 AVD, 2026-12-16). Its
    shell commands go through su() as on the phone - quoted for `su 0 sh -c`
    - and run here through the Mac's sh, on a copy of the file."""
    PREFS = ("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n"
             '    <int name="own_port" value="62282" />\n'
             '    <boolean name="start_without_wifi" value="{}" />\n'
             '    <string name="off_mode">ALL_DEBUGGING_OFF</string>\n</map>\n')

    def _run(self, value, backup=None, writes=True, write=True):
        """The helper on a file holding [value] (none at all if None), and a
        backup holding [backup] if given; [writes] False drops every command
        but the reads, as a write that did not land."""
        folder = tempfile.mkdtemp()
        prefs, tmp = os.path.join(folder, "jemrec.xml"), os.path.join(folder, "staged.xml")
        for path, held in ((prefs, value), (prefs + ".bak", backup)):
            if held is not None:
                with open(path, "w") as f:
                    f.write(self.PREFS.format(held))
        inodes = {path: os.stat(path).st_ino for path in (prefs, prefs + ".bak") if os.path.exists(path)}
        stopped, wrote = [], []

        def sh(command):
            # adb shell: the exit status not seen, as on the phone.
            if not command.startswith("su 0 sh -c "):
                stopped.append(command)
                return ""
            inner = shlex.split(command)[4]
            if not inner.startswith("cat "):
                wrote.append(inner)
                if not writes:
                    return ""
            return subprocess.run(["sh", "-c", command[len("su 0 "):]], capture_output=True, text=True).stdout
        with unittest.mock.patch.object(ec, "sh", sh):
            got = ec.start_without_wifi_off_in_file(prefs, tmp)
        after = {}
        for path in (prefs, prefs + ".bak"):
            if os.path.exists(path):
                with open(path) as f:
                    after[os.path.basename(path)] = f.read()
        same = all(os.stat(path).st_ino == inode for path, inode in inodes.items())
        return got, after, same, stopped, wrote, os.path.exists(tmp)

    def test_on_is_switched_off_in_place_and_nothing_else_moves(self):
        got, after, same_file, stopped, _, left = self._run("true")
        self.assertTrue(got)
        self.assertEqual(after, {"jemrec.xml": self.PREFS.format("false")})
        # Written through cat: the app's own file, with its owner and label.
        self.assertTrue(same_file)
        self.assertFalse(left)
        self.assertEqual(stopped, [f"am force-stop {ec.PKG}"])

    def test_off_already_writes_nothing(self):
        got, after, _, stopped, wrote, _ = self._run("false")
        self.assertFalse(got)
        self.assertEqual(after, {"jemrec.xml": self.PREFS.format("false")})
        self.assertEqual(wrote, [])
        # Stopped all the same: set_up opens it next.
        self.assertEqual(stopped, [f"am force-stop {ec.PKG}"])

    def test_no_file_yet_writes_nothing(self):
        got, after, _, _, wrote, _ = self._run(None)
        self.assertFalse(got)
        self.assertEqual((after, wrote), ({}, []))

    def test_a_backup_android_would_read_instead_is_switched_off_too(self):
        got, after, same_file, _, _, left = self._run("false", backup="true")
        self.assertTrue(got)
        self.assertEqual(after, {"jemrec.xml": self.PREFS.format("false"),
                                 "jemrec.xml.bak": self.PREFS.format("false")})
        self.assertTrue(same_file)
        self.assertFalse(left)

    def test_a_write_that_did_not_land_is_said(self):
        with self.assertRaises(RuntimeError):
            self._run("true", writes=False)

    def test_set_up_does_it_after_the_install_and_closes_a_port_left_open_before_the_open(self):
        # The open's revive: with the switch on it opens the port mid-broadcast;
        # with it off and a port left open, it closes that itself.
        source = inspect.getsource(ec.set_up)
        at = [source.index(step) for step in ('adb("install"', "start_without_wifi_off_in_file()",
                                              "close_left_open()", "am start -W")]
        self.assertEqual(at, sorted(at))
        self.assertEqual(source.count("close_left_open()"), 1)


class StopForGood(unittest.TestCase):
    """JemRec stopped until no process of it comes: a job Android had in
    hand starts it again 17 to 150 ms after a stop (the full run of
    2026-12-19). On a clock of its own."""

    def _run(self, back_after, adb_from=0.0):
        """The stops made, and how long after the last it returned. A process
        comes [back_after](n) s after stop n, None: never. Until [adb_from]
        adb gives nothing back, whatever is asked."""
        now, stops = [0.0], []

        def sh(command):
            if command == f"am force-stop {ec.PKG}":
                stops.append(now[0])
                return ""
            self.assertEqual(command, f"pidof {ec.PKG}; echo asked")
            if now[0] < adb_from:
                return ""
            after = back_after(len(stops) - 1)
            return ("4711\n" if after is not None and now[0] >= stops[-1] + after else "") + "asked\n"

        def sleep(seconds):
            now[0] += seconds
        with unittest.mock.patch.object(ec, "sh", sh), \
                unittest.mock.patch.object(ec.time, "monotonic", lambda: now[0]), \
                unittest.mock.patch.object(ec.time, "sleep", sleep):
            ec.stop_for_good()
        return len(stops), now[0] - stops[-1]

    def test_one_stop_is_enough_where_nothing_comes(self):
        stops, quiet = self._run(lambda n: None)
        self.assertEqual(stops, 1)
        self.assertGreaterEqual(quiet, ec.STAYS_STOPPED_S)

    def test_a_process_a_job_brought_is_stopped_too(self):
        stops, quiet = self._run(lambda n: 0.1 if n == 0 else None)
        self.assertEqual(stops, 2)
        self.assertGreaterEqual(quiet, ec.STAYS_STOPPED_S)

    def test_one_that_comes_after_every_stop_is_said(self):
        with self.assertRaises(TimeoutError):
            self._run(lambda n: 0.1)

    def test_an_adb_that_does_not_answer_is_not_a_stopped_app(self):
        with self.assertRaises(TimeoutError):
            self._run(lambda n: None, adb_from=60.0)
        # Back after 5 s: stopped again, and watched from there.
        stops, quiet = self._run(lambda n: None, adb_from=5.0)
        self.assertGreater(stops, 1)
        self.assertGreaterEqual(quiet, ec.STAYS_STOPPED_S)

    def test_wifi_back_reads_the_log_from_after_the_stop(self):
        source = inspect.getsource(ec.wifi_back)
        at = [source.index(step) for step in ("    stop_for_good()", "log_before = revive_log()", "wifi_on(False)",
                                              "log_off = revive_log()", "wifi_on(True)", "in revive_since(log_off)")]
        self.assertEqual(at, sorted(at))

    def test_folder_of_many_forgets_the_lengths_with_no_jemrec_left(self):
        source = inspect.getsource(ec.folder_of_many)
        at = [source.index(step) for step in ("do cp ", "stop_for_good()", "jemrec_lengths.xml.bak", 'opened("first")',
                                              'opened("second")', "touch -t", 'opened("one written")')]
        self.assertEqual(at, sorted(at))
        self.assertLess(source.index('opened("second")'), source.rindex("stop_for_good()"))
        self.assertLess(source.rindex("stop_for_good()"), source.index("touch -t"))


class DiskFill(unittest.TestCase):
    """early_end's full disk: an app's or the shell's room, the reserve left
    to system_server (the 1.13.5 full run, 2026-12-02)."""

    def test_the_room_is_the_unprivileged_blocks_times_their_size(self):
        # The Android 16 AVD's /data, 2026-12-02: 2080085 blocks free to the
        # shell of 2116949 free in all.
        self.assertEqual(ec.room_to_fill_k("2080085 4096\n"), 8320340)

    def test_the_fill_is_sized_by_stat_not_roots_df(self):
        said = []
        real = ec.su
        ec.su = lambda command: said.append(command) or ("2080085 4096" if command.startswith("stat") else "")
        try:
            ec.fill_data("/data/local/tmp/jemrec-fill")
        finally:
            ec.su = real
        self.assertEqual(said, ["stat -f -c '%a %S' /data", "fallocate -l 8320340k /data/local/tmp/jemrec-fill"])

    def _look(self, room, done=False):
        """One look of full_until, su faked: [room] as stat -f says it, the
        fill 8320340k as the first fill left it."""
        said = []
        real = ec.su

        def su(command):
            said.append(command)
            if command.startswith("stat -f"):
                return room
            return "8520028160\n" if command.startswith("stat -c") else ""
        ec.su = su
        try:
            got = ec.full_until("/data/local/tmp/jemrec-fill", lambda: done)()
        finally:
            ec.su = real
        return got, said

    def test_room_given_back_is_filled_again(self):
        # The 14 AVD, 2026-12-04: installd cleared caches a second after the
        # fill, and the recorder wrote on into them.
        got, said = self._look("100 4096\n")
        self.assertFalse(got)
        self.assertEqual(said, ["stat -f -c '%a %S' /data", "stat -c %s /data/local/tmp/jemrec-fill",
                                "fallocate -l 8320740k /data/local/tmp/jemrec-fill"])

    def test_a_full_disk_is_left_as_it_is(self):
        got, said = self._look("0 4096\n")
        self.assertFalse(got)
        self.assertEqual(said, ["stat -f -c '%a %S' /data"])

    def test_once_done_nothing_is_filled(self):
        got, said = self._look("100 4096\n", done=True)
        self.assertTrue(got)
        self.assertEqual(said, [])


class CallsTold(unittest.TestCase):
    """A saved call told by its notice, or kept off for a newer call's (1.14,
    AfterCall.show): stopped_early's redial pass counted posts alone, and
    failed on every AVD in the full run of 2026-12-04."""

    def test_a_call_kept_off_for_a_newer_ones_notice_is_told(self):
        real = ec.log
        ec.log = lambda: (
            "12-04 04:39:01.645  4426  4457 I JemRec  : aftercall: posted for 20261204_043854 (UNKNOWN)\n"
            "12-04 04:39:04.494  4426  4446 I JemRec  : aftercall: 20261204_043832 is an earlier call's; "
            "the last call's notice kept\n"
            "12-04 04:39:05.000  4426  4446 I JemRec  : aftercall: 20261204_043700 has a problem; "
            "a newer call's warning kept\n"
            "12-04 04:39:06.000  4426  4446 I JemRec  : aftercall: delete 20261204_043700 -> Deleted\n")
        try:
            self.assertEqual(ec.calls_told(), 3)
        finally:
            ec.log = real


class RadioInService(unittest.TestCase):
    """set_up's wait for the radio: the 15 AVD booted once with it out of
    service for the whole boot (2026-12-02)."""

    def test_in_service_as_the_12_and_15_avds_print_it(self):
        self.assertTrue(ec.voice_in_service(
            "    mServiceState={mVoiceRegState=0(IN_SERVICE), mDataRegState=1(OUT_OF_SERVICE), mChannelNumber=-1"))

    def test_out_of_service_or_nothing_read_is_not(self):
        self.assertFalse(ec.voice_in_service(
            "    mServiceState={mVoiceRegState=1(OUT_OF_SERVICE), mDataRegState=1(OUT_OF_SERVICE)"))
        self.assertFalse(ec.voice_in_service(""))


class SaveLineLost(unittest.TestCase):
    REC = "jemrec_rec_1795994239385_out.dat"
    WROTE = f"11-30 01:17:30.370 22167 22203 I JemRec  : save: wrote 528 packets, 10.6s from {REC}"

    def lines(self):
        return fixture("save-line-lost-16.txt")

    def with_wrote(self, line):
        lines = self.lines()
        at = next(i for i, entry in enumerate(lines) if "monitor: saved" in entry)
        return lines[:at] + [line] + lines[at:]

    def test_the_line_lost_on_2026_11_30(self):
        self.assertEqual(ec.save_line_lost(self.lines()), self.REC)

    def test_a_save_said_in_full_is_no_loss(self):
        self.assertIsNone(ec.save_line_lost(self.with_wrote(self.WROTE)))
        self.assertIsNone(ec.save_line_lost(self.with_wrote(self.WROTE + ", 0.72s not delivered by the capture")))
        self.assertIsNone(ec.save_line_lost(self.with_wrote(
            f"11-30 01:17:30.370 22167 22203 I JemRec  : save: {self.REC} was cut short while publishing; 1 file(s) finished")))

    def test_another_recordings_line_does_not_stand_for_it(self):
        other = self.WROTE.replace("1795994239385", "1795994239999")
        self.assertEqual(ec.save_line_lost(self.with_wrote(other)), self.REC)

    def test_a_save_begun_before_the_window_is_not_one_lost(self):
        # Its fetch and its packet count before the try began: only the
        # collector's line after them is in the window.
        lines = [entry for entry in self.lines() if "session: fetching" not in entry and " packets, the first" not in entry]
        self.assertIsNone(ec.save_line_lost(lines))

    def test_a_part_and_the_reconcile_say_it_too(self):
        for said in (f"part: saved {self.REC}, a part of its call", f"reconcile: saved {self.REC}"):
            lines = [entry.replace(f"monitor: saved {self.REC}", said) for entry in self.lines()]
            self.assertEqual(ec.save_line_lost(lines), self.REC, said)

    def test_named_only_for_a_check_that_waited_for_a_save(self):
        class Keeper:
            def since(self):
                return {"radio": [], "logcat": fixture("save-line-lost-16.txt")}
        saved = ec.KEEPER, ec.sh
        ec.KEEPER, ec.sh = Keeper(), lambda command: ""  # no time read: no audio server crash named
        try:
            fault = ec._emulator_fault(AssertionError(
                "Battery Restricted: the recording to be saved - the recorder's last wakes: []"))
            self.assertEqual(fault[0], "save_line_lost")
            self.assertIn(self.REC, fault[1])
            self.assertIsNone(ec._emulator_fault(AssertionError("home to say the battery use is Restricted")))
        finally:
            ec.KEEPER, ec.sh = saved

    def test_nothing_saved_asks_for_both_lines(self):
        import re
        self.assertTrue(re.search(ec.SAVE_SAID, "\n".join(self.lines())))  # the collector's alone
        self.assertTrue(re.search(ec.SAVE_SAID, self.WROTE))  # the saver's alone
        self.assertFalse(re.search(ec.SAVE_SAID, "\n".join(entry for entry in self.lines() if "monitor: saved" not in entry)))


class DataCallRefused(unittest.TestCase):
    """The 12 image's radio refusing mobile data after the framework's third
    restart in a boot (run 20261216-221728): its RIL lines, as kept."""
    SET_UP = ("12-16 20:29:53.962 22804 22923 D RILJ    : [0181]< SETUP_DATA_CALL DataCallResponse: "
              "{ cause=0 retry=-1 cid=3 linkStatus=0 protocolType=0 ifname=eth0 addresses=[10.0.2.15/8]")
    ASKED = ("12-16 20:31:26.639 27483 27811 D RILJ    : [0183]> SETUP_DATA_CALL,accessNetworkType=UTRAN,"
             "isRoaming=false,allowRoaming=true")
    REFUSED = "12-16 20:31:26.640 27483 27605 D RILJ    : [0183]< SETUP_DATA_CALL error 2 [PHONE0]"
    AGAIN = "12-16 20:31:26.882 27483 27605 D RILJ    : [0189]< SETUP_DATA_CALL error 2 [PHONE0]"
    DOOR = "adb to the emulator, by either way"

    def test_a_refusal_last_is_named_at_its_time(self):
        self.assertEqual(ec.data_call_refused([self.SET_UP, self.ASKED, self.REFUSED, self.AGAIN]),
                         "12-16 20:31:26.882")

    def test_a_setup_after_it_or_none_at_all_is_no_fault(self):
        later = self.SET_UP.replace("20:29:53.962", "20:31:30.000").replace("[0181]", "[0190]")
        self.assertIsNone(ec.data_call_refused([self.REFUSED, later]))
        self.assertIsNone(ec.data_call_refused([self.SET_UP]))
        self.assertIsNone(ec.data_call_refused([]))
        # Its request alone is no answer.
        self.assertIsNone(ec.data_call_refused([self.ASKED]))

    def test_the_keeper_keeps_the_last_answer_across_tries(self):
        keeper = ec.LogKeeper.__new__(ec.LogKeeper)
        keeper.window, keeper.lock, keeper.data_answer = {"radio": [], "logcat": []}, threading.Lock(), None
        for line in (self.SET_UP, self.REFUSED, self.ASKED):
            keeper._take("radio", line)
        keeper.begin()
        keeper._take("logcat", "12-16 20:31:27.000  1  1 I JemRec  : < SETUP_DATA_CALL said in logcat")
        # Another tag's line with the words in it: not the RIL's answer.
        keeper._take("radio", "12-16 20:31:27.100  1  1 D DCT     : onDataSetupComplete < SETUP_DATA_CALL ok")
        self.assertEqual(keeper.since()["radio"], ["12-16 20:31:27.100  1  1 D DCT     : onDataSetupComplete < SETUP_DATA_CALL ok"])
        self.assertEqual(keeper.data_answer, self.REFUSED)

    def fault(self, error, answer, adb_answers=lambda: True):
        """_emulator_fault for [error], the keeper's last answer [answer] and
        an empty window, adb gone for any read of the phone."""
        class Keeper:
            data_answer = answer

            def since(self):
                return {"radio": [], "logcat": []}

        def gone(command):
            raise TimeoutError(self.DOOR)
        with unittest.mock.patch.object(ec, "KEEPER", Keeper()), unittest.mock.patch.object(ec, "sh", gone), \
                unittest.mock.patch.object(ec, "AUDIOSERVER_NAMED", False), \
                unittest.mock.patch.object(ec, "adb_answers", adb_answers), \
                unittest.mock.patch.object(ec.time, "sleep", lambda seconds: None):
            return ec._emulator_fault(error)

    def test_named_from_the_keepers_last_answer_with_adb_gone(self):
        # start_without_wifi: the door went with the mobile data, and adb with it.
        fault = self.fault(TimeoutError(self.DOOR), self.REFUSED)
        self.assertEqual(fault[0], "data_call_refused")
        self.assertIn("20:31:26.640", fault[1])
        self.assertEqual(self.fault(AssertionError("the kick to fail off Wi-Fi"), self.REFUSED)[0],
                         "data_call_refused")
        # And from an error a check raised its own from.
        try:
            try:
                raise TimeoutError(self.DOOR)
            except TimeoutError as e:
                raise AssertionError("port 62282 opened on Wi-Fi") from e
        except AssertionError as e:
            self.assertEqual(self.fault(e, self.REFUSED)[0], "data_call_refused")

    def door_wait(self, reached):
        """The error of a wait on the door whose time is up, [reached] saying
        whether any way to the emulator answers then."""
        with unittest.mock.patch.object(ec, "reach", lambda: reached):
            with self.assertRaises(TimeoutError) as raised:
                ec.wait_on_door(lambda: None, 0, "adbd on JemRec's own number")
        return raised.exception

    def test_a_wait_on_the_door_with_no_way_left_is_named(self):
        # start_without_wifi, the Android 12 AVD, 2026-12-28: adbd was asked
        # onto JemRec's number, and the wait's own words were all it said.
        error = self.door_wait(reached=False)
        self.assertIn("adbd on JemRec's own number", str(error))
        self.assertEqual(self.fault(error, self.REFUSED)[0], "data_call_refused")
        # Mobile data up: the door's loss is someone else's.
        self.assertIsNone(self.fault(error, self.SET_UP))

    def test_a_wait_on_the_door_with_a_way_left_is_the_apps_failure(self):
        # adbd never moved, or is on another number that is followed: whatever
        # the radio said.
        error = self.door_wait(reached=True)
        self.assertEqual(str(error), "adbd on JemRec's own number")
        self.assertIsNone(self.fault(error, self.REFUSED))

    def test_a_wait_on_the_door_gives_what_it_waited_for(self):
        self.assertEqual(ec.wait_on_door(lambda: "62282", 1, "adbd on JemRec's own number"), "62282")

    def test_each_check_that_moves_adbd_waits_on_the_door(self):
        import inspect
        moves = [check for check in ec.CHECKS if "    follow_port(" in inspect.getsource(check)]
        self.assertGreaterEqual(len(moves), 3)
        for check in moves:
            with self.subTest(check.__name__):
                after = inspect.getsource(check).split("    follow_port(", 1)[1]
                self.assertIn("wait_on_door(", after)

    def test_a_hang_with_data_refused_is_not_adb_lost(self):
        asked = []
        hung = subprocess.TimeoutExpired(["adb", "-s", "127.0.0.1:50001", "shell", "dumpsys"], 120)
        self.assertEqual(self.fault(hung, self.REFUSED, lambda: asked.append(1))[0], "data_call_refused")
        self.assertEqual(asked, [])

    def test_a_hang_on_the_emulators_own_transport_is_not_its(self):
        # The door goes with the mobile data; the emulator's own transport does not.
        hung = subprocess.TimeoutExpired(["adb", "-s", "emulator-5554", "shell", "dumpsys"], 120)
        self.assertIsNone(self.fault(hung, self.REFUSED))

    def test_a_failure_lost_data_does_not_explain_is_not_named(self):
        # A framework_restart check's cleanup restarts the framework after a
        # failure of its own, and its setup is refused just the same.
        self.assertIsNone(self.fault(AssertionError("the recorder ended with the framework"), self.REFUSED))
        # Data set up again since: the door's loss is someone else's.
        self.assertIsNone(self.fault(TimeoutError(self.DOOR), self.SET_UP))
        self.assertIsNone(self.fault(TimeoutError(self.DOOR), None))

    def test_the_repair_is_a_boot_checked_by_the_data_connected(self):
        booted, reads = [], iter(["    mDataConnectionState=0", "    mDataConnectionState=2"])
        with unittest.mock.patch.object(ec, "boot_afresh", booted.append), \
                unittest.mock.patch.object(ec, "adb", lambda *args, **kwargs: next(reads)), \
                unittest.mock.patch.object(ec.time, "sleep", lambda seconds: None), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertFalse(ec.repair("data_call_refused"))
        self.assertEqual(len(booted), 1)
        with unittest.mock.patch.object(ec, "boot_afresh", booted.append), \
                unittest.mock.patch.object(ec, "adb", lambda *args, **kwargs: "    mDataConnectionState=0"), \
                unittest.mock.patch.object(ec, "wait_for", unittest.mock.Mock(side_effect=TimeoutError())):
            with self.assertRaises(ec.BootFailed):
                ec.repair("data_call_refused")

    def test_a_hung_read_after_the_boot_is_short_and_not_connected(self):
        # One read hung, the next connected: the wait goes on to it, with no
        # second boot; each read held to 10 s, as a hang of adb's full minute
        # was the whole wait.
        booted, timeouts = [], []
        reads = iter([subprocess.TimeoutExpired(["adb", "-s", "emulator-5554", "shell", "dumpsys"], 10),
                      "    mDataConnectionState=2"])

        def adb(*args, timeout=None, **kwargs):
            timeouts.append(timeout)
            read = next(reads)
            if isinstance(read, Exception):
                raise read
            return read
        with unittest.mock.patch.object(ec, "boot_afresh", booted.append), unittest.mock.patch.object(ec, "adb", adb), \
                unittest.mock.patch.object(ec.time, "sleep", lambda seconds: None), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertFalse(ec.repair("data_call_refused"))
        self.assertEqual((len(booted), timeouts), (1, [10, 10]))

    def test_connected_as_the_registry_prints_it(self):
        self.assertTrue(ec.data_connected("  mDataConnectionState=2"))
        self.assertFalse(ec.data_connected("  mDataConnectionState=0"))
        self.assertFalse(ec.data_connected("  mDataConnectionState=20"))
        self.assertFalse(ec.data_connected(""))


class RepairThatFails(unittest.TestCase):
    """A repair whose own read of the phone hangs, or whose wait's time is
    up, ended the run in a traceback: _tries calls repair from its handler,
    and run() catches BootFailed alone."""

    def test_a_repair_that_fails_is_a_boot(self):
        booted = []

        def hangs(command):
            raise subprocess.TimeoutExpired(["adb", "-s", "emulator-5554", "shell", command], 30)
        with unittest.mock.patch.object(ec, "boot_afresh", booted.append), unittest.mock.patch.object(ec, "sh", hangs):
            self.assertFalse(ec.repair("audioserver_patchtrack"))
        self.assertEqual(len(booted), 1)
        self.assertIn("audioserver_patchtrack: its repair failed", booted[0])

    def test_a_boot_that_fails_still_ends_the_run(self):
        def fails(why):
            raise ec.BootFailed("emulator-5554 could not be booted afresh and set up")
        with unittest.mock.patch.object(ec, "boot_afresh", fails), \
                unittest.mock.patch.object(ec, "sh", lambda command: ""), \
                unittest.mock.patch.object(ec, "wait_for", unittest.mock.Mock(side_effect=TimeoutError())):
            with self.assertRaises(ec.BootFailed):
                ec.repair("audioserver_patchtrack")

    def test_an_assert_on_what_a_repair_read_is_a_boot(self):
        # fresh_audio_server's assert, the server gone again since the wait.
        booted = []
        with unittest.mock.patch.object(ec, "boot_afresh", booted.append), \
                unittest.mock.patch.object(ec, "_repair",
                                           unittest.mock.Mock(side_effect=AssertionError("no audio server to start afresh"))):
            self.assertFalse(ec.repair("audioserver_patchtrack"))
        self.assertEqual(len(booted), 1)

    def test_a_mistake_in_a_repair_is_raised_not_a_boot(self):
        with unittest.mock.patch.object(ec, "boot_afresh", unittest.mock.Mock()) as boot, \
                unittest.mock.patch.object(ec, "_repair", unittest.mock.Mock(side_effect=AttributeError("no such"))):
            with self.assertRaises(AttributeError):
                ec.repair("audioserver_patchtrack")
        boot.assert_not_called()

    def test_an_unknown_fault_is_a_mistake_not_a_boot(self):
        with unittest.mock.patch.object(ec, "boot_afresh", unittest.mock.Mock()) as boot:
            with self.assertRaises(ValueError):
                ec.repair("no_such_fault")
        boot.assert_not_called()


class Rejoin(unittest.TestCase):
    """The keeper's stream joined again from the last line's time: the 17
    AVD's self-test lines, 2026-11-30, its report written twice in one
    millisecond."""
    LAST = "11-30 02:49:35.919"
    BEFORE = "11-30 02:49:35.873  2970  4841 I scrcpy  : session: live capture refused: a call is being recorded or is up\n"
    REPORT = f"{LAST}  3175  3235 I JemRec  : report written to /storage/emulated/0/Android/data/com.jemcik.jemrec/files/diagnostics.txt\n"
    BLOCK = f"{LAST}  3175  3235 I JemRec  : diag[selftest] >>>\n"
    AFTER = f"{LAST}   640   660 I ActivityManager: Broadcast completed: result=0\n"

    def test_two_lines_alike_are_both_kept_with_no_rejoin(self):
        replay = ec.Replay([], None)
        self.assertFalse(replay.again(self.REPORT))
        self.assertFalse(replay.again(self.REPORT))

    def test_what_it_prints_again_is_dropped_once_each(self):
        replay = ec.Replay([self.BEFORE, self.REPORT, self.BLOCK, self.REPORT], self.LAST)
        self.assertEqual([replay.again(e) for e in (self.REPORT, self.BLOCK, self.REPORT, self.AFTER, self.REPORT)],
                         [True, True, True, False, False])

    def test_a_line_the_stream_never_had_is_kept_amid_the_replay(self):
        replay = ec.Replay([self.REPORT, self.BLOCK], self.LAST)
        self.assertFalse(replay.again(self.AFTER))
        self.assertTrue(replay.again(self.REPORT))
        self.assertTrue(replay.again(self.BLOCK))

    def test_only_the_lines_from_its_time_on_are_waited_for(self):
        replay = ec.Replay([self.BEFORE, self.REPORT], self.LAST)
        self.assertFalse(replay.again(self.BEFORE))


FAKE_ADB = """#!{python}
# adb as the keeper meets it: get-state answers with FAKE_STATE for the
# emulator's own transport; a first logcat prints one line and then nothing,
# never ending - as a stream begun on a door adb had dropped (2026-11-30); one
# joined again from a time prints that line again, and a new one.
import os, sys, time
args = sys.argv[1:]
with open(os.environ["FAKE_ADB_CALLS"], "a") as calls:
    calls.write(" ".join(args) + "\\n")
if "get-state" in args:
    print(os.environ["FAKE_STATE"] if args[1] == "emulator-5554" else "device")
elif "logcat" in args:
    print({first!r}, flush=True)
    if "-T" in args:
        print({second!r}, flush=True)
    time.sleep(600)
"""


class KeeperSilence(unittest.TestCase):
    """The keeper's streams when adb leaves one hanging (LogKeeper.SILENT_S)."""
    FIRST = "11-30 08:08:38.100  4834  4849 I JemRec  : diag[pref] own_port = 61704"
    SECOND = "11-30 08:08:41.200  4834  4849 I JemRec  : diag[sessionproof] >>>"

    def setUp(self):
        self.folder = tempfile.mkdtemp()
        self.calls = os.path.join(self.folder, "calls.txt")
        bin_dir = os.path.join(self.folder, "bin")
        os.mkdir(bin_dir)
        with open(os.path.join(bin_dir, "adb"), "w") as f:
            f.write(FAKE_ADB.format(python=sys.executable, first=self.FIRST, second=self.SECOND))
        os.chmod(os.path.join(bin_dir, "adb"), 0o755)
        self.saved = (os.environ.copy(), ec.serial, ec.home_serial, ec.LogKeeper.SILENT_S)
        os.environ["PATH"] = bin_dir + os.pathsep + os.environ["PATH"]
        os.environ["FAKE_ADB_CALLS"] = self.calls
        ec.home_serial = "emulator-5554"
        ec.LogKeeper.SILENT_S = 0.6

    def tearDown(self):
        environ, ec.serial, ec.home_serial, ec.LogKeeper.SILENT_S = self.saved
        os.environ.clear()
        os.environ.update(environ)
        shutil.rmtree(self.folder, ignore_errors=True)

    def keep(self, until):
        """A keeper run until [until] holds of its logcat file, or 10 s; then
        stopped. Its file's lines, and what stop() said."""
        keeper = ec.LogKeeper(self.folder, "t")
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            if os.path.exists(keeper.paths["logcat"]):
                with open(keeper.paths["logcat"]) as f:
                    if until(f.read()):
                        break
            time.sleep(0.1)
        said = io.StringIO()
        with contextlib.redirect_stdout(said):
            keeper.stop()
        with gzip.open(keeper.paths["logcat"] + ".gz", "rt") as f:
            return f.read().splitlines(), said.getvalue()

    def logcats(self):
        with open(self.calls) as f:
            return [line.split() for line in f if " logcat " in line]

    def test_a_stream_adb_left_hanging_is_joined_again_from_its_last_line(self):
        os.environ["FAKE_STATE"] = "device"
        ec.serial = "emulator-5554"
        lines, said = self.keep(lambda text: self.SECOND in text)
        self.assertEqual(lines, [self.FIRST, self.SECOND])
        again = [call for call in self.logcats() if "-T" in call and "main,system,crash,events" in call]
        self.assertTrue(again, self.logcats())
        self.assertEqual(" ".join(again[0][again[0].index("-T") + 1:][:2]), self.FIRST[:18])
        self.assertIn("the kept logcat went silent", said)

    def test_a_stream_goes_to_the_emulators_own_transport_when_it_answers(self):
        os.environ["FAKE_STATE"] = "device"
        ec.serial = "127.0.0.1:54155"
        self.keep(lambda text: self.FIRST in text)
        self.assertEqual({call[1] for call in self.logcats()}, {"emulator-5554"})

    def test_and_to_the_door_a_check_follows_when_it_does_not(self):
        os.environ["FAKE_STATE"] = "offline"
        ec.serial = "127.0.0.1:54155"
        self.keep(lambda text: self.FIRST in text)
        self.assertEqual({call[1] for call in self.logcats()}, {"127.0.0.1:54155"})


class AdbHung(unittest.TestCase):
    def test_an_adb_command_that_hung(self):
        self.assertTrue(ec.adb_hung(subprocess.TimeoutExpired(["adb", "-s", "emulator-5556", "logcat", "-d"], 120)))

    def test_an_adb_hang_a_check_raised_its_own_error_from(self):
        try:
            try:
                raise subprocess.TimeoutExpired(["adb", "-s", "127.0.0.1:58788", "shell", "getprop"], 60)
            except subprocess.TimeoutExpired as hung:
                raise RuntimeError("the call log entry") from hung
        except RuntimeError as e:
            self.assertTrue(ec.adb_hung(e))

    def test_anything_else(self):
        self.assertFalse(ec.adb_hung(subprocess.TimeoutExpired(["./gradlew"], 120)))
        self.assertFalse(ec.adb_hung(RuntimeError("adb shell: device offline")))
        self.assertFalse(ec.adb_hung(TimeoutError("the daemon to start")))


def tries(*statuses):
    return [dict(status=s, fault="radio_race" if s == "EMU" else None, seconds=12.4, message="a\tb\nmore") for s in statuses]


class History(unittest.TestCase):
    def test_a_row(self):
        row = ec.history_row("2026-11-29 18:00", "46acb30", "37", "rules", tries("EMU", "PASS"), "changed").split("\t")
        self.assertEqual(row, ["2026-11-29 18:00", "46acb30", "37", "rules", "EMU", "PASS", "12", "radio_race",
                               "a b", "changed", "-"])

    def test_a_pass(self):
        row = ec.history_row("2026-11-29 18:00", "46acb30", "37", "rules", tries("PASS"), "full").split("\t")
        self.assertEqual(row[4:], ["PASS", "-", "12", "-", "a b", "full", "-"])

    def test_a_check_that_left_a_call_up_is_a_failure_in_its_row(self):
        results = ec.with_left_up([("opus_valid", tries("PASS")), ("caller_id", tries("PASS")),
                                   ("rules", tries("EMU", "PASS")), ("dial", tries("FAIL"))],
                                  {"opus_valid", "rules", "dial"})
        row = ec.history_row("2026-12-02 12:00", "8aed19e", "33", "opus_valid", results[0][1], "full").split("\t")
        self.assertEqual(row[4:], ["FAIL", "-", "12", "left_up", "a call left up after it, ended before the next check",
                                   "full", "-"])
        rerun = ec.history_row("2026-12-02 12:00", "8aed19e", "33", "rules", results[2][1], "full").split("\t")
        self.assertEqual(rerun[4:6] + rerun[7:8] + rerun[10:], ["EMU", "FAIL", "radio_race", "left_up"],
                         "passed on its rerun, then left one up: said in its row")
        self.assertEqual([t["status"] for t in results[1][1]], ["PASS"], "only the checks that left one up")
        self.assertEqual([t["status"] for t in results[2][1]], ["EMU", "FAIL"], "its last try, not one added")
        self.assertEqual(results[3][1][-1]["message"], "a\tb\nmore", "a failed try keeps its own reason")

    def test_the_summary_counts_it_once(self):
        results = ec.with_left_up([("opus_valid", tries("PASS")), ("caller_id", tries("PASS"))], {"opus_valid"})
        kept = list(ec.LEFT_UP)
        ec.LEFT_UP[:] = ["opus_valid"]
        try:
            with contextlib.redirect_stdout(io.StringIO()) as out:
                self.assertTrue(ec.summary("33", results, set(), []))
        finally:
            ec.LEFT_UP[:] = kept
        self.assertIn("API 33: 1 of 2 passed; failed: opus_valid\n", out.getvalue())

    def full_runs(self, stamp, tier=None, count=74):
        rows = []
        for sdk in ec.SDKS:
            for i in range(count):
                row = [stamp, "fec1179+changes", sdk, f"c{i}", "PASS", "-"]
                rows.append(row + ["10", "-", "-", tier] if tier else row)
        return rows

    def test_no_full_run_due_after_one(self):
        now = datetime.datetime(2026, 11, 30, 12, 0)
        self.assertIsNone(ec.full_run_due(self.full_runs("2026-11-29 18:00", "full"), now, since=lambda sha: 1))

    def test_old_rows_count_by_their_size(self):
        now = datetime.datetime(2026, 11, 30, 12, 0)
        self.assertIsNone(ec.full_run_due(self.full_runs("2026-11-29 18:00"), now, since=lambda sha: 0))
        self.assertIn("no full run", ec.full_run_due(self.full_runs("2026-11-29 18:00", count=20), now,
                                                     since=lambda sha: 0))

    def test_due_after_a_week(self):
        now = datetime.datetime(2026, 12, 7, 12, 0)
        self.assertIn("8 days", ec.full_run_due(self.full_runs("2026-11-29 08:00", "full"), now, since=lambda sha: 0))

    def test_due_after_five_releases(self):
        now = datetime.datetime(2026, 11, 30, 12, 0)
        self.assertIn("5 releases", ec.full_run_due(self.full_runs("2026-11-29 18:00", "full"), now,
                                                    since=lambda sha: 5))

    def test_the_first_full_run_on_six_is_due_at_once(self):
        now = datetime.datetime(2026, 11, 30, 12, 0)
        rows = [r for r in self.full_runs("2026-11-29 18:00", "full") if r[2] not in ("34", "35")]
        self.assertEqual(ec.full_run_due(rows, now, since=lambda sha: 0), "no full run on record for API 34, 35")

    def test_a_changed_run_is_not_a_full_one(self):
        now = datetime.datetime(2026, 11, 30, 12, 0)
        self.assertIn("no full run", ec.full_run_due(self.full_runs("2026-11-29 18:00", "changed"), now,
                                                     since=lambda sha: 0))


class RetryJob(unittest.TestCase):
    """keepalive_retry_job on each Android version's job line, as the AVDs
    print them (2026-11-30): on 14 and 15 it found none, and wifi_back
    failed there."""

    LINES = {
        "13": "JOB #u0a254/243: c36e40a com.jemcik.jemrec/androidx.work.impl.background.systemjob.SystemJobService",
        "14": "JOB androidx.work.systemjobscheduler:u0a194/87: 4a82b86 @androidx.work.systemjobscheduler"
              "@com.jemcik.jemrec/androidx.work.impl.background.systemjob.SystemJobService",
        "16": "JOB androidx.work.systemjobscheduler:u0a299/432: abcc588 #RecorderKeepAlive#@androidx.work"
              ".systemjobscheduler@com.jemcik.jemrec/androidx.work.impl.background.systemjob.SystemJobService",
    }

    def dump(self, line, latency="+29s998ms"):
        return ("  Registered 2 jobs:\n"
                f"    {line}\n"
                "      Minimum latency: " + latency + "\n"
                "      Enqueue time: -2s100ms\n"
                "      Run time: earliest=+27s898ms, latest=none\n"
                "    JOB #u0a254/7: 1111111 com.example/Other\n"
                "      Minimum latency: +29s998ms\n"
                "      Enqueue time: -1s0ms\n")

    def read(self, dump, within_s=10):
        saved = ec.sh
        ec.sh = lambda command: dump
        try:
            return ec.keepalive_retry_job(within_s)
        finally:
            ec.sh = saved

    def test_each_versions_line_is_found(self):
        for version, line in self.LINES.items():
            namespace = None if version == "13" else "androidx.work.systemjobscheduler"
            job = int(line.split("/")[1].split(":")[0])
            self.assertEqual((namespace, job, 27.898), self.read(self.dump(line)), version)

    def test_not_the_retry_by_its_latency_or_age(self):
        for line in self.LINES.values():
            self.assertIsNone(self.read(self.dump(line, latency="+14m0s0ms")))
            self.assertIsNone(self.read(self.dump(line), within_s=1))

    def test_another_worker_named_is_not_it(self):
        usb = self.LINES["16"].replace("#RecorderKeepAlive#", "#UsbDebuggingWatch#")
        self.assertIsNone(self.read(self.dump(usb)))


class RunJobsDue(unittest.TestCase):
    """run_jobs_due, off any emulator: which of JemRec's jobs it runs before
    cable_held_back stops the app, and when - a wrong choice shows only as
    an ANR an hour into a run, or never (1.14's third review of fixes, B L2).
    On each version's job line, as RetryJob's; the clock and Android's
    answers stubbed. Each run's (time, command) is kept in self.runs, each
    read of the jobs' time in self.reads."""

    WATCH = ("JOB #u0a254/9: 5d6e7f8 com.jemcik.jemrec/androidx.work.impl.background.systemjob.SystemJobService\n"
             "      Trigger content URIs:\n"
             "        0 content://settings/global/adb_enabled\n"
             "      Run time: earliest=none, latest=none\n")

    @staticmethod
    def job(line, earliest):
        return f"    {line}\n      Run time: earliest={earliest}, latest=none\n"

    @staticmethod
    def pending(job):
        """The pending queue's line for [job], which has no "JOB "."""
        return f"  Pending queue:\n    Pending #0: 1a2b3c #u0a254/{job} com.jemcik.jemrec/androidx.work\n"

    def run_with(self, dumps, prints=None, within_s=150, states=None):
        """[dumps]: what each read of the jobs returns, in turn, the last one
        again after; [prints]: what `run -f` prints to its output, by job,
        "Running job [FORCED]" where not given; [states]: what
        `get-job-state` says, by job, in turn, "waiting" after. Returns what
        run_jobs_due returned and each run's (time, command), the clock
        starting at 1000 s."""
        clock = [1000.0]
        runs = self.runs = []
        self.reads = []
        left = list(dumps)
        states = {job: list(said) for job, said in (states or {}).items()}

        def sh(command):
            if command.startswith("dumpsys jobscheduler"):
                self.reads.append(clock[0])
                return "  Registered 1 jobs:\n" + (left.pop(0) if len(left) > 1 else left[0])
            if command.startswith("cmd jobscheduler run -f "):
                runs.append((clock[0], command))
                return (prints or {}).get(int(command.split()[-1]), "Running job [FORCED]")
            if command.startswith("cmd jobscheduler get-job-state "):
                said = states.get(int(command.split()[-1]))
                return said.pop(0) if said else "waiting"
            raise AssertionError(command)

        def sleep(seconds):
            clock[0] += seconds

        with unittest.mock.patch.object(ec, "sh", sh), \
                unittest.mock.patch.object(ec.time, "monotonic", lambda: clock[0]), \
                unittest.mock.patch.object(ec.time, "sleep", sleep):
            return ec.run_jobs_due(within_s), runs

    def test_each_versions_job_is_run_at_its_time_and_once(self):
        for version, line in RetryJob.LINES.items():
            ns = None if version == "13" else "androidx.work.systemjobscheduler"
            job = int(line.split("/")[1].split(":")[0])
            ran, runs = self.run_with([self.job(line, "+20s0ms") + self.pending(job), self.job(line, "+15m0s0ms")])
            self.assertEqual([f"{ns or ''}/{job}"], ran, version)
            target = f"{f'-n {ns} ' if ns else ''}com.jemcik.jemrec {job}"
            self.assertEqual([(1023.0, f"cmd jobscheduler run -f {target}")], runs, version)

    def test_the_usb_debugging_watch_waits_for_its_setting_and_is_left(self):
        self.assertEqual(([], []), self.run_with([self.WATCH]))

    def test_an_overdue_job_is_run_with_no_wait(self):
        line = RetryJob.LINES["16"]
        ran, runs = self.run_with([self.job(line, "-5s0ms"), self.job(line, "+15m0s0ms")])
        self.assertEqual(["androidx.work.systemjobscheduler/432"], ran)
        self.assertEqual(1000.0, runs[0][0])

    def test_one_due_past_the_window_is_left(self):
        self.assertEqual(([], []), self.run_with([self.job(RetryJob.LINES["13"], "+3m0s0ms")]))

    def test_one_with_no_time_and_no_trigger_is_run_after_the_margin(self):
        line = RetryJob.LINES["13"]
        ran, runs = self.run_with([self.job(line, "none"), self.job(line, "+15m0s0ms")])
        self.assertEqual(["/243"], ran)
        self.assertEqual(1003.0, runs[0][0])

    def test_a_job_android_could_not_find_is_not_counted_as_run(self):
        # "Could not find job ..." goes to the command's error stream
        # (JobSchedulerShellCommand.printError), which sh() drops: nothing
        # on its output.
        line = RetryJob.LINES["13"]
        ran, runs = self.run_with([self.job(line, "+1s0ms"), self.job(line, "+15m0s0ms")], prints={243: ""})
        self.assertEqual([], ran)
        self.assertEqual(1, len(runs))

    def test_one_still_due_at_the_third_read_fails_the_check_by_name(self):
        line = RetryJob.LINES["16"]
        with self.assertRaises(AssertionError) as raised:
            self.run_with([self.job(line, "+1m40s0ms")])
        self.assertIn("after two rounds of runs: androidx.work.systemjobscheduler/432 (due in 100.0 s)",
                      str(raised.exception))
        # Two rounds, each at its time, and the third read raises before a
        # third (1.14's fourth review of fixes, B L2).
        self.assertEqual([1103.0, 1206.0], [at for at, _ in self.runs])

    def test_a_run_is_waited_out_before_the_jobs_are_read_again(self):
        line = RetryJob.LINES["16"]
        ran, runs = self.run_with([self.job(line, "+20s0ms"), self.job(line, "+15m0s0ms")],
                                  states={432: ["ready", "pending", "active", "waiting"]})
        self.assertEqual(["androidx.work.systemjobscheduler/432"], ran)
        self.assertEqual(1023.0, runs[0][0])
        # Read ready at 1023, pending at 1024, active at 1025, waiting at
        # 1026: the next read only then, each word waited out on its own
        # (1.14's fourth review of fixes, B n3; the fifth's, B n2).
        self.assertEqual([1000.0, 1026.0], self.reads)


class DiagReply(unittest.TestCase):
    """send_diag: a broadcast Android never took fails there, with what am
    said (the Android 15 AVD, 2026-11-30: none reached it, and the wait for
    its answer timed out saying nothing of why)."""

    def send(self, reply):
        saved = ec.adb
        ec.adb = lambda *args, **kwargs: reply
        try:
            ec.send_diag("--es", "op", "selftest")
        finally:
            ec.adb = saved

    def test_taken(self):
        self.send("Broadcasting: Intent { flg=0x400000 cmp=com.jemcik.jemrec/.diag.SpikeReceiver (has extras) }\n"
                  "Broadcast completed: result=0\n")

    def test_not_taken_says_what_am_said(self):
        with self.assertRaisesRegex(AssertionError, "am said: Exception occurred"):
            self.send("Exception occurred while executing 'broadcast':\n")
        with self.assertRaisesRegex(AssertionError, "am said: nothing"):
            self.send("")


class EscalationRefused(unittest.TestCase):
    """refusal_in on the Android 14 AVD's own ActivityTaskManager lines
    (ask_button, 2026-11-30), and escalation_refused reading that tag's log,
    not log()'s JemRec and recorder tags (review round 1 of 1.13.3)."""

    def test_the_14_avds_refusal(self):
        self.assertTrue(ec.refusal_in("\n".join(fixture("avd14-escalation-refused.txt"))))

    def test_another_apps_or_activity_is_not_it(self):
        text = "\n".join(fixture("avd14-escalation-refused.txt"))
        self.assertFalse(ec.refusal_in(text.replace("RecordPromptActivity", "MainActivity")))
        self.assertFalse(ec.refusal_in(text.replace("realCallingPackage: com.android.systemui", "realCallingPackage: com.example")))

    def test_read_from_activity_task_managers_log_on_14_only(self):
        asked = []
        saved = ec.sh, ec.adb
        try:
            for sdk, expected in (("34", True), ("35", False)):
                ec.sh = lambda command, sdk=sdk: sdk + "\n" if "ro.build.version.sdk" in command else ""
                ec.adb = lambda *args, **kwargs: asked.append(args) or "\n".join(fixture("avd14-escalation-refused.txt"))
                self.assertEqual(expected, ec.escalation_refused(), sdk)
        finally:
            ec.sh, ec.adb = saved
        self.assertEqual([("logcat", "-d", "-s", "ActivityTaskManager:W")], asked)


class Spread(unittest.TestCase):
    """Which checks each Android version runs (option A17 + F of
    tmp/shorter-emulator-runs/PLAN.md, 2026-12-29)."""

    def test_six_versions_one_with_every_check_picked(self):
        self.assertEqual(ec.SDKS, ("31", "33", "34", "35", "36", "37"))
        self.assertEqual(ec.DEPTH_SDKS, ("36",))
        self.assertEqual(ec.TWO_SDKS, (min(ec.SDKS), max(ec.SDKS)))
        self.assertEqual(ec.BETWEEN_SDKS, ("33", "34", "35"))
        self.assertEqual(ec.AT_ONCE, 2)  # more at once overloaded the Mac (CLAUDE.md)

    def test_a_change_with_no_platform_tag_runs_on_the_oldest_and_newest(self):
        names, platform, _ = ec.pick(["app/src/main/java/com/jemcik/jemrec/ui/SettingsScreen.kt"])
        self.assertFalse(platform)
        self.assertEqual(ec.spread(names, platform), {"31": names, "37": names})

    # mode_switch's path changes at 14, quality has one on every version.
    PICKED = [n for n in NAMES if n in set(ec.CORE) | {"mode_switch", "quality"}]  # as pick gives them: in CHECKS order

    def test_a_platform_change_runs_every_check_it_picks_on_16_alone(self):
        plan = ec.spread(self.PICKED, True)
        self.assertEqual(plan["36"], self.PICKED)
        self.assertEqual([sdk for sdk, checks in plan.items() if "quality" in checks], ["36"])

    def test_a_version_specific_check_runs_on_12_16_17_and_where_its_path_changes(self):
        plan = ec.spread(self.PICKED, True)
        self.assertEqual([sdk for sdk, checks in plan.items() if "mode_switch" in checks], ["31", "34", "36", "37"])

    def test_the_core_runs_on_every_version(self):
        for sdk, checks in ec.spread(self.PICKED, True).items():
            self.assertTrue(set(ec.CORE) <= set(checks), sdk)

    def test_every_version_specific_check_runs_at_each_level_it_names(self):
        plan = ec.spread(NAMES, True)
        for name, levels in ec.VERSIONED.items():
            ran = {int(sdk) for sdk, checks in plan.items() if name in checks}
            kept = {int(sdk) for sdk, checks in ec.KEPT_ON.items() if name in checks}
            self.assertEqual(ran, {31, 36, 37} | set(levels) | kept, name)

    def test_a_version_keeps_the_checks_that_found_a_bug_there_alone(self):
        plan = ec.spread(NAMES, True)
        # 0.24's and 1.16.1's on 12, and the two that restart Android's
        # framework as 1.16.1's does; one path on every version.
        for name in ("answer_during_voip", "framework_restart_message", "framework_restart_reads",
                     "framework_restart_own_call"):
            self.assertNotIn(name, ec.VERSIONED)
            self.assertEqual([sdk for sdk, checks in plan.items() if name in checks], ["31", "36"], name)
        # 1.13.5's on 13, where its path does not change.
        self.assertEqual([sdk for sdk, checks in plan.items() if "decoder_pause" in checks],
                         ["31", "33", "34", "36", "37"])
        # Picked by the change, not added to every run.
        for sdk, checks in ec.spread(self.PICKED, True).items():
            self.assertTrue(set(checks) <= set(self.PICKED), sdk)

    def test_a_kept_check_is_one_the_rest_of_the_rule_leaves_out_there(self):
        # Or its line says nothing. A plan of a version's own, with no check kept.
        with unittest.mock.patch.object(ec, "KEPT_ON", {}):
            plan = ec.spread(NAMES, True)
        for sdk, kept in ec.KEPT_ON.items():
            self.assertTrue(set(kept) <= set(NAMES), sdk)
            self.assertFalse(set(kept) & set(plan[sdk]), sdk)

    def test_a_check_whose_own_code_changed_runs_on_12_and_16_whatever_its_path(self):
        plan = ec.spread(self.PICKED, True, changed={"quality"})
        self.assertEqual([sdk for sdk, checks in plan.items() if "quality" in checks], ["31", "36"])
        self.assertEqual(plan["31"], [n for n in self.PICKED])
        # On 12 and 17 with no platform tag, as every check of such a change.
        plan = ec.spread(self.PICKED, False, changed={"quality"})
        self.assertEqual([sdk for sdk, checks in plan.items() if "quality" in checks], ["31", "37"])

    def test_main_hands_a_changed_check_on(self):
        # What spread does with [changed] is above; that main gives it the
        # checks whose own code changed is read here - also where the change
        # reaches every check (script None: 1.17.2, 1.18.3 and 1.19 each had
        # a new check in such a change), and with --files.
        files = ["app/src/main/java/com/jemcik/jemrec/recorder/Revive.kt", ec.SCRIPT]
        with tempfile.NamedTemporaryFile("w", suffix=".txt") as listed:
            listed.write("\n".join(files))
            listed.flush()
            for args, script in ((["--changed"], {"quality"}), (["--changed"], None), (["--files", listed.name], None)):
                runs = []

                def run_avds(given, *_, **__):
                    runs.extend(given)
                    return 0
                with unittest.mock.patch.object(ec, "run_avds", run_avds), \
                        unittest.mock.patch.object(ec, "history_rows", lambda: []), \
                        unittest.mock.patch.object(ec, "changed_files", lambda base: (
                            files, set(), script, False, {"quality"})), \
                        unittest.mock.patch.object(sys, "argv", ["emulator_checks.py", *args]), \
                        contextlib.redirect_stdout(io.TextIOWrapper(io.BytesIO())), self.assertRaises(SystemExit):
                    ec.main()
                self.assertEqual(sorted(a for a, checks in runs if "quality" in checks),
                                 ["jemrec-api31-0.14", "jemrec-api36"], (args, script))

    def test_an_sdk_change_or_the_weekly_run_takes_every_check_on_all_six(self):
        plan = ec.spread(NAMES, True, every=True)
        self.assertEqual(sorted(plan), sorted(ec.SDKS))
        for checks in plan.values():
            self.assertEqual(set(checks), ec.FULL)

    def test_a_build_file_takes_every_check_on_16(self):
        plan = ec.spread(NAMES, True)
        self.assertEqual(set(plan["36"]), ec.FULL)
        for sdk in ec.TWO_SDKS + ec.BETWEEN_SDKS:
            more = set(ec.VERSIONED) if sdk in ec.TWO_SDKS else {n for n, at in ec.VERSIONED.items() if int(sdk) in at}
            more |= set(ec.KEPT_ON.get(sdk, ()))
            self.assertEqual(set(plan[sdk]), more & ec.FULL | set(ec.CORE) - {
                n for n, by in ec.COVERED_BY.items() if set(by) <= set(plan[sdk])}, sdk)

    def test_a_core_check_is_left_out_only_where_all_its_coverers_run(self):
        self.assertEqual(ec.spread(["answering", "reinstall"], False)["31"], ["reinstall"])
        self.assertEqual(ec.spread(["answering"], False)["31"], ["answering"])
        self.assertEqual(ec.spread(["incoming", "side_capture"], False)["31"], ["incoming", "side_capture"])
        self.assertEqual(ec.spread(["incoming", "succession", "side_capture"], False)["31"],
                         ["succession", "side_capture"])

    def test_a_quarantined_coverer_covers_nothing_there(self):
        kept = dict(ec.QUARANTINE)
        try:
            ec.QUARANTINE[("reinstall", "37")] = ("2026-11-30", "a test")
            plan = ec.spread(["answering", "reinstall"], False)
            self.assertEqual(plan["31"], ["reinstall"])
            self.assertEqual(plan["37"], ["answering", "reinstall"])
        finally:
            ec.QUARANTINE.clear()
            ec.QUARANTINE.update(kept)

    def test_covered_checks_are_core_and_their_coverers_are_checks(self):
        for name, by in ec.COVERED_BY.items():
            self.assertIn(name, ec.CORE)
            for each in by:
                self.assertIn(each, NAMES)
                self.assertNotIn(each, ec.COVERED_BY)

    def test_a_full_run_is_every_check_but_the_covered(self):
        self.assertEqual(ec.tier_of(sorted(ec.FULL)), "full")
        self.assertEqual(ec.tier_of(sorted(ec.FULL)[1:]), "changed")
        self.assertEqual(ec.tier_of(list(ec.CORE), core=True), "core")

    def test_an_sdk_line_changed(self):
        self.assertTrue(ec.sdk_change("--- a/app/build.gradle.kts\n+++ b/app/build.gradle.kts\n"
                                      "-        targetSdk = 36\n+        targetSdk = 37\n"))
        self.assertTrue(ec.sdk_change("-    compileSdk = 37\n+    compileSdk = 38\n"))
        # AGP 9.5's block form (1.13.5): a bump edits only its version line.
        self.assertTrue(ec.sdk_change("-        version = release(37) { minorApiLevel = 1 }\n"
                                      "+        version = release(38)\n"))
        self.assertTrue(ec.sdk_change("+    compileSdk {\n"))
        self.assertFalse(ec.sdk_change("-    // targetSdk 36 - which platform behaviour\n"
                                       "+    // targetSdk 36 - what platform behaviour\n"))
        self.assertFalse(ec.sdk_change("+    implementation(libs.media3)\n"))

    def test_the_longest_run_starts_first(self):
        rows = [["2026-11-30 13:24", "x", "36", "killed_mid_save", "PASS", "-", "168", "-", "-", "full"],
                ["2026-11-30 13:24", "x", "33", "ringing", "PASS", "-", "13", "-", "-", "full"]]
        self.assertGreater(ec.estimate("36", ["killed_mid_save"], rows), ec.estimate("33", ["ringing"], rows))
        # A version with no time of its own takes the check's from another.
        self.assertAlmostEqual(ec.estimate("34", ["killed_mid_save"], rows), 168 / 60 + 2)


class ChangedFiles(unittest.TestCase):
    """changed_files reads every change from where the branch left its base:
    a change made on the base since is not the branch's (review round 1 of
    1.13.3)."""

    # Kept from the user's own git config - a signing or hooks setting would
    # break it (git-config, ENVIRONMENT; review round 2 of 1.13.3).
    ENV = {"GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t",
           "GIT_COMMITTER_EMAIL": "t@t", "GIT_CONFIG_GLOBAL": os.devnull, "GIT_CONFIG_NOSYSTEM": "1"}

    def git(self, *args):
        subprocess.run(["git", *args], cwd=self.repo, check=True, capture_output=True, env={**os.environ, **self.ENV})

    def write(self, name, text):
        with open(os.path.join(self.repo, name), "w") as f:
            f.write(text)

    def test_an_sdk_bump_on_the_base_since_is_not_this_branchs(self):
        self.repo = tempfile.mkdtemp(prefix="jemrec-changed-")
        saved = ec.ROOT
        try:
            self.git("init", "-q", "-b", "main")
            self.write("build.gradle.kts", "android {\n    compileSdk = 36\n}\n")
            self.write("gradle.properties", "jemrecVersionName=1.0\n")
            self.git("add", ".")
            self.git("commit", "-q", "-m", "base")
            self.git("checkout", "-q", "-b", "feature")
            self.write("README.md", "words\n")
            self.git("add", ".")
            self.git("commit", "-q", "-m", "feature")
            self.git("checkout", "-q", "main")
            self.write("build.gradle.kts", "android {\n    compileSdk = 37\n}\n")
            self.git("commit", "-q", "-am", "bump")
            self.git("checkout", "-q", "feature")
            ec.ROOT = self.repo
            saved_env = dict(os.environ)
            os.environ.update(self.ENV)
            try:
                self.assertEqual(ec.changed_files("main"), (["README.md"], set(), None, False, set()))
                # A test-only build's level is no phone's.
                os.makedirs(os.path.join(self.repo, "shellserver", "tests"))
                self.write("shellserver/tests/build.gradle.kts", "java {\n    minSdk = 99\n}\n")
                self.assertFalse(ec.changed_files("main")[3])
                # The branch's own bump is one.
                self.write("build.gradle.kts", "android {\n    compileSdk = 38\n}\n")
                self.assertTrue(ec.changed_files("main")[3])
            finally:
                os.environ.clear()
                os.environ.update(saved_env)
        finally:
            ec.ROOT = saved
            shutil.rmtree(self.repo, ignore_errors=True)

    def test_a_checks_own_change_is_read_beside_one_that_reaches_every_check(self):
        self.repo = tempfile.mkdtemp(prefix="jemrec-changed-")
        made = Resets.MADE
        try:
            self.git("init", "-q", "-b", "main")
            os.makedirs(os.path.join(self.repo, os.path.dirname(ec.SCRIPT)))
            self.write(ec.SCRIPT, made)
            self.git("add", ".")
            self.git("commit", "-q", "-m", "base")
            self.git("checkout", "-q", "-b", "feature")
            with unittest.mock.patch.object(ec, "ROOT", self.repo), unittest.mock.patch.dict(os.environ, self.ENV):
                def read():
                    _, _, script, _, own = ec.changed_files("main")
                    return script, own
                own_alone = made.replace("return 2", "return 3")
                self.write(ec.SCRIPT, own_alone)
                self.assertEqual(read(), ({"b"}, {"b"}))
                self.write(ec.SCRIPT, own_alone.replace("print(line)", "print(line, 1)"))
                self.assertEqual(read(), (None, {"b"}))
                # One that does not parse: every check, and each as its own.
                self.write(ec.SCRIPT, "def (")
                self.assertEqual(read(), (None, set(NAMES)))
        finally:
            shutil.rmtree(self.repo, ignore_errors=True)


class SdkChange(unittest.TestCase):
    """sdk_change on the lines that set the app's and the recorder's levels."""

    def test_the_lines(self):
        self.assertTrue(ec.sdk_change("-    targetSdk = 36\n+    targetSdk = 37\n"))
        self.assertTrue(ec.sdk_change('+ANDROID_PLATFORM="${ANDROID_PLATFORM:-37}"\n'))
        self.assertTrue(ec.sdk_change('+"$D8" --lib "$ANDROID_JAR" --min-api 32 --output "$JAR" @x\n'))
        self.assertFalse(ec.sdk_change("+    versionCode = 2\n+# minSdk is 31: see above\n"))
        self.assertFalse(ec.sdk_change("+++ b/app/build.gradle.kts\n"))


class Covered(unittest.TestCase):
    """COVERED_BY, held: what a covered check calls, its coverers reach too -
    or call the check itself - and a change to a coverer runs it again
    (review round 1 of 1.13.3)."""

    def test_each_coverer_reaches_what_its_check_calls(self):
        import ast
        with open(os.path.join(ROOT, "tools", "emulator_checks.py")) as f:
            tree = ast.parse(f.read())
        funcs = {n.name: n for n in tree.body if isinstance(n, ast.FunctionDef)}
        calls = {name: {n.id for n in ast.walk(node) if isinstance(n, ast.Name) and n.id in funcs}
                 for name, node in funcs.items()}

        def reach(name, seen):
            if name in seen:
                return set()
            seen.add(name)
            found = {name}
            for callee in calls.get(name, ()):
                found |= reach(callee, seen)
            return found
        for covered, by in ec.COVERED_BY.items():
            reached = set().union(*(reach(c, set()) for c in by))
            if covered in reached:
                continue
            self.assertEqual(sorted(calls[covered] - reached), [], f"{covered}: what {by} does not reach")

    def test_a_coverer_changed_runs_its_check(self):
        self.assertEqual(ec.uncovered(["number_names"]), {"ringing"})
        # And a covered check whose own code changed (review round 2).
        self.assertEqual(ec.uncovered(["recently_deleted"]), {"recently_deleted"})
        self.assertEqual(ec.uncovered(["succession", "waveforms"]), {"incoming"})
        self.assertEqual(ec.uncovered(None), set())
        self.assertEqual(ec.spread(["ringing", "number_names"], False, keep={"ringing"})["31"],
                         ["ringing", "number_names"])
        self.assertEqual(ec.spread(["ringing", "number_names"], False)["31"], ["number_names"])


class Versioned(unittest.TestCase):
    """VERSIONED, held to the checks' own reads of the Android version."""

    def readers(self):
        """{check: the functions it reaches that read the version}, through
        any helper but the runner's (set_up reads it for every check)."""
        import ast
        with open(os.path.join(ROOT, "tools", "emulator_checks.py")) as f:
            source = f.read()
        tree = ast.parse(source)
        funcs = {n.name: n for n in tree.body if isinstance(n, ast.FunctionDef)}
        reads = {name for name, node in funcs.items()
                 if "ro.build.version.sdk" in ast.get_source_segment(source, node)} - ec.RUNNER
        # Every function a check names, called or handed on - a reader
        # passed to wait_for as a callback reads all the same (review round 1
        # of 1.13.3).
        calls = {name: {n.id for n in ast.walk(node) if isinstance(n, ast.Name) and n.id in funcs}
                 for name, node in funcs.items()}

        def reach(name, seen):
            if name in seen or name in ec.RUNNER:
                return set()
            seen.add(name)
            found = {name} & reads
            for callee in calls.get(name, ()):
                found |= reach(callee, seen)
            return found
        return {name: found for name in NAMES if (found := reach(name, set()))}

    def test_every_check_that_reads_the_version_is_listed(self):
        self.assertEqual(sorted(set(self.readers()) - set(ec.VERSIONED)), [])

    def test_a_listed_check_reads_it_or_says_why_not(self):
        unread = set(ec.VERSIONED) - set(self.readers())
        self.assertEqual(sorted(unread - set(ec.VERSIONED_UNREAD)), [])
        self.assertEqual(sorted(set(ec.VERSIONED_UNREAD) - unread), [])

    def test_the_language_check_opens_every_language(self):
        """A translation added is opened too: Ukrainian by the check itself,
        the others by each_language."""
        res = os.path.join(ROOT, "app", "src", "main", "res")
        translated = {folder for folder in os.listdir(res)
                      if folder.startswith("values-") and os.path.exists(os.path.join(res, folder, "strings.xml"))}
        folders = [folder for _, folder in ec.PHONES_IN]
        self.assertEqual(set(folders) | {"values-uk"}, translated | {"values"})
        # The second of two neighbours in one language would pass on the
        # screen of the first.
        self.assertEqual([a for a, b in zip(["values-uk"] + folders, folders + ["values-uk"]) if a == b], [])

    def test_levels_are_ones_we_support(self):
        for name, levels in ec.VERSIONED.items():
            self.assertIn(name, NAMES)
            # An AVD's each: spread runs a check at the levels it names, and
            # one between two AVDs (32) would run it nowhere for it.
            self.assertTrue(levels and all(str(level) in ec.SDKS[1:] for level in levels), name)


class Resets(unittest.TestCase):
    """RESETS, what set_up puts back for the checks that change it: a line
    reaches its own checks' keys alone, and names every check that changes
    what it puts back."""

    MADE = ("PKG = 'x'\n\n"
            "RESETS = (\n    (('a',), 'pref', ('one', None)),\n    (('a', 'b'), 'sh', f'two {PKG}'),\n)\n\n"
            "def put_back_left():\n    for line in RESETS:\n        print(line)\n\n"
            "def set_up():\n    put_back_left()\n\n"
            "def a():\n    return 1\n\ndef b():\n    return 2\n\ndef c():\n    return set_up()\n\n"
            "CHECKS = [a, b, c]\n")

    def test_a_line_added_or_changed_or_dropped_takes_its_checks_alone(self):
        for old, new, checks in ((")\n\ndef put", "    (('b',), 'su', 'three'),\n)\n\ndef put", {"b"}),
                                 ("'one', None", "'one', 1", {"a"}), ("two", "2", {"a", "b"}),
                                 ("    (('a',), 'pref', ('one', None)),\n", "", {"a"})):
            self.assertEqual(self.MADE.count(old), 1, old)
            self.assertEqual(ec.script_checks(self.MADE, self.MADE.replace(old, new)), checks, new)

    def test_how_they_are_put_back_takes_every_check(self):
        new = self.MADE.replace("print(line)", "print(line, line)")
        self.assertIsNone(ec.script_checks(self.MADE, new))
        self.assertEqual(ec.own_changes(self.MADE, new), set())

    def test_a_checks_own_change_is_known_beside_one_that_reaches_every_check(self):
        new = self.MADE.replace("print(line)", "print(line, line)").replace("return 2", "return 3")
        self.assertIsNone(ec.script_checks(self.MADE, new))
        self.assertEqual(ec.own_changes(self.MADE, new), {"b"})
        # A new one, a line of its resets, and a helper of its own.
        new = new.replace("CHECKS = [a, b, c]", "def d():\n    return 4\n\nCHECKS = [a, b, c, d]")
        self.assertEqual(ec.own_changes(self.MADE, new.replace("'one', None", "'one', 1")), {"a", "b", "d"})
        helped = self.MADE.replace("def a():\n    return 1", "def helper():\n    return 5\n\ndef a():\n    return helper()")
        self.assertEqual(ec.own_changes(helped, helped.replace("return 5", "return 6").replace("(line)", "(line, 1)")), {"a"})

    def test_a_past_release_with_a_new_check_and_a_change_to_them_all(self):
        # 1.17.2: a new check ran on 16 alone under the rule as first written.
        def script(sha):
            return subprocess.run(["git", "show", f"{sha}:{ec.SCRIPT}"], capture_output=True, text=True, cwd=ROOT)
        old, new = script("11cdce4d~1"), script("11cdce4d")
        if old.returncode or new.returncode:
            self.skipTest("no history here (a shallow clone)")
        self.assertIsNone(ec.script_checks(old.stdout, new.stdout))
        own = ec.own_changes(old.stdout, new.stdout)
        self.assertIn("unlocking_start", own)
        self.assertLess(len(own), 20)

    def test_the_table_first_made_takes_every_check(self):
        before = self.MADE.replace("RESETS", "ONCE")
        self.assertIsNone(ec.script_checks(before, self.MADE))

    def source(self):
        with open(os.path.join(ROOT, ec.SCRIPT)) as f:
            return f.read()

    def test_a_reset_for_one_check_picks_it_and_the_core_alone(self):
        source, line = self.source(), '    (("mono_capture",), "pref", ("phone_calls_mono", None)),\n'
        self.assertEqual(source.count(line), 1)
        script = ec.script_checks(source, source.replace(line, line + '    (("both_ears",), "pref", ("new_one", None)),\n'))
        self.assertEqual(script, {"both_ears"})
        names, platform, _ = ec.pick([ec.SCRIPT], (), script)
        self.assertEqual((set(names), platform), (set(ec.CORE) | {"both_ears"}, False))

    def test_a_line_holds_words_alone_and_names_checks(self):
        # Code in it would be no part of any key, but PKG's, which every
        # check's has.
        table = next(n.value for n in ast.parse(self.source()).body if isinstance(n, ast.Assign)
                     and any(isinstance(t, ast.Name) and t.id == "RESETS" for t in n.targets))
        self.assertEqual({n.id for n in ast.walk(table) if isinstance(n, ast.Name)}, {"PKG"})
        self.assertFalse([ast.unparse(n) for n in ast.walk(table) if isinstance(n, (ast.Call, ast.Lambda))])
        for checks, how, _, *since in ec.RESETS:
            self.assertTrue(checks and set(checks) <= set(NAMES), checks)
            self.assertIn(how, ("pref", "diag", "sh", "su"))
            self.assertTrue(all(str(level) in ec.SDKS for level in since), since)

    # What the checks that change a thing say: a preference's name, or this
    # of a command.
    SAID = {"RUN_ANY_IN_BACKGROUND": "RUN_ANY_IN_BACKGROUND", "set-standby-bucket": "set-standby-bucket",
            "dumpsys battery": "dumpsys battery", "deviceidle": "deviceidle",
            "USE_FULL_SCREEN_INTENT": "USE_FULL_SCREEN_INTENT", "SYSTEM_ALERT_WINDOW": "SYSTEM_ALERT_WINDOW",
            "jemrec-fill": "jemrec-fill", "trash": "trash"}

    def test_a_line_names_every_check_that_changes_what_it_puts_back(self):
        source = self.source()
        uses = {name: used for name, (_, used) in ec._defined(source).items()}
        said = {}
        for node in ast.parse(source).body:
            # A table's names too: settings_file's are in MOVED_SETTINGS (the
            # review of 2026-12-29, which found it missing from three lines).
            if isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Name):
                name, doc = node.targets[0].id, None
            elif isinstance(node, (ast.FunctionDef, ast.ClassDef)):
                name, doc = node.name, ast.get_docstring(node, clean=False)
            else:
                continue
            if name in ("set_up", "put_back_left", "start_without_wifi_off_in_file", "RESETS"):
                continue
            said[name] = [n.value for n in ast.walk(node) if isinstance(n, ast.Constant)
                          and isinstance(n.value, str) and n.value != doc]
            said[name] += [f"{n.arg}=" for n in ast.walk(node) if isinstance(n, ast.keyword) and n.arg]
        for checks, how, what, *_ in ec.RESETS:
            if how == "pref":
                says = lambda text: text in (what[0], f"{what[0]}=")
            else:
                command = " ".join(what) if how == "diag" else what
                key = "hidesettings" if how == "diag" else next(k for k in self.SAID if k in command)
                says = lambda text: key in text
            changing = {name for name, texts in said.items() if any(says(t) for t in texts)}
            self.assertEqual(sorted(checks), sorted(n for n in NAMES if ec._reach(uses, n) & changing), what)

    def test_every_setting_settings_file_changes_is_put_back(self):
        # Two of 1.32's were on neither list: a run killed in settings_file
        # would have left every recording of the next played at 2x.
        by_line = {what[0] for checks, how, what, *_ in ec.RESETS if how == "pref" and "settings_file" in checks}
        by_set_up = {word.arg for n in ast.walk(ast.parse(inspect.getsource(ec.set_up))) if isinstance(n, ast.Call)
                     and isinstance(n.func, ast.Name) and n.func.id == "set_prefs" for word in n.keywords}
        # Set by every check that goes by it (answering_on).
        by_each = {"answer_delay_s"}
        self.assertEqual({*ec.MOVED_SETTINGS, "rules_chosen"} - by_line - by_set_up - by_each, set())

    def test_set_up_puts_them_back_in_order_and_the_new_ones_from_their_level(self):
        for sdk, full_screen in ((33, False), (34, True)):
            told = []

            def sh(command):
                told.append(command)
                return str(sdk)
            with unittest.mock.patch.object(ec, "sh", sh), \
                    unittest.mock.patch.object(ec, "su", lambda command: told.append(f"su {command}")), \
                    unittest.mock.patch.object(ec, "diag", lambda *words: told.append(f"diag {' '.join(words)}")), \
                    unittest.mock.patch.object(ec, "set_prefs", lambda **p: told.append(p)):
                ec.put_back_left()
            told = [t for t in told if t != "getprop ro.build.version.sdk"]
            want = [{what[0]: what[1]} if how == "pref" else f"diag {' '.join(what)}" if how == "diag"
                    else f"su {what}" if how == "su" else what
                    for _, how, what, *since in ec.RESETS if not since or since[0] <= sdk]
            self.assertEqual(told, want)
            self.assertEqual(any("USE_FULL_SCREEN_INTENT" in str(t) for t in told), full_screen)

    def test_set_up_puts_them_back_before_the_recorder_starts(self):
        # At its own level, not under an if or in a loop, and before the
        # Wi-Fi's Allow and the recorder's start, which read some of them.
        calls = [n.value.func.id for n in ast.parse(inspect.getsource(ec.set_up)).body[0].body
                 if isinstance(n, ast.Expr) and isinstance(n.value, ast.Call) and isinstance(n.value.func, ast.Name)]
        self.assertEqual(calls.count("put_back_left"), 1)
        self.assertEqual(calls[-3:], ["put_back_left", "allow_wifi", "start_recorder"])


class Narrow(unittest.TestCase):
    """--narrow: a file's tags made fewer by hand for one run, said why."""

    DAEMON = "app/src/main/java/com/jemcik/jemrec/capture/CaptureDaemon.kt"
    SETTINGS = "app/src/main/java/com/jemcik/jemrec/ui/SettingsScreen.kt"

    def test_it_takes_tags_away(self):
        whole, _, _ = ec.pick([self.DAEMON])
        narrow = ec.narrowed([f"{self.DAEMON}=core:a parameter renamed"], [self.DAEMON])
        names, platform, why = ec.pick([self.DAEMON], narrow=narrow)
        self.assertEqual(set(names), set(ec.CORE))
        self.assertFalse(platform)
        self.assertLess(len(names), len(whole))
        self.assertTrue(why[0].startswith(f"{self.DAEMON}: core, narrowed from ") and
                        why[0].endswith(": a parameter renamed"), why)

    def test_one_of_its_tags_kept(self):
        kept = ec.tags_of(self.DAEMON)[0]
        names, platform, _ = ec.pick([self.DAEMON], narrow=ec.narrowed([f"{self.DAEMON}={kept}:why"], [self.DAEMON]))
        self.assertEqual(set(names), set(ec.CORE) | set(ec.TAGS[kept]))
        self.assertEqual(platform, kept in ec.PLATFORM_TAGS)

    def test_another_files_tags_stand(self):
        files = [self.DAEMON, self.SETTINGS]
        names, _, _ = ec.pick(files, narrow=ec.narrowed([f"{self.DAEMON}=core:why"], files))
        self.assertEqual(names, ec.pick([self.SETTINGS])[0])

    def test_what_it_refuses(self):
        files = [self.DAEMON, "app/build.gradle.kts", "app/src/main/AndroidManifest.xml", ec.SCRIPT, "README.md",
                 "somewhere/new.thing", "gradle.properties"]
        for asked, said in ((f"{self.DAEMON}=core", "FILE=tags:reason"), (f"{self.DAEMON}=core: ", "FILE=tags:reason"),
                            (f"{self.DAEMON}=:why", "FILE=tags:reason"), (self.DAEMON, "FILE=tags:reason"),
                            (f"{self.SETTINGS}=core:why", "not in this change"),
                            ("app/build.gradle.kts=core:why", "it reaches every check"),
                            ("gradle.properties=core:why", "it reaches every check"),
                            ("app/src/main/AndroidManifest.xml=core:why", "it reaches every check"),
                            (f"{ec.SCRIPT}=core:why", "it reaches every check"),
                            ("README.md=core:why", "it takes no check"),
                            ("somewhere/new.thing=core:why", "no pattern maps it"),
                            (f"{self.DAEMON}=nosuch:why", "nosuch is no tag of its own"),
                            (f"{self.DAEMON}=core,language:why", "language is no tag of its own")):
            with self.assertRaises(ValueError, msg=asked) as refused:
                ec.narrowed([asked], files)
            self.assertIn(said, str(refused.exception))
        with self.assertRaisesRegex(ValueError, "given twice"):
            ec.narrowed([f"{self.DAEMON}=core:a", f"{self.DAEMON}=core:b"], files)

    def main(self, *args, files=None, sdk=False):
        """main with [args] and what it would run: (the run's checks by AVD,
        the lines for its end), or what it said as it refused."""
        given, out, err = [], io.TextIOWrapper(io.BytesIO()), io.StringIO()

        def run_avds(runs, *_, notes=(), **__):
            given.append(({a: checks for a, checks in runs}, list(notes)))
            return 0
        with unittest.mock.patch.object(ec, "run_avds", run_avds), \
                unittest.mock.patch.object(ec, "history_rows", lambda: []), \
                unittest.mock.patch.object(ec, "changed_files", lambda base: (files, set(), None, sdk, set())), \
                unittest.mock.patch.object(sys, "argv", ["emulator_checks.py", *args]), \
                contextlib.redirect_stdout(out), contextlib.redirect_stderr(err), self.assertRaises(SystemExit):
            ec.main()
        return given[0] if given else err.getvalue()

    def test_the_run_is_narrowed_and_says_why_at_its_end(self):
        runs, notes = self.main("--changed", "--narrow", f"{self.DAEMON}=core:a parameter renamed: no more",
                                files=[self.DAEMON])
        self.assertEqual(sorted(runs), ["jemrec-api31-0.14", "jemrec-api37.2"])
        self.assertEqual(notes, [f"narrowed: {self.DAEMON} to core (its own: {', '.join(ec.tags_of(self.DAEMON))}): "
                                 "a parameter renamed: no more"])

    def test_a_narrowing_that_took_nothing_away_is_not_said_as_one(self):
        said = ["--narrow took nothing away: the rest of the change takes the same checks"]
        asked = ("--changed", "--narrow", f"{self.DAEMON}=core:why")
        runs, notes = self.main(*asked, files=[self.DAEMON, "app/build.gradle.kts"])
        self.assertEqual((set(runs["jemrec-api36"]), notes), (ec.FULL, said))
        runs, notes = self.main(*asked, files=[self.DAEMON], sdk=True)
        self.assertEqual((len(runs), notes), (6, said))

    def test_an_emulator_already_up_says_it_too_also_where_the_run_failed(self):
        for fails in (False, True):
            def check_here(*_):
                if fails:
                    raise RuntimeError("set-up failed twice")
                return 0
            out = io.TextIOWrapper(io.BytesIO())
            with tempfile.TemporaryDirectory() as folder, \
                    unittest.mock.patch.multiple(
                        ec, check_here=check_here, follow_left_open=lambda: None, only_an_emulator=lambda: None,
                        avd_name=lambda: "", note_avd=lambda: None, run_folder=lambda name: folder,
                        LogKeeper=unittest.mock.Mock(), say_if_full_run_due=lambda: None, KEEPER=None, RUN_DIR=None,
                        serial=None, home_serial=None,
                        changed_files=lambda base: ([self.DAEMON], set(), None, False, set())), \
                    unittest.mock.patch.object(sys, "argv", ["emulator_checks.py", "--serial", "emulator-5554", "--changed",
                                                            "--narrow", f"{self.DAEMON}=core:said here"]), \
                    contextlib.redirect_stdout(out), self.assertRaises(RuntimeError if fails else SystemExit):
                ec.main()
            out.seek(0)
            self.assertEqual(out.read().count("): said here\n"), 1, fails)

    def test_main_refuses_it_before_anything_runs(self):
        self.assertIn("not in this change", self.main("--changed", "--narrow", f"{self.DAEMON}=core:why", files=[]))
        self.assertIn("goes with --changed or --files", self.main("--core", "--narrow", f"{self.DAEMON}=core:why"))


if __name__ == "__main__":
    unittest.main()
