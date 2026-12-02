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

    def test_a_call_path_change_takes_its_tags_in_depth_and_breadth(self):
        names, platform, why = ec.pick(*release("46acb30"))  # 1.13.1
        self.assertTrue(platform)
        self.assertTrue(set(ec.TAGS["call"]) | set(ec.TAGS["answer"]) <= set(names))
        self.assertLess(len(names), len(NAMES), why)
        plan = ec.spread(names, platform)
        self.assertEqual(sorted(plan), sorted(ec.SDKS))
        for sdk in ec.DEPTH_SDKS:
            self.assertEqual(set(plan[sdk]) | (set(names) & set(ec.COVERED_BY)), set(names), sdk)
        for sdk in ec.BREADTH_SDKS:
            self.assertTrue(set(plan[sdk]) <= set(ec.CORE) | set(ec.VERSIONED), sdk)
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
    """Which checks each Android version runs (option D, 2026-11-30)."""

    def test_six_versions_two_in_depth(self):
        self.assertEqual(ec.SDKS, ("31", "33", "34", "35", "36", "37"))
        self.assertEqual(ec.DEPTH_SDKS, ("31", "36"))
        self.assertEqual(ec.TWO_SDKS, (min(ec.SDKS), max(ec.SDKS)))
        self.assertEqual(set(ec.DEPTH_SDKS) | set(ec.BREADTH_SDKS), set(ec.SDKS))
        self.assertEqual(ec.AT_ONCE, 2)  # more at once overloaded the Mac (CLAUDE.md)

    def test_a_change_with_no_platform_tag_runs_on_the_oldest_and_newest(self):
        names, platform, _ = ec.pick(["app/src/main/java/com/jemcik/jemrec/ui/SettingsScreen.kt"])
        self.assertFalse(platform)
        self.assertEqual(ec.spread(names, platform), {"31": names, "37": names})

    def test_a_platform_change_runs_its_checks_in_depth_and_the_core_and_versioned_in_breadth(self):
        picked = set(ec.CORE) | {"mode_switch", "quality"}
        names = [n for n in NAMES if n in picked]  # as pick gives them: in CHECKS order
        plan = ec.spread(names, True)
        for sdk in ec.DEPTH_SDKS:
            self.assertEqual(plan[sdk], [n for n in NAMES if n in names])
        for sdk in ec.BREADTH_SDKS:
            self.assertEqual(plan[sdk], [n for n in NAMES if n in names and n != "quality"])

    def test_an_sdk_change_or_the_weekly_run_takes_every_check_on_all_six(self):
        plan = ec.spread(NAMES, True, every=True)
        self.assertEqual(sorted(plan), sorted(ec.SDKS))
        for checks in plan.values():
            self.assertEqual(set(checks), ec.FULL)

    def test_a_build_file_takes_every_check_in_depth(self):
        plan = ec.spread(NAMES, True)
        for sdk in ec.DEPTH_SDKS:
            self.assertEqual(set(plan[sdk]), ec.FULL)
        for sdk in ec.BREADTH_SDKS:
            self.assertEqual(set(plan[sdk]), (set(ec.CORE) | set(ec.VERSIONED)) & ec.FULL | set(ec.CORE) - {
                n for n, by in ec.COVERED_BY.items() if set(by) <= set(plan[sdk])})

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
                files, version_only, script, sdk = ec.changed_files("main")
                self.assertEqual((files, version_only, script, sdk), (["README.md"], set(), None, False))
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

    def test_levels_are_ones_we_support(self):
        for name, levels in ec.VERSIONED.items():
            self.assertIn(name, NAMES)
            self.assertTrue(levels and all(32 <= level <= 37 for level in levels), name)


if __name__ == "__main__":
    unittest.main()
