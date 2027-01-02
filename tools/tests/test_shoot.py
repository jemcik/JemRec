"""shoot.py's own guards: what it must not put in a picture, and a settings
file read in halves. The phone is a stand-in here."""
import pathlib
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
import shoot  # noqa: E402

OURS = "  mCurrentFocus=Window{1 u0 com.jemcik.jemrec/com.jemcik.jemrec.MainActivity}"
SHADE = "  mCurrentFocus=Window{2 u0 NotificationShade}"
WHOLE = '<map>\n    <string name="look">MEMO</string>\n    <string name="light_dark">PHONE</string>\n</map>\n'


class Grab(unittest.TestCase):
    """The pictures go to the README and F-Droid: only JemRec's own screen
    may be in one."""

    def grabbed(self, *on_top):
        shoot.MISSED.clear()
        taken = subprocess.CompletedProcess([], 0, stdout=b"new")
        with tempfile.TemporaryDirectory() as folder, mock.patch.object(shoot, "ROOT", pathlib.Path(folder)), \
                mock.patch.object(shoot, "shell", side_effect=on_top), \
                mock.patch.object(shoot.subprocess, "run", return_value=taken):
            path = pathlib.Path(folder) / "home.png"
            path.write_bytes(b"old")
            shoot.grab(path)
            return path.read_bytes()

    def test_jemrecs_own_screen_is_taken(self):
        self.assertEqual(b"new", self.grabbed(OURS, OURS))
        self.assertEqual([], shoot.MISSED)

    def test_the_notifications_over_it_are_not(self):
        self.assertEqual(b"old", self.grabbed(SHADE, SHADE))
        self.assertEqual(["home.png"], shoot.MISSED)

    def test_nor_pulled_down_while_it_was_taken(self):
        self.assertEqual(b"old", self.grabbed(OURS, SHADE))
        self.assertEqual(["home.png"], shoot.MISSED)

    def test_notifications_are_held_back_and_let_go(self):
        ran = []

        def run(command, **_):
            ran.append(command[-1])
            return subprocess.CompletedProcess(command, 0)

        with mock.patch.object(shoot, "shell"), mock.patch.object(shoot.subprocess, "run", side_effect=run):
            shoot.status_bar(True)
            shoot.status_bar(False)
        self.assertEqual(["cmd statusbar send-disable-flag notification-icons notification-peek statusbar-expansion",
                          "cmd statusbar send-disable-flag none"], ran)


class Settings(unittest.TestCase):
    """A file half written is read again, once the app has put it right."""

    def read(self, *files):
        files, said = list(files), []

        def shell(command):
            said.append(command)
            return files.pop(0) if "cat shared_prefs" in command else ""

        with mock.patch.object(shoot, "shell", side_effect=shell), mock.patch.object(shoot.time, "sleep"):
            return shoot.settings(), said

    def test_whole_it_is_read_once(self):
        self.assertEqual((WHOLE, 1), (self.read(WHOLE)[0], len(self.read(WHOLE)[1])))

    def test_half_written_the_app_is_started_first(self):
        prefs, said = self.read(WHOLE[:40], WHOLE)
        self.assertEqual(WHOLE, prefs)
        self.assertTrue(said[1].startswith("am start"), said)
        self.assertTrue(said[2].startswith("am force-stop"), said)

    def test_the_tip_is_asked_of_a_whole_file(self):
        """Half of one says it was never dismissed, and the shoot would leave
        it showing."""
        files = [WHOLE[:40], WHOLE.replace("</map>", '    <boolean name="select_hint_seen" value="true" />\n</map>')]
        with mock.patch.object(shoot, "shell", side_effect=lambda c: files.pop(0) if "cat shared_prefs" in c else ""), \
                mock.patch.object(shoot.time, "sleep"):
            self.assertTrue(shoot.tip_dismissed())

    def test_the_look_is_one_that_follows_the_phone(self):
        for light_dark, is_it in (("PHONE", True), ("DARK", False)):
            with mock.patch.object(shoot, "shell", return_value=WHOLE.replace("PHONE", light_dark)):
                self.assertEqual(is_it, shoot.look_is("MEMO"))


if __name__ == "__main__":
    unittest.main()
