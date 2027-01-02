"""Capture JemRec's screenshots on the phone, in all three looks and both
themes, with invented calls.

WHY A DEBUG BUILD AND FAKE DATA. A screenshot of a call recorder is a screenshot
of somebody's calls. The debug source set can fill the list with people who do
not exist (see DemoRecordings), and that is what the README shows. Everything
ABOVE the list is real: the header says "Ready to record" because the daemon on
this phone genuinely answers, and the self-test passes because it genuinely runs.

WHY THE FLAG IS SET WITH run-as AND NOT A BROADCAST. The debug receiver takes
diagnostic ops over `am broadcast`, and on this Honor the delivery is
unreliable: the log shows "Enqueued broadcast ... : 0" and the receiver never
runs, which is the same iAware behaviour that stops the app being woken for a
call. Writing the preference file directly through `run-as` always works, needs
no token, and the provider installs the override at the next process start -
which the script forces anyway, between themes.

WHY THE SELECT TIP IS BROUGHT BACK. The Recordings tab opens with a tip until
it is dismissed, and it is the first thing a new user sees - so it belongs in
the shots. The phone they are shot on has usually dismissed it long ago, so
the flag is cleared for the shots and put back as it was afterwards.

Taps are located by TEXT from the view hierarchy rather than by coordinates, so
this survives a layout change.

Run from anywhere:  python3 tools/shoot.py
                    python3 tools/shoot.py deck dark calls  (only those looks,
                                          themes and screens; any of each)
                    python3 tools/shoot.py --listing   (no phone: re-derive the
                                          README and F-Droid copies from disk)
"""
import os
import pathlib
import re
import subprocess
import sys
import time

# The phone these were shot on. Anyone else: JEMREC_DEVICE=<serial>, or leave it
# and let adb pick when only one device is attached.
DEV = os.environ.get("JEMREC_DEVICE", "AUNN025C15000871")
PKG = "com.jemcik.jemrec"
ROOT = pathlib.Path(__file__).resolve().parent.parent
# docs/screenshots/<look>/<theme>/<screen>.png at full size, and beside each
# look's folder the README's and the site's copies (see thumbnails).
OUT = ROOT / "docs" / "screenshots"

# The three looks of Settings > Theme, as Looks keeps them. Every screen is
# shot in each: the site has a switch for the look as well as for light or
# dark (the user's choice, 2026-10-23).
LOOKS = {"memo": "MEMO", "deck": "DECK", "multitrack": "MULTITRACK"}
THEMES = {"light": "no", "dark": "yes"}
SCREENS = ("home", "calls", "settings", "answering", "theme", "whenoff", "transfer", "selftest")

# The settings file the transfer shot opens: in the phone's Download folder
# only while it is picked, and nobody's number in it.
SETTINGS_FILE = "JemRec-settings-2026-12-22.json"
SETTINGS_IN_IT = {"answer_longest_s": 120, "answer_delay_s": 15, "both_ears": False, "recording_quality": "HIGH",
                  "auto_delete_after_days": 90, "after_call_notice": False}

