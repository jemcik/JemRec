"""Tests of tools/emulator_checks.py's own decisions, off any emulator: which
checks a change takes, the readers of the emulator's faults, the history.

    python3 -m unittest discover -s tools/tests

The readers are held to real lines, kept in fixtures/ from runs on the
Android 17 AVD (2026-11-29): the radio race of tmp/emu17-call-loss, and
1.13.1's run's audio server crashes, with one under a CFI check (2026-11-30);
and on the Android 16 AVD (2026-11-30), the save line logcat lost."""
import contextlib
import datetime
import gzip
import importlib.util
import io
import os
import shutil
import subprocess
import sys
import tempfile
import time
import unittest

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

    def test_greeting_moves_is_quarantined_on_17_alone(self):
        self.assertEqual([k for k in ec.QUARANTINE if k[0] == "greeting_moves"], [("greeting_moves", "37")])

    def test_quarantine_names_checks_and_versions(self):
        for (name, sdk), (since, why) in ec.QUARANTINE.items():
            self.assertIn(name, NAMES)
            self.assertIn(sdk, ec.FOUR_SDKS)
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
        self.assertEqual(set(names), set(ec.CORE) | set(ec.TAGS["screens"]) | script)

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

    def test_a_call_path_change_takes_its_tags_on_four_avds(self):
        names, four, why = ec.pick(*release("46acb30"))  # 1.13.1
        self.assertTrue(four)
        self.assertTrue(set(ec.TAGS["call"]) | set(ec.TAGS["answer"]) <= set(names))
        self.assertLess(len(names), len(NAMES), why)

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

    def test_docs_alone_take_the_core(self):
        names, four, _ = ec.pick(["README.md", "docs/DEVELOPMENT.md", "fastlane/metadata/android/en-US/changelogs/1.txt"])
        self.assertEqual(set(names), set(ec.CORE))
        self.assertFalse(four)

    def test_an_unmapped_file_takes_every_check(self):
        names, four, why = ec.pick(["somewhere/new.thing"])
        self.assertEqual(names, NAMES)
        self.assertTrue(four)
        self.assertIn("no pattern", why[0])

    def test_this_script_takes_every_check(self):
        names, _, _ = ec.pick(["tools/emulator_checks.py"])
        self.assertEqual(names, NAMES)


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

    def test_a_hang_up_that_drops_the_other_call(self):
        lines = ["11-29 12:35:12.800  1089  1185 D RILJ    : [0300]< GET_CURRENT_CALLS {[id=1,HOLDING,toa=129] [id=2,ACTIVE,toa=129] } [PHONE0]",
                 "11-29 12:35:12.826  1089  1185 D RILJ    : [0301]< HANGUP  [PHONE0]",
                 "11-29 12:35:12.827  1089  1185 D RILJ    : [0302]< GET_CURRENT_CALLS {} [PHONE0]",
                 "11-29 12:35:37.000  1089  1185 D RILJ    : [0310]< GET_CURRENT_CALLS {[id=1,HOLDING,toa=129] } [PHONE0]"]
        stamp, what, kind = ec.radio_race(lines)
        self.assertEqual(stamp, "11-29 12:35:12.826")
        self.assertEqual(kind, "hangup")
        self.assertIn("hung up", what)


class CallLists(unittest.TestCase):
    def test_the_last_list_read(self):
        lines = ["11-29 22:05:36.343  1091  1130 D RILJ    : [0312]< GET_CURRENT_CALLS {[id=1,ACTIVE,toa=129,norm,mt,0] } [PHONE0]",
                 "11-29 22:05:37.100  1091  1130 D RILJ    : [0313]< GET_CURRENT_CALLS {} [PHONE0]"]
        self.assertEqual(ec.last_call_list(lines), [])
        self.assertEqual(ec.last_call_list(lines[:1]), [("1", "ACTIVE")])
        self.assertIsNone(ec.last_call_list(["11-29 22:05:36.343  1091  1130 D RILJ    : [0312]> GET_CURRENT_CALLS [PHONE0]"]))


class AudioServer(unittest.TestCase):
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
                               "a b", "changed"])

    def test_a_pass(self):
        row = ec.history_row("2026-11-29 18:00", "46acb30", "37", "rules", tries("PASS"), "full").split("\t")
        self.assertEqual(row[4:], ["PASS", "-", "12", "-", "a b", "full"])

    def full_runs(self, stamp, tier=None, count=74):
        rows = []
        for sdk in ec.FOUR_SDKS:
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

    def test_a_changed_run_is_not_a_full_one(self):
        now = datetime.datetime(2026, 11, 30, 12, 0)
        self.assertIn("no full run", ec.full_run_due(self.full_runs("2026-11-29 18:00", "changed"), now,
                                                     since=lambda sha: 0))


if __name__ == "__main__":
    unittest.main()