# The F-Droid listing, full resolution, shown in the order of its file names.
#
# F-DROID NEVER FORGETS A FILE NAME. fdroidserver copies the listing into its
# repo at each build and deletes nothing (fdroidserver issue #490, open since
# 2018; insert_localized_app_metadata only copies), then shows every file there.
# The names used to say what each shot was and where it stood, so every change
# added names and the old pictures stayed: the page showed 18 shots on
# 2026-10-28, ten of them from before the three looks. Asked in 2022 whether
# they could be removed by hand, F-Droid said "Not currently sadly" (its forum).
#
# So the names below are every one F-Droid has ever been given, kept for good,
# each with a current picture: what a name says is history, not the picture.
# Sorted, they are the gallery's order - checked in listing(). The first nine
# are the three looks, then the rest in Memo, the default (the user's choice,
# 2026-10-23); the other twelve the same screens in dark and in the other
# looks. Never drop a name: give it another picture. A new picture gets a new
# name that sorts after the last.
LISTING = ROOT / "fastlane" / "metadata" / "android" / "en-US" / "images" / "phoneScreenshots"
LISTING_ORDER = (
    ("1-home-memo.png", "memo", "light", "home"),
    ("1-home.png", "deck", "light", "home"),
    ("2-calls.png", "multitrack", "light", "home"),
    ("2-home-deck.png", "memo", "light", "calls"),
    ("2-settings.png", "memo", "light", "settings"),
    ("3-home-multitrack.png", "memo", "light", "answering"),
    ("3-selftest.png", "memo", "light", "whenoff"),
    ("3-settings.png", "memo", "light", "selftest"),
    ("4-calls-memo.png", "memo", "light", "theme"),
    ("4-home-dark.png", "memo", "dark", "home"),
    ("4-selftest.png", "deck", "dark", "home"),
    ("5-home-dark.png", "multitrack", "dark", "home"),
    ("5-selftest-dark.png", "deck", "light", "calls"),
    ("5-settings-memo.png", "multitrack", "light", "calls"),
    ("6-answering-memo.png", "deck", "light", "settings"),
    ("6-selftest-dark.png", "multitrack", "light", "settings"),
    ("7-selftest-memo.png", "deck", "light", "answering"),
    ("7-whenoff-memo.png", "multitrack", "light", "answering"),
    ("8-selftest-memo.png", "deck", "light", "theme"),
    ("8-theme-memo.png", "multitrack", "light", "theme"),
    ("9-theme-memo.png", "memo", "dark", "selftest"),
    ("9-transfer-memo.png", "memo", "light", "transfer"),
)

# What the README shows, at the width it shows it. Full-resolution shots of a
# 1256px-wide phone are 300 kB each and the page scales them to a fifth of that.
README_WIDTH = 420


def adb(*args: str, binary: bool = False):
    result = subprocess.run(
        ["adb", "-s", DEV, *args], capture_output=True, text=not binary
    )
    return result.stdout


def shell(command: str) -> str:
    return adb("shell", command)


def demo(on: bool) -> None:
    """Set the debug flag that swaps the real list for invented calls."""
    shell(f"am force-stop {PKG}")
    time.sleep(1)
    # The token is whatever is already there; only the flag changes, and the
    # file is rewritten whole because there is no way to edit XML in place from
    # a shell one-liner.
    current = shell(f"run-as {PKG} cat shared_prefs/jemrec_diag.xml")
    token = re.search(r'name="token">([0-9a-f]+)<', current)
    lines = [
        "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>",
        "<map>",
    ]
    if token:
        lines.append(f'    <string name="token">{token.group(1)}</string>')
    lines.append(f'    <boolean name="demo_recordings" value="{str(on).lower()}" />')
    lines.append("</map>")
    subprocess.run(
        ["adb", "-s", DEV, "shell",
         f"run-as {PKG} sh -c 'cat > shared_prefs/jemrec_diag.xml'"],
        input="\n".join(lines) + "\n", text=True, check=True,
    )
    print(f"  invented recordings: {'on' if on else 'off'}")


TIP = "select_hint_seen"


def tip_dismissed() -> bool:
    return f'name="{TIP}" value="true"' in settings()


def dismiss_tip(on: bool) -> None:
    """Flip the select tip's flag in place, with the app stopped.

    In place, not rewritten like the diag file: this one holds every setting
    the phone's owner has made. A flag that was never written needs nothing -
    absent means the tip shows.
    """
    old, new = ("false", "true") if on else ("true", "false")
    shell(f"am force-stop {PKG}")
    settings()  # put right first, if the stop left half of it
    shell(
        f"run-as {PKG} sed -i "
        f"'s/name=\"{TIP}\" value=\"{old}\"/name=\"{TIP}\" value=\"{new}\"/' "
        "shared_prefs/jemrec.xml"
    )
    print(f"  select tip: {'dismissed' if on else 'showing'}")


# The look and its light or dark, as Settings > Theme keeps them (Looks):
# each shot is of one look following the phone, whatever the phone's owner
# picked - with Deck and Dark picked, every light shot came out Deck and
# dark. The app tells Android its light or dark as it starts, so the phone's
# night mode decides again.
LOOK_KEYS = ("look", "light_dark")


def settings() -> str:
    """JemRec's settings file, whole. A process stopped while it writes the
    file leaves half of it, and the whole one beside it, which Android puts
    back as the app next starts: so that is what is done here. Just after an
    install Android started JemRec four times in three seconds, each stopped
    by this script (the Honor, 2027-01-02): the file was read in halves, the
    look was not written, and light/home.png was shot dark."""
    prefs = ""
    for attempt in range(4):
        if attempt:
            shell(f"am start -n {PKG}/.MainActivity")
            time.sleep(3)
            shell(f"am force-stop {PKG}")
            time.sleep(1)
        prefs = shell(f"run-as {PKG} cat shared_prefs/jemrec.xml")
        if "</map>" in prefs:
            break
    return prefs


def set_look(look: str, light_dark: str = "PHONE") -> None:
    """Write the look's two settings, with the app stopped: replaced where
    the owner has them, added where they have never been written - Deck
    has to be written, where Memo, the default, could be left absent. The
    file holds every setting the owner has made, so it is read whole and
    written back with only these two changed."""
    shell(f"am force-stop {PKG}")
    prefs = settings()
    if "</map>" not in prefs:
        print("    !! no settings file to write the look into")
        return
    for key, value in (("look", look), ("light_dark", light_dark)):
        line = f'<string name="{key}">{value}</string>'
        if re.search(rf'<string name="{key}">[A-Z_]*</string>', prefs):
            prefs = re.sub(rf'<string name="{key}">[A-Z_]*</string>', line, prefs)
        else:
            prefs = prefs.replace("</map>", f"    {line}\n</map>")
    subprocess.run(
        # The copy Android keeps while it writes goes too: left by a stop, it
        # would be put back over this as the app starts.
        ["adb", "-s", DEV, "shell",
         f"run-as {PKG} sh -c 'cat > shared_prefs/jemrec.xml && rm -f shared_prefs/jemrec.xml.bak'"],
        input=prefs, text=True, check=True,
    )


def look_is(look: str) -> bool:
    """Whether the settings file says [look] now, following the phone's light
    or dark - checked with the app
    stopped, just before it starts: a process started between set_look's
    read and write (the keep-alive job, a call) could write its own copy of
    the file back over it."""
    prefs = shell(f"run-as {PKG} cat shared_prefs/jemrec.xml")
    return all(f'<string name="{key}">{value}</string>' in prefs for key, value in zip(LOOK_KEYS, (look, "PHONE")))


def night_mode() -> str:
    """The phone's own night mode, as `cmd uimode night` says it, to put
    back: the shoot sets it for each theme, and ended by setting it to yes
    whatever it had been."""
    said = re.search(r"Night mode: (\w+)", shell("cmd uimode night"))
    return said.group(1) if said else "unknown"


def owners_look() -> dict:
    """The look and light or dark the phone's owner keeps, to put back."""
    prefs = settings()
    was = {}
    for key in LOOK_KEYS:
        found = re.search(rf'name="{key}">([A-Z_]+)<', prefs)
        if found:
            was[key] = found.group(1)
    print(f"  the owner's look: {was or 'the default'}")
    return was


def screen() -> str:
    """The screen as uiautomator sees it, as this dump saw it: the file is
    removed first, since a dump that fails leaves the last one's in place,
    and a tap aimed by an older screen lands where a node used to be
    (emulator_checks' dump_screen, 1.14's review rounds 22 and 23), and
    in /data/local/tmp, as there: not in the phone's storage, the owner's
    own. Tried three times; then "", said as such - the readers here look
    for a node to tap or a tab picked, so a screen not read finds
    neither."""
    said = ""
    for attempt in range(3):
        if attempt:
            time.sleep(0.5)
        said, answered, xml = shell(
            "rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml 2>&1; "
            f"echo {DUMP_SPLIT}; cat /data/local/tmp/ui.xml 2>/dev/null"
        ).partition(DUMP_SPLIT)
        if "<hierarchy" in xml:
            return xml.strip()
        said = " ".join(said.split())[:200] or (
            "uiautomator said nothing" if answered else "adb's shell gave no answer"
        )
    print(f"    !! the screen not read in 3 tries: {said}")
    return ""


DUMP_SPLIT = "jemrec_dump_ends_here"  # between what uiautomator said and the file


def selected(label: str) -> bool:
    """Whether the node carrying exactly this text or description is
    selected, or the node round it - a tab. Round it: the looks' tabs are
    rows holding their name, and the name's own node is never the selected
    one - asked of it, the Calls tab never opened, in every look."""
    import xml.etree.ElementTree as ET

    try:
        root = ET.fromstring(screen())
    except ET.ParseError:
        return False
    parent = {child: node for node in root.iter() for child in node}
    for node in root.iter("node"):
        if any((node.get(a) or "").lower() == label.lower() for a in ("text", "content-desc")):
            while node is not None:
                if node.get("selected") == "true":
                    return True
                node = parent.get(node)
            return False
    return False


# Android's names for it: their icons, one dropping in, and the panel of them
# pulled down.
NO_NOTIFICATIONS = ("notification-icons", "notification-peek", "statusbar-expansion")


def status_bar(clean: bool) -> None:
    """A fixed clock and full bars, so the shots do not date themselves.

    Best effort: some ROMs ignore demo mode entirely, and a real status bar is a
    cosmetic problem, not a reason to stop. MagicOS does, so the icons of the
    phone's own notifications are hidden with Android's switch for it, which
    leaves the notifications be: Gmail's was in every shot of 2026-12-22.
    With the same switch the notifications cannot be pulled down over a shot,
    nor one drop in from the top: see grab().
    """
    flag = "cmd statusbar send-disable-flag " + (" ".join(NO_NOTIFICATIONS) if clean else "none")
    sent = subprocess.run(["adb", "-s", DEV, "shell", flag], capture_output=True).returncode == 0
    if not clean and not sent:
        print(f"  !! the phone's notifications are still held back; with it connected: adb shell {flag}")
    if clean:
        shell("settings put global sysui_demo_allowed 1")
        for command in (
            "command enter",
            "command clock -e hhmm -e 0900",
            "command battery -e level -e 100 -e plugged -e false",
            "command network -e wifi -e show -e level -e 4",
            "command network -e mobile -e show -e datatype -e false -e level -e 4",
            "command notifications -e visible -e false",
        ):
            shell(f"am broadcast -a com.android.systemui.demo -e {command}")
    else:
        shell("am broadcast -a com.android.systemui.demo -e command exit")


# The shots not taken, said again at the end.
MISSED = []


def in_front() -> bool:
    """Whether the window on top is JemRec's own."""
    return f" {PKG}/" in shell("dumpsys window | grep mCurrentFocus")


def grab(path: pathlib.Path) -> None:
    """The screen into [path], only with JemRec on top before and after. The
    phone's notifications were down over one shot (2027-01-02), with a real
    person's name and photo, and it went into the README's copy and F-Droid's
    too; only looking at it caught that, before it was committed."""
    path.parent.mkdir(parents=True, exist_ok=True)
    ours = in_front()
    png = subprocess.run(
        ["adb", "-s", DEV, "exec-out", "screencap", "-p"], capture_output=True
    ).stdout if ours else b""
    if not ours or not in_front():
        MISSED.append(str(path.relative_to(ROOT)))
        print(f"    !! JemRec was not on top; {MISSED[-1]} is unchanged")
        return
    path.write_bytes(png)
    print(f"    {path.relative_to(ROOT)}  {len(png) // 1024} kB")


def centre(label: str, exact: bool = False, text_only: bool = False):
    """Where the node carrying this text or description is, or None.

    By substring unless `exact`: the Calls tab has to be asked for exactly,
    or the favourites chip - "Only calls with favourite contacts" - answers.
    `text_only` asks the text alone: a call's photo carries the caller's name
    as its description (Avatars.kt) and comes first in the dump, and a tap on
    the photo selects the call where a tap on the name opens its player - all
    six home.png were the list in selection mode (2026-12-05, the Honor).
    """
    box = bounds(label, exact, text_only)
    return ((box[0] + box[2]) // 2, (box[1] + box[3]) // 2) if box else None


def bounds(label: str, exact: bool = False, text_only: bool = False):
    """The box (left, top, right, bottom) of the node carrying this text or
    description, or None - as centre() finds it."""
    xml = screen()
    # Node by node: one regex over the whole dump lets a node's empty text=""
    # swallow the next node's content-desc, which is the only thing the gear
    # carries.
    for node in xml.split("<node")[1:]:
        box = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if not box:
            continue
        which = r'text' if text_only else r'(?:text|content-desc)'
        labels = [l for l in re.findall(which + r'="([^"]*)"', node) if l]
        if any(label.lower() == l.lower() if exact else label.lower() in l.lower() for l in labels):
            return tuple(map(int, box.groups()))
    return None


# The invented call the list shows playing: the first, whose stand-in is a
# silent file that really plays (DemoRecordings), so its player opens with its
# waveform - one waveform, in the list only.
PLAYING = "Olivia Bennett"


def play_first() -> None:
    """The first call opened in its player, paused two fifths of the way in."""
    if not tap(PLAYING, "the first recording", text_only=True):
        return
    box = bounds("Position in the recording")
    if not box:
        print("    !! no waveform under the first recording; home.png shows none")
        return
    x = box[0] + (box[2] - box[0]) * 2 // 5
    shell(f"input tap {x} {(box[1] + box[3]) // 2}")
    time.sleep(1)
    # Paused, so the time under it is the time tapped.
    tap(PLAYING, "the first recording, to pause it", text_only=True)


def tap(label: str, what: str, exact: bool = False, text_only: bool = False) -> bool:
    point = centre(label, exact, text_only)
    if not point:
        print(f"    !! could not find {what} ({label!r})")
        return False
    shell(f"input tap {point[0]} {point[1]}")
    time.sleep(2)
    return True


def scroll_to(label: str) -> bool:
    """Drag the screen up until a node with exactly this text is on it -
    not a fixed distance: one swipe stopped being enough the day Settings
    gained a card. Each move at a place given (`input motionevent`), not
    `input swipe`, which places its moves by the clock: an app that stalled
    a second got its press, one small move and the release, under the
    touch slop (emulator_checks.py's drag, 2026-12-09). Still for 200 ms
    and a move at the same place before the release, so no fling (drag):
    more drags than swipes before."""
    for _ in range(10):
        if centre(label, exact=True):
            return True
        shell("; ".join(["input motionevent DOWN 628 2000"]
                        + [f"input motionevent MOVE 628 {2000 - 1100 * i // 3}" for i in (1, 2, 3)]
                        + ["sleep 0.2", "input motionevent MOVE 628 900", "input motionevent UP 628 900"]))
        time.sleep(1)
    return bool(centre(label, exact=True))


def put_settings_file() -> None:
    """SETTINGS_FILE in the phone's Download folder, as JemRec writes one."""
    import json
    import tempfile
    with tempfile.TemporaryDirectory() as folder:
        path = pathlib.Path(folder) / SETTINGS_FILE
        path.write_text(json.dumps(
            {"app": "JemRec", "format": 1, "version": "1.23", "settings": SETTINGS_IN_IT, "by_hand": []}))
        subprocess.run(["adb", "-s", DEV, "push", str(path), "/sdcard/Download/"], check=True, capture_output=True)


def shoot(look: str, theme: str, wanted: set) -> None:
    print(f"  {look}, {theme}")
    set_look(LOOKS[look])
    shell(f"cmd uimode night {THEMES[theme]}")
    time.sleep(1)
    shell(f"am force-stop {PKG}")
    if not look_is(LOOKS[look]):
        print(f"    the look was written over; writing {look} again")
        set_look(LOOKS[look])
        if not look_is(LOOKS[look]):
            MISSED.append(f"{look} {theme}")
            print("    !! the look was not written; nothing shot in it")
            return
    shell(f"am start -n {PKG}/.MainActivity")
    time.sleep(4)

    into = OUT / look / theme
    if "home" in wanted:
        play_first()
        grab(into / "home.png")
        # Folded away again: the Calls tab would show the same player under
        # the same call.
        tap("Collapse player", "the player's chevron")

    # The Calls tab, with the invented call log behind the invented list.
    # Checked, not assumed: once the tap landed while the header was still
    # settling, missed the tab, and calls.png was the Recordings tab again.
    # Asked of the tab itself: the check was a time chip only the Recordings
    # list had, and those chips went - it passed whichever tab was open.
    for _ in range(3 if "calls" in wanted else 0):
        if not tap("Calls", "the calls tab", exact=True):
            break
        time.sleep(1)
        if selected("Calls"):
            grab(into / "calls.png")
            tap("Recordings", "the recordings tab", exact=True)
            break
    else:
        if "calls" in wanted:
            print("    !! the calls tab never opened; calls.png is unchanged")

    if not wanted & {"settings", "answering", "theme", "whenoff", "transfer", "selftest"}:
        return
    if not tap("Settings", "the settings gear"):
        return
    if "settings" in wanted:
        grab(into / "settings.png")

    # The answering machine's own screen: real, as the phone has it - the
    # greeting's length and the test results are this phone's.
    if "answering" in wanted and tap("Answering machine", "the answering machine row", exact=True):
        grab(into / "answering.png")
        shell("input keyevent KEYCODE_BACK")
        time.sleep(1)

    # Settings > Theme: the look's own preview over the looks to choose.
    if "theme" in wanted and scroll_to("Theme") and tap("Theme", "the theme row", exact=True):
        grab(into / "theme.png")
        shell("input keyevent KEYCODE_BACK")
        time.sleep(1)

    # Settings > When JemRec is off, below Theme: the choice as this phone has
    # it, as the answering machine's screen is.
    if "whenoff" in wanted and scroll_to("When JemRec is off") \
            and tap("When JemRec is off", "the when-off row", exact=True):
        grab(into / "whenoff.png")
        shell("input keyevent KEYCODE_BACK")
        time.sleep(1)

    # Settings > Export or import settings, with a file picked: what it would
    # change on this phone, as this phone has it. Cancelled, so it changes
    # nothing.
    if "transfer" in wanted and scroll_to("Export or import settings") \
            and tap("Export or import settings", "the export or import row", exact=True):
        put_settings_file()
        try:
            if tap("Import settings", "the import row", exact=True) \
                    and tap(SETTINGS_FILE, "the file in Android's picker", text_only=True):
                if centre("Cancel", exact=True) or scroll_to("Cancel"):
                    grab(into / "transfer.png")
                    tap("Cancel", "Cancel", exact=True)
                else:
                    print("    !! the file's changes never showed; transfer.png is unchanged")
        finally:
            shell(f"rm -f /sdcard/Download/{SETTINGS_FILE}")
        shell("input keyevent KEYCODE_BACK")
        time.sleep(1)

    # Diagnostics is its own screen, the last row of Settings: open it, run
    # the test, and let the screen's own auto-scroll bring the answer into
    # view.
    if "selftest" in wanted and scroll_to("Diagnostics") and tap("Diagnostics", "the diagnostics row", exact=True) \
            and tap("Self-test", "the self-test button"):
        time.sleep(6)
        grab(into / "selftest.png")
        shell("input keyevent KEYCODE_BACK")
        time.sleep(1)
    shell("input keyevent KEYCODE_BACK")
    time.sleep(1)


def thumbnails() -> None:
    """The copies the README and the site point at, scaled to page width:
    docs/screenshots/<look>/<screen>.png, and <screen>-dark.png."""
    from PIL import Image

    for look in LOOKS:
        for theme in THEMES:
            for name in SCREENS:
                source = OUT / look / theme / f"{name}.png"
                if not source.exists():
                    continue
                suffix = "" if theme == "light" else "-dark"
                target = OUT / look / f"{name}{suffix}.png"
                image = Image.open(source)
                height = round(image.height * README_WIDTH / image.width)
                image.resize((README_WIDTH, height), Image.LANCZOS).save(target)
                print(f"    {target.relative_to(ROOT)}  {target.stat().st_size // 1024} kB")


def listing() -> None:
    """The F-Droid copies: full resolution, from the shots above, under the
    names F-Droid already has (see LISTING_ORDER). Every name gets a picture,
    or the old one F-Droid holds under it stays on the page."""
    import shutil

    names = [name for name, *_ in LISTING_ORDER]
    if names != sorted(names):
        sys.exit("LISTING_ORDER is not in file-name order: F-Droid would show it shuffled")
    missing = [f"{look}/{theme}/{screen}" for _, look, theme, screen in LISTING_ORDER
               if not (OUT / look / theme / f"{screen}.png").exists()]
    if missing:
        sys.exit(f"no shot to list for {', '.join(missing)}: shoot those first")
    LISTING.mkdir(parents=True, exist_ok=True)
    for old in LISTING.glob("*.png"):
        if old.name not in names:
            sys.exit(f"{old.name} is not in LISTING_ORDER: F-Droid keeps every name it is given")
    for name, look, theme, screen in LISTING_ORDER:
        target = LISTING / name
        shutil.copyfile(OUT / look / theme / f"{screen}.png", target)
        print(f"    {target.relative_to(ROOT)}  {look} {theme} {screen}  {target.stat().st_size // 1024} kB")


if __name__ == "__main__":
    # `--listing` rebuilds the README and F-Droid copies from the full-size
    # shots already on disk, with no phone attached.
    if sys.argv[1:] == ["--listing"]:
        thumbnails()
        listing()
        sys.exit()

    asked = sys.argv[1:]
    # Refused before the phone is touched: `--help` shot every screen instead,
    # over pictures nobody meant to change (2026-12-21).
    unknown = [a for a in asked if a not in {*LOOKS, *THEMES, *SCREENS}]
    if unknown:
        sys.exit(f"not a look, a theme or a screen: {' '.join(unknown)}\n{__doc__[__doc__.index('Run from anywhere'):]}")
    looks = [a for a in asked if a in LOOKS] or list(LOOKS)
    themes = [a for a in asked if a in THEMES] or list(THEMES)
    wanted = {a for a in asked if a in SCREENS} or set(SCREENS)
    looked = owners_look()
    night = night_mode()
    print(f"  the phone's night mode: {night}")
    demo(True)
    dismissed = tip_dismissed()
    if dismissed:
        dismiss_tip(False)
    status_bar(True)
    try:
        for look in looks:
            for theme in themes:
                shoot(look, theme, wanted)
    finally:
        status_bar(False)
        demo(False)
        # Leave the phone as its owner keeps it.
        if night in ("yes", "no", "auto"):
            shell(f"cmd uimode night {night}")
        else:
            print(f"  !! the phone's night mode was {night}: set it back by hand")
        shell(f"am force-stop {PKG}")
        if dismissed:
            dismiss_tip(True)
        set_look(looked.get("look", "MEMO"), looked.get("light_dark", "PHONE"))
    thumbnails()
    listing()
    if MISSED:
        sys.exit(f"not shot: {', '.join(MISSED)}")
    print("done")
