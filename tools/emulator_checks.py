#!/usr/bin/env python3
"""Release checks on an Android emulator: real call handling, end to end.

    python3 tools/emulator_checks.py --changed [BASE] | --core | --full | --files LIST
                                     [--narrow FILE=tags:reason] [--avds a,b] [--apk PATH] [--no-retry] [--no-skip]
    python3 tools/emulator_checks.py --avds jemrec-api33,jemrec-api36 [--apk PATH]
                                     [--only a,b] [--no-retry] [--no-skip]
    python3 tools/emulator_checks.py [--serial emulator-5554] [--apk PATH]
                                     [--only a,b] [--no-retry] [--no-skip]

--changed takes the core checks (CORE) and those tagged for the files changed
since BASE (origin/main; TAGS, FILE_TAGS), on the Android 12 and 17 AVDs - and
nothing for a file that reaches neither the APK nor a check (the docs, the
site, the store's texts, GitHub's forms, the unit tests): a change of those
alone runs nothing, and --changed says so before it builds; for
a platform tag (PLATFORM_TAGS), all of them on 16, the core and
version-specific ones (VERSIONED) on 12 and 17, and the core and those whose
path changes there on 13, 14 and 15; a build file, or a file no pattern maps,
takes every check that way, and an SDK change every check on all six. --core the core checks alone, --full every check on all
six (the weekly run), --files the pick for the files listed. A core check
whose every assertion the run's others make (COVERED_BY) is left out of that
run - but not where a change to this script reaches it or them (uncovered).
A change to this script runs the checks whose code it changed (code_keys:
each check's own, every helper it reaches, and what every check runs inside,
ENV_ROOTS), on every version as above where one of them is VERSIONED, and on
12 as well as 16 whatever its path. --narrow gives a file fewer of its tags
where its change is smaller than they are, with the reason, said again at the
run's end (narrowed). Each AVD
runs its own checks, the longest first. A check that passed on an AVD
this script booted, with the same APK (apk_key), code and image
(image_key), and never failed on them, is not run there again, and said
(PASSES, passed_already); --full and --no-skip run every check picked.
Where more than two AVDs have checks left, those whose code passed nowhere
yet run first on two of them, and a failure there ends the run
(first_stage). --avds boots each
AVD named from nothing (EMULATOR_FLAGS: -no-snapshot, 4 GB, no boot
animation, no cameras, no window, no crash-report question), with --wipe its
data wiped too, two at a time, checks it, shuts it down, and ends with a line
for each; --serial checks an emulator already up. Each run keeps a folder of
its own in app/build/emulator-checks: the output, the logcat and the radio
log, and each failed try's evidence.

Builds and installs the shrunk build (./gradlew :app:assembleShrunk, which
redoes only what changed; --apk installs another instead) - the debug build
through R8 with the release's rules, not debuggable, so what runs here is
what R8 makes for a release (issue #69: the debug build is not shrunk, and a
constructor R8 removed failed every one-time work in the release without one
check seeing it) - sets JemRec up from nothing, and runs simulated calls
through the real app and daemon, checking what each one leaves behind:

  ringing     an outgoing call is saved from its answer to its end, exactly
  ringing-gap  the same when nothing is captured until the call is
              answered, as over Wi-Fi Calling on a Pixel (issue #40)
  unanswered  an outgoing call nobody answered is not saved
  incoming    an incoming call is saved from its answer to its end, exactly
  after-call-status  the Calls tab's reading of a recorded call, from the
              call log's row to the save, 150 ms after each reading:
              "Recorded, not saved yet" (read once at least) or the
              recording, never "Not recorded" or
              "Recording deleted" (1.16.1: the recorder lists the file it
              is writing, and the tab reads the recorder and the ledger
              before the recordings)
  rules       with Other numbers off, a stranger's call is never recorded
  succession  a contact's call that rings inside the daemon's end check of a
              stranger's call is kept, and is incoming (the 0.14.1 daemon fix)
  caller-id   a number in no contact is named as the call log names it
              (issue #30)
  number-names  with the phone number in file names, a contact dialled
              without the country code is named by the number with it, not
              by the contact (issue #71); and a call whose row in the call
              log says it was made in Ukraine is named in Ukraine's code,
              though the emulator's network says US
  self-test   PASS, with exact call tracking on
  answering   the answering machine answers a stranger after its delay, plays
              the greeting, and saves the message marked as one, with the
              microphone given back at the end
  greeting-hangup  a caller who hangs up during the greeting: only what they
              said over it is kept (on a phone, silence leaves nothing)
  call-back   Call back on JemRec's own Missed call, tapped in the shade,
              opens the phone app with the number, nothing dialled
  message-recorder-lost  the recorder killed while the machine takes a
              message: the call's own service hangs up that call, its file
              is saved as a message, the recorder started again gives back
              its mute
  answer-rules  with Other numbers off, a stranger's call rings on unanswered
  answer-strangers  with Numbers not in your contacts at once, a stranger is
              answered as the phone rings, JemRec's process up or not; a
              contact, a number called before and, with the call log taken
              back, a stranger ring the usual delay (1.20)
  answer-after-call  a call that rings as the one before ends, the user's or
              a message, is answered; picked up by hand as a message ends,
              the microphone is open (1.20)
  answer-during-voip  a phone call ringing over a messenger or meeting call
              rings on unanswered (a stand-in call from shellserver/probe,
              built here if need be)
  answer-after-emergency  a day after a call to an emergency number - the
              pause set as the call tracker sets it, no such number dialled -
              a caller rings on unanswered
  answer-takeover-ask-first  in Ask first, taking over a call the machine
              answered keeps what was said as the message, and asks before
              recording the rest
  test-call-wifi  the answering machine's test call, armed as the screen
              arms it, answered with the check tone and the greeting, and
              Telecom's list read mid-greeting for the call's Wi-Fi mark;
              the Calls tab reads it "Recorded, not saved yet" until it
              reads "Answering machine test", never "Not recorded" (1.16.1)
  greeting-moves  the call moving under its greeting, as a handover to
              Wi-Fi takes communication mode: from Android 14 the greeting
              stops and plays again on each path; on 13 a cut, played again;
              on 12 it plays on; never a hang-up
  greeting-file  an MP3 chosen in Android's own picker, JemRec's process
              ended under it, is the greeting: whole, at its speed and
              pitch, and played whole into a call; a file that is no sound
              and a picker left with Back change nothing; with the beep off
              a call's greeting is shorter by the beep alone, its message
              kept; and nine formats are read whole (1.22)
  app-call    another app's call through Telecom, as Google Meet's are (a
              stand-in from the debug build) is not taken for a phone call; a
              contact's phone call rung in over it is recorded, exactly, and
              ends where it is hung up though the app's call goes on; and the
              app's call, in the call log, is not counted as a missed recording
  mode-switch  a phone call whose audio mode turns "communication" in the
              middle (the stand-in call takes it, playing a tone) is
              recorded through the mixer from then, the tone in its copy, and
              through the call capture again once the mode is back; it is
              saved exactly, and Diagnostics' Copy a report says each way.
              Before Android 14, where there is no copy, it stays on the
              call capture
  app-call-in-front  the stand-in app call placed over a phone call being
              recorded, as a Meet call taken with the phone call on hold:
              its "communication" mode keeps the phone call on the call
              capture, so the app's call is not recorded with it
  app-call-ringing  the stand-in app's call ringing over a phone call put on
              the mixer mid-call leaves it there: Telecom's yes for the
              ringing app answered by its list (Android 14 and later)
  app-call-not-listed  an app's incoming call that failed to connect, Telecom
              saying yes for it from then on with nothing listed: a phone
              call turned "communication" goes to the mixer, the yes answered
              by the call tracker with exact call tracking on, by the list
              with the stand-in's account kept from trackers and with
              tracking off (Android 15 and later; booted afresh after)
  messenger-recorder-lost  the recorder ended in the middle of a messenger
              call (a stand-in app named as Telegram's telegram.org build,
              built here with javac and d8, holding a call as a messenger
              does) and brought back by the call's own watch: both parts
              saved as one call, told once; and a call ended while its
              recorder is down ended from the audio mode (1.5 s out), what
              the recorder left saved as a part (Android 14 and later)
  quality     three Quality choices, each the rate the recorder starts the
              next call at, and a new recorder taking the choice from its
              environment
  mono-capture  Phone calls in mono switched on as a person does: the next
              call recorded by the call capture in mono, as long as the call,
              with sound, said so in its report, the self-test refused while
              it records and passing in mono after, a new recorder taking
              mono from its environment; switched off, the next call in
              stereo again (issue #145)
  side-capture  a greeting take on the recorder ended by a call that rings
              in and is answered during it, its microphone let go before the
              call's capture opens and the take kept as far as it got; no
              take during the call; the call saved whole (1.13.1)
  background-playback  a recording played from its row goes on with the
              screen off, called only "Call recording" while the phone is
              locked and by its caller again once unlocked; a call ringing
              in holds it back, and it plays on once the call is over
  both-ears   a recording playing, switched by its setting from both sides
              in both ears to each in its own ear and back, opens again
              each time from where it was; and its sound stalled 0.8 s
              (the app stopped), the playhead falls behind the clock by the
              stall, not running on ahead of the sound
  raise-to-listen  a recording playing from its row moves to the earpiece
              as the proximity sensor reads near - voice-call audio, the
              screen covered and its lock held, the audio mode left normal
              (the recorder's rule for a messenger call needs it changed) -
              and back to the loudspeaker, playing
              on, as it reads far; the player's button moves it too, and
              with Earpiece in Settings a recording opens there (the debug
              build acts as if the emulator had an earpiece); each move
              opens it again within 50 ms of where the sound was - raised,
              lowered, or paused, moved and played on
  one-window  JemRec is one window by its own ways in and the tile's long
              press; a folder picker is kept by the launcher and finished by
              JemRec's way in
  process-death  the app's process ended in the background (`am kill`):
              JemRec comes back on the screen and the home tab it was left on
  settings-file  every setting that travels but the messenger apps to a file
              and back, through Android's own save and open screens with JemRec's process
              ended under each: the people of Whose calls to record found
              again by their numbers, what no file may touch left alone, and
              the recorder told of all of it (1.23)
  language    JemRec's language changed to Ukrainian in the middle of a
              recorded call, and back to English with JemRec not running:
              the call saved whole, its notifications, the channels and the
              screens in the language of now (1.25); then home's header in
              each other language, by a phone that gets it (1.26); from 13
              JemRec's own language, on 12 the phone's
  right-to-left  JemRec in Hebrew: Settings' button on the left, a caller's
              number whole in the notification after a call, and a tap three
              quarters along the waveform from its left end plays from three
              quarters of the call (1.28)
  recently-deleted  a recording deleted is brought back by Restore all in
              Recently deleted; deleted again, Delete all for good removes
              it, from Android's own trash as well, its file with it
  recently-deleted-folder  the same in a folder picked in Settings through
              Android's own picker, where a deleted recording waits renamed
              in its folder (issue #51: Android 17 reports that file under
              its old name); one there whose 30 days are up is removed by
              the daily pass; and a name already taken, in Recordings/JemRec
              and in the folder: Android's provider makes another and the
              save says which; the same name trashed in both has a row each,
              Restore all brings back each, Delete all for good leaves
              neither
  looks       the app, started again in Deck (dark), Multitrack and Memo,
              opens in each, its own header drawn
  reinstall   a message, kept from its row, is a kept message again once the
              app is uninstalled and installed again and the empty list's
              Allow is answered in Android's own dialog: the marks are read
              back from the recording's own tags
  cable       a USB cable in or out wakes the app from the daemon; a recorder
              that lives through it is left alone, and one killed meanwhile
              (as unplugging an Honor from a computer does, three seconds
              later) is started again, with Wireless debugging switched off
              and on - the port is the emulator's own simulated one
  usb-debugging  USB debugging switched off, as an Honor's Settings app does
              whenever Developer options is shown, wakes the app, which
              switches it back on and has the recorder answering again
  hide-developer-options  When JemRec is off set to Hide Developer options:
              off takes Developer options and Wireless debugging off and keeps
              the recorder; on puts them back
  debugging-off  set to Turn all debugging off: off has the recorder switch
              Wireless and USB debugging off and go, adb with it; on puts all
              of it back and starts the recorder again
  off-after-call  Turn all debugging off during a call: the recorder
              switches it off once the call ends, and a USB debugging the
              user then switches on stays on - also where the app cannot
              read it; a recorder lost while it waits leaves its off to the
              app where it reads on, and the off undone where it cannot
  off-just-left  Off from the background, JemRec 20 s off the screen and
              no call up: the process lives (the call service is not sent
              to the foreground, which Android refused)
  off-reminder  "JemRec is still off", with the hour cut to seconds: it
              comes, once, and its Turn on in the shade has JemRec on again
              and a call recorded; on before its time, or with Remind me
              off, nothing comes; with JemRec's process ended and in Doze it
              waits, and comes after; force-stopped, at the next start; the
              phone restarted, after it
  adbd-stopped  a revive that finds adbd stopped with both debugging switches
              on, as an Honor's restart left it, switches Wireless debugging
              off and on and has the recorder back
  allow-this-wifi  on a Wi-Fi Android has not allowed, the header's tap puts
              Android's question up, and after Allow the recorder is back
  framework-restart-reads  Android's framework stopped for 25 s under a
              recorder recording a call, its services gone: every read the
              recorder makes then is unknown, nothing written for it - no
              "could not turn USB debugging back on"; what `settings get`,
              `cmd appops get`, `dumpsys` and `content query` give then,
              printed. The recorder closes the call's recording - saved -
              and once Android is back starts a fresh recorder with the
              settings it had (a quality sent after its launch), which
              records the next call; whether the radio kept the call, the
              fresh recorder joined it, and what Android's call log made of
              it, said (1.16.1)
  framework-restart-message  Android's framework stopped for 25 s while the
              answering machine takes a message: the recorder lives through
              it, the message is saved, and the fresh recorder mutes the
              microphone and hangs the call up (1.16.1)
  framework-restart-own-call  the same, and a call placed as Android comes
              back: the fresh recorder leaves it alone, its microphone on
              (1.17)
  refused-grant  setup's last step on a phone that refuses its grant, as an
              OPPO, OnePlus or realme does with Disable system optimization
              off (faked, issues #61, #64): it is told that switch and is not
              set up; with no ADB session it is told that, not sent to a
              switch; Try again without the fake grants, read back from the
              package's own record
  listener-grant  notification access for the app's listener, taken away
              and granted again by the recorder with the app's ADB session
              closed, as Show who called and Hide the debugging
              notification ask for it
  keep-paired  Keep JemRec paired turns Android's pairing timeout off,
              keeps the old value in the recorder's own file and puts it
              back from there; a timeout off by hand is left alone
  pairing-card  a pairing code that is not six digits, twenty times running:
              the pairing card ends on what was wrong, with the field for
              the next code, and not on "Pairing…"
  start-without-wifi  on Wi-Fi, a revive has adbd open its classic port,
              5555; with Wi-Fi off, Turn all debugging off and back on has
              the recorder started over that port; switched off, the port is
              closed again on Wi-Fi - or left open where that revive came
              over the port itself; and first, on a Wi-Fi Android has not
              allowed, no asking again after Cancel
  new-messengers  imo, imo HD, imo Lite, Messenger, Google Voice, Zoom,
              WeChat, Jitsi Meet, Microsoft Teams, and Telegram from telegram.org and Telegram Beta -
              stand-ins of their package names, built here - are visible to
              JemRec (Android's own list of what each app may see: the
              manifest's <queries>, issue #93) and, from Android 14, listed
              in Settings by name, Zoom with its line on why a recording may
              fail; a
              stand-in call as imo, Jitsi Meet and Teams is recorded, each
              with its tag, and one played
              as media and one that never sets the audio mode are not, with
              Copy a report saying why
  newest-version  Settings' About shows the installed version, as the
              package says it, and Newest version hands GitHub's newest
              release to the browser (discussion #91)
  opus-valid  a call's recording is a valid Ogg Opus stream by RFC 7845 (its
              page positions and last-page mark), and so is every recording
              in the folder after the pass over ones saved before 1.2
  ask-button  Ask first's button over a call, "display over other apps"
              allowed by the recorder: dragged and kept there, Record records
              the call; its cross is Not now, after which Record on the call's
              own notification still records; shown over a call answered on a
              PIN-locked phone, not while it rings nor on the lock screen
              itself. With the permission taken back the question is a banner,
              which the power key makes a window over the call's screen: a
              tap outside its dialog gives the call's screen back, unanswered
              - on Android 14's first release, which refuses SystemUI that
              window, the refusal read from Android's log and the question
              still posted
  notifications-off  notifications taken back after setup leave home and the
              recordings there with a notice; in Ask first the header says
              no call can be recorded (Android 13 and later); full-screen
              notifications taken away are said in Ask first, Turn on
              opening their page (Android 14 and later)
  folder-lost  a picked folder deleted: the next call is saved in the standard
              folder, a notification says so, and home says the folder is lost
  stopped-early  the recorder ended mid-call: brought back while the call is
              up by the call's own watch, said in the call's notification,
              both parts saved and neither said to have stopped early;
              brought back during an incoming call, joining it, both parts
              saved incoming; lost unnoticed just before a hang-up and
              a redial a second after the call's mode goes normal - two calls, the first's
              file a part; and with
              Wi-Fi off, not brought back - the call's end read from the
              audio mode at once, its notification gone after the call, and
              the recording said to have stopped early
  power-cut   the emulator killed 16 to 21 s into a recorded call and booted
              cold, as a battery that dies does: the file's synced part saved
              once at the next start, within 8 s of the cut, no empty packet
              written, the zeros the 17 image keeps passed over
  killed-mid-save  the app's process killed while it saves a call - a second
              into the transfer, written but not published, published but
              the recorder's copy not yet deleted (held there by the debug
              build), and ending itself straight after the save journal's
              writes - in the standard folder and in a picked one: the
              recorder keeps its copy, nothing half written shows in the
              standard folder, and opening JemRec saves the call whole,
              once, under its own name, nothing left pending
  early-end   the recorder's encoder ended mid-call, its write failing on a
              full phone, with exact call tracking off: the call's
              notification says so during the call, the recorder names the
              file with what it missed, and the app says it stopped early
              from that alone; a message's recording ended the same way is
              hung up on at once
  doze        the phone put in Doze by Android's own test command: a call is
              recorded and saved at once, and the recorder ended, a kick
              brings it back
  battery-restricted  on battery, JemRec's uid idle: a call is recorded
              and saved at once with Android's Battery set to Restricted
              for JemRec and in the restricted standby bucket, each with
              exact call tracking on and off - but for Restricted with
              tracking off, where Android refuses the recorder's wake and
              the call is saved once JemRec opens, home and a notification
              saying why; in Ask first there nothing is asked or recorded,
              the header saying so; under Restricted the keep-alive's jobs
              held, as JobScheduler says; in the restricted bucket a kick
              brings an ended recorder back
  audio-server-restart  the audio server ended mid-call, and the recording
              goes on: Android's AudioRecord restores itself, or the
              recorder makes its capture anew; the call's 800 levels are
              worked out and kept as it is saved, the sound after the
              restart in them
  stall-told  the audio server held down mid-call, no read failing: the
              call's notification says the recording stopped, and that it
              goes on once the server does
  background  the daemon's watch for this phone stopping JemRec in the
              background runs and reads the device's own exit records; from
              Android 15, a Force stop's open is read from the app's own
              start record and not taken for the phone's doing
  wifi-back   Wi-Fi coming back starts the recorder within seconds, though
              a kick of the keep-alive waits out a retry a minute or more off

Every call is the emulator's own simulation - nothing leaves the machine -
and the script refuses to touch anything that is not an emulator. It needs a
google_apis image: root, through its su, to read the app's files (the shrunk
build is not debuggable, so run-as refuses), and adb root for the caller-id
check. Run it on each Android
version a release claims; see docs/DEVELOPMENT.md, Tests.

A check that fails is a FAIL: it is not run again on a fresh boot. But a
failure with the signature of one of the emulator's own faults (FAULTS: the
16 and 17 images' radio race, the 16 image's dialled call dropped, the 17
image's audio server crash, the 12 image's radio refusing mobile data after
the framework's restarts, adb lost, an app's save line logcat lost) is put
right on the device, the repair checked, and the check run once more on
that boot (EMU) - or on a fresh boot, where the failed try asked for one
(boot_after_check) - twice, then on a fresh boot, then a FAIL naming the
fault. So is a pass with the audio server's
crash where it may have reached what the check read (audioserver_in_pass,
1.16.1): mid-call, as a call ended with another still up, or with no new
server within a second; a call that pass left up fails the check as a
pass's would. No try starts before the audio server has run 2 s
(SETTLE_S), waited for at most 15 s after the 2 s since the try before;
then the try goes ahead, said.
One during which JemRec crashed or stopped responding - the app, natively
too, or its recorder - fails whatever a try after it does (CRASHED): a rerun
is for the emulator's faults, not the app's. A call a check left up is ended
before the next and fails that check (LEFT_UP), in HISTORY too. Setting JemRec
up, before any check, is tried once more on a fresh boot. An emulator that
ends - crashed, or ended by its own hang detector - is booted afresh and the
check under way run on it, the Mac's crash report named (GONE, LOST). A check
quarantined on an Android version (QUARANTINE) is not run there, and said.
--no-retry names a fault and leaves it, for working on a check. Every check's
tries are kept across runs (HISTORY, ~/.cache/jemrec/emulator-checks.tsv, with
the tree, the seconds, the fault and the message), and every run's summary
says when a full run is due.

Exit status: 0 if no check failed.
"""
# Everything the script loads is loaded here, as it starts (the tests hold it
# to that): a run takes hours, and Homebrew may replace Python under it. On
# 2026-12-11 it did, and with the old version's files gone a check failed at
# its import on two AVDs, and the run at the one its last line needed.
import argparse
import ast
import atexit
import base64
import collections
import contextlib
import datetime
import fcntl
import fnmatch
import glob
import gzip
import hashlib
import html
import json
import math
import os
import queue
import random
import re
import shlex
import shutil
import signal
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import zipfile
from xml.etree import ElementTree

# And what Python's own modules would load only once used: strptime, a zip's
# file names, a traceback printed (read off a run with python -X importtime).
import _strptime  # noqa: F401
import difflib  # noqa: F401
import encodings.cp437  # noqa: F401
import tokenize  # noqa: F401
import unicodedata  # noqa: F401
try:
    import _colorize  # noqa: F401 - Python 3.13 and later
    import _suggestions  # noqa: F401 - the same
except ImportError:
    pass

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PKG = "com.jemcik.jemrec"
APP_DIR = f"/data/data/{PKG}"
PREFS = "shared_prefs/jemrec.xml"
CONTACT = "5557777"      # made a contact here, as "TestKept"
STRANGER_IN = "5554321"  # rings in; no contact
STRANGER_OUT = "5551234"  # dialled; no contact
# Rings in, and never dialled by any check, so a stranger to *Numbers not in
# your contacts* too. STRANGER_IN was not: an AVD keeps its call log, and a
# call to it there made it a number the user had called (16, 2026-12-19).
NEVER_CALLED = "5557766"
CALLER_ID = ("3034997111", "NIST Radio Station WWV")  # issue #30's call
# Rings in for right_to_left alone: with its plus, which Hebrew's own order put
# at the other end. A number of digits and nothing else reads right without help.
WITH_A_PLUS = "+447700900461"
# A contact, made here as "TestNumbered": a number Android takes for a valid US
# one (libphonenumber's own example), so it can be given its +1.
NUMBERED = ("2015550123", "TestNumbered")
UA_DIALLED = "0501234567"  # a Ukrainian mobile number, as dialled there
USB_GUARD = "jemrec_usb_guard"  # the snapshot usb_debugging comes back to

serial = "emulator-5554"
# The emulator's own serial, for its console (`adb emu`): [serial] is a tcp
# one while a check follows adbd to a port other than 5555 (follow_port).
home_serial = serial


# What an adb command may take, but for an install, a push or a snapshot,
# which take longer (120 s). It was 120 s for every one: once adb hangs,
# every command after it waits its full time, and on the Android 16 AVD,
# 2026-11-29, a check's cleanup and the four checks after it each did
# (adb_lost now ends that after the first).
ADB_TIMEOUT_S = 60
SLOW_ADB_S = 120


def adb(*args, check=False, text=True, input=None, timeout=ADB_TIMEOUT_S):
    if args and args[0] == "emu":
        target = home_serial
    else:
        if _door:
            # While adb follows adbd to another port (follow_port), the way a
            # command would take can be gone: with Start without Wi-Fi on, a
            # revive may move adbd at any moment. One did just after the
            # Allow tap; the check's next read ran on the emulator's own
            # transport, gone, until its time was up, and the cleanup's logcat
            # hung its full 120 s (the Android 12 AVD, 2026-11-28). Every
            # command goes by whichever way answers now.
            wait_for(reach, 30, "adb to the emulator, by either way")
        target = serial
    try:
        r = subprocess.run(["adb", "-s", target, *args], capture_output=True, text=text, input=input,
                           timeout=timeout)
    except subprocess.TimeoutExpired:
        if target != home_serial:
            # A forwarded port's connection that hangs still says "device",
            # and reach() would take it again: dropped, it is connected
            # afresh (the Android 16 AVD, 2026-11-29, a getprop over one hung
            # its full time; inferred: adb's TCP connections have no check of
            # their own that the far end is there).
            try:
                subprocess.run(["adb", "disconnect", target], capture_output=True, timeout=15)
            except subprocess.TimeoutExpired:
                pass
        raise
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)}: {r.stderr or r.stdout}")
    return r.stdout if text else r.stdout


def sh(command):
    return adb("shell", command)


def wait_for(predicate, timeout, what, step=0.5):
    """[predicate] until it gives something, for [timeout] s. A screen not
    read (DumpFailed) is "not yet", for a wait for words to come or to go
    alike; the time up, the message says the last read failed."""
    end = time.monotonic() + timeout
    failed = None
    while time.monotonic() < end:
        try:
            value, failed = predicate(), None
        except DumpFailed as e:
            value, failed = None, e
        if value:
            return value
        time.sleep(step)
    raise TimeoutError(what if failed is None else f"{what} ({failed})")


def log():
    return adb("logcat", "-d", "-s", "JemRec:V", "scrcpy:V")


def wait_log(pattern, timeout, what):
    return wait_for(lambda: re.search(pattern, log()), timeout, what)


# --- refusing anything but an emulator ------------------------------------------

def only_an_emulator():
    # The serial given: a door followed (follow_left_open) is that emulator's
    # own, forwarded by its console.
    qemu = sh("getprop ro.kernel.qemu").strip() or sh("getprop ro.boot.qemu").strip()
    if not home_serial.startswith("emulator-") or qemu != "1":
        sys.exit(f"{home_serial} is not an emulator - these checks place calls; refusing.")


# Every wait capped, as adb's are: a build that hangs would otherwise hold
# the build lock, and stall each run waiting on it, for good.
GRADLE_TIMEOUT_S = 30 * 60  # a cold R8 build with downloads takes minutes
PROBE_TIMEOUT_S = 5 * 60
LOCK_WAIT_S = GRADLE_TIMEOUT_S + 10 * 60  # longer than any one holder may take


@contextlib.contextmanager
def build_lock():
    """Held while a run builds into the tree - the shrunk APK, the stand-in
    call's jar - or copies or pushes what it built. Two runs started
    together, one per AVD, would otherwise build into the same outputs at
    once, or remove a jar the other is pushing: build-probe.sh starts by
    deleting its output. The second waits, and finds the work done."""
    os.makedirs(os.path.join(ROOT, "app", "build"), exist_ok=True)
    path = os.path.join(ROOT, "app", "build", "emulator_checks.lock")
    with open(path, "w") as lock:
        deadline, told = time.monotonic() + LOCK_WAIT_S, False
        while True:
            try:
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                break
            except BlockingIOError:
                if time.monotonic() > deadline:
                    raise TimeoutError(f"waited {LOCK_WAIT_S // 60} min for {path}: "
                                       "another run is building, or stuck holding it")
                if not told:
                    print("waiting for another run's build (the build lock)")
                    told = True
                time.sleep(1)
        yield


# --- setting JemRec up -------------------------------------------------------------

def set_prefs(**values):
    """Set preferences through the app itself (the debug build's diag 'pref'):
    a file written from outside loses to a running app process, which writes
    its own copy back over it."""
    for name, value in values.items():
        if isinstance(value, bool):
            said = diag("pref", "--es", "key", name, "--ez", "bool", str(value).lower())
        elif isinstance(value, int) and -2**31 <= value < 2**31:
            said = diag("pref", "--es", "key", name, "--ei", "int", str(value))
        elif isinstance(value, int):
            said = diag("pref", "--es", "key", name, "--el", "long", str(value))
        elif value is None:
            said = diag("pref", "--es", "key", name)
            assert f"{name} removed" in said, said
            continue
        elif isinstance(value, (set, list, tuple)):
            said = diag("pref", "--es", "key", name, "--es", "set", ",".join(sorted(value)))
        else:
            said = diag("pref", "--es", "key", name, "--es", "value", str(value))
        assert f"{name} = " in said, said


def send_diag(*extra):
    """A broadcast to the debug build's diag receiver, its reply read: am
    says "Broadcast completed" once Android has taken it. On the Android 15
    AVD, 2026-11-30, one never reached Android - no "Broadcasting:" in its
    log - while adb returned, and the wait for its answer timed out with
    nothing to say why: what adb and am said is the failure now."""
    # am's words, Android's: kept apart from the app's answers (LogLinesTest).
    am = adb("shell", "am", "broadcast", "-n", f"{PKG}/.diag.SpikeReceiver", *extra, check=True)
    assert "Broadcast completed" in am, f"the diag broadcast was not taken - am said: {am.strip()[:200] or 'nothing'}"


def diag(op, *extra, wait=60):
    token = diag.token
    sh("logcat -c")
    send_diag("--es", "token", token, "--es", "op", op, *extra)
    wait_log(rf"diag\[{op}\] <<<", wait, f"diag {op}")
    return "\n".join(l for l in log().splitlines() if f"diag[{op}]" in l)


# How long On gets to come back with adb away (TurnOnLater). Its 30 s is
# JobScheduler's to keep, and nothing can be asked meanwhile: on the Android 16
# AVD, 2026-11-05, a retry due after 30 s came after 189 s. Inferred, not
# measured: that a late job is why debugging never came back on there once,
# with 120 s here.
TURN_ON_LATER_S = 300


def diag_cut_off(op, *extra):
    """A diag op that takes adbd down with it - all debugging off, or a
    revive that restarts it for Start without Wi-Fi's port - sent without
    waiting on its reply. The app logs that reply and then switches
    debugging off, and a read of the log that came a moment late waited on
    an adb going with adbd: `adb logcat` hung its full 120 s (the Android 16
    AVD, 2026-10-28). What follows such an op waits for adb itself."""
    try:
        adb("shell", "am", "broadcast", "-n", f"{PKG}/.diag.SpikeReceiver", "--es", "token", diag.token,
            "--es", "op", op, *extra, timeout=15)
    except subprocess.TimeoutExpired:
        pass  # adbd going away under the command is the point


def daemon_pid():
    out = sh("ps -A -o PID,USER,ARGS | grep com.jemcik.jemrec.shell.Main | grep -v grep").split()
    return out[0] if out else None


def recorder_answers():
    """The recorder answering PONG on its loopback port."""
    return "PONG" in sh("printf P | toybox nc -w 2 127.0.0.1 28472")


def adb_ready():
    """This adb's connection to the emulator, which every adbd restart or
    stop takes away for a moment or longer - by whichever way answers, while
    a check follows adbd to another port (follow_port)."""
    if _door:
        return reach()
    try:
        return adb("get-state", timeout=5).strip() == "device"
    except subprocess.TimeoutExpired:
        return False


# adbd's classic door on a number other than 5555 - Start without Wi-Fi's own
# since 1.11 (StartWithoutWifi), or another app's: adbd then listens on that
# number alone (AOSP daemon/main.cpp), and the emulator's own adb transport,
# its 5555, goes offline until adbd is back on 5555. The emulator's console
# forwards a free port of the Mac's to the number, and adb connects there.
# Measured on the Android 16 AVD, 2026-11-27: `adb tcpip 23456` took
# emulator-5554 offline; `emu redir add tcp:23456:23456` and `adb connect
# 127.0.0.1:23456` reached it; `adb usb` brought emulator-5554 back.
_door = None


def own_port_for_check():
    """JemRec's own port in a check, in the range StartWithoutWifi picks it
    from (61000-65535): this AVD's own number, the same at every run, so a
    boot after a run cut short can follow adbd to it (follow_left_open). Set
    by the check (set_prefs own_port) rather than read: once adbd is on it,
    nothing on the Mac can ask the emulator which it is."""
    name = avd or avd_name()
    return 61_000 + int.from_bytes(hashlib.sha256(name.encode()).digest()[:4], "big") % 4_536


def other_port_than(own):
    """A number in the same range that is not [own]: someone else's port.
    Opened by a computer's `adb tcpip`, it does not last past a boot."""
    while (other := random.randint(61_000, 65_535)) == own:
        pass
    return other


# Whether this run found adbd on its AVD's own number at the start
# (follow_left_open), for set_up to close it once the switch is off.
_left_open = False


def follow_left_open():
    """A run cut short in a port check leaves Start without Wi-Fi on with
    this AVD's number set: the boot's first revive opens it, adbd listens
    there alone, and the emulator's own transport is gone before set_up can
    switch it off. Before, that AVD was lost to every run until it was
    booted with --wipe (review round 1 of 1.11). The number is this AVD's
    own (own_port_for_check), so it is followed here, at the start and after
    every cold boot; set_up closes it once the switch is off
    (close_left_open). A port opened only after this looks is not covered:
    set_up fails, and its retry boots again and looks again."""
    global _left_open
    if not home_serial.startswith("emulator-"):
        return  # only an emulator's console forwards a port; only_an_emulator says the rest
    try:
        wait_for(lambda: _state(home_serial) == "device", 20, "", step=1)
        return
    except TimeoutError:
        pass
    number = own_port_for_check()
    print(f"{home_serial}: its own adb transport is gone: following adbd to this AVD's number, {number}, "
          f"which a run cut short left open")
    follow_port(number)
    _left_open = True
    wait_for(adb_ready, 60, f"adb to the emulator on {number}: none on its own transport or there - "
                            f"boot it with --wipe")


STAYS_STOPPED_S = 2  # no process for so long after a stop: none is coming


def stop_for_good():
    """JemRec stopped, and no process of it since: for a check that next
    changes its files, or counts what it does. One force-stop is not that:
    a job or a broadcast Android had in hand as the stop came starts the app
    again for it. In the full run of 2026-12-19 a job did 16 times, on the
    12, 14, 16 and 17 AVDs, 17 to 150 ms after the stop; in folder_of_many
    that process read six files on 16 and seven on 17, and the first opening
    had as many fewer to read. Stopped again then, until none comes. An adb
    that does not answer is not "no process"."""
    end = time.monotonic() + 30
    none_since = None
    sh(f"am force-stop {PKG}")
    while time.monotonic() < end:
        said = sh(f"pidof {PKG}; echo asked").split()
        if said != ["asked"]:
            none_since = None
            sh(f"am force-stop {PKG}")
        elif none_since is None:
            none_since = time.monotonic()
        elif time.monotonic() - none_since >= STAYS_STOPPED_S:
            return
        time.sleep(0.1)
    raise TimeoutError("JemRec not seen stopped for good in 30 s: started again after each stop, or adb not answering")


def start_without_wifi_off_in_file(prefs=f"{APP_DIR}/{PREFS}", tmp="/data/local/tmp/jemrec-prefs.xml"):
    """Start without Wi-Fi switched off in JemRec's own preferences file,
    the app stopped first, for set_up before it opens the app: no diag
    without the open, and the open's revive is what opens the port. The
    file is read again at the app's next start; written back through cat,
    so it keeps its owner, mode and SELinux label. Its backup too, where a
    write cut short left one: Android reads that in the file's place
    (SharedPreferencesImpl.loadFromDisk). True if it was on."""
    on = '<boolean name="start_without_wifi" value="true" />'
    both = f"{prefs} {prefs}.bak"
    sh(f"am force-stop {PKG}")
    if on not in su(f"cat {both} 2>/dev/null"):
        return False
    off = on.replace('"true"', '"false"')
    su(f"for f in {both}; do [ -f $f ] && sed 's|{on}|{off}|' $f > {tmp} && cat {tmp} > $f; done; rm -f {tmp}")
    if on in su(f"cat {both} 2>/dev/null"):
        raise RuntimeError("Start without Wi-Fi still on in JemRec's own preferences file")
    return True


def close_left_open():
    """The port follow_left_open found closed, as a computer's `adb usb`
    does, and adb back on the emulator's own transport for the checks."""
    global _left_open
    adb("usb", timeout=30)
    wait_for(lambda: _state(home_serial) == "device" and reach(), 60,
             "the emulator's own adb transport back after adb usb")
    unfollow_port()
    _left_open = False
    print(f"{home_serial}: the port left open closed, Start without Wi-Fi off; adb back on its own transport")


def follow_port(*numbers):
    """From now on, adb reaches the emulator on adbd's port - any of
    [numbers] - whenever its own transport is gone (adb_ready, reach): a free
    port of the Mac's forwarded to each by the emulator's console. More than
    one where a check guards against adbd moving to another: following only
    the one meant, a regression lost the AVD, and the cleanup with it (review
    round 1 of 1.11). Until unfollow_port()."""
    global _door
    unfollow_port()
    doors = []
    for number in numbers:
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            host = s.getsockname()[1]
        said = adb("emu", "redir", "add", f"tcp:{host}:{number}", timeout=15)
        if "OK" not in said:
            raise RuntimeError(f"the emulator's console would not forward {host} to {number}: {said.strip()}")
        doors.append((number, f"127.0.0.1:{host}", host))
        _door = doors


def unfollow_port():
    """The doors gone, and adb back on the emulator's own transport."""
    global _door, serial
    for _, away, host in _door or []:
        quietly(subprocess.run, ["adb", "disconnect", away], capture_output=True, timeout=15)
        quietly(adb, "emu", "redir", "del", f"tcp:{host}", timeout=15)
    _door = None
    serial = home_serial


def _state(target):
    try:
        return subprocess.run(["adb", "-s", target, "get-state"], capture_output=True, text=True,
                              timeout=5).stdout.strip()
    except subprocess.TimeoutExpired:
        return ""


def reach():
    """[serial] pointed at whichever way to the emulator answers now: its own
    transport (adbd on 5555), or the door followed. True if one does."""
    global serial
    if _state(home_serial) == "device":
        serial = home_serial
        return True
    for _, away, _ in _door or []:
        if _state(away) != "device":
            try:
                subprocess.run(["adb", "connect", away], capture_output=True, timeout=10)
            except subprocess.TimeoutExpired:
                continue
        if _state(away) == "device":
            serial = away
            return True
    return False


def wait_on_door(predicate, timeout, what, step=0.5):
    """wait_for adbd on a number only the door reaches (follow_port). Such a
    wait asks again in silence, so its error had its own words alone: with
    no way to the emulator left, it says that too, in the words DATA_NEEDED
    looks for - only then is the radio's last answer read for a refusal.
    start_without_wifi failed without them on the Android 12 AVD,
    2026-12-28, mobile data refused, and the fault was not named."""
    try:
        return wait_for(predicate, timeout, what, step)
    except TimeoutError as e:
        if not reach():
            raise TimeoutError(f"{what}: no adb to the emulator, by either way") from e
        raise


def connect_app():
    """The app's own ADB session, to the emulator's adbd on 5555."""
    if "connected" not in diag("connect", "--ei", "port", "5555"):
        raise RuntimeError("the app could not connect to adbd on 5555")


def start_recorder():
    """Open the app (a never-opened app may not reach 127.0.0.1:5555), connect it
    to the emulator's adbd, and start a fresh daemon from this build."""
    # -W: returned once the launch is done, where a fixed 3 s stood (46
    # places call this, and 21 more through start_recorder_after).
    sh(f"am start -W -n {PKG}/.MainActivity")
    connect_app()
    sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
    wait_for(lambda: not daemon_pid(), 10, "the recorder before to end")
    diag("bootstrap")
    wait_for(daemon_pid, 20, "the daemon to start")



def start_recorder_after():
    """start_recorder() in a check's `finally`: a recorder that will not start
    is printed, not raised - raised, it took the place of whatever failed the
    check (review, 2026-11-18)."""
    try:
        start_recorder()
    except Exception as e:  # not in place of whatever failed the check
        print(f"     (the recorder could not be started again afterwards: {e})")


def quietly(step, *args, **kwargs):
    """A cleanup step in a check's `finally`: one that fails is printed, not
    raised. Raised, it took the place of whatever failed the check - Python
    keeps the first only as the second's __context__, and run() prints the
    second (review, 2026-11-18)."""
    try:
        return step(*args, **kwargs)
    except Exception as e:  # not in place of whatever failed the check
        print(f"     (a cleanup step failed afterwards: {getattr(step, '__name__', step)}: {e})")
        return None

def as_root(command):
    """Run one command as root, then put adbd back as shell - which kills the
    daemon, so the recorder is started again."""
    adb("root")
    adb("wait-for-device")
    wait_for(lambda: "uid=0" in sh("id"), 30, "adbd as root")
    out = sh(command)
    adb("unroot")
    adb("wait-for-device")
    wait_for(lambda: "uid=2000" in sh("id"), 30, "adbd as shell")
    start_recorder()
    return out


# Each stream's volume for a run, of Android's own stream numbers: system,
# ring, music, alarm and notification at their lowest step, 1 - they play on
# the Mac's speakers through a whole run, over the user's meetings (the
# user's ask, 2026-11-20: "turn down the volume to minimum"; 2026-10-28 it
# was half, "do not mute them"). Not 0: the emulator's sound must keep
# playing - without it, -audio none, the Android 17 AVD played too slowly to
# check (EMULATOR_FLAGS) - and a ring volume of 0 changes Android's ringer
# mode. No check reads these volumes. The voice call stream too, at its own
# lowest, 1 (it has no 0): left at Android's own until 2026-11-20, as the
# checks measure what the recorder captures of a call - with the other five
# at 1 the user still heard the run loudly through a meeting, and stopped it.
# That the call checks pass with it is the next full run's to show.
# Music - the recordings played and the greeting - muted outright, 0 (the
# user, 2026-11-20): a muted stream still plays, its position moving, so the
# playback checks time it as before. None of this reaches a call's own
# sound - a tone the emulator's audio HAL makes, played at full volume
# whatever the volumes, Android's master mute, or QEMU_AUDIO_OUT_DRV=none
# (each tried, the run still heard in full, 2026-11-20) - so the emulators
# run with no audio at all (-no-audio, EMULATOR_FLAGS), and these volumes
# matter for an emulator started by hand with its sound.
QUIET = {0: 1, 1: 1, 2: 1, 3: 0, 4: 1, 5: 1}


def quieten():
    """Turn the emulator's sounds down for the run; a boot can reset them.
    Through the app while it is in front (the debug build's diag 'volume'):
    Android 17's audio hardening ignores the shell's `cmd media_session
    volume`, though 12, 13 and 16 take it."""
    said = diag("volume", "--es", "set", ",".join(f"{s}:{i}" for s, i in QUIET.items()))
    got = {int(k): int(v) for k, v in re.findall(r"\b(\d+)=(\d+)\b", said)}
    loud = {s: got.get(s) for s, i in QUIET.items() if got.get(s) != i}
    # Said either way, in the run's log: the user hears these through meetings.
    print(f"     sounds: {', '.join(f'{s}={v}' for s, v in sorted(got.items()))}"
          + (f" - NOT turned down: {loud}" if loud else ""))


def voice_in_service(said):
    """Telephony's first service state, as `dumpsys telephony.registry`
    prints it ("mServiceState={mVoiceRegState=0(IN_SERVICE), ..." on the
    12 and 15 AVDs, 2026-12-02): its voice service in service."""
    state = re.search(r"mServiceState=\{mVoiceRegState=(\d+)", said)
    return bool(state) and state.group(1) == "0"


# What a check changes and its `finally` puts back, put back by set_up too,
# in this order: a run cut short - killed, or adb lost before the `finally` -
# leaves it for the checks after, and an emulator keeps its data between
# boots. (The checks that change it, how, what[, the first API level it is
# there on]). How: "pref", a preference and its default (set_prefs); "diag",
# a diag op; "sh" and "su", a command.
#
# A table, not lines of set_up: a line here is part of the code keys of its
# own checks alone (code_keys), where one of set_up is part of every check's.
# In 1.29.2 one more word in the hidesettings line, for one new check, sent
# every check round again. So only what puts back what those checks change,
# to what every check starts from anyway; what every check needs set is
# set_up's. tools/tests holds the names to the checks' code.
RESETS = (
    # Quality left at 24 kbps, 2026-11-17.
    (("quality", "settings_drift", "framework_restart_reads", "settings_file"), "pref", ("recording_quality", None)),
    (("both_ears", "settings_file"), "pref", ("both_ears", None)),
    # From here to ask_button's, 2026-11-29: each `finally` checked against
    # set_up.
    (("greeting_moves",), "pref", ("answer_route", None)),
    (("phone_calls_off", "messenger_recorder_lost", "settings_file", "new_messengers", "battery_restricted"),
     "pref", ("voip_apps", None)),
    (("answer_after_emergency",), "pref", ("emergency_call_at", None)),
    (("mono_capture",), "pref", ("phone_calls_mono", None)),
    (("ask_button",), "pref", ("call_button", None)),
    (("ask_button",), "pref", ("call_button_place", None)),
    # Android's battery rules let go, and the battery as the emulator has it:
    # a run cut short in battery_restricted or doze would leave JemRec held
    # back for the runs after - the bucket may outlive a boot (the app op did
    # not, on the Android 17 AVD, 2026-11-18), the unplugged battery and a
    # forced Doze last until a boot, or a --serial run's next check (review,
    # 2026-11-18).
    (("battery_restricted",), "sh", f"cmd appops set {PKG} RUN_ANY_IN_BACKGROUND allow"),
    (("battery_restricted",), "sh", f"am set-standby-bucket {PKG} active"),
    (("off_reminder", "doze", "battery_restricted"), "sh", "dumpsys battery reset"),
    (("off_reminder", "doze"), "sh", "dumpsys deviceidle unforce"),
    # Its full-screen notifications, taken away (Android 14+): back to the
    # platform's own default for this install, not forced on - which would
    # hide what an install is given (review round 9).
    (("notifications_off",), "sh", f"appops set {PKG} USE_FULL_SCREEN_INTENT default", 34),
    # Drawing over other apps, which it denies: back to the default, as its
    # `finally` puts it.
    (("ask_button",), "sh", f"appops set {PKG} SYSTEM_ALERT_WINDOW default"),
    # When JemRec is off at Turn all debugging off, under which off_just_left
    # turns all debugging off with no snapshot to come back to: adb locked
    # out, as on 2026-10-26.
    (("hide_developer_options", "debugging_off", "debugging_off_hidden", "off_after_call", "off_reminder",
      "start_without_wifi", "port_opened_elsewhere", "port_number_own", "port_other_used", "port_note_stale",
      "settings_file"), "pref", ("off_mode", None)),
    # A look other than Memo, whose words the checks read (review, 2026-11-18).
    (("settings_file", "looks", "allow_this_wifi"), "pref", ("look", "MEMO")),
    (("settings_file", "looks"), "pref", ("light_dark", "PHONE")),
    # The debug hides (kept across starts, in the diag preferences) and the
    # word, which left on would have every later check read the settings as 0
    # (1.18.3's review round 1).
    (("hide_developer_options", "debugging_off_hidden", "developer_options_read", "off_after_call",
      "users_wireless_hidden"),
     "diag", ("hidesettings", "--ez", "on", "false", "--ez", "wireless", "false")),
    (("hide_developer_options", "debugging_off_hidden", "developer_options_read", "off_after_call",
      "refused_grant"),
     "pref", ("setup_dev_options_confirmed", None)),
    # The rest of what settings_file changes, which a run killed in it left
    # for every check after, on that AVD, until --wipe (1.23's known gap; the
    # rules above all, which left most calls not recorded). Not here:
    # what set_up sets itself, and answer_delay_s, set by every check that
    # goes by it (answering_on).
    (("settings_file",), "pref", ("answer_dnd_short", None)),
    (("answer_strangers", "answer_after_call", "settings_file"), "pref", ("answer_strangers_at_once", None)),
    (("settings_file", "framework_restart_message", "framework_restart_own_call"), "pref", ("answer_longest_s", None)),
    (("greeting_file", "settings_file"), "pref", ("answer_beep", None)),
    (("raise_to_listen", "settings_file"), "pref", ("play_through", None)),
    (("speed_and_pauses", "settings_file"), "pref", ("play_speed", None)),
    (("speed_and_pauses", "settings_file"), "pref", ("skip_silence", None)),
    (("settings_file",), "pref", ("auto_delete_after_days", None)),
    (("settings_file",), "pref", ("auto_delete_shorter_than", None)),
    (("settings_file",), "pref", ("after_call_notice", None)),
    (("off_reminder", "settings_file"), "pref", ("off_reminder", None)),
    (("settings_file",), "pref", ("rules_contacts", None)),
    (("settings_file",), "pref", ("rules_chosen", None)),
    # Recordings in Recently deleted from a run cut short, or from hands on the
    # AVD. Once JemRec is installed anew they are an earlier install's, and
    # Restore all has Android ask about them, over the check (the 16 AVD,
    # 2027-01-01: two left by hand the day before).
    (("aftercall_delete_undo", "folder_out_of_reach", "recently_deleted", "recently_deleted_folder"),
     "sh", "rm -f /sdcard/Recordings/JemRec/.trashed-*"),
    # Its file filling the storage. Before the install too: set_up says why.
    (("early_end",), "su", "rm -f /data/local/tmp/jemrec-fill"),
)


def put_back_left():
    """Each of RESETS, in order."""
    for _, how, what, *since in RESETS:
        if since and int(sh("getprop ro.build.version.sdk").strip()) < since[0]:
            continue
        if how == "pref":
            set_prefs(**{what[0]: what[1]})
        elif how == "diag":
            diag(*what)
        else:
            {"sh": sh, "su": su}[how](what)


def set_up(apk):
    # Animations off, as Android's testing guide sets a device up for UI
    # tests (Espresso setup: window, transition and animator scales), so a
    # screen a check waits on is there when drawn, not part way in. Not
    # Settings.Global.HIDE_ERROR_DIALOGS, which some test setups turn on: with
    # it, Android kills an app that stops answering where it would ask
    # (AppErrors.handleShowAnrUi, "Just kill the app if there is no dialog to
    # be shown") - System UI restarted in the middle of a check, where
    # watch_for_dialogs answers Wait.
    for scale in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        sh(f"settings put global {scale} 0")
    # Bluetooth off: no check uses it, and on the Android 13 AVD, 2026-11-27,
    # its virtual controller stopped answering and Bluetooth crashed in a
    # loop, its "Application Error" window taking every tap of the checks
    # after (tap_until). Android keeps the off (bluetooth_on 0) for the boots
    # after, so the command runs only while it is on: on the Android 12 AVD,
    # 2026-11-29, svc turned Bluetooth off and then died reading the reply
    # (SyncNotedAppOp's AnnotationValidations), a FATAL in the run's logcat at
    # every set_up.
    if sh("settings get global bluetooth_on").strip() != "0":
        quietly(sh, "svc bluetooth disable")
    # Before the install: a run killed with early_end's file filling /data
    # (SIGKILL, a hung QEMU - no `finally` runs) left the phone full, and the
    # install, which stages the APK on /data, would fail at every boot
    # (review round 9).
    su("rm -f /data/local/tmp/jemrec-fill")
    # And decoder_pause's flag: left, the debug build's hold, which stays on
    # across restarts while the check runs, would slow every decode.
    su(f"rm -f {APP_DIR}/files/decoder-pause")
    # And stall_told's audio server held stopped: every recording in the run
    # after it would block (review round 12).
    quietly(su, "p=$(pidof audioserver) && kill -CONT $p")
    # And the PIN of a lock check cut short (ask_button,
    # usb_default_lock): kept across cold boots, it leaves the user locked
    # after each one - no contacts provider, so set_up failed at add_contact
    # on the Android 12 AVD, run after run, after a run stopped mid-check
    # (2026-11-28). Cleared with the checks' own PIN and the lock screen put
    # back off, as the checks leave it; the user unlocks only at the next
    # boot, which the failed setup's retry makes.
    if "RUNNING_LOCKED" in sh("dumpsys user | grep -m1 'State:'"):
        quietly(sh, f"locksettings clear --old {LOCK_PIN}")
        quietly(sh, "locksettings set-disabled true")
        raise RuntimeError("the user was locked: a PIN left by a check cut short, cleared - boot again")
    # And the phone's radio in service. On the Android 15 AVD, 2026-12-02, a
    # boot afresh came up with the emulator's radio daemon dropping every
    # answer ("radioService[0]->mRadioResponse == NULL" in its log, rild
    # answering "sState: 0"), the radio unavailable and out of service for
    # the whole boot: every call after it "Mobile network not available",
    # five checks failed for it. No check turns the radio or airplane mode
    # off, so out of service here is that fault: booted again, as a failed
    # setup is.
    try:
        wait_for(lambda: voice_in_service(sh("dumpsys telephony.registry | grep -m1 'mServiceState='")), 60, "",
                 step=2)
    except TimeoutError:
        raise RuntimeError("the phone's radio not in service 60 s after the boot (the emulator's radio daemon) "
                           "- boot again") from None
    # And the call service, which caller_id and number_names turn off
    # (logged_as) and their `finally` back on: a reinstall keeps a
    # component's off. On the Android 16 AVD, 2026-11-29, a run stopped in
    # number_names left it off for the next run, whose first six checks
    # passed with every wake of the app refused ("Unable to start service
    # ... not found"), saved by the backup collector. Before the install,
    # whose stop of the app covers the one an enable makes.
    quietly(su, f"pm enable {PKG}/.capture.CallMonitorService")
    print(f"installing {apk}")
    adb("install", "-r", apk, check=True, timeout=SLOW_ADB_S)
    # Start without Wi-Fi off before the app first runs at this boot - the
    # open below. A check that lost adb before its cleanup left it on
    # (start_without_wifi on the Android 12 AVD, 2026-12-16): the open's
    # revive opened the port 12 s in, in the middle of the token's broadcast,
    # the emulator's own transport went with it, and set_up failed on both of
    # the run's fresh boots - follow_left_open looks only as the boot ends.
    if start_without_wifi_off_in_file():
        print("     (Start without Wi-Fi was left on: switched off in JemRec's own file before it opened)")
    # And a port a run cut short left open at this boot, closed now the
    # switch is off (follow_left_open) - before the open, whose revive would
    # close it itself, the switch off, at some moment of the token's
    # broadcast (PortChange's CLOSE); closed after, as before 1.18.4, the
    # revive had left it as it was, the switch still on.
    if _left_open:
        close_left_open()
    in_english()
    for permission in ("READ_CALL_LOG", "READ_CONTACTS", "POST_NOTIFICATIONS"):
        sh(f"pm grant {PKG} android.permission.{permission}")  # NOTIFICATIONS fails before 13: fine
    # Setup grants this to the app over its own ADB session, and these checks
    # skip setup. Without it the app cannot put USB debugging back: the
    # usb_debugging check locked the Android 12 and 13 AVDs out until this
    # line (2026-10-26, "cannot write adb_enabled - SecurityException").
    sh(f"pm grant {PKG} android.permission.WRITE_SECURE_SETTINGS")
    add_contact("TestKept", CONTACT)
    # The diag receiver's token: refused once, it says what it wants. The
    # app opened first (-W: once its launch is done).
    sh(f"am start -W -n {PKG}/.MainActivity")
    sh("logcat -c")
    send_diag("--es", "op", "selftest")
    diag.token = wait_log(r"diag token: (\S+)", 20, "the diag token").group(1)
    # Setup's keep-paired question answered (keep_paired_asked), or it would
    # stand in front of home for every check: a check of its own sets it.
    set_prefs(setup_complete=True, hide_debug_notification=False, keep_paired_asked=True, file_names="DATE_AND_CALLER",
              rules_other_numbers=True, call_tracking=True, recorder_enabled=True, recording_mode="AUTOMATIC",
              record_phone_calls=None)
    # Off until a check of its own turns it on: an emulator keeps its data
    # between boots, and a run that ended on an answering check left it on for
    # the call-timing checks of the next.
    diag("answer", "--ez", "on", "false")
    # Start without Wi-Fi off too: a run cut short left it on for the Android
    # 16 AVD's next boot, whose first revive opened the port before
    # start_without_wifi was watching (2026-10-28).
    set_prefs(start_without_wifi=False)
    # And the screenshots' invented calls off (tools/shoot.py, DemoRecordings):
    # left on, the waveforms are the invented ones and nothing is kept - the
    # waveform check failed on the Android 12 and 13 AVDs, 2026-10-23.
    diag("demo", "--ez", "on", "false")
    quieten()  # JemRec is still in front, opened for the token above
    # And the standard folder, where the checks look: a recently_deleted_folder
    # cut short leaves its picked folder set.
    set_prefs(recordings_tree_uri=None)
    # On through the switch too, not the preference above alone: the switch
    # notes what the save reads (CoverageHistory). On the Android 12 and 16
    # AVDs, 2026-11-05, 17 and 18 recordings in a run were discarded as switched
    # off, and none after this line. Inferred, the note not read at the time: a
    # run cut short with JemRec off had left it saying off.
    diag("switch", "--ez", "on", "true")
    put_back_left()
    allow_wifi()
    start_recorder()


def add_contact(name, number):
    """A contact, if this emulator has none with the number yet. The
    contacts provider is waited for, and so is the raw contact the insert
    makes: on the Android 12 AVD booted next to another (2026-11-28), set_up
    found none listed right after the insert, twice running, the provider
    having said "user not unlocked" at boot - read so, not shown."""
    def phones():
        out = sh("content query --uri content://com.android.contacts/data/phones --projection data1")
        return out if "Error while accessing provider" not in out and "Exception" not in out else ""

    if number in wait_for(phones, 120, "the contacts provider to answer", step=2):
        return

    def raw_contact():
        sh("content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:")
        ids = re.findall(r"_id=(\d+)", sh("content query --uri content://com.android.contacts/raw_contacts --projection _id"))
        return max(int(x) for x in ids) if ids else None

    raw = wait_for(raw_contact, 60, "the contacts provider to take a raw contact", step=3)
    sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{raw} "
       f"--bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:{name}")
    sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{raw} "
       f"--bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:{number} --bind data2:i:2")


# --- calls -------------------------------------------------------------------------

def count(pattern):
    return len(re.findall(pattern, log()))


def wait_more(pattern, before, timeout, what):
    """Wait for one more line matching [pattern] than the [before] there were."""
    wait_for(lambda: count(pattern) > before, timeout, what)


def calls_told():
    """The saved calls the after-call notice has told of: its notice posted,
    or kept off for a newer call's - since 1.14 an earlier call's never takes
    a newer call's place (AfterCall.show). Counted by posts alone, a call's
    two parts told as two calls could read as one told, the second kept off;
    and in stopped_early's redial pass, two calls told apart read as one (the
    full run of 2026-12-04, every AVD)."""
    return count(r"aftercall: (?:posted for \S+|\S+ is an earlier call's|\S+ has a problem; a newer call's warning kept)")


def phone_idle():
    return "mCallState=0" in sh("dumpsys telephony.registry | grep -m1 mCallState=")


def tracker_bound():
    """JemRec's CallTracker among the in-call services Telecom holds now, read
    from `dumpsys telecom`: InCallController's "(InCalls registered):" list -
    "mInCallServices" before it on Android 12, "combinedInCallServiceMap" in
    AOSP main (InCallController.dump); the "(InCalls bound):" list after it
    names only the UI's connection. Bound only with exact call tracking on
    (MANAGE_ONGOING_CALLS, Tracking.java), and only while a call is up."""
    dump = sh("dumpsys telecom")
    at = dump.find("(InCalls registered):")
    assert at >= 0, "dumpsys telecom lists no in-call services"
    return "capture.CallTracker" in "\n".join(dump[at:].splitlines()[:40])


def ringing_now():
    """The phone ringing, as Telephony says: a call ringing in, or waiting."""
    return "mCallState=1" in sh("dumpsys telephony.registry | grep -m1 mCallState=")


def answer_ring(what):
    """The call ringing in answered with the call key, as a person does -
    and only while it rings: pressed with no ring up, the key dials the last
    number out. On the Android 16 AVD, 2026-11-29, raise_to_listen's ring
    ended by itself 0.47 s in, and its key then called out, failing the
    check on what came after. [what]: the call, for the message."""
    if not ringing_now():
        raise RuntimeError(f"{what}: the ring ended by itself before it was answered")
    sh("input keyevent KEYCODE_CALL")


def hang_up():
    """End the call, and make sure it ended: a key pressed before the call
    screen is up does nothing."""
    for _ in range(5):
        sh("input keyevent KEYCODE_ENDCALL")
        try:
            wait_for(phone_idle, 4, "")
            return
        except TimeoutError:
            pass
    raise RuntimeError("the call would not end")


def dial(number, ring_s, talk_s):
    before = count(r"off-hook \(")
    sh(f"am start -a android.intent.action.CALL -d tel:{number}")
    wait_more(r"off-hook \(", before, 15, f"the call to {number} to go off-hook")
    time.sleep(ring_s)
    if talk_s:
        adb("emu", "gsm", "accept", number)
        time.sleep(talk_s)
    hang_up()


def ring_in(number, ring_s, talk_s):
    rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
    adb("emu", "gsm", "call", number)
    wait_more(r"callwatch: ringing", rings, 15, f"{number} to ring")
    time.sleep(ring_s)
    answer_ring(f"the call from {number}")
    wait_more(r"off-hook \(", answers, 15, f"the call from {number} to be answered")
    time.sleep(talk_s)
    hang_up()


def tracked():
    """Telecom's account of the calls, as the app kept it: (id, incoming, answered, ended)."""
    xml = app_file(PREFS)
    m = re.search(r'<set name="tracked_calls">(.*?)</set>', xml, re.S)
    calls = []
    for s in re.findall(r"<string>(.*?)</string>", m.group(1) if m else "", re.S):
        p = s.replace("&amp;", "&").split("|")
        if len(p) in (5, 6):  # six with the clock offset (issue #40)
            answered = [int(a) for a in p[3].split(",") if a]
            calls.append((int(p[0]), p[1] == "in", answered[0] if answered else 0, int(p[4])))
    return sorted(calls)


# TelecomAccount.RECENT_END_MS: no early skip of a call that rings within 10 s
# of another's end, which the saver would leave out instead.
RECENT_END_S = 10.0


def past_recent_end():
    """Until RECENT_END_S has passed since the last call the app tracked
    ended, as TelecomAccount counts it - its own record and the phone's
    clock - where a fixed 10 s stood before each check that rings in a
    call to be skipped or answered: the call before often ended seconds
    ago, the check's own setting up between."""
    calls = tracked()
    if not calls:
        return
    left = (max(ended for _, _, _, ended in calls) - int(sh("date +%s%3N").strip())) / 1000 + RECENT_END_S + 0.5
    if left > 0:
        time.sleep(min(left, RECENT_END_S + 0.5))


RECORDINGS = "/sdcard/Recordings/JemRec"


def saved(folder=RECORDINGS):
    """The call just over, as saved: (packets, seconds, file name). The log
    line leaves the name out (a name with the caller in it is personal), so
    the name is the newest file in the recordings folder. The line lost by
    logcat, the app saying it saved all the same: FAULTS, save_line_lost."""
    m = wait_log(r"save: wrote (\d+) packets, ([\d.]+)s from \S+", 30, "the recording to be saved")
    newest = sh(f"ls -t {folder}/").splitlines()
    return int(m.group(1)), float(m.group(2)), (newest[0].strip() if newest else "")


def undelivered():
    """What the capture never delivered inside the recording just saved, in
    seconds, as the app counts it (RecordingSaver): 0 for one that ran through."""
    m = re.search(r"save: wrote \d+ packets, [\d.]+s from [^\s,]+, ([\d.]+)s not delivered by the capture", log())
    return float(m.group(1)) if m else 0.0


def phone_offset_at(ms):
    """The phone's offset from UTC at [ms] (ms since the epoch), by its own
    zone and its own rules (`date -d @<s> +%z`; toybox takes @UNIXTIME from
    android12-release on): what the app names a file by and Telecom dates
    its log with at that moment. Not the offset now, which before a clock
    change is not the one then (review r11j, N2), nor the Mac's zone rules,
    newer than an image's own (r11k, L1: Asia/Almaty, +05 since 2024, is
    +06 on the 12 to 14 AVDs). ValueError, with what was read, where it is
    not read."""
    offset = sh(f"date -d @{ms // 1000} +%z").strip()
    if not re.fullmatch(r"[+-]\d{4}", offset):
        raise ValueError(f"the phone's offset at {ms} unread: {offset!r}")
    return datetime.timezone(datetime.timedelta(hours=int(offset[:3]), minutes=int(offset[0] + offset[3:])))


def call_audio_at(start_ms):
    """When Telecom last put the phone in call mode at or before [start_ms]
    (a recording's start), in ms on the wall clock: its
    CallAudioModeStateMachine's own log in `dumpsys telecom` ("Mode
    MODE_IN_CALL", the phone's local time). None where it is not found."""
    # The offset at the recording's start, as its log's times are: they
    # come seconds before it, so in the same offset, but where a clock
    # change falls between the two - under a second, twice a year (review
    # r11k, N1; r11l, N1).
    try:
        zone = phone_offset_at(start_ms)
    except ValueError:
        return None
    best = None
    for stamp in re.findall(r"(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d+) - Mode MODE_IN_CALL", sh("dumpsys telecom")):
        at = int(datetime.datetime.fromisoformat(stamp).replace(tzinfo=zone).timestamp() * 1000)
        if at <= start_ms + 1000 and (best is None or at > best):
            best = at
    return best


def recording_start():
    """When the recording just saved began, in ms on the wall clock: the
    daemon's own stamp in its file's name (jemrec_rec_<ms>_...); None if no
    save line names one."""
    m = re.search(r"save: wrote \d+ packets, [\d.]+s from \S*?_rec_(\d+)_", log())
    return int(m.group(1)) if m else None


def accounted():
    """The time the app's clock says the capture left out of the daemon's
    file - before its first packet and in its gaps (PacketClock) - against
    what the file's own span and packet count make it, read without that
    clock: the daemon's start (the file's name) to its stop (its log line),
    less 20 ms a packet. The daemon drops what its capture still holds as it
    stops, so the span may hold a little more than the clock claims - never
    less: a gap the clock made up, its packets all there, fails here."""
    m = re.search(r"save: (jemrec_rec_(\d+)_\w+\.dat) - (\d+) packets, the first ([\d.]+) s after the start, "
                  r"then (\d+) gap\(s\), ([\d.]+) s", log())
    if not m:
        return ""
    recfile, start, packets = m.group(1), int(m.group(2)), int(m.group(3))
    first, gaps, lost = float(m.group(4)), int(m.group(5)), float(m.group(6))
    # The first packet's lead is left out only when PacketClock placed it at
    # its stamp - a lead of more than its GAP_MS, 25 slots of 20 ms; less, it
    # counts it from the start, the lead the capture's delay. Counted always,
    # this failed the Android 13 AVD's first call after a cold boot: "the
    # clock left out 0.32 s, the daemon's file has room for 0.10 s", nothing
    # padded (1.13.1's run, 2026-11-29).
    if int(first * 1000) // 20 <= 25:
        first = 0.0
    stop = next((float(line.split()[0]) for line in adb("logcat", "-d", "-v", "epoch", "-s", "scrcpy:V").splitlines()
                 if f"recording: stopped -> {recfile}" in line), None)
    assert stop is not None, f"no stop line for {recfile}"
    missing = stop - start / 1000 - packets * 0.020
    claimed = first + lost
    assert claimed <= missing + 0.1, f"the clock left out {claimed:.2f} s, the daemon's file has room for {missing:.2f} s"
    return f"{gaps} gap(s), the daemon's file agreeing"


def exact(name_part):
    """Saved, named with [name_part], and as long as Telecom says the call
    was - less what the capture itself never delivered inside it, which no
    cut can put back, and less what came before the recording began: an
    incoming call is recorded from the off-hook the recorder hears, and on
    the Android 13 emulator that came 0.15 to 0.64 s after Telecom marked the
    call active, the call's first moment gone before there was a recording
    (2026-11-13: in six runs, on this tree and the one before it, what the
    check found missing was that delay, within 0.04 s; 0.01 and 0.04 s on
    the 12 and 16 emulators). More than LATE_START_S of it fails: JemRec
    starting late. The Android 13 emulator's capture loses ~0.7 s just after
    an incoming call goes off-hook, every call (2026-10-24: the stamps jump,
    and the beep's one-second rhythm shows a merged tone); 0.19.2, placing
    packets by counting, filled it with audio from after the hang-up and
    came out the right length."""
    packets, _, name = saved()
    seconds = packets * 0.020  # one Opus packet, 20 ms
    lost = undelivered()
    agreed = accounted()
    # Waited for: read at once, the app's account came back empty once, the
    # first call on the Android 12 AVD in a run beside another emulator
    # (2026-10-24) - the call saved, its end seen, and it passed run again.
    _, _, answered, ended = wait_for(tracked, 5, "Telecom's account of the call in the app's preferences")[-1]
    # A call never answered is kept with no answer, 0: worked out from it,
    # the message read "7.70 s saved + 1795986335.94 s before the recording
    # began" - succession on the Android 17 AVD, 2026-11-29, whose contact's
    # call was not in the account yet as the audio server crashed, the
    # stranger's unanswered call before it the last there.
    assert answered, "no answer in Telecom's account of the call"
    talk = (ended - answered) / 1000
    assert name_part in name, f"saved as {name}, wanted {name_part!r} in it"
    gone = f" + {lost:.2f} s the capture did not deliver" if lost else ""
    start = recording_start()
    late = max(0.0, (start - answered) / 1000) if start else 0.0
    # Android's own part: no call audio can be captured before Telecom puts
    # the phone in call mode, and on a loaded emulator that came 2.5 s after
    # the answer - the call's off-hook to the recorder as late, and JemRec
    # recording the moment it was told (the Android 17 AVD, 2026-11-19; on
    # the Honor the same day, a recording began 24 ms after the answer).
    audio = call_audio_at(start) if start else None
    android = max(0.0, (audio - answered) / 1000) if audio else 0.0
    own = max(0.0, late - android)
    began = f" + {late:.2f} s before the recording began" if late >= 0.05 else ""
    if android >= 0.05:
        began += f" (Android's call audio {android:.2f} s after the answer)"
    assert own <= LATE_START_S, (f"the recording began {own:.2f} s after the call's audio"
                                 f" (Android's own {android:.2f} s after the answer)")
    assert abs(seconds + lost + late - talk) <= 0.15, f"{seconds:.2f} s saved{gone}{began} for {talk:.2f} s of call"
    return f"{name}: {seconds:.2f} s{gone}{began} for {talk:.2f} s answered" + (f" ({agreed})" if lost else "")


# The most of a call that may pass before its recording begins (exact),
# counted from the call's audio (call_audio_at): the Android 13 emulator's
# late off-hook came to 0.64 s at most (2026-11-13).
LATE_START_S = 1.0


# --- the checks --------------------------------------------------------------------

def ringing():
    sh("logcat -c")
    dial(STRANGER_OUT, ring_s=3, talk_s=5)
    return exact("_out_")


def ringing_gap():
    # Over Wi-Fi Calling on a Pixel 11 Pro XL nothing was captured while an
    # outgoing call rang (issue #40), and a cut placed by counting packets
    # from the dialling landed past the call. Here the daemon is stopped the
    # moment its file appears - before it captures anything - and let go
    # 1.4 s later, before the emulator answers, which it does 2.3 s after the
    # dialling (API 37, measured).
    #
    # A cut 1.4 s late runs on into the two seconds the daemon records past a
    # hang-up, and comes out as long as the call - unnoticed, where the
    # Pixel's 32 s ran out of packets. So the daemon is stopped again as the
    # phone goes idle, for those two seconds, which costs nothing of the call:
    # a late cut then comes out short. Not before it has seen the idle: its
    # two seconds would only start once it was let go (measured, three late
    # cuts passed).
    #
    # Both from the emulator itself, not over adb: a stop sent from here
    # landed up to a second late, past the daemon's two seconds, and a late
    # cut passed. dumpsys says nothing to the run: grep leaves at its first
    # line, and dumpsys's next write printed "Failed to write while dumping
    # service telephony.registry: Broken pipe" into the run's log at every
    # run of this check (from 2026-11-30 at least; read on 2026-12-02). A
    # dumpsys that fails outright still fails the check: no idle is read,
    # and the wait gives up at its 40 s.
    pid = daemon_pid()
    quiet = subprocess.Popen(
        ["adb", "-s", serial, "shell",
         # Each wait gives up: the host kills only its adb client on a
         # timeout, and a script left waiting here would stop the daemon
         # at some later check's hang-up.
         "end=$(( $(date +%s) + 40 )); "
         "until ls /data/local/tmp | grep -q '^jemrec_rec_.*_out.dat$'; do [ $(date +%s) -gt $end ] && exit 1; done; "
         f"kill -STOP {pid}; a=$(date +%s%3N); sleep 1.4; kill -CONT {pid}; b=$(date +%s%3N); "
         "until dumpsys telephony.registry 2>/dev/null | grep -m1 -q mCallState=0; do [ $(date +%s) -gt $end ] && exit 1; done; sleep 0.3; "
         f"kill -STOP {pid}; c=$(date +%s%3N); sleep 2.5; kill -CONT {pid}; d=$(date +%s%3N); "
         "echo $a $b $c $d"],
        stdout=subprocess.PIPE, text=True)
    try:
        sh("logcat -c")
        time.sleep(0.5)
        dial(STRANGER_OUT, ring_s=3, talk_s=5)
        a, b, c, d = (int(t) for t in quiet.communicate(timeout=15)[0].split())
    finally:
        if quiet.poll() is None:
            quiet.kill()
        sh(f"kill -CONT {pid}")
    started = int(re.findall(r"jemrec_rec_(\d+)_out", log())[-1])
    _, _, answered, ended = wait_for(tracked, 5, "Telecom's account of the call")[-1]
    assert answered, "no answer in Telecom's account of the call"
    stopped = f"stopped {(a - started) / 1000:.2f}-{(b - started) / 1000:.2f} s after the dialling " \
              f"(answered at {(answered - started) / 1000:.2f}) and {(c - ended) / 1000:.2f}-{(d - ended) / 1000:.2f} s after the end"
    try:
        return f"{exact('_out_')}; {stopped}"
    except AssertionError as e:
        raise AssertionError(f"{e}; {stopped}") from e


def unanswered():
    """A call hung up while it rings leaves no recording. The hang-up has to
    come well before the AVD's modem answers by itself: it made every outgoing
    call that went active so 1.93-2.08 s after the dialling, with no `gsm
    accept` needed (eight runs on the four AVDs, 2026-11-05). 1.2 s after
    off-hook left half a second of that: with off-hook 0.7 s late, on the
    Android 13 AVD just after a cold boot, the hang-up came 20 ms after Telecom
    said ACTIVE, and the app was right to keep the call."""
    sh("logcat -c")
    dial("5559876", ring_s=0.3, talk_s=0)
    wait_log(r"never answered", 30, "the unanswered call to be dropped")
    assert not re.search(SAVE_SAID, log()), "it was saved"
    return "not saved"


def incoming():
    sh("logcat -c")
    ring_in(STRANGER_IN, ring_s=3, talk_s=6)
    return exact("_in_")


def after_call_status():
    """A recorded call read as the Calls tab reads it, from just before its
    hang-up until its recording is saved: PENDING ("Recorded, not saved
    yet") or RECORDED, nothing else. Until 1.16.1 it read NOT_RECORDED, in
    red, for about two seconds - the recorder's list left out the file it
    was still writing - and then DELETED for a reading the save fell inside
    - the recordings read before the file was published, the ledger after
    its entry was written (the Android 12 and 17 AVDs, 2026-12-07). Read by
    the debug build's callstatus, 150 ms after each reading, in the app and
    in the tab's own order (Reading); sent before the hang-up from a thread,
    as am waits for the op to finish. At least one reading must fall
    between the row's write and the save, or the check read nothing of what
    it is for."""
    # Whole seconds: toybox's date has no milliseconds to give everywhere,
    # and a second early takes no other call in.
    since = int(sh("date +%s").strip()) * 1000
    rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
    adb("emu", "gsm", "call", CONTACT)
    wait_more(r"callwatch: ringing", rings, 15, f"{CONTACT} to ring")
    time.sleep(2)
    answer_ring(f"the call from {CONTACT}")
    wait_more(r"off-hook \(", answers, 15, f"the call from {CONTACT} to be answered")
    time.sleep(5)
    sh("logcat -c")
    read = calls_tab_readings(since, hang_up, ms=15000)
    fault = readings_fault(read, "RECORDED", needs_pending=True)
    assert not fault, f"the call {fault}"
    return "read " + said_readings(read)


def quick_redial():
    """A call back within five seconds of another's recording's end has a
    file of its own, so until that is saved the Calls tab reads "Recorded, not
    saved yet", and never the call before's recording as its own. Until 1.30
    it read RECORDED at once and played the call before (the Android 16 AVD,
    2026-12-30: CallMatch.upWhileItRan). Then a waiting call, picked up as the
    first is over: the recorder keeps one file, as a call rings on in it, and
    the save makes a recording of each (the same AVD) - read the same way, and
    no less recorded for the rule that says which call a file holds. Read as
    after_call_status reads its call. One that was not recorded at all, told
    of, is QuickRedialTest's."""
    def until_saved(what):
        """[what], up now: read from before its hang-up to its save."""
        time.sleep(5)
        sh("logcat -c")
        read = calls_tab_readings(since, hang_up, ms=15000)
        fault = readings_fault(read, "RECORDED", needs_pending=True)
        assert not fault, f"{what} {fault}"
        return said_readings(read)

    # Hung up, and they call straight back.
    rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(incoming\)")
    dial("5551234", ring_s=2, talk_s=4)
    since = device_ms() // 1000 * 1000
    adb("emu", "gsm", "call", CONTACT)
    wait_more(r"callwatch: ringing", rings, 15, "the call back to ring")
    time.sleep(1)
    answer_ring("the call back")
    wait_more(r"off-hook \(incoming\)", answers, 15, "the call back to be answered")
    back = until_saved("the call back")
    # What the first reading was made of, from the op's own log line: the
    # call, and the newest recording listed - the first call's, not incoming.
    of = re.search(r"callstatus: \d+ \w+: call at=(\d+) .*?newest \S+ start=(\d+) in=(\w+) ms=(\d+)", log())
    assert of and of.group(3) == "false", "the call before was not on the list yet, so the reading of the call back said nothing"
    began, start, ms = int(of.group(1)), int(of.group(2)), int(of.group(4))
    gap = began - (start + ms)
    assert 0 < gap <= 5000, f"the call back began {gap} ms after the recording's end, not within the 5 s this is for"

    # A call waiting while the first is up, and picked up once it is over.
    sh("logcat -c")
    sh("am start -a android.intent.action.CALL -d tel:5551234")
    wait_log(r"off-hook \(", 15, "the first call to go off-hook")
    time.sleep(2)
    adb("emu", "gsm", "accept", "5551234")
    time.sleep(4)
    since = device_ms() // 1000 * 1000
    adb("emu", "gsm", "call", CONTACT)
    wait_log(r"callwatch: ringing", 15, "the waiting call to ring")
    time.sleep(2)
    adb("emu", "gsm", "cancel", "5551234")
    time.sleep(3)
    answer_ring("the waiting call")
    wait_log(r"off-hook \(incoming\)", 15, "the waiting call to be answered")
    waited = until_saved("the waiting call")
    return f"a call back {gap} ms after the recording's end: {back}; a waiting call picked up as the first was over: {waited}"


def calls_tab_readings(since, act, until="RECORDED", ms=15000):
    """The Calls tab's readings of the newest call begun at or after
    [since] (ms, whole seconds), while [act]() runs: the debug build's
    callstatus, sent half a second before it from a thread - am waits for
    the op to finish - read until the call reads [until], or [ms] go by.
    Each change of what it read, "<ms in> <STATUS>", in order."""
    sent = {}

    def sample():
        try:
            send_diag("--es", "token", diag.token, "--es", "op", "callstatus", "--el", "since", str(since),
                      "--ei", "ms", str(ms), "--es", "until", until)
        except Exception as e:  # noqa: BLE001 - said below, in the check's own words
            sent["error"] = e

    sampler = threading.Thread(target=sample, daemon=True)
    sampler.start()
    time.sleep(0.5)
    act()
    sampler.join(ms / 1000 + 25)
    assert "error" not in sent, f"callstatus was not taken: {sent.get('error')}"
    wait_log(r"diag\[callstatus\] <<<", 30, "the Calls tab's readings")
    read = [l.split("diag[callstatus] ", 1)[1].strip() for l in log().splitlines() if "diag[callstatus] " in l]
    return [l for l in read if l and l not in (">>>", "<<<")]


def readings_fault(read, last, needs_pending):
    """What is wrong with [read] (calls_tab_readings), in words; None where
    nothing is: each reading "none" (the call log has no row for it yet),
    PENDING or [last], the last one [last], and - with [needs_pending] -
    PENDING read once at least: the window between the row's write and the
    save, which after_call_status is for, read at all."""
    statuses = [l.split()[-1] for l in read]
    wrong = [s for s in statuses if s not in ("none", "PENDING", last)]
    if wrong:
        return f"read {wrong[0]} on the way: {said_readings(read)}"
    if not statuses or statuses[-1] != last:
        return f"never read {last}: {said_readings(read) or 'nothing'}"
    if needs_pending and "PENDING" not in statuses:
        return f"read nothing between the row's write and the save: {said_readings(read)}"
    return None


def said_readings(read):
    """[read] (calls_tab_readings) in words."""
    return ", then ".join(f"{s} at {ms} ms" for ms, s in (l.split() for l in read))


def rules():
    set_prefs(rules_other_numbers=False)
    # No early skip within 10 s of another call's end (TelecomAccount
    # .RECENT_END_MS) - the saver would leave it out instead. Wait it out.
    past_recent_end()
    sh("logcat -c")
    ring_in(STRANGER_IN, ring_s=3, talk_s=6)
    wait_log(r"calltrack: call ended", 30, "the call to end")
    wait_log(r"the rules leave this call out; not recording it", 10, "the daemon's skip")
    time.sleep(3)
    assert not re.search(SAVE_SAID, log()), "it was saved"
    dropped_not_fetched()
    return "not recorded"


def dropped_not_fetched():
    """A call the rules left out once it was recording - the app's word
    came after the off-hook - has its file deleted by the recorder
    (Commands' skip), named with the end it sends, and not fetched by the
    app after: on the Android 17 AVD, 2026-11-29, succession's stranger was
    fetched, to find it gone."""
    out = log()
    for name in re.findall(r"the rules leave this call out; stopped and deleted (\S+)", out):
        assert f"fetch of unknown file '{name}'" not in out, f"{name}, deleted for the rules, fetched after"


def succession():
    # Other numbers still off: a stranger dialled and dropped, then the
    # contact rings within the daemon's two-second end check.
    dial("5550002", ring_s=0.3, talk_s=0)
    before = count(r"off-hook \(incoming\)")
    ring_in(CONTACT, ring_s=3, talk_s=6)
    assert count(r"off-hook \(incoming\)") > before, "the contact's call was not taken as incoming"
    saved = exact("_in_TestKept")
    dropped_not_fetched()
    return saved


def logged_as(number, bind, name_part):
    """A call dialled to [number] whose row in the call log is changed by
    [bind] (content update's --bind) before it is saved, then exact(). For
    the change to come first, the save at hang-up is turned off - the backup
    collector saves 5 s later."""
    as_root(f"pm disable {PKG}/.capture.CallMonitorService")
    try:
        start = sh("date +%s").strip()
        sh("logcat -c")
        dial(number, ring_s=2, talk_s=4)
        wait_for(lambda: "Row" in sh(f"content query --uri content://call_log/calls --projection _id --where \"date>={start}000\""),
                 20, "the call log entry")
        sh(f"content update --uri content://call_log/calls --bind '{bind}' --where 'date>={start}000'")
        return exact(name_part)
    except Exception as e:
        # Before the finally: putting the service back restarts the daemon.
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        quietly(as_root, f"pm enable {PKG}/.capture.CallMonitorService")


def caller_id():
    number, name = CALLER_ID
    set_prefs(rules_other_numbers=True)
    # The emulator has no caller ID; the name is written into the call log
    # the way Google Phone writes it.
    return logged_as(number, f"name:s:{name}", f"_out_{name}")


def number_names():
    number, name = NUMBERED
    add_contact(name, number)
    set_prefs(rules_other_numbers=True, file_names="DATE_AND_NUMBER")
    try:
        sh("logcat -c")
        # Dialled as a person dials it, without the +1: the call log keeps it
        # so, and the name is to have the code.
        dial(number, ring_s=2, talk_s=4)
        here = exact(f"_out_+1{number}.ogg")
        # The call's own country, as the call log has it, over the phone's: a
        # call made in Ukraine, the emulator's network still saying US. No US
        # number starts with 0, so only the log's UA gives this one its +380.
        abroad = logged_as(UA_DIALLED, "countryiso:s:UA", f"_out_+380{UA_DIALLED[1:]}.ogg")
        return f"{here}; {abroad}"
    finally:
        # The checks after this look for the caller in names.
        quietly(set_prefs, file_names="DATE_AND_CALLER")


GREETING = "/data/local/tmp/jemrec-test-greeting.pcm"


def end_any_call():
    """A call left up by a check that failed half way, ended from the call
    screen: the far side's cancel (`emu gsm cancel`) does not end an outgoing
    call on these AVDs (round 26's measure) - though the emulator console's
    docs say it ends an inbound or an outbound call (developer.android.com,
    studio/run/emulator-console): measured otherwise, keep the key. Left up,
    the recorder started in cleanup joined it, and the checks after ran with
    a call up (review rounds 32, 33)."""
    if not phone_idle():
        hang_up()


def no_call_left():
    """A check that failed half way can leave a call ringing - and every call
    after it is then call waiting, which is never answered."""
    adb("emu", "gsm", "cancel", STRANGER_IN)
    wait_for(phone_idle, 10, "the phone to be idle")


def answering_on(seconds=3):
    """A greeting of two tones, three seconds unless [seconds], the
    answering machine on after five seconds, and both given to the recorder
    through the app."""
    no_call_left()
    rate = 48000
    frames = [int(6000 * math.sin(2 * math.pi * (440 if i < rate * seconds / 2 else 660) * i / rate))
              for i in range(rate * seconds)]
    with tempfile.NamedTemporaryFile(suffix=".pcm", delete=False) as f:
        f.write(struct.pack("<%dh" % len(frames), *frames))
    adb("push", f.name, GREETING, check=True, timeout=SLOW_ADB_S)
    sh(f"chmod 644 {GREETING}")
    set_prefs(answer_delay_s=5)
    said = diag("answer", "--es", "greeting", GREETING)
    assert "recorder took it: true" in said and "wire 1," in said, said
    # All of it: a greeting the recorder refuses (Greeting.MAX_BYTES) leaves
    # it the one before, and the check after runs on that.
    assert f"recorder has {rate * seconds * 2} bytes" in said, said


def marked_a_message(name, timeout):
    """The recording [name] marked as a message, within [timeout] s."""
    def marked():
        m = re.search(r'<set name="message_recordings">(.*?)</set>', app_file(PREFS), re.S)
        return bool(m) and f"<string>{name}</string>" in m.group(1)

    wait_for(marked, timeout, f"{name} to be marked as a message")


def mute_given_back():
    """The recorder's own give-back of the answering machine's mute: its
    marker gone (Paths.MUTE_MARKER). mic_unmuted alone passes on Telecom's
    unmute as a call ends (AOSP CallAudioRouteStateMachine.reinitialize ->
    setMuteOn(false)), whatever the recorder did (review round 14)."""
    return sh("test -e /data/local/tmp/jemrec-muted && echo yes || echo no").strip() == "no"


def mute_left():
    """The answering machine's mute marker there: what mute_given_back looks
    for gone - without it, that wait passes on nothing (review round 15)."""
    return sh("test -e /data/local/tmp/jemrec-muted && echo yes || echo no").strip() == "yes"


def mic_unmuted():
    return "FromApi=false" in sh("dumpsys audio | grep -m1 'mic mute'")


def logged_row(number, since):
    """The newest call-log row of [number] dated from [since] (device_ms)
    on, as (type, duration); None while there is none."""
    out = sh(f"content query --uri content://call_log/calls --projection type:duration "
             f"--where \"number='{number}' AND date>={since}\" --sort 'date DESC'")
    m = re.search(r"Row: 0 type=(\d+), duration=(\d+)", out)
    return (int(m.group(1)), int(m.group(2))) if m else None


def marked_missed(number, since, short_ok=False):
    """The answering machine's call marked missed in the call log by the
    recorder (MissedMark, 1.16): its line, then the row itself, MISSED.
    Returns the ms from the ring the recorder heard to the row's date - the
    window the recorder looks in (6.5 s before to 1 s after), measured - and
    the row's seconds. [short_ok]: a call that may have lasted under a
    second, which Telecom logs as 0 s and the recorder leaves answered
    (None, 0 then)."""
    m = wait_log(r"(?:marked missed; the ring was heard at \d+ \((-?\d+) ms\)"
                 r"|lasted under a second; left answered)", 25,
                 "the call to be marked missed in the call log")
    row = logged_row(number, since)
    if m.group(1) is None:
        assert short_ok, "a call the answering machine had for seconds was left answered as under a second"
        assert row == (1, 0), f"the call log has {row} for a call left answered as under a second"
        return None, 0
    assert row is not None and row[0] == 3, f"the call log has {row} for the call, not MISSED"
    return int(m.group(1)), row[1]


def still_answered(number, since):
    """A call the user took or hung up, or a test call: left answered in the
    call log.
    The recorder says so as the call ends, and why, which is returned; then
    the row, INCOMING, and no mark tried in the recorder's log."""
    m = wait_log(r"missed: left answered in the call log: (taken over|a test call|hung up by the user)", 15,
                 "the recorder to leave the call answered in the call log")
    wait_for(lambda: logged_row(number, since), 15, "the call's row in the call log")
    row = logged_row(number, since)
    assert row is not None and row[0] == 1, f"the call log has {row} for a call the user took, not INCOMING"
    text = log()
    assert "marked missed; the ring was heard at" not in text and "missed: no call log row" not in text, \
        "a mark was tried for a call the user took"
    return m.group(1)


def missed_notice_id(recfile):
    """The id of JemRec's "Missed call" for [recfile]: MissedCallNotice.idFor,
    70000 and the low 16 bits of Java's String.hashCode."""
    h = 0
    for ch in recfile:
        h = (31 * h + ord(ch)) & 0xFFFFFFFF
    return 70_000 + (h & 0xFFFF)


def answering():
    try:
        return _answering()
    finally:
        quietly(no_call_left)


def _answering():
    answering_on()
    past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
    sh("logcat -c")
    since = device_ms()
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"answer: answering", 20, "the answering machine to answer")
    wait_log(r"answer: greeting played", 20, "the greeting to play")
    time.sleep(3)
    adb("emu", "gsm", "cancel", STRANGER_IN)
    wait_log(r"save: wrote", 40, "the message to be saved")
    wait_for(mic_unmuted, 10, "the microphone to be given back")
    wait_for(mute_given_back, 10, "the recorder to give back the mute")
    # This message's own mark: the marks outlive runs (install -r keeps the
    # app's data), so any "_in" there could be an earlier run's.
    _, _, name = saved()

    marked_a_message(name, 5)
    # A message is a call the user did not take: missed in the call log,
    # its length kept, so the app still reads it as the call it was.
    offset, seconds = marked_missed(STRANGER_IN, since)
    assert seconds > 0, f"a message's call marked missed with {seconds} s: it would read as a plain missed call"
    assert not re.search(r"missed: posted for \S+", log()), "a message also got the missed-call notice"
    return f"message saved, marked, microphone back; missed in the call log, {seconds} s kept, dated {offset} ms from the ring"


def test_call_wifi():
    try:
        return _test_call_wifi()
    finally:
        quietly(no_call_left)


def _test_call_wifi():
    """The answering machine's test call, armed as the screen arms it, the
    machine itself off as on a phone not yet set up: the next call answered
    with the check tone and the greeting, and mid-greeting Telecom's list of
    the calls there are now read for the active call's Wi-Fi mark
    (Checks.callOnWifi) - what the voice network type cannot give: a Galaxy S23 said LTE for a test call on Wi-Fi from its start
    (2026-11-12). The emulator's call is its modem's, never on Wi-Fi: "no"
    says the list was found and the call in it read on this Android, where
    "cannot tell" would leave the call's type to the voice network type
    again. Straight to the recorder: no result kept in the app, no route of
    its changed. And what it says of a message (1.15): the recording never
    stopped, the call's capture form, and the sound after the beep - the
    emulator's caller is a constant test signal, heard there from Android 13;
    on 12 it is heard only as the line goes down, or not at all (see
    greeting_hangup), so there the count is only read."""
    answering_on()
    said = diag("answer", "--ez", "on", "false")
    assert "recorder took it: true" in said, said
    past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
    arming = int(time.time() * 1000)
    said = diag("armtest", "--el", "arming", str(arming))
    assert "ARMED" in said, said
    sh("logcat -c")
    since = device_ms()
    # Whole seconds for the Calls tab's reading, as after_call_status's.
    called = int(sh("date +%s").strip()) * 1000
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"answer: answering", 20, "the test call to be answered")
    # The emulator's call takes its voice path: the app's route, not the
    # call-screening one a call through the mixer gets.
    m = wait_log(r"answer: the greeting on route (\w+) \(([^)]*)\)", 30, "the greeting to start")
    assert m.group(2) == "the call's voice path", f"the emulator's call read as {m.group(2)}"
    # Only a test call reads this, so it is the test that answered.
    m = wait_log(r"answer: test call on Wi-Fi: (yes|no|cannot tell)", 30, "Telecom's list of calls to be read")
    assert m.group(1) == "no", f"the emulator's call read as on Wi-Fi: {m.group(1)}"
    wait_log(r"answer: greeting played", 30, "the greeting to play")
    # Into the message part: the caller's sound after the beep is counted.
    time.sleep(3)
    # The Calls tab's row for the test call from its end to the app's note
    # of it (1.16.1, PLAN 2c): "Recorded, not saved yet", then "Answering
    # machine test" - never "Not recorded", which it read until the app's
    # wake landed, the recorder having deleted its file first. Read as
    # after_call_status reads its call.

    def end():
        adb("emu", "gsm", "cancel", STRANGER_IN)
        wait_log(r"answer: test call over", 30, "the test call to end")

    read = calls_tab_readings(called, end, until="TEST_CALL", ms=20000)
    # PENDING asked for, as after_call_status asks: without a reading
    # between the row's write and the app's note, the old order - the
    # recorder's delete, then the wake - passed whenever the wake landed
    # quickly. Read for 3.3 s on 12 and 2.5 s on 17, 150 ms apart (run
    # 20261207-212816; review round 2).
    fault = readings_fault(read, "TEST_CALL", needs_pending=True)
    assert not fault, f"the test call {fault}"
    why = still_answered(STRANGER_IN, since)
    assert why == "a test call", f"the test call was left answered as {why}"
    result = diag("testresult")
    assert "state=done" in result and f"arming={arming}" in result and "wifi=0" in result, result
    assert "mixer=0" in result, result
    assert "lost=0" in result and "form=stereo" in result, result
    m = re.search(r"aftersound=(-?\d+)", result)
    assert m, result
    after = int(m.group(1))
    if int(sh("getprop ro.build.version.sdk").strip()) >= 33:
        assert after >= 500, f"the caller's side after the beep: {after} ms\n{result}"
    else:
        assert after >= 0, f"no beep ended: {result}"
    return ("answered, the greeting played on the call's voice path, its call read in Telecom's list as not on"
            f" Wi-Fi; the recording ran through, in stereo, {after} ms of the caller after the beep;"
            " answered still in the call log; the Calls tab read " + said_readings(read))


def greeting_moves():
    try:
        return _greeting_moves()
    finally:
        quietly(fake_call_down)
        quietly(no_call_left)
        quietly(set_prefs, answer_route=None)


def _greeting_moves():
    """The call moving under its greeting, as a call handed over from LTE to
    Wi-Fi takes communication mode: a test call answered on its voice path,
    then the stand-in call taking "communication" as the shell over it, then
    letting it go. On Android 14 and later the machine, told by Android's
    mode listener, takes the phone call for gone through the mixer
    (AnswerMachine.pathApplied): the greeting stops, plays again on the
    call-screening route, and stops and plays again on the call's voice path
    once the mode is back - the real listener, Telecom's questions, and a
    call-screening track made for communication mode, which no unit test
    runs. Before 14 a phone call never plays through the mixer here
    (Checks.phoneCallPath): no move - but on 13 a call-screening greeting's
    track is released as the mode leaves in call (AudioManager's
    CallInjectionModeChangedListener), a cut, played again once the mode is
    back. On 12, with no call-screening route, the greeting plays on. Never a
    hang-up. The route is pinned to call-screening where there is one: the
    emulator's default, in-call music, is released by no move, and the S23's
    case - a call-screening greeting cut as its call moved - would go unrun."""
    sdk = int(sh("getprop ro.build.version.sdk").strip())
    copies = sdk >= 34
    screening = sdk >= 33  # AudioManager.getCallUplinkInjectionAudioTrack
    prepare_fake_call()
    if screening:
        set_prefs(answer_route="screening")
    # Under Greeting.MAX_BYTES (30.5 s), long enough for both moves.
    answering_on(seconds=25)
    said = diag("answer", "--ez", "on", "false")
    assert "recorder took it: true" in said, said
    past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
    arming = int(time.time() * 1000)
    said = diag("armtest", "--el", "arming", str(arming))
    assert "ARMED" in said, said
    sh("logcat -c")
    adb("emu", "gsm", "call", STRANGER_IN)
    m = wait_log(r"answer: the greeting on route (\w+) \(the call's voice path\)", 30, "the greeting to start")
    assert m.group(1) == ("screening" if screening else "music"), f"the greeting on route {m.group(1)}"
    fake_call_up(tone=True)
    if not copies:
        # Back well inside the machine's 8 s wait for the call's audio: the
        # cut comes as the mode is applied, before the stand-in says so.
        time.sleep(1)
        fake_call_down()
        time.sleep(3)
        cut = "the call's audio left" in log()
        assert cut == screening, ("no cut of the call-screening track as communication mode came" if screening
                                  else "a cut on Android 12, which has no call-screening track to release")
        if cut:
            wait_for(lambda: len(re.findall(r"answer: the greeting on route (\w+) \(the call's voice path\)",
                                            log())) >= 2, 15, "the greeting again once the mode is back")
        assert "the call moved" not in log(), "a phone call taken for gone through the mixer before Android 14"
        hung = "hanging up" in log()
        adb("emu", "gsm", "cancel", STRANGER_IN)
        wait_log(r"answer: test call over", 30, "the test call to end")
        assert not hung, "hung up on the caller as communication mode came and went"
        return ("no move before Android 14; " + ("cut as its call-screening track went with the mode, played"
                                                 " again once it was back" if cut else "the greeting played on"))
    wait_log(r"answer: the greeting stopped \(the call moved (to the mixer|to its voice path)\)", 15,
             "the move to stop the greeting")
    m = wait_log(r"answer: the greeting on route (\w+) \(the call is through the mixer\)", 15,
                 "the greeting again, for the mixer")
    assert m.group(1) == "screening", f"the greeting through the mixer on route {m.group(1)}"
    time.sleep(3)
    assert "the greeting could not be played" not in log(), "the call-screening track for the mixer would not play"
    fake_call_down()
    wait_for(lambda: len(re.findall(r"answer: the greeting stopped \(the call moved (to the mixer|to its voice path)\)",
                                    log())) >= 2, 15, "the move back to stop the greeting")
    wait_for(lambda: len(re.findall(r"answer: the greeting on route (\w+) \(the call's voice path\)", log())) >= 2,
             15, "the greeting again, on the call's voice path")
    hung = "hanging up" in log()
    adb("emu", "gsm", "cancel", STRANGER_IN)
    wait_log(r"answer: test call over", 30, "the test call to end")
    assert not hung, "hung up on the caller during the moves"
    return "stopped and played again through the mixer on call-screening, and back on the call's voice path"


def greeting_hangup():
    try:
        return _greeting_hangup()
    finally:
        quietly(no_call_left)


def message_recorder_lost():
    try:
        return _message_recorder_lost()
    finally:
        quietly(no_call_left)
        # Killed here: a revive that failed would fail every answering check
        # after this one in answering_on (review round 14).
        start_recorder_after()


def _message_recorder_lost():
    """The recorder killed while the answering machine takes a message: the
    machine, its mute and its length limit go with it, and until 1.2 the
    caller heard silence until they hung up (since 0.17). With exact call
    tracking on, the call's own service hangs up that call - the message's,
    by Telecom's own Call (MessageHangUp) - the file is saved as a message,
    whole (the recorder never named it one; LostMessages, review round 14),
    and the recorder started again gives back the mute it left (its marker
    gone; Telecom unmutes by itself as the call ends) (review round 13, the
    user's choice)."""
    answering_on()
    past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
    sh("logcat -c")
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"answer: greeting played", 30, "the greeting to play")
    time.sleep(2)
    assert mute_left(), "no mute marker while the machine takes the message"
    sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
    wait_log(r"monitor: the recorder was lost while taking a message; hanging up its call", 45,
             "the message's call to be hung up")
    wait_for(phone_idle, 15, "the message's call to end")
    wait_log(r"save: wrote", 120, "the message to be saved")
    _, _, name = saved()

    marked_a_message(name, 10)
    wait_for(mute_given_back, 120, "the recorder to give back the mute it left")
    wait_for(mic_unmuted, 10, "the microphone to be given back")
    return "the recorder killed mid-message: its call hung up, saved as a message, the mute given back"


def _greeting_hangup():
    """A caller who hangs up during the greeting. On a phone, silence then is
    "_msgnone" and nothing is saved. The emulator's caller is never silent -
    its call audio is a constant test signal - so here it is words said over
    the greeting: what is checked is that only they are kept, trimmed to the
    caller's first sound, and that the microphone comes back. On Android 12
    the emulator's caller is heard only as the line goes down, after the
    call - or, as the recorder now knows the call is over, not at all:
    nothing is kept then, and that must not read as a silent call."""
    answering_on()
    past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
    sh("logcat -c")
    since = device_ms()
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"answer: answering", 20, "the answering machine to answer")
    time.sleep(1)
    adb("emu", "gsm", "cancel", STRANGER_IN)
    m = wait_log(r"save: wrote \d+ packets, ([\d.]+)s from \S+_msg(\d+)_in"
                 r"|save: \S+ - (nothing after the message's start"
                 r"|the caller hung up during the greeting)", 40, "the message to be saved")
    # A message trimmed to nothing is "no audio" to the writer too, just before
    # the saver calls it a hang-up during the greeting: only alone is it a
    # silent call.
    text = log()
    assert "save: no audio in" not in text or "nothing after the message's start" in text, \
        "a message trimmed to nothing was taken for a silent call"
    wait_for(mic_unmuted, 10, "the microphone to be given back")
    # The recorder's own give-back: Telecom unmutes by itself at a call's end.
    wait_for(mute_given_back, 10, "the recorder to give back the mute")
    # The off-hook handled only after the caller hung up (CallWatch.arrive):
    # on the Android 13 AVD, 2026-11-30, the answering machine's mute held
    # the recorder's main thread past the hang-up, and this check failed.
    # A FATAL in the run's logcat, not JemRec's: on the Android 13 AVD,
    # 2026-12-02, the hang-up reached Telecom 1.1 s after its answer and
    # 33 ms after the recorder's mute. After the mute Google's dialer
    # updated its call's CallStyle notification, 12 ms before its
    # stopForeground as the call ended; Android 13 hands a foreground
    # service's notification on later (ServiceRecord.postNotification, on
    # the activity manager's handler), so it arrived 30 ms after the stop, no
    # longer a foreground service's, and was refused ("CallStyle
    # notifications must either be for a foreground Service or use a
    # fullScreenIntent"): the dialer was killed for it ("Bad notification
    # for startForeground"). JemRec handled the call as it should: nothing
    # kept, the microphone given back.
    late = "; its off-hook handled after the call ended, still the phone call's" \
        if "and none now: the phone call's, ended since" in log() else ""
    # Missed in the call log either way: the user never took the call. A
    # second's call is logged 0 s, and the recorder leaves that answered: a
    # missed call of 0 s is Telecom's own (MissedMark).
    offset, logged = marked_missed(STRANGER_IN, since, short_ok=True)
    marked = f"; missed in the call log, {logged} s, dated {offset} ms from the ring" if offset is not None \
        else "; answered in the call log, as under a second"
    if m.group(1) is None:
        # Nothing kept: JemRec's own "Missed call", as the dialer's would be
        # - this call's, by its id: an earlier try's on the same boot is not.
        posted = wait_log(r"missed: posted for (\S+)", 20, "the missed-call notice")
        nid = missed_notice_id(posted.group(1))
        assert re.search(rf"NotificationRecord\(.*pkg={PKG} .*\bid={nid}\b.*(?:channel=)jemrec\.missedcalls\.v1",
                         sh("dumpsys notification --noredact")), f"no notification {nid} on the Missed calls channel"
        marked += ", the missed-call notice posted"
    else:
        assert not re.search(r"missed: posted for \S+", log()), "a message also got the missed-call notice"
    if m.group(3) == "the caller hung up during the greeting":
        return "no word before the hang-up: nothing kept" + marked + late
    if m.group(1) is None:
        return "nothing after the caller's first sound: hung up during the greeting" + marked + late
    seconds = float(m.group(1))
    assert seconds < 2.5, f"{seconds} s kept: the greeting was not cut"
    return f"{seconds} s kept from the caller's first sound" + marked + late


def greeting_hangup_by_user():
    try:
        return _greeting_hangup_by_user()
    finally:
        quietly(no_call_left)


def _greeting_hangup_by_user():
    """You tap Hang up on "Taking a message" during the greeting (1.16): you
    saw the call, so it stays answered in the call log, and no "Missed call"
    comes. Only the recorder knows whether its Hang up acted, so it names the
    file "_byuser", which the app reads (1.16's review round 2). The
    emulator's caller is never silent (greeting_hangup): on 13 and later the
    words over the greeting make it a message, which gets no Missed call
    anyway; on 12, where the caller is heard only as the line goes down,
    nothing is kept, and that is where the notice reads the name - asserted
    there, as it is the one emulator that runs it."""
    answering_on()
    past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
    sh("logcat -c")
    since = device_ms()
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"answer: answering", 20, "the answering machine to answer")
    time.sleep(1)
    # Diag clears the log: what follows begins at the tap.
    said = diag("hangup")
    assert "-> true" in said, said
    named = wait_log(r"answer: message recorded -> (\S+)", 30, "the message to be named")
    recfile = named.group(1)
    assert "_byuser_" in recfile, f"{recfile}: not named as hung up by the user"
    wait_for(phone_idle, 15, "the call to end")
    why = still_answered(STRANGER_IN, since)
    assert why == "hung up by the user", f"the call the user hung up was left answered as {why}"
    m = wait_log(r"save: wrote \d+ packets, [\d.]+s from ([^\s,]+)"
                 r"|missed: none for (\S+), as the user hung up", 40, "the message saved, or no Missed call")
    wait_for(mic_unmuted, 10, "the microphone to be given back")
    nid = missed_notice_id(recfile)
    assert not re.search(r"missed: posted for \S+", log()), "the call the user hung up got the missed-call notice"
    assert not re.search(rf"NotificationRecord\(.*pkg={PKG} .*\bid={nid}\b", sh("dumpsys notification --noredact")), \
        f"notification {nid} is up for the call the user hung up"
    if m.group(2) is not None:
        assert m.group(2) == recfile, f"no Missed call for {m.group(2)}, not {recfile}"
        # The save says who hung up, as the Calls tab does: "You hung up at
        # the greeting", the call answered, beside the caller's missed one
        # (CallLedger's "u"; the Honor, 2026-12-06).
        said = [line for line in log().splitlines() if recfile in line and "hung up during the greeting" in line]
        assert said and all("the user hung up during the greeting" in line for line in said), \
            f"the save did not say the user hung up: {said}"
        return "hung up during the greeting: nothing kept, answered in the call log, no Missed call, " \
            "the user's hang-up said"
    # Android 12's caller is heard only as the line goes down (greeting_hangup):
    # nothing kept there, so the notice's own check of the name runs.
    assert int(sh("getprop ro.build.version.sdk").strip()) >= 33, \
        f"{m.group(1)} saved on Android 12, where nothing should be kept: the notice's check did not run"
    assert m.group(1) == recfile, f"{m.group(1)} saved, not {recfile}"
    return "hung up during the greeting: the words over it kept, answered in the call log, no Missed call"


def shade_button(shows, label):
    """In the shade, the button [label] of the notification with a line of
    text [shows] accepts, tapped - or, where its row shows no such button,
    the row's Expand, else the Expand of the group it is folded in, tapped to
    open it out: True once [label] itself was tapped. Not on screen, the
    shade is pulled down again. Each looked for in its own row of the shade,
    as the tree has them (a row's buttons, not another's): the 17 AVD showed
    the missed-call notice folded below the phone app's own missed calls,
    whose Call back places the call, and the 16 AVD folded it in a group of
    JemRec's three, the group's Expand above its title (2026-12-07; call_back,
    before this was its own)."""
    root = ElementTree.fromstring(ui())
    parent = {child: node for node in root.iter() for child in node}

    def row_of(node):
        while node is not None and not node.get("resource-id", "").endswith("expandableNotificationRow"):
            node = parent.get(node)
        return node

    def in_row(row, said):
        """A node of [row]'s own saying [said], not one of a row inside it."""
        return next((n for n in row.iter() if said in (n.get("text"), n.get("content-desc"))
                     and row_of(n) is row), None)
    line = next((n for n in root.iter() if shows(n.get("text") or "")), None)
    row = row_of(line) if line is not None else None
    if row is None:
        sh("cmd statusbar expand-notifications")
        return False
    group = row_of(parent.get(row))
    button = in_row(row, label)
    node = button if button is not None else in_row(row, "Expand")
    if node is None and group is not None:
        node = in_row(group, "Expand")
    if node is not None:
        x1, y1, x2, y2 = (int(v) for v in re.findall(r"\d+", node.get("bounds")))
        sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
    return button is not None


def call_back():
    """Call back on JemRec's own Missed call (1.16), tapped in the shade,
    opens the phone app with the number and calls no one. The button names
    the default phone app (CodeQL's implicit-PendingIntent alert, PR #188).
    The notice is posted by the debug build: an emulator call posts one only
    on 12 (greeting_hangup). Android starts the phone app from JemRec's
    PendingIntent, under rules that changed at 14 and 15
    (VERSIONED_UNREAD)."""
    recfile = f"jemrec_rec_{device_ms()}_msgnone_in.dat"
    # One word: adb's shell splits an argument at its spaces.
    said = diag("missednotice", "--es", "recfile", recfile, "--es", "number", STRANGER_IN, "--es", "name", "Dana")
    assert f"posted: {recfile}" in said, said
    try:
        # Telecom's own word: `cmd role get-role-holders` is not on 12 (its
        # AVD, 2026-12-07).
        dialer = sh("telecom get-default-dialer").strip()
        assert re.fullmatch(r"[\w.]+", dialer), f"no default phone app: {dialer!r}"
        # The phone app's own missed calls off the shade: an AVD keeps every
        # run's unread, its phone app posts them at each boot, and on the 17
        # AVD their group, opened out, filled the screen with this notice
        # below it (2026-12-10). Read in the call log, so that they are not
        # posted again, and the phone app stopped, which takes down those it
        # has up: the log alone did not.
        sh("content update --uri content://call_log/calls --bind new:i:0 --bind is_read:i:1 --where type=3")
        sh(f"am force-stop {dialer}")
        # Not up already, as a call before may leave it: the tap must be
        # what brings it.
        sh("input keyevent KEYCODE_HOME")
        wait_for(lambda: not in_front(dialer), 10, "the phone app off the screen before the tap")
        sh("cmd statusbar expand-notifications")

        def press():
            """This notice's Call back tapped once the shade shows it, or the
            notice opened (shade_button). Done once the phone app is the
            activity resumed; after a tap of Call back that is waited for, as
            the shade pulled down again would cover the phone app."""
            if in_front(dialer):
                return True
            if not shade_button(lambda text: text == "Missed call from Dana", "Call back"):
                return False
            try:
                return wait_for(lambda: in_front(dialer), 5, "")
            except TimeoutError:
                return False
        try:
            wait_for(press, 30, "", step=1)
        except TimeoutError:
            raise TimeoutError(f"the phone app ({dialer}) not opened by Call back; on screen then: {_screen_words()}")
        # The number in the phone app's field for it, as it writes it
        # ("555-4321"): not the shade's missed calls, nor its own list of
        # calls, where earlier checks' calls from the same number are.
        def dialled():
            return any(re.sub(r"\D", "", label) == STRANGER_IN
                       for node in re.findall(r"<node [^>]*>", ui())
                       if f'package="{dialer}"' in node and 'class="android.widget.EditText"' in node
                       for label in re.findall(r'text="([^"]*)"', node))
        try:
            wait_for(dialled, 10, "")
        except TimeoutError:
            # A call placed - the phone app's own Call back tapped - shows
            # the number in its call screen, and no field: say which.
            call = "" if phone_idle() else "; a call is up: the tap was not this notice's Call back"
            raise TimeoutError(f"no {STRANGER_IN} in the phone app's field{call}; on screen then: {_screen_words()}")
        # Opened, not called: the phone app's own missed calls' Call back,
        # beside this one in the shade, places the call. Read for 2 s, as a
        # call placed may still be on its way to the radio.
        for _ in range(4):
            assert phone_idle(), "a call placed: the tap was not this notice's Call back"
            time.sleep(0.5)
    finally:
        quietly(diag, "missednotice", "--es", "recfile", recfile, "--ez", "cancel", "true")
        quietly(sh, "cmd statusbar collapse")
        quietly(sh, "input keyevent KEYCODE_HOME")
    return f"Call back opened {dialer} with the number, nothing dialled"


def answer_rules():
    answering_on()
    set_prefs(rules_other_numbers=False)
    try:
        past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
        sh("logcat -c")
        adb("emu", "gsm", "call", STRANGER_IN)
        wait_log(r"answering machine - not answering: whose calls to record", 15, "the decision not to answer")
        time.sleep(8)
        assert "answer: answering" not in log(), "it answered"
        adb("emu", "gsm", "cancel", STRANGER_IN)
        wait_for(phone_idle, 10, "the call to end")
    finally:
        quietly(set_prefs, rules_other_numbers=True)
        quietly(diag, "answer", "--ez", "on", "false")
    return "rang on, unanswered"


def never_dialled():
    """Calls dialled to NEVER_CALLED out of the call log. No check means to
    dial it, and the Android 16 AVD had one all the same, of 0 s: logged
    between two tries of answer_after_call on 2026-12-20, read from the call
    log a day later, that run's own log gone. It may have been the call key,
    which dials out when the ring is over before it is pressed (answer_ring).
    An AVD keeps its call log, so from then on the stranger was a number the
    user had called: answered after 5 s, as the app should."""
    sh(f"content delete --uri content://call_log/calls --where \"type=2 AND number LIKE '%{NEVER_CALLED}'\"")


def answer_strangers():
    """*Numbers not in your contacts* on *At once* (1.20, discussion #104). A
    contact's call, one from a number the user has called, and - the call log
    taken back, so that nobody can be told from a stranger - a stranger's
    wait the usual five seconds, as the app decides and the recorder's timer
    says. With the permission given again the stranger is answered at once,
    and hears the whole greeting; and again with JemRec's process ended in
    the background, as Android ends one for the memory, so that the call has
    to start it. Printed: how long the phone rang each time, which is what
    the user hears of such a call.

    The calls that wait come first and are never answered, so no call has
    just ended when the stranger's rings. Who else is a stranger, a hidden
    number among them, is KnownCallersTest's."""
    called = "5559191"
    answering_on()

    def tracker_let_go():
        # Telecom keeps an in-call service bound some seconds past the last
        # call, and on Android 12 does not bind one that died meanwhile to
        # the next (2026-12-19): the process is ended only after that.
        return "CallTracker" not in sh(f"dumpsys activity services {PKG}/.capture.CallTracker")

    def ring(number, seconds, what):
        sh("logcat -c")
        adb("emu", "gsm", "call", number)
        wait_log(rf"answering machine - answer after {seconds} s", 15, f"{what} to be answered after {seconds} s")
        armed = r"answer: go-ahead\b.* - answering in (\d+) ms"
        wait_log(armed, 5, f"the recorder to take the go-ahead for {what}")
        wait = int(re.search(armed, log()).group(1))
        assert seconds * 1000 - 3000 < wait <= seconds * 1000, f"{what}: the recorder waits {wait} ms"

    def rings_on(number, what):
        ring(number, 5, what)
        assert not re.search(r"answer: answering\b(?! in)", log()), f"{what} was answered at once"
        adb("emu", "gsm", "cancel", number)
        wait_for(phone_idle, 10, f"the call of {what} to end")

    def said_at(pattern):
        line = next(l for l in log().splitlines() if re.search(pattern, l))
        return datetime.datetime.strptime("2000-" + line[:18], "%Y-%m-%d %H:%M:%S.%f")

    def answered_at_once(what, ended=False):
        past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
        ring(NEVER_CALLED, 0, what)
        if ended:
            # Started since the ring (logcat cleared just before it), not
            # some other way in the moment between.
            assert re.search(rf"Start proc \d+:{re.escape(PKG)}/", adb("logcat", "-d", "-s", "ActivityManager:I")), \
                "the call did not start JemRec's process: it was up already"
        assert "the caller is a stranger" in log(), log()[-2000:]
        wait_log(r"answer: answering\b(?! in)", 5, f"{what} to be answered")
        rang = (said_at(r"answer: answering\b(?! in)") - said_at(r"callwatch: ringing")).total_seconds()
        wait_log(r"answer: greeting played", 20, f"the greeting to play to {what}")
        time.sleep(3)
        adb("emu", "gsm", "cancel", NEVER_CALLED)
        wait_log(r"save: wrote", 40, f"the message of {what} to be saved")
        wait_for(mic_unmuted, 10, "the microphone to be given back")
        wait_for(mute_given_back, 10, "the recorder to give back the mute")
        return rang

    def process_ended():
        # Asked again while it works: `am kill` leaves one that is in use.
        assert sh(f"pidof {PKG}").strip(), "no process to end"
        past_recent_end()
        sh("input keyevent KEYCODE_HOME")
        wait_for(tracker_let_go, 30, "Telecom to let go of the call tracker")

        def gone():
            sh(f"am kill {PKG}")
            return not sh(f"pidof {PKG}").strip()
        wait_for(gone, 30, "JemRec's process to end")

    try:
        set_prefs(answer_strangers_at_once=True)
        never_dialled()
        # Called a month ago, and logged with its country code: the ring gives
        # the number without one.
        sh(f"content insert --uri content://call_log/calls --bind number:s:+1555{called} --bind type:i:2 "
           f"--bind date:l:{device_ms() - 30 * 86_400_000} --bind duration:i:0")
        rings_on(CONTACT, "a contact")
        rings_on(called, "a number the user has called")
        wait_for(tracker_let_go, 30, "Telecom to let go of the call tracker")
        sh(f"pm revoke {PKG} android.permission.READ_CALL_LOG")
        rings_on(NEVER_CALLED, "a stranger, with no call log to tell them by")
        assert "the caller is not to be told from a stranger" in log(), log()[-2000:]
        sh(f"pm grant {PKG} android.permission.READ_CALL_LOG")
        rang = answered_at_once("a stranger")
        process_ended()
        started = answered_at_once("a stranger, JemRec's process ended", ended=True)
    finally:
        for number in (CONTACT, called, NEVER_CALLED):
            quietly(adb, "emu", "gsm", "cancel", number)
        quietly(sh, f"pm grant {PKG} android.permission.READ_CALL_LOG")
        quietly(sh, f"content delete --uri content://call_log/calls --where \"number LIKE '%{called}'\"")
        quietly(set_prefs, answer_strangers_at_once=False)
        quietly(diag, "answer", "--ez", "on", "false")
    return (f"a stranger answered after {rang:.2f} s of ringing, and after {started:.2f} s with JemRec's process "
            f"ended, the greeting whole; a contact, a called number and, "
            f"with no call log, a stranger after 5 s")


class RangTooLate(Exception):
    """answer_after_call: the call before was confirmed over before the next
    one rang, so nothing was shown."""


def answer_after_call():
    """A call that rings as the one before ends is a call of its own (1.20).
    The recorder confirms a call's end two seconds on (CallStates
    .END_CHECK_MS), and until 1.20 took a ring in that time for call
    waiting, never to be answered: on the 12 and 16 AVDs no call that rang
    within a second of another's end was, at any delay (2026-12-19). Now the
    ring, with the audio mode out of the call, is that confirmation.

    Each call rings as the one before ends: a stranger's after a call the
    user was in, and after a message the machine took, both answered; and a
    contact's after a message, picked up by hand - theirs, with the
    microphone open, where the recorder went on with the message, muted them,
    and would have hung up at its limit (12 and 16, the same day). Not a call
    that rings while a message is still being left, picked up once that
    caller is gone (AnswerMachineTest has it): the emulated modem says OK to
    a second call and never rings it (12 and 16, the same day). A call that
    rings too late, the Mac being slow, shows nothing, and the calls are made
    again, at most three times. Printed: how long the first two rang."""
    answering_on()
    answered = r"answer: answering\b(?! in)"
    ended_by_the_ring = r"callwatch: end confirmed \(another call rings"
    ended_by_the_check = r"callwatch: end confirmed \(audio mode left in-call"

    def times(pattern):
        return [datetime.datetime.strptime("2000-" + line[:18], "%Y-%m-%d %H:%M:%S.%f")
                for line in log().splitlines() if re.search(pattern, line)]

    def rings_into_the_end_of(ending, number, what):
        rings, by_ring, by_check = count(r"callwatch: ringing"), count(ended_by_the_ring), count(ended_by_the_check)
        adb("emu", "gsm", "cancel", ending)
        wait_for(phone_idle, 10, f"{what} to end", step=0.05)
        adb("emu", "gsm", "call", number)
        wait_more(r"callwatch: ringing", rings, 10, f"a call to ring as {what} ends")
        wait_for(lambda: count(ended_by_the_ring) > by_ring or count(ended_by_the_check) > by_check, 5,
                 f"the end of {what} to be confirmed")
        if count(ended_by_the_ring) == by_ring:
            raise RangTooLate(f"the end of {what} was confirmed before the next call rang")

    def message(ring, what):
        answers, greetings = count(answered), count(r"answer: greeting played")
        ring()
        wait_more(answered, answers, 15, f"{what} to be answered")
        rang = (times(answered)[-1] - times(r"callwatch: ringing")[-1]).total_seconds()
        wait_more(r"answer: greeting played", greetings, 20, f"the greeting to play to {what}")
        time.sleep(2)
        return rang

    def off_hook_by_hand(what):
        offhooks = count(r"off-hook \(incoming\)")
        answer_ring(what)
        wait_more(r"off-hook \(incoming\)", offhooks, 4, f"the user to answer {what}")

    def stays_open(what):
        for _ in range(6):
            time.sleep(0.5)
            assert mic_unmuted(), f"muted in {what}:\n" + log()[-3000:]

    def all_saved():
        # Every recording stopped is one saved, or one with nothing to keep:
        # a caller hung up on in the greeting, where the calls are made again -
        # whose line going down can pass for a word of theirs (RecordingSaver).
        nothing = r"hung up during the greeting; nothing to keep|nothing after the message's start"
        wait_for(lambda: count(r"save: wrote") + count(nothing) >= count(r"recording: stopped -> ") > 0, 60,
                 "the calls to be saved")

    def calls():
        past_recent_end()
        sh("logcat -c")
        adb("emu", "gsm", "call", CONTACT)
        # The recorder's word for it, after Telecom's: the registry's alone
        # came 2 ms before Telecom had the ring (12, 2026-12-19), the call
        # key went to the launcher, and the machine took this call too.
        wait_log(r"callwatch: ringing", 15, "the first call to ring")
        off_hook_by_hand("the first call")
        time.sleep(2)
        after_a_call = message(lambda: rings_into_the_end_of(CONTACT, NEVER_CALLED, "the user's call"),
                               "the call that rang as the user's ended")
        after_a_message = message(lambda: rings_into_the_end_of(NEVER_CALLED, NEVER_CALLED, "a message"),
                                  "the call that rang as a message ended")
        rings_into_the_end_of(NEVER_CALLED, CONTACT, "the second message")
        off_hook_by_hand("the call that rang as a message ended")
        stays_open("a call the user picked up as a message ended")
        adb("emu", "gsm", "cancel", CONTACT)
        wait_for(phone_idle, 10, "the last call to end")
        wait_more(r"recording: stopped -> ", 3, 15, "the last recording to end")
        all_saved()
        started = count(r"recording: started at ")
        assert started == 4, f"{started} recordings of four calls"
        wait_for(mute_given_back, 10, "the recorder to give back the mute")
        return after_a_call, after_a_message

    def hang_both_up():
        for number in (CONTACT, NEVER_CALLED):
            quietly(adb, "emu", "gsm", "cancel", number)

    try:
        set_prefs(answer_strangers_at_once=True)
        never_dialled()
        for attempt in (1, 2, 3):
            try:
                after_a_call, after_a_message = calls()
                break
            except RangTooLate as late:
                if attempt == 3:
                    raise
                print(f"     answer_after_call: {late}; the calls again")
                hang_both_up()
                wait_for(phone_idle, 10, "the calls to end")
                time.sleep(3)  # past the end check, whose recording is the last to stop
                all_saved()
    finally:
        hang_both_up()
        quietly(set_prefs, answer_strangers_at_once=False)
        quietly(diag, "answer", "--ez", "on", "false")
    return (f"rung as the user's call ended: answered after {after_a_call:.2f} s; as a message ended: after "
            f"{after_a_message:.2f} s; picked up by hand as a message ended: the microphone open")


PROBE_DIR = os.path.join(ROOT, "shellserver", "probe")
PROBE_JAR = os.path.join(PROBE_DIR, "voip-probe.jar")
FAKE_CALL_LOG = "/data/local/tmp/fakecall.txt"


def probe_sources():
    """What the stand-ins are built from, in order: build-probe.sh's
    stand-in call from the probes, the script and the daemon's sources,
    which it compiles in; and standin_apk's apps from STANDIN_DIR, among
    the probes. Not what they build (build/, PROBE_JAR)."""
    out = []
    for top in (PROBE_DIR, os.path.join(ROOT, "shellserver", "src")):
        for d, dirs, files in os.walk(top):
            dirs[:] = sorted(x for x in dirs if x != "build" and not x.startswith("."))
            out += [os.path.join(d, f) for f in sorted(files)
                    if os.path.join(d, f) != PROBE_JAR and not f.startswith(".")]
    return out


def probe_stale():
    """Whether the stand-in's jar is missing, or older than anything it is
    built from (probe_sources)."""
    if not os.path.exists(PROBE_JAR):
        return True
    built = os.path.getmtime(PROBE_JAR)
    return any(os.path.getmtime(path) > built for path in probe_sources())


def prepare_fake_call():
    """The stand-in call's jar built and pushed, under the build lock - ahead
    of a call it must not keep waiting while it builds."""
    with build_lock():
        if probe_stale():
            built = subprocess.run(["bash", os.path.join(PROBE_DIR, "build-probe.sh")],
                                   capture_output=True, text=True, timeout=PROBE_TIMEOUT_S)
            if built.returncode != 0:
                raise RuntimeError("could not build the stand-in call (JDK 21? set JEMREC_JAVA_HOME):\n"
                                   + built.stdout[-800:] + built.stderr[-800:])
        adb("push", PROBE_JAR, "/data/local/tmp/voip-probe.jar", check=True, timeout=SLOW_ADB_S)


def fake_call_up(tone=False, tone_after=0, sway=False, leak=False, speech=False):
    """A stand-in for a messenger call, run as the shell: the audio mode at
    MODE_IN_COMMUNICATION, call audio playing - silence, or a tone, from
    tone_after seconds on if given, 6 dB softer every other 2 s of the
    phone's clock if sway, a voice's spectrum instead and MicFeedProbe's
    leak flag made as it starts if leak, a talker instead and the flag made
    holding its start if speech - the microphone open."""
    prepare_fake_call()
    sh(f"rm -f {FAKE_CALL_LOG}")
    sound = (" tone" + (f" {tone_after}" if tone_after else "") + (" sway" if sway else "")
             + (" leak" if leak else "") + (" speech" if speech else "")) if tone else ""
    sh("CLASSPATH=/data/local/tmp/voip-probe.jar setsid nohup app_process / "
       f"com.jemcik.jemrec.probe.FakeCallProbe 60{sound} < /dev/null > {FAKE_CALL_LOG} 2>&1 &")
    wait_for(lambda: "mode=3" in sh(f"cat {FAKE_CALL_LOG}"), 15, "the stand-in call's audio mode")


def fake_call_down():
    # Its own adb shell: a pkill on one line with the launch would match it.
    sh("pkill -f '[F]akeCallProbe'")


def answer_during_voip():
    answering_on()
    try:
        past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
        fake_call_up()
        sh("logcat -c")
        adb("emu", "gsm", "call", STRANGER_IN)
        wait_log(r"a messenger or meeting call is up|during a messenger or meeting call", 20,
                 "the decision not to answer over the messenger call")
        time.sleep(8)
        assert "answer: answering" not in log(), "it answered over the messenger call"
        modes = sorted(set(re.findall(r"mode=(\d)", sh(f"cat {FAKE_CALL_LOG}"))))
    finally:
        adb("emu", "gsm", "cancel", STRANGER_IN)
        quietly(fake_call_down)
        quietly(no_call_left)
    return "rang on, unanswered (audio modes seen during it: " + ",".join(modes) + ")"


def mute_after_app_call():
    """A mute a message left, kept while another app's call is up, given back
    as that call ends (Answering.modeChanged). Until 1.16.1's emulator
    checks the recorder looked again only at a phone call's end - where
    Telecom's disconnect tone may still hold the call's audio mode
    (framework_restart_message failed so on the Android 12 AVD,
    2026-12-08) - and an app's call it does not record has no end there at
    all: the mute stayed until the next start. Here the marker a recorder
    leaves mid-message is put down by hand, a fresh recorder started with
    the stand-in call up - it keeps the mute, and says so - and the
    stand-in ended: with no phone call and no start after, only the
    recorder's look at the mode gives it back."""
    marker = "/data/local/tmp/jemrec-muted"
    try:
        fake_call_up()
        sh(f"touch {marker}")
        start_recorder()
        wait_for(lambda: "answer: a mute left by a message, and a call up; the microphone stays until it ends"
                 in sh("cat /data/local/tmp/jemrec-capture.out"), 15,
                 "the fresh recorder to keep the mute for the app's call")
        # Kept: a give-back here would pass the wait below on nothing.
        time.sleep(2)
        assert mute_left(), "the mute was not kept while the app's call was up"
        fake_call_down()
        wait_for(mute_given_back, 15, "the recorder to give back the mute as the app's call ended")
        text = sh("cat /data/local/tmp/jemrec-capture.out")
        assert "answer: the microphone was left muted by a message; unmuted it" in text, \
            "the marker went, but not by the recorder's give-back"
    finally:
        quietly(fake_call_down)
        quietly(sh, f"rm -f {marker}")
    return "kept through the app's call, given back as it ended"


def stand_in_down():
    """No stand-in call in Telecom. phone_idle cannot say: telephony's own
    state stays idle through a self-managed call (the Android 17 AVD,
    2026-10-26), while Telecom lists it."""
    return f"tpac=ComponentInfo{{{PKG}/" not in sh("dumpsys telecom")


def end_app_call():
    """End the stand-in call - and if it will not end, stop the app, whose
    calls Telecom then drops (measured). Left up, it holds Telecom's call
    state off-hook, so a later phone call's off-hook never reaches the
    recorder, and no_call_left cannot reach it."""
    try:
        diag("appcall", "--es", "do", "end")
        wait_for(stand_in_down, 10, "")
    except Exception:  # a diag that never answers too: the app may be gone
        sh(f"am force-stop {PKG}")
        wait_for(stand_in_down, 10, "the stand-in call to end with the app stopped")
        sh(f"am start -n {PKG}/.MainActivity")


# greeting_file's: a greeting made up as audio files, half a second of silence
# at each end of two notes, 1.5 s each.
FILE_NOTES = (440, 880)
NOTE_S = 1.5
# As ffmpeg writes them: the file, its rate and channels, its encoder. The
# rates and formats a greeting is likely to come in (discussions #146, #187).
GREETING_FILES = {
    "jemrec-test-file.mp3": (44100, 2, "libmp3lame -b:a 128k"),
    "jemrec-test-mono.mp3": (22050, 1, "libmp3lame -b:a 48k"),
    "jemrec-test-phone.wav": (8000, 1, "pcm_s16le"),
    "jemrec-test-24bit.wav": (96000, 2, "pcm_s24le"),
    "jemrec-test-float.wav": (48000, 2, "pcm_f32le"),
    "jemrec-test-opus.ogg": (48000, 1, "libopus -b:a 32k"),
    "jemrec-test-vorbis.ogg": (44100, 2, "vorbis -strict -2"),
    "jemrec-test-aac.m4a": (44100, 2, "aac -b:a 96k"),
    "jemrec-test-flac.flac": (22050, 1, "flac"),
}
NOT_AUDIO = "jemrec-test-letter.mp3"
# Two sounds of one length, the notes in one order and in the other, each note
# beginning and ending with one of the 20 ms a greeting is trimmed by.
ONE_WAY = "jemrec-test-one-way.wav"
OTHER_WAY = "jemrec-test-other-way.wav"
MADE_COPY = "/data/local/tmp/jemrec-test-made.pcm"
RECORDERS_GREETING = "/data/local/tmp/jemrec-greeting.pcm"


def write_sound(folder, name, rate, channels, encoder, notes=FILE_NOTES):
    """[notes] with the silence at each end, written to [folder] here as
    [name] with ffmpeg."""
    raw = os.path.join(folder, "raw")
    quiet = [0] * (rate // 2)
    sound = [int(8000 * math.sin(2 * math.pi * hz * i / rate)) for hz in notes for i in range(int(rate * NOTE_S))]
    sound = [v for v in quiet + sound + quiet for _ in range(channels)]
    with open(raw, "wb") as f:
        f.write(struct.pack("<%dh" % len(sound), *sound))
    made = subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "s16le", "-ar", str(rate), "-ac", str(channels),
                           "-i", raw, "-c:a", *encoder.split(), os.path.join(folder, name)],
                          capture_output=True, text=True, timeout=60)
    assert made.returncode == 0, f"ffmpeg could not write {name}: {made.stderr.strip()[-300:]}"


def write_greeting_files(folder):
    """GREETING_FILES, ONE_WAY and OTHER_WAY, written to [folder] here."""
    for name, (rate, channels, encoder) in GREETING_FILES.items():
        write_sound(folder, name, rate, channels, encoder)
    write_sound(folder, ONE_WAY, 48000, 1, "pcm_s16le")
    write_sound(folder, OTHER_WAY, 48000, 1, "pcm_s16le", FILE_NOTES[::-1])


def greeting_size():
    """The app's greeting in bytes; 0 for none."""
    return int(su(f"stat -c %s {APP_DIR}/files/greeting.pcm 2>/dev/null").strip() or 0)


def recorder_has_the_apps_greeting():
    return su(f"cmp -s {APP_DIR}/files/greeting.pcm {RECORDERS_GREETING} && echo same").strip() == "same"


def file_greeting_whole(what):
    """The app's greeting is GREETING_FILES' sound, whole: both notes, each as
    long and as high as it was, at a greeting's level, and the silence at the
    ends trimmed to the little that is kept. Its length in s."""
    su(f"cp {APP_DIR}/files/greeting.pcm {MADE_COPY} && chmod 644 {MADE_COPY}")
    with tempfile.TemporaryDirectory() as folder:
        here = os.path.join(folder, "made.pcm")
        adb("pull", MADE_COPY, here, check=True, timeout=SLOW_ADB_S)
        with open(here, "rb") as f:
            pcm = f.read()
    samples = struct.unpack("<%dh" % (len(pcm) // 2), pcm)
    window = 48000 // 50
    heard = dict.fromkeys(FILE_NOTES, 0)
    for at in range(0, len(samples) - window + 1, window):
        part = samples[at:at + window]
        turns = sum((a < 0) != (b < 0) for a, b in zip(part, part[1:]))
        for hz in FILE_NOTES:
            # -20 dBFS RMS is a sine of 4634.
            if abs(turns - 2 * hz * window / 48000) <= 1 and 4000 < max(part) < 5300:
                heard[hz] += 1
    seconds = {hz: n * window / 48000 for hz, n in heard.items()}
    # The window where one note turns into the other is neither.
    assert all(NOTE_S - 0.08 <= s <= NOTE_S + 0.04 for s in seconds.values()), \
        f"{what} made a greeting with {seconds} s of its notes, not {NOTE_S} s of each"
    length = len(samples) / 48000
    kept = 2 * NOTE_S + 0.15 + 0.3  # Greeting.LEAD_MS and TAIL_MS
    assert abs(length - kept) < 0.12, f"{what} made a greeting of {length:.2f} s, not {kept:.2f}"
    return length


def in_file_picker():
    return "documentsui" in sh("dumpsys activity activities | grep -E 'topResumedActivity|ResumedActivity:'")


def open_file_picker():
    """The answering machine's Use an audio file, tapped: Android's picker."""
    scroll_to("Use an audio file")
    tap_until("Use an audio file", in_file_picker, 15, "Android's file picker")


def find_file(name):
    """[name], in Download, on Android's file picker's screen, found as a
    person does: from the phone's storage, which the picker may open somewhere
    else."""
    if not on_screen(name):
        model = sh("getprop ro.product.model").strip()
        wait_for(lambda: tap("Show roots"), 10, "the picker's list of places")
        wait_for(lambda: tap(model), 10, f"{model} in the picker's list of places")
        scroll_to("Download")
        tap_until("Download", "Files in Download", 15, "Download in the picker")
    scroll_to(name)


def pick_file(name):
    """[name], in Download, chosen in Android's file picker."""
    find_file(name)
    tap_until(name, lambda: not in_file_picker(), 15, f"{name} taken by the picker")


def greeting_call():
    """A call answered, its greeting played and a message left: the ms the
    greeting's player played, and whether the beep was one of them."""
    past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
    sh("logcat -c")
    adb("emu", "gsm", "call", STRANGER_IN)
    m = wait_log(r"greeting: played (\d+) ms in \d+ ms on route \w+(, no beep)?,", 40, "the greeting to play")
    wait_log(r"answer: greeting played", 10, "the message to begin")
    time.sleep(3)
    adb("emu", "gsm", "cancel", STRANGER_IN)
    _, seconds, name = saved()
    assert seconds >= 2.5, f"{seconds} s kept of a message of three"
    # And the greeting is not in it - where that can be told: on the 13 to 17
    # images the emulator's call has sound in it from the answer on, which
    # counts as the caller's words, and the message is the whole call (_msg0,
    # in 1.21's full run of 2026-12-20 too). On 12 it is 3.4 s.
    began = int(re.search(r"save: wrote .*_msg(\d+)_", log()).group(1))
    whole_call = began == 0 and int(sh("getprop ro.build.version.sdk").strip()) >= 33
    assert whole_call or seconds < 6, f"{seconds} s kept of a message of three, from {began} ms into the call"
    marked_a_message(name, 10)
    return int(m.group(1)), m.group(2) is None


def greetings_as_long():
    """A greeting the recorder was not sent, exactly as long as the one it
    has, is sent by JemRec's next look, and not again by the one after. It
    went by the length alone until 1.22, and the recorder kept the old one.
    The length in bytes."""
    def look():
        """The app's own look at the recorder: what it sent again."""
        before = revive_log()
        diag("monitor")
        wait_for(lambda: "revive: recorder up" in revive_since(before), 60, "JemRec's look to end", step=1)
        sent = re.search(r"revive: settings ([^\n]*)", revive_since(before))
        return sent[1] if sent else ""

    def kept_by_the_app_alone(name):
        said = diag("greetingfile", "--es", "path", f"/data/local/tmp/{name}")
        assert "made " in said and "not made" not in said, f"{name}: {said}"
        assert not recorder_has_the_apps_greeting(), f"the recorder has {name} already"

    kept_by_the_app_alone(ONE_WAY)
    look()
    assert recorder_has_the_apps_greeting(), f"{ONE_WAY} not sent"
    size = greeting_size()
    kept_by_the_app_alone(OTHER_WAY)
    assert greeting_size() == size, f"{OTHER_WAY} made {greeting_size()} bytes, {ONE_WAY} {size}"
    sent = look()
    assert sent == "sent again: greeting", f"a greeting as long as the recorder's: {sent or 'nothing sent'}"
    assert recorder_has_the_apps_greeting(), "the recorder still has the greeting before"
    sent = look()
    assert not sent, f"the greeting the recorder has: {sent}"
    return size


def greeting_file():
    """The answering machine's greeting from an audio file, and its beep off
    (1.22; discussions #146 and #187). An MP3 chosen in Android's own picker,
    JemRec's process ended under it, becomes the greeting, whole, at its speed
    and pitch, and the recorder's too; a call plays all of it, and the beep. A
    file that is no sound, and the picker left with Back, leave it as it was.
    With the beep switched off on the screen a call's greeting is shorter by
    the beep and by nothing else, and its message is kept. A greeting the
    recorder was not sent, or chosen with it stopped, and exactly as long as
    the one it has, reaches it all the same. And each other format a greeting
    comes in is read whole, by Android's own decoders."""
    try:
        return _greeting_file()
    finally:
        quietly(no_call_left)
        quietly(sh, "rm -f /sdcard/Download/jemrec-test-* /data/local/tmp/jemrec-test-*")
        quietly(set_prefs, answer_beep=None)
        quietly(diag, "answer", "--ez", "on", "false")
        # Left on the answering machine's screen, the app came back to it for
        # the next check, which looked for the list (12, 2026-12-21); and a
        # failure under Android's picker leaves that above it.
        quietly(leave_androids_screens)
        quietly(sh, f"am force-stop {PKG}")


def _greeting_file():
    picked = "jemrec-test-file.mp3"
    with tempfile.TemporaryDirectory() as folder:
        write_greeting_files(folder)
        with open(os.path.join(folder, NOT_AUDIO), "w") as f:
            f.write("a letter, whatever its name says\n" * 100)
        for name in (*GREETING_FILES, ONE_WAY, OTHER_WAY):
            adb("push", os.path.join(folder, name), "/data/local/tmp/", check=True, timeout=SLOW_ADB_S)
        for name in (picked, NOT_AUDIO, ONE_WAY):
            adb("push", os.path.join(folder, name), "/sdcard/Download/", check=True, timeout=SLOW_ADB_S)
    sh("chmod 644 /data/local/tmp/jemrec-test-*")
    answering_on()
    set_prefs(answer_beep=None)  # a run ended half-way may have left it off
    before = greeting_size()

    def answering_screen():
        open_settings_row("Answering machine", "Answer after", "the answering machine's screen")

    answering_screen()
    open_file_picker()
    process = sh(f"pidof {PKG}").strip()

    def process_ended():
        # Asked again while it works: `am kill` leaves one that is in use.
        sh(f"am kill {PKG}")
        return sh(f"pidof {PKG}").strip() != process
    wait_for(process_ended, 15, "JemRec's process ended under the picker")
    pick_file(picked)
    wait_for(lambda: greeting_size() not in (0, before), 20, "the picked file to be the greeting")
    length = file_greeting_whole(picked)
    size = greeting_size()
    wait_for(recorder_has_the_apps_greeting, 15, "the recorder to have the new greeting")

    # The player's own order: its lead-in, the greeting in whole 20 ms
    # blocks, a pause and the beep (GreetingPlayer).
    words = -(-size // 1920) * 20
    played, beep = greeting_call()
    assert beep and played == 1500 + words + 500 + 850, f"{played} ms played, beep {beep}, of a greeting of {words} ms"

    answering_screen()
    open_file_picker()
    pick_file(NOT_AUDIO)
    wait_for(lambda: on_screen("This phone cannot play that file. Try an MP3 or WAV."), 20, "why the file was refused")
    assert greeting_size() == size, "a refused file changed the greeting"
    open_file_picker()
    # The picker opens where it was, in Download: Back goes up a folder first
    # (the 16 AVD, 2026-12-21).
    for _ in range(5):
        sh("input keyevent KEYCODE_BACK")
        time.sleep(1.5)
        if not in_file_picker():
            break
    assert not in_file_picker(), "the picker not left after five Backs"
    assert greeting_size() == size, "a picker left with nothing chosen changed the greeting"

    scroll_to("Beep after your greeting")
    tap_until("Beep after your greeting", "Callers hear only your greeting", 10, "the beep off")
    wait_for(lambda: 'name="answer_beep" value="false"' in app_file(PREFS), 10, "the beep off to be kept")
    without, beep = greeting_call()
    assert not beep and without == played - 850, f"{without} ms played with the beep off, {played} with it"

    sent = greetings_as_long()
    answering_screen()
    open_file_picker()
    find_file(ONE_WAY)
    # Stopped with the picker up: JemRec, opened again, starts one itself.
    sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
    wait_for(lambda: not daemon_pid(), 10, "the recorder to stop")
    pick_file(ONE_WAY)
    wait_for(lambda: not recorder_has_the_apps_greeting(), 20, "the file as long to be the greeting", step=0.2)
    assert greeting_size() == sent, f"a greeting of {greeting_size()} bytes, not of the one before's {sent}"
    # JemRec, back from the picker, starts its recorder itself: 9 to 11 s on
    # 12, 16 and 17. Only if it does not is one started here, whose wait for
    # the old one to end would take JemRec's new one for it.
    try:
        wait_for(recorder_has_the_apps_greeting, 45, "")
    except Exception:
        start_recorder()
        diag("monitor")
        wait_for(recorder_has_the_apps_greeting, 60, "the greeting chosen with the recorder stopped to be the recorder's")

    for name in GREETING_FILES:
        said = diag("greetingfile", "--es", "path", f"/data/local/tmp/{name}")
        assert "made " in said and "not made" not in said, f"{name}: {said}"
        file_greeting_whole(name)
    return (f"an MP3 picked with JemRec's process ended made a greeting of {length:.2f} s, whole; {played} ms played into"
            f" a call, {without} with the beep off, a message kept each time; a letter refused; a"
            f" greeting as long as the recorder's sent to it, missed or chosen with it stopped; {len(GREETING_FILES)}"
            " formats read whole")


# settings_file's: every setting that travels (SettingsFile), otherwise than a
# fresh install has it - but the messenger apps, which are no choice before
# Android 14: SettingsImportTest has those. The two people of its rules are
# contacts of its own.
MOVED_SETTINGS = {
    "recording_mode": "ON_DEMAND", "record_phone_calls": False, "answer_delay_s": 10, "answer_dnd_short": False, "answer_strangers_at_once": True,
    "answer_longest_s": 120, "answer_beep": False, "call_tracking": False,
    # Light, not Dark: Android would make JemRec's screen anew for that in the
    # middle of the import, and the keep-alive that starts with it could tell
    # the recorder first.
    "look": "DECK", "light_dark": "LIGHT", "play_through": "EARPIECE", "both_ears": False, "play_speed": "TWICE",
    "skip_silence": True, "file_names": "DATE_AND_NUMBER", "recording_quality": "HIGH",
    "auto_delete_after_days": 365, "auto_delete_shorter_than": 5, "after_call_notice": False,
    "off_mode": "HIDE_DEVELOPER_OPTIONS", "off_reminder": False, "rules_contacts": "ONLY", "rules_other_numbers": False,
}
MOVED_PEOPLE = {"TestMoveA": ("650-555-0177", "+1 (650) 555 0177"), "TestMoveB": ("650-555-0188", "6505550188")}
MOVED_AWAY = "+16505550199"  # in no contact


# Wherever Android's save screen opened: it remembers the folder.
NO_SETTINGS_FILES = "find /sdcard/ -name 'JemRec-settings-*' -delete 2>/dev/null"


def kept_settings(names):
    """The app's preferences of [names] as it has them on disk, in the form
    MOVED_SETTINGS has them; one not there is not in the answer."""
    root = ElementTree.fromstring(app_file(PREFS))
    kept = {}
    for node in root:
        name, value = node.get("name"), node.get("value")
        if name not in names:
            continue
        if node.tag == "set":
            kept[name] = sorted(item.text for item in node)
        else:
            kept[name] = {"boolean": lambda: value == "true", "int": lambda: int(value), "string": lambda: node.text}[node.tag]()
    return kept


def moved_contacts(number_of):
    """MOVED_PEOPLE made anew among the contacts, with the number [number_of]
    picks of each: their ids and lookup links are none they had before. Their
    links by name."""
    sh("content delete --uri content://com.android.contacts/raw_contacts --where \"display_name like 'TestMove%'\"")

    def raw_ids():
        return {int(x) for x in re.findall(r"_id=(\d+)", sh("content query --uri content://com.android.contacts/raw_contacts --projection _id"))}

    for name, numbers in MOVED_PEOPLE.items():
        # The new one, and no other: listed late, the newest of those before
        # it - another check's contact - would be given this name.
        before = raw_ids()
        sh("content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:")
        raw = wait_for(lambda: max(raw_ids() - before, default=None), 30, "the new contact among the contacts", step=1)
        for kind, data in (("name", f"data1:s:{name}"), ("phone_v2", f"data1:s:{number_of(numbers)}")):
            sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{raw} "
               f"--bind mimetype:s:vnd.android.cursor.item/{kind} --bind {shlex.quote(data)}"
               + (" --bind data2:i:2" if kind == "phone_v2" else ""))

    def links():
        rows = re.findall(r"_id=(\d+), lookup=([^,\s]+), display_name=(TestMove\w)",
                          sh("content query --uri content://com.android.contacts/contacts --projection _id:lookup:display_name"))
        found = {name: f"content://com.android.contacts/contacts/lookup/{key}/{id_}" for id_, key, name in rows}
        return found if set(found) == set(MOVED_PEOPLE) else None
    return wait_for(links, 30, "the two people among the contacts", step=1)


def settings_file():
    """JemRec's settings to a file and back (1.23; discussion #164), through
    Android's own save and open screens, JemRec's process ended under each.
    Every setting that travels but the messenger apps, changed, is in the
    file, with the numbers of the two people whose calls are recorded and
    nothing of the recorder's token. On the phone as a fresh install has it, the two in the contacts
    anew under other ids, the file - with a third number, three settings no
    file may touch and one of a newer JemRec added - changes nothing until
    Import, and then all of them: the people found by their numbers, the
    rest left alone, and the recorder told, so that JemRec's next look has
    nothing to send it. A file that is not JemRec's is refused."""
    machine = kept_settings(["answer_on"]).get("answer_on")
    try:
        return _settings_file()
    finally:
        quietly(set_prefs, answer_on=machine)  # as the checks before left it
        # Each in turn, whatever the one before did: left on, the rules
        # would have every later check's calls not recorded.
        for name in (*MOVED_SETTINGS, "rules_chosen"):
            quietly(set_prefs, **{name: {"look": "MEMO", "light_dark": "PHONE", "file_names": "DATE_AND_CALLER",
                                         "recording_mode": "AUTOMATIC", "call_tracking": True}.get(name)})
        quietly(sh, "content delete --uri content://com.android.contacts/raw_contacts --where \"display_name like 'TestMove%'\"")
        quietly(sh, f"{NO_SETTINGS_FILES}; rm -f /sdcard/Download/jemrec-test-*")
        quietly(diag, "earpiece", "--ez", "on", "false")
        quietly(diag, "demo", "--ez", "on", "false")
        quietly(leave_androids_screens)
        quietly(sh, f"am force-stop {PKG}")
        # A fresh one: this one holds Ask first, 64 kbps and no tracking, and
        # a force-stopped app takes no broadcast to tell it otherwise.
        start_recorder_after()


def _settings_file():
    settings = MOVED_SETTINGS
    fresh = {name: {"recording_mode": "AUTOMATIC", "call_tracking": True, "rules_other_numbers": True}.get(name) for name in settings}
    start_recorder()
    sh(NO_SETTINGS_FILES)
    diag("earpiece", "--ez", "on", "true")  # an emulator has none, and no Play recordings with it
    # Auto-delete goes by the list, and with the invented one takes nothing
    # (Retention.run): it would move every short recording of the checks before
    # to Recently deleted, and Android asks, over JemRec, about those from
    # before a reinstall. That an import runs it is SettingsImportTest's.
    diag("demo", "--ez", "on", "true")

    def ended_under_the_picker():
        process = sh(f"pidof {PKG}").strip()

        def ended():
            sh(f"am kill {PKG}")
            return sh(f"pidof {PKG}").strip() != process
        wait_for(ended, 15, "JemRec's process ended under the picker")

    def screen(row):
        open_settings_row("Export or import settings", "Export settings", "Export or import settings")
        tap_until(row, in_file_picker, 15, f"Android's screen for {row}")

    # --- out, with the answering machine on: the file only says that it was
    set_prefs(**settings, answer_on=True, rules_chosen=list(moved_contacts(lambda numbers: numbers[0]).values()))
    screen("Export settings")
    ended_under_the_picker()

    def saved_file():
        found = sh("find /sdcard/ -name 'JemRec-settings-*.json' 2>/dev/null").split()
        return found[0] if found and sh(f"cat {found[0]}").rstrip().endswith("}") else None

    def tap_save():
        if not in_file_picker():
            return True
        # "SAVE" on 12, "Save" on others. Greyed where the picker opens on a
        # list of places that is no folder: Download is picked first there.
        def save(node):
            return 'enabled="true"' in node and any(l.lower() == "save" for l in labels(node))
        button = next((n for n in re.findall(r"<node [^>]*>", ui()) if save(n)), None)
        if button and bounds(button)[2] == 0:
            # Drawn, and with no place in 12's own dump: a tap goes to the
            # screen's corner (2026-12-22). The keyboard reaches it.
            sh("input keyevent " + ("KEYCODE_ENTER" if 'focused="true"' in button else "KEYCODE_TAB"))
            time.sleep(1)
            return not in_file_picker()
        if tap_node(save):
            time.sleep(1)
            return not in_file_picker()
        tap("Show roots")
        time.sleep(1)
        return tap("Downloads") and False
    wait_for(tap_save, 30, "Android's Save", step=1)
    path = wait_for(saved_file, 30, "the settings file to be saved", step=1)
    text = sh(f"cat {path}")
    file = json.loads(text)
    numbers = sorted(file["settings"].pop("rules_chosen"))
    assert numbers == [["+16505550177"], ["+16505550188"]], f"the people in the file: {numbers}"
    assert not file["settings"].pop("voip_apps", []), "a messenger app in the file, and none switched on"
    assert file["settings"] == settings, f"in the file, not as set: {file['settings']}"
    assert file["by_hand"] == ["answering_machine"], f"by hand: {file['by_hand']}"
    token = kept_settings(["daemon_token"])["daemon_token"]
    assert token and token not in text, "the recorder's token is in the file"

    # --- a phone as a fresh install has it, the two in its contacts anew
    set_prefs(**fresh, answer_on=None, rules_chosen=None)
    links = moved_contacts(lambda numbers: numbers[1])
    before = revive_log()
    diag("monitor")
    wait_for(lambda: "revive: recorder up" in revive_since(before), 60, "the recorder back on the defaults", step=1)
    here = kept_settings([*settings, "rules_chosen"])
    file["settings"].update(rules_chosen=[*numbers, [MOVED_AWAY]], daemon_token="0" * 64, start_without_wifi=True,
                            recorder_enabled=False, sharper_sound=True)
    with tempfile.TemporaryDirectory() as folder:
        # .bin: a file come back from a messenger may be of no known type.
        for name, content in (("jemrec-test-settings.bin", json.dumps(file)), ("jemrec-test-other.json", '{"app": "Another"}')):
            with open(os.path.join(folder, name), "w") as f:
                f.write(content)
            adb("push", os.path.join(folder, name), "/sdcard/Download/", check=True, timeout=SLOW_ADB_S)

    # --- and in
    screen("Import settings")
    pick_file("jemrec-test-other.json")
    wait_for(lambda: on_screen("That is not a JemRec settings file"), 20, "why the other file was refused")
    tap_until("Import settings", in_file_picker, 15, "Android's screen for Import settings")
    ended_under_the_picker()
    pick_file("jemrec-test-settings.bin")
    wait_for(lambda: on_screen(f"The file would change {len(settings) - 1} settings on this phone."), 30, "what the file would change")
    assert kept_settings([*settings, "rules_chosen"]) == here, "changed before Import was tapped"
    scroll_to(MOVED_AWAY)
    assert all(on_screen(name) for name in MOVED_PEOPLE), "the two people not named"
    unknown = 4  # daemon_token, start_without_wifi, recorder_enabled, sharper_sound
    scroll_to_end(f"{unknown} settings in the file are not ones this version of JemRec can use")
    took_from = len(sh("cat /data/local/tmp/jemrec-capture.out").splitlines())
    scroll_to_end("Import")
    tap_until("Import", f"{len(settings) - 1} settings changed.", 60, "the settings changed")
    kept = kept_settings([*settings, "rules_chosen", "daemon_token", "recorder_enabled", "start_without_wifi", "answer_on"])
    assert {name: kept.get(name) for name in settings} == settings, f"imported, not as in the file: {kept}"
    # By contact, not by link: Android may write a link another way.
    ids = {re.search(r"/(\d+)$", link).group(1) for link in links.values()}
    assert {re.search(r"/(\d+)$", link).group(1) for link in kept["rules_chosen"]} == ids, f"chosen: {kept['rules_chosen']}, not {links}"
    assert kept["daemon_token"] == token and kept["recorder_enabled"] and not kept.get("start_without_wifi"), \
        "a file changed what no file may"
    assert not kept.get("answer_on"), "a file turned the answering machine on"
    assert on_screen("Add 1 person missing from your contacts"), "the person not found is not said to be left"
    assert on_screen("Turn on the answering machine"), "the answering machine is not said to be left"
    took = "\n".join(sh("cat /data/local/tmp/jemrec-capture.out").splitlines()[took_from:])
    assert re.search(r"session: recording mode = 4\s*$", took, re.M), f"the recorder not in Ask first, phone calls off:\n{took[-1500:]}"
    assert re.search(r"recording: quality 64 kbps from the app\s*$", took, re.M), f"the recorder not at 64 kbps:\n{took[-1500:]}"
    # Told by the import itself, all of it at once.
    told = wait_log(r"settings file: imported, \d+ changed, recorder: sent again: (.*)", 10, "the import to tell the recorder").group(1).strip()
    assert told == "mode, call tracking, quality, answering machine", f"the import told the recorder of: {told}"
    # JemRec's next look finds the recorder holding every one.
    looks = revive_log()
    diag("monitor")
    wait_for(lambda: "revive: recorder up" in revive_since(looks), 60, "JemRec's next look to end", step=1)
    assert "revive: settings" not in revive_since(looks), f"the recorder was not told of everything:\n{revive_since(looks)[-1500:]}"
    return (f"{len(settings)} settings and two people's numbers to a file and back through Android's screens, JemRec's process"
            f" ended under each: the two found under other ids, a third said to be missing, 4 entries no file may"
            " have left alone, the recorder told of all")


def scroll_to_end(label):
    """[label], a button at the end of a screen: scroll_to wants it in the
    top two thirds, where a last row never comes."""
    width, height = (int(v) for v in re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    for _ in range(12):
        try:
            dump = ui()
        except DumpFailed:
            time.sleep(0.5)
            continue
        node = next((n for n in re.findall(r"<node [^>]*>", dump) if label in labels(n)), None)
        if node and bounds(node)[1] < bounds(node)[3]:
            return
        drag(width // 2, height * 3 // 4, -(height // 2), steps=3)
        time.sleep(0.5)
    raise TimeoutError(f"{label} at the end of the screen")


def app_call():
    since = device_ms() - 60_000
    try:
        # Inside the try: an "already up" is a stand-in left from before, which
        # the finally ends.
        report = diag("appcall", "--es", "do", "start")
        assert "placed" in report, report
        # The Honor, 2026-10-26: the call state went off-hook for Meet's calls,
        # and each was recorded as a phone call.
        wait_log(r"another app's call through Telecom is off-hook", 15, "the app's call to be left alone")
        time.sleep(3)
        assert "recording: started" not in log(), "the app's call was recorded as a phone call"
        rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
        adb("emu", "gsm", "call", CONTACT)
        wait_more(r"callwatch: ringing", rings, 15, f"{CONTACT} to ring over the app's call")
        time.sleep(3)
        answer_ring(f"the call from {CONTACT}")
        wait_more(r"off-hook \(", answers, 15, f"the call from {CONTACT} to be answered")
        time.sleep(6)
        # Hung up from the far end; the app's call, held for it, stays up, and
        # with it the call state's off-hook: only the audio mode says it ended.
        adb("emu", "gsm", "cancel", CONTACT)
        recorded = exact("_in_TestKept")
    except Exception as e:
        # Before the finally: ending the stand-in clears the log.
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        quietly(end_app_call)
    # In the call log under its own account, as Meet's calls are - and not
    # among the calls the missed-recording check holds to a recording.
    def logged():  # this call's row: an earlier stand-in's may be there too
        return f"{PKG}/" in sh("content query --uri content://call_log/calls --projection subscription_component_name "
                              f"--where \"date>={since + 60_000}\"")
    try:
        wait_for(logged, 10, "")
        row = "logged by Android"
    except TimeoutError:
        # The Android 17 AVD logs none of this stand-in's calls (2026-10-26),
        # though 12 and 13 do, and Meet's are logged on an Honor running 17:
        # the row is written here the way Telecom writes one.
        sh(f"content insert --uri content://call_log/calls --bind number:s:5550100 --bind type:i:2 "
           f"--bind date:l:{since + 60_000} --bind duration:i:20 "
           f"--bind subscription_component_name:s:{PKG}/{PKG}.diag.FakeAppCallService")
        wait_for(logged, 10, "the app's call written into the call log")
        row = "written into the call log by the check"
    answered = diag("answered", "--el", "since", str(since))
    assert "TestKept" in answered, f"the phone call is not among the answered calls: {answered}"
    assert "5550100" not in answered, f"the app's call was taken for a phone call: {answered}"
    return recorded + f"; the app's own call left alone, and its row ({row}) too"


def mode_switch():
    """A phone call whose audio mode turns "communication" in the middle, as
    a Wi-Fi call put through after the off-hook may (issue #37): the
    stand-in call takes the mode, as the shell, over the emulator's own.
    Before Android 14 the shell may not copy a call's audio: there the call
    stays on the call capture."""
    copies = int(sh("getprop ro.build.version.sdk").strip()) >= 34
    rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
    try:
        adb("emu", "gsm", "call", CONTACT)
        wait_more(r"callwatch: ringing", rings, 15, f"{CONTACT} to ring")
        time.sleep(2)
        answer_ring(f"the call from {CONTACT}")
        wait_more(r"off-hook \(", answers, 15, f"the call from {CONTACT} to be answered")
        wait_log(r"recording: the call's voice path \(audio mode 2", 10, "the call to start on its voice path")
        time.sleep(2)
        fake_call_up(tone=True)
        if copies:
            wait_log(r"recording: the call plays through the mixer now \(audio mode 3\)", 10,
                     "the switch to the mixer")
            time.sleep(4)
            fake_call_down()
            wait_log(r"recording: the call is back on the modem's voice path \(audio mode 2\)", 10,
                     "the switch back to the call capture")
        else:
            wait_log(r"recording: audio mode 3 during the call", 10, "the mode change to be heard")
            time.sleep(4)
            assert "through the mixer" not in log(), "switched to the mixer, which Android does not allow here"
            fake_call_down()
        time.sleep(2)
        adb("emu", "gsm", "cancel", CONTACT)
        if copies:
            recorded = exact("_in_TestKept")
        else:
            # Kept on the call capture, which the mode flipping under it
            # costs a moment of: 0.15 s more than the cut accounts for on the
            # Android 13 AVD (2026-10-27), not this check's subject there.
            _, seconds, name = saved()
            assert "_in_TestKept" in name, f"saved as {name}"
            recorded = f"{name}: {seconds:.2f} s"
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        quietly(fake_call_down)
        adb("emu", "gsm", "cancel", CONTACT)
        try:
            wait_for(phone_idle, 10, "")
        except TimeoutError:
            # Said, not raised: raised here it would replace the failure
            # above, and the recorder's lines that came with it.
            print("     (the call would not end after mode_switch)")
    # Diagnostics' Copy a report, as the app builds it.
    report = diag("callreport")
    stretches = re.findall(r"\d s  (the call capture|the mixer)", report)
    assert "audio mode 3" in report, f"no mode change in the report:\n{report}"
    if not copies:
        assert stretches == ["the call capture"], f"stretches {stretches}:\n{report}"
        return f"{recorded}; the mode change heard, the call capture kept (no copy before Android 14)"
    assert stretches == ["the call capture", "the mixer", "the call capture"], f"stretches {stretches}:\n{report}"
    copy = re.search(r"right \(the other side, the copy\) (-[\d.]+) dB", report)
    assert copy and float(copy.group(1)) > -40, f"the copy did not have the tone in it:\n{report}"
    assert "voice call" in report and "What was playing" in report, f"no look at what was playing:\n{report}"
    return f"{recorded}; call capture, mixer, call capture, the copy's tone at {copy.group(1)} dB"


MIC_FEED_LOG = "/data/local/tmp/micfeed.txt"
# The voice fed to the recorder's microphone in quiet_side: quiet, as issue
# #198's POCO F1 gave its owner's (the Honor gives -23 dBFS at the ear).
QUIET_VOICE_DBFS = -40


def quiet_side():
    """The user's side raised where it comes quiet (MicLevel, 1.18), in a
    phone call moved to the mixer as mode_switch moves it. The emulators
    run with -no-audio, so their microphone hears nothing: a voice at -40
    dBFS is fed to every MIC capture - the recorder's side, and not the
    stand-in call's - through an audio policy's injector (MicFeedProbe),
    put in before the recorder opens its microphone. The stand-in moves the
    call to the mixer three times: silent, where the side must be raised;
    silent for a few seconds, then its tone: the other side, played at -15
    dBFS (its copy reads about -13 on the 17 image), louder than yours
    raised to -25, must be brought down to meet it
    (1.18.1); and playing its tone from the start, the other side talking,
    where yours must come as fed, and theirs stays brought down: your level
    learnt anew with the capture, the cut holds until yours is heard again.
    Before Android 14 the shell may not copy a call's audio, and no call
    goes through the mixer."""
    if int(sh("getprop ro.build.version.sdk").strip()) < 34:
        return "no copy of a call's audio before Android 14: no call through the mixer to raise a side in"
    voice_path = r"recording: the call's voice path \(audio mode 2"
    to_mixer = r"recording: the call plays through the mixer now \(audio mode 3\)"
    back = r"recording: the call is back on the modem's voice path \(audio mode 2\)"
    rings, answers, paths = count(r"callwatch: ringing"), count(r"off-hook \("), count(voice_path)
    try:
        prepare_fake_call()
        sh(f"rm -f {MIC_FEED_LOG}")
        # Fed for longer than the waits below can take, all of them at their
        # cap: 42 s to the call's voice path, then three passes of 43 to 51 s.
        sh("CLASSPATH=/data/local/tmp/voip-probe.jar setsid nohup app_process / "
           f"com.jemcik.jemrec.probe.MicFeedProbe {QUIET_VOICE_DBFS} 240 < /dev/null > {MIC_FEED_LOG} 2>&1 &")
        wait_for(lambda: "fed: ok" in sh(f"cat {MIC_FEED_LOG}"), 15, "the voice fed to the microphone")
        adb("emu", "gsm", "call", CONTACT)
        wait_more(r"callwatch: ringing", rings, 15, f"{CONTACT} to ring")
        time.sleep(2)
        answer_ring(f"the call from {CONTACT}")
        wait_more(r"off-hook \(", answers, 15, f"the call from {CONTACT} to be answered")
        wait_more(voice_path, paths, 10, "the call to start on its voice path")
        # The second: the tone 8 s after the stand-in starts, your voice heard
        # alone on the mixer before it (1.5 s of it at least: the warm-up, and
        # the second the balance waits for). Simulated with the tone at 6 s,
        # a switch to the mixer 3.5 s after the start left too little of it
        # (review, 2026-12-13); the AVDs switch within about a second. Before
        # the tone from the start: their level is kept from one stretch to
        # the next, so after it the cut would start before the tone, over the
        # stand-in's silence, and a stretch with no tone at all would pass
        # (review, 2026-12-13).
        for tone, after, seconds in ((False, 0, 10), (True, 8, 14), (True, 0, 6)):
            # Counted first: a pass must not take the one before's lines.
            mixers, backs = count(to_mixer), count(back)
            # The call settled on its voice path, as mode_switch lets it.
            time.sleep(2)
            fake_call_up(tone=tone, tone_after=after)
            wait_more(to_mixer, mixers, 10, "the switch to the mixer")
            time.sleep(seconds)
            fake_call_down()
            wait_more(back, backs, 10, "the switch back to the call capture")
        time.sleep(2)
        adb("emu", "gsm", "cancel", CONTACT)
        recorded = exact("_in_TestKept")
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}\nthe feed: {sh(f'cat {MIC_FEED_LOG}')[-600:]}") from e
    finally:
        # Its own adb shell: a pkill on one line with the launch would match it.
        quietly(sh, "pkill -f '[M]icFeedProbe'")
        quietly(fake_call_down)
        adb("emu", "gsm", "cancel", CONTACT)
        try:
            wait_for(phone_idle, 10, "")
        except TimeoutError:
            print("     (the call would not end after quiet_side)")
    report = diag("callreport")
    stretches = re.findall(r"\d s  (the call capture|the mixer)", report)
    assert stretches == ["the call capture", "the mixer", "the call capture", "the mixer", "the call capture",
                         "the mixer", "the call capture"], f"stretches {stretches}:\n{report}"
    # Your side's level in each stretch on the mixer: the line after the
    # stretch's own (diag's answer comes as logcat lines, each prefixed).
    lines = report.splitlines()
    lefts = [float(m.group(1)) for i, line in enumerate(lines[:-1]) if "the mixer: " in line
             for m in [re.search(r"left \(you, the microphone\) (-[\d.]+) dB", lines[i + 1])] if m]
    assert len(lefts) == 3, f"no level of your side in each stretch on the mixer (the feed did not reach it?):\n{report}"
    rights = [float(m.group(1)) if m else None for i, line in enumerate(lines[:-1]) if "the mixer: " in line
              for m in [re.search(r"right \(the other side, the copy\) (-[\d.]+) dB", lines[i + 1])]]
    # Each part as the report writes it whole (LogLinesTest).
    side = re.search(r"Your side: raised by up to \+([\d.]+) dB, \+([\d.]+) dB on average while you spoke", report)
    voice = re.search(r"your voice came in at (-[\d.]+) dB", report)
    assert side and voice, f"your side not raised:\n{report}"
    most, came = float(side.group(1)), float(voice.group(1))
    # The voice reached the microphone at the level it was fed, about: the
    # level the report measures is the bursts' with their fades.
    assert abs(came - QUIET_VOICE_DBFS) <= 3, f"your voice came in at {came} dB, fed at {QUIET_VOICE_DBFS}:\n{report}"
    assert 10 <= most <= 18, f"raised by up to {most} dB:\n{report}"
    # Raised with the other side silent; as it came with their tone playing.
    assert lefts[0] >= lefts[2] + 6, f"your side's stretches on the mixer at {lefts}:\n{report}"
    assert "nothing came from the other side" not in report, f"the tone was not heard as the other side:\n{report}"
    # Their tone brought down to meet your side, raised to -25 dBFS: by the
    # gap (all of it from 6 dB), 18 dB at most (MicLevel.cutFor, 1.18.2).
    theirs = re.search(r"Their side: brought down by up to ([\d.]+) dB to meet yours", report)
    theirs_in = re.search(r"their voice came in at (-[\d.]+) dB", report)
    assert theirs and theirs_in, f"their side not brought down:\n{report}"
    cut, loud = float(theirs.group(1)), float(theirs_in.group(1))
    assert loud + 25 >= 6, f"their tone came in at {loud} dB, under the 6 dB a whole cut needs:\n{report}"
    assert abs(cut - min(18, loud + 25)) <= 1.5, f"their side at {loud} dB brought down by {cut} dB:\n{report}"
    # In the file: the third stretch, their tone throughout, held brought
    # down by the cut. Read from the recording's own levels, not the
    # report's sum: a cut said and not applied fails here.
    assert len(rights) == 3 and rights[2] is not None, f"no level of their side on the third mixer stretch:\n{report}"
    # Under it a little, never over: the zeros at the stretch's ends, before
    # the copy carries the tone and after the stand-in goes, pull its level
    # down (simulated: 0.2 to 1.1 dB under). A cut ramped up again from 0
    # comes 0.3 to 2.1 dB over, by how late the tone starts in the stretch:
    # over 0.5 up to 0.4 s late (review, simulated, 2026-12-13).
    assert -2.5 <= rights[2] - (loud - cut) <= 0.5, \
        f"their tone at {rights[2]} dB in the file's third mixer stretch, in at {loud} and cut {cut}:\n{report}"
    return (f"{recorded}; your side fed at {QUIET_VOICE_DBFS} dBFS came in at {came} dB, raised by up to +{most} dB: "
            f"{lefts[0]} dB on the mixer with the other side silent, {lefts[2]} dB with their tone; "
            f"their tone in at {loud} dB, brought down by up to {cut} dB, {rights[2]} dB in the file")


MIC_FEED_LEAK_FLAG = "/data/local/tmp/micfeed-leak"
# How far under the stand-in's voice MicFeedProbe plays it into the
# recorder's microphone in speaker_leak: as the Honor's speaker brought the
# other side back (WhatsApp, 2026-12-13: 4 dB over their copy brought down).
LEAK_UNDER_DB = 6
# speaker_leak's second call: your voice, loud, talking through all of
# theirs with none of theirs in the microphone.
TALK_THROUGH_DBFS = -25


def speaker_leak():
    """The other side's voice coming back into the recorder's microphone, as
    on the speaker, brought down under their side (MicLevel, 1.18.2), in two
    phone calls the stand-in moves to the mixer, as quiet_side's. The
    stand-in plays a voice's spectrum - a tone teaches nothing of their
    voice in the microphone - at -15 dBFS, 6 dB softer every other 2 s of the
    phone's clock, and makes MicFeedProbe's flag as it starts; MicFeedProbe
    feeds every MIC capture a quiet voice of yours (quiet_side's) and, while
    the flag is there, the stand-in's voice 6 dB under it by the same clock:
    their voice on the speaker, rising and falling with their copy. The
    check stops the stand-in before it removes the flag: their copy ends at
    once, and the feed plays out what it has written. Their voice a moment
    past their copy is never counted as following it; their copy a moment
    past their voice was, and in the other order the adb call between took
    the r the check reads under 0.5 (review, simulated, 2026-12-14: 4 of 10
    phases with 200 ms of copy alone).

    The first call: your voice heard alone for 8 s, then their voice for 16
    s; then a second stretch with their voice throughout, the call's volume
    turned up 10 s into it and back down 10 s later. The report must say
    their voice in your microphone was learnt (about 6 dB under their
    copy), taken for theirs (rising and falling with it), and brought down:
    by the cut on their side and 14 dB more; that the volume moved and it
    was learnt again (the feed's voice does not move with it: learnt the
    same); and the second stretch's file must hold your side well under
    theirs. The second call: no leak, your
    voice loud through all of theirs, never shown to follow it: nothing
    brought down, your side as it came in the file. Before Android 14 the
    shell may not copy a call's audio, and no call goes through the mixer."""
    if int(sh("getprop ro.build.version.sdk").strip()) < 34:
        return "no copy of a call's audio before Android 14: no call through the mixer for a voice to come back in"
    voice_path = r"recording: the call's voice path \(audio mode 2"
    to_mixer = r"recording: the call plays through the mixer now \(audio mode 3\)"
    back = r"recording: the call is back on the modem's voice path \(audio mode 2\)"

    def logs():
        return (f"the stand-in: {sh(f'cat {FAKE_CALL_LOG}')[-600:]}\n"
                f"the feed: {sh(f'cat {MIC_FEED_LOG}')[-600:]}")

    def call(feed_dbfs, leak, stretches):
        """A call with MicFeedProbe at [feed_dbfs], its leak on if [leak];
        each stretch on the mixer the stand-in's voice from [after] s, for
        [seconds] s of it, the call's volume a step up at each of [ups] s
        of it and back down 10 s later. The recording's name and the
        report."""
        rings, answers, paths = count(r"callwatch: ringing"), count(r"off-hook \("), count(voice_path)
        try:
            prepare_fake_call()
            sh(f"rm -f {MIC_FEED_LOG} {MIC_FEED_LEAK_FLAG}")
            # Fed for longer than the waits below can take, all at their cap.
            sh("CLASSPATH=/data/local/tmp/voip-probe.jar setsid nohup app_process / "
               f"com.jemcik.jemrec.probe.MicFeedProbe {feed_dbfs} 240"
               + (f" leak {LEAK_UNDER_DB}" if leak else "") + f" < /dev/null > {MIC_FEED_LOG} 2>&1 &")
            wait_for(lambda: "fed: ok" in sh(f"cat {MIC_FEED_LOG}"), 15, "the voice fed to the microphone")
            adb("emu", "gsm", "call", CONTACT)
            wait_more(r"callwatch: ringing", rings, 15, f"{CONTACT} to ring")
            time.sleep(2)
            answer_ring(f"the call from {CONTACT}")
            wait_more(r"off-hook \(", answers, 15, f"the call from {CONTACT} to be answered")
            wait_more(voice_path, paths, 10, "the call to start on its voice path")
            for after, seconds, ups in stretches:
                mixers, backs = count(to_mixer), count(back)
                # Counted, as the feed's log keeps the stretch before's.
                leaks = sh(f"cat {MIC_FEED_LOG}").count("fed: leak on")
                # The call settled on its voice path, as mode_switch lets it.
                time.sleep(2)
                fake_call_up(tone=True, tone_after=after, sway=True, leak=True)
                wait_more(to_mixer, mixers, 10, "the switch to the mixer")
                # By the stand-in's own count of its voice, not the Mac's
                # clock: the switch and the sound's start each take a while.
                for up in ups:
                    for at, key in ((up, "KEYCODE_VOLUME_UP"), (up + 10, "KEYCODE_VOLUME_DOWN")):
                        wait_for(lambda at=at: f"fakecall: sound {at} s" in sh(f"cat {FAKE_CALL_LOG}"),
                                 after + at + 15, f"{at} s of the stand-in's voice")
                        # In a call the keys move the call's volume. Up
                        # first, then down: quieten() leaves the call's
                        # stream at its lowest, 1, where a press down moves
                        # nothing; up then down moves it twice from there or
                        # from Android's default and leaves it as it was.
                        # Only at its highest would up move nothing, and no
                        # check turns it up there (review, 2026-12-14).
                        sh(f"input keyevent {key}")
                wait_for(lambda: f"fakecall: sound {seconds} s" in sh(f"cat {FAKE_CALL_LOG}"),
                         after + seconds + 15, f"{seconds} s of the stand-in's voice")
                if leak:
                    wait_for(lambda: sh(f"cat {MIC_FEED_LOG}").count("fed: leak on") > leaks, 1,
                             "the feed to play their voice")
                # Their copy stopped first, then their voice (above).
                fake_call_down()
                sh(f"rm -f {MIC_FEED_LEAK_FLAG}")
                wait_more(back, backs, 10, "the switch back to the call capture")
            time.sleep(2)
            adb("emu", "gsm", "cancel", CONTACT)
            recorded = exact("_in_TestKept")
        except Exception as e:
            raise RuntimeError(f"{e}\n{what_happened()}\n{logs()}") from e
        finally:
            # Its own adb shell: a pkill on one line with the launch would match it.
            quietly(fake_call_down)
            quietly(sh, f"rm -f {MIC_FEED_LEAK_FLAG}")
            quietly(sh, "pkill -f '[M]icFeedProbe'")
            quietly(adb, "emu", "gsm", "cancel", CONTACT)
            try:
                wait_for(phone_idle, 10, "")
            except TimeoutError:
                print("     (the call would not end after speaker_leak)")
        return recorded, diag("callreport")

    def mixer_levels(report):
        """Each stretch on the mixer, its file's left and right, dB."""
        lines = report.splitlines()
        found = []
        for i, line in enumerate(lines[:-1]):
            if "the mixer: " in line:
                left = re.search(r"left \(you, the microphone\) (-[\d.]+) dB", lines[i + 1])
                right = re.search(r"right \(the other side, the copy\) (-[\d.]+) dB", lines[i + 1])
                found.append((float(left.group(1)) if left else None, float(right.group(1)) if right else None))
        return found

    # The second stretch long, as its first 4 s or so, before their voice is
    # shown to follow, count in its level as they came: about 5 dB under
    # their side over 40 s, about 2 dB over it as it came (estimated from the
    # fed levels, the copy reading 2 dB over what the stand-in plays).
    recorded, report = call(QUIET_VOICE_DBFS, True, ((8, 16, ()), (0, 40, (10,))))
    # Each part as the report writes it whole (LogLinesTest).
    down = re.search(r"Their voice in your microphone: brought down by up to ([\d.]+) dB", report)
    learnt = re.search(r"your microphone ([\d.]+) dB (under|over) the loudest of their side while they spoke", report)
    follows = re.search(r"rising and falling with it at r (-?[\d.]+)", report)
    over = re.search(r"you heard over them for ([\d.]+) s", report)
    cut = re.search(r"Their side: brought down by up to ([\d.]+) dB to meet yours, ([\d.]+) dB on average while they"
                    r" spoke", report)
    theirs_in = re.search(r"their voice came in at (-[\d.]+) dB", report)
    for part, what in ((down, "their voice in your microphone brought down"), (learnt, "how loud it came"),
                       (follows, "whether it rose and fell with theirs"), (over, "how long you were heard over them"),
                       (cut, "their side brought down"), (theirs_in, "how loud their side came")):
        assert part, f"the report says nothing of {what}:\n{report}"
    coupling = float(learnt.group(1)) * (-1 if learnt.group(2) == "under" else 1)
    r, most, heard = float(follows.group(1)), float(down.group(1)), float(over.group(1))
    cut_db, cut_avg, loud = float(cut.group(1)), float(cut.group(2)), float(theirs_in.group(1))
    # Learnt near what was fed: 6 dB under the voice the stand-in plays,
    # which its copy reads up to 2 dB louder (about -13 for -15, quiet_side);
    # and under it, as their copy's level is its loudest of the last 150 ms.
    assert -11 <= coupling <= -3, f"their voice learnt {coupling} dB against their copy, fed {-LEAK_UNDER_DB}:\n{report}"
    assert r >= 0.5, f"their voice in your microphone not taken for theirs (r {r}):\n{report}"
    # Their side brought down to meet yours, raised to -25 dBFS
    # (quiet_side's): on average while they spoke, as their voice's level
    # is. The most comes where the cut's 10 s window holds more of their
    # louder turns - the stand-in's voice 6 dB softer every other 2 s - and
    # ran 0.4 to 1.6 dB over that in the seven reports kept, the average
    # within 0.6 (2026-12-17: 9.5 dB the most, 7.7 on average, for -17.1
    # dB on the Android 14 AVD): the most held under 3 dB over, so a cut
    # that overshoots still fails. quiet_side's tone is steady, and its
    # most is held to its level: there the average ran 1.3 to 1.9 dB under,
    # the cut rising at the tone's start. Their voice in your microphone by
    # the most, the coupling and 14 dB: no more, no less, 30 at most.
    target = min(18, loud + 25)
    assert abs(cut_avg - target) <= 1.5, \
        f"their side at {loud} dB brought down by {cut_avg} dB on average:\n{report}"
    assert cut_db - target <= 3, f"their side at {loud} dB brought down by up to {cut_db} dB:\n{report}"
    assert abs(most - min(30, coupling + cut_db + 14)) <= 2.5, \
        f"brought down by up to {most} dB, learnt {coupling}, their cut {cut_db}:\n{report}"
    # Your voice, 13 dB or more under theirs in your microphone, is never
    # heard over it: brought down with it (the stated cost).
    assert heard < 1, f"you heard over them for {heard} s, your voice under theirs:\n{report}"
    # The volume's steps seen, each learnt again: said once, the second as a
    # repeat of the first (CallReport.note).
    assert re.search(r"the call's volume moved: how loud their voice comes back learnt again", report), \
        f"the call's volume moved twice, unsaid:\n{report}"
    # In the file, read from the recording's own levels: the second
    # stretch, their voice throughout.
    levels = mixer_levels(report)
    assert len(levels) == 2 and None not in levels[1], f"no levels of the second stretch on the mixer:\n{report}"
    left, right = levels[1]
    assert left <= right - 3, f"your side at {left} dB in the file, theirs at {right}, with their voice in it:\n{report}"

    talk_recorded, talk_report = call(TALK_THROUGH_DBFS, False, ((0, 20, ()),))
    # Your voice through all of theirs, none of theirs in the microphone:
    # learnt as what your microphone hears while they talk, never shown to
    # follow their copy, and nothing brought down.
    line = re.search(r"Their voice in your microphone: not brought down", talk_report)
    r_talk = re.search(r"rising and falling with it at r (-?[\d.]+)", talk_report)
    assert line, f"your voice through theirs brought down:\n{talk_report}"
    assert r_talk and float(r_talk.group(1)) < 0.5, f"your voice taken for theirs:\n{talk_report}"
    talk_levels = mixer_levels(talk_report)
    assert len(talk_levels) == 1 and talk_levels[0][0] is not None, f"no level of your side on the mixer:\n{talk_report}"
    # Your bursts with their fades and gaps: about 2.5 dB under the fed level.
    assert talk_levels[0][0] >= TALK_THROUGH_DBFS - 5, \
        f"your side at {talk_levels[0][0]} dB in the file, fed at {TALK_THROUGH_DBFS}:\n{talk_report}"
    return (f"{recorded}; their voice fed {LEAK_UNDER_DB} dB under, learnt {coupling} dB under their copy, r {r}, "
            f"brought down by up to {most} dB with their side cut {cut_db} dB; in the file yours {left} dB, theirs "
            f"{right} dB. {talk_recorded}: your voice through theirs, r {float(r_talk.group(1))}, not brought down, "
            f"{talk_levels[0][0]} dB in the file")


# ear_echo: their voice back in the recorder's microphone 14 dB under
# their copy, as at the Honor's earpiece (WhatsApp, 2026-12-15: 13 to 14 dB
# under, 74 ms late), and how far after the stand-in plays it the first call
# has MicFeedProbe play it: where 150 ms landed 51 ms after their copy on one
# boot of the Android 16 AVD and 200 ms before it on another, 250 ms puts it
# mid-range, 20 to 250 ms after or 200 ms before (2026-12-15).
EAR_ECHO_DB = 14
EAR_ECHO_MS = 250
# Where the second call's echo is aimed, from the first's: their side 150 ms
# later where the first lined up yours, yours 70 ms where it lined up theirs.
# The emulator's paths moved 78 ms later between two calls of one boot
# (Android 16, 2026-12-15): aimed so, a move of -100 to +130 ms still lands
# in the range, or within 20 ms of their copy, where nothing moves. Where the
# first moved nothing the second must, and is aimed at yours 40 ms, in the
# middle of where the paths go: their delay was 14 to 334 ms in the 26 calls
# kept, and up to 111 ms apart from one call to the next (2026-12-19). Aimed at
# theirs 150 ms, as it was up to 1.19.2, the 13 of them under 150 ms land
# beyond the range: on 16 the first landed 5 ms off and the second nowhere in
# reach, each allowed, and the check failed. Aimed so, only one of 190 to
# 230 ms moves nothing, and none of the 26 was: 178 and 249 were the nearest.
# By 2026-12-21: -15 to 369 ms in the 73 calls kept that lined up, and the
# second of the 28 pairs from 2026-12-16 59 ms earlier to 157 ms later than
# the first (EAR_ECHO_BEYOND_MS).
EAR_ECHO_THEIRS_MS = 150
EAR_ECHO_YOURS_MS = 70
EAR_ECHO_AFTER_NONE_MS = 40
# Where the first landed out past 250 ms, later than asked (BEYOND): the
# second at their side 85 ms, as if the paths took nothing off. In the 28
# pairs kept from 2026-12-16 to 21 that both lined up (the three the
# emulator's fault may have reached left out), the second landed 59 ms earlier to 157 ms
# later than the first, each by its aim: from 85 that is 26 to 242 ms, all in
# the range and clear of the 20 to 25 ms edge, where the first came just past
# 250; where it came 50 ms past, as on the Android 14 AVD (2026-12-21), 3 of
# the 28 land beyond again (150 would leave 5).
EAR_ECHO_BEYOND_MS = 85
# held()'s word for a call whose echo landed out of the range.
BEYOND = ("beyond", False)


def at_range_edge(last_ms, found, searches):
    """An echo just out of the recorder's range (LagSearch: 250 ms after
    their copy to 200 before), by what its searches found: under half of
    them anything, the last within 5 ms of either end - a search in reach of
    the peak's side but not of the peak finds it now and then. 201.6 ms
    before their copy, measured in the saved file, it was found in 8 of 29
    searches, the last at -199.4 ms (the Android 16 AVD, 2026-12-25; until
    then only the 250 ms end was known here, and the check failed)."""
    return 2 * found < searches and (last_ms >= 245 or last_ms <= -195)


def ear_echo():
    """The other side's voice coming back into the recorder's microphone
    late, as at the Honor's earpiece, lined up with their side (EchoLineUp,
    1.18.2), in two phone calls the stand-in moves to the mixer, as
    speaker_leak's. The stand-in plays a talker - syllables at pitches of
    their own, pauses between: a loop of one sound has no one lag to find -
    and MicFeedProbe plays the same talker into the microphone 14 dB under
    it, a set time after the stand-in plays it, by the start the stand-in
    leaves in the flag. Each call: 30 s of their talk.

    Where that lands against their copy in the file is the emulator's: with
    the same 150 ms asked it came 51 ms after their copy on one boot of the
    Android 16 AVD and 200 ms before it on another, their copy waiting all
    200 ms the recorder lets it (2026-12-15; the feed then made its talker
    after it had fixed the echo's place, since made first). So each call is
    held to what its own echo asks, as Copy a report says it: lined up -
    their side later where the echo comes after their copy, yours where
    before - by 20 to 250 ms (200 before), the last search within 2 ms of
    that, and the move in the recorder's own log (logcat's buffer can lose
    it in a call's flood of lines); or, where the echo came within 20 ms of
    their copy, nothing moved, the report's closest copy then standing over
    its best further one. The second call is aimed at the other side of
    their copy from where the first landed, by the paths' delay the first
    showed (your side 40 ms later where the first moved nothing), and one
    call at least must be lined up. No search may fail. Before Android 14
    the shell may not copy a call's audio, and no call goes through the
    mixer."""
    if int(sh("getprop ro.build.version.sdk").strip()) < 34:
        return "no copy of a call's audio before Android 14: no call through the mixer for a voice to come back in"
    voice_path = r"recording: the call's voice path \(audio mode 2"
    to_mixer = r"recording: the call plays through the mixer now \(audio mode 3\)"
    back = r"recording: the call is back on the modem's voice path \(audio mode 2\)"
    talk = 30
    moved_line = r"voip: (their|your) side [\d.]+ ms later, onto their voice in your microphone"

    def call(echo_ms):
        """A call, MicFeedProbe playing the stand-in's talker [echo_ms] after
        it; the recording's name, the report, the moves the recorder logged
        and the searches it logged failed - read before the report, which
        clears the log (diag)."""
        rings, answers, paths = count(r"callwatch: ringing"), count(r"off-hook \("), count(voice_path)
        mixers, backs = count(to_mixer), count(back)
        capture_out = "/data/local/tmp/jemrec-capture.out"
        lines = len(sh(f"cat {capture_out}").splitlines())
        try:
            prepare_fake_call()
            sh(f"rm -f {MIC_FEED_LOG} {MIC_FEED_LEAK_FLAG}")
            sh("CLASSPATH=/data/local/tmp/voip-probe.jar setsid nohup app_process / "
               f"com.jemcik.jemrec.probe.MicFeedProbe {QUIET_VOICE_DBFS} 240 echo {EAR_ECHO_DB} {echo_ms}"
               f" < /dev/null > {MIC_FEED_LOG} 2>&1 &")
            wait_for(lambda: "fed: ok" in sh(f"cat {MIC_FEED_LOG}"), 15, "the voice fed to the microphone")
            adb("emu", "gsm", "call", CONTACT)
            wait_more(r"callwatch: ringing", rings, 15, f"{CONTACT} to ring")
            time.sleep(2)
            answer_ring(f"the call from {CONTACT}")
            wait_more(r"off-hook \(", answers, 15, f"the call from {CONTACT} to be answered")
            wait_more(voice_path, paths, 10, "the call to start on its voice path")
            time.sleep(2)
            fake_call_up(tone=True, speech=True)
            wait_more(to_mixer, mixers, 10, "the switch to the mixer")
            wait_for(lambda: "fed: echo on" in sh(f"cat {MIC_FEED_LOG}"), 5, "the feed to play their talker")
            wait_for(lambda: f"fakecall: sound {talk} s" in sh(f"cat {FAKE_CALL_LOG}"), talk + 15,
                     f"{talk} s of the stand-in's talker")
            fake_call_down()
            sh(f"rm -f {MIC_FEED_LEAK_FLAG}")
            wait_more(back, backs, 10, "the switch back to the call capture")
            time.sleep(2)
            adb("emu", "gsm", "cancel", CONTACT)
            recorded = exact("_in_TestKept")
            said = "\n".join(sh(f"cat {capture_out}").splitlines()[lines:])
            moves, fails = len(re.findall(moved_line, said)), len(re.findall(r"the echo search failed", said))
            fed = re.search(r"fed: echo on.*", sh(f"cat {MIC_FEED_LOG}"))
        except Exception as e:
            raise RuntimeError(f"{e}\n{what_happened()}\n"
                               f"the stand-in: {sh(f'cat {FAKE_CALL_LOG}')[-600:]}\n"
                               f"the feed: {sh(f'cat {MIC_FEED_LOG}')[-600:]}") from e
        finally:
            quietly(fake_call_down)
            quietly(sh, f"rm -f {MIC_FEED_LEAK_FLAG}")
            quietly(sh, "pkill -f '[M]icFeedProbe'")
            quietly(adb, "emu", "gsm", "cancel", CONTACT)
            try:
                wait_for(phone_idle, 10, "")
            except TimeoutError:
                print("     (the call would not end after ear_echo)")
        report = diag("callreport") + f"\n(the feed: {fed.group(0) if fed else 'no echo on line'})"
        return recorded, report, moves, fails

    def held(report, moves, fails):
        """The call held to what its echo asked, by the report: (the lag
        lined up or settled on in ms, + their side later, - yours; whether
        it moved), None where nothing was found where it can be, or BEYOND
        where nothing stood out, the echo out of the range. Lined
        up: the last search within 2 ms of it, in the range, found in 4
        searches or more, the move in the recorder's log. Settled on with
        the move still waiting for a quiet moment at the call's end - your
        side waits on the feed's own voice, which never pauses, 10 s - the
        same but the move. Nothing: the closest copy within 20 ms of their
        side over the best further one, as the recorder's own search weighs
        the two (LagSearch.Estimate), or that best within 25 ms (on the
        floor's edge searches come and go). With nothing anywhere both are
        noise, 0.00 to 0.05 in the reports kept, and either may be the
        larger: an echo beyond then reads as nothing near in about 1 call of
        10, by how many lags each side covers, its second call aimed for
        that and out of reach - a failure to trace, never a pass. A cut
        such as twice the best could fail a real echo near their copy: a
        report that lines one up prints no peak, but new_messengers' echoes,
        found further in 16 and 18 of 20 searches, peaked at 0.04 and 0.05
        (2026-12-21). Beyond: found in a quarter of the searches or fewer,
        or found in under half, the last found within 5 ms of an end of
        the range (at_range_edge) - there searches come and go too, and the last
        one's best may be elsewhere: loud_enough's calls at 247 to 250 ms
        were found in 6 to 8 of 17 or 18, one's last best at 36.2 ms
        (2026-12-21), where an echo in reach was found in 17 of 30 or more.
        A best at the edge alone is not taken: one found often in reach and
        never lined up would pass so - nothing standing out for long,
        the echo landed out of the range, as the paths can put it, in either
        call: on the Android 14 AVD the first, aimed 250 ms, came 300 ms
        after their copy in the file (its level rising and falling with
        theirs at r 0.95 there, 2026-12-21), the first in the calls kept to
        come later than asked by more than 15 ms; searching to 250 ms, the
        recorder found noise in 1 of 29 searches, at -23.7 ms, the last
        one's best at -156.3 ms and 6.9 times the rest. Noise crosses the
        recorder's own 8 times (LagSearch.MIN_PROMINENCE) now and then: on
        the Android 15 AVD 3 of 29 searches, the last among them, at 0.03 and
        30 ms off where 150 was aimed (2026-12-17), where an echo in reach
        was found in 17 of 30 searches or more in the reports kept. Each part
        as the report writes it whole (LogLinesTest)."""
        assert not fails and "the search failed" not in report, f"a search failed:\n{report}"
        assert not re.search(r"(?:, going to )(?:none)", report) and "dropped by a change" not in report \
            and "nothing now, the two as captured" not in report, \
            f"the line-up undone with no change of route:\n{report}"
        found = re.search(r"found in (\d+) of (\d+) searches(?:, the last at )(-?[\d.]+) ms", report)
        line = re.search(r"Lined up: (their|your) side ([\d.]+) ms later, onto their voice in your microphone", report)
        waiting = (re.search(r"(their|your)(?: side to go )([\d.]+)(?: ms later)(?:, waiting for a quiet moment)", report)
                   or re.search(r"(?:, going to )(their|your)(?: side )([\d.]+)(?: ms later)"
                                r"(?:, waiting for a quiet moment)", report))
        # Applied and going elsewhere: moved once already, and moving again.
        going = re.search(r"Lined up: (their|your) side ([\d.]+) ms later(?: \(upside down\))?(?:, going to )", report)
        if line or waiting:
            got = waiting or line
            lag = float(got.group(2)) * (1 if got.group(1) == "their" else -1)
            assert found, f"the report says nothing of the searches:\n{report}"
            last = float(found.group(3))
            assert abs(last - lag) <= 2, f"lined up by {lag} ms, the last search at {last}:\n{report}"
            assert 20 <= abs(lag) <= (250 if lag > 0 else 200), f"lined up by {lag} ms:\n{report}"
            assert int(found.group(1)) >= 4, f"found in {found.group(1)} searches:\n{report}"
            moved = bool(line or going)
            if moved:
                assert moves >= 1, f"the recorder logged no move:\n{report}"
            return lag, moved
        nothing = re.search(r"Lined up: (?:nothing, their voice )(?:not )?(?:found in your microphone 20 ms or more"
                            r" from their side)", report)
        seen = re.search(r"the last search's best (-?[\d.]+) ms off at (-?[\d.]+), ([\d.]+) times the rest,"
                         r"(?: the closest copy )(-?[\d.]+) ms off at ([\d.]+)", report)
        assert nothing and seen, f"the report says nothing of the line-up:\n{report}"
        best, peak, over, closest, near = (float(seen.group(1)), abs(float(seen.group(2))), float(seen.group(3)),
                                           float(seen.group(4)), float(seen.group(5)))
        searches = re.search(r"found in (\d+) of (\d+) searches(?:, the last at (-?[\d.]+) ms)?", report)
        seldom = bool(searches) and 4 * int(searches.group(1)) <= int(searches.group(2))
        edge = bool(searches and searches.group(3)
                    and at_range_edge(float(searches.group(3)), int(searches.group(1)), int(searches.group(2))))
        if near > peak or abs(best) < 25:
            return None
        assert seldom or edge, \
            (f"their voice not found: the last search's best {best} ms off at {peak}, {over} times the rest, the "
             f"closest copy {closest} ms off at {near}:\n{report}")
        return BEYOND

    recorded, report, moves, fails = call(EAR_ECHO_MS)
    first = held(report, moves, fails)
    # The other side of their copy from the first, or a little before it
    # where the first found nothing: the paths took EAR_ECHO_MS - first off it.
    # Beyond the range, the first came later than asked, out past 250 ms:
    # the most the paths took off in the calls kept, 369 ms, leaves it at
    # -119, short of the 200 before. The second as EAR_ECHO_BEYOND_MS says.
    if first is BEYOND:
        second_ms = EAR_ECHO_BEYOND_MS
    else:
        lag1 = first[0] if first else 0
        aim = -EAR_ECHO_AFTER_NONE_MS if not first else EAR_ECHO_THEIRS_MS if lag1 <= 0 else -EAR_ECHO_YOURS_MS
        second_ms = round(EAR_ECHO_MS - lag1 + aim)
    second_recorded, second_report, second_moves, second_fails = call(second_ms)
    second = held(second_report, second_moves, second_fails)
    assert any(h not in (None, BEYOND) and h[1] for h in (first, second)), \
        f"neither call lined up, a move made:\n{report}\n{second_report}"

    def said(held_as):
        if held_as is None:
            return "nothing lined up, none found where it can be"
        if held_as is BEYOND:
            return "nothing lined up, none standing out: out of the range"
        lag, moved = held_as
        return f"{'their' if lag > 0 else 'your'} side {abs(lag)} ms later{'' if moved else ', the move waiting'}"

    return (f"{recorded}: their talker played {EAR_ECHO_MS} ms after it, {said(first)}; "
            f"{second_recorded}: played {second_ms} ms after it, {said(second)}")


# loud_enough: how long the call stays on the mixer before the report is
# read - the raise waits for 3 s of it and rises at 6 dB a second.
LOUD_ENOUGH_MIXER_S = 24


def loud_enough():
    """A recording raised as a whole where it comes quiet (Loudness,
    1.18.2), as Copy a report measures it going into the file (BS.1770:
    the meter LoudnessTest holds to the EBU's own signals). A phone call
    moved to the mixer as quiet_side's: your side fed at -40 dBFS and
    raised to -25 by MicLevel, the stand-in's talker from 8 s brought down
    to meet it - a call quieter than -18 LUFS. A talker, with its pauses,
    not a tone: a tone held through your pauses is the quietest the call
    gets, which the raise takes for its noise, as WebRTC's AGC2 would, and
    does not raise. After 24 s there, measured anew from the move, the
    report must say its last stretch at -18 within 2 LU.
    Then back on the call capture - on the emulators one signal at about -8
    dBFS in both channels, which the call capture's levelling leaves alone
    (CallSides) - the raise must come down: +0.0 dB at the end. Before
    Android 14 the shell may not copy a call's audio, and no call goes
    through the mixer."""
    if int(sh("getprop ro.build.version.sdk").strip()) < 34:
        return "no copy of a call's audio before Android 14: no call through the mixer to raise"
    voice_path = r"recording: the call's voice path \(audio mode 2"
    to_mixer = r"recording: the call plays through the mixer now \(audio mode 3\)"
    back = r"recording: the call is back on the modem's voice path \(audio mode 2\)"
    rings, answers, paths = count(r"callwatch: ringing"), count(r"off-hook \("), count(voice_path)
    try:
        prepare_fake_call()
        sh(f"rm -f {MIC_FEED_LOG}")
        # Fed for longer than the waits below can take at their caps.
        sh("CLASSPATH=/data/local/tmp/voip-probe.jar setsid nohup app_process / "
           f"com.jemcik.jemrec.probe.MicFeedProbe {QUIET_VOICE_DBFS} 150 < /dev/null > {MIC_FEED_LOG} 2>&1 &")
        wait_for(lambda: "fed: ok" in sh(f"cat {MIC_FEED_LOG}"), 15, "the voice fed to the microphone")
        adb("emu", "gsm", "call", CONTACT)
        wait_more(r"callwatch: ringing", rings, 15, f"{CONTACT} to ring")
        time.sleep(2)
        answer_ring(f"the call from {CONTACT}")
        wait_more(r"off-hook \(", answers, 15, f"the call from {CONTACT} to be answered")
        wait_more(voice_path, paths, 10, "the call to start on its voice path")
        time.sleep(2)
        mixers, backs = count(to_mixer), count(back)
        fake_call_up(tone=True, tone_after=8, speech=True)
        wait_more(to_mixer, mixers, 10, "the switch to the mixer")
        time.sleep(LOUD_ENOUGH_MIXER_S)
        during = diag("callreport")
        fake_call_down()
        wait_more(back, backs, 10, "the switch back to the call capture")
        # The call capture's first blocks measured, the raise down from them.
        time.sleep(3)
        adb("emu", "gsm", "cancel", CONTACT)
        recorded = exact("_in_TestKept")
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}\nthe feed: {sh(f'cat {MIC_FEED_LOG}')[-600:]}") from e
    finally:
        # Its own adb shell: a pkill on one line with the launch would match it.
        quietly(sh, "pkill -f '[M]icFeedProbe'")
        quietly(fake_call_down)
        # The talker's flag, which a stand-in stopped by pkill leaves.
        quietly(sh, f"rm -f {MIC_FEED_LEAK_FLAG}")
        adb("emu", "gsm", "cancel", CONTACT)
        try:
            wait_for(phone_idle, 10, "")
        except TimeoutError:
            print("     (the call would not end after loud_enough)")
    report = diag("callreport")
    # Each part as the report writes it whole (LogLinesTest).
    raised = re.search(r"Made louder: by up to \+([\d.]+) dB as a whole, \+([\d.]+) dB at the end", during)
    lately = re.search(r"the last (\d+) s at (-[\d.]+) LUFS", during)
    assert raised and lately, f"nothing said of the raise on the mixer:\n{during}"
    most, now = float(raised.group(1)), float(raised.group(2))
    seconds, level = int(lately.group(1)), float(lately.group(2))
    assert now >= 3, f"raised by +{now} dB after {LOUD_ENOUGH_MIXER_S} s on the mixer:\n{during}"
    # Measured from the move: the window holds the mixer's stretch alone -
    # about 24 s, the report read a moment later; from before the move it
    # holds the full 30.
    assert seconds <= LOUD_ENOUGH_MIXER_S + 4, f"its last {seconds} s measured, from before the move:\n{during}"
    assert abs(level + 18) <= 2, f"its last {seconds} s at {level} LUFS, not -18:\n{during}"
    ended = re.search(r"Made louder: by up to \+([\d.]+) dB as a whole, \+([\d.]+) dB at the end", report)
    assert ended, f"nothing said of the raise at the end:\n{report}"
    assert float(ended.group(2)) == 0, \
        f"still raised by +{ended.group(2)} dB on the call capture's -8 dBFS:\n{report}"
    held = re.search(r"peaks held under -2 dBTP in ([\d.]+)% of it", report)
    return (f"{recorded}; on the mixer raised by up to +{most} dB, +{now} after {LOUD_ENOUGH_MIXER_S} s, "
            f"its last {seconds} s at {level} LUFS; back on the call capture, +0.0 dB at the end"
            + (f"; peaks held in {held.group(1)}% of it" if held else ""))


def app_call_in_front():
    """Another app's call through Telecom placed over a phone call being
    recorded, as a Google Meet call taken with the phone call on hold: its
    "communication" mode must not move the phone call's recording to the
    mixer, where the app's call would be recorded with it."""
    copies = int(sh("getprop ro.build.version.sdk").strip()) >= 34
    rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
    try:
        adb("emu", "gsm", "call", CONTACT)
        wait_more(r"callwatch: ringing", rings, 15, f"{CONTACT} to ring")
        time.sleep(2)
        answer_ring(f"the call from {CONTACT}")
        wait_more(r"off-hook \(", answers, 15, f"the call from {CONTACT} to be answered")
        wait_log(r"recording: the call's voice path \(audio mode 2", 10, "the call to start on its voice path")
        time.sleep(2)
        report = diag("appcall", "--es", "do", "start")
        assert "placed" in report, report
        # Asked for is not up: Telecom has to hold the phone call for it.
        wait_for(lambda: not stand_in_down(), 10, "the stand-in call to come up over the phone call")
        if copies:
            wait_log(r"recording: audio mode 3, but another app's call is up; the call capture stays", 15,
                     "the app's call in front to keep the phone call off the mixer")
        else:
            wait_log(r"recording: audio mode 3 during the call", 15, "the app's call to take the mode")
        time.sleep(3)
        assert "through the mixer" not in log(), "the phone call went to the mixer under the app's call"
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        quietly(end_app_call)
        adb("emu", "gsm", "cancel", CONTACT)
        try:
            wait_for(phone_idle, 10, "")
        except TimeoutError:
            print("     (the call would not end after app_call_in_front)")
    return "the phone call kept on the call capture under the app's call" + ("" if copies else " (no copy before 14)")


def app_call_ringing():
    """An app's call ringing over a phone call that was put on the mixer
    mid-call, as a WhatsApp call rings over a Samsung Wi-Fi call: a ringing
    call does not hold the audio mode while another is active (Telecom's
    focus is the active call's, CallAudioModeStateMachine), so the
    recording stays on the mixer, Telecom's yes for the ringing app answered
    by its list. Until 1.13.4 any app's call Telecom counted took the
    recording back to the call capture at the next look, and kept it there
    (issue #159's plan, rows 11-12). From Android 14: no copy before."""
    sdk = int(sh("getprop ro.build.version.sdk").strip())
    if sdk < 34:
        return "no copy of a call's audio before Android 14: nothing to check here"
    rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
    try:
        adb("emu", "gsm", "call", CONTACT)
        wait_more(r"callwatch: ringing", rings, 15, f"{CONTACT} to ring")
        time.sleep(2)
        answer_ring(f"the call from {CONTACT}")
        wait_more(r"off-hook \(", answers, 15, f"the call from {CONTACT} to be answered")
        wait_log(r"recording: the call's voice path \(audio mode 2", 10, "the call to start on its voice path")
        time.sleep(2)
        fake_call_up(tone=True)
        wait_log(r"recording: the call plays through the mixer now \(audio mode 3\)", 10, "the switch to the mixer")
        report = diag("appcall", "--es", "do", "ring")
        assert "ringing through Telecom" in report, report
        wait_for(lambda: f"tpac=ComponentInfo{{{PKG}/" in sh("dumpsys telecom | grep 'state=RINGING'"), 10,
                 "the stand-in app's call to ring in Telecom's list")
        # The mixer is looked at again each second: from Android 15 its
        # looks during the ring ask Telecom, which says yes for the ringing
        # app. Android 14 refuses the question: before the ring the call
        # tracker answers (1.13.5, tracking on), and during it the list - a
        # ringing app's call is the list's to judge (AppCallPicture), and its
        # words, new, are said then. Either way the list answers the ring.
        if sdk >= 35:
            wait_log(r"recording: Telecom said com\.jemcik\.jemrec is in a call of its own; "
                     r"its list shows none in front", 10, "Telecom's yes for the ringing app answered by its list")
        time.sleep(4)
        # The line a move off the mixer says, for any reason (PhoneCapture's
        # swap), not the words "another app's call is up" alone: on Android 14
        # the recorder's first read of the list says "Telecom would not say
        # whether another app's call is up (...)", and since 1.13.5 that first
        # read is this check's, the tracker having answered the checks before
        # (the full run of 2026-12-02). An answer that cannot be told leaves
        # the call where it is (Checks.mixerAfterModeChange): no line.
        moved = re.search(r"recording: [^\n]*recording it through the call capture again", log())
        assert not moved, f"the ringing app's call took the phone call off the mixer: {moved and moved.group(0)}"
        modes = sorted(set(re.findall(r"mode=(\d)", sh(f"cat {FAKE_CALL_LOG}"))))
        assert modes == ["3"], f"the audio mode left 3 while the app's call rang: {modes}"
        end_app_call()
        time.sleep(2)
        fake_call_down()
        wait_log(r"recording: the call is back on the modem's voice path \(audio mode 2\)", 10,
                 "the switch back to the call capture")
        time.sleep(2)
        adb("emu", "gsm", "cancel", CONTACT)
        recorded = exact("_in_TestKept")
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        quietly(end_app_call)
        quietly(fake_call_down)
        adb("emu", "gsm", "cancel", CONTACT)
        try:
            wait_for(phone_idle, 10, "")
        except TimeoutError:
            print("     (the call would not end after app_call_ringing)")
    report = diag("callreport")
    stretches = re.findall(r"\d s  (the call capture|the mixer)", report)
    assert stretches == ["the call capture", "the mixer", "the call capture"], f"stretches {stretches}:\n{report}"
    assert "its list shows none in front" in report, f"the report does not say what Telecom said:\n{report}"
    return f"{recorded}; the mixer kept while the app's call rang over it"


def app_call_not_listed():
    """Telecom saying an app is in a call when none is (issue #159): an app's
    incoming call that failed to connect stays counted by
    isInSelfManagedCall until a restart - AOSP's onFailedIncomingCall never
    takes it out of the calls being set up (CallsManager; the Android 17 AVD,
    2026-12-01). The stand-in's incoming call is refused by the stand-in, as
    an app refuses a call it cannot take, and Telecom says yes for it from
    then on with nothing in its list. A phone call that turns "communication" mid-call then goes
    to the mixer, its report naming what Telecom said; until 1.13.4 it
    stayed on the call capture, as the reporter's Samsung Wi-Fi call did,
    silent. Only a restart clears Telecom's answer, so the emulator is
    booted afresh after. From Android 15: Android 14 lets only the system
    ask Telecom whether an app is in a call, so no yes can be wrong there -
    the call tracker or the list answers every look (no copy at all before
    14).

    Three calls: with exact call tracking on, the yes answered by the app's
    call tracker, which sees every app's call (1.13.5) - no dump of Telecom's
    list; with the stand-in's account kept from in-call services, as an app
    may keep its own (EXTRA_ADD_SELF_MANAGED_CALLS_TO_INCALLSERVICE false), by
    the list, the tracker unable to see its calls (Platform.hiddenFromTrackers);
    then with tracking off, by the list, as 1.13.4 did."""
    if int(sh("getprop ro.build.version.sdk").strip()) < 35:
        return ("Telecom answers whether an app is in a call only from Android 15: before, the call tracker or its "
                "list answers, neither holding a failed call")
    try:
        prepare_fake_call()
        report = diag("appcall", "--es", "do", "ring", "--ez", "fail", "true")
        assert "refused by the app" in report, report
        # Telecom's own line that it failed the call (CallsManager, on the
        # 15, 16 and 17 AVDs alike): the yes below is a failed call's, not
        # one still being set up. This try's: diag() cleared the device's
        # log as it sent the ring.
        wait_for(lambda: "onFailedIncomingCall for call" in adb("logcat", "-d", "-s", "Telecom:I"), 10,
                 "Telecom to fail the stand-in's refused call")
        probe = adb("shell", "CLASSPATH=/data/local/tmp/voip-probe.jar app_process / "
                    "com.jemcik.jemrec.probe.TelecomProbe 1", timeout=30)
        assert f"{PKG}/UserHandle{{0}}=true" in probe and "mCalls: (none)" in probe, \
            f"Telecom does not say yes for the failed call with nothing listed:\n{probe}"
        reports = []
        for tracking, hidden in ((True, False), (True, True), (False, False)):
            if hidden:
                said = diag("appcall", "--es", "do", "hide", "--ez", "on", "true")
                assert "hidden" in said, said
            elif not tracking:
                said = diag("appcall", "--es", "do", "hide", "--ez", "on", "false")
                assert "shown" in said, said
                # Its own call: switched off mid-call, tracking would drop
                # the call's account from Telecom, which exact() reads. The
                # tracker tells nothing then, and its last picture goes stale
                # in 2.5 s (AppCallPicture.LIVE_MS); Telecom's yes stays.
                set_prefs(call_tracking=False)
                time.sleep(4)
            answers = count(r"off-hook \(")
            rings = count(r"callwatch: ringing")
            adb("emu", "gsm", "call", CONTACT)
            wait_more(r"callwatch: ringing", rings, 15, f"{CONTACT} to ring")
            time.sleep(2)
            answer_ring(f"the call from {CONTACT}")
            wait_more(r"off-hook \(", answers, 15, f"the call from {CONTACT} to be answered")
            wait_log(r"recording: the call's voice path \(audio mode 2", 10, "the call to start on its voice path")
            time.sleep(2)
            fake_call_up(tone=True)
            # Each line whole, for LogLinesTest to hold to the sources.
            # The list's reason in the call's own words, each call: a rerun on
            # the same recorder says it again (review round 2).
            if hidden:
                wait_log(r"recording: Telecom said com\.jemcik\.jemrec is in a call of its own; "
                         r"its list shows none in front \(com\.jemcik\.jemrec keeps its calls from call trackers\)",
                         10, "the hidden account's yes answered by the list, and said why")
            elif tracking:
                wait_log(r"recording: Telecom said com\.jemcik\.jemrec is in a call of its own; "
                         r"the call tracker shows none in front", 10,
                         "Telecom's yes for the failed call answered by the call tracker")
            else:
                wait_log(r"recording: Telecom said com\.jemcik\.jemrec is in a call of its own; "
                         r"its list shows none in front", 10, "Telecom's yes for the failed call answered by its list")
            wait_log(r"recording: the call plays through the mixer now \(audio mode 3\)", 10, "the switch to the mixer")
            time.sleep(4)
            fake_call_down()
            wait_log(r"recording: the call is back on the modem's voice path \(audio mode 2\)", 10,
                     "the switch back to the call capture")
            time.sleep(2)
            adb("emu", "gsm", "cancel", CONTACT)
            if tracking:
                recorded = (recorded + "; " if reports else "") + exact("_in_TestKept")
            else:
                # No Telecom account with tracking off: saved, and named.
                _, seconds, name = saved()
                assert "_in_TestKept" in name, f"saved as {name}"
                recorded += f"; {name}: {seconds:.2f} s"
            reports.append(diag("callreport"))
            wait_for(phone_idle, 10, f"the call from {CONTACT} to end")
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        # Telecom says yes for the stand-in app until a restart: every check
        # after would ask Telecom with it there. Booted afresh by the runner
        # before the emulator is used again - the next check, or this one's
        # rerun after a repair - this one's evidence kept: booted here, a
        # failure's dumpsys telecom would be the fresh boot's. Asked first,
        # so a cleanup step that fails cannot skip it.
        boot_after_check("Telecom's answer for the stand-in's failed call, which only a restart clears")
        quietly(set_prefs, call_tracking=True)
        quietly(diag, "appcall", "--es", "do", "hide", "--ez", "on", "false")
        quietly(fake_call_down)
        quietly(adb, "emu", "gsm", "cancel", CONTACT)
        quietly(wait_for, phone_idle, 10, "the call to end after app_call_not_listed")
        flush_saved()  # last: the boot comes a second later
    for report in reports:
        stretches = re.findall(r"\d s  (the call capture|the mixer)", report)
        assert stretches == ["the call capture", "the mixer", "the call capture"], f"stretches {stretches}:\n{report}"
    # Each said whole, for LogLinesTest to hold to the sources.
    report = reports[0]
    assert "the call tracker shows none in front" in report, f"tracking on, the report says otherwise:\n{report}"
    # No dump with the tracker answering: the list's words nowhere in it.
    assert "its list shows" not in report, f"tracking on, the list was read:\n{report}"
    report = reports[1]
    assert "its list shows none in front" in report and "keeps its calls from call trackers" in report, \
        f"the account hidden, the report says otherwise:\n{report}"
    report = reports[2]
    assert "its list shows none in front" in report, f"tracking off, the report says otherwise:\n{report}"
    return (f"{recorded}; the mixer each time, Telecom's yes for a failed app's call not in its list answered by "
            "the call tracker, by the list with the account hidden from trackers, and with tracking off by the list")


def messenger_recorder_lost():
    """The recorder ended in the middle of a messenger call and brought back
    by the call's own watch: the call saved as one - both parts, one
    after-call notice - not as two calls. A messenger call's start never
    says it was joined, as a phone call's does, and round 16's rule for a
    new call took the revived recorder's start for one: the first part was
    dropped from the call, told and judged on its own (review round 17).
    The call is the stand-in messenger's (standin_apk: Telegram's
    telegram.org build by name), its setting written as Settings' switch
    writes it, and the recorder started again to take the list (the switch
    tells a running recorder itself). Then a second call ended while its
    recorder is down, before the revive lands: ended from the audio mode,
    1.5 s out - not when the watch can look again, its revive landing in the
    next call - its notification gone, and what the recorder left saved and
    marked a part, no short call (review rounds 19 to 22). Android 14 and
    later: messenger calls are recorded only there (VoipApps.supported)."""
    if int(sh("getprop ro.build.version.sdk").strip()) < 34:
        return "messenger calls are recorded from Android 14: nothing to check here"
    notes = lambda: sh("dumpsys notification --noredact")
    found = rf"voip: call in {STANDIN}(?! ended)"
    workdir = tempfile.mkdtemp(prefix="jemrec-standin-")
    try:
        adb("install", "-r", "-g", standin_apk(workdir), check=True, timeout=SLOW_ADB_S)
        set_prefs(voip_apps={STANDIN})
        start_recorder()
        diag("clearnotes")
        sh("logcat -c")
        sh(f"am start -n {STANDIN}/{STANDIN_CALL} --ei seconds 120")
        wait_log(found, 20, "the stand-in's call taken for a messenger call")
        wait_for(lambda: "Recording call" in notes(), 20, "the call's notification to say it records")
        time.sleep(4)
        seen, saves, told = count(found), count(r"save: wrote \d+ packets"), count(r"aftercall: posted for")
        told_any = calls_told()
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        killed = time.monotonic()
        wait_for(lambda: "Trying again - this part of the call is not recorded" in notes(), 30,
                 "the call's notification to say the recorder is gone")
        wait_for(recorder_answers, 90, "the recorder brought back during the call", step=1)
        wait_more(found, seen, 30, "the brought-back recorder to find the call")
        back = time.monotonic() - killed
        wait_for(lambda: "Recording call" in notes(), 30, "the call's notification back to recording")
        time.sleep(4)
        # Ended as a messenger killed mid-call ends: Android puts the mode back.
        sh(f"am force-stop {STANDIN}")
        wait_log(rf"voip: call in {STANDIN} ended", 30, "the call's end")
        wait_more(r"save: wrote \d+ packets", saves + 1, 90, "the call's two parts to be saved")
        wait_more(r"aftercall: posted for", told, 60, "the call's after-call notice")
        time.sleep(10)  # a second notice, if the parts were told as two calls - or one kept off
        notices = calls_told() - told_any
        assert notices == 1, f"the call told {notices} times - its parts saved as calls of their own"
        assert re.search(r"part: saved \S+, a part of its call", log()), "neither part saved as the call's part"
        said = f"the recorder back {back:.0f} s after its end, mid-call; both parts saved as one call, told once"
        # The call over while its recorder is down, the revive not landed:
        # ended from the audio mode, 1.5 s out - not when the watch can look
        # again, its revive landing in the next call - and what the recorder
        # left saved as a part, no short call (review rounds 19 to 22).
        # The first call's saves and its keep-alive run done: saved() below
        # reads the newest file, which must be this call's.
        time.sleep(10)
        for attempt in (1, 2):
            sh("logcat -c")
            sh(f"am start -n {STANDIN}/{STANDIN_CALL} --ei seconds 120")
            wait_log(found, 20, "the stand-in's second call taken for a messenger call")
            wait_for(lambda: "Recording call" in notes(), 20, "the second call's notification to say it records")
            time.sleep(3)
            sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
            wait_for(lambda: "Trying again - this part of the call is not recorded" in notes(), 30,
                     "the second call's notification to say the recorder is gone")
            sh(f"am force-stop {STANDIN}")
            # The revive landed first (3-4 s after the loss is said; a host
            # under load): the recorder back in the call as the service saw
            # it when the mode left, and the call then ends as any call does,
            # no case for the mode. Once more, said. Keyed on the service's
            # own decision, either line (review rounds 23, 24: the recorder
            # finding the call, then the watch's revive line, came apart
            # from what the service decides on).
            ended = wait_log(r"monitor: out of a call, the recorder (still lost; the call is over"
                             r"|back in it; its own end ends it)", 15, "the call's end read from the audio mode")
            if ended.group(1).startswith("back in it"):
                if attempt == 2:
                    raise AssertionError("the revive landed before the call ended, twice")
                print("     (the revive landed before the call ended; the second pass once more)")
                # Its call over: the service stood down - neither of its
                # notification's titles left (round 24: "Recording call"
                # alone was gone while it said "Recording stopped").
                wait_for(lambda: not re.search(r"Recording (call|stopped)", notes()), 60,
                         "the first try's call to end")
                time.sleep(10)
                continue
            break
        wait_for(lambda: "Trying again - this part of the call is not recorded" not in notes(), 15,
                 "the call's notification to go")
        wait_log(r"save: wrote \d+ packets", 120, "what the lost recorder left to be saved")
        _, _, name = saved()

        def a_part():
            m = re.search(r'<set name="part_recordings">(.*?)</set>', app_file(PREFS), re.S)
            return bool(m) and f"<string>{name}</string>" in m.group(1)

        wait_for(a_part, 10, f"{name} to be marked a part of its call")
        said += "; a call over during the revive ended from the audio mode, what it left saved as a part"
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        quietly(sh, f"am force-stop {STANDIN}")
        quietly(set_prefs, voip_apps=None)
        quietly(adb, "uninstall", STANDIN)
        # Its list without the stand-in.
        start_recorder_after()
        shutil.rmtree(workdir, ignore_errors=True)
    return said


def device_ms():
    """The emulator's own clock, in milliseconds, as the app reads it - and
    the wall clock the call log dates calls by."""
    return int(sh("date +%s").strip()) * 1000


def answer_after_emergency():
    try:
        return _answer_after_emergency()
    finally:
        quietly(set_prefs, emergency_call_at=None)
        adb("emu", "gsm", "cancel", STRANGER_IN)
        quietly(no_call_left)


def _answer_after_emergency():
    answering_on()
    past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
    # What CallTracker notes as an emergency call ends. Dialling 112 here is
    # simulated too, but there is no need to.
    set_prefs(emergency_call_at=device_ms())
    sh("logcat -c")
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"not answering: paused after an emergency call", 20, "the decision not to answer")
    time.sleep(8)
    assert "answer: answering" not in log(), "it answered within a day of an emergency call"
    return "rang on, unanswered"


def answer_takeover_ask_first():
    try:
        return _answer_takeover_ask_first()
    finally:
        quietly(set_prefs, recording_mode="AUTOMATIC")
        # The mode back on the recorder, and the machine off again: on, it
        # would answer the calls of the checks after this one.
        quietly(diag, "answer", "--ez", "on", "false")
        quietly(no_call_left)


def _answer_takeover_ask_first():
    set_prefs(recording_mode="ON_DEMAND")
    answering_on()
    past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
    sh("logcat -c")
    since = device_ms()
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"answer: answering", 20, "the answering machine to answer")
    time.sleep(4)  # the emulator's caller: a few seconds of sound, on 13 and 17 (2026-10-22)
    said = diag("talk")
    assert "-> true" in said, said
    m = wait_log(r"answer: the call was taken(?:; the message so far -> \S+_msg(\d+)_in"
                 r"| before a word was left)", 15, "the message to be split off")
    wait_log(r"asking whether to record", 15, "the Record prompt for the rest of the call")
    time.sleep(2)
    adb("emu", "gsm", "cancel", STRANGER_IN)
    # Nothing recorded after the takeover without a Record tap. The log here
    # begins at the takeover: diag clears it.
    assert count(r"recording: started") == 0, "the call went on being recorded after it was taken"
    # Taken: the user's call, answered in the call log.
    why = still_answered(STRANGER_IN, since)
    assert why == "taken over", f"the call taken over was left answered as {why}"
    if m.group(1) is None:
        return "no word before the takeover: nothing kept, the rest asked about; answered in the call log"
    wait_log(r"save: wrote \d+ packets, [\d.]+s from \S+_msg\d+_in", 40, "the message to be saved")
    return "the message kept, the rest asked about; answered in the call log"


def phone_calls_off():
    """Phone calls switched off in Settings, for a phone that records them
    itself (1.24; discussion #147): in Automatic and in Ask first, a phone
    call each way leaves no recording, no question and no wake of the app,
    and the Calls tab says "Phone calls off". From Android 14 a messenger's
    call - a stand-in as imo - is still recorded, or asked about; before, or
    with none on, the header says no call can be recorded and its tap brings
    the row up. A caller is still answered, the message kept, and the call
    not recorded once the user takes it, which its notification says.
    Switched on again, a call is recorded. The row is tapped as a person
    taps it, so the recorder is told by the app."""
    calls = int(sh("getprop ro.build.version.sdk").strip()) >= 34
    workdir = tempfile.mkdtemp(prefix="jemrec-phone-calls-off-")
    try:
        if calls:
            adb("install", "-r", "-g", standin_apk(workdir, IMO), check=True, timeout=SLOW_ADB_S)
            set_prefs(voip_apps={IMO})
        start_recorder()
        # Off, whatever the check before left: with it on, the row and the
        # header say that it still takes messages (before Android 14, where no
        # messenger's calls are recorded; run 20261223-012306, on 13).
        diag("answer", "--ez", "on", "false")
        # And everyone's calls recorded and answered, which `rules` leaves off
        # for the check after it.
        set_prefs(rules_other_numbers=True)
        return _phone_calls_off(calls)
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        quietly(set_prefs, record_phone_calls=None, prompt_ticket=None, recording_mode="AUTOMATIC")
        quietly(diag, "answer", "--ez", "on", "false")
        quietly(no_call_left)
        if calls:
            quietly(sh, f"am force-stop {IMO}")
            quietly(set_prefs, voip_apps=None)
            quietly(adb, "uninstall", IMO)
        # Left on home: ended with Settings open, JemRec opened again there
        # (SavedPlace), and battery_restricted, the next check, looked for
        # home's card on it (12 and 16, 2026-12-22).
        quietly(sh, f"am force-stop {PKG}")
        start_recorder_after()
        shutil.rmtree(workdir, ignore_errors=True)


def _phone_calls_off(calls):
    sh("logcat -c")
    left = "Not recorded. Messenger calls still are" if calls else "No call will be recorded"
    open_settings_row("Phone calls", left, "Phone calls switched off, and what is left said")
    wait_log(r"session: recording mode = 3\b", 15, "the recorder told: messenger calls only, automatically")
    header = "Ready to record. Records messenger calls only, automatically." if calls else \
        "Cannot record. Phone calls and messenger calls are off."
    tap_until("Back", lambda: header_says(header), 15, "the header to say what is still recorded")
    if not calls:
        # Looked for first: tapped, the header is gone, and one look at the
        # row that came too early would have been the last.
        wait_for(lambda: on_screen(left)
                 or tap_node(lambda node: f'content-desc="{header}' in node) and on_screen(left), 15,
                 "the header's tap to bring up Phone calls' row")
    sh("input keyevent KEYCODE_HOME")

    def nothing_kept(what):
        """No recording, no question, and the app not woken for the call."""
        wait_log(r"recording: phone calls are switched off, not recording this one", 10, f"{what} left to the phone")
        # Past the end the recorder confirms, where it would tell the app.
        wait_log(r"callwatch: end confirmed", 20, f"{what} over for the recorder")
        time.sleep(4)
        for line in (r"recording: started", r"wake: com\.jemcik\.jemrec\.CALL_", r"monitor: off-hook", r"monitor: call ended", SAVE_SAID):
            assert count(line) == 0, f"{what}, phone calls off: {re.search(line, log()).group(0)}"

    for mode in ("AUTOMATIC", "ON_DEMAND"):
        if mode == "ON_DEMAND":
            set_prefs(recording_mode=mode)
            start_recorder()
            sh("input keyevent KEYCODE_HOME")
        for what in ("a call out", "a call in"):
            sh("logcat -c")
            since = device_ms()
            if what == "a call out":
                dial(STRANGER_OUT, ring_s=2, talk_s=7)
            else:
                ring_in(STRANGER_IN, ring_s=2, talk_s=7)
            nothing_kept(f"{what} in {mode}")
            read = calls_tab_readings(since, lambda: None, until="PHONE_CALLS_OFF")
            assert read and read[-1].split()[-1] == "PHONE_CALLS_OFF", \
                f"the Calls tab read {what} in {mode} as {said_readings(read) or 'nothing'}"
        if not calls:
            continue
        sh("logcat -c")
        sh(f"am start -n {IMO}/{STANDIN_CALL} --ei seconds 12")
        if mode == "ON_DEMAND":
            wait_log(r"asking whether to record", 20, "the messenger's call asked about")
        wait_log(rf"voip: call in {IMO} ended", 40, "the messenger's call to end")
        if mode == "AUTOMATIC":
            _, _, name = saved()
            assert re.search(r"_imo(?:_|\.| \()", name), f"saved as {name}, not as imo's"
        sh(f"am force-stop {IMO}")

    # The answering machine, by its own switch; and its call, taken.
    set_prefs(recording_mode="AUTOMATIC")
    start_recorder()
    answering_on()
    # With a question left by a call whose end was never heard: not this
    # call's, whose notification offered its Record (2026-12-23, on 12 and
    # 13: one left by battery_restricted, whose next recorder replaced the
    # call's before it said the end).
    set_prefs(prompt_ticket="left")
    past_recent_end()
    sh("logcat -c")
    since = device_ms()
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"answer: answering", 20, "the answering machine to answer")
    time.sleep(4)  # as answer_takeover_ask_first
    said = diag("talk")
    assert "-> true" in said, said
    m = wait_log(r"answer: the call was taken(?:; the message so far -> \S+_msg(\d+)_in"
                 r"| before a word was left)", 15, "the message to be split off")
    wait_log(r"monitor: the call was taken over", 15, "the app told of the takeover")
    wait_for(lambda: "Phone calls are off in Settings" in sh("dumpsys notification --noredact"), 10,
             "the call's notification to say why it is not recorded")
    adb("emu", "gsm", "cancel", STRANGER_IN)
    assert count(r"recording: started") == 0, "the call went on being recorded after it was taken"
    assert count(r"asking whether to record") == 0, "asked about a phone call, phone calls off"
    why = still_answered(STRANGER_IN, since)
    assert why == "taken over", f"the call taken over was left answered as {why}"
    if m.group(1) is not None:
        wait_log(r"save: wrote \d+ packets, [\d.]+s from \S+_msg\d+_in", 40, "the message to be saved")
    diag("answer", "--ez", "on", "false")

    sh("logcat -c")
    on = "Recorded. Turn off if your phone records them itself"
    open_settings_row("Phone calls", on, "Phone calls switched on again")
    wait_log(r"session: recording mode = 1\b", 15, "the recorder told: every call")
    sh("input keyevent KEYCODE_HOME")
    sh("logcat -c")
    dial(STRANGER_OUT, ring_s=2, talk_s=6)
    kept = exact("_out_")

    def switched_mid_call(shown, mode):
        """The row tapped over the call, by Settings' gear unless it is up."""
        sh(f"am start -n {PKG}/.MainActivity")
        if not any("Phone calls" in labels(node) for node in re.findall(r"<node [^>]*>", ui())):
            tap_until("Settings", "Back", 20, "the Settings gear, during the call")
            scroll_to("Phone calls")
        tap_until("Phone calls", shown, 20, "Phone calls switched during the call")
        wait_log(rf"session: recording mode = {mode}\b", 15, "the recorder told during the call")

    # Switched off during a call being recorded: recorded to its end.
    sh("input keyevent KEYCODE_HOME")
    sh("logcat -c")
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"callwatch: ringing", 15, "the call to ring")
    answer_ring("the call switched off during")
    wait_log(r"recording: started", 15, "the call recorded")
    switched_mid_call(left, 3)
    time.sleep(6)
    hang_up()
    whole = exact("_in_")

    # And its recorder lost after that: the one brought back leaves the rest
    # to the phone, which the notification says, and both go with the call -
    # no recorder says its end (CallMonitorService.endsIt).
    set_prefs(record_phone_calls=None)
    start_recorder()
    sh("input keyevent KEYCODE_HOME")
    sh("logcat -c")
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"callwatch: ringing", 15, "the call to ring")
    answer_ring("the call whose recorder is lost")
    wait_log(r"recording: started", 15, "the call recorded")
    began = time.monotonic()
    switched_mid_call(left, 3)
    not_recording = lambda: "Phone calls are off in Settings" in sh("dumpsys notification --noredact")
    assert not not_recording(), "the call being recorded was said not to be, phone calls switched off during it"
    talked = time.monotonic() - began
    sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
    # By whichever path: the watch's own try, as in stopped_early, whose
    # first may fail and whose second is 30 s on, or another's after a look
    # found it gone, which the next look finds. One before any look did is
    # never seen, and the wait below would run out; nothing here starts one.
    wait_for(recorder_answers, 90, "the recorder brought back during the call", step=1)
    wait_for(not_recording, 15, "the call's notification to say the rest is not recorded")
    time.sleep(3)
    assert count(r"recording: started") == 1, "the recorder brought back recorded a phone call, phone calls off"
    hang_up()
    wait_log(r"monitor: out of a call no longer recorded; the call is over", 10, "the call over as it ended")
    wait_for(lambda: not not_recording(), 10, "the call's notification gone with it")
    # Collected by the keep-alive's run, which the call's end kicks.
    part = float(wait_log(r"save: wrote \d+ packets, ([\d.]+)s from \S+", 90, "the part before the loss to be saved").group(1))
    assert part + undelivered() > talked - 2, f"{part:.1f} s kept of the {talked:.1f} s recorded before the recorder was ended"

    # And with its question up: taken down as the call ends.
    set_prefs(record_phone_calls=None, recording_mode="ON_DEMAND")
    start_recorder()
    sh("input keyevent KEYCODE_HOME")
    sh("logcat -c")
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"callwatch: ringing", 15, "the call to ring")
    answer_ring("the call asked about")
    wait_log(r"asking whether to record", 20, "the call asked about")
    wait_for(question_posted, 10, "the question")
    switched_mid_call(left, 4)
    assert question_posted(), "the question went as phone calls were switched off, its call still up"
    hang_up()
    wait_log(r"monitor: call ended", 25, "the app told the call it asked about is over")
    wait_for(lambda: not question_posted(), 10, "the question taken down")
    return ("four phone calls left to the phone, in Automatic and in Ask first; "
            + ("a messenger's call recorded, and one asked about; " if calls else "the header says none can be recorded, and its tap opens the row; ")
            + ("the message kept, " if m.group(1) is not None else "no word before the takeover, ")
            + f"its call not recorded once taken; switched on again: {kept}; "
            + f"switched off during a call: {whole}; its recorder lost then: {part:.1f} s kept of {talked:.1f} s, the rest left to the phone, "
            + "and the notification gone with the call; a question up taken down at the end")


DUMP_SPLIT = "jemrec_dump_ends_here"  # between what uiautomator said and the file


class DumpFailed(Exception):
    """uiautomator gave no screen, three tries running (dump_screen)."""


def dump_screen(path=None, timeout=ADB_TIMEOUT_S):
    """The screen as uiautomator sees it, as this dump saw it: the file is
    removed first, since a dump that fails - often while a window changes -
    leaves the last one's in place, an older screen read as this one (1.14's
    review round 22). Tried three times, half a second apart; then
    DumpFailed, with what uiautomator said - never an empty screen, which a
    read for words that must be gone would take as their absence (round
    23). As openatx/adbutils' dump_hierarchy does (shell.py, 2026-08-10):
    rm -f first, and an error when the dump fails. [path]: by default a
    file for the main thread and one for the others - let_android_wait runs
    on both, and the watcher's beside a check's read - so neither removes
    the other's. Two dumps at once still meet in Android, which takes one
    UiAutomation at a time (uiautomator's "already registered!", the 16
    AVD, 2026-12-04): the tries are there for that (not yet seen doing it).
    In /data/local/tmp, where adbutils keeps its own: in /sdcard, the
    dump's own new file - made after uiautomator waits for the screen to
    settle and before it reads it (AccessibilityNodeInfoDumper.
    dumpWindowToFile), new each time as the removal before it made it -
    changed the storage's top folder, which Android's folder picker showed
    and listed again as the dump read it, and uiautomator crashed on the
    changing list (a null child in childNafCheck, unchecked there on
    Android 12, 13 and 14, checked from 15; AOSP frameworks/base):
    one_window failed on it (the 12 AVD, run 20261204-152802)."""
    if path is None:
        path = ("/data/local/tmp/ui.xml" if threading.current_thread() is threading.main_thread()
                else "/data/local/tmp/ui-watch.xml")
    said = ""
    for attempt in range(3):
        if attempt:
            time.sleep(0.5)
        out = adb("shell", f"rm -f {path}; uiautomator dump {path} 2>&1; echo {DUMP_SPLIT}; cat {path} 2>/dev/null",
                  timeout=timeout)
        said, answered, xml = out.partition(DUMP_SPLIT)
        if "<hierarchy" in xml:
            return xml.strip()
        # What uiautomator said - or, with no marker, the shell itself never
        # ran to it (adb's own error goes to stderr, not read here).
        said = " ".join(said.split())[:200] or ("uiautomator said nothing" if answered else "adb's shell gave no answer")
    raise DumpFailed(f"no screen in 3 tries: {said}")


def ui():
    """The screen as uiautomator sees it (dump_screen). A wait (wait_for,
    tap_until, scroll_to) takes a failed dump as "not yet"; a single read
    fails on it, saying so."""
    return dump_screen()


def waveform_file(name):
    """Where the app keeps [name]'s levels - Waveforms.cacheFile: the first
    12 bytes of the name's SHA-256, in hex."""
    return f"{APP_DIR}/cache/waveforms-v2/{hashlib.sha256(name.encode()).digest()[:12].hex()}.lvl"


def waveform_levels(name):
    """The 800 levels the app keeps for [name], once it has: each 0 to 1,
    the loudest twentieth of a second in its stretch of the file, 0 quieter
    than -55 dBFS (WaveformDecoder.reduce, WaveformCache.toBytes)."""
    wait_for(lambda: su(f"stat -c %s {waveform_file(name)}").strip() == "800", 30,
             "the call's 800 levels to be kept")
    return [int(v) / 255 for v in su(f"od -An -tu1 -v {waveform_file(name)}").split()]


DECODER_FLAG = f"{APP_DIR}/files/decoder-pause"
# decoder_pause: the watchdog's firings to see, and the stops to try, on 12
# and 13.
DECODER_FIRINGS = 5
DECODER_ROUNDS = 40


def decoder_pause():
    """JemRec lives through Android taking a decoder away mid-read. On
    Android 12 and 13 a watchdog in the app's own process releases a codec
    whose queued work has waited 3 s, and frees the buffers the app holds
    (CodecBuffers.kt). 1.9 read the file with a decoder's buffer out, and a
    release landing there killed the process natively: twice in full runs on
    the 12 AVD, a snapshot's pause standing in for the stop (2026-11-25).
    Here the list works out its waveforms, and with a decode under way the
    app is stopped 4 s, its decoders' reads held from then until a second
    after it is let go (the debug build's decoderpause): a thread of 1.9's
    that reads on parks with the decoder's buffer out, where the release
    lands, and the new code's holds none. The process must live, and opened
    afresh the list must work out its first waveforms again - those the
    stops broke into. Whether a stop sets
    the watchdog off is the codec's timing - 4 of 20 to 7 of 10 on the 12
    AVD - so on 12 and 13 it goes on until the watchdog has fired
    DECODER_FIRINGS times, DECODER_ROUNDS at most, and fewer than 3 is
    nothing tested; 14 to 17 have no such watchdog, and three stops show
    they do no harm. With 1.9's decoder planted, 6 firings of 13 killed the
    app on the 12 AVD; the new code's, none of 10 on 12 and 13 (2026-11-26)."""
    # A stop lands on the decode after the list's first waveform: two at
    # least, and a third to spare. An AVD whose recordings were wiped gets
    # them made.
    for _ in range(3 - len(sh(f"ls {RECORDINGS}/ 2>/dev/null").split())):
        dial(STRANGER_OUT, ring_s=2, talk_s=10)
        saved()
    cache = f"{APP_DIR}/cache/waveforms-v2"
    kept = lambda: su(f"ls {cache} 2>/dev/null | grep -c '[.]lvl$'").strip()
    watched = int(sh("getprop ro.build.version.sdk").strip()) <= 33

    def opened_afresh(want=None):
        """The list opened from nothing kept: the first ten waveforms it
        writes - the ones a stop breaks into, the list going from its top -
        or, given [want], those again. An AVD keeps thousands of the checks'
        recordings (2,532 on the 12 AVD); since 1.19.2 the list works out
        those whose rows are on screen, until then all of them, for
        minutes."""
        sh(f"am force-stop {PKG}")
        su(f"rm -rf {cache}")
        sh(f"am start -n {PKG}/.MainActivity")
        end, last, since = time.monotonic() + 60, -1, time.monotonic()
        while time.monotonic() < end:
            if want is None:
                first = set(su(f"ls -tr {cache} 2>/dev/null | grep '[.]lvl$' | head -10").split())
                if len(first) >= 10:
                    return first
                # Fewer recordings than ten: all of them, once none come.
                if len(first) != last:
                    last, since = len(first), time.monotonic()
                elif first and time.monotonic() - since > 5:
                    return first
            elif want <= set(su(f"ls {cache} 2>/dev/null").split()):
                return want
            time.sleep(1)
        if want is None and first:
            return first
        missing = sorted(want - set(su(f"ls {cache} 2>/dev/null").split())) if want else []
        raise AssertionError(f"opened afresh, the list did not work out " +
                             (f"{len(missing)} of its first {len(want)} waveforms again in 60 s" if want else "a waveform in 60 s"))

    before = opened_afresh()
    fired = rounds = 0
    diag("decoderpause", "--ez", "on", "true")
    try:
        while rounds < (DECODER_ROUNDS if watched else 3) and fired < DECODER_FIRINGS:
            rounds += 1
            sh(f"am force-stop {PKG}")
            su(f"rm -rf {cache} {DECODER_FLAG}")
            sh("logcat -c")
            sh(f"am start -n {PKG}/.MainActivity")
            # Its first waveform kept: the next one's decode under way, at
            # the decoder's own speed - work queued as it goes, which the
            # watchdog needs (held reads from the start left none).
            wait_for(lambda: kept() not in ("", "0"), 15, f"round {rounds}: the list's first waveform", step=0.1)
            pid = sh(f"pidof {PKG}").strip()
            assert pid, f"round {rounds}: the app did not start"
            # The hold made once the app is stopped: made first, the
            # decoder's thread stopped queueing at once, its work was done
            # by the stop, and the watchdog never fired (0 of 10, the 12
            # AVD, 2026-11-26).
            su(f"kill -STOP {pid}; touch {DECODER_FLAG}")
            time.sleep(4)
            su(f"kill -CONT {pid}")
            time.sleep(1)
            su(f"rm -f {DECODER_FLAG}")
            # A thread of 1.9's wrote as the hold ended; a crash's dump takes
            # a moment, and a force-stop in the middle of it could lose it.
            end = time.monotonic() + 3
            while time.monotonic() < end and sh(f"pidof {PKG}").strip() == pid:
                time.sleep(0.25)
            # This process's queued-work release only: a missed deadline
            # (a codec call not back in 1.5 s) is no test of the buffers.
            fired += "previous call to queue exceeded timeout" in sh(f"logcat -d --pid={pid} -s CCodec:V")
            assert sh(f"pidof {PKG}").strip() == pid, \
                f"round {rounds}: the app's process died ({fired} watchdog firings in {rounds} rounds)"
    finally:
        quietly(su, f"rm -f {DECODER_FLAG}")
        quietly(diag, "decoderpause", "--ez", "on", "false")
    # The ones a release broke worked out again by a new process.
    opened_afresh(before)
    if watched:
        assert fired >= 3, f"the watchdog fired {fired} times in {rounds} stops: too few to have tested it"
    return f"{rounds} stops, the watchdog fired in {fired}, the app lived; its first {len(before)} waveforms again after"

def ogg_pages(data):
    """[data]'s Ogg pages as (header type, position, packets ended on it,
    whether its CRC holds) - read here, not by the app, as RFC 3533 has it."""
    def crc(page):
        c = 0
        for b in page:
            c ^= b << 24
            for _ in range(8):
                c = ((c << 1) ^ 0x04C11DB7) if c & 0x80000000 else c << 1
            c &= 0xFFFFFFFF
        return c
    pages, at = [], 0
    while at < len(data):
        assert data[at:at + 4] == b"OggS", f"no page at byte {at}"
        segments = data[at + 26]
        lacing = data[at + 27:at + 27 + segments]
        end = at + 27 + segments + sum(lacing)
        page = bytearray(data[at:end])
        stored = int.from_bytes(page[22:26], "little")
        page[22:26] = b"\0\0\0\0"
        pages.append((data[at + 5], int.from_bytes(data[at + 6:at + 14], "little", signed=True),
                      sum(1 for v in lacing if v < 255), crc(bytes(page)) == stored))
        at = end
    return pages


def quality():
    """Settings' Quality reaches the recorder and the file. Each rate, chosen
    as a person chooses it, is the rate the recorder starts the next call at
    (its log), the next recorder takes it from its environment, and the file
    saved has its first audio page alone and no other page longer than a
    second (OggPages), every CRC holding, its last position its length."""
    said = []
    # From the default: a rate already chosen is no change, and the recorder
    # is told nothing - a quality check cut short on 2026-11-17 left the
    # Android 12 and 13 AVDs at 24 kbps, and the next run's choice of 24
    # waited for a word that never came.
    set_prefs(recording_quality=None)
    start_recorder()
    try:
        return _quality(said)
    finally:
        # At the default for the checks after it, whatever it got to - set
        # first: the preference goes by a broadcast, which a force-stopped
        # app does not take, and set after the stop it never arrived, every
        # check after this one recording at 128 kbps (review, 2026-11-18).
        quietly(set_prefs, recording_quality=None)
        # Left on Settings, the next check's `am start` brings Settings
        # back, not the list it looks for (background_playback, 2026-11-16).
        sh(f"am force-stop {PKG}")
        start_recorder_after()


def _quality(said):
    # Ending away from the recorder's own default (32 kbps, Quality.DEFAULT_BPS),
    # so the new recorder below can only have its rate from the environment.
    rates = {}
    for label, kbps in (("Smallest", 24), ("Standard", 32), ("Highest", 128)):
        open_settings_row("Quality", "Smallest", "the Quality dialog")
        sh("logcat -c")
        tap_until(label, lambda: not on_screen("Smallest"), 10, f"{label} chosen")
        wait_log(rf"quality: daemon says QUALITY {kbps * 1000}\b", 15, f"the recorder told {kbps} kbps")
        sh("input keyevent KEYCODE_HOME")
        sh("logcat -c")
        dial(STRANGER_OUT, ring_s=2, talk_s=8)
        _, seconds, name = saved()
        assert re.search(rf"recording: started at {kbps} kbps", log()), f"the recorder did not start at {kbps} kbps"
        data = adb("exec-out", f"cat '{RECORDINGS}/{name}'", text=False)
        pages = ogg_pages(data)
        assert all(ok for *_, ok in pages), f"{name}: a page's CRC does not hold"
        audio = pages[2:]
        assert audio[0][2] == 1, f"{name}: the first audio page holds {audio[0][2]} packets, not one"
        # OggPages joins up to a second from its first packet's end: no more
        # than 48,000 samples, and one 20 ms packet before it.
        longest = max((b[1] - a[1] for a, b in zip(audio, audio[1:])), default=0)
        assert longest <= 48_960, f"{name}: a page holds {longest / 48:.0f} ms"
        length = audio[-1][1] / 48000
        assert abs(length - seconds) < 1, f"{name}: ends at {length:.2f} s, saved as {seconds:.2f} s"
        # The rate the file has, not only the one the recorder said it
        # started at: an encoder that went on at another would pass that.
        rates[kbps] = len(data) * 8 / seconds / 1000
        assert rates[kbps] <= kbps * 1.2, f"{name}: {rates[kbps]:.0f} kbps in the file, chosen {kbps}"
        said.append(f"{kbps} kbps: {len(audio)} pages in {seconds:.1f} s, the longest {longest / 48:.0f} ms, "
                    f"{rates[kbps]:.0f} kbps in the file")
    # Opus's rate is a ceiling, and the emulator's caller - a plain tone -
    # takes less than it may (ARCHITECTURE: 18-30 kbps at 24 and 32, 125-130
    # at 128 on the phone): held to the order, and Highest to well over the
    # others.
    assert rates[24] < rates[32] < rates[128] and rates[128] > 2.5 * rates[32], \
        f"the files' rates are not the choices' order: {rates}"
    # A recorder started now takes the choice from its environment: its
    # spawn line (Main), not the app's word after it ("... from the app",
    # Commands), which a recorder told nothing at its spawn would show too
    # (review, 2026-11-18).
    sh("logcat -c")
    start_recorder()
    spawned = re.search(r"recording: quality 128 kbps\s*$", sh("cat /data/local/tmp/jemrec-capture.out"), re.M)
    assert spawned, "the new recorder did not take 128 kbps from its environment"
    return "; ".join(said) + "; a new recorder at 128 kbps from its environment"


MONO_ON = "Both sides in one channel. Turn off if calls come out silent"
MONO_OFF = "Turn on if phone calls have only your voice"


def mono_capture():
    """Settings' Phone calls in mono reaches the recorder and the call (issue
    #145). Switched on as a person switches it, the recorder is told mono;
    the next phone call is recorded by the call capture in mono - the
    recorder's log, and the call's report, which says the format Android
    opened - the file as long as the call, stereo still (the recorder puts
    the one channel in both), with sound in it; the self-test passes in mono;
    a new recorder takes mono from its environment; switched off again, the
    next call is stereo. The emulator's call capture gives one fixed signal
    whichever way it is asked (tmp/issue-145 measurements), so whose voice
    each form carries is for a phone to say, not this."""
    set_prefs(phone_calls_mono=None)
    start_recorder()
    try:
        return _mono_capture()
    finally:
        # Off for the checks after it, set first: the preference goes by a
        # broadcast, which a force-stopped app does not take (quality).
        quietly(set_prefs, phone_calls_mono=None)
        sh(f"am force-stop {PKG}")
        start_recorder_after()


def settings_drift():
    """A setting the recorder missed is sent again by the next keep-alive run
    (1.14; 1.13.5's review, low 3: an Off lost to a busy recorder left it
    recording with JemRec off until something else sent the mode). Made here
    by writing the app's own settings through the diag's pref, which sends
    the recorder nothing: JemRec switched off and the quality changed, the
    recorder still on the old ones. The keep-alive's run (the kick) must
    send both - the recorder's own lines say it took them, the revive log
    what was sent - and the run after must send nothing: the recorder's
    reply in the app's own forms, every setting read alike (a form that
    differed would be sent again at every run)."""
    set_prefs(recorder_enabled=True, recording_quality=None)
    start_recorder()
    lines = len(sh("cat /data/local/tmp/jemrec-capture.out").splitlines())
    capture_log = lambda: "\n".join(sh("cat /data/local/tmp/jemrec-capture.out").splitlines()[lines:])
    log_before = revive_log()
    try:
        set_prefs(recorder_enabled=False, recording_quality="HIGH")
        diag("monitor")
        sent = lambda: re.search(r"revive: settings sent again: ([^\n]*)", revive_since(log_before))
        found = wait_for(sent, 60, "the keep-alive's run to send the settings again", step=1)
        assert "mode" in found[1] and "quality" in found[1], f"sent again: {found[1]}"
        assert "not taken" not in found[1], f"the recorder did not take them: {found[1]}"
        took = capture_log()
        assert re.search(r"session: recording mode = 0\s*$", took, re.M), f"the recorder not switched off:\n{took[-1500:]}"
        assert re.search(r"recording: quality 64 kbps from the app\s*$", took, re.M), \
            f"the recorder not at 64 kbps:\n{took[-1500:]}"
        # In step now: the next run reads them all as the app has them.
        again = revive_log()
        diag("monitor")
        # Its end, noted once the revive is done: any settings line is
        # written before it. A fixed wait after "recorder answers" could end
        # before a slow send's line - tracking's waits 10 s for two cmd
        # appops - and pass with a setting sent at every run (1.14's review
        # round 1).
        wait_for(lambda: re.search(r"revive: recorder (up|down)", revive_since(again)), 60, "the next keep-alive run to end", step=1)
        after = revive_since(again)
        assert "revive: recorder up" in after, f"the next run did not find the recorder up:\n{after[-1500:]}"
        assert "revive: settings" not in after, f"the next run sent again what was in step:\n{after[-1500:]}"
        return f"sent again: {found[1]}; the next run sent nothing"
    finally:
        quietly(set_prefs, recorder_enabled=True, recording_quality=None)
        start_recorder_after()


def side_capture():
    """A greeting take - a capture of the recorder's own outside a call's
    recording (its SideCapture) - ended by a call that begins during it,
    its microphone let go before the call's capture opens, the take kept as
    far as it got; none started during the call; and the call recorded whole
    (1.13.1). A second capture beside a call's can cost the call a side
    (CallVault, a OnePlus 12) - never seen on an emulator, so what is checked
    is the order, from the recorder's own lines, and the call's length. The
    self-test's capture is the same slot (Calls.endSideCapturesLocked), but
    its 0.2 s cannot be met by a call on cue: its unit tests stand for it
    (SideCaptureTest, SelfTestCallTest)."""
    lines = len(sh("cat /data/local/tmp/jemrec-capture.out").splitlines())
    # The recorder's own lines from here on.
    capture_log = lambda: "\n".join(sh("cat /data/local/tmp/jemrec-capture.out").splitlines()[lines:])

    took = diag("take", "--es", "step", "start")
    assert "started true" in took, f"the take did not start:\n{took}"
    try:
        wait_for(lambda: "greeting: recording a take" in capture_log(), 10, "the take to record")
        time.sleep(1)
        rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
        adb("emu", "gsm", "call", STRANGER_IN)
        wait_more(r"callwatch: ringing", rings, 15, f"{STRANGER_IN} to ring")
        time.sleep(2)
        answer_ring(f"the call from {STRANGER_IN}")
        wait_more(r"off-hook \(", answers, 15, f"the call from {STRANGER_IN} to be answered")
        # Not anchored at the line's end: one that says the take did not let
        # go in time matches too, and fails on its own words below.
        wait_for(lambda: "recording: the greeting take ended - a call began" in capture_log(),
                 10, "the take to be ended for the call")
        wait_for(lambda: re.search(r"recording: started at \d+ kbps", capture_log()), 10, "the call's capture to open")
        text = capture_log()
        assert "did not let go" not in text, f"the take did not let go of the microphone:\n{text[-2000:]}"
        ended = text.index("recording: the greeting take ended - a call began")
        opened = re.search(r"recording: started at \d+ kbps", text)
        assert opened.start() > ended, f"the call's capture opened before the take ended:\n{text[-2000:]}"
        kept = re.search(r"greeting: take of (\d+) ms, ended for a call", text)
        assert kept and int(kept.group(1)) > 0, f"the take was not kept as far as it got:\n{text[-2000:]}"
        again = diag("take", "--es", "step", "start")
        assert "started false: call" in again, f"a take started during the call, or was refused for another reason:\n{again}"
        assert "greeting: no take during a call" in capture_log(), "the recorder did not say why it took none"
        time.sleep(5)
        hang_up()
        # Before any cleanup below: its diag clears the log the save is read from.
        whole = exact("_in_")
    finally:
        quietly(diag, "take", "--es", "step", "stop")
        # A check that failed half way leaves no call up for the next one.
        quietly(end_any_call)
        quietly(no_call_left)
    return f"a take ended after {int(kept.group(1)) / 1000:.1f} s for a call, before its capture opened; " \
           f"none taken during it; {whole}"


def _mono_call(form, self_test=False):
    """A phone call recorded with the recorder in [form]: its seconds, and its
    report as Diagnostics' Copy a report builds it. With [self_test], the
    self-test run while the call records, refused: a second call capture
    beside a recording's can cost it a side (CallVault, a OnePlus 12)."""
    sh("logcat -c")
    if self_test:
        before = count(r"off-hook \(")
        sh(f"am start -a android.intent.action.CALL -d tel:{STRANGER_OUT}")
        wait_more(r"off-hook \(", before, 15, f"the call to {STRANGER_OUT} to go off-hook")
        time.sleep(2)
        adb("emu", "gsm", "accept", STRANGER_OUT)
        wait_log(r"recording: started at", 15, "the call's recording to start")
        test = diag("selftest")
        assert "FAIL" in test and "During a call this is expected" in test, f"the self-test in a call:\n{test}"
        assert re.search(r"session: live capture refused: a call is being recorded or is up",
                         sh("cat /data/local/tmp/jemrec-capture.out")), "the recorder did not refuse the capture"
        time.sleep(4)
        hang_up()
    else:
        dial(STRANGER_OUT, ring_s=2, talk_s=8)
    _, seconds, name = saved()
    # The recorder's own file: the self-test's diag cleared logcat after it.
    assert re.search(rf"recording: started at \d+ kbps, the call capture in {form}",
                     sh("cat /data/local/tmp/jemrec-capture.out")), \
        f"the recorder did not start the call in {form}"
    data = adb("exec-out", f"cat '{RECORDINGS}/{name}'", text=False)
    head = data.find(b"OpusHead")
    assert head >= 0 and data[head + 9] == 2, f"{name}: not a stereo Opus file"
    audio = ogg_pages(data)[2:]
    length = audio[-1][1] / 48000
    assert abs(length - seconds) < 1, f"{name}: ends at {length:.2f} s, saved as {seconds:.2f} s"
    # One logcat line a line of the report, each behind logcat's own prefix:
    # the report's lines as they are, for patterns across them.
    report = diag("callreport")
    return seconds, "\n".join(l.split("diag[callreport] ", 1)[1] for l in report.splitlines()
                               if "diag[callreport] " in l)


def _mono_capture():
    sh("logcat -c")
    open_settings_row("Phone calls in mono", MONO_ON, "Phone calls in mono switched on")
    wait_log(r"call form: daemon says FORM mono\b", 15, "the recorder told mono")
    sh("input keyevent KEYCODE_HOME")
    seconds, report = _mono_call("mono", self_test=True)
    level = re.search(r"the call capture in mono \(VOICE_CALL, 16 kHz\)(?:, audio mode \d+)?\n"
                      r"\s+both channels \(mono\) (-[\d.]+) dB", report)
    assert level and float(level.group(1)) > -40, f"no sound in the mono call capture:\n{report}"
    opened = re.search(r"voice call; not silenced; from telephony; opened (\d+) Hz mono", report)
    assert opened, f"the report does not say Android opened the call capture in mono:\n{report}"
    said = [f"mono: {seconds:.1f} s at {level.group(1)} dB, opened {opened.group(1)} Hz mono, "
            f"the self-test refused during it"]
    test = diag("selftest")
    assert "PASS" in test, f"the self-test in mono:\n{test}"
    assert re.search(r"session: live capture, source=VOICE_CALL in mono", sh("cat /data/local/tmp/jemrec-capture.out")), \
        "the self-test's capture was not in mono"
    said.append("the self-test passes in mono")
    # A recorder started now takes mono from its environment: its spawn
    # line (Main), not the app's word after it (as quality).
    sh("logcat -c")
    start_recorder()
    spawned = re.search(r"recording: phone calls in mono\s*$", sh("cat /data/local/tmp/jemrec-capture.out"), re.M)
    assert spawned, "the new recorder did not take mono from its environment"
    said.append("a new recorder in mono from its environment")
    sh("logcat -c")
    open_settings_row("Phone calls in mono", MONO_OFF, "Phone calls in mono switched off")
    wait_log(r"call form: daemon says FORM stereo\b", 15, "the recorder told stereo")
    sh("input keyevent KEYCODE_HOME")
    seconds, report = _mono_call("stereo")
    assert re.search(r"the call capture \(VOICE_CALL\)(?:, audio mode \d+)?\n\s+left (-[\d.]+) dB", report), \
        f"the call after was not recorded in stereo:\n{report}"
    said.append(f"off again: stereo, {seconds:.1f} s")
    return "; ".join(said)


# PlaybackState's states by number: Android 13 and older print the number
# alone ("state=3"), Android 17 its name too ("state=PLAYING(3)").
PLAYBACK_STATES = {"0": "NONE", "1": "STOPPED", "2": "PAUSED", "3": "PLAYING", "6": "BUFFERING", "7": "ERROR"}


def session_read():
    """JemRec's media session from one `dumpsys media_session`: a dict of its
    state (PLAYING, PAUSED, ...), position now in ms, title, the dump's own
    position and update time, and the device's time then - or None.

    The position now, as Android's own controllers work it out: the dump's
    position is where the sound was at the session's last update ("updated",
    elapsed realtime), which Media3 sends every 3 s while playing
    (MediaSessionImpl's DEFAULT_SESSION_POSITION_UPDATE_DELAY_MS), so while
    it plays it is moved on by the time since, at the session's speed - and
    not while paused, which the speed does not say (review, 2026-11-18). Read
    raw, two reads 5 s apart differed by one update or two: background_playback
    measured 3008 ms "played in 5 s" on the Android 13 AVD in both runs of
    2026-11-17, and passed when a second update fell inside its 5 s."""
    dump = sh("dumpsys media_session; echo; echo uptime=$(cat /proc/uptime)")
    uptime = re.search(r"uptime=([\d.]+)", dump)
    now_ms = float(uptime.group(1)) * 1000 if uptime else None  # CLOCK_BOOTTIME, as elapsedRealtime
    for block in dump.split("package=")[1:]:
        if not block.startswith(PKG):
            continue
        state = re.search(r"state=PlaybackState \{state=(?:\w+\()?(\d+)\)?, position=(\d+)"
                          r"(?:, buffered position=-?\d+, speed=([\d.]+), updated=(\d+))?", block)
        title = re.search(r"description=([^,\n]*)", block)
        if state:
            name = PLAYBACK_STATES.get(state.group(1), state.group(1))
            raw = int(state.group(2))
            updated = int(state.group(4)) if state.group(4) else 0
            position = raw
            if name == "PLAYING" and state.group(3) and now_ms is not None and updated > 0:
                position += int((now_ms - updated) * float(state.group(3)))
            return {"state": name, "position": position, "title": title.group(1).strip() if title else "",
                    "raw": raw, "updated": updated, "now": now_ms,
                    "speed": float(state.group(3)) if state.group(3) else 1.0}
    return None


def session():
    """JemRec's media session: (state, position now in ms, title) - or None
    (session_read)."""
    read = session_read()
    return (read["state"], read["position"], read["title"]) if read else None


# A move opens the file again (SessionPlayer.reopen) and seeks to where the
# sound was. Two measures of it. The aim: where the reopen asks the player to
# seek, from its own log line, against where the session said the sound was
# at that moment - both the playhead's clock (PlayClock), so 0 to the ms
# (both AVDs, 2026-11-18); past AIM_MS it aims somewhere else, and no line at
# all is a move that did not open the file again. A player that went
# elsewhere than it was asked is across's to see: the aim is only what was
# asked (SessionPlayerTest's engine is a fake, which goes where it is told).
# Across: the session's position across the move against the
# device's own clock - a move done right reads below 0 by the gap it leaves
# (-117 to -160 ms on the Android 17 AVD, 2026-11-18); past SKIPPED_MS its
# sound ran on ahead, by more than that gap and SKIPPED_MS together - about a
# quarter second - and below WENT_BACK_MS it went back, started again, say.
# The aim catches a seek a few dozen ms off, which across alone let through
# up to about 250 ms ahead (review, 2026-11-18). Neither sees the clock
# itself wrong: both read it (PlayClockTest holds it).
AIM_MS = 50
SKIPPED_MS = 100
# A move done right reads -75 to -160 ms (both AVDs, 2026-11-18): below this
# it landed short of where the sound was - by more than an inexact seek's
# own error - and the call played on from earlier (review, 2026-11-18).
WENT_BACK_MS = -400
# Where the silence between the old player and the new one is known
# (sound_gap), across less it is where the new one began against where the
# sound was: about 0 for a move done right. Below this it began earlier, by
# more than the 240 to 325 ms WENT_BACK_MS left past the -75 to -160 a move
# done right reads.
LANDED_SHORT_MS = -250
# A silence the move left past this is a stall of its own, not a move: a
# second is when PlayClock takes the sound for stalled (MOST_AHEAD_MS).
SILENT_MS = 1000


def assert_went_on(skipped, what):
    """[skipped]: (aim, across) or (aim, across, the silence between the
    players), as skipped_across returns them. Without the silence, across
    alone: a late start reads as going back, as it did for both_ears on
    the Android 16 AVD, 2026-12-01 (-560 ms, its new player's track made
    372 ms after the reopen, against about 30 ms on 12)."""
    aim, across, gap = (tuple(skipped) + (None,))[:3]
    assert abs(aim) <= AIM_MS, f"{what}, it opened again {aim:.0f} ms from where the sound was"
    if gap is None:
        assert across < SKIPPED_MS, f"{what}, {across:.0f} ms of the recording skipped"
        assert across > WENT_BACK_MS, f"{what}, it went {-across:.0f} ms back"
        return
    assert gap < SILENT_MS, f"{what}, silent {gap:.0f} ms between its players"
    began = across + gap
    assert began < SKIPPED_MS, f"{what}, {began:.0f} ms of the recording skipped (silent {gap:.0f} ms)"
    assert began > LANDED_SHORT_MS, f"{what}, it went {-began:.0f} ms back (silent {gap:.0f} ms)"


def jemrec_players_started(uid):
    """The piids of JemRec's players sounding now, by `dumpsys audio`."""
    return set(re.findall(rf"AudioPlaybackConfiguration piid:(\d+) .*?u/pid:{uid}/\d+ state:started",
                          sh("dumpsys audio")))


def sound_gap(dump, old, uid):
    """The silence a move left, in ms, from the audio service's own log of
    players ("playback activity as reported through PlayerBase", AOSP
    PlaybackActivityMonitor, its times "MM-dd HH:mm:ss:SSS"): from the
    first stop of one of [old] - JemRec's players sounding before the move -
    after its last start (paused, stopped, released) to the first start of
    a player of [uid]'s made after it. "state:started" on Android 12,
    "event:started" from 14 (android12-release and android15-release, read
    2026-12-01); the 17 AVD heads it "### Playback activity", its lines
    indented (2026-12-01: the first reading found no log there). None where
    the log does not say both: the same player playing on, or the lines gone
    from its last 100."""
    log_part = re.split(r"playback activity as reported through PlayerBase|### Playback activity", dump, maxsplit=1)
    if len(log_part) < 2:
        return None
    events = []
    for line in log_part[1].splitlines():
        m = re.match(r"\s*\d\d-\d\d (\d\d):(\d\d):(\d\d):(\d{3}) (.*)", line)
        if not m:
            if events:
                break  # the log's end
            continue
        h, mi, s, ms, text = m.groups()
        events.append(((int(h) * 3600 + int(mi) * 60 + int(s)) * 1000 + int(ms), text))
    stop, begin = None, len(events)
    for piid in old:
        starts = [i for i, (_, t) in enumerate(events)
                  if re.match(rf"player piid:{piid} (?:state|event):started", t)]
        after = starts[-1] + 1 if starts else 0
        begin = min(begin, after)
        for i in range(after, len(events)):
            t = events[i][1]
            if (re.match(rf"player piid:{piid} (?:state|event):(?:paused|stopped|released)", t)
                    or re.match(rf"releasing player piid:{piid}\b", t)):
                stop = i if stop is None or i < stop else stop
                break
    if stop is None:
        return None
    # The new player may be made before the old one goes: any made since the
    # old one's last start.
    new = set()
    for i, (at, t) in enumerate(events[begin:], begin):
        made = re.match(rf"new player piid:(\d+) uid/pid:{uid}/", t)
        if made and made.group(1) not in old:
            new.add(made.group(1))
        started = re.match(r"player piid:(\d+) (?:state|event):started", t)
        if i > stop and started and started.group(1) in new:
            gap = at - events[stop][0]
            return gap + 86_400_000 if gap < -43_200_000 else gap  # across midnight
    return None


def reopen_aim(before):
    """Where the reopen after [before] (a session_read) aimed against where
    the session said the sound was then, in ms: its log line's position less
    the session's at the line's elapsed time - moved on at its speed while it
    played. The first such line after [before] was read, by its time: a move
    may clear the log first."""
    def line():
        for m in re.finditer(r"player: opened again at (\d+) ms, elapsed (\d+)", log()):
            if int(m.group(2)) > before["now"]:
                return m
        return None
    m = wait_for(line, 10, "the recording to open again")
    at, elapsed = int(m.group(1)), int(m.group(2))
    expected = before["raw"]
    if before["state"] == "PLAYING":
        expected += (elapsed - before["updated"]) * before["speed"]
    return at - expected


def skipped_across(move, settle_s=4.0):
    """[move]'s (aim, across), in ms, playing throughout (assert_went_on):
    where its reopen aimed against where the sound was then (reopen_aim), and
    how far the session's position ran ahead of the device's own clock
    across it - about 0, or below by the gap a move leaves; above, what the
    move skipped. Media3 1.11.1's audio sink lets its AudioTrack go with new
    audio attributes, with up to 500 ms in it not played yet, and went on
    from the next buffer (review, 2026-11-18): a raise skipped 390 ms of the
    call, on this branch before the move became a reopen. Read [settle_s]
    after the move, past the session's next update (every 3 s while
    playing); each read's time is its own dump's. And the silence between
    the old player and the new one, from the audio service's own log
    (sound_gap), or None: a late start is no going back."""
    uid = app_uid()
    old = jemrec_players_started(uid)
    before = session_read()
    assert before, "no media session of JemRec's to read"
    move()
    aim = reopen_aim(before)
    time.sleep(settle_s)
    after = session_read()
    assert after, "JemRec's media session went with the move"
    gap = sound_gap(sh("dumpsys audio"), old, uid) if old else None
    return aim, (after["position"] - before["position"]) - (after["now"] - before["now"]), gap


def session_is(state):
    s = session()
    return s if s and s[0] == state else None


def digits(text):
    return re.sub(r"\D", "", text or "")


def no_underrun(what):
    """Normal play said no underrun: each puts the playhead back to the
    player's word and holds it there (PlayClock.underrun) - the stepping the
    clock is there to remove, which no check looked for once the underrun was
    handled (review, 2026-11-18). Every underrun the player reports, not
    only one the clock acted on: it starved the sound either way. Read before
    each clearing of the log in a playback check, so no stretch of play goes
    unread."""
    assert "player: underrun" not in log(), f"the audio track ran short {what}"


def speaker_backlog():
    """The emulator's speaker output: audio written to it and not yet played,
    in ms - AudioFlinger's own "Threadloop write latency" for the speaker's
    mixer thread, from the live part of `dumpsys media.audio_flinger` (before
    its history of closed threads). None before it has played at all."""
    live = sh("dumpsys media.audio_flinger").split("Historical")[0]
    for block in live.split("Output thread ")[1:]:
        if "AUDIO_DEVICE_OUT_SPEAKER" in block:
            found = re.search(r"Threadloop write latency stats: ave=([\d.]+)", block)
            return float(found.group(1)) if found else None
    return None


def fresh_audio_server():
    """The audio server started afresh before a check that times playback
    against the clock; the speaker backlog it had, for the check's line.
    An emulator's speaker builds a backlog of audio written and not yet
    played that nothing drains until the audio server restarts: on the
    Android 13 AVD alone, 1510 ms after the 24 checks run before these, and
    about 0.35 ms a second from ringing alone, growing in jumps when the
    Mac's audio stalls under load (inferred). A player started behind it is
    heard that much late, and these checks read that as JemRec's playhead
    running ahead: background_playback, both_ears and raise_to_listen failed
    first and passed on a fresh boot in two runs of three on 12 and 13.
    Restarted, the same checks passed on the same boot (2026-11-19). A
    phone's audio hardware keeps its own clock; there is no host to fall
    behind. The recorder holds no capture between calls, so it loses
    nothing; audio_server_restart is the check of a restart mid-call."""
    backlog = speaker_backlog()
    server = sh("pidof audioserver").strip()
    assert server, "no audio server to start afresh"
    su(f"kill -9 {server}")
    wait_for(lambda: sh("pidof audioserver").strip() not in ("", server), 15, "the audio server back")
    time.sleep(3)  # its outputs opened again
    return "no speaker backlog yet" if backlog is None else f"a speaker backlog of {backlog:.0f} ms cleared"


# The recording the playback checks play: (its seconds, its name).
PLAYED = {}


def played_recording():
    """A 30 s call's recording, for background_playback, both_ears and
    raise_to_listen: made by the first of them a run takes, played by each
    (seconds, name). Each made its own before 2026-11-30, a call of about
    37 s more an AVD each for the same file (the audit, 2026-11-29). Made
    again if it is gone - a fresh boot, or a check that took it away - or
    has more than two newer above it: the checks look for its row on the
    list's first screen, and other checks' calls push it below. The 12 and
    13 AVDs (pixel_5) show four rows under the list's tip, and
    raise_to_listen records a call of its own before it looks for the row
    again. On the 12 AVD, 2026-12-21, update_not_a_kill ran long after the
    others, the row fifth by then, and never found it."""
    kept = PLAYED.get("call")
    if kept and files_named(kept[1], RECORDINGS) == [kept[1]] and newer_recordings(kept[1]) <= 2:
        return kept
    sh("logcat -c")
    dial(STRANGER_OUT, ring_s=2, talk_s=30)
    _, seconds, name = saved()
    PLAYED["call"] = (seconds, name)
    return seconds, name


def background_playback():
    """Played from its row, a recording goes on in PlaybackService with the
    screen off, named for the lock screen; a call holds it back."""
    fresh = fresh_audio_server()
    seconds, name = played_recording()
    sh("logcat -c")
    try:
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: tap_recording(STRANGER_OUT, name, seconds), 30, "the recording's row to tap")
        wait_for(lambda: session_is("PLAYING"), 10, "the recording to play")
        sh("input keyevent KEYCODE_SLEEP")
        time.sleep(2)
        first = session_read()
        before, title = first["position"], first["title"]
        time.sleep(5)
        second = session_read()
        state, after = second["state"], second["position"]
        assert state == "PLAYING" and after - before >= 4000, \
            f"with the screen off it went {state}, {before} -> {after} ms in 5 s"
        # Moved on by the app's own updates, not only worked out from the
        # last: Media3 updates the session every 3 s while it plays, and a
        # process frozen or starved updates nothing while its session still
        # says PLAYING (review, 2026-11-18).
        assert second["updated"] > first["updated"], "with the screen off the app updated its session not once in 5 s"
        assert title == "Call recording", f"with the screen off it is called {title!r}"
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        wait_for(lambda: STRANGER_OUT in digits((session() or ("", 0, ""))[2]), 10,
                 "the caller's number back once unlocked")
        adb("emu", "gsm", "call", STRANGER_IN)
        wait_for(lambda: session_is("PAUSED"), 15, "a ringing call to hold it back")
        adb("emu", "gsm", "cancel", STRANGER_IN)
        wait_for(phone_idle, 15, "the ringing call to end")
        wait_for(lambda: session_is("PLAYING"), 10, "it to play on after the call")
        # Its sound under way again, not only the session's word (said on
        # focus, before anything is written), and a few seconds of it.
        time.sleep(3)
        no_underrun("as it played, the screen off and on, and held back by a call")
    finally:
        sh(f"am force-stop {PKG}")
    return f"{fresh}; {after - before} ms played in 5 s with the screen off, as \"{title}\"; held back by a call, then on"


def both_ears():
    """Settings' "Both sides in both ears" reaches what plays: on unless
    switched off, a recording opens mixed; switched off while it plays -
    through the app's own preferences, which PlaybackService watches - it
    opens again with the sides apart, from where it was, and plays on; and
    back. What the ears hear is the Honor's to say (2026-11-16): this is the
    wiring."""
    fresh = fresh_audio_server()
    seconds, name = played_recording()
    sh("logcat -c")
    uid = app_uid()
    try:
        set_prefs(both_ears=None)
        sh("logcat -c")
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: tap_recording(STRANGER_OUT, name, seconds), 30, "the recording's row to tap")
        wait_for(lambda: session_is("PLAYING"), 10, "the recording to play")
        wait_log(r"player: open, both sides in both ears", 10, "the recording to open mixed")
        said = []
        for on, words in ((False, "each side in its own ear"), (True, "both sides in both ears")):
            time.sleep(3)

            def switch():
                no_underrun("as it played")
                sh("logcat -c")
                set_prefs(both_ears=on)
                wait_log(rf"player: open, {words}", 10, f"the player to open again, {words}")
                wait_for(lambda: session_is("PLAYING"), 10, "it to play on")
                # Its sound, not only the session's word: the session says
                # PLAYING for a player set to play whether or not one sounds
                # (review, 2026-11-18).
                wait_for(lambda: any(state == "started" for state, _ in players(uid)), 10,
                         f"the new player's sound, {words}")

            # From where it was: measured as a move to the earpiece is.
            skipped = skipped_across(switch)
            assert_went_on(skipped, f"switched to {words}")
            said.append(f"{words}, aimed {skipped[0]:+.0f} ms, {skipped[1]:.0f} ms against the clock"
                        + (f", silent {skipped[2]:.0f} ms" if skipped[2] is not None else ""))
        said.append(stalled_sound())
    finally:
        quietly(set_prefs, both_ears=None)
        sh(f"am force-stop {PKG}")
    return f"{fresh}; opened mixed; " + "; ".join(said)


def stalled_sound():
    """The sound stalled under the playhead: the app's process stopped for
    0.8 s as it plays - its player feeds nothing and the audio track runs
    dry - and let go on. The track says it starved (Media3's
    onAudioUnderrun), and the playhead goes on from the player's word
    (PlayClock.underrun): the session's place, across the stall, falls
    behind the device's clock by the time the sound stood still. Left where
    it was, the clock ran that far ahead of the sound for good, under the
    second it takes to see a stall itself, and a move then skipped as much
    (review, 2026-11-18)."""
    time.sleep(2)
    no_underrun("opened again, before the stall")
    sh("logcat -c")
    before = session_read()
    pid = sh(f"pidof {PKG}").strip()
    assert pid, "no process of JemRec's to stop"
    # Stopped and let go in one shell on the device, timed there: two adb
    # calls put their own round trip into the stop. 0.8 s, less what the
    # audio track holds (Media3 1.11's PCM buffer is 500 ms, refilled at
    # half - 250 to 500 ms in it), leaves the
    # sound standing for well under the second PlayClock takes for a stall
    # by itself (MOST_AHEAD_MS) - the case the underrun is for: 1.2 s, as
    # this was first, stood long enough for the old guard alone to catch it
    # (review, 2026-11-18).
    su(f"kill -STOP {pid}; sleep 0.8; kill -CONT {pid}")
    wait_log(r"player: the audio track ran dry", 10, "the audio track to say it ran dry")
    time.sleep(4)
    after = session_read()
    behind = (after["position"] - before["position"]) - (after["now"] - before["now"])
    assert -750 < behind < -100, \
        f"stalled, the playhead went on {behind:.0f} ms against the clock - ahead of the sound, or more than stood still"
    return f"stalled 0.8 s: the track ran dry, the playhead {behind:.0f} ms against the clock"


def app_uid():
    # `dumpsys package` names it userId= on older Androids and appId= on 17.
    return re.search(rf"package:{re.escape(PKG)} uid:(\d+)", sh(f"pm list packages -U {PKG}")).group(1)


def players(uid):
    """JemRec's players as `dumpsys audio` lists them: (state, usage) each."""
    return re.findall(rf"AudioPlaybackConfiguration piid:\d+ .*?u/pid:{uid}/\d+ state:(\w+) "
                      r"attr:AudioAttributes: usage=(\w+)", sh("dumpsys audio"))


def audio_mode():
    """The phone's audio mode, as `dumpsys audio` says it: NORMAL, IN_CALL, ..."""
    dump = sh("dumpsys audio")
    named = re.search(r"Actual mode = MODE_(\w+)", dump)
    if named:
        return named.group(1)
    numbered = re.search(r"mMode=(\d+)", dump)
    return {"0": "NORMAL", "1": "RINGTONE", "2": "IN_CALL", "3": "IN_COMMUNICATION"}.get(
        numbered.group(1), numbered.group(1)) if numbered else None


def ear_lock():
    """Whether JemRec holds the lock that darkens the screen at the ear: in
    `dumpsys power`'s wake locks held now, not in its history of them."""
    held = re.search(r"Wake Locks: size=\d+\n(.*?)\n\s*\n", sh("dumpsys power"), re.S)
    return bool(held) and "'jemrec:ear'" in held.group(1)


def tap_recording(number, name, seconds):
    """Tap the row of the recording [name] (its file), [seconds] long, by
    what its row shows of it, three of the list's words one after another:
    [number], its time (the file name's) and its length (whole seconds, the
    app's Recording.duration; within a second, as the file's own length
    and the saved packets' can differ). Not the first row with the number:
    older recordings of the same number are there too, and until the list
    takes the new one in, the first such row is one of them - on the Android
    12 AVD, 2026-11-29, background_playback played another call's 6 s
    recording, and failed as it ended. False with no such row on screen."""
    node = recording_row(number, name, seconds)
    if node is None:
        return False
    x1, y1, x2, y2 = bounds(node)
    sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
    return True


def recording_row(number, name, seconds, dump=None):
    """The node of the row of the recording [name] that shows [number], by
    the three words tap_recording looks for; None with no such row on
    screen."""
    at = f"{name[9:11]}:{name[11:13]}"
    lengths = {f"{t // 60}:{t % 60:02d}" for t in (int(seconds) - 1, int(seconds), int(seconds) + 1)}
    nodes = [(n, re.search(r' text="([^"]*)"', n)) for n in re.findall(r"<node [^>]*>", dump if dump is not None else ui())]
    nodes = [(n, m.group(1)) for n, m in nodes if m and m.group(1)]
    for i in range(len(nodes) - 2):
        if number in digits(nodes[i][1]) and nodes[i + 1][1] == at and nodes[i + 2][1] in lengths:
            return nodes[i][0]
    return None


def play_row(number, name, seconds):
    """Tap the row of the recording [name] (tap_recording) until it plays. A
    tap right after a cold start can be lost: the list's tip comes in a moment
    later and moves the rows down (the Android 17 AVD, 2026-11-15). Tapped
    again only after 4 s still not playing - a second tap would pause it -
    where a tap that lands plays in under one."""
    if not tap_recording(number, name, seconds):
        return None
    try:
        return wait_for(lambda: session_is("PLAYING"), 4, "the recording to play")
    except TimeoutError:
        return None


def covered():
    """Whether JemRec covers its screen at the ear (EarCover): its window at
    the lowest brightness, `sbrt=0.0` among the window's attributes in
    `dumpsys window windows`."""
    for block in sh("dumpsys window windows").split("Window{")[1:]:
        head = block.split("\n", 1)[0]
        if f"{PKG}/" in head and "MainActivity" in head:
            return "sbrt=0.0" in block
    return False


def proximity(cm):
    """The emulator's proximity sensor, through its console: 0 near, 5 far."""
    adb("emu", "sensor", "set", "proximity", str(cm))


def seek_preroll():
    """Where the sound after a seek begins, against where it was sent (1.4,
    1.14). Android's Opus decoder drops its 80 ms pre-roll after every flush,
    and Media3 feeds it from the target's own packet: until 1.4 the sound
    after a seek began up to 93 ms after the target (the 12 and 17 AVDs,
    2026-11-20). OpusPreRoll sends the player its pre-roll early once its
    decoder has decoded, and a seek that cannot be sent it - into the first
    90 ms, a replay among them, or before the decoder has decoded - gets a
    fresh decoder, sent a little early, as a file opened at a place is. The
    diag op SeekCheckOp encodes 20 s of noise with Android's own Opus encoder,
    writes it with the app's Ogg writer, decodes it straight for the
    reference, and plays it through RecordingPlayer itself, a tee after its
    processors (until 1.14 a player of the op's own, built alike: 1.4's
    review round 2, #11): six seeks while it plays, three while paused and
    then played, four files opened at a place, seeks to 0 and 40 ms, and six
    seeks sent 0, 40, 80 ... 200 ms after the file opens, each in a player
    of its own. Each seek's sound, matched against the
    reference from 20 ms in, begins between 45 ms before its target and the
    target itself: a little heard twice, nothing lost. All but a seek to 0,
    whose sound began 13.5 ms in on 12 and 17 (r 0.94, 2026-12-03) with its
    fresh decoder, where a file opened at 0 began at 0 (r 1.00): up to 15 ms
    is allowed there, so it cannot grow back unseen. Before 1.14
    (2026-12-03, the same op on the old player): to 0 and 40 ms, 87 and 47 ms
    lost on 12 and 17; a reopen 8 to 28 ms lost; a seek before the decoder
    had decoded 13.5 ms; a pre-rolled seek up to 2 ms on 17 (13 to 32 early on
    12). From 20 ms in: a fresh decoder decodes its first packet with no
    pre-roll, not quite as a straight decode does - matched 0.83-0.87 from
    its first sample - said as r0, not judged. RecordingPlayer's own use of
    the rule is unit-tested; this is Android's decoder doing what the rule
    counts on."""
    fresh = fresh_audio_server()
    said = diag("seekcheck", wait=300)
    assert "seekcheck: done" in said, f"the seek check did not finish: {said[-400:]}"
    rows = [(way, int(target), float(skip), float(r), float(r0))
            for way, target, skip, r, r0 in
            re.findall(r"seek (\w+) (\d+) skip (-?[\d.]+) r ([\d.]+) r0 ([\d.]+)", said)]
    assert len(rows) == 21, f"21 seeks measured, not {len(rows)}: {said[-600:]}"
    print("      " + "\n      ".join(re.findall(r"seek \w+ \d+ .*segments [\d,]*", said)))
    every = "every seek (way, target ms, skip ms, r, r0): " + ", ".join(str(row) for row in rows)
    unmatched = [row for row in rows if row[3] < 0.9]
    assert not unmatched, f"seeks whose sound matched no place near their target: {unmatched}; {every}"
    off = [row for row in rows if not -45 <= row[2] <= (15 if row[1] == 0 and row[0] == "start" else 0)]
    assert not off, f"seeks whose sound began more than 45 ms before their target, or after it (15 ms for a seek to 0): {off}; {every}"
    by_way = {}
    for way, _, skip, _, _ in rows:
        by_way.setdefault(way, []).append(skip)
    return (f"{fresh}; " + ", ".join(f"{way} {min(s):+.1f} to {max(s):+.1f} ms" for way, s in by_way.items())
            + f"; lowest r0 {min(row[4] for row in rows):.3f}")


# How long a long pause may be heard with Skip silence on, over the second
# left of it: the player's own silence as it goes over it, and the 20 ms
# between the op's readings. 66 to 136 ms on the 12 and 17 AVDs, 2027-01-01.
SKIP_TAKES_MS = 400


def speed_and_pauses():
    """A recording at other speeds, and with its long pauses skipped (1.32).
    First the player itself, by the diag op SpeedCheckOp: a recording of 11 s
    of talk with pauses of 30 s, 0.7 s and 5 minutes, played by
    RecordingPlayer on the phone's own decoder and audio. Skipping, each long
    pause is heard as a second of the recording and the short one whole, at
    1x, 1.5x and 2x; as recorded, 6 s of it last as long as the speed says;
    the place the player says follows the sound throughout; and played from
    inside a pause, it goes on to the next word at once. The pause of
    5 minutes is the one that matters: cut by Media3's own skipping it never
    ended, on both AVDs (2027-01-01, Pauses), and a unit test has no time to
    see that in.
    Then the app: the player's button opens the sheet, a speed tapped there is
    what the recording goes on at, by the session's word, which the
    notification's bar moves by; and Skip silence opens it again so."""
    fresh = fresh_audio_server()
    said = []
    try:
        for speed, skip in (("1", True), ("1.5", True), ("2", True), ("0.75", False), ("2", False)):
            said.append(_played_at(float(speed), skip,
                                   diag("speedcheck", "--es", "speed", speed, "--ez", "skip", str(skip).lower(), wait=60)))
            # Each op clears the log first, so read after each.
            no_underrun(f"at {speed}x, {'skipping' if skip else 'whole'}")
        from_inside = diag("speedcheck", "--ez", "inside", "true", wait=60)
        read = re.search(r"inside: first at (\d+), its end (\d+) ms after Play", from_inside)
        assert read, f"played from inside a pause, it did not play through: {from_inside[-400:]}"
        first, took = int(read.group(1)), int(read.group(2))
        # Half a second before the next word, at 338.2 s but for the codec's
        # few ms, not in the silence it was sent from; then that, 3 s of talk,
        # and the player's start and jump.
        assert first >= 338_000, f"played from inside a pause it was heard at {first} ms, in the pause"
        assert 3_500 <= took <= 3_500 + 4_000, f"from inside a pause to the end took {took} ms, not 3.5 s and a start"
        said.append(f"from inside a pause, its end {took / 1000:.1f} s after Play")
        no_underrun("from inside a pause")
    finally:
        quietly(diag, "speedcheck", "--ez", "done", "true")
    said.append(_speed_button())
    return f"{fresh}; " + "; ".join(said)


def _played_at(speed, skip, out):
    """One run of SpeedCheckOp, judged; its own words back."""
    way = "skipping" if skip else "whole"
    read = re.search(rf"speed {speed} {way} heard (\d+) place (-?\d+) to (-?\d+) ms, (\d+) read, pauses ?(.*)", out)
    assert read, f"at {speed}x, {way}, it did not play through: {out[-400:]}"
    heard, early, late = (int(read.group(n)) for n in (1, 2, 3))
    # Talk, the short pause, and a second of each long one - or the last 6 s.
    due = ((3000 + 1000 + 3000 + 700 + 2000 + 1000 + 3000) if skip else 6000) / speed
    spare = 2 * SKIP_TAKES_MS if skip else 0
    assert due - 150 <= heard <= due + 250 + spare, f"at {speed}x, {way}, {heard} ms heard, not {due:.0f}"
    # A little behind while the player's own word trails the sound (PlayClock:
    # -67 on the 17 AVD, 2027-01-01), never ahead of it.
    assert early >= -250 and late <= 60, f"at {speed}x, {way}, the place said was {early} to {late} ms off the sound"
    if skip:
        pauses = {int(of): int(ms) for of, ms in re.findall(r"(\d+):(-?\d+)", read.group(5))}
        assert set(pauses) == {30000, 700, 300000}, f"at {speed}x, pauses {pauses}"
        for of in (30000, 300000):
            assert 1000 / speed - 60 <= pauses[of] <= 1000 / speed + SKIP_TAKES_MS, \
                f"at {speed}x, {pauses[of]} ms heard of a pause of {of // 1000} s, not {1000 / speed:.0f}"
        assert abs(pauses[700] - 700 / speed) <= 60, f"at {speed}x, a pause of 0.7 s was heard as {pauses[700]} ms"
        return f"{speed}x skipping: {heard / 1000:.1f} s, pauses {pauses[30000]} and {pauses[300000]} ms"
    return f"{speed}x: 6 s in {heard / 1000:.1f} s"


def _speed_button():
    """The player's button and its sheet, on a recording paused for the taps:
    a look at the screen takes seconds, and the recording has thirty."""
    seconds, name = played_recording()
    try:
        set_prefs(play_speed=None, skip_silence=None)
        sh(f"am force-stop {PKG}")
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: play_row(STRANGER_OUT, name, seconds), 40, "the recording's row to play it")
        sh("input keyevent KEYCODE_MEDIA_PAUSE")
        wait_for(lambda: session_is("PAUSED"), 10, "it to pause")
        no_underrun("as recorded")
        sh("logcat -c")
        tap_until("Playback speed: 1x", "Skip silence", 20, "the speed's sheet")
        tap_until("2x", lambda: "2.0 times as fast" in log(), 20, "the recording to open again at 2x")
        assert session_is("PAUSED"), f"a speed chosen while it is paused, it is {session()}"
        sh("input keyevent KEYCODE_BACK")
        wait_for(lambda: on_screen("Playback speed: 2x"), 15, "the button to say 2x, its sheet closed")
        sh("input keyevent KEYCODE_MEDIA_PLAY")
        wait_for(lambda: session_is("PLAYING"), 10, "it to play on at 2x")
        # Past the session's next update each time, every 3 s while it plays:
        # by what the app said, not only worked out from the speed it said.
        time.sleep(1)
        first = session_read()
        time.sleep(4)
        second = session_read()
        assert second["speed"] == 2.0, f"the session's speed is {second['speed']}"
        assert second["updated"] > first["updated"], "the app updated its session not once in 4 s"
        pace = (second["position"] - first["position"]) / (second["now"] - first["now"])
        assert 1.9 <= pace <= 2.1, f"at 2x the recording went on at {pace:.2f}"
        no_underrun("at 2x")
        sh("input keyevent KEYCODE_MEDIA_PAUSE")
        wait_for(lambda: session_is("PAUSED"), 10, "it to pause again")
        sh("logcat -c")
        tap_until("Playback speed: 2x", "Skip silence", 20, "the speed's sheet again")
        tap_until("Skip silence", lambda: "long pauses skipped" in log(), 20, "the recording to open again, skipping")
        wait_log(r"player: \d+ long pauses, read in", 15, "the recording read for its pauses")
        sh("input keyevent KEYCODE_BACK")
        wait_for(lambda: on_screen("Playback speed: 2x, skipping silence"), 15, "the button to say it skips silence")
    finally:
        quietly(set_prefs, play_speed=None, skip_silence=None)
        sh(f"am force-stop {PKG}")
    return f"from its button: {pace:.2f}x by the session, then skipping"


def raise_to_listen():
    """Raised to the ear - the proximity sensor set near through the
    emulator's console - a recording playing from its row moves to the
    earpiece: voice-call audio, the lock that darkens the screen held, the
    screen covered, and the audio mode left normal - which is what keeps the
    recorder from taking it for a messenger call: it counts one only in
    communication mode (Voip.java; measured on the Honor with four messengers
    watched, 2026-11-15; no check here switches a messenger on). Lowered,
    it goes back to the loudspeaker and plays on. A call answered, JemRec
    off the screen and the phone raised, moves it to the earpiece while it
    waits, and it plays on there. The player's button moves
    it too, that recording alone: the next one tapped plays on the
    loudspeaker (1.31); and with Earpiece in Settings, a recording opens there. An
    emulator has no earpiece: the debug build acts as if it had one (the
    `earpiece` diag op), so what is checked is all but the sound."""
    fresh = fresh_audio_server()
    seconds, name = played_recording()
    sh("logcat -c")
    uid = app_uid()
    try:
        proximity(5)
        sh(f"am start -n {PKG}/.MainActivity")
        diag("earpiece", "--ez", "on", "true")
        # Opened again, so the screen reads the earpiece it now has.
        sh(f"am force-stop {PKG}")
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: play_row(STRANGER_OUT, name, seconds), 40, "the recording's row to play it")
        wait_for(ear_lock, 10, "the lock that darkens the screen at the ear")
        wait_for(lambda: ("started", "USAGE_MEDIA") in players(uid), 10, "it to play on the loudspeaker")
        time.sleep(1)  # past the quiet start, when a reading waits (AtTheEar)

        def raise_it():
            proximity(0)
            wait_for(lambda: ("started", "USAGE_VOICE_COMMUNICATION") in players(uid), 10,
                     "the recording to move to the earpiece")

        skipped = skipped_across(raise_it)
        assert_went_on(skipped, "raised")
        assert session_is("PLAYING"), f"raised, it is {session()}"
        wait_for(covered, 10, "JemRec to cover its screen at the ear")
        mode = audio_mode()
        assert mode == "NORMAL", f"raised, the audio mode is {mode}"
        time.sleep(1)  # past the quiet after the move

        def lower_it():
            proximity(5)
            wait_for(lambda: ("started", "USAGE_MEDIA") in players(uid), 10,
                     "the recording back on the loudspeaker as it is lowered")

        skipped_down = skipped_across(lower_it)
        assert_went_on(skipped_down, "lowered")
        assert session_is("PLAYING"), f"lowered, it is {session()}"
        wait_for(lambda: not covered(), 10, "the cover to go as the phone is lowered")
        assert ear_lock(), "lowered, the lock was let go while it plays on"
        # A call holds it back. Answered, the call's screen over JemRec's,
        # and raised for the call: it is moved to the earpiece while it
        # waits, and plays on there after the call. Unwatched under the
        # call's screen it played on 1.8 s from the loudspeaker at the ear
        # (the Honor, 2026-11-16), until JemRec's screen came back.
        adb("emu", "gsm", "call", STRANGER_IN)
        wait_for(lambda: session_is("PAUSED"), 15, "a ringing call to hold it back")
        answer_ring(f"the call from {STRANGER_IN}")
        wait_for(lambda: audio_mode() == "IN_CALL", 15, "the call to be answered")
        # The Honor's call screen covers JemRec's; answered by the call key,
        # the Android 12 and 13 AVDs left JemRec in front (2026-11-16), so
        # it is sent Home there - off the screen, as under the call's.
        def in_front():
            return PKG in sh("dumpsys activity activities | grep -E 'topResumedActivity|ResumedActivity:'")
        try:
            wait_for(lambda: not in_front(), 5, "")
        except TimeoutError:
            sh("input keyevent KEYCODE_HOME")
        wait_for(lambda: not in_front(), 10, "JemRec's screen gone under the call")
        time.sleep(1)  # past the quiet start of the watch under the call
        proximity(0)
        wait_for(lambda: any(u == "USAGE_VOICE_COMMUNICATION" for _, u in players(uid)), 10,
                 "the recording to move to the earpiece under the call")
        assert session_is("PAUSED"), f"under the call, it is {session()}"
        hang_up()
        wait_for(lambda: ("started", "USAGE_VOICE_COMMUNICATION") in players(uid), 15,
                 "it to play on at the earpiece after the call")
        time.sleep(1)  # past the quiet after the move
        proximity(5)
        wait_for(lambda: ("started", "USAGE_MEDIA") in players(uid), 10,
                 "the loudspeaker as it is lowered after the call")
        sh(f"am start -n {PKG}/.MainActivity")
        # The call's own recording comes in at the top of the list as this
        # looks, and moves the playing row down: seen before it and tapped
        # after, the button was the new row, which played instead (16,
        # 2026-12-21). So both in one look, the recording played being 30 s.
        _, call_seconds, call_name = saved()

        def moved_by_its_button():
            screen = ui()
            if on_screen("Playing through the earpiece - tap for the loudspeaker", screen):
                return True
            if recording_row(STRANGER_IN, call_name, call_seconds, screen):
                for node in re.findall(r"<node [^>]*>", screen):
                    if "Playing through the loudspeaker - tap for the earpiece" in labels(node):
                        x1, y1, x2, y2 = bounds(node)
                        sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
                        break
            return False

        wait_for(moved_by_its_button, 20, "the call's recording in the list, and the player's earpiece button")
        wait_for(lambda: ("started", "USAGE_VOICE_COMMUNICATION") in players(uid), 10,
                 "the button to move it to the earpiece")
        # Paused, moved back by the button, played: it goes on from where the
        # pause left it. Read once the sound has run 4 s, so the player's own
        # word has had its say over the clock (above), against where the
        # pause held it and the moment the session said it played - its
        # first word's update time, not the media key's, whose `input`
        # command took up to half a second to start (2026-11-18).
        sh("input keyevent KEYCODE_MEDIA_PAUSE")
        wait_for(lambda: session_is("PAUSED"), 10, "the media key to pause it")
        time.sleep(1)
        paused = session_read()
        held = paused["position"]
        tap_until("Playing through the earpiece - tap for the loudspeaker",
                  "Playing through the loudspeaker - tap for the earpiece", 15, "the button, paused")
        # Opened again where the pause held it: both the clock's place, so
        # this cannot see the clock itself wrong at a pause (PlayClockTest).
        aim_paused = reopen_aim(paused)
        time.sleep(1)
        sh("input keyevent KEYCODE_MEDIA_PLAY")
        went_on = wait_for(lambda: (lambda r: r if r and r["state"] == "PLAYING" else None)(session_read()), 10,
                           "the media key to play it on", step=0.1)
        time.sleep(4)
        later = session_read()
        skipped_paused = (aim_paused, (later["position"] - held) - (later["now"] - went_on["updated"]))
        assert_went_on(skipped_paused, "paused and moved")
        # Every move opens a new audio track - at the ear, as voice-call
        # audio - and none ran short in all of them (review, 2026-11-18).
        no_underrun("moved between the loudspeaker and the earpiece")
        # The button's choice is the playing recording's alone: at the
        # earpiece by it, another tapped over it plays on the loudspeaker. The
        # screen's controller names the new one with the old one's output
        # until the session answers, and it was moved to the earpiece a moment
        # after it began (until 1.31), so it is read 2 s in. The first one
        # paused: it is near its end by now.
        sh("input keyevent KEYCODE_MEDIA_PAUSE")
        wait_for(lambda: session_is("PAUSED"), 10, "the media key to pause it before the next one")
        tap_until("Playing through the loudspeaker - tap for the earpiece",
                  "Playing through the earpiece - tap for the loudspeaker", 15, "the button, before the next recording")
        wait_for(lambda: any(u == "USAGE_VOICE_COMMUNICATION" for _, u in players(uid)), 10,
                 "the button to move it to the earpiece again")
        wait_for(lambda: play_row(STRANGER_IN, call_name, call_seconds), 20, "the call's recording to play over it")
        time.sleep(2)
        next_one = players(uid)
        assert ("started", "USAGE_MEDIA") in next_one and ("started", "USAGE_VOICE_COMMUNICATION") not in next_one, (
            f"the earpiece chosen for the recording before went on to the next: {next_one}")
        # Earpiece in Settings: the next recording opens there. The screen
        # reads the setting as it opens: opened again after.
        diag("pref", "--es", "key", "play_through", "--es", "value", "EARPIECE")
        sh(f"am force-stop {PKG}")
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: play_row(STRANGER_OUT, name, seconds), 40, "the recording's row to play it with Earpiece set")
        wait_for(lambda: ("started", "USAGE_VOICE_COMMUNICATION") in players(uid), 10,
                 "it to open at the earpiece")
        assert ("started", "USAGE_MEDIA") not in players(uid), f"it played on the loudspeaker too: {players(uid)}"
        mode = audio_mode()
        assert mode == "NORMAL", f"at the earpiece by Settings, the audio mode is {mode}"
    finally:
        proximity(5)
        # A step that failed under the call leaves it up for the checks after;
        # said, not raised, so the step's own failure is the one reported.
        try:
            if not phone_idle():
                hang_up()
        except Exception as e:
            print(f"     (the call could not be ended afterwards: {e})")
        try:
            quietly(diag, "pref", "--es", "key", "play_through")
            quietly(diag, "earpiece", "--ez", "on", "false")
        finally:
            sh(f"am force-stop {PKG}")
    silent = (f" (silent {skipped[2]:.0f} ms)" if skipped[2] is not None else "")
    silent_down = (f" (silent {skipped_down[2]:.0f} ms)" if skipped_down[2] is not None else "")
    return (f"{fresh}; raised: voice-call audio, aimed {skipped[0]:+.0f} ms, {skipped[1]:.0f} ms ahead of the clock"
            f"{silent}, screen covered, mode NORMAL, lock held; "
            f"lowered: the loudspeaker, aimed {skipped_down[0]:+.0f} ms, {skipped_down[1]:.0f} ms{silent_down}, playing on; "
            f"paused, moved and played: aimed {skipped_paused[0]:+.0f} ms, {skipped_paused[1]:.0f} ms; "
            "raised under a call: the earpiece while held back, playing on there; "
            "the button moves it; Earpiece in Settings opens it there")


def windows(dump=None):
    """How many of JemRec's main screens Android holds, in any task: in
    [dump], `dumpsys activity activities` as read, or read now."""
    return len(re.findall(r"Hist\s+#\d+: ActivityRecord\{[^}]*" + re.escape(PKG) + r"/\S*MainActivity",
                          sh("dumpsys activity activities") if dump is None else dump))


# MainActivity.open's flags: NEW_TASK, CLEAR_TOP and SINGLE_TOP, as the tile,
# the media notification and every notification start JemRec.
OPEN_FLAGS = "0x34000000"


def one_window():
    """JemRec is one window by its own ways in. Begun by one of them - as
    from a notification, so the task's first intent is not the launcher's -
    the same way in again and the tile's long press, which Android starts,
    leave one main screen; a folder picker opened over it stays when the
    launcher's intent comes (`am start` with Launcher3's flags for an icon's
    tap; the window it makes then goes at once), and JemRec's own way in
    finishes it."""
    # Launcher3's flags for an icon's tap: NEW_TASK and RESET_TASK_IF_NEEDED.
    launcher = (f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "
                f"-f 0x10200000 -n {PKG}/.MainActivity")
    try:
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh(f"am force-stop {PKG}")
        sh(f"am start -W -n {PKG}/.MainActivity -f {OPEN_FLAGS}")
        wait_for(lambda: windows() == 1, 15, "JemRec open")
        sh(f"am start -W -n {PKG}/.MainActivity -f {OPEN_FLAGS}")
        sh(f"am start -W -a android.service.quicksettings.action.QS_TILE_PREFERENCES -n {PKG}/.MainActivity")
        time.sleep(2)
        assert windows() == 1, f"{windows()} windows after JemRec's way in and the tile's long press"
        tap_until("Settings", "Back", 30, "the Settings gear")
        scroll_to("Saving to")
        tap_until("Saving to", "Change", 15, "the folder question")
        tap_until("Change", lambda: on_screen_any_case("Use this folder"), 15, "Android's folder picker")
        sh("input keyevent KEYCODE_HOME")
        sh(launcher)
        time.sleep(2)
        assert on_screen_any_case("Use this folder"), "the launcher did not bring the picker back"
        assert windows() == 1, f"{windows()} windows after the launcher over the picker"
        sh(f"am start -W -n {PKG}/.MainActivity -f {OPEN_FLAGS}")
        wait_for(lambda: not on_screen_any_case("Use this folder"), 10, "JemRec's own way in to finish the picker")
        assert windows() == 1, f"{windows()} windows after JemRec's way in over the picker"
    finally:
        quietly(leave_androids_screens)
        sh(f"am force-stop {PKG}")
    return "one window: its own way in, the tile's long press, the launcher over a picker (kept), its way in (picker gone)"


def keyboard_up():
    """Whether Android shows the on-screen keyboard: `mInputShown` in
    `dumpsys input_method` (InputMethodManagerService on 12 and 13,
    ImeVisibilityStateComputer from 14, AOSP). Not found at all, the dump
    has changed: a failure of its own, never read as down."""
    found = re.findall(r"mInputShown=(true|false)", sh("dumpsys input_method"))
    assert found, "no mInputShown in dumpsys input_method: read the keyboard another way"
    return found[-1] == "true"


def search_field():
    """The list's search, as the user meets it: opened, its field takes the
    keyboard; the call's own number typed in keeps its row, and a word no
    recording has leaves "No matches"; Clear empties it, the row back and
    the keyboard still up for the next word. Then six turns: the words kept,
    the keyboard up after each, and the next word typed at their end. 1.14
    moved the field to a TextFieldState, and foundation 1.13's field waits
    for its window's focus before it connects to the keyboard - after a
    turn too late for Android to bring the keyboard back: it was down after
    4 turns of 12 on the 17 AVD and 2 of 2 on the Honor, and after none of 8
    on the 12 AVD (2026-12-04), so it is VERSIONED, for 17. JemRecApp turns
    that wait off. Each turn is read from the screen's own
    shape in the same dump as the words, so no screen from before it
    passes. Robolectric, where the rest of it is
    tested (BehaviourTest theSearchFieldNarrowsTheListAndClears), has no
    keyboard. The plain seek bar it moved too is not dragged here: the list
    fills in each row's waveform as it is shown (WaveformFill), which takes
    its place, and its drag is Compose's own input, which Robolectric runs
    (aDragOnThePlainSliderSeeksWhereItEnds)."""
    seconds, name = played_recording()

    def field_says(words):
        return any(f'text="{words}"' in n and "EditText" in n for n in re.findall(r"<node [^>]*>", ui()))

    try:
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh(f"am force-stop {PKG}")
        sh(f"am start -W -n {PKG}/.MainActivity -f {OPEN_FLAGS}")
        wait_for(lambda: recording_row(STRANGER_OUT, name, seconds) is not None, 30, "the call's row")
        assert not keyboard_up(), "the keyboard up before the search opened"
        # Tapped again until the field is there, never for the keyboard: a
        # second tap on the open search folds it away.
        tap_until("Search recordings", lambda: "EditText" in ui(), 15, "the search field")
        wait_for(keyboard_up, 10, "the keyboard as the search opens")
        sh("input text 1234")
        wait_for(lambda: field_says("1234"), 10, "1234 in the field")
        wait_for(lambda: recording_row(STRANGER_OUT, name, seconds) is not None, 10, "the call's row, its number searched")
        sh("input text zq")
        wait_for(lambda: on_screen("No matches"), 10, "No matches for 1234zq")
        assert recording_row(STRANGER_OUT, name, seconds) is None, "the call's row still there for 1234zq"
        tap_until("Clear search", lambda: not on_screen("No matches"), 15, "the list back as Clear empties the search")
        wait_for(lambda: recording_row(STRANGER_OUT, name, seconds) is not None, 10, "the call's row back")
        assert not field_says("1234zq"), "the field still says 1234zq after Clear"
        assert keyboard_up(), "the keyboard went with Clear"
        # Turned by hand's setting, not the sensor: on its side and back,
        # three times. Each turn makes MainActivity anew (no configChanges),
        # its search drawn in the side panel on its side, the header upright.
        sh("input text 1234")
        wait_for(lambda: field_says("1234"), 10, "1234 in the field again")
        rotation = {key: sh(f"settings get system {key}").strip() for key in ("accelerometer_rotation", "user_rotation")}

        def turned_and_says(words, side):
            # One dump for both: the words, and the screen's shape - wider
            # than tall on its side - so it is the screen after the turn.
            x = ui()
            frame = re.search(r'<node [^>]*bounds="\[0,0\]\[(\d+),(\d+)\]"', x)
            return bool(frame) and (int(frame.group(1)) > int(frame.group(2))) == side and \
                any(f'text="{words}"' in n and "EditText" in n for n in re.findall(r"<node [^>]*>", x))

        try:
            sh("settings put system accelerometer_rotation 0")
            for turn in range(1, 7):
                sh(f"settings put system user_rotation {turn % 2}")
                wait_for(lambda: turned_and_says("1234", turn % 2 == 1), 15, f"1234 kept after turn {turn}")
                wait_for(keyboard_up, 10, f"the keyboard up after turn {turn}")
            sh("input text zq")
            wait_for(lambda: field_says("1234zq"), 10, "zq typed at the end of 1234 after the turns")
        finally:
            # As it was; a setting never set before is deleted, not written
            # as "null".
            for key, was in rotation.items():
                sh(f"settings put system {key} {was}" if was.isdigit() else f"settings delete system {key}")
    finally:
        sh(f"am force-stop {PKG}")
    return ("keyboard up as it opened; 1234 kept the call's row, 1234zq left No matches; Clear brought it back, "
            "keyboard up; six turns kept 1234 and the keyboard, zq typed at its end")


def app_words(language, name):
    """JemRec's text [name] in [language] - or in the folder of that name -
    from its own files: what the check looks for on a screen is what the app
    is built with."""
    folder = language if language.startswith("values") else "values" if language == "en" else f"values-{language}"
    for path in sorted(glob.glob(os.path.join(ROOT, "app/src/main/res", folder, "strings*.xml"))):
        for text in ElementTree.parse(path).getroot().iter("string"):
            if text.get("name") == name:
                return re.sub(r"\\(['\"])", r"\1", "".join(text.itertext()))
    raise AssertionError(f"no text {name} in {folder}")


def set_language(tag):
    """JemRec in the language [tag], as its user changes it: its own on
    Android's page for it from 13, the phone's on 12, which has no such page
    (LanguageProbe). "" on 13 and later: the phone's again."""
    if int(sh("getprop ro.build.version.sdk").strip()) >= 33:
        sh(f"cmd locale set-app-locales {PKG} --user 0 --locales '{tag}'")
        return
    prepare_fake_call()
    said = sh("CLASSPATH=/data/local/tmp/voip-probe.jar app_process / "
              f"com.jemcik.jemrec.probe.LanguageProbe {tag or 'en-US'} 2>&1")
    assert "the phone's language" in said, f"the phone's language was not set: {said[-300:]}"


def in_english():
    """The language a run stopped inside `language` left - its `finally` never
    ran - put back before any check reads a screen: Android keeps it across
    cold boots, JemRec's own from 13 and the phone's on 12."""
    if int(sh("getprop ro.build.version.sdk").strip()) >= 33:
        left = re.search(r"are \[([^\]]+)\]", sh(f"cmd locale get-app-locales {PKG} --user 0"))
        if left:
            print(f"     (JemRec was left in {left.group(1)}: the phone's language again)")
            set_language("")
        return
    left = sh("getprop persist.sys.locale").strip()
    if left not in ("", "en-US"):
        print(f"     (the phone was left in {left}: English again)")
        set_language("en-US")


def channel_names():
    """JemRec's notification channels as Android's settings list them."""
    record = re.search(rf"AppSettings: {PKG} .*?(?=AppSettings: |\Z)", sh("dumpsys notification --noredact"), re.S)
    assert record, "JemRec has no notification settings"
    return dict(re.findall(r"NotificationChannel\{mId='([^']+)', mName=(.*?), mDescription", record.group(0)))


# A phone's languages, and the folder JemRec's text for them is in: the first
# one's own, or the one Android takes for a region JemRec has no text of its
# own for. Taiwan's Chinese is in other characters and Polish is none of
# JemRec's: the phone's next language, or English. Indonesian is "id" and Hebrew
# "he", and their folders have the codes Android still looks for. No two
# neighbours in the same one, or the second would pass on the first's screen.
PHONES_IN = (("es-MX", "values-es"), ("pt-PT", "values-pt-rBR"), ("it-IT", "values-it"),
             ("tr-TR", "values-tr"), ("de-AT", "values-de"), ("fr-CA", "values-fr"),
             ("hi-IN", "values-hi"), ("id-ID", "values-in"), ("he-IL", "values-iw"),
             ("ja-JP", "values-ja"), ("zh-SG", "values-zh-rCN"), ("zh-TW", "values"),
             ("zh-TW,ja-JP", "values-ja"), ("pl-PL,es-ES", "values-es"))


def each_language():
    """Home's header in every other language JemRec has, by the phones that get
    it: what TalkBack reads of it, so a text left in another language fails.
    Whether it is drawn whole is OneLineTest's to say."""
    for tag, folder in PHONES_IN:
        set_language(tag)
        sh(f"am start -W -n {PKG}/.MainActivity")
        ready = app_words(folder, "header_say_auto")
        wait_for(lambda: header_says(ready), 20, f"home's header for a phone in {tag}, from {folder}")


def language():
    """The language changed under JemRec, twice: in the middle of a recorded
    call, to Ukrainian, and back to English with JemRec not running. The call
    is saved whole and named as every call is; the notification that is up
    says the same in Ukrainian, and so do its channels, home's header - in
    every other language JemRec has too (each_language) - and the Settings
    screen. With no process to hear of the change, Android's broadcast starts
    one, which names the channels in English again. From 13
    it is JemRec's own language, on 12 the phone's (set_language)."""
    names = {"jemrec.messages.v2": "calls_channel_messages", "jemrec.problem.v1": "calls_channel_problems",
             "jemrec.ask.v2": "calls_channel_ask", "jemrec.aftercall.v2": "calls_channel_after"}

    def named(tongue):
        now = channel_names()
        return all(now.get(channel) == app_words(tongue, text) for channel, text in names.items())

    notes = lambda: sh("dumpsys notification --noredact")
    set_language("en-US")
    try:
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh(f"am start -W -n {PKG}/.MainActivity")
        wait_for(lambda: named("en"), 15, "the channels in English")
        past_recent_end()
        sh("logcat -c")
        rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
        adb("emu", "gsm", "call", STRANGER_IN)
        wait_more(r"callwatch: ringing", rings, 15, f"{STRANGER_IN} to ring")
        time.sleep(2)
        answer_ring(f"the call from {STRANGER_IN}")
        wait_more(r"off-hook \(", answers, 15, f"the call from {STRANGER_IN} to be answered")
        wait_for(lambda: app_words("en", "calls_now_recording") in notes(), 10, "the call's notification")
        time.sleep(3)
        set_language("uk-UA")
        # Both in one read: posted again, it is in the dump's queue beside the
        # one it replaces for a moment (Android 16, 2026-12-23).
        wait_for(lambda: (now := notes()) and app_words("uk", "calls_now_recording") in now
                 and app_words("en", "calls_now_recording") not in now, 10, "the call's notification in Ukrainian, and it alone")
        wait_for(lambda: named("uk"), 10, "the channels in Ukrainian")
        time.sleep(3)
        hang_up()
        saved_as = exact("_in_")
        wait_for(lambda: app_words("uk", "calls_action_play") in notes(), 20, "the call's after-call notification in Ukrainian")
        sh(f"am start -W -n {PKG}/.MainActivity")
        ready = app_words("uk", "header_say_auto")
        wait_for(lambda: header_says(ready), 20, "home's header in Ukrainian")
        # From home, whose header it reads; and Ukrainian again after it, for
        # the change back to English below to be one.
        each_language()
        set_language("uk-UA")
        wait_for(lambda: header_says(ready), 20, "home's header in Ukrainian again")
        wait_for(lambda: named("uk"), 10, "the channels in Ukrainian again")
        gear = app_words("uk", "title_settings")
        tap_until(gear, app_words("uk", "settings_back"), 30, "Settings in Ukrainian")
        if int(sh("getprop ro.build.version.sdk").strip()) >= 33:
            scroll_to(app_words("uk", "settings_language_title"))
            assert on_screen(app_words("uk", "language_name")), "the Language row does not name the language"
        # Ended in the background, as Android ends one for the memory: nothing
        # of JemRec's runs when the language changes back. Asked again while it
        # works: `am kill` leaves one that is in use.
        assert sh(f"pidof {PKG}").strip(), "no process to end"
        past_recent_end()
        sh("input keyevent KEYCODE_HOME")

        def gone():
            sh(f"am kill {PKG}")
            return not sh(f"pidof {PKG}").strip()
        wait_for(gone, 30, "JemRec's process to end")
        set_language("en-US")
        wait_for(lambda: named("en"), 30, "the channels in English again, with JemRec not running")
    finally:
        # From 13 JemRec is the phone's own language's again, English on every
        # AVD; on 12 the phone has been put back to it above, or is here.
        quietly(end_any_call)
        quietly(set_language, "")
        sh(f"am force-stop {PKG}")
    return f"{saved_as}; its notification, the channels and the screens in Ukrainian, home in every other language, then English again from no process"


# Unicode's marks that keep a name, a number or a time whole in a line of
# Hebrew (text/ReadingOrder.kt), and nothing anybody sees.
ORDER_MARKS = re.compile("[\u200e\u200f\u2066-\u2069]")


def right_to_left():
    """JemRec in Hebrew, its screens mirrored and what runs with time not:
    Settings' button is on the left, the notification after a call names the
    caller's number with the mark that keeps it whole - without it Android
    showed "+44 7700" as "7700 44+" - and a tap three quarters along
    the waveform from its left end goes to three quarters of the call. Mirrored
    with the rest, it went to one quarter. What the letters look like is the
    screen tests' to say (DrawnOrder)."""
    def text(name):
        return app_words("values-iw", name)

    def node(label):
        return next((n for n in re.findall(r"<node [^>]*>", ui()) if text(label) in labels(n)), None)

    try:
        set_language("he-IL")
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh(f"am start -W -n {PKG}/.MainActivity")
        ready = text("header_say_auto")
        wait_for(lambda: header_says(ready), 20, "home's header in Hebrew")
        width = int(re.findall(r"(\d+)x\d+", sh("wm size"))[-1])
        gear = wait_for(lambda: node("home_open_settings"), 15, "Settings' button")
        assert bounds(gear)[2] <= width / 2, f"Settings' button is at {bounds(gear)} of {width}"
        past_recent_end()
        sh("logcat -c")
        ring_in(WITH_A_PLUS, ring_s=2, talk_s=16)
        saved_as = exact("_in_")
        _, seconds, name = saved()

        def titled():
            # JemRec's own alone: the phone app's for the call has the number too.
            shade = sh("dumpsys notification --noredact").split("NotificationRecord(")
            titles = [re.search(r"android\.title=String \((.*)\)", n) for n in shade if f" pkg={PKG} " in n.split("\n")[0]]
            return next((t.group(1) for t in titles if t and WITH_A_PLUS[1:] in digits(t.group(1))), None)
        title = wait_for(titled, 20, "the notification after the call, with the caller's number")
        assert title.startswith("\u200e+"), f"the number has no mark before it: {title!r}"

        # Its row, read without the marks as the other checks read one.
        sh(f"am start -W -n {PKG}/.MainActivity")

        def played():
            row = recording_row(WITH_A_PLUS[1:], name, seconds, ORDER_MARKS.sub("", ui()))
            if row is None:
                return False
            x1, y1, x2, y2 = bounds(row)
            sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
            # A tap can be lost as the list settles (play_row).
            try:
                return wait_for(lambda: session_is("PLAYING"), 4, "the recording to play")
            except TimeoutError:
                return False
        wait_for(played, 30, "the recording to play at a tap on its row")
        sh("input keyevent KEYCODE_MEDIA_PAUSE")
        wait_for(lambda: session_is("PAUSED"), 10, "it to pause")
        x1, y1, x2, y2 = bounds(wait_for(lambda: node("row_position"), 15, "the waveform"))
        wanted = seconds * 750

        def position():
            now = session()
            return now[1] if now else None
        before = wait_for(session, 10, "the player's position")[1]
        assert before < wanted - 3000, f"at {before / 1000:.1f} s before the tap already"
        sh(f"input tap {x1 + (x2 - x1) * 3 // 4} {(y1 + y2) // 2}")
        wait_for(lambda: (at := position()) is not None and abs(at - wanted) < 1500, 10,
                 f"a tap three quarters along to go to {wanted / 1000:.1f} s of {seconds:.1f}")
        at = wait_for(session, 10, "the player's position")[1] / 1000
    finally:
        quietly(end_any_call)
        quietly(set_language, "")
        sh(f"am force-stop {PKG}")
    return f"{saved_as}; Settings on the left, {ORDER_MARKS.sub('', title)} whole, three quarters along at {at:.1f} s of {seconds:.1f}"


def process_death():
    """Android may end JemRec's process while it is out of sight, and the
    user coming back finds it where they left it: the screen and the home
    tab, from the window's saved state (SavedPlace). Made to happen with
    `am kill`, which ends an app's process only where that is safe - in the
    background - as Android ends one for the memory (adb's reference: "kills
    only processes that are safe to kill"); come back to by the launcher's
    intent, which brings the task forward. Until 1.2 it came back on home's
    first tab."""
    launcher = (f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "
                f"-f 0x10200000 -n {PKG}/.MainActivity")

    def in_front():
        return PKG in sh("dumpsys activity activities | grep -E 'topResumedActivity|ResumedActivity:'")

    try:
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh(f"am force-stop {PKG}")
        sh(f"am start -W -n {PKG}/.MainActivity -f {OPEN_FLAGS}")
        tap_until("Calls", lambda: tab_picked("Calls"), 30, "the Calls tab")
        tap_until("Settings", "Back", 30, "the Settings gear")
        sh("input keyevent KEYCODE_HOME")
        wait_for(lambda: not in_front(), 15, "JemRec off the screen")
        process = sh(f"pidof {PKG}").strip()
        assert process, "no process to end"
        # Android saves the window's state as it stops it; a kill before that
        # would test nothing.
        time.sleep(2)
        sh(f"am kill {PKG}")
        wait_for(lambda: sh(f"pidof {PKG}").strip() != process, 15, "the process to end")
        assert windows() == 1, f"{windows()} main screens held after the kill, where Android keeps one"
        sh(launcher)
        wait_for(lambda: in_front() and on_screen("Back"), 20, "JemRec back on Settings")
        assert sh(f"pidof {PKG}").strip() != process, "the same process: nothing was ended"
        tap_until("Back", lambda: tab_picked("Calls"), 20, "home on the Calls tab")
    finally:
        sh(f"am force-stop {PKG}")
    return "ended in the background: back on Settings, and Back to the Calls tab"


def tap_node(found):
    """Tap the middle of the first node on screen that [found] picks."""
    for node in re.findall(r"<node [^>]*>", ui()):
        if found(node):
            x1, y1, x2, y2 = bounds(node)
            sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
            return True
    return False


def labels(node):
    """What uiautomator says a node shows: its text and content description."""
    return re.findall(r'(?:text|content-desc)="([^"]*)"', node)


def bounds(node):
    """A node's (left, top, right, bottom) on screen."""
    return tuple(int(v) for v in re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())


def tap(label):
    """Tap the first node whose text or content description is [label]."""
    return tap_node(lambda node: label in labels(node))


def tap_id(resource_id):
    """Tap the first node with [resource_id]."""
    return tap_node(lambda node: f'resource-id="{resource_id}"' in node)


def on_screen(label, dump=None):
    """[label] a node's whole text or description - in [dump], a screen
    already read, or a new one."""
    return f'"{label}"' in (dump if dump is not None else ui())


def header_says(words, dump=None):
    """Whether home's header says [words] first. Each look's header is one
    node to accessibility, the sentence TalkBack hears (headerSpeech), and a
    dump is what accessibility gets: since 1.4 Memo's title is no node of its
    own either - TalkBack said it twice (the Honor, 2026-11-20)."""
    return f'content-desc="{words}' in (dump if dump is not None else ui())


def tab_picked(label):
    """Whether home is on the tab [label]. Compose marks the tab selected and
    draws its name in a child: the Android 17 AVD's dump has selected="true"
    on a View with no text, and "Calls" on the TextView inside it
    (2026-11-18)."""
    try:
        tabs = ElementTree.fromstring(ui()).iter("node")
    except ElementTree.ParseError:
        return False  # a dump cut short: look again
    return any(tab.get("selected") == "true" and any(label in (n.get("text"), n.get("content-desc")) for n in tab.iter("node"))
               for tab in tabs)


def tap_until(label, shown, timeout, what):
    """Tap [label] until [shown] is on screen - or, a function, says it is.
    A tap can be lost: on the Android 17 AVD, the gear tapped at the first
    dump that showed it, ~3 s after `am start`, opened nothing six times in
    six, and one dump later ten in ten (2026-10-25); and a tap on a list
    still moving after a swipe only stops it.

    Timed out, it says what was on screen then: the report's own screen is
    read after the check's cleanup has moved it on. On the Android 13 AVD,
    2026-11-27, an "Application Error" window of Android's Bluetooth, which
    had crashed in a loop, sat over JemRec and took every tap on the gear,
    and the report said only "the Settings gear" over the launcher.

    Once a tap has landed, each look first asks for [shown]: the screen it
    brings may come after the tap's 3 s, with [label] gone from it, and no
    tap again would ever look. one_window's picker, 2026-12-04 (the 12
    AVD): the one look in the tap's 3 s failed in all three of its tries,
    6 s in all; the next, for "Change" alone, found the picker without it,
    the one after failed again, and the 15 s ran out."""
    came = shown if callable(shown) else lambda: on_screen(shown)
    end = time.monotonic() + timeout
    landed = False
    while time.monotonic() < end:
        try:
            if landed and (found := came()):
                return found
            tapped = tap(label)
        except DumpFailed:
            tapped = False  # the screen not read: look again
        if tapped:
            landed = True
            try:
                return wait_for(came, 3, what)
            except TimeoutError:
                continue
        time.sleep(0.5)
    raise TimeoutError(f"{what}; on screen then: {_screen_words()}")


def _screen_words(limit=300):
    """The screen's words in one line, for a failure's message: one line, so
    run() still adds the call lines after it (what_happened)."""
    try:
        words = [w for n in re.findall(r"<node [^>]*>", ui()) for w in labels(n) if w.strip()]
    except Exception as e:  # what failed is the tap, not this
        return f"(not read: {e})"
    said = " | ".join(" ".join(html.unescape(w).split()) for w in words) or "(nothing)"
    return said if len(said) <= limit else said[:limit] + " ..."


def scroll_to(label):
    """Scroll until [label] is drawn in the top two thirds of the screen,
    where a tap reaches it. Listed is not enough: uiautomator lists a row
    still below the edge, with no size (bounds [0,0][0,0], the Android 12
    AVD), and a row low in Android's folder picker sits under its button
    bar (the Honor) - a tap on either opened nothing (2026-10-26). Drags of
    half the screen with no fling (drag): a row below that window moves up
    half the screen at most - less where a list starts counting at the
    touch slop - so it comes to rest in the window or still below it, never
    past the screen's top. Never listed at all, it is a failure of its own,
    not of the tap after it.

    What is under [label] can be read then, not what is above it: the row
    above may be behind the screen's title bar, where uiautomator skips it.
    port_opened_elsewhere scrolled to the row under the one it read, and on
    the 12 AVD, 2026-12-26, JemRec said the port was not its own at y
    266-328, under the bar, and the check found no line."""
    width, height = (int(v) for v in re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    seen, failed = False, None
    for _ in range(12):
        try:
            dump, failed = ui(), None
        except DumpFailed as e:
            # Not read: read again, with no swipe that could carry the row
            # past the window unseen.
            failed = e
            time.sleep(0.5)
            continue
        node = next((n for n in re.findall(r"<node [^>]*>", dump) if label in labels(n)), None)
        if node:
            seen = True
            _, top, _, bottom = bounds(node)
            if top < bottom and top < height * 2 // 3:
                return
        drag(width // 2, height * 3 // 4, -(height // 2), steps=3)
        time.sleep(0.5)
    if not seen:
        raise TimeoutError(f"{label} anywhere on the screen" + (f" ({failed})" if failed else ""))


def open_settings_row(row, shown, what):
    """A row of Settings, reached as a person reaches it: the gear, then the
    row, scrolled to and tapped until [shown] is on screen."""
    sh("input keyevent KEYCODE_WAKEUP")
    sh("wm dismiss-keyguard")
    sh(f"am force-stop {PKG}")
    sh(f"am start -n {PKG}/.MainActivity")
    tap_until("Settings", "Back", 30, "the Settings gear")
    scroll_to(row)
    return tap_until(row, shown, 15, what)


def open_trash():
    """Recently deleted, from its row in Settings."""
    return open_settings_row("Recently deleted", "Restore all", "Recently deleted, with Restore all")


def trash_place(name, move=False, purge=False):
    """Where the recording [name] is - (in the list, in Recently deleted) - as
    the debug build's diag 'trash' finds it: after moving it to Recently
    deleted as the list's delete does, or after the daily pass, if asked."""
    said = diag("trash", "--es", "name", name, *(("--ez", "move", "true") if move else ()),
                *(("--ez", "purge", "true") if purge else ()))
    m = re.search(r"listed=(\w+) trashed=(\w+)", said)
    assert m, said
    return (m.group(1) == "true", m.group(2) == "true"), said


def files_named(name, folder):
    return [f for f in sh(f"ls -a {folder}/").split() if name in f]


def newer_recordings(name):
    """How many recordings are newer than [name], by the time their names
    begin with: the rows above its row in the list."""
    names = re.findall(r"^(\d{8}_\d{6})_", sh(f"ls -1 {RECORDINGS}/"), re.M)
    return sum(1 for n in names if n > name[:15])


def after_call_ids():
    """The after-call notifications up, by id: the everyday one (AfterCall's
    33) and, since 1.14, a silent recording's warning on its own (40). They
    carry no tag dumpsys shows (the recording is in their extras)."""
    return set(re.findall(rf"NotificationRecord\(.*pkg={PKG} .*id=(33|40) ", sh("dumpsys notification --noredact")))


def after_call_up():
    """Whether a call's after-call notification is up, either kind: where a
    call must have one notice only, a silent warning beside the early one is
    two (the Honor, 2026-11-19)."""
    return bool(after_call_ids())


def restore_then_delete(name, folder):
    """[name] moved to Recently deleted comes back with Restore all, tapped
    there; moved again, Delete all for good and its question remove it, its
    file in [folder] with it. The file's name while it waited."""
    # This call's own notice up before the ids are read: its callers' calls
    # last 4 s, and one under ten seconds is never called silent, so it is
    # the everyday one (33). Read before it, a silent warning another check
    # left up would be all there was, and "one fewer" below would wait for
    # the wrong one (1.14's review of round 2's fixes; force-stop clears the
    # app's notices between checks today).
    up = wait_for(lambda: ids if "33" in (ids := after_call_ids()) else None, 20, "the call's after-call notification")
    place, said = trash_place(name, move=True)
    assert place == (False, True), f"not moved to the trash: {said}"
    # Its own goes: one fewer, whichever it was - a silent warning another
    # check left up stays at 40 unless this call's took its place.
    wait_for(lambda: len(after_call_ids()) < len(up), 5, "the notification to go with the recording")
    open_trash()
    tap("Restore all")
    wait_for(lambda: trash_place(name)[0] == (True, False), 20, "Restore all to bring it back")
    assert files_named(name, folder) == [name], f"restored, its files are {files_named(name, folder)}"
    place, said = trash_place(name, move=True)
    assert place == (False, True), f"not moved to the trash again: {said}"
    trashed = files_named(name, folder)
    open_trash()
    tap("Delete all for good")
    wait_for(lambda: on_screen("Delete for good"), 10, "the question")
    tap("Delete for good")
    wait_for(lambda: trash_place(name)[0] == (False, False), 20, "Delete all for good to remove it")
    assert not files_named(name, folder), f"deleted for good, its files are {files_named(name, folder)}"
    return trashed[0] if trashed else "?"


def recently_deleted():
    """A recording moved to Recently deleted (the debug build's diag 'trash',
    as the list's delete moves it) comes back with Restore all, tapped there;
    moved again, Delete all for good and its question remove it - from
    MediaStore's trash, which Robolectric cannot run, and its file with it."""
    sh("logcat -c")
    dial(STRANGER_OUT, ring_s=2, talk_s=4)
    _, _, name = saved()
    try:
        trashed = restore_then_delete(name, RECORDINGS)
    finally:
        sh(f"am force-stop {PKG}")
    return f"restored by Restore all; deleted for good, {trashed} gone"


def focused_window():
    """The window with the focus, by its title - NotificationShade while the
    shade is down - as `dumpsys window` names it; None where it is not read."""
    m = re.search(r"mCurrentFocus=Window\{\S+ \S+ ([^}\s]+)", sh("dumpsys window"))
    return m.group(1) if m else None


def aftercall_delete_undo():
    """Delete on a call's after-call notice, tapped in the shade as a person
    taps it (1.19, #165, #212): one tap moves the recording to Recently
    deleted - MediaStore's trash, which Robolectric cannot run - and the
    notice, in the everyday one's place (33), turns into Moved to Recently
    deleted with Undo; Undo, tapped there, brings the recording back and the
    call's notice with it. Delete needs the unlock: the AVD's swipe lock is
    dismissed first, so none is asked. SystemUI closes the shade after such a
    button, locked or not (StatusBarRemoteInputCallback, AOSP main, read
    2026-12-17), and not after Undo, which needs none: the result says what
    the shade did after each, as read - a reading, not proof of that path,
    as a shade left empty by the notice's going may close too (inferred).
    Each tap is made again until its log line comes, as Call back's is, 5 s
    after one that landed: a tap sent while the shade still moves can miss.
    The diag that reads where the recording is clears the log (diag), so
    each wait is for a line after the last read, never a count."""
    sh("logcat -c")
    dial(STRANGER_OUT, ring_s=2, talk_s=4)
    _, _, name = saved()

    def moved():
        return re.search(r"aftercall: \S+ moved to Recently deleted \(1\), Undo posted", log())

    def undone():
        return re.search(r"aftercall: undo \S+ -> Deleted", log())

    def tapped(done, shows, label):
        """Until [done], [label] tapped on the notice whose text [shows]
        accepts; after a tap that landed, 5 s for [done] before another, as
        Call back's press waits: a tap again while the broadcast still runs
        would land on what took the notice's place - after Undo, Play there
        (round 2's review). The shade is pulled down only to look for the
        notice: after a tap, only where its line took over 5 s - the
        shade's reading is then the check's own, and it is reported, not
        asserted."""
        def press():
            if done():
                return True
            if not shade_button(shows, label):
                return False
            try:
                return wait_for(done, 5, "", step=0.25)
            except TimeoutError:
                return False
        return press

    def shade_after():
        """The focused window once the shade has had 3 s to close: None
        where unread."""
        try:
            return wait_for(lambda: (w := focused_window()) != "NotificationShade" and w, 3, "", step=0.25)
        except TimeoutError:
            return focused_window()

    try:
        # This call's own post: the log was cleared before it, so a notice
        # another check left at 33 is not taken for it.
        wait_log(r"aftercall: posted for", 20, "the call's after-call notification")
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh("input keyevent KEYCODE_HOME")
        sh("cmd statusbar expand-notifications")
        try:
            wait_for(tapped(moved, lambda text: text.startswith("Recorded, "), "Delete"), 60, "", step=1)
        except TimeoutError:
            raise TimeoutError(f"Delete on the call's notice did not move it; on screen then: {_screen_words()}")
        after_delete = shade_after()
        wait_for(lambda: "33" in after_call_ids() and "Moved to Recently deleted" in sh("dumpsys notification --noredact"),
                 5, "Moved to Recently deleted in the everyday notice's place")
        place, said = trash_place(name)
        assert place == (False, True), f"not in Recently deleted after Delete: {said}"
        sh("cmd statusbar expand-notifications")
        try:
            wait_for(tapped(undone, lambda text: text.startswith("Moved to Recently deleted"), "Undo"), 60, "", step=1)
        except TimeoutError:
            raise TimeoutError(f"Undo on the Moved notice did not bring it back; on screen then: {_screen_words()}")
        after_undo = shade_after()
        wait_log(r"aftercall: posted for", 10, "the call's notice posted again after Undo")
        def back(notes):
            return "Recorded, " in notes and "Moved to Recently deleted" not in notes
        wait_for(lambda: "33" in after_call_ids() and back(sh("dumpsys notification --noredact")), 5,
                 "the call's notice, Recorded, back in Moved's place")
        wait_for(lambda: trash_place(name)[0] == (True, False), 20, "the recording back in the list after Undo")
    finally:
        quietly(sh, "cmd statusbar collapse")
        quietly(sh, f"am force-stop {PKG}")

    def shade(window, tapped_):
        return ("unread" if window is None else "left open" if window == "NotificationShade"
                else f"closed ({window} focused)") + f" after {tapped_}"
    return (f"moved by Delete and back by Undo with the call's notice; the shade {shade(after_delete, 'Delete')}, "
            f"{shade(after_undo, 'Undo')}")


PICKED = "JemRecPicked"  # in /sdcard; recently_deleted_folder picks it


# Android's own screens the checks open in JemRec's task for an answer: the
# folder picker and the permission question.
ANDROIDS_SCREENS = re.compile(r"Hist\s+#\d+: ActivityRecord\{[^}]* ([\w.]*(?:documentsui|permissioncontroller))"
                              r"/\S*\.(?:PickActivity|GrantPermissionsActivity)\b")


def leave_androids_screens():
    """Android's folder picker and permission question, left open by a
    failure, closed. Each sits in JemRec's task above JemRec's screen, and
    a force-stop takes only the stopped app's activities and those under
    them in a task (RootWindowContainer.FinishDisabledPackageActivitiesHelper,
    AOSP 12 to 17): the picker outlived JemRec's force-stop and sat over the
    next screens (the 12 AVD, 2026-10-26); left by one_window's failure, a
    later check's start brought it to the front (the 12 AVD, 2026-12-04).
    The question, by the same rule, inferred: not produced. Their apps
    stopped, as newest_version stops the browser, wherever they are:
    focused, under another window - a second main screen of JemRec's, the
    fault one_window looks for - or behind home; Back while the picker had
    the focus, until 1.14, missed the last two. By the same rule the stop
    takes JemRec's screen under them too."""
    for package in sorted(set(ANDROIDS_SCREENS.findall(sh("dumpsys activity activities")))):
        sh(f"am force-stop {package}")


def on_screen_any_case(label):
    """[on_screen] in any case. Android's folder picker wrote its buttons in
    capitals on the 12 and 17 AVDs and the Honor ("USE THIS FOLDER",
    2026-10-26); a picker that does not still matches."""
    return f'"{label.upper()}"' in ui().upper()


def press(label):
    """Tap the first node showing [label], in any case - or, where
    uiautomator gives it no size, move the keyboard's focus to it and press
    Enter: the Android 12 AVD draws the folder picker's button bar below
    what it reports as the window's bottom, so the button's bounds are
    [0,0][0,0] and a tap cannot be aimed (2026-10-26)."""
    def node():
        return next((n for n in re.findall(r"<node [^>]*>", ui())
                     if label.upper() in (t.upper() for t in labels(n))), None)
    found = node()
    if found is None:
        return False
    x1, y1, x2, y2 = bounds(found)
    if y1 < y2:
        sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
        return True
    for _ in range(12):
        if 'focused="true"' in (node() or ""):
            sh("input keyevent KEYCODE_ENTER")
            return True
        sh("input keyevent KEYCODE_TAB")
        time.sleep(0.4)
    return False


def settings_written(what):
    """The app's settings file written for good: its old copy
    (jemrec.xml.bak) gone and the file the same a second apart.

    Android moves the old file aside, writes the new one, and deletes the old
    last; a process killed in that gap gets the old one back
    (SharedPreferencesImpl). Choosing a folder writes it twice - the folder,
    then the flag "said" taken back - and folder_lost force-stopped the app
    some 60 ms after the new file could be read: the folder, or the flag's
    taking back, was lost, so nothing was said of it - in 18 of 27 tries on
    the 13 and 16 AVDs, with the app from before 1.7's change too
    (2026-11-23); waiting for the .bak alone left 2 of 12."""
    def snap():
        if ".bak" in su(f"ls {APP_DIR}/shared_prefs/"):
            return None
        return su(f"md5sum {APP_DIR}/{PREFS}")

    def quiet():
        one = snap()
        time.sleep(1)
        return one and one == snap()

    wait_for(quiet, 20, what, step=0.2)


def pick_folder(name):
    """Settings' Saving to, Change, and /sdcard/[name] chosen in Android's own
    folder picker, as a person chooses it: from the phone's storage, which the
    picker may open somewhere else, then Use this folder and Allow."""
    open_settings_row("Saving to", "Change", "the folder question")
    tap_until("Change", lambda: on_screen_any_case("Use this folder"), 15, "Android's folder picker")
    if not on_screen(name):
        model = sh("getprop ro.product.model").strip()
        tap("Show roots")
        wait_for(lambda: tap(model), 10, f"{model} in the picker's list of places")
    scroll_to(name)
    tap_until(name, f"Files in {name}", 15, f"{name} in the picker")
    wait_for(lambda: press("Use this folder"), 10, "Use this folder")
    wait_for(lambda: on_screen_any_case("Allow"), 10, "the picker's question")
    press("Allow")
    wait_for(lambda: f"tree/primary%3A{name}<" in app_file(PREFS), 15,
             f"{name} kept as the folder to save to")
    settings_written(f"{name} kept as the folder to save to")


def recently_deleted_folder():
    """In a folder picked in Settings, through Android's own picker: a
    deleted recording is renamed .trashed-<expiry>-<name> where it is, and
    Android 17 reports that file under its old name (issue #51); Restore all
    brings it back and Delete all for good removes it, as in
    Recordings/JemRec; and another, its 30 days up as its name says, is
    removed by the daily pass. Then a name already taken, in
    Recordings/JemRec and in the folder: Android's provider makes another,
    and the save says which. And the same name in both, trashed: Recently
    deleted shows a row for each, Restore all brings back each, Delete all
    for good leaves neither - Android's own trash in Recordings/JemRec, with
    what recently_deleted asserts, so a run with this check leaves that one
    out (COVERED_BY). One check since 2026-11-30, name_taken's with it: one
    folder picked for both."""
    folder = f"/sdcard/{PICKED}"
    old = "20200101_000000_out.ogg"
    # Its time differs each run: what a run cut short left is no name taken.
    stem = time.strftime("20200102_%H%M%S_in")
    taken = f"{stem}.ogg"
    sh(f"rm -rf {folder}; mkdir -p {folder}")
    made = {}
    try:
        pick_folder(PICKED)
        sh("logcat -c")
        dial(STRANGER_OUT, ring_s=2, talk_s=4)
        _, _, name = saved(folder)
        assert name.endswith(".ogg"), f"no recording saved in {folder}: {files_named('', folder)}"
        trashed = restore_then_delete(name, folder)
        assert trashed.startswith(".trashed-"), f"it waited as {trashed}"
        sh(f"echo not-audio > {folder}/{old}")
        place, said = trash_place(old, move=True)
        assert place == (False, True), f"not moved to the trash: {said}"
        [waiting] = files_named(old, folder)
        expired = re.sub(r"^\.trashed-\d+-", ".trashed-1000000000-", waiting)
        sh(f"mv {folder}/{waiting} {folder}/{expired}")
        place, said = trash_place(old, purge=True)
        assert place == (False, False), f"its 30 days up, still somewhere: {said}"
        assert not files_named(old, folder), f"its 30 days up, its files are {files_named(old, folder)}"

        # A name taken, in both places.
        for place, recordings in ((RECORDINGS, True), (folder, False)):
            first = store(taken, recordings)
            assert first == taken, f"in {place}, a free name came back as {first}"
            made[place] = store(taken, recordings)
        there = {place: [f for f in lines_in(place) if stem in f] for place in made}
        assert all(said != taken and said in there[place] for place, said in made.items()), \
            f"said {made}, there: {there}"
        # A second apart: one name in both, at one expiry, reads as one file.
        trash_all = (taken, taken, *made.values())
        for each in trash_all:
            trash_place(f"'{each}'", move=True)
            time.sleep(1.1)
        assert place_of(made[RECORDINGS]) == (False, True) and place_of(made[folder]) == (False, True) \
            and place_of(taken) == (False, True), "not all four in the trash"
        # What says one file seen through two places is one: Android's expiry
        # for the row is the one in the file's name (RecordingLibrary.trashed).
        said = trash_place(f"'{made[RECORDINGS]}'")[1]
        expires = int(re.search(r"expires=(\d+)", said).group(1))
        waiting = [f for f in lines_in(RECORDINGS) if f.endswith(made[RECORDINGS])]
        assert waiting == [f".trashed-{expires // 1000}-{made[RECORDINGS]}"], f"expires {expires}, the file: {waiting}"
        open_trash()
        wait_for(lambda: ui().count('text="Restore"') >= 4, 20, "a row for each copy")
        shown = ui().count('text="Restore"')
        assert sh(f"pidof {PKG}").strip(), "the app stopped showing them"
        tap("Restore all")
        wait_for(lambda: all(taken in lines_in(place) and made[place] in lines_in(place) for place in made), 20,
                 "Restore all to bring back all four")
        for each in trash_all:
            trash_place(f"'{each}'", move=True)
            time.sleep(1.1)
        sh(f"am force-stop {PKG}")
        open_trash()
        tap("Delete all for good")
        wait_for(lambda: on_screen("Delete for good"), 10, "the question")
        tap("Delete for good")
        gone = lambda: not [f for place in (RECORDINGS, folder) for f in lines_in(place) if stem in f]
        wait_for(gone, 20, "Delete all for good to leave none")
    finally:
        quietly(leave_androids_screens)
        # Said, not raised: raised, it would stand in for whatever failed
        # above, and skip the rest. set_up clears it on the next run.
        quietly(set_prefs, recordings_tree_uri=None)
        sh(f"am force-stop {PKG}")
        sh(f"rm -rf {folder}")
    return (f"in {PICKED}: waited as {trashed}, restored, deleted for good; one expired, gone after the daily pass; "
            f"made {made[RECORDINGS]!r}, and the same in {PICKED}; {shown} rows on screen, each restored, none left")


def store(name, recordings=False, data=None):
    """A file written under [name] as a save writes one (the debug build's diag
    'store'), holding [data] (base64) if given: what the place called it."""
    said = diag("store", "--es", "name", f"'{name}'", *(("--ez", "recordings", "true") if recordings else ()),
                *(("--es", "bytes", data) if data else ()))
    m = re.search(r"published as (.+?) *$", said, re.M)
    assert m, said
    return m.group(1)


def lines_in(folder):
    """The files in [folder], one name a line: a name a provider made has a space."""
    return sh(f"ls -a {folder}/").splitlines()


def place_of(name):
    return trash_place(f"'{name}'")[0]


# What each look's header shows uiautomator, with the recorder ready. Deck's
# and Multitrack's headers are one sentence to a screen reader (headerSpeech),
# Memo's its own words; Multitrack's tabs are in capitals.
# What tells the looks apart in a dump of home: not the header, one
# sentence in each (header_says), but the list's day heading - "Today" in
# Memo, "TODAY" in Deck and Multitrack - and Multitrack's tabs, "CALLS"
# (the 16 AVD, 2026-11-21). Deck is a heading neither Memo's nor
# Multitrack's: its "TODAY" is "Today" put in capitals as it is drawn, no
# word the app writes for ScreenWordsTest to hold.
LOOK_SIGNS = {
    "DECK": lambda x: header_says("Ready to record", x) and 'content-desc="Today, ' in x
    and 'text="Today"' not in x and 'text="CALLS"' not in x,
    "MULTITRACK": lambda x: 'text="CALLS"' in x,
    "MEMO": lambda x: header_says("Ready to record", x) and 'text="Today"' in x,
}


def looks():
    """Each look picked and the app started again: it opens in it - four
    fonts and a light or dark of its own, on this Android. A recording of
    today's first, by the emulator's clock, so the list has the heading the
    looks are told apart by (LOOK_SIGNS)."""
    today = sh("date +%Y%m%d_%H%M%S").strip() + "_in.ogg"
    store(today, recordings=True)
    try:
        for look, sign in LOOK_SIGNS.items():
            set_prefs(look=look, light_dark="DARK" if look == "DECK" else "PHONE")
            sh(f"am force-stop {PKG}")
            sh(f"am start -n {PKG}/.MainActivity")
            wait_for(lambda: sign(ui()), 30, f"the app to open in {look}")
            assert sh(f"pidof {PKG}").strip(), f"the app stopped in {look}"
    finally:
        quietly(set_prefs, look="MEMO", light_dark="PHONE")
        sh(f"am force-stop {PKG}")
        # For good, as opus_valid's: not left for a later check's list.
        quietly(sh, "content delete --uri content://media/external/audio/media "
                    f"--where \"_display_name='{today}'\"")
    return "it opened in Deck (dark), Multitrack and Memo"


def head(name):
    """The first bytes of a saved recording: its header pages, tags and all."""
    return adb("exec-out", f"head -c 2048 '{RECORDINGS}/{name}'", text=False)


def media_row(name):
    """What Android's media index has of a recording: (date_modified, duration)."""
    out = sh(f"content query --uri content://media/external/audio/media --projection date_modified:duration "
             f"--where \"_display_name='{name}'\"")
    m = re.search(r"date_modified=(\d+), duration=(\d+)", out)
    return (int(m.group(1)), int(m.group(2))) if m else None


def marks(key):
    xml = app_file(PREFS)
    m = re.search(rf'<set name="{key}">(.*?)</set>', xml, re.S)
    return set(re.findall(r"<string>(.*?)</string>", m.group(1), re.S)) if m else set()


def details_sheet():
    """The player's Details as it is on screen: its lines, each by what stands
    over it, and under "" those above them; None while it is not up, or its
    file not yet read."""
    texts = [" ".join(html.unescape(t).split()) for t in re.findall(r' text="([^"]+)"', ui())]
    names = ("Length", "Size", "Sound", "File", "Folder")
    if any(n not in texts for n in names) or "\u2026" in texts:
        return None
    return {n: texts[texts.index(n) + 1] for n in names} | {"": " | ".join(texts[:texts.index("Length")])}


def recording_details():
    """The player's Details: the length held against Android's media index,
    the rest against the file itself - its name and folder, its size, and what
    its own first page says of its sound (OpusHead). From the Recordings tab,
    then from the Calls tab, where the same player is that call's. Then the file spoilt under the open
    player - its first four bytes, which make it Ogg - and Details asked
    again: the sound could not be read, and the rest stands. Put back after,
    for the checks that play it (played_recording). On the phone the app reads
    the file through MediaStore; Robolectric's tests have a stand-in there
    (DetailsTest)."""
    seconds, name = played_recording()
    path = f"{RECORDINGS}/{name}"
    size = int(sh(f"stat -c %s '{path}'").strip())
    millis = wait_for(lambda: media_row(name), 10, "the recording in Android's media index")[1]
    first = head(name)
    at = first.index(b"OpusHead")
    channels, rate = first[at + 9], int.from_bytes(first[at + 12:at + 16], "little")
    kbps = math.floor(size * 8 / millis + 0.5)

    def calls_open():
        """The Calls tab the one selected, and a player on it."""
        x = ui()
        nodes = re.findall(r"<node [^>]*>", x)
        word = next((bounds(n) for n in nodes if "Calls" in labels(n)), None)
        return word is not None and on_screen("Details", x) and any(
            a <= word[0] and b <= word[1] and c >= word[2] and d >= word[3]
            for a, b, c, d in (bounds(n) for n in nodes if 'selected="true"' in n))

    def closed():
        sh("input keyevent KEYCODE_BACK")
        wait_for(lambda: on_screen("Details"), 10, "the player again as Back closes the sheet")

    must = {
        "Length": f"{millis // 60000}:{millis // 1000 % 60:02d}",
        "Size": f"{size / 1048576:.1f} MB" if size >= 1048576 else f"{size // 1024} KB",
        "Sound": f"Opus, {'stereo' if channels == 2 else 'mono'}, {rate // 1000} kHz, about {kbps} kbps on average",
        "File": name,
        "Folder": RECORDINGS.removeprefix("/sdcard/"),
    }
    mode = "conv=notrunc bs=1 count=4 2>/dev/null"
    try:
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh(f"am force-stop {PKG}")
        sh(f"am start -W -n {PKG}/.MainActivity")
        wait_for(lambda: play_row(STRANGER_OUT, name, seconds), 30, "the recording to play from its row")
        said = tap_until("Details", details_sheet, 20, "the details, from Recordings")
        above = said.pop("")
        assert said == must, f"Details says {said}, the file {must}"
        # The number is the title, as nobody is saved under it.
        assert STRANGER_OUT in digits(above) and "Phone call" in above and "Outgoing" in above and \
            f"{name[:4]}, {name[9:11]}:{name[11:13]}" in above, f"above them it says {above}"
        closed()
        tap_until("Calls", calls_open, 20, "the Calls tab, the player open on it")
        said = tap_until("Details", details_sheet, 20, "the details, from Calls")
        above = said.pop("")
        assert said == must, f"from the Calls tab it says {said}, the file {must}"
        assert STRANGER_OUT in digits(above) and "Outgoing" in above, f"from the Calls tab, above them: {above}"
        closed()
        # Nobody's to play until it is whole again.
        PLAYED.pop("call", None)
        sh(f"dd if=/dev/zero of='{path}' {mode}")
        assert not head(name).startswith(b"OggS"), "the file was not spoilt"
        spoilt = tap_until("Details", details_sheet, 20, "the details of a file that cannot be read")
        spoilt.pop("")
        assert spoilt == must | {"Sound": "Could not be read"}, f"with the file spoilt it says {spoilt}"
        closed()
    finally:
        quietly(sh, f"printf OggS | dd of='{path}' {mode}")
        sh(f"am force-stop {PKG}")
    assert head(name) == first, "the recording was not put back as it was"
    wait_for(lambda: (media_row(name) or (0, 0))[1] == millis, 20, "Android's media index with the recording's length again")
    PLAYED["call"] = (seconds, name)
    return f"{must['Sound']}, {must['Size']}, from both tabs; the file spoilt: could not be read"


# One person's number in the call log two ways, and someone else's that ends
# in the same seven digits: by those the two were one (tried 2026-12-30).
THEIRS = "+14155550136"
THEIRS_AT_HOME = "4155550136"
SOMEONE_ELSES = "+12125550136"


def narrowed_to(dump=None):
    """What the line under the chips says narrows the list, and its counts:
    (words, shown, of); None with no such line on screen."""
    for label in (w for n in re.findall(r"<node [^>]*>", dump if dump is not None else ui()) for w in labels(n)):
        m = re.fullmatch(r"(.+) \u00b7 (\d+) of (\d+)", " ".join(html.unescape(label).split()))
        if m:
            return m.group(1), int(m.group(2)), int(m.group(3))
    return None


def all_calls_with():
    """All calls with one person, from a recording's Details (1.30), over the
    phone's own call log and with Android's own number library: Robolectric
    has a stand-in for the log, and the shrunk build is what R8 could break.
    Three calls put in the log: one from THEIRS, recorded; one to it as it is
    dialled at home, recorded too; one more to it that nobody answered. And
    one from SOMEONE_ELSES, recorded. On the Recordings tab the row in Details leaves
    two, on the Calls tab three, never someone else's; the player it was
    asked from stays, and Back brings everyone back with the app still in
    front. Then the search: THEIRS typed with spaces and no country's code
    finds the same two."""
    now = device_ms() // 60_000 * 60_000
    seconds = 40
    # Ten minutes apart: a recording is its call's from 30 s before it to 3
    # minutes into it (CallMatch).
    calls = [(THEIRS, 1, 1), (THEIRS_AT_HOME, 2, 11), (THEIRS_AT_HOME, 2, 21), (SOMEONE_ELSES, 1, 31)]
    names = {}

    def rows(dump):
        """The numbers of the rows on screen, but not of the narrowing line."""
        said = [digits(w) for n in re.findall(r"<node [^>]*>", dump) for w in labels(n) if " of " not in w and "with" not in w]
        return {"theirs" if d.endswith(THEIRS_AT_HOME) else "someone else's" for d in said
                if d.endswith(THEIRS_AT_HOME) or d.endswith(digits(SOMEONE_ELSES)[1:])}

    def only_theirs(count):
        dump = ui()
        line = narrowed_to(dump)
        # The player, open on the row it was asked from, stays on screen.
        return line if line and line[1] == count and rows(dump) == {"theirs"} and on_screen("Details", dump) else None

    def asked(count, where):
        """The row in Details, tapped, and the list it leaves."""
        above = tap_until("Details", details_sheet, 20, f"the details, from {where}")[""]
        row = re.search(r"All calls with ([^|]+)", above)
        assert row and digits(row.group(1)).endswith(THEIRS_AT_HOME), f"from {where}, Details has no row for their calls: {above}"
        assert tap_node(lambda n: any(w.startswith("All calls with ") for w in labels(n))), "the row went before the tap"
        line = wait_for(lambda: only_theirs(count), 15, f"{count} calls of theirs on {where}, and no one else's")
        assert digits(line[0]).endswith(THEIRS_AT_HOME) and line[2] > count, f"on {where} the line says {line}"
        return line

    def everyone(where):
        sh("input keyevent KEYCODE_BACK")
        wait_for(lambda: narrowed_to() is None and on_screen("Details"), 10, f"everyone's calls on {where} again after Back")

    try:
        with tempfile.TemporaryDirectory() as here:
            write_sound(here, "call.ogg", 48000, 1, "libopus -b:a 8k", (440,) * round((seconds - 1) / NOTE_S))
            with open(os.path.join(here, "call.ogg"), "rb") as f:
                sound = base64.b64encode(f.read()).decode()
        for i, (number, kind, ago) in enumerate(calls):
            at = now - ago * 60_000
            recorded = i != 2
            sh(f"content insert --uri content://call_log/calls --bind number:s:{number} --bind type:i:{kind} "
               f"--bind date:l:{at} --bind duration:i:{seconds if recorded else 0} --bind new:i:0")
            if recorded:
                stamp = sh(f"date -d @{at // 1000} +%Y%m%d_%H%M%S").strip()
                names[i] = store(f"{stamp}_{'in' if kind == 1 else 'out'}.ogg", recordings=True, data=sound)
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh(f"am force-stop {PKG}")
        sh(f"am start -W -n {PKG}/.MainActivity")
        # By the digits a row has whichever way it is drawn.
        wait_for(lambda: play_row(THEIRS_AT_HOME, names[0], seconds), 30, "their recording to play from its row")
        recordings = asked(2, "Recordings")
        everyone("Recordings")
        tap_until("Calls", lambda: tab_picked("Calls") and on_screen("Details"), 20, "the Calls tab, the player open on it")
        in_log = asked(3, "Calls")
        everyone("Calls")
        tap_until("Recordings", lambda: tab_picked("Recordings"), 20, "the Recordings tab")
        tap_until("Search recordings", lambda: "EditText" in ui(), 15, "the search field")
        sh("input text 415%s555%s0136")
        found = wait_for(lambda: (line := narrowed_to()) and digits(line[0]) == THEIRS_AT_HOME and line, 15, "the number typed with its spaces")
        assert found[1] == 2 and rows(ui()) == {"theirs"}, f"searched, the list says {found}"
    finally:
        sh(f"am force-stop {PKG}")
        for number in {number for number, *_ in calls}:
            quietly(sh, f"content delete --uri content://call_log/calls --where \"number='{number}'\"")
        for name in names.values():
            # For good, as opus_valid's: not left for a later check's list.
            quietly(sh, f"content delete --uri content://media/external/audio/media --where \"_display_name='{name}'\"")
    return (f"{recordings[1]} of {recordings[2]} recordings and {in_log[1]} of {in_log[2]} calls theirs, {in_log[0]}, none of "
            f"{SOMEONE_ELSES}'s; Back brought everyone back; searched as {found[0]}: {found[1]}")


def reinstall():
    """A message, kept from its row, is shown as a kept message again after
    the app is uninstalled and installed again: the marks are in the file
    (RecordingTags), and the app's preferences go with an uninstall."""
    answering()
    _, seconds, name = saved()
    assert b"JEMREC_MESSAGE=1" in head(name), f"{name} was saved without its message tag"
    before = wait_for(lambda: media_row(name), 10, "the message in Android's media index")
    try:
        sh(f"am start -n {PKG}/.MainActivity")
        # The newest row is the message's: its keep button is the first.
        wait_for(lambda: tap("Keep: never auto-delete"), 30, "the message's keep button")
        wait_for(lambda: b"JEMREC_KEEP=1" in head(name), 10, "the keep mark to be written into the file")
    finally:
        sh(f"am force-stop {PKG}")
    after = wait_for(lambda: media_row(name), 10, "the message in Android's media index")
    # The recorder first: a running one, its app gone, turns debugging off.
    sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
    adb("uninstall", PKG, check=True)
    set_up(reinstall.apk)
    assert not marks("message_recordings") and not marks("kept_recordings"), "the reinstall kept the old marks"
    try:
        # As a person does it: the empty list's card, then Android's own
        # question - READ_MEDIA_AUDIO, or READ_EXTERNAL_STORAGE before 13 -
        # whose words are kept for the report.
        sh(f"am force-stop {PKG}")
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: tap("Allow"), 30, "the card asking to show the older recordings")
        question = wait_for(lambda: re.search(
            r'<node [^>]*text="([^"]*)"[^>]*resource-id="com.android.permissioncontroller:id/permission_message"', ui()),
            15, "Android's question").group(1)
        wait_for(lambda: tap_id("com.android.permissioncontroller:id/permission_allow_button"), 10, "Android's Allow")
        wait_for(lambda: name in marks("message_recordings") and name in marks("kept_recordings"), 30,
                 "the list to read the marks back from the file")
        wait_for(lambda: on_screen("Kept - tap to stop keeping") and on_screen("Message"), 15,
                 "the row to show it kept and a message")
    finally:
        quietly(leave_androids_screens)
        sh(f"am force-stop {PKG}")
    _, duration = media_row(name)
    assert abs(duration / 1000 - seconds) < 1, f"Android's index reads {duration} ms of {seconds:.1f} s"
    moved = "" if after[0] == before[0] else f"; the keep write moved its date {after[0] - before[0]} s"
    return f"{name}: a kept message again after the reinstall, {duration} ms in Android's index{moved}; asked \"{question}\""


def cable():
    """The daemon reads the USB port's status once a second and wakes the app
    when a cable goes in or comes out; the app watches the recorder for a few
    seconds and starts it again if it went. An emulator has no port, so
    UsbService's simulated one stands in, and the kill a computer's cable
    brings on an Honor is done by hand."""
    daemon_log = "cat /data/local/tmp/jemrec-capture.out"
    sh("dumpsys usb add-port cable dual")
    sh("dumpsys usb connect-port cable ufp sink device")
    try:
        start_recorder()  # the daemon looks for ports as it starts
        wait_for(lambda: "cable: watching USB port(s) [cable" in sh(daemon_log), 10, "the daemon to watch the port")
        before = daemon_pid()
        sh("dumpsys usb disconnect-port cable")
        wait_log(r"cable: unplugged; watching the recorder", 10, "the app woken by the unplug")
        wait_log(r"cable: the recorder is unaffected", 15, "the app to leave a recorder that lived")
        assert daemon_pid() == before, "the recorder was restarted for nothing"
        sh("logcat -c")
        sh("dumpsys usb connect-port cable ufp sink device")
        wait_log(r"cable: plugged in; watching the recorder", 10, "the app woken by the plug")
        time.sleep(2)
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_log(r"cable: the recorder went", 10, "the app to see the recorder go")
        wait_log(r"switching Wireless debugging off and on", 15, "Wireless debugging switched off and on")
        back = wait_log(r"cable: the recorder is back", 40, "the recorder started again")
        after = wait_for(daemon_pid, 10, "a recorder process")
        assert after != before, "the same recorder process"
        # Nothing held it back: no tick told a freeze (CableWatch.ticking).
        assert "the phone held JemRec back" not in log(), "a restart nothing held back was told as held back"
        return f"left alone when it lived; started again when killed ({back.group(0)})"
    finally:
        sh("dumpsys usb reset")
        start_recorder_after()


def cable_held_back():
    """The phone holding JemRec back mid-restart, as the Honor's power manager
    did (2026-10-25: frozen, not killed, the recorder down 8.5 minutes): the
    recorder killed after an unplug, as a computer's cable does, and JemRec
    stopped (SIGSTOP: its threads stand, as a freezer's do, and the clock
    since boot runs on) for 65 s inside the restart's switch cycle. The tick
    tells it the moment JemRec runs again, and the recorder comes back -
    unless the recorder ran through the stop: it answers then, started before
    the stop (a start sent just before it), and only JemRec starts it, so the
    tick says so instead (1.14's third review of fixes, B n5). Which of the
    two is read from the recorder just before the CONT: its process, and its
    answer, which must agree - the app's look is a ping (1.14's fourth review
    of fixes, B n2). The app's other reading, a recorder started after the
    gap's first two ticks (CableWatch.ranThrough), cannot differ here but
    in one window: a stopped JemRec launches nothing, so one up at the CONT
    was launched before the stop, within a tick of the gap's start (a tick
    held back a second or more before the stop would part them, and fail
    the wait unnamed; 1.14's fifth review of fixes, B n4) - unless the stop
    fell after its launch command reached adbd and before it returned, read
    from the revive log, where either line is the app's (1.14's sixth
    review of fixes, B L1). A stock phone has no
    start-up settings to send the user to (AutoStart), so
    no warning is posted here: the tick's line, which calls it, is what is
    read (1.14's review of round 2's fixes, L3). SIGSTOP does not freeze
    binder as Android's freezer does, where a synchronous call into a frozen
    app ends it (source.android.com, binder freezer): here such a call waits
    for the CONT instead, so JemRec still running after is asked of the
    stop, not of the freezer.

    Nothing Android would deliver to JemRec in those 65 s, which would wait
    for the CONT and could raise an ANR of the check's own making (review of
    round 2's fixes, L5): a job coming due is run first (run_jobs_due); a
    simulated port as a device (ufp) changing sends no USB_STATE, which
    UsbDeviceManager sends at a port change only with a host connected,
    before or after (MSG_UPDATE_PORT_STATE); the USB debugging watch, a
    content trigger on that setting, is left by run_jobs_due and hears
    nothing then - the restart writes the setting only where it reads off,
    or, where Android 17 hides it, writes the value JemRec itself wrote last
    (at the app's open, its kick's revive), and a write that changes neither
    value nor writer notifies no one (AOSP SettingsState.Setting.update,
    "Is something gonna change?"); JemRec sets no alarm of its own, and
    WorkManager's one is ten years out (ForceStopRunnable); and the
    recorder, which wakes the app, is down - or, started just before the
    stop, has nothing to wake it for: its port watch takes its first read as
    the baseline (Checks.cableChange), no call comes, and its shield finds
    USB debugging on (1.14's fourth review of fixes, B n1)."""
    daemon_log = "cat /data/local/tmp/jemrec-capture.out"
    sh("dumpsys usb add-port cable dual")
    sh("dumpsys usb connect-port cable ufp sink device")
    stopped = None
    try:
        start_recorder()
        wait_for(lambda: "cable: watching USB port(s) [cable" in sh(daemon_log), 10, "the daemon to watch the port")
        # From here to the CONT: the unplug's 10 s, the recorder's going 10,
        # the restart's start 15, the stop 65 - and room.
        ran = run_jobs_due(150)
        sh("logcat -c")
        mark = revive_log()
        sh("dumpsys usb disconnect-port cable")
        wait_log(r"cable: unplugged; watching the recorder", 10, "the app woken by the unplug")
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_log(r"cable: the recorder went", 10, "the app to see the recorder go")
        wait_log(r"switching Wireless debugging off and on", 15, "the restart under way")
        stopped = sh(f"pidof {PKG}").strip()
        assert stopped, "no JemRec process to stop"
        su(f"kill -STOP {stopped}")
        time.sleep(65)
        ran_through = bool(daemon_pid())
        answers = recorder_answers()
        assert answers == ran_through, \
            "a recorder process up 65 s that does not answer" if ran_through else "an answer with no recorder process"
        # The app notes its launch once the command has returned
        # (DaemonLauncher). A recorder up with no such note: the stop fell
        # after the command reached adbd and before it returned, which the app
        # reads either way at the thaw - told where the command's return runs
        # before the tick, run through where the tick reads first (1.14's
        # sixth review of fixes, B L1).
        either = ran_through and "start: launch command returned" not in revive_since(mark)
        su(f"kill -CONT {stopped}")
        pid, stopped = stopped, None
        if either:
            told = wait_log(r"cable: (\d+) s went by between two reads of the clock; the (?:recorder answers, so it ran "
                            r"through them|phone held JemRec back)", 15, "the tick to read the stop, inside the launch")
        elif ran_through:
            told = wait_log(r"cable: (\d+) s went by between two reads of the clock; the recorder answers, so it ran "
                            r"through them", 15, "the tick to read the stop, the recorder up")
            assert "held JemRec back" not in log(), "a stop the recorder ran through was told"
        else:
            told = wait_log(r"cable: (\d+) s went by between two reads of the clock; the phone held JemRec back", 15,
                            "the tick to tell the freeze")
        assert int(told.group(1)) >= 60, told.group(0)
        back = wait_log(r"cable: the recorder is back", 90, "the recorder started again")
        if ran_through and not either:
            # Read in the revive log, not logcat: the tick's told note and the
            # update's ("held back, ... in all") both begin so, while the
            # update's warning is logged only on a phone with start-up
            # settings to send the user to, which a stock image has not
            # (warnHeldBack). The update's note follows "back" in the same
            # breath: a beat after it (1.14's sixth review of fixes, B L2).
            wait_for(lambda: "cable: back (attempt" in revive_since(mark), 10, "the restart's end noted")
            time.sleep(1)
            assert "cable: held back" not in revive_since(mark), "a stop the recorder ran through was told by the restart's end"
        assert sh(f"pidof {PKG}").strip() == pid, "JemRec was killed while stopped, not only held"
        jobs = f"; jobs run first: {', '.join(ran)}" if ran else ""
        inside = " (the stop fell inside the launch command's return: either line)" if either else ""
        return f"stopped 65 s mid-restart{inside}: \"{told.group(0)}\", then \"{back.group(0)}\"{jobs}"
    finally:
        if stopped:
            quietly(su, f"kill -CONT {stopped}")
        sh("dumpsys usb reset")
        start_recorder_after()


def revive_log():
    return app_file("files/revive.log")


def revive_since(before):
    """What the app has noted in its revive log since [before] was read. Read
    as what follows it, not by looking for a line: the log outlives a run, and
    an earlier run's lines would pass for this one's. It is appended to, and
    moved to revive.log.1 once past 64 kB (ReviveLog)."""
    now = revive_log()
    if now.startswith(before):
        return now[len(before):]
    older = app_file("files/revive.log.1")
    return (older[len(before):] if older.startswith(before) else older) + now


def usb_debugging():
    """On an Honor, showing Developer options without a cable has the phone's
    own Settings app switch USB debugging off; adbd stops, and the recorder
    with it. Android wakes the app on that change (UsbDebuggingWatch, a
    content trigger on the setting), and the keep-alive turns the switch back
    on and starts the recorder again. Here the shell switches it off instead,
    with the app in the background - which takes this adb connection down with
    adbd until the app has put the switch back.

    If the app never does, nothing over adb can reach the emulator again - the
    Android 12 and 13 AVDs stayed locked out through a restart on 2026-10-26,
    when these checks did not yet grant the app WRITE_SECURE_SETTINGS (see
    set_up). So the emulator's console, which needs no adbd, takes a snapshot
    first, and loads it if the switch is not back in time."""
    start_recorder()
    before = daemon_pid()
    log_before = revive_log()
    # The snapshot before Home, not after: saving one stops the emulator for
    # seconds, and JemRec's window, losing its focus to Home just then, took
    # its focus event late - "Input dispatching timed out ... Waited 5011ms
    # for FocusEvent(hasFocus=false)", its main thread idle in its loop, an
    # "isn't responding" filed on the Android 12 AVD (2026-11-18), which a
    # crash of JemRec now fails the run for.
    if "OK" not in adb("emu", "avd", "snapshot", "save", USB_GUARD, timeout=SLOW_ADB_S):
        raise RuntimeError("no snapshot to come back to; not switching USB debugging off")
    sh("input keyevent KEYCODE_HOME")
    time.sleep(2)
    try:
        try:
            adb("shell", "settings put global adb_enabled 0", timeout=15)
        except subprocess.TimeoutExpired:
            pass  # adbd going away under the command is the point

        def switched_back_on():
            try:
                return adb_ready() and sh("settings get global adb_enabled").strip() == "1"
            except subprocess.TimeoutExpired:
                return False

        try:
            wait_for(switched_back_on, 60, "")
        except TimeoutError:
            back_from_snapshot("the app never switched USB debugging back on")
    finally:
        adb("emu", "avd", "snapshot", "delete", USB_GUARD, timeout=SLOW_ADB_S)
    wait_for(lambda: "usbwatch: USB debugging changed" in revive_since(log_before), 10,
             "the app woken by the change")
    # Sixty: on the Android 16 AVD (2026-10-27) the app's first start after
    # the switch connected while adbd was still coming back and lost the link
    # copying the jar ("Stream closed"); the keep-alive's next try, 20 s
    # later, had the recorder up 44 s after the change.
    after = wait_for(daemon_pid, 60, "a recorder process")
    wait_for(recorder_answers, 30,
             "the recorder answering")
    if after == before:
        return "woken by the change, switch back on; adbd kept the recorder here"
    return "woken by the change, switch back on, recorder started again"


def global_setting(name):
    return sh(f"settings get global {name}").strip()


def su(command):
    """[command] as root through the image's su, which leaves adbd as it is -
    as_root restarts it, and a recorder the app started through a root adbd
    would run as root."""
    return sh(f"su 0 sh -c {shlex.quote(command)}")


def app_file(path):
    """[path] under the app's data directory, read as root: the shrunk build
    these checks install is not debuggable (app/build.gradle.kts says why), so
    run-as refuses it. Empty when there is no such file, as run-as cat was."""
    return su(f"cat {APP_DIR}/{path} 2>/dev/null")


def adbd_stopped():
    """After a restart of the Honor (MagicOS 11), 2026-10-28, adbd was not
    running though USB debugging and Wireless debugging both read on; every
    revive found nothing advertised, and the header asked to allow a Wi-Fi
    Android had allowed long before. A revive that reads adbd stopped
    (init.svc.adbd, AdbdState) now switches Wireless debugging off and on,
    which has Android start adbd, and starts the recorder.

    An emulator's adbd runs from boot, so it is stopped here by hand, as root,
    with Wireless debugging on and the recorder killed - which takes this adb
    connection with it. The revive comes from inside the app once adbd reads
    stopped (the debug build's ReviveLater), a routine one as the keep-alive's
    first after a boot. Guarded by the console's snapshot as usb_debugging is."""
    start_recorder()
    before = daemon_pid()
    wireless_before = global_setting("adb_wifi_enabled")
    try:
        return _adbd_stopped_and_started(before)
    finally:
        if wireless_before != "1":  # 0, or "null" for never set
            sh("settings put global adb_wifi_enabled 0")


def _adbd_stopped_and_started(before):
    sh("settings put global adb_wifi_enabled 1")

    # Asked, where Android has not allowed the AVD's Wi-Fi yet: allowed, as a
    # phone's would be - the Honor's was. Android 12 keeps the switch off
    # while it asks; 13 and later show it on before the question is up.
    def allowed():
        _answer_questions(allow=True)
        return global_setting("adb_wifi_enabled") == "1" and not _questions()

    wait_for(allowed, 20, "Wireless debugging on, on a Wi-Fi allowed")
    for _ in range(6):  # a question that comes after the switch reads on
        time.sleep(0.5)
        _answer_questions(allow=True)
    log_before = revive_log()

    # The guard first: a save that fails leaves the recorder as it was.
    if "OK" not in adb("emu", "avd", "snapshot", "save", USB_GUARD, timeout=SLOW_ADB_S):
        raise RuntimeError("no snapshot to come back to; not stopping adbd")
    try:
        diag("revivelater")
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        try:
            adb("shell", "su 0 setprop ctl.stop adbd", timeout=15)
        except subprocess.TimeoutExpired:
            pass  # adbd going away under the command is the point
        try:
            wait_for(adb_ready, 90, "")
        except TimeoutError:
            back_from_snapshot("adbd never came back")
    finally:
        adb("emu", "avd", "snapshot", "delete", USB_GUARD, timeout=SLOW_ADB_S)
    wait_for(lambda: "recorder up (connect CONNECTED)" in revive_since(log_before), 60, "the recorder started")
    text = revive_since(log_before)
    assert "revive: adbd STOPPED" in text, "the revive never read adbd stopped"
    assert "revive: Wireless debugging CYCLE" in text, "Wireless debugging was not switched off and on"
    after = wait_for(daemon_pid, 30, "a recorder process")
    wait_for(recorder_answers, 30, "the recorder answering")
    assert after != before, "the same recorder: it never went"
    user = sh("ps -A -o USER,ARGS | grep com.jemcik.jemrec.shell.Main | grep -v grep").split()
    assert user and user[0] == "shell", f"the recorder runs as {user[:1]}, not shell"
    return "adbd stopped with Wireless debugging on: read stopped, switched off and on, recorder back as shell"


def hide_developer_options():
    """When JemRec is off, Hide Developer options: off switches Developer
    options off - and Wireless debugging, where the user had it on - and
    leaves USB debugging, so adbd and the recorder, alone; on puts back what
    it switched off. On the Honor (2026-10-26) the recorder lived through that
    off the cable, through Wi-Fi off and on, a locked phone and a real call;
    here, that the switches go and come back and the recorder keeps its
    process. Twice: with Wireless debugging on from the shell - the user's,
    switched off and put back - and with it off, as JemRec leaves it between
    starts since 1.5, which On must not switch on. Then twice with the
    switches kept from the app (the debug hide and the word, as
    debugging_off_hidden), Developer options off and on before the Off: the
    recorder says which, and only what was on comes back (discussion #74:
    they came on with JemRec whatever they were, on every Android 17)."""
    set_prefs(off_mode="HIDE_DEVELOPER_OPTIONS")
    try:
        start_recorder()
        before = daemon_pid()
        said = []
        for users in (True, False):
            sh("settings put global development_settings_enabled 1")  # as on any phone set up
            sh(f"settings put global adb_wifi_enabled {1 if users else 0}")
            wait_for(lambda: global_setting("adb_wifi_enabled") == ("1" if users else "0"), 10, "")
            if users:
                _answer_questions(allow=True)
            diag("switch", "--ez", "on", "false")
            wait_for(lambda: global_setting("development_settings_enabled") == "0", 15, "Developer options off")
            if users:
                wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 15, "Wireless debugging off")
            assert global_setting("adb_enabled") == "1", "USB debugging went off too"
            time.sleep(3)
            assert daemon_pid() == before, "the recorder went with them"
            assert recorder_answers(), "the recorder stopped answering"
            diag("switch", "--ez", "on", "true")
            wait_for(lambda: global_setting("development_settings_enabled") == "1", 15, "Developer options back")
            if users:
                wait_for(lambda: global_setting("adb_wifi_enabled") == "1", 15, "Wireless debugging back")
            else:
                time.sleep(3)
                assert global_setting("adb_wifi_enabled") == "0", "On switched Wireless debugging on for nothing"
            assert daemon_pid() == before, "the recorder was restarted for nothing"
            said.append("Developer options and the user's Wireless debugging off and back on" if users else
                        "with Wireless debugging off, Developer options off and back on, Wireless debugging left off")
        sh("settings put global adb_wifi_enabled 0")
        diag("hidesettings", "--ez", "on", "true")
        set_prefs(setup_dev_options_confirmed=True)
        seen = _concluded()
        assert seen["usb"] == "UNKNOWN", seen
        for was, answer in (("0", "off already"), ("1", "on")):
            sh(f"settings put global development_settings_enabled {was}")
            log_before = revive_log()
            diag("switch", "--ez", "on", "false")
            wait_for(lambda: f"Developer options cannot be read; the recorder says {answer}" in revive_since(log_before),
                     15, f"the recorder asked for Developer options, and saying {answer}")
            wait_for(lambda: global_setting("development_settings_enabled") == "0", 15, "Developer options off")
            diag("switch", "--ez", "on", "true")
            if was == "1":
                wait_for(lambda: global_setting("development_settings_enabled") == "1", 15, "Developer options back")
            else:
                time.sleep(3)
                assert global_setting("development_settings_enabled") == "0", \
                    "On switched on Developer options that were off before the Off"
            assert daemon_pid() == before, "the recorder was restarted for nothing"
        said.append("hidden from the app, Developer options left off stay off and those on come back")
        return "; ".join(said) + f"; the recorder kept (pid {before})"
    finally:
        # On again whatever failed, or every check after this one runs with
        # recording off. A second on puts back nothing and finds the recorder up.
        quietly(diag, "switch", "--ez", "on", "true")
        quietly(diag, "hidesettings", "--ez", "on", "false")
        quietly(set_prefs, off_mode=None, setup_dev_options_confirmed=None)
        quietly(sh, "settings put global adb_wifi_enabled 0")
        quietly(sh, "settings put global development_settings_enabled 1")


def debugging_off():
    """When JemRec is off, Turn all debugging off: off has the recorder switch
    Wireless and USB debugging off and go, and adbd - this adb connection with
    it - goes away. On, here a debug-build delay (TurnOnLater) since the adb
    that would send it is gone, puts all of it back and starts the recorder.
    Guarded as usb_debugging is: a snapshot the console loads if adb never
    comes back."""
    set_prefs(off_mode="ALL_DEBUGGING_OFF")
    start_recorder()
    sh("settings put global development_settings_enabled 1")
    # Off, as JemRec leaves it between starts (1.5): On's revive switches it
    # on to start the recorder, and the recorder off again after.
    sh("settings put global adb_wifi_enabled 0")
    # From here: what came before - a revive of the keep-alive's, say - is
    # not On's (review round 1).
    log_before = revive_log()
    before = daemon_pid()
    adbd_before = sh("pidof adbd").strip()
    if "OK" not in adb("emu", "avd", "snapshot", "save", USB_GUARD, timeout=SLOW_ADB_S):
        raise RuntimeError("no snapshot to come back to; not switching debugging off")
    try:
        diag_cut_off("switch", "--ez", "on", "false", "--ei", "back_after_s", "30")
        # Not "adb gone": on the 13 and 17 AVDs the Mac's adb went on calling
        # the emulator a device while adbd was down (2026-10-26). adbd's new
        # process ID, below, is the proof it stopped.
        time.sleep(5)

        def all_back():
            try:
                return (adb_ready()
                        and global_setting("adb_enabled") == "1"
                        and global_setting("development_settings_enabled") == "1")
            except subprocess.TimeoutExpired:
                return False

        try:
            wait_for(all_back, TURN_ON_LATER_S, "")
        except TimeoutError:
            back_from_snapshot("debugging never came back on")
    finally:
        adb("emu", "avd", "snapshot", "delete", USB_GUARD, timeout=SLOW_ADB_S)
        quietly(set_prefs, off_mode=None)
    after = wait_for(daemon_pid, 60, "a recorder process")
    wait_for(recorder_answers, 30, "the recorder answering")
    log_text = revive_since(log_before)
    assert "debugging off: the recorder says OFF NOW" in log_text, "the recorder was not the one to switch it off"
    assert "debugging off: Wireless debugging, then USB debugging" in sh("cat /data/local/tmp/jemrec-capture.out.1"), \
        "the old recorder never switched them off"
    assert sh("pidof adbd").strip() != adbd_before, "adbd never stopped: USB debugging did not go off"
    assert "debugging back on: USB_DEBUGGING" in log_text, "On did not put USB debugging back"
    assert after != before, "the same recorder: it never went"
    wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 15, "Wireless debugging off again after the start")
    log_text = revive_since(log_before)
    assert "revive: Wireless debugging TURN_ON" in log_text, "On's revive did not switch Wireless debugging on"
    assert "revive: Wireless debugging off - the recorder says SWITCHED_OFF" in log_text, \
        "the recorder did not switch Wireless debugging off after On's start"
    return ("adbd stopped with USB debugging, all of it back on, recorder started again; Wireless debugging "
            "on for the start and off after")


def _concluded():
    """What the app concludes of the switches setup decides by (the diag
    'settings' op): {"usb": ..., "devOptions": ..., "word": ...}."""
    said = diag("settings").split("app concludes:", 1)[1]
    return dict(re.findall(r"\b(usb|devOptions|word)=(\w+)", said))


def developer_options_read():
    """#208: Developer options as setup reads them where a phone keeps them
    from apps - a OnePlus 9R on Android 14 stayed on the Developer options
    card while its user says they were on, cause not known. The debug hide
    (hidesettings) has JemRec read USB debugging and Developer options as 0,
    as such a phone does. Without the user's word, Developer options read
    off before Android 17 and cannot be told from 17; with it ("They are on
    already", on any Android version) they are on, and USB debugging cannot
    be told. With the hide off the readings are exact again (that the word
    stops counting once Developer options read anything but 0 is
    GlobalSettingsReadTest's: here both read 1, on either way), and 2, which
    Settings never writes, is on as Settings reads it (`!= 0`). Wireless
    debugging off for it, which would count them on by itself."""
    api = int(sh("getprop ro.build.version.sdk").strip())
    wireless_before = global_setting("adb_wifi_enabled")
    try:
        sh("settings put global adb_wifi_enabled 0")
        diag("hidesettings", "--ez", "on", "true")
        set_prefs(setup_dev_options_confirmed=None)
        hidden = "UNKNOWN" if api >= 37 else "OFF"
        seen = _concluded()
        assert seen == {"usb": hidden, "devOptions": hidden, "word": "false"}, seen
        set_prefs(setup_dev_options_confirmed=True)
        seen = _concluded()
        assert seen == {"usb": "UNKNOWN", "devOptions": "ON", "word": "true"}, seen
        # The phone tells the truth after all: the word stops counting.
        diag("hidesettings", "--ez", "on", "false")
        seen = _concluded()
        assert seen == {"usb": "ON", "devOptions": "ON", "word": "true"}, seen
        set_prefs(setup_dev_options_confirmed=None)
        sh("settings put global development_settings_enabled 2")
        seen = _concluded()
        assert seen["devOptions"] == "ON", seen
    finally:
        quietly(diag, "hidesettings", "--ez", "on", "false")
        quietly(set_prefs, setup_dev_options_confirmed=None)
        quietly(sh, "settings put global development_settings_enabled 1")
        if wireless_before == "1":
            quietly(sh, "settings put global adb_wifi_enabled 1")
    return (f"hidden: Developer options {hidden} with no word, on with it and USB debugging UNKNOWN; "
            "exact again with the hide off; a 2 read on")


def debugging_off_hidden():
    """debugging_off on a phone that keeps USB debugging and Developer
    options from apps (#208's plan): the debug hide on and the word given,
    so the app reads both UNKNOWN on every Android version - the paths made
    for Android 17's Pixels, which no AVD takes otherwise with the switches
    on, as their images tell the truth. Off then waits for the recorder to
    go, as it cannot read whether its writes landed, and writes them itself;
    On puts all of it back."""
    try:
        diag("hidesettings", "--ez", "on", "true")
        set_prefs(setup_dev_options_confirmed=True)
        seen = _concluded()
        assert seen["usb"] == "UNKNOWN", seen
        said = debugging_off()
    finally:
        quietly(diag, "hidesettings", "--ez", "on", "false")
        quietly(set_prefs, setup_dev_options_confirmed=None)
    return said + "; with both hidden from the app and the user's word given"


# The user, while adbd is down (off_after_call): there is no adb then, so
# this runs on the emulator as root, moved first out of adbd's process group
# - init kills the whole group when adbd stops, and the recorder goes that
# way - at the root of either hierarchy Android keeps it in (cgroup v2, and
# v1's /acct before it). It waits up to 300 s for USB debugging to go off,
# then $1 s later switches it on as Settings does (a write of adb_enabled 1),
# saying whether JemRec's note of an off still to finish was there then,
# and reads the switch every second for $2 s. Then on again if it is off, so
# adb comes back whatever JemRec did. Each line starts with the uptime. Made
# from tmp/adbd-hidden-usb's reproduction (2026-12-16), whose stand-in lived
# through adbd's stop on the 17 AVD.
USER_ON = r"""OUT=/data/local/tmp/jemrec_user_on.txt
PREFS=/data/data/com.jemcik.jemrec/shared_prefs/jemrec.xml
now() { cut -d' ' -f1 /proc/uptime; }
secs() { cut -d. -f1 /proc/uptime; }
: > $OUT
echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null
echo $$ > /acct/cgroup.procs 2>/dev/null
echo "$(now) groups $(tr '\n' ' ' < /proc/$$/cgroup)" >> $OUT
end=$(( $(secs) + 300 ))
until [ "$(settings get global adb_enabled)" = 0 ]; do
  if [ $(secs) -ge $end ]; then echo "$(now) never off" >> $OUT; break; fi
  sleep 0.2
done
echo "$(now) off" >> $OUT
sleep $1
settings put global adb_enabled 1
echo "$(now) on, note $(grep -c 'name="debug_off_pending" value="true"' $PREFS)" >> $OUT
end=$(( $(secs) + $2 ))
while [ $(secs) -lt $end ]; do
  echo "$(now) usb=$(settings get global adb_enabled)" >> $OUT
  sleep 1
done
if [ "$(settings get global adb_enabled)" != 1 ]; then
  settings put global adb_enabled 1
  echo "$(now) on again" >> $OUT
fi
echo "$(now) end" >> $OUT
"""
USER_ON_PATH = "/data/local/tmp/jemrec_user_on.sh"
USER_ON_OUT = "/data/local/tmp/jemrec_user_on.txt"


def _user_on(after_s, watch_s):
    """USER_ON started, detached, before the off it waits for - and seen
    out of every process group init kills: one left in adbd's (uid_N/pid_N,
    as on the 17 AVD before the move: 0::/system/uid_0/pid_512) would die
    with adbd, and the check would wait out its time for an adb that never
    comes back."""
    with tempfile.NamedTemporaryFile("w", suffix=".sh", delete=False) as f:
        f.write(USER_ON)
    adb("push", f.name, USER_ON_PATH, check=True, timeout=SLOW_ADB_S)
    su(f"rm -f {USER_ON_OUT}")
    sh(f"su 0 setsid sh {USER_ON_PATH} {after_s} {watch_s} </dev/null >/dev/null 2>&1 &")
    groups = wait_for(lambda: next((line for line in su(f"cat {USER_ON_OUT} 2>/dev/null").splitlines()
                                    if " groups " in line), None), 10, "the user's stand-in")
    assert "uid_" not in groups, f"the user's stand-in is still in a process group adbd's stop ends: {groups}"


@contextlib.contextmanager
def _usb_guarded(what):
    """USB_GUARD saved for a part of off_after_call that takes adb away, and
    deleted after. A part that fails with adb gone - not only one whose wait
    for adb ran out - puts the emulator back from it: a failure between the
    off and the stand-in's start left adb off and the snapshot deleted
    (review round 1 of 1.18.4)."""
    if "OK" not in adb("emu", "avd", "snapshot", "save", USB_GUARD, timeout=SLOW_ADB_S):
        raise RuntimeError("no snapshot to come back to; not switching debugging off")
    try:
        yield
    except BaseException as e:
        if not adb_answers():
            back_from_snapshot(f"{what}: adb gone ({type(e).__name__}: {e})")
        raise
    finally:
        adb("emu", "avd", "snapshot", "delete", USB_GUARD, timeout=SLOW_ADB_S)


def _off_during_call(what, log_before):
    """The stranger's call answered, and JemRec turned off with all
    debugging during it: the recorder says OFF AFTER CALL and waits. The
    call is seen up first: after the 16 and 17 images' radio race (FAULTS)
    Android may hold it ended, and the recorder, with no call to wait out,
    would go at once, adb with it, before any stand-in is there."""
    rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_more(r"callwatch: ringing", rings, 15, f"{STRANGER_IN} to ring")
    time.sleep(2)
    answer_ring(f"the {what} call")
    wait_more(r"off-hook \(", answers, 15, f"the {what} call to be answered")
    time.sleep(4)
    if "mCallState=2" not in sh("dumpsys telephony.registry | grep -m1 mCallState="):
        raise RuntimeError(f"the {what} call ended by itself before the off")
    diag("switch", "--ez", "on", "false")
    wait_for(lambda: "the recorder says" in revive_since(log_before), 20, "the recorder's answer to the off")
    said = revive_since(log_before)
    assert "debugging off: the recorder says OFF AFTER CALL" in said, said


def _user_on_done():
    """USER_ON's lines once it has ended and adb is back; [] until then."""
    if not adb_answers(timeout=5):
        return []
    lines = su(f"cat {USER_ON_OUT} 2>/dev/null").splitlines()
    return lines if lines and lines[-1].endswith(" end") else []


def _off_pending():
    """JemRec's note of an off the recorder has still to finish."""
    return 'name="debug_off_pending" value="true"' in su(f"cat {APP_DIR}/shared_prefs/jemrec.xml")


def _users_on_stays(lines, what):
    """From USER_ON's [lines]: the off came, the note was gone by the user's
    on - the first look after the off had seen it done - and USB debugging
    stayed on every second after."""
    said = "\n".join(lines)
    assert any(l.endswith(" off") for l in lines) and "never off" not in said, f"{what}: the off never came\n{said}"
    on = next((l for l in lines if " on, note " in l), None)
    assert on, f"{what}: the user's on never came\n{said}"
    assert on.endswith(" note 0"), f"{what}: the note of the off was still there at the user's on\n{said}"
    after = [l for l in lines[lines.index(on):] if " usb=" in l]
    watched = float(after[-1].split()[0]) - float(on.split()[0]) if after else 0
    assert watched >= 15, f"{what}: USB debugging read for {watched:.1f} s after the user's on\n{said}"
    off = [l for l in after if not l.endswith("usb=1")]
    assert not off, f"{what}: JemRec switched the user's USB debugging off again\n{said}"


def _off_after_call_once(api, hidden):
    """One off during a call (off_after_call), plain or [hidden]."""
    what = "hidden" if hidden else "plain"
    set_prefs(off_mode="ALL_DEBUGGING_OFF")
    sh("settings put global development_settings_enabled 1")
    sh("settings put global adb_wifi_enabled 0")
    if hidden:
        diag("hidesettings", "--ez", "on", "true")
        set_prefs(setup_dev_options_confirmed=True)
    start_recorder()
    before = daemon_pid()
    log_before = revive_log()
    with _usb_guarded(what):
        _off_during_call(what, log_before)
        assert _off_pending(), f"{what}: no note of the off the recorder is to finish"
        assert global_setting("adb_enabled") == "1", f"{what}: USB debugging off during the call"
        _user_on(after_s=20, watch_s=30)
        adb("emu", "gsm", "cancel", STRANGER_IN)
        time.sleep(10)
        lines = wait_for(_user_on_done, 150, f"{what}: adb back after the user's on", step=3)
    _users_on_stays(lines, what)
    log_text = revive_since(log_before)
    assert daemon_pid() != before, f"{what}: the recorder never went"
    # Its own log, not yet moved to .1: no recorder has started since
    # (DaemonLauncher moves it at a start).
    assert "debugging off: Wireless debugging, then USB debugging" in sh("cat /data/local/tmp/jemrec-capture.out"), \
        f"{what}: the recorder never switched them off"
    assert "finished what the recorder left undone" not in log_text, log_text
    assert not _off_pending(), f"{what}: the note of the off is still there"
    # Read unknown - hidden, or a 0 on Android 17 - the first look took the
    # off as done, or found the recorder still up and waited it out (the
    # plan's row 19); read off, the note went with no line.
    unread = hidden or api >= 37
    done_unread = "the off is taken as done" in log_text or "USB debugging cannot be read; the app wrote" in log_text
    assert done_unread == unread, log_text
    return f"{what}: the user's USB debugging stayed on, the note gone" + (" (read unknown)" if unread else "")


def _recorder_lost_in_call(hidden):
    """The recorder killed while it waits out the call - a crash, or on the
    Honor a computer's cable - then the call ended and a look
    (CaptureDaemon.revive, which stands down; a look of the app's own may
    come first, and finish it while the call is still up, as it always
    has). Where USB debugging reads on, the app finishes the off itself,
    and the user's on after that stays. Where it cannot be read ([hidden]),
    the note goes and debugging stays on: 1.18.4's one cost, that off left
    undone (its plan, row 8)."""
    what = "hidden, recorder lost" if hidden else "recorder lost"
    set_prefs(off_mode="ALL_DEBUGGING_OFF")
    sh("settings put global development_settings_enabled 1")
    sh("settings put global adb_wifi_enabled 0")
    if hidden:
        diag("hidesettings", "--ez", "on", "true")
        set_prefs(setup_dev_options_confirmed=True)
    start_recorder()
    log_before = revive_log()
    with _usb_guarded(what):
        _off_during_call(what, log_before)
        if not hidden:
            # Before the kill: once the recorder is gone, a look of the app's
            # may switch debugging off, and adb with it, at any moment.
            _user_on(after_s=10, watch_s=20)
        su(f"kill -9 {daemon_pid()}")
        if hidden:
            wait_for(lambda: not daemon_pid(), 10, "the recorder to be gone")
        adb("emu", "gsm", "cancel", STRANGER_IN)
        if hidden:
            wait_for(phone_idle, 10, "the phone to be idle")
            diag("check", wait=120)
            log_text = revive_since(log_before)
            assert "the off is taken as done" in log_text, log_text
            assert not _off_pending(), f"{what}: the note of the off is still there"
            assert [global_setting("adb_enabled"), global_setting("adb_wifi_enabled")] == ["1", "0"], \
                f"{what}: debugging was switched"
            return f"{what}: the note gone, debugging left on (the one cost)"
        diag_cut_off("check")
        time.sleep(5)
        lines = wait_for(_user_on_done, 120, f"{what}: adb back after the user's on", step=3)
    _users_on_stays(lines, what)
    log_text = revive_since(log_before)
    assert "debugging off: finished what the recorder left undone" in log_text, log_text
    assert not _off_pending(), f"{what}: the note of the off is still there"
    return f"{what}: the app finished the off, and the user's on after it stayed"


def off_after_call():
    """Turn all debugging off during a call (1.18.4, tmp/adbd-hidden-usb/
    PLAN.md): the recorder says OFF AFTER CALL and waits; once the call ends
    it switches Wireless and USB debugging off, and goes with adbd. The
    user then switches USB debugging on themselves (USER_ON, as root, since
    there is no adb): it stays on. Up to 1.18.3, where the app read that 0
    as unknown - Android 17, or a phone that hides the switches - its note
    of the off outlived the off, and on 17 the user's on, read as on, was
    taken for the off left undone and switched off again 3 s later
    (reproduced on the 17 AVD, 2026-12-16). Plain, and with the debug hide
    and the user's word, as debugging_off_hidden. Then the recorder killed
    while it waits: the app finishes the off where USB debugging reads on,
    and leaves it where it cannot be read. A failed part leaves JemRec on,
    the hide off and the call ended; one that failed with adb gone, the
    emulator put back from the snapshot first (_usb_guarded)."""
    api = int(sh("getprop ro.build.version.sdk").strip())
    said = []
    try:
        for hidden in (False, True):
            said.append(_off_after_call_once(api, hidden))
            _back_on_after_off(hidden)
        for hidden in (False, True):
            said.append(_recorder_lost_in_call(hidden))
            _back_on_after_off(hidden)
    except BaseException:
        # The stand-in first, then On - which calls off an off still waiting
        # out a call (OFF CANCELLED) - and only then the call ended: ended
        # first, the recorder would go, and adb with it (review round 1).
        quietly(su, "pkill -f '[j]emrec_user_on'")
        quietly(_back_on_after_off, True)
        quietly(no_call_left)
        raise
    finally:
        quietly(set_prefs, off_mode=None)
    return "; ".join(said)


def _back_on_after_off(hidden):
    """JemRec on again - On puts back what the off took and starts the
    recorder - the hide off and the word taken back, Wireless debugging off
    as JemRec leaves it between starts."""
    if hidden:
        diag("hidesettings", "--ez", "on", "false")
        set_prefs(setup_dev_options_confirmed=None)
    diag("switch", "--ez", "on", "true")
    wait_for(daemon_pid, 90, "the recorder after On")
    wait_for(recorder_answers, 30, "the recorder answering")
    assert [global_setting("adb_enabled"), global_setting("development_settings_enabled")] == ["1", "1"], \
        "On did not put debugging back"
    set_prefs(off_mode=None)


def _quietly(attempt):
    """[attempt]'s answer, or False where it timed out: for a step tried again."""
    try:
        return attempt()
    except TimeoutError:
        return False


def _questions():
    """Android's "Allow wireless debugging on this network?" questions open:
    their activity records, told apart by id - Android 12 lists one as
    "Hist #0: ActivityRecord{id u0 ...WifiDebuggingActivity t390}", 13 as
    "Hist  #0: ActivityRecord{id u0 ...WifiDebuggingActivity} t375}"."""
    return len(set(re.findall(r"ActivityRecord\{(\w+) u0 com\.android\.systemui/\.wifi\.WifiDebuggingActivity",
                              sh("dumpsys activity activities"))))


def _answer_questions(allow):
    """Cancel each of those questions on screen - or tick Always allow on this
    network and Allow."""
    failed = None
    for _ in range(6):
        if not _questions():
            return
        try:
            dump, failed = ui(), None
        except DumpFailed as e:
            # Not read: looked at again, with no Back, which would be Cancel
            # on the question (review round 24).
            failed = e
            time.sleep(1)
            continue
        if not on_screen("Allow wireless debugging on this network?", dump):
            # Behind JemRec's own screen, which the check opened after it:
            # Back closes that, and the question is in front again (the 12
            # AVD, 2026-10-28).
            sh("input keyevent KEYCODE_BACK")
            time.sleep(1)
            continue
        try:
            # A box, ticked only where it is not: a round again after one
            # whose Allow was lost would untick it.
            box = next((n for n in re.findall(r"<node [^>]*>", dump) if "Always allow on this network" in labels(n)), "")
            if allow and 'checked="true"' not in box:
                tap("Always allow on this network")
            tap("Allow" if allow else "Cancel")
        except DumpFailed as e:
            failed = e
            time.sleep(1)
            continue
        failed = None
        time.sleep(2)
    if not _questions():
        return  # gone after the sixth round, as a seventh round's look would find
    raise RuntimeError("Android's Wi-Fi question would not go" + (f" (the last look: {failed})" if failed else ""))


def _refused_wifi_left_alone(port, own):
    """On a Wi-Fi Android has not allowed Wireless debugging on, with the
    switch on and the recorder up: the revive for the port asks once at most,
    and after Cancel no keep-alive asks again or opens the port - Android 12
    keeps the switch off after Cancel, and each one asked again before 0.25
    (the 12 AVD, 2026-10-28). Then the Wi-Fi is allowed, as for a phone.

    Each revive is the debug op "check", answered when it is done: a kick to
    the keep-alive is not taken while it waits out a retry, and a run begun
    before Android made the Wi-Fi active ends at once - each failed a driver
    of this on the 12 AVD, 2026-10-28."""
    _answer_questions(allow=False)
    diag("check", wait=120)  # the first ask here, if set_up's revive had not made it
    _answer_questions(allow=False)
    for _ in range(2):
        diag("check", wait=120)
        time.sleep(2)
        assert not _questions(), "asked again after Cancel"
        assert port() != str(own), "opened the port on a Wi-Fi Android refused"
    sh("settings put global adb_wifi_enabled 1")
    wait_for(_questions, 15, "Android's question, to allow this Wi-Fi")
    _answer_questions(allow=True)
    wait_for(lambda: global_setting("adb_wifi_enabled") == "1", 10, "Wireless debugging allowed")


ADB_KEYS = "/data/misc/adb/adb_temp_keys.xml"


def _adb_keys():
    """Android's list of computers' keys and allowed Wi-Fi networks, as text:
    binary XML ("ABX" first) where persist.sys.binary_xml has it, text
    otherwise. Empty where there is none yet."""
    binary = su(f"head -c 3 {ADB_KEYS} 2>/dev/null").startswith("ABX")
    return su(f"abx2xml {ADB_KEYS} - 2>/dev/null" if binary else f"cat {ADB_KEYS} 2>/dev/null")


def _wifi_allowed():
    """Whether Android lists a Wi-Fi as allowed for Wireless debugging - by
    Always allow on this network (AdbDebuggingManager keeps it as wifiAP)."""
    return "<wifiAP" in _adb_keys()


def allow_wifi():
    """The AVD's Wi-Fi allowed for Wireless debugging - Always allow, as a
    phone's user does at setup - and read back from Android's list; then
    Wireless debugging off, as JemRec leaves it between starts. Since 1.5
    every start switches it on, and on a Wi-Fi not allowed each switch-on
    asks again: on the Android 12 and 13 AVDs, 2026-11-21, nineteen
    questions had stacked up from repeated switch-ons
    (tmp/wd-off-between-starts, 0a). allow_this_wifi and start_without_wifi
    take the allowance back for their own part, and give it again."""
    wait_wifi_connected(what="Wi-Fi connected, to allow it")
    if not _wifi_allowed():
        sh("settings put global adb_wifi_enabled 1")

        def allowed():
            _answer_questions(allow=True)
            return _wifi_allowed()

        wait_for(allowed, 45, "the AVD's Wi-Fi allowed for Wireless debugging")
        for _ in range(4):  # a question that comes after the list says so
            time.sleep(0.5)
            _answer_questions(allow=True)
    sh("settings put global adb_wifi_enabled 0")
    wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 10, "Wireless debugging off")


def _allow_again_after_restart(why):
    """The AVD's Wi-Fi allowed again after a restart of Android's framework.
    Android 12 forgets every allowed Wi-Fi network as its framework starts:
    its own read of its list steps one tag past the root and takes the
    first key or network for it ("Expected keyStore, but got tag=adbKey" in
    the log, tag=null where _forget_wifi_allowed rewrote the file; AOSP
    android12-release AdbDebuggingManager.AdbKeyStore getKeyMap and
    getTrustedNetworks, rewritten in 13) - and writes its list again
    without them once it has added its computers' keys back
    (addUserKeysToKeyStore; read - at a reboot of the 12 AVD the network
    was gone from the file by 4 s after the error, 2026-12-08), so the file
    says so only from that write on. Android's own answer decides, not the file:
    Wireless debugging is switched on, a question, if Android asks, is
    answered as a user would, Always allow, and the list read back; adbd's
    port open with none asked is the network still allowed, as on 13 and
    later. Then Wireless debugging off, as allow_wifi leaves it. Not by version: the cost on the
    others is a switch on and off. On the 12 AVD, 2026-12-08, the three
    checks after framework_restart_message found the Wi-Fi not allowed.
    True once done."""
    wait_wifi_connected(what=f"Wi-Fi connected, to allow it again after {why}")
    sh("settings put global adb_wifi_enabled 1")
    answered = []

    def allowed():
        if _questions():
            _answer_questions(allow=True)
            answered.append(True)
        return not _questions() and (bool(answered) or bool(_tls_ports()))

    wait_for(allowed, 45, f"Wireless debugging allowed again after {why}")
    for _ in range(4):  # a question that comes after the port opened
        time.sleep(0.5)
        _answer_questions(allow=True)
    if answered:
        # Always allow taken: Android lists the network again.
        wait_for(_wifi_allowed, 10, f"the Wi-Fi listed as allowed again after {why}")
    sh("settings put global adb_wifi_enabled 0")
    wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 10, "Wireless debugging off")
    return True


def _allowed_again_or_boot(why):
    """_allow_again_after_restart in a check's `finally`: where it fails,
    the AVD is booted afresh before the next check, as set_up's allow_wifi
    allows the Wi-Fi there."""
    if not quietly(_allow_again_after_restart, why):
        boot_after_check(f"the Wi-Fi's allowance, which Android 12 forgets as its framework starts, "
                         f"not given again after {why}")
        flush_saved()  # it can fail in about 10 s, after a call just saved


def _forget_wifi_allowed():
    """The AVD Wi-Fi's "Always allow on this network" taken back, for a Wi-Fi
    Android has not allowed at every run: allow_this_wifi's, on every Android
    version, and the refusal part of start_without_wifi, on Android 12, where
    the switch shows a refusal. The AVDs used to boot back into a snapshot
    taken before it was allowed; booted cold since 2026-10-28 (the snapshots
    had kept the 17 AVD on JemRec 0.9 for eight days), an allow from one run
    stays. Android keeps
    the allowed networks in adb_temp_keys.xml - beside the computers' keys,
    which stay - and in system_server's memory, which writes them back at any
    change, so system_server is stopped while the line goes. True if there
    was one to take back."""
    keys = ADB_KEYS
    binary = su(f"head -c 3 {keys}").startswith("ABX")
    read_keys = _adb_keys
    if "<wifiAP" not in read_keys():
        return False
    tmp = "/data/local/tmp/jemrec-keys"
    rewrite = (f"abx2xml {keys} {tmp}.xml && grep -v '<wifiAP' {tmp}.xml > {tmp}-2.xml && xml2abx {tmp}-2.xml {keys}"
               if binary else f"grep -v '<wifiAP' {keys} > {tmp}-2.xml && cat {tmp}-2.xml > {keys}")
    # A FATAL in the run's logcat, not JemRec's: on the Android 16 AVD, in
    # both full runs of 2026-11-30, and on the 15 AVD in the last of them
    # (81 ms in), the first system server after the start died 50 to 60 ms
    # in (DeadSystemException, a dead binder reply) as
    # zygote's restart of the native services was under way; init started
    # it again about 5 s later. Any `stop` and `start` here may leave it:
    # this one, and _give_keys_back's.
    kept = f"{tmp}-kept.xml"
    try:
        su(f"stop; cp -p {keys} {kept}; {rewrite}; chown system:shell {keys}; chmod 600 {keys}; restorecon {keys}; "
           f"rm -f {tmp}.xml {tmp}-2.xml; start")
    except BaseException:
        # It may have run with adb's answer lost: the allowance taken or not,
        # the copy made or not - so not given back from a copy that may be
        # missing or an older one. Booted afresh before the emulator is used
        # again, where set_up's allow_wifi allows the Wi-Fi (1.14's review
        # R13, L2).
        boot_after_check("the Wi-Fi's allowance maybe taken back, adb's answer lost")
        raise
    # Taken back from here: a step below that fails gives it back before it
    # throws, as its callers' cleanups begin only once this returns, and the
    # checks after it start from it (set_up's allow_wifi; on the Android 15
    # AVD, 2026-12-04, three failed so). Given back from the file as it was,
    # not by allow_wifi, which needs Android back and Wi-Fi joined
    # (_give_keys_back).
    try:
        _after_restart("system_server's restart")
        assert "<wifiAP" not in read_keys(), "the Wi-Fi is still allowed"
    except BaseException:
        if not quietly(_give_keys_back, kept):
            # Android, its storage or Wi-Fi not back, or the list not: the
            # next check would start on a device it does not expect. Booted
            # afresh before it, where set_up's allow_wifi allows the Wi-Fi
            # again (1.14's review R12, L2).
            boot_after_check("the Wi-Fi's allowance, taken back, not given back with Android as the checks expect it")
        raise
    quietly(su, f"rm -f {kept}")  # left, the next take-back copies over it
    return True


def _after_restart(why):
    """Android as the checks expect it again after the shell's `stop` and
    `start` of the framework (_forget_wifi_allowed, _give_keys_back): its
    services up, shared storage mounted and Wi-Fi joined. One wait for both,
    so a check after either starts on the same device (1.14's review R11,
    M1). A TimeoutError names the step and [why]."""
    time.sleep(5)
    # "Service activity: found", or "...: not found" while it restarts.
    wait_for(lambda: sh("service check activity").strip().endswith(": found") and "package:" in sh("pm path android"),
             180, f"Android back after {why}")
    # Shared storage mounted again too: JemRec proves a session through its
    # external files folder (ShellProof), and stages the recorder's jar
    # there. On the Android 15 AVD (2026-12-04) the volume's first mount
    # after the restart failed - MediaProvider's session not up yet - and
    # allow_this_wifi's connect, made then, could not be proved.
    wait_for(lambda: "up" in sh("test -d /storage/emulated/0/Android && echo up"), 120,
             f"shared storage mounted again after {why}")
    wait_wifi_connected(90, f"Wi-Fi connected after {why}")


def _give_keys_back(kept):
    """Android's list of allowed Wi-Fi networks put back as it was before
    _forget_wifi_allowed took one out, from its copy [kept], the way it was
    taken: system_server stopped, as it writes its own copy back at any
    change - then Android, storage and Wi-Fi waited for (_after_restart)
    and the list read back. True once all of that holds. For any step after
    the take-back that failed - Android not back, shared storage not
    mounted, Wi-Fi not joined again, or the Wi-Fi still listed. Not by
    allow_wifi: it needs Android's own answer and Wi-Fi to ask over, what
    the first and third of those found missing (1.14's review R10, L1) -
    asked here only once both are back, as Android 12 forgets the list as
    it starts, the copy put back with it (_allow_again_after_restart). Its
    screen dumps needed shared storage too, until they moved to
    /data/local/tmp (2026-12-04)."""
    keys = ADB_KEYS
    su(f"stop; cp -p {kept} {keys}; chown system:shell {keys}; chmod 600 {keys}; restorecon {keys}; "
       f"rm -f {kept}; start")
    _after_restart("the allowance was given back")
    # On Android 12 the file alone is not the allowance
    # (_allow_again_after_restart).
    _allow_again_after_restart("the allowance was given back")
    assert "<wifiAP" in _adb_keys(), "the Wi-Fi's allowance not given back"
    return True


def refused_grant():
    """Setup's last step where the phone refuses the grant, as an OPPO,
    OnePlus or realme does until Disable system optimization is on: issue #64
    quoted the refusal, from a Nord CE5 on OxygenOS 16, and #61, a OnePlus
    10R, was told to look for a Xiaomi switch. An emulator grants, so the
    debug build answers with #64's refusal (ShellGrant.actAsRefused); with
    the app's ADB session dropped, the grant is not blamed on a switch; Try
    again, without the fake, grants for real, and the grant is read back from the
    package's own record - the read-back being the part that changed on every
    phone, so the part this runs on each Android. The permission is taken
    away first, as on a phone not yet set up, and live again at the end: a
    grant reaches the app only once it starts again (Setup.isComplete)."""
    permission = "android.permission.WRITE_SECURE_SETTINGS"

    def held():
        # Fixed strings, as the app's own read-back (ShellGrant.readBackCommand).
        return f"{permission}: granted=true" in sh(f"dumpsys package {PKG} | grep -F {permission}")

    sh(f"pm revoke {PKG} {permission}")
    assert not held(), "the permission was not taken away"
    try:
        start_recorder()
        diag("refusegrant", "--ez", "on", "true")
        refused = diag("finish")
        assert "Disable system optimization" in refused and "Xiaomi" not in refused, refused
        assert "setup: grant -> REFUSED" in log(), "the refusal not logged as one"
        assert not held(), "granted while refused"
        diag("refusegrant", "--ez", "on", "false")
        # No session at all: said as that, not blamed on a switch.
        diag("disconnect")
        lost = diag("finish")
        assert "lost its connection" in lost and "Disable system optimization" not in lost, lost
        connect_app()
        # And setup's end notes what Developer options read (1.18.3): on,
        # and the AVD tells the truth, so a word given before it is dropped.
        # On set here: an emulator's adbd runs whatever they read.
        sh("settings put global development_settings_enabled 1")
        set_prefs(setup_dev_options_confirmed=True)
        again = diag("finish")
        assert "finished" in again, again
        assert "setup: grant -> GRANTED" in log(), "the grant not read back as granted"
        assert held(), "Try again finished without the permission granted"
        seen = _concluded()
        assert seen["word"] == "false", f"setup's end kept a word the phone disproves: {seen}"
    finally:
        quietly(set_prefs, setup_dev_options_confirmed=None)
        # Put back whatever happened: without the permission the app cannot
        # switch debugging back on, and start-without-wifi, after this, turns
        # all of it off (an Android 12 AVD stayed locked out that way, see
        # usb_debugging). The fake dies with the process.
        if not held():
            sh(f"pm grant {PKG} {permission}")
        sh(f"am force-stop {PKG}")
        start_recorder_after()
    return ("refused: told Disable system optimization, not set up; no session: told so; "
            "Try again: granted, read back, and a word Developer options disprove dropped")


PAIRING_TIMEOUT = "adb_allowed_connection_time"
PAIRING_RECORD = "/data/local/tmp/jemrec-pairing-timeout"


def pairing_timeout():
    return sh(f"settings get global {PAIRING_TIMEOUT}").strip()


def keep_paired_set(on):
    """Keep JemRec paired set through the app, and what it says became of
    it: (outcome, Android's timeout after)."""
    said = diag("keeppaired", "--ez", "on", "true" if on else "false")
    m = re.search(r"keep paired \w+: (\w+), timeout (-?\d+)", said)
    assert m, said
    return m.group(1), m.group(2)


def keep_paired():
    """Keep JemRec paired, as the switch in Settings sets it (the
    `keeppaired` diag op, KeepPaired.choose): the recorder turns Android's
    pairing timeout off and records what it was in its own file - what it
    puts back when the switch goes off, and when JemRec is uninstalled
    (Custodian, not checked here: it looks every five minutes) - and puts
    it back from that file. A timeout off by the user's own hand stays off.
    That off keeps a pairing was measured on this AVD by hand, 2026-11-15:
    with the timeout at two minutes, JemRec's pairing went a second after it
    had connected, and at 0 it stayed."""
    original = pairing_timeout()
    try:
        # From a timeout on: one left off - a run cut short here - would be
        # taken for the user's own, and nothing recorded.
        if original == "0":
            sh(f"settings delete global {PAIRING_TIMEOUT}")
        before = pairing_timeout()
        assert keep_paired_set(True) == ("DONE", "0"), pairing_timeout()
        recorded = sh(f"cat {PAIRING_RECORD}").strip()
        assert recorded == before, f"recorded {recorded!r}, was {before!r}"
        outcome, _ = keep_paired_set(False)
        assert outcome == "DONE", outcome
        assert pairing_timeout() == before, f"put back as {pairing_timeout()!r}, was {before!r}"
        assert "No such file" in sh(f"ls {PAIRING_RECORD} 2>&1"), "the record outlived the put back"
        # The user's own off: nothing recorded, nothing put back.
        sh(f"settings put global {PAIRING_TIMEOUT} 0")
        assert keep_paired_set(True) == ("DONE", "0")
        assert "No such file" in sh(f"ls {PAIRING_RECORD} 2>&1"), "an off by hand was recorded as JemRec's"
        assert keep_paired_set(False) == ("DONE", "0"), "an off by hand was put back"
    finally:
        sh(f"rm -f {PAIRING_RECORD}")
        sh(f"settings delete global {PAIRING_TIMEOUT}" if original == "null"
           else f"settings put global {PAIRING_TIMEOUT} {original}")
    return f"timeout off and put back to {before}; an off by hand left alone"


PAIRING_CARD = 2  # PairingNotification.NOTIFICATION_ID


def pairing_card():
    """A pairing code that is not six digits, twenty times: the pairing card
    ends on what was wrong, with the field for the next code, and its service
    ends (PairingService). The service is started by root with no code, which
    is what a code of another length comes to there; the script types none.
    No pairing is tried and none is touched. Android shows a foreground
    service's card from a queue, which a notify() does not wait for: until
    1.8.1 "Pairing…" came out of it last and stayed, with no field, 27 of 100
    on the Android 17 AVD and 3 of 100 on 13 beside it, 71 of 150 on 13 under
    load (shrunk 1.8, 2026-11-25). The card is left up between the codes, as a
    user's is, and each one's update waited for."""
    said = "That was not six digits. Try again."
    rounds = 20

    def card():
        record = rf"NotificationRecord\([^\n]*pkg={re.escape(PKG)} [^\n]* id={PAIRING_CARD} tag=null"
        found = re.search(rf"{record}.*?(?=NotificationRecord\(|\Z)", sh("dumpsys notification --noredact"), re.S)
        return found.group(0) if found else ""

    def updated():
        at = re.search(r"mUpdateTimeMs=(\d+)", card())
        return int(at.group(1)) if at else 0

    quietly(diag, "clearnotes")
    try:
        for i in range(1, rounds + 1):
            before = updated()
            su(f"am start-foreground-service -n {PKG}/.ui.PairingService")
            wait_for(lambda: updated() > before, 5, f"the pairing card after code {i}")
            # Long enough for the queue to have shown all it holds.
            time.sleep(1)
            words = re.search(r"android\.text=String \((.*?)\)\n", card())
            assert words and words.group(1) == said, f"code {i}: the card says {words and words.group(1)!r}"
            assert '"Enter code"' in card(), f"code {i}: no field for the next code"
        wait_for(lambda: "PairingService" not in sh(f"dumpsys activity services {PKG}"), 5, "the service to end")
        # By name on newer Androids, a hexadecimal number on 12 and 13.
        flags = re.search(r"flags=(\S+)", card()).group(1)
        still = int(flags, 16) & 0x40 if flags.startswith("0x") else "FOREGROUND_SERVICE" in flags
        assert not still, f"the card is still a foreground service's: {flags}"
    finally:
        quietly(diag, "clearnotes")
    return f"{rounds} codes of no six digits: the card said so each time, with the field"


def listener_grant():
    """Notification access for the app's listener, granted by the recorder
    (Wire.COMMAND_ALLOW_LISTENER), as Settings' Show who called and Hide the
    debugging notification ask for it: taken away first, the app's ADB
    session closed, then the app's grant (the debug op grantlistener, which
    runs Setup.grantNotificationAccess). The recorder's own line says it
    allowed it, the app's own line says it took the recorder's answer, and
    Android's list holds it. The grant used to open an ADB session, which
    needs Wireless debugging, and on the OnePlus, 2026-11-12, LineageOS had
    switched that off by itself: Show who called said "it needs Wi-Fi", on
    Wi-Fi. Android writes its list a moment after a grant or a withdrawal,
    so it is waited for. Then again with the recorder killed first: no
    recorder answers, so the grant starts one, as Tap to start again does,
    and the recorder then up grants it (1.5; until then a session of its
    own granted it, which needs Wireless debugging - off between starts
    now). What it was before is put back."""
    component = f"{PKG}/{PKG}.capture.DebugNotificationCleaner"

    def listed():
        return component in sh("settings get secure enabled_notification_listeners")

    before = listed()
    sh(f"cmd notification disallow_listener {component}")
    try:
        wait_for(lambda: not listed(), 5, "the access taken away")
        start_recorder()
        diag("disconnect")
        said = diag("grantlistener")
        assert "granted" in said and "not granted" not in said, said
        assert "listener: notification access allowed for the app" in log(), "the recorder did not say it allowed it"
        assert "settings: notif listener -> the recorder said ok" in log(), "the app did not take the recorder's answer"
        wait_for(listed, 5, "Android listing it")

        # No recorder: started by the grant, and asked.
        sh(f"cmd notification disallow_listener {component}")
        wait_for(lambda: not listed(), 5, "the access taken away again")
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: daemon_pid() is None, 10, "the recorder gone")
        said = diag("grantlistener", wait=120)
        assert "granted" in said and "not granted" not in said, said
        assert "settings: notif listener -> no recorder answered; started: true" in log(), \
            "the grant did not start the recorder"
        assert "settings: notif listener -> the recorder said ok" in log(), "the started recorder did not grant it"
        wait_for(listed, 5, "Android listing it")
        assert recorder_answers(), "no recorder after the grant"
    finally:
        sh(f"cmd notification {'allow' if before else 'disallow'}_listener {component}")
        start_recorder_after()
    return ("taken away, then allowed by the recorder with no ADB session, and in Android's list; with the "
            "recorder killed, the grant started it, and it allowed it")


# Telegram's other builds (issue #93): Telegram's source builds them as
# these (applicationIdSuffix ".web" in TMessagesProj_AppStandalone, ".beta"
# in TMessagesProj_AppHockeyApp, read 2026-11-14).
TELEGRAM_BUILDS = {"org.telegram.messenger.web": "Telegram (telegram.org)",
                   "org.telegram.messenger.beta": "Telegram Beta"}


def stub_apk(package, into, application=None, permissions=(), dex=None):
    """A tiny app named [package], with no code: all Android needs to list
    it as installed. Built with the SDK's aapt2 and signed with the debug
    key, so no real app is downloaded or installed. With [dex], the code it
    runs, and the manifest's [application] and [permissions] for it."""
    sdk = os.environ.get("ANDROID_HOME", os.path.expanduser("~/Library/Android/sdk"))
    tools = os.path.join(sdk, "build-tools", os.environ.get("BUILD_TOOLS", "36.0.0"))
    platform = os.path.join(sdk, "platforms", "android-36", "android.jar")
    manifest = os.path.join(into, f"{package}.xml")
    application = application or '<application android:label="Stub" android:hasCode="false"/>'
    uses = "".join(f'<uses-permission android:name="android.permission.{p}"/>' for p in permissions)
    with open(manifest, "w") as f:
        f.write('<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
                f'package="{package}" android:versionCode="1" android:versionName="stub">'
                f'{uses}{application}</manifest>')
    unaligned, aligned, signed = (os.path.join(into, f"{package}.{n}.apk") for n in ("u", "a", "s"))
    subprocess.run([os.path.join(tools, "aapt2"), "link", "--manifest", manifest, "-I", platform,
                    "--min-sdk-version", "31", "--target-sdk-version", "36", "-o", unaligned],
                   check=True, capture_output=True, timeout=120)
    if dex:
        with zipfile.ZipFile(unaligned, "a", zipfile.ZIP_DEFLATED) as apk:
            apk.write(dex, "classes.dex")
    for command in (
        [os.path.join(tools, "zipalign"), "-p", "-f", "4", unaligned, aligned],
        [os.path.join(tools, "apksigner"), "sign", "--ks", os.path.expanduser("~/.android/debug.keystore"),
         "--ks-pass", "pass:android", "--key-pass", "pass:android", "--out", signed, aligned],
    ):
        subprocess.run(command, check=True, capture_output=True, timeout=120)
    return signed


STANDIN = "org.telegram.messenger.web"
STANDIN_DIR = os.path.join(PROBE_DIR, "standin")
STANDIN_CALL = "com.jemcik.jemrec.standin.StandInCall"


def standin_apk(into, package=STANDIN):
    """The stand-in messenger (shellserver/probe/standin): an app named as
    Telegram's telegram.org build - or [package] - whose one activity holds a
    call as a messenger's does - compiled here with javac and the SDK's d8."""
    sdk = os.environ.get("ANDROID_HOME", os.path.expanduser("~/Library/Android/sdk"))
    tools = os.path.join(sdk, "build-tools", os.environ.get("BUILD_TOOLS", "36.0.0"))
    platform = os.path.join(sdk, "platforms", "android-36", "android.jar")
    java_home = os.environ.get("JEMREC_JAVA_HOME")
    javac = os.path.join(java_home, "bin", "javac") if java_home else "javac"
    sources = [os.path.join(d, f) for d, _, files in os.walk(STANDIN_DIR) for f in files if f.endswith(".java")]
    classes = os.path.join(into, "standin-classes")
    os.makedirs(classes, exist_ok=True)
    subprocess.run([javac, "-nowarn", "--release", "17", "-encoding", "UTF-8", "-cp", platform, "-d", classes, *sources],
                   check=True, capture_output=True, timeout=120)
    compiled = [os.path.join(d, f) for d, _, files in os.walk(classes) for f in files if f.endswith(".class")]
    subprocess.run([os.path.join(tools, "d8"), "--min-api", "31", "--lib", platform, "--output", into, *compiled],
                   check=True, capture_output=True, timeout=120)
    return stub_apk(
        package, into,
        application='<application android:label="Stand-in call">'
                    f'<activity android:name="{STANDIN_CALL}" android:exported="true"/></application>',
        permissions=("RECORD_AUDIO", "MODIFY_AUDIO_SETTINGS"),
        dex=os.path.join(into, "classes.dex"),
    )


def visible_to_jemrec():
    """The packages Android lets JemRec see because its manifest names them
    (`dumpsys package queries`, "queries via package name")."""
    out = sh("dumpsys package queries")
    block = out.split("queries via package name:", 1)[-1].split("queries via", 1)[0]
    seen, mine = set(), False
    for line in block.splitlines():
        stripped = line.strip()
        if stripped.endswith(":"):
            mine = stripped == f"{PKG}:"
        elif mine and stripped:
            seen.add(stripped)
    return seen


# The messengers of 1.12 and 1.17, read from their code and never installed for
# real (ARCHITECTURE, Messenger apps read from their code): package -> its name
# in Settings.
NEW_MESSENGERS = {"com.imo.android.imoim": "imo", "com.imo.android.imoimhd": "imo HD",
                  "com.imo.android.imoimlite": "imo Lite", "com.facebook.orca": "Messenger",
                  "com.google.android.apps.googlevoice": "Google Voice", "us.zoom.videomeetings": "Zoom",
                  "com.tencent.mm": "WeChat", "org.jitsi.meet": "Jitsi Meet",
                  "com.microsoft.teams": "Microsoft Teams"}
IMO = "com.imo.android.imoim"
# The ones a stand-in call is made as: package -> its tag in a file's name.
CALLED_AS = {IMO: "imo", "org.jitsi.meet": "jitsi", "com.microsoft.teams": "teams"}


def new_messengers():
    """1.12: imo, its HD and Lite builds, Messenger, Google Voice, Zoom and
    WeChat; 1.17: Jitsi Meet and Microsoft Teams; and Telegram from telegram.org and Telegram Beta (issue #93: no
    <queries> named telegram.org's build, so Android hid it from JemRec, and
    it was called not installed). Stand-ins of each package name are visible
    to JemRec (the manifest's <queries>); from Android 14, Settings'
    Messenger calls lists each by its name - Telegram's two by the names
    that tell them from the Play Store's - Zoom with its line on why a
    recording may fail. Then a stand-in call as imo, as Jitsi Meet and as
    Teams is recorded, each with its tag; and, as imo, one played as media
    (imo on a Bluetooth route) and one that never sets the audio mode (Zoom
    with Original sound) are not recorded, and Copy a report says why - the
    call not taken, and which part of the rule it missed (NotTaken).
    Removed after."""
    sdk = int(sh("getprop ro.build.version.sdk").strip())
    installed = []
    workdir = tempfile.mkdtemp(prefix="jemrec-new-messengers-")
    calls = sdk >= 34
    try:
        for package in CALLED_AS:
            adb("install", "-r", "-g", standin_apk(workdir, package), check=True, timeout=SLOW_ADB_S)
            installed.append(package)
        # In the order Settings lists them (VoipApps.KNOWN: Telegram's builds
        # before 1.12's): scroll_to only scrolls down.
        listed = {**TELEGRAM_BUILDS, **NEW_MESSENGERS}
        for package in listed:
            if package not in CALLED_AS:
                adb("install", "-r", stub_apk(package, workdir), check=True, timeout=SLOW_ADB_S)
                installed.append(package)
        missing = set(listed) - visible_to_jemrec()
        assert not missing, f"hidden from JemRec: {sorted(missing)}"
        if not calls:
            return "visible to JemRec; messenger calls need Android 14, so Settings lists none here"
        open_settings_row("Messenger calls", "Record calls in", "Messenger calls")
        # A node's whole text, as Settings draws it (VoipApps' note for Zoom).
        zoom_line = "May not be recorded with Original sound for musicians on"
        for name in listed.values():
            scroll_to(name)
            assert on_screen(name), f"{name} not listed"
            if name == "Zoom":
                scroll_to(zoom_line)
                assert on_screen(zoom_line), "Zoom's line not under its switch"
        said = "visible to JemRec, listed by name, Zoom's line shown"

        set_prefs(voip_apps=set(CALLED_AS))
        start_recorder()
        for package, tag in CALLED_AS.items():
            sh("logcat -c")
            sh(f"am start -n {package}/{STANDIN_CALL} --ei seconds 20")
            wait_log(rf"voip: call in {package}(?! ended)", 20, f"the stand-in's call taken as {listed[package]}'s")
            wait_log(rf"voip: call in {package} ended", 40, f"the stand-in's call as {listed[package]} to end")
            _, _, name = saved()
            assert re.search(rf"_{tag}(?:_|\.| \()", name), f"saved as {name}, not tagged {tag}"
            said += f"; a call recorded as {name}"

        for media in (True, False):
            what = "a call played as media" if media else "a call that never set the mode"
            time.sleep(3)
            sh("logcat -c")
            sh(f"am start -n {IMO}/{STANDIN_CALL} --ei seconds 30 "
               + ("--es usage media" if media else "--ez mode false"))
            if media:
                seen = wait_log(r"voip: a call not taken: (\S+) captured and played only (media)", 20,
                                f"{what} said as not taken")
            else:
                seen = wait_log(r"voip: a call not taken: (\S+) played call audio and captured, "
                                r"but the phone was not in a call's audio mode", 20, f"{what} said as not taken")
            assert seen.group(1) == IMO, f"{what}: said of {seen.group(1)}"
            assert not re.search(rf"voip: call in {IMO}", log()), f"{what} taken for a call"
            report = diag("callreport")
            assert "Last call not recorded: " in report, f"{what}: not in Copy a report:\n{report}"
            if media:
                why = re.search(r"(\S+) captured and played only (media)", report)
            else:
                why = re.search(r"(\S+) played call audio and captured, but the phone was not in a call's audio mode",
                                report)
            assert why and why.group(1) == IMO, f"{what}: Copy a report does not say why:\n{report}"
            sh(f"am force-stop {IMO}")
            said += f"; {what} not recorded, and Copy a report says why"
        return said
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        for package in CALLED_AS:
            quietly(sh, f"am force-stop {package}")
        if calls:
            quietly(set_prefs, voip_apps=None)
        for package in installed:
            quietly(adb, "uninstall", package)
        if calls:
            start_recorder_after()
        shutil.rmtree(workdir, ignore_errors=True)


def newest_version():
    """Discussion #91: Settings' About shows the installed version - as the
    package says it - and Newest version hands GitHub's newest release to
    the browser: Android's own record of the start, its address shortened
    there to the host. JemRec asks no server anything itself."""
    version = re.search(r"versionName=(\S+)", sh(f"dumpsys package {PKG}")).group(1)
    sh("logcat -c")
    sh("input keyevent KEYCODE_WAKEUP")
    sh("wm dismiss-keyguard")
    sh(f"am force-stop {PKG}")
    sh(f"am start -n {PKG}/.MainActivity")
    tap_until("Settings", "Back", 30, "the Settings gear")
    scroll_to("JemRec version")
    assert on_screen(version), f"JemRec version {version} not shown"
    scroll_to("Newest version")

    def started():
        return re.search(r"START u0 \{act=android\.intent\.action\.VIEW dat=https://github\.com/\S*",
                         adb("logcat", "-d", "-s", "ActivityTaskManager:I"))

    found = tap_until("Newest version", started, 15, "the newest release handed to the browser")
    # The app that took it, from the same START line: JemRec's own START,
    # earlier in the log, names JemRec.
    taken = re.search(r"dat=https://github\.com/\S*.*?cmp=([\w.]+)/", adb("logcat", "-d", "-s", "ActivityTaskManager:I"))
    if taken:
        sh(f"am force-stop {taken.group(1)}")
    return f"JemRec version {version}; {found.group(0)}"


def framework_restart_reads():
    """Android's framework stopped for 25 s under a running recorder that is
    recording a call - the settings, appops and telecom services gone, as
    while Android restarts.

    Its reads made then are unknown: nothing written for them, no warning
    for a write that failed. Until 1.16.1 the shield read "cmd: Can't find
    service: settings" as USB debugging's value, wrote it back on every 10 s
    look and logged "could not turn USB debugging back on" each time: six
    times on the Android 12 AVD in 1.16's run (2026-12-06), when
    allow_this_wifi's own stop and start took the framework down for a
    minute. What the shell's tools give with their service gone is printed -
    exit status, stdout and stderr apart - for the readers the recorder's
    reads go through (Shell.read, and MissedMark's `content query`).

    And the recorder after it (FrameworkRestart, 1.16.1): it notices the
    framework's end, closes the call's recording, and once Android is back
    starts a fresh recorder in its place, with the settings it had - a
    quality the app sent after its launch - which records the next call.
    Until then the recorder that lived through it heard nothing more, its
    callbacks registered with the framework that ended: a call rang 7 s
    unheard on the 12 and 17 AVDs (2026-12-07). The part of the call
    recorded before the stop is saved; whether the emulator's radio kept the
    call through the restart, and the fresh recorder joined it, is measured
    and said. Each recorder's lines are read from its own log: Android's
    start floods logcat's buffer past the first of them."""
    out = "/data/local/tmp/jemrec-reads"

    def tool(command):
        said = sh(f"{command} >{out}.o 2>{out}.e; echo \"exit=$?\"; echo \"out=$(head -c 120 {out}.o)\"; "
                  f"echo \"err=$(head -c 120 {out}.e)\"; rm -f {out}.o {out}.e")
        return " ".join(l.strip() for l in said.splitlines() if l.strip())

    def caller_hangs_up():
        """Not the end key: where Telecom missed the one notice of the
        radio's call (framework_restart_message) the key ends nothing and
        puts the screen out. On the 12 AVD, 2026-12-19, the notice was 72 ms
        early; the call and the fresh recorder's part of it went on past
        parts_collected's wait, and the Wi-Fi's question was not found on
        the dark screen."""
        adb("emu", "gsm", "cancel", CONTACT)
        wait_for(phone_idle, 10, "the call to end as the caller hung up")

    daemon_log = "/data/local/tmp/jemrec-capture.out"
    set_prefs(recording_quality=None)
    start_recorder()
    # A setting the recorder took after its launch, which its launch's
    # environment does not hold: the fresh recorder must start with it.
    set_prefs(recording_quality="HIGH")
    diag("monitor")
    wait_for(lambda: "recording: quality 64 kbps from the app" in sh("cat /data/local/tmp/jemrec-capture.out"), 60,
             "the recorder to take 64 kbps from the app")
    measured, during, back, kept = {}, None, False, None
    sh("logcat -c")
    files_before = set(sh(f"ls {RECORDINGS}/").split())
    rung_at = int(sh("date +%s%3N").strip())
    try:
        adb("emu", "gsm", "call", CONTACT)
        wait_log(r"callwatch: ringing", 15, f"{CONTACT} to ring")
        time.sleep(1)
        answer_ring(f"the call from {CONTACT}")
        wait_log(r"off-hook \(", 15, f"the call from {CONTACT} to be answered")
        time.sleep(4)
        pid = daemon_pid()
        mark = int(sh(f"wc -l < {daemon_log}").strip() or 0)
        su("stop")
        wait_for(lambda: sh("service check settings").strip().endswith(": not found"), 30,
                 "the settings service gone")
        measured["settings get"] = tool("settings get global adb_enabled")
        measured["cmd appops get"] = tool(f"cmd appops get --uid {PKG} MANAGE_ONGOING_CALLS")
        measured["dumpsys telecom"] = tool("dumpsys telecom")
        # The missed-call mark's reader (MissedMark): `content` may exit 0
        # on a failure, so its reader takes only "Row: " or "No result
        # found." on stdout for an answer (1.16.1's review, R1). Up, this
        # query says "No result found.".
        measured["content query"] = tool("content query --uri content://call_log/calls --projection _id --where '_id<0'")
        # Two of the shield's looks at least, 10 s apart (Shield).
        time.sleep(25)
        # Waiting for Android, not gone with it.
        assert daemon_pid() == pid, "the recorder ended with the framework, before Android was back"
        during = sh(f"tail -n +{mark + 1} {daemon_log}")
    finally:
        su("start")

        def came_back():
            _after_restart("the framework stopped under the recorder")
            return True

        back = bool(quietly(came_back))
        if back:
            kept = quietly(lambda: not phone_idle())
            quietly(caller_hangs_up)
        else:
            # Not as the next check expects it: booted afresh first.
            boot_after_check("Android not back as the checks expect it after the framework's stop")
        quietly(set_prefs, recording_quality=None)
    assert back, "Android not back as the checks expect it after the framework's stop"
    try:
        for name, said in measured.items():
            print(f"     ({name}, the service gone: {said})")
        wrote = [l for l in during.splitlines() if "shield: adb_enabled was" in l or "could not turn USB debugging" in l]
        assert not wrote, f"the recorder acted on a read that failed: {wrote[0].strip()}"
        # The shield's look did read, and took the failure as unknown.
        unread = [l for l in during.splitlines()
                  if re.search(r"read: \S*cmd settings get global adb_enabled - exit \d+", l)]
        assert unread, "the recorder's log has no settings read that failed while the framework was down"
        # A fresh recorder in place of the one that lived through it, started
        # by it. Each one's lines from its own log, not logcat's: Android's
        # start flooded logcat's buffer past the first of them (the Android
        # 12 AVD, 2026-12-07: "ended under the recorder" gone from logcat
        # -d, in the run's kept stream). The fresh one's start moved the
        # log the old one writes to aside (the launch line's mv), so the
        # old one's lines are in .1, the fresh one's in the log.
        fresh = wait_for(lambda: (p := daemon_pid()) and p != pid and p, 60,
                         "a fresh recorder in place of the one that lived through the restart")
        wait_for(recorder_answers, 30, "the fresh recorder answering")
        said = sh("cat /data/local/tmp/jemrec-capture.out.1")
        # Nothing written for a failed read after the stop either: as the
        # services came back one by one, the likeliest time for one to fail
        # (review round 2) - the old recorder's whole log, `during` with it.
        wrote = [l for l in said.splitlines()
                 if "shield: adb_enabled was" in l or "could not turn USB debugging" in l]
        assert not wrote, f"the recorder acted on a read that failed: {wrote[0].strip()}"
        closed = re.search(r"framework: closed (jemrec_rec_\S+) for the app to collect", said)
        # Each line in a form LogLinesTest reads, as every match here.
        assert "framework: Android's services back after" in said, "the old recorder's log has no services back"
        assert "framework: a fresh recorder started; this one ends" in said, \
            "the old recorder's log has no fresh recorder started"
        assert closed, "the old recorder's log has no recording closed as the framework ended"
        noticed = framework_noticed(said)
        # Its settings as they were, not its launch's: the line its start
        # writes, not "... from the app" - the app's own is back at 32 kbps.
        text = sh("cat /data/local/tmp/jemrec-capture.out")
        assert re.search(r"recording: quality 64 kbps\s*$", text, re.M), \
            "the fresh recorder did not start at the 64 kbps the app had sent"
        joined = bool(re.search(r"callwatch: off-hook \(joined mid-call\)\s*$", text, re.M))
        # Telecom slow with the call tells a second off-hook as it takes it
        # up; missed, it never does (framework_restart_message).
        none_held = "callwatch: Telecom holds no call for it; its end is looked for on the SIMs' own state" in text
        taken_late = none_held and len(re.findall(r"callwatch: off-hook \(", text)) > 1
        # The call's part before the stop, and every recording the fresh
        # recorder made by then (parts_collected), collected - by the app's
        # own reconcile at the call's end, or the keep-alive's run. Read
        # from the recorders' logs: the app deletes a file there only after
        # its save, and logcat's buffer lost the save's line to Android's
        # start within 10 s on the Android 12 AVD (2026-12-07; the kept
        # stream had it).
        diag("monitor")
        parts_collected(closed.group(1), text, "the call's parts before and after the framework's stop to be saved")
        saved_now = sorted(set(sh(f"ls {RECORDINGS}/").split()) - files_before)
        own = f"{file_stamp(closed.group(1))}_in_"
        assert any(name.startswith(own) for name in saved_now), \
            f"the call's part before the stop not saved as {own}...: {', '.join(saved_now) or 'none'}"
        # What Android's own call log made of the call: measured, said. Its
        # row is written at the call's end, a moment after it.
        try:
            logged = wait_for(lambda: call_log_since(rung_at), 10, "")
        except TimeoutError:
            logged = ""
        # And it hears the next call, and records it.
        past_recent_end()
        sh("logcat -c")
        ring_in(CONTACT, ring_s=2, talk_s=4)
        heard = exact("_in_")
    finally:
        _allowed_again_or_boot("the framework's stop under a call")
        start_recorder_after()
    return (f"framework down 25 s, noticed by {noticed}: reads unknown, nothing written for them; " + "; ".join(
        f"{name}: {said}" for name, said in measured.items())
        + f"; the call's recording closed; its parts saved ({', '.join(saved_now)}), the radio "
        + ("kept the call through the restart" if kept else "did not keep the call" if kept is False else "kept: unread")
        + (", Telecom taking it up late" if taken_late else ", Telecom never holding it" if none_held else "")
        + f"; a fresh recorder at 64 kbps{', which joined the call' if joined else ''}"
        + f"; Android's call log: {logged or 'nothing'}; the next call recorded: {heard}")


def file_stamp(recfile):
    """The time a recording's file name starts with, yyyyMMdd_HHmmss in
    the phone's own zone (RecordingStore.nameFor), for the recorder's file
    [recfile]: from the start in its name (jemrec_rec_<ms>_...), which the
    file of the call's own part keeps (SavePlan.decide; 1796822524299, a
    call answered at 15:22:04.299, saved as 20261209_152204_in_TestKept.ogg
    on the Android 16 AVD, 2026-12-09)."""
    start = int(re.match(r"jemrec_rec_(\d+)_", recfile).group(1))
    return datetime.datetime.fromtimestamp(start / 1000, phone_offset_at(start)).strftime("%Y%m%d_%H%M%S")


def parts_collected(closed, text, what):
    """The recording the framework's end closed ([closed], the old
    recorder's) and every one the fresh recorder started by then, read from
    its log ([text], read once the call was over), collected by the app:
    each deleted from the recorder's folder once handled. The fresh one's
    part of a call it joined is saved after the call, once the call log was
    asked eight times, a second apart (IDENTIFY_TRIES), for the call the app
    tracked before the restart, which Android never logs: 8.7 s after the
    recording stopped on the Android 16 AVD (2026-12-09), when
    framework_restart_reads had rung its next call already and took that
    part's save for the next call's. Each by its start's stamp, which a
    rename at the stop keeps (an early end, Checks.earlyRecfile; review
    r11h, L1). From both logs: the old recorder's, where the app collected
    its part before the handover, and the one moved aside where a start
    since - the app's own revive - moved the fresh one's (review round 2)."""
    stamps = [re.match(r"jemrec_rec_(\d+)_", name).group(1)
              for name in [closed] + re.findall(r"recording: started [^\n]*-> (jemrec_rec_\S+\.dat)", text)]

    def collected():
        said = sh("cat /data/local/tmp/jemrec-capture.out /data/local/tmp/jemrec-capture.out.1")
        deleted = [name for name, ok in re.findall(r"session: delete (\S+) -> (\w+)", said) if ok == "true"]
        return all(any(name.startswith(f"jemrec_rec_{stamp}_") for name in deleted) for stamp in stamps)

    wait_for(collected, 90, what)


def framework_noticed(said):
    """How the old recorder noticed the framework's end, in its words
    (FrameworkRestart.Noticed): the death notice, or a throw and a ping.
    [said]: its log, as `said` - a name LogLinesTest reads as our text."""
    m = re.search(r"framework: Android's framework ended under the recorder \(([^)]+)\)", said)
    assert m, "the old recorder's log has no 'framework: Android's framework ended under the recorder (...)'"
    return m.group(1)


def _taking_a_message():
    """The answering machine on, and a caller's message being taken: the
    recorder's pid, the recordings before the call, and when it rang (the
    device's clock, ms)."""
    set_prefs(answer_longest_s=120)
    answering_on()
    past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
    files_before = set(sh(f"ls {RECORDINGS}/").split())
    rung_at = int(sh("date +%s%3N").strip())
    sh("logcat -c")
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_log(r"answer: greeting played", 30, "the greeting to play")
    time.sleep(2)
    assert mute_left(), "no mute marker while the machine takes the message"
    return daemon_pid(), files_before, rung_at


def _framework_stopped_under(pid, down=None, up=None):
    """Android's framework stopped for 25 s under the recorder [pid] as it
    takes a message, then a fresh recorder in its place, answering. [down]
    is done with the framework gone; [up] as soon as it is asked to start,
    before Android is waited for, its failure printed and not raised."""
    back = False
    su("stop")
    try:
        wait_for(lambda: sh("service check settings").strip().endswith(": not found"), 30,
                 "the settings service gone")
        # Long enough for the machine's mute watch to look and throw -
        # once: it is scheduled again only after a look that returned -
        # and for the steps to wait on Android's services.
        time.sleep(25)
        assert daemon_pid() == pid, \
            "the recorder ended while Android's framework was down, before a fresh one was started"
        if down:
            down()
    finally:
        su("start")

        if up:
            quietly(up)

        def came_back():
            _after_restart("the framework stopped during a message")
            return True

        back = bool(quietly(came_back))
        if not back:
            boot_after_check("Android not back as the checks expect it after the framework's stop")
    assert back, "Android not back as the checks expect it after the framework's stop"
    wait_for(lambda: (p := daemon_pid()) and p != pid and p, 60,
             "a fresh recorder in place of the one that lived through the restart")
    wait_for(recorder_answers, 30, "the fresh recorder answering")


def framework_restart_own_call():
    """A call the user places as Android comes back from a restart, with a
    message handed to the fresh recorder, is left alone, with its microphone
    (1.17). Android's framework is stopped under a message, as in
    framework_restart_message, and the caller goes while it is down, so the
    only call there is the one placed - as soon as Android will place it,
    inside the 15 s the fresh recorder waits for the message's call. To the
    call states the two are the same off-hook: until 1.17 the recorder muted
    the microphone and hung the user's call up. Telecom's list of calls says
    it is being placed (Checks.usersCall). A call off-hook only past the 15 s
    - it was connecting for 5.8 s on the 16 AVD, 2026-12-10 - is not taken
    for the message's, and has its microphone all the same. Then the call is
    answered, talked over and hung up as any."""
    placed = []

    def fresh():
        return sh("cat /data/local/tmp/jemrec-capture.out")

    def caller_goes():
        adb("emu", "gsm", "cancel", STRANGER_IN)

    def place_a_call():
        # Once the fresh recorder waits for the message's call: the emulator
        # answers a placed call by itself 2 s after it dials (the 12 and 16
        # AVDs, 2026-12-10), and one up before the recorder's first look
        # reads as the message's (ARCHITECTURE, "Left"). Once the phone
        # process, started afresh too, has service - before that the call
        # fails, "Cellular network not available". And again only with no
        # call in Telecom's list: a second one over one still connecting ends
        # it on Android 12, and leaves an error dialog on 16.
        end = time.monotonic() + 60
        while time.monotonic() < end:
            registry = sh("dumpsys telephony.registry")
            if "mCallState=2" in registry:
                placed.append(True)
                return
            # "mCalls:", then a line for each ("[Call id=TC@3, state=...").
            listed = sh("dumpsys telecom").partition("mCalls:")[2].lstrip()
            if ("answer: the recorder before this one was taking a message" in fresh() and voice_in_service(registry)
                    and not listed.startswith("[Call id=")):
                sh(f"am start -a android.intent.action.CALL -d tel:{STRANGER_OUT} 2>&1")
                # In the list half a second after its start on the 16 AVD.
                time.sleep(2)
            time.sleep(0.3)
        raise RuntimeError("no call could be placed within 60 s of Android's start")

    try:
        pid, _, _ = _taking_a_message()
        _framework_stopped_under(pid, down=caller_goes, up=place_a_call)
        assert placed, "no call was placed as Android came back"
        assert "answer: the recorder before this one was taking a message" in fresh(), \
            "no message handed to the fresh recorder: this check no longer makes the case"
        taken = wait_for(lambda: re.search(r"answer: (the message's call is up; muting again and hanging it up"
                                           r"|no call up within \d+ s of the start)", fresh()), 30,
                         "the fresh recorder to settle the message").group(1).startswith("the message's")
        if taken:
            wait_for(lambda: "answer: a call of the user's own is in front; nothing hung up, the microphone given back"
                     in fresh(), 15, "the fresh recorder to leave the call the user placed alone")
        wait_for(mute_given_back, 5, "the fresh recorder to give back the microphone")
        wait_for(mic_unmuted, 5, "the microphone unmuted on the call the user placed")
        # Past the half second between asks, some of them.
        time.sleep(3)
        assert not phone_idle(), "the call the user placed was hung up"
        adb("emu", "gsm", "accept", STRANGER_OUT)
        time.sleep(5)
        assert not phone_idle(), "the call the user placed ended as it was answered"
        assert mic_unmuted(), "the microphone muted on the call the user placed"
        text = fresh()
        assert "answer: the message's call hung up" not in text, "the fresh recorder hung a call up"
        hang_up()
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        quietly(end_any_call)
        quietly(no_call_left)
        quietly(set_prefs, answer_longest_s=None)
        _allowed_again_or_boot("the framework's stop during a message")
        start_recorder_after()
    # In Telecom's list only past the 15 s, the call had nothing to be told
    # apart from, and all the above held before 1.17 too: no pass.
    assert taken or "answer: the call up is the user's own; the microphone given back" in text, \
        "the call was in Telecom's list only past the fresh recorder's 15 s: this run says nothing of it"
    asks = re.search(r"answer: Telecom's list of calls could not be read", text)
    how = ("taken for the message's by the call states, left alone by Telecom's list"
           + (" (not read at the first ask)" if asks else "")) if taken else \
        "off-hook only past the 15 s, and so never taken for the message's, seen as the user's in Telecom's list"
    return f"a call placed as Android came back, {how}, its microphone given back; answered, and up until it was " \
           "hung up here"


def unlocking_start():
    """JemRec started while Android is still unlocking, as its framework
    comes back after a restart with a call up.

    Android lets JemRec start from RUNNING_UNLOCKING on; WorkManager, since
    2.12.0, works only from RUNNING_UNLOCKED, and ended the process that had
    begun it before: until 1.17.2, every JemRec started in between - by the
    recorder's wake, Telecom's bind for the call, the Quick Settings tile.
    Now its work is kept until the unlock (WorkAfterUnlock). The moment
    lasts 62 to 1,079 ms, and a start fell into it twice in some 70 unlocks,
    so it is held here: Android unlocks by asking storaged, among others,
    and waits for it (StorageManagerService.onUnlockUser), so storaged is
    paused while the framework is down and let go on after. Under 60 s, past
    which Android's watchdog ends system_server (the 16 AVD, 2026-12-11, in
    a probe that held it 85 s).

    In the moment: started - by any of the three, which is said - JemRec
    stays up, through a call that ends in it, whose recording is saved then
    and there or - on the 13 AVD, whose MediaStore has no volume by then
    (2026-12-11) - after, which is said too. After it: the jobs JobScheduler
    lost with the framework are back, no crash, and the call's parts
    saved."""
    tile = f"{PKG}/.ui.RecorderTile"

    def user_state():
        return sh("cmd activity get-started-user-state 0").strip()

    def jobs():
        """The ids of JemRec's jobs JobScheduler holds: WorkManager gives a
        work the one it had when it puts it back, as at the unlock. A
        periodic work that runs gets a new one: after a run WorkManager
        cancels it in every scheduler, which drops its id while JobScheduler
        still lists it, and schedules it again (Schedulers.
        registerRescheduling, SystemJobScheduler.cancel, 2.12). The
        heartbeat, due while the unlock was held, ran at it on the 12 and 16
        AVDs both, and was back under a new id (2026-12-16): so the jobs
        due within the check are run before it."""
        return set(re.findall(r"JOB \S+/(\d+): .*com\.jemcik\.jemrec/androidx\.work\.impl\.background\.systemjob",
                              sh(f"dumpsys jobscheduler {PKG}")))

    def settled():
        """Those that stay: one-time runs, as an open's own, come and go."""
        seen = jobs()
        time.sleep(3)
        return seen if seen and seen == jobs() else None

    def app_pid():
        return sh(f"pidof {PKG}").strip()

    def started_by(pid):
        """What Android says it started JemRec's process [pid] for."""
        found = re.search(rf"am_proc_start: \[0,{pid},\d+,{re.escape(PKG)},[^,]*,\{{?([^}}\]]*)",
                          adb("logcat", "-d", "-b", "events"))
        return found.group(1).rpartition("/")[2] if found else "unread"

    def storaged(signal):
        su(f"kill -{signal} $(pidof storaged)")

    start_recorder()
    # An open arms the heartbeat and the USB debugging watch.
    sh(f"am start -W -n {PKG}/.MainActivity")
    sh("input keyevent KEYCODE_HOME")
    # From the read to the jobs back: about 40 s as it passes, and 100 with
    # the last wait run out (the 16 AVD, 2026-12-16). A check its other
    # waits stretch past 180 s, near their caps, can still meet the
    # heartbeat: 180 s, not the caps' 430, as each second of the window may
    # be waited out before the check.
    run_jobs_due(180)
    before = wait_for(settled, 60, "JemRec's jobs in JobScheduler, and no one-time run among them")
    crashes = app_crashes()

    def crashed():
        return sorted((app_crashes() or set()) - (crashes or set()))

    back = False
    sh("logcat -c")
    files_before = set(sh(f"ls {RECORDINGS}/").split())
    try:
        sh(f"cmd statusbar add-tile {tile}")
        adb("emu", "gsm", "call", CONTACT)
        wait_log(r"callwatch: ringing", 15, f"{CONTACT} to ring")
        time.sleep(1)
        answer_ring(f"the call from {CONTACT}")
        wait_log(r"off-hook \(", 15, f"the call from {CONTACT} to be answered")
        time.sleep(4)
        pid = daemon_pid()
        su("stop")
        wait_for(lambda: sh("service check settings").strip().endswith(": not found"), 30,
                 "the settings service gone")
        time.sleep(3)
        try:
            storaged("STOP")
            su("start")
            # UNLOCKED: not held, so not the case this is for.
            state = wait_for(lambda: (s := user_state()) in ("RUNNING_UNLOCKING", "RUNNING_UNLOCKED") and s, 120,
                             "Android unlocking", step=0.2)
            assert state == "RUNNING_UNLOCKING", "Android unlocked with storaged paused: this check no longer makes the case"
            held_at = time.monotonic()
            started = wait_for(app_pid, 25, "JemRec started while Android was unlocking", step=0.1)
            wait_log(r"work: the phone is not unlocked yet; kept until it is", 5,
                     "JemRec to keep WorkManager's work - started, it crashed or never asked")
            by = started_by(started)
            left = before & jobs()
            assert not left, f"JobScheduler still has JemRec's jobs {sorted(left)}: this check no longer makes the case"
            # The call ends in the moment too, with the radio's call kept
            # through the restart; and its save begins, or fails, by then.
            looked = time.monotonic()
            while not (kept := not phone_idle()) and time.monotonic() - looked < 10:
                time.sleep(0.5)
            adb("emu", "gsm", "cancel", CONTACT)
            # 5 s and more: so far apart the tile's two crashes came.
            while time.monotonic() - held_at < 35 and not crashed() \
                    and not (kept and "monitor: recording handled" in log()):
                time.sleep(1)
            time.sleep(5)
            saved_then = len(re.findall(r"save: wrote \d+ packets", log()))
            assert not crashed(), f"JemRec crashed while Android was unlocking: {crashed()}"
            assert app_pid() == started, f"JemRec's process {started} ended while Android was unlocking: {app_pid()}"
            assert user_state() == "RUNNING_UNLOCKING", "Android unlocked before it was let"
        finally:
            storaged("CONT")
        wait_for(lambda: user_state() == "RUNNING_UNLOCKED", 30, "Android unlocked")
        wait_log(r"work: the phone is unlocked; what was kept is done now", 15, "JemRec to see the unlock")
        wait_for(lambda: before <= jobs(), 60, f"JemRec's jobs back ({', '.join(sorted(before))})")
        # A crash, not whether the process is still there: the 12 AVD ends it
        # 2 to 3 s after the unlock, one cached process too many ("empty #17").
        time.sleep(5)
        assert not crashed(), f"JemRec crashed as Android unlocked: {crashed()}"
        back = True
    finally:
        if not back:
            quietly(su, "start")
        quietly(end_any_call)

        def came_back():
            _after_restart("the framework stopped, its unlock held")
            return True

        here = quietly(came_back)
        # Once SystemUI is back to take it: a cold boot would keep the tile.
        quietly(sh, f"cmd statusbar remove-tile {tile}")
        if not here or not back:
            boot_after_check("Android not back as the checks expect it after its unlock was held")
            flush_saved()  # a failure can come here with its call just ended
    try:
        wait_for(lambda: (p := daemon_pid()) and p != pid and p, 60,
                 "a fresh recorder in place of the one that lived through the restart")
        wait_for(recorder_answers, 30, "the fresh recorder answering")
        closed = re.search(r"framework: closed (jemrec_rec_\S+) for the app to collect",
                           sh("cat /data/local/tmp/jemrec-capture.out.1"))
        assert closed, "the old recorder's log has no recording closed as the framework ended"
        text = sh("cat /data/local/tmp/jemrec-capture.out")
        parts_collected(closed.group(1), text, "the call's parts to be saved")
        saved_now = sorted(set(sh(f"ls {RECORDINGS}/").split()) - files_before)
        own = f"{file_stamp(closed.group(1))}_in_"
        assert any(name.startswith(own) for name in saved_now), \
            f"the call's part before the stop not saved as {own}...: {', '.join(saved_now) or 'none'}"
    finally:
        _allowed_again_or_boot("the framework's stop under a call")
        start_recorder_after()
    return (f"started while unlocking for {by}, and up through it; "
            f"its {len(before)} jobs, gone from JobScheduler then, back after; "
            + (f"the call ended in the moment, {saved_then} of its parts saved in it"
               if kept else "the radio did not keep the call")
            + f": {', '.join(saved_now)}")


def framework_restart_message():
    """Android's framework stopped for 25 s while the answering machine
    takes a message (1.16.1's review round 2 and its fixes' review). The
    machine asks AudioManager from the recorder's main thread - its mute
    watch every 500 ms, its 50 ms polls - and with the framework gone that
    throws (DeadSystemException, from rethrowFromSystemServer). Before
    FrameworkRestart.loopThrough, the throw left the main looper and ended
    the recorder before its steps had started a fresh one. Now the recorder
    lives through the throws, says so, names the message's part as a
    message and hands the message over to a fresh recorder once Android is
    back. Android's audio comes back without the mute, and Telecom adopts
    the radio's call unmuted (measured on the 12 AVD): the fresh recorder
    mutes again at its start and at the call's off-hook, and hangs the call
    up itself (Answering.cutMessageStart). Nothing here ends the call before
    the asserts - a caller left hearing the room fails the check, and so
    does a mute given back with the call still up; the finally ends a call
    left only after a failure. Where Telecom has not taken the radio's call
    by the hang-up's last try (Android's race, on the 12 AVD one run in
    three on 2026-12-08, one in 13 on 2026-12-09), it cannot be hung up:
    with the mute still held, the caller hangs up, and the recorder must see
    that end on the SIMs' own state, give the mute back and save its part
    (CallStates.simLook) - or confirm it at Telecom's idle, where Telecom
    took the call after the hang-up's tries. A fresh recorder told no state
    as it registered finds the call on the SIMs at its start - one Telecom
    lost, or one it is still adopting (CallStates.startLook) - and the
    summary says so. Where the radio dropped the call, the fresh recorder
    gives the mute back at a ring or 15 s on; an idle settles nothing. The
    longest message 120 s, so that what the recorder meets is the
    framework's end, not the machine's own limit (60 s by default)."""
    threw = "framework: the main thread threw with Android's framework ended, and runs on"
    try:
        pid, files_before, rung_at = _taking_a_message()
        _framework_stopped_under(pid)
        # The old recorder's lines in the log its successor's start moved
        # aside (framework_restart_reads).
        said = sh("cat /data/local/tmp/jemrec-capture.out.1")
        # Each line in a form LogLinesTest reads, as every match here.
        assert "framework: the main thread threw with Android's framework ended, and runs on" in said, \
            "the recorder's main thread never threw while the framework was down: this check no longer makes it"
        assert "framework: the answering machine was taking a message; handed to the fresh recorder" in said, \
            "the old recorder handed no message over"
        assert "framework: a fresh recorder started; this one ends" in said, \
            "the old recorder's log has no fresh recorder started"
        closed = re.search(r"framework: closed (jemrec_rec_\S+) for the app to collect", said)
        assert closed, "the old recorder's log has no recording closed as the framework ended"
        assert f"answer: message recorded -> {closed.group(1)}" in said, \
            f"the message's part not named as a message: {closed.group(1)}"
        throws = said.count(threw)
        noticed = framework_noticed(said)
        wait_for(lambda: "answer: the recorder before this one was taking a message" in
                 sh("cat /data/local/tmp/jemrec-capture.out"), 10, "the fresh recorder to take the message handed over")
        settled = wait_for(lambda: re.search(
            r"answer: (the message's call is up; muting again and hanging it up"
            r"|no call up as the message's; its mute handled as at any start"
            r"|no call up within \d+ s of the start"
            r"|an emergency call is up; nothing muted or hung up"
            r"|no call watch to settle the message handed over)", sh("cat /data/local/tmp/jemrec-capture.out")), 30,
            "the fresh recorder to settle the message handed over").group(1)
        # Neither of these can happen here - no emergency call is placed,
        # and the fresh recorder's call watch starts - and the asserts
        # after would only report them as something else.
        assert "emergency" not in settled and "no call watch" not in settled, \
            f"the fresh recorder settled the message as: {settled}"
        kept = "hanging it up" in settled
        # Given back: right only with no call up - the radio dropped it. A
        # call still up then hears the room (the review of round 3's fixes).
        # The audio mode too: the registry is what the recorder read, and
        # may say idle before the phone process has told it (review round 4).
        assert kept or (phone_idle() and audio_mode() == "NORMAL"), \
            f"the fresh recorder gave the message's mute back with a call still up ({settled}, " \
            f"audio {audio_mode()})"
        missed = found_at_start = taken_late = False
        if kept:
            hung = wait_for(lambda: re.search(
                r"answer: (the message's call hung up"
                r"|Telecom found no call to hang up, or its list could not be read)",
                sh("cat /data/local/tmp/jemrec-capture.out")), 40,
                "the fresh recorder to hang the message's call up, or to find no call in Telecom").group(1)
            missed = hung.startswith("Telecom found no call")
            # Told no state as it registered - the default SIM's
            # subscription not back yet (TelephonyRegistry.listen's
            # validatePhoneId) - or told an idle, the recorder found the
            # call on the SIMs at its start (CallStates.startLook), Telecom
            # holding none: one it lost, or one it was still adopting.
            found_at_start = ("callwatch: a call is up on the SIMs that no state told and Telecom does not hold;"
                              in sh("cat /data/local/tmp/jemrec-capture.out"))
            if missed:
                # Android's race (the 12 AVD: one run in three on 2026-12-08,
                # one in 13 on 2026-12-09):
                # the restarted phone process told Telecom of the radio's
                # call 59 ms before Telecom listened, so Telecom never took
                # it, cannot hang it up, and never says it ended. The
                # recorder looks for its end on the SIMs' own state, the
                # microphone muted until then (CallStates.simLook).
                text = sh("cat /data/local/tmp/jemrec-capture.out")
                assert ("callwatch: Telecom holds no call for it; its end is looked for on the SIMs' own state"
                        in text), "Telecom found no call, and the recorder does not look for its end on the SIMs"
                assert mute_left() and not mic_unmuted(), \
                    "the microphone given back with the call Telecom had not taken still up"
                ends = len(re.findall(r"callwatch: end confirmed \(", sh("cat /data/local/tmp/jemrec-capture.out")))
                # The caller hangs up.
                adb("emu", "gsm", "cancel", STRANGER_IN)
                wait_for(lambda: len(re.findall(r"callwatch: end confirmed \(",
                                                sh("cat /data/local/tmp/jemrec-capture.out"))) > ends, 20,
                         "the recorder to see the end of the call Telecom had not taken")
                text = sh("cat /data/local/tmp/jemrec-capture.out")
                # Read with the call up, as the end on the SIMs needs.
                assert re.search(r"callwatch: the SIMs' own call state: a call up", text), \
                    "the SIMs never read with the call Telecom had not taken up"
                # Telecom may take the call after the hang-up's tries - 10 s
                # of them, or until 15.5 s from the start (hangUpTries) -
                # where it is slow (4.4-4.6 s on the 17; a loaded Mac,
                # more): its off-hook is a second one, and its idle at the end may
                # start the end check before a look reads the SIMs idle,
                # with its disconnect tone holding a call's audio mode, so
                # the end line is the one for a call Telecom held (the 12
                # after a restart, run 20261208-144135: mode 2 at the end
                # check). Either way the end is confirmed; only without
                # Telecom's off-hook must it be the SIMs' (reviews r9 N3,
                # r10 L2).
                taken_late = len(re.findall(r"callwatch: off-hook \(", text)) > 1
                if not taken_late:
                    assert ("callwatch: end confirmed (no call's audio mode; Telecom held no call at its start)"
                            in text), "the end of the call Telecom had not taken confirmed as another's"
                    assert ("callwatch: the SIMs say the call is over; checking the end"
                            in text), "the end of the call Telecom had not taken confirmed, though not by the SIMs' look"
            else:
                assert hung == "the message's call hung up", f"the fresh recorder's hang-up: {hung}"
            wait_for(phone_idle, 15, "the phone idle after the call's end")
        text = sh("cat /data/local/tmp/jemrec-capture.out")
        assert re.search(r"answer: the microphone muted again \(found (?:muted|unmuted)\) -> ", text), \
            "the fresh recorder never muted the microphone again"
        mutes = re.findall(r"answer: the microphone muted again \(found (muted|unmuted)\) -> (\w+)", text)
        assert all(after == "true" for _, after in mutes), f"the fresh recorder's mutes: {mutes}"
        # The fresh recorder's own give-back: Telecom unmutes by itself as a
        # call ends (mute_given_back).
        wait_for(mute_given_back, 30, "the fresh recorder to give back the mute the message left")
        wait_for(mic_unmuted, 10, "the microphone to be given back")
        diag("monitor")
        parts_collected(closed.group(1), text, "the message's parts before and after the framework's stop to be saved")
        saved_now = sorted(set(sh(f"ls {RECORDINGS}/").split()) - files_before)
        own = f"{file_stamp(closed.group(1))}_in_"
        assert any(name.startswith(own) for name in saved_now), \
            f"the message's part before the stop not saved as {own}...: {', '.join(saved_now) or 'none'}"
        if missed:
            # The fresh recorder's part, to the call's end: before 1.16.1
            # it ran on until the next recorder's start. Saved by now: the
            # app publishes a part before it deletes the recorder's file
            # (parts_collected; review r11i, N2).
            assert len(saved_now) >= 2, \
                f"the fresh recorder's part of the call Telecom had not taken not saved: {', '.join(saved_now)}"
        try:
            logged = wait_for(lambda: call_log_since(rung_at), 10, "")
        except TimeoutError:
            logged = ""
    except Exception as e:
        raise RuntimeError(f"{e}\n{what_happened()}") from e
    finally:
        quietly(no_call_left)
        quietly(set_prefs, answer_longest_s=None)
        _allowed_again_or_boot("the framework's stop during a message")
        start_recorder_after()
    found = ", then ".join(before for before, _ in mutes)
    return (f"noticed by {noticed}; the main thread threw {throws} time(s) with the framework down and ran on; "
            f"a fresh recorder in its place; "
            f"the message's parts saved ({', '.join(saved_now)}), the one before the stop as {own}...; the radio "
            + ("kept the call"
               + (", the fresh recorder found it on the SIMs at its start" if found_at_start else "")
               + (", Telecom took it only after the hang-up's tries, and the fresh recorder confirmed its end once "
                  "the caller hung up" if missed and taken_late
                  else ", Telecom held none to hang up (Android's race), and the fresh recorder saw its end on the "
                  "SIMs once the caller hung up" if missed
                  else ", and the fresh recorder hung it up itself") if kept else "did not keep the call")
            + f"; the fresh recorder found the microphone {found}, muted it each time, and gave it back at the end"
            + f"; Android's call log: {logged or 'nothing'}")


CALL_TYPES = {1: "incoming", 2: "outgoing", 3: "missed", 4: "voicemail", 5: "declined", 6: "blocked"}


def call_log_since(since):
    """The call log's rows dated from [since] (device ms) on, oldest first,
    in words: "incoming 0 s in, 5 s" - each row's type, when it is dated
    after [since], and its length."""
    out = sh(f"content query --uri content://call_log/calls --projection type:date:duration "
             f"--where \"date>={since}\" --sort 'date ASC'")
    rows = re.findall(r"type=(\d+), date=(\d+), duration=(\d+)", out)
    return ", ".join(f"{CALL_TYPES.get(int(kind), 'type ' + kind)} {(int(date) - since) / 1000:.0f} s in, {seconds} s"
                     for kind, date, seconds in rows)


def allow_this_wifi():
    """The header's Tap to allow this Wi-Fi, end to end, as 0.25.1 rewrote it:
    on a Wi-Fi Android has not allowed, with the recorder down and port 5555
    shut to the app - so that nothing but Wireless debugging can bring the
    recorder back - the header asks; the tap puts Android's question up, and
    after Always allow and Allow the tap's own revive has the recorder back.
    Before, the tap only switched Wireless debugging off and on, and the
    recorder waited for the screen's re-check or a keep-alive: on the Honor
    after a restart, 2026-10-28, a minute. The allowance is taken back first
    (_forget_wifi_allowed), and the tap's Allow gives it again, as a phone's
    user would. Questions the screen's own revive puts up before the tap are
    cancelled: the header is what is checked."""
    label = "Tap to allow this Wi-Fi"  # Memo's wording; set below
    _forget_wifi_allowed()
    rule = None
    try:
        # Inside the try, whose cleanup gives the allowance back: a start that
        # failed here left the Wi-Fi not allowed, and the three checks after
        # it failed so (the Android 15 AVD, 2026-12-04).
        start_recorder()
        # "userId=10185" on the 13 AVD, "appId=10231" on the 16 (2026-10-28).
        uid = re.search(r"(?:userId|appId)=(\d+)", sh(f"dumpsys package {PKG}")).group(1)
        rule = f"OUTPUT -p tcp --dport 5555 -m owner --uid-owner {uid} -j REJECT"
        su(f"iptables -I {rule}")
        set_prefs(look="MEMO")
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        sh(f"am force-stop {PKG}")  # the screen opened afresh, and its revive with it
        sh(f"am start -n {PKG}/.MainActivity")

        def asking():
            _answer_questions(allow=False)
            if on_screen(label):
                return True
            # A keep-alive's question from before JemRec opened sat behind
            # it, and answering it closed JemRec with Back (_answer_questions):
            # opened again then, and only then. Opened at every read, each
            # resume queued one more revive, the header said Starting while
            # they ran, and its label showed only between them: on the Android
            # 17 AVD, 2026-11-27, it was never read (traced from the 1.10
            # run's logcat, 2026-11-29).
            if not in_front("MainActivity"):
                sh(f"am start -n {PKG}/.MainActivity")
            return False

        try:
            wait_for(asking, 90, "the header asking to allow this Wi-Fi")
        except TimeoutError:
            print(where_things_stood())  # before the finally below moves it on
            raise
        log_before = revive_log()
        # Tapped until Android asks: a tap at the first dump can be lost (#49),
        # and while the tap's revive runs the header says Starting instead.
        end = time.monotonic() + 40
        failed = None
        while not _questions():
            assert time.monotonic() < end, "the tap never put Android's question up" + (
                f" (the last look: {failed})" if failed else "")
            try:
                if on_screen(label):
                    tap(label)
                failed = None
            except DumpFailed as e:
                failed = e  # not read: the next round looks again
            time.sleep(1)
        asked = time.monotonic()
        _answer_questions(allow=True)
        answered_in = time.monotonic() - asked
        wait_for(recorder_answers, 45, "the recorder back after Allow")
        # The tap's revive looks for adbd for about 23 s from the question, and
        # an answer later than that is the next revive's. On the Android 13 AVD,
        # 2026-11-05, this check's own Allow took 33 s, the system starting a
        # dozen apps at the time, and the recorder was back 11 s after it.
        if answered_in > 23:
            return f"asked on a Wi-Fi not allowed; Allow took {answered_in:.0f} s, past the tap's revive, and the next had the recorder back"

        # That revive's own end: the first end line after its CYCLE. Revives
        # queued behind it end after it, under the revive lock. Written a
        # moment after the recorder answers (pushMode, standDown): on the 17
        # AVD, 2026-10-29, a read at once came before it.
        def tap_revive_end():
            text = revive_since(log_before)
            if "revive: Wireless debugging CYCLE" not in text:
                return None
            after = text[text.index("revive: Wireless debugging CYCLE"):]
            line = re.search(r"revive: recorder (?:up|down) \(connect \w+\)", after)
            return line.group(0) if line else None

        try:
            end_line = wait_for(tap_revive_end, 30, "")
        except TimeoutError:
            end_line = None
        assert end_line, "the tap's revive never switched Wireless debugging off and on, or never ended"
        assert end_line == "revive: recorder up (connect CONNECTED)", f"the tap's revive ended {end_line}"
        # Switched on by JemRec - a revive's from off, or the tap's - and off
        # again by the recorder once it is up (1.5).
        wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 15, "Wireless debugging off again after the start")
        return ("asked on a Wi-Fi not allowed; the tap put the question up, Allow had the recorder back by the "
                "tap's revive, and Wireless debugging off again after it")
    finally:
        if rule:
            quietly(su, f"iptables -D {rule}")
        try:
            _answer_questions(allow=True)
            # The allowance given back where the check did not: the three
            # checks after it start from it, and failed so after this one
            # (the Android 17 AVD, 2026-11-27).
            if not _wifi_allowed():
                allow_wifi()
            start_recorder()
        except Exception as e:  # not in place of whatever failed the check
            print(f"     (the recorder could not be started again afterwards: {e})")


def _tls_ports():
    """adbd's Wireless debugging ports as the kernel lists adbd's own
    listeners (not 5555): one while it is on, none while it is off. Another
    process's listener is not counted (review round 1)."""
    return sorted({int(p) for line in su("ss -ltnp").splitlines() if '"adbd"' in line
                   for p in re.findall(r"(?:\*|\[::\]):(\d+)\s", line) if int(p) != 5555})


def _look_over_wireless_debugging():
    """Wireless debugging on, the app's own connect over it (the debug op
    connect: AdbTransport.autoConnect) and its session closed: what a start
    or setup's check leaves in Android's mDNS cache. Port 5555 must be shut
    to the app already, or the connect could land there."""
    sh("settings put global adb_wifi_enabled 1")
    wait_for(lambda: global_setting("adb_wifi_enabled") == "1", 10, "Wireless debugging on")
    _answer_questions(allow=True)
    wait_for(_tls_ports, 15, "adbd's Wireless debugging port")
    # start_recorder's session on 5555 stays open, and with it the connect
    # would say "already connected" and look for nothing (review round 1).
    diag("disconnect")
    said = diag("connect")
    assert "diag[connect] connected" in said, f"the look before did not connect: {said}"
    diag("disconnect")


_MDNS_DROP = "OUTPUT -p udp --dport 5353 -j DROP"


def _mdns_off(dropped):
    """mDNS on the AVD dropped: UDP 5353 going out, IPv4 and IPv6 - adbd's
    announcements and Android's own queries alike, a multicast looped back
    to the phone itself included (it passes OUTPUT first). Each table is
    noted in [dropped] as its rule goes in, so the cleanup takes back exactly
    those (review round 1)."""
    for tables in ("iptables", "ip6tables"):
        su(f"{tables} -I {_MDNS_DROP}")
        dropped.append(tables)


def _mdns_on(dropped):
    for tables in dropped:
        quietly(su, f"{tables} -D {_MDNS_DROP}")


def mdns_silent():
    """Wireless debugging's port found with no mDNS answer to be had (1.9,
    #140): a look over Wireless debugging first, which leaves its port in
    Android's mDNS cache; then mDNS dropped on the AVD and Wireless debugging
    switched off and on - a new port nobody announces - with port 5555 shut
    to the app. Setup's connect, and Try again's, must land on adbd's new
    port, found by the loopback probe (the app's own line says so); then the
    recorder killed with Wireless debugging off, and the start - which
    switches it on, another new port - must have it back.

    What a phone met by chance (an old port from NsdService's cache, or adbd's
    announcement lost: tmp/issue-140/PLAN.md), made certain: on the Android 16
    AVD the cache gave the old port in one run and the live one in the next
    (2026-11-26), so a check that waited for it could pass on 1.8.1."""
    assert _wifi_allowed(), "the AVD's Wi-Fi is not allowed for Wireless debugging (set_up's allow_wifi)"
    start_recorder()
    uid = re.search(r"(?:userId|appId)=(\d+)", sh(f"dumpsys package {PKG}")).group(1)
    rule = f"OUTPUT -p tcp --dport 5555 -m owner --uid-owner {uid} -j REJECT"
    su(f"iptables -I {rule}")
    dropped = []
    try:
        _look_over_wireless_debugging()
        _mdns_off(dropped)
        before = _tls_ports()
        sh("settings put global adb_wifi_enabled 0")
        wait_for(lambda: not _tls_ports(), 15, "adbd's Wireless debugging port closed")
        sh("settings put global adb_wifi_enabled 1")
        wait_for(lambda: global_setting("adb_wifi_enabled") == "1", 10, "Wireless debugging on again")
        _answer_questions(allow=True)
        now = wait_for(_tls_ports, 15, "adbd's new Wireless debugging port")
        assert now != before, f"adbd kept its port {before}: nothing to test"
        said = diag("connect")
        line = next((l for l in log().splitlines() if "autoConnect: " in l), "")
        assert "diag[connect] connected" in said, f"setup's connect found nothing with mDNS silent: {line or said}"
        got = re.search(r"autoConnect: CONNECTED on (\d+)", line)
        assert got and int(got.group(1)) in now, f"connected on the wrong port, adbd is on {now}: {line}"
        assert "found by the probe" in line, f"with mDNS silent, found otherwise: {line}"
        diag("disconnect")

        # The start: Wireless debugging off, as JemRec leaves it, and the
        # recorder killed; the revive switches it on - a port nobody
        # announces - and must find it all the same.
        sh("settings put global adb_wifi_enabled 0")
        wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 10, "Wireless debugging off")
        log_before = revive_log()
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: daemon_pid() is None, 10, "the recorder gone")
        diag("check", wait=120)
        text = revive_since(log_before)
        assert "revive: recorder up (connect CONNECTED)" in text, \
            "the recorder did not come back with mDNS silent: " + " | ".join(text.splitlines()[-4:])
        return f"setup's connect on adbd's new port {got.group(1)} by the probe; the start brought the recorder back"
    finally:
        _mdns_on(dropped)
        quietly(diag, "disconnect")
        quietly(su, f"iptables -D {rule}")
        quietly(sh, "settings put global adb_wifi_enabled 0")
        start_recorder_after()


def wireless_between_starts():
    """Wireless debugging on only while JemRec starts its recorder (1.5,
    tmp/wd-off-between-starts/PLAN.md): port 5555 shut to the app, so that
    only Wireless debugging can start the recorder, on the AVD's Wi-Fi
    allowed (set_up's allow_wifi, read back here). The recorder killed with
    Wireless debugging off, as JemRec leaves it: the revive switches it on
    (TURN_ON), starts the recorder, and the recorder switches it off again -
    it reads 0 within 15 s, and the recorder keeps its process 10 s after,
    USB debugging keeping adbd up. On Android 12 and 13 the kill comes after
    15 s with nobody browsing mDNS, past NsdService's 10 s stop of mdnsd:
    the start's switch-on must announce adbd afresh and the app's held look
    find it (AdbTransport.holdMdns). Then Wireless debugging switched on from
    the shell - the user's, for a computer - and the recorder killed again:
    back, and the switch still on."""
    assert _wifi_allowed(), "the AVD's Wi-Fi is not allowed for Wireless debugging (set_up's allow_wifi)"
    sdk = int(sh("getprop ro.build.version.sdk").strip())
    start_recorder()
    uid = re.search(r"(?:userId|appId)=(\d+)", sh(f"dumpsys package {PKG}")).group(1)
    rule = f"OUTPUT -p tcp --dport 5555 -m owner --uid-owner {uid} -j REJECT"
    su(f"iptables -I {rule}")
    try:
        sh("settings put global adb_wifi_enabled 0")
        wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 10, "Wireless debugging off")
        diag("disconnect")
        if sdk <= 33:
            time.sleep(15)  # past NsdService's CLEANUP_DELAY_MS, nobody browsing
        log_before = revive_log()
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: daemon_pid() is None, 10, "the recorder gone")
        diag("check", wait=120)
        text = revive_since(log_before)
        assert "revive: Wireless debugging TURN_ON" in text, "the revive did not switch Wireless debugging on"
        assert "revive: recorder up (connect CONNECTED)" in text, "the recorder did not come back over Wireless debugging"
        wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 15, "Wireless debugging off again after the start")
        assert "revive: Wireless debugging off - the recorder says SWITCHED_OFF" in revive_since(log_before), \
            "the recorder was not the one to switch it off"
        assert "session: Wireless debugging off after a start - WIRELESS off" in \
            sh("cat /data/local/tmp/jemrec-capture.out"), "the recorder's own log does not say it"
        pid = daemon_pid()
        assert global_setting("adb_enabled") == "1", "USB debugging is off"
        time.sleep(10)
        assert daemon_pid() == pid and recorder_answers(), "the recorder went after Wireless debugging went off"

        # The user's: switched on by hand, and left on by the next start.
        sh("settings put global adb_wifi_enabled 1")
        wait_for(lambda: global_setting("adb_wifi_enabled") == "1", 10, "Wireless debugging on")
        _answer_questions(allow=True)
        log_user = revive_log()
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: daemon_pid() is None, 10, "the recorder gone")
        diag("check", wait=120)
        text = revive_since(log_user)
        assert "revive: recorder up (connect CONNECTED)" in text, "the recorder did not come back with the user's on"
        assert "revive: Wireless debugging LEAVE" in text, "the user's Wireless debugging was switched"
        assert "the recorder says" not in text, "the recorder was asked to switch the user's off"
        time.sleep(5)
        assert global_setting("adb_wifi_enabled") == "1", "the user's Wireless debugging went off"
        return (f"switched on for the start{' after 15 s with nobody browsing' if sdk <= 33 else ''}, "
                f"off again by the recorder, which kept its process (pid {pid}); the user's left on")
    finally:
        quietly(su, f"iptables -D {rule}")
        quietly(sh, "settings put global adb_wifi_enabled 0")
        start_recorder_after()


def users_wireless_hidden():
    """The user's Wireless debugging left on by a start that cannot read its
    switch (#244, 1.29.2, tmp/issue-244/PLAN.md). Android 17 QPR2 tells an app
    it is off, until the app has seen it change: so JemRec's process is ended
    first (`am kill`), as Android ends one for memory and a restart does -
    without it the 17 image tells the truth, and wireless_between_starts
    passed there with the fault in. The emulators before 17 do not hide it,
    and there the debug build does (hidesettings). Port 5555 shut to the app,
    so that only Wireless debugging starts the recorder. Off first, and the
    recorder and the process gone: no server found, so it is switched on, and
    off after the start, as on every phone - which leaves no earlier start's
    note of it as JemRec's either. Then on, from the shell, and both gone
    again: the start finds adbd's server, leaves the switch, and does not ask
    the recorder to switch it off. 1.29.1 switched it on as its own and it
    went off."""
    assert _wifi_allowed(), "the AVD's Wi-Fi is not allowed for Wireless debugging (set_up's allow_wifi)"
    hides = int(sh("getprop ro.build.version.sdk").strip()) >= 37
    start_recorder()
    uid = re.search(r"(?:userId|appId)=(\d+)", sh(f"dumpsys package {PKG}")).group(1)
    rule = f"OUTPUT -p tcp --dport 5555 -m owner --uid-owner {uid} -j REJECT"

    def started(what):
        """The recorder brought back by a process of JemRec's that has read
        nothing yet: what its revive logged."""
        diag("disconnect")
        log_before = revive_log()
        sh("input keyevent KEYCODE_HOME")
        time.sleep(2)
        app = sh(f"pidof {PKG}").strip()

        def ended():
            # Asked again while it works: `am kill` leaves one that is in use.
            sh(f"am kill {PKG}")
            return not app or sh(f"pidof {PKG}").strip() != app
        wait_for(ended, 20, "JemRec's process ended")
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: daemon_pid() is None, 10, "the recorder gone")
        diag("check", wait=120)
        text = revive_since(log_before)
        assert "revive: recorder up (connect CONNECTED)" in text, \
            f"{what}: the recorder did not come back over Wireless debugging: " + " | ".join(text.splitlines()[-4:])
        assert "revive: Wireless debugging cannot be read" in text, f"{what}: the switch was read: nothing was tested"
        return log_before

    su(f"iptables -I {rule}")
    try:
        if not hides:
            diag("hidesettings", "--ez", "wireless", "true")
        sh("settings put global adb_wifi_enabled 0")
        wait_for(lambda: global_setting("adb_wifi_enabled") == "0" and not _tls_ports(), 15, "Wireless debugging off")
        log_off = started("off")
        text = revive_since(log_off)
        assert "its server does not answer" in text, "a server was found with the switch off"
        assert "revive: Wireless debugging TURN_ON" in text, "the revive did not switch Wireless debugging on"
        wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 15, "Wireless debugging off again after the start")
        assert "revive: Wireless debugging off - the recorder says SWITCHED_OFF" in revive_since(log_off), \
            "the recorder was not the one to switch it off"
        # Its own words: a connect on 5555, shut to the app here, may say
        # "Connection refused".
        assert "Android refused Wireless debugging" not in revive_since(log_off), \
            "a switch that went on was taken for a refusal"

        sh("settings put global adb_wifi_enabled 1")
        wait_for(lambda: global_setting("adb_wifi_enabled") == "1", 10, "Wireless debugging on")
        _answer_questions(allow=True)
        wait_for(_tls_ports, 15, "adbd's Wireless debugging port")
        log_user = started("on")
        text = revive_since(log_user)
        assert "its server answers: it is on" in text, "the server of a switch that is on was not found"
        assert "revive: Wireless debugging LEAVE" in text, "the user's Wireless debugging was switched"
        time.sleep(6)
        assert "the recorder says" not in revive_since(log_user), "the recorder was asked to switch the user's off"
        assert global_setting("adb_wifi_enabled") == "1", "the user's Wireless debugging went off"
        return (f"hidden by {'Android' if hides else 'the debug build'}: off, switched on for the start and off again "
                "after; the user's found by adbd's server and left on")
    finally:
        quietly(su, f"iptables -D {rule}")
        if not hides:
            quietly(diag, "hidesettings", "--ez", "wireless", "false")
        quietly(sh, "settings put global adb_wifi_enabled 0")
        start_recorder_after()


def _last_usb_state():
    """The extras of the newest USB_STATE in Android's broadcast history, by
    its enqueue time - a dump may list a queue's records apart from another's
    (review round 1) - or "" where it has none left (the boot's, long gone:
    no data function in it)."""
    records = re.findall(r"act=android\.hardware\.usb\.action\.USB_STATE[^\n]*\n\s*extras: Bundle\[\{([^}]*)\}\]"
                         r"(?:(?!act=)[\s\S])*?enqueueClockTime=(\S+ \S+)",
                         sh("dumpsys activity broadcasts history"))
    return max(records, key=lambda r: r[1])[0] if records else ""


def usb_mode():
    """A USB mode chosen with the cable in, after the recorder's own cable
    watch (1.6, tmp/usb-mode-change/PLAN.md): Android's UsbDeviceManager sets
    the USB configuration to none first, init stops adbd, and the recorder,
    in adbd's cgroup, goes with it - the platform's own kill, made by `svc usb
    setFunctions` as Settings' chooser makes it (setCurrentFunctions), not
    by pkill as in cable. The emulator has no port for the recorder to see, so
    nothing but Android's USB_STATE tells JemRec. JemRec's process ended first
    (`am kill`), as Android ends one for memory: the broadcast starts it, its
    run watches and brings the recorder back over Wireless debugging - port
    5555 shut to the app, as in wireless_between_starts - and the recorder
    switches Wireless debugging off again after. The function is one the
    last USB_STATE did not name: Android sends none whose extras match the
    last (UsbDeviceManager.isUsbStateChanged), and the emulator's own reset
    back to adb is not broadcast (tmp/usb-mode-change/0a). Up to 1.5 nothing
    brought the recorder back here in 40 s on all four AVDs (2026-11-22).

    On Android 12 and 13 port 5555 stays open, and the run's revive comes
    over it: there the emulator's adbd, which always listens on 5555, starts
    mdnsd itself as it starts ("Setup mdns on port= 5555"), netd's mDNS side
    then finds it running when NsdService starts it ("Failed to start:
    Service already running"), and every app's search fails after
    (DNSServiceBrowse -65540) - Wireless debugging's announcement is found by
    no one (the 13 AVD, 2026-11-22). A phone's adbd listens on no port but
    with Start without Wi-Fi, whose port the revive then uses; and the S20
    (Android 13) was found again after its adbd restarted (ARCHITECTURE,
    "Unplugged from a computer")."""
    assert _wifi_allowed(), "the AVD's Wi-Fi is not allowed for Wireless debugging (set_up's allow_wifi)"
    shut = int(sh("getprop ro.build.version.sdk").strip()) > 33
    start_recorder()
    uid = re.search(r"(?:userId|appId)=(\d+)", sh(f"dumpsys package {PKG}")).group(1)
    rule = f"OUTPUT -p tcp --dport 5555 -m owner --uid-owner {uid} -j REJECT"
    if shut:
        su(f"iptables -I {rule}")
    try:
        sh("settings put global adb_wifi_enabled 0")
        wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 10, "Wireless debugging off")
        diag("disconnect")
        before = daemon_pid()
        log_before = revive_log()
        sh("input keyevent KEYCODE_HOME")
        time.sleep(2)
        app = sh(f"pidof {PKG}").strip()
        sh(f"am kill {PKG}")
        wait_for(lambda: sh(f"pidof {PKG}").strip() != app, 10, "JemRec's process ended")
        function = "ptp" if "mtp=true" in _last_usb_state() else "mtp"
        try:
            adb("shell", f"svc usb setFunctions {function}", timeout=20)
        except subprocess.TimeoutExpired:
            pass  # adbd going away under the command is the point
        adb("wait-for-device", timeout=60)
        wait_for(adb_ready, 60, "adb back after the change")
        assert daemon_pid() != before, f"setFunctions {function} left the recorder up: nothing was tested"
        began = time.monotonic()
        wait_for(lambda: daemon_pid() not in (None, before) and recorder_answers(), 40,
                 "the recorder back after the USB mode change")
        took = time.monotonic() - began
        text = revive_since(log_before)
        assert "cable: USB state changed; watching" in text, "the change did not wake JemRec's run"
        # The run notes it once the recorder's off is asked, a moment after
        # the recorder answers (the 16 and 17 AVDs, 2026-11-22: 0.3 s).
        wait_for(lambda: "cable: back (attempt" in revive_since(log_before), 15, "the run's own revive")
        text = revive_since(log_before)
        if shut:
            assert "revive: recorder up (connect CONNECTED)" in text, "the recorder did not come back over Wireless debugging"
        wait_for(lambda: global_setting("adb_wifi_enabled") == "0", 15, "Wireless debugging off again after the start")
        assert "revive: Wireless debugging off - the recorder says SWITCHED_OFF" in revive_since(log_before), \
            "the recorder was not the one to switch it off"
        return (f"setFunctions {function}: the recorder killed with adbd, back {took:.0f} s after adb was, "
                f"{'over Wireless debugging' if shut else 'over port 5555'}, Wireless debugging off again after")
    finally:
        if shut:
            quietly(su, f"iptables -D {rule}")
        quietly(sh, "settings put global adb_wifi_enabled 0")
        # Charging alone again, as before the check: left after the function
        # set here, every lock with a PIN later restarted adbd
        # (usb_charging_only).
        quietly(usb_charging_only)
        start_recorder_after()



LOCK_PIN = "1234"


def usb_default(functions=""):
    """Developer options' Default USB configuration set as Settings sets it
    (`svc usb setScreenUnlockedFunctions`, empty for No data transfer), in an
    adb call of its own: the change can restart adbd under the shell that
    runs it, which cut the commands after it in one call (2026-11-23)."""
    try:
        adb("shell", f"svc usb setScreenUnlockedFunctions {functions}".strip(), timeout=15)
    except subprocess.TimeoutExpired:
        pass  # adbd going away under the command is the point
    adb("wait-for-device", timeout=60)
    wait_for(adb_ready, 60, "adb back after the USB default's change")


def usb_charging_only():
    """The current USB functions set to charging alone as Settings' chooser
    sets them (`svc usb setFunctions`, no function), in an adb call of its
    own, as usb_default's - which restarts adbd, and the recorder in its
    cgroup, once. After a data function, every lock with a PIN restarted
    them until then: AOSP's UsbDeviceManager sets none at a lock without a
    cable (MSG_UPDATE_SCREEN_LOCK), and a change of "USB data unlocked"
    forces the restart (setEnabledFunctions). The emulator cannot apply MTP
    or PTP and falls back to none at once (Failsafe 1, which leaves that
    flag set), so `svc usb getFunctions` says none either way: no reading
    tells the flag, and this is set whatever it says. On the Android 14 AVD,
    2026-12-01: a PIN lock on a fresh boot kept adbd; after setFunctions
    mtp the next one restarted it; after setFunctions mtp and this, two
    locks kept it. usb_mode left it so, and ask_button's lock ended the
    recorder on the 13, 14, 15 and 17 AVDs that day, where no
    usb_default_lock ran between. Shizuku's users met the lock's restart on
    phones: its #277, solved by USB "charging only"."""
    old = adb("shell", "pidof adbd", timeout=15).strip()
    try:
        adb("shell", "svc usb setFunctions", timeout=15)
    except subprocess.TimeoutExpired:
        pass  # adbd going away under the command is the point
    adb("wait-for-device", timeout=60)

    def restarted():
        # adb may return before adbd goes down: its new process waited for,
        # so a recorder started next is not the restart's (review round 1).
        try:
            now = adb("shell", "pidof adbd", timeout=10).strip()
        except Exception:  # noqa: BLE001 - adbd going down under it
            return False
        return bool(now) and now != old and adb_ready()

    try:
        wait_for(restarted, 15, "")
    except TimeoutError:
        print("     (adbd kept its process across the USB functions' change)")
    wait_for(adb_ready, 60, "adb back after the USB functions' change")


def usb_default_now():
    """The Default USB configuration as Android dumps it - no line for none."""
    m = re.search(r"screen_unlocked_functions=([A-Z_,]+)", sh("dumpsys usb"))
    return m.group(1) if m else "none"


def usb_locked(locked=True):
    """Whether Android's USB service takes the phone for locked - only with a
    secure lock (UsbDeviceManager.onKeyguardStateChanged) - and so switches
    the USB functions."""
    return f"screen_locked={'true' if locked else 'false'}" in sh("dumpsys usb")


def lock_now():
    """The power key, as a person locks the phone - only with the screen on,
    where it puts it off - and the PIN lock screen up."""
    if "mWakefulness=Awake" in sh("dumpsys power | grep -m1 mWakefulness="):
        sh("input keyevent KEYCODE_POWER")
    adb("wait-for-device", timeout=60)
    wait_for(adb_ready, 60, "adb back after the lock")
    wait_for(usb_locked, 15, "Android to take the phone for locked")


def unlock_now():
    """The phone woken and the PIN typed, as a person unlocks it."""
    sh("input keyevent KEYCODE_WAKEUP")
    time.sleep(1)
    sh("wm dismiss-keyguard")
    time.sleep(1)
    sh(f"input text {LOCK_PIN}")
    sh("input keyevent KEYCODE_ENTER")
    adb("wait-for-device", timeout=60)
    wait_for(adb_ready, 60, "adb back after the unlock")
    wait_for(lambda: usb_locked(False), 15, "Android to take the phone for unlocked")


BUTTON_WINDOW = "JemRecButton"  # CallButtonWindow.TITLE


def button_up():
    """Ask first's button over the call (CallButtonWindow): its window's
    bounds, or None with none drawn on the screen - Android keeps one hidden
    by the lock screen, not drawn."""
    window = re.search(rf"Window #\d+ Window\{{\w+ u0 {BUTTON_WINDOW}\}}:(.*?)(?=\n  Window #|\Z)",
                       sh("dumpsys window windows"), re.S)
    if not window or "isOnScreen=true" not in window.group(1) or "isVisible=true" not in window.group(1):
        return None
    # "mFrame" on Android 12, "frame" since.
    at = re.search(r"(?:\bframe|mFrame)=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", window.group(1))
    return tuple(int(v) for v in at.groups())


def question_banners():
    """How many times Ask first's question came up as a banner since the
    event log was cleared, as SystemUI logs every one (HeadsUpManager's
    sysui_heads_up_status, key and 1; the same on Android 12 to 17 and the
    Honor). Not from a dump of the screen: that is the call's own window,
    the banner up or not (2026-11-25, on all four AVDs)."""
    return len(re.findall(rf"sysui_heads_up_status: \[0\|{re.escape(PKG)}\|3\|[^\]]*,1\]", sh("logcat -b events -d")))


def escalation_refused():
    """Android 14's first release refusing SystemUI's own start of the
    question's window as the screen goes off. SystemUI turns a banner with a
    full-screen intent into its window then (CentralSurfacesImpl
    maybeEscalateHeadsUp), and on android14-release sends it without the
    opt-in Android 14 asks of a sender for background starts: Android blocks
    it ("Without BAL hardening this activity start would be allowed!").
    Fixed in 14 QPR1, AOSP commit 17f7c255 "Opt in systemui for BAL"
    (2023-06-24, from android-14.0.0_r16); the 14 AVD's image is
    UE1A.230829.050, before it (2026-11-30). Nothing JemRec can do: the
    exemptions left are the creating app's own, a visible window or the
    overlay permission - the one this step takes back. Known on Android 14
    only: anywhere else such a refusal fails the check."""
    if int(sh("getprop ro.build.version.sdk").strip()) != 34:
        return False
    # ActivityTaskManager's own line, not JemRec's: log() reads JemRec's and
    # the recorder's tags alone (review round 1 of 1.13.3).
    return refusal_in(adb("logcat", "-d", "-s", "ActivityTaskManager:W"))


def refusal_in(activity_log):
    """Whether [activity_log], ActivityTaskManager's own log - Android's
    words, not JemRec's - has Android refusing SystemUI's start of JemRec's
    question window from the background."""
    return re.search(r"Background activity launch blocked \[callingPackage: com\.jemcik\.jemrec;[^\n]*"
                     r"realCallingPackage: com\.android\.systemui;[^\n]*cmp=com\.jemcik\.jemrec/\.RecordPromptActivity",
                     activity_log) is not None


def question_posted():
    """Whether the question is there at all, in the shade or over the call:
    a record of now's (those gone are in the same dump, archived, but not as
    one)."""
    return re.search(rf"NotificationRecord\(.*pkg={PKG} .*id=3 ", sh("dumpsys notification --noredact")) is not None


def drag(x, y, down, steps=6):
    """A finger's drag from (x, y) [down] px down (up, if negative), each
    move at a place given, then still for 200 ms and a move at the same
    place before the release: no fling. A movement more than 40 ms after
    the last one starts every velocity tracker afresh (Android's
    addMovement, ASSUME_POINTER_STOPPED_TIME, android12-release on;
    Compose's AssumePointerMoveStoppedMilliseconds), and the gaps between
    the moves themselves are not known (review r11i, M1; r11j, N1).
    Not `input swipe`: it places its moves by the clock, and like `input
    motionevent` waits for each event to be handled
    (INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH), so an app that stalled a
    second gave Ask first's button its press, one move of 17 px and the
    release 600 ms on - under the touch slop, no drag (ask_button on the
    Android 14 AVD, 2026-12-09; InputShellCommand's sendSwipe,
    android14-release). In a list of Android's own views the same could be
    a tap on the row under the press (review r11h, L4; read, not produced).
    `input motionevent` is there from Android 12 on (android12-release)."""
    end = y + down
    sh("; ".join([f"input motionevent DOWN {x} {y}"]
                 + [f"input motionevent MOVE {x} {y + down * i // steps}" for i in range(1, steps + 1)]
                 + ["sleep 0.2", f"input motionevent MOVE {x} {end}", f"input motionevent UP {x} {end}"]))


def tap_button(cross=False):
    """Record on the button, or its cross: as tall as it is, the cross is the
    last of it, Record the first."""
    x1, y1, x2, y2 = wait_for(button_up, 10, "the button over the call")
    tall = y2 - y1
    sh(f"input tap {x2 - tall // 2 if cross else x1 + tall} {(y1 + y2) // 2}")


def answer_locked():
    """A call ringing on a locked phone answered with the call key, pressed
    until telephony says so: a press before the call's screen is up does
    nothing, as hang_up's. One press was not enough on the Android 16 AVD
    (2026-11-24, usb_default_lock's and ask_button's, a run apart)."""
    for _ in range(5):
        answer_ring("the locked call")
        try:
            return wait_for(lambda: "mCallState=2" in sh("dumpsys telephony.registry | grep -m1 mCallState="), 4, "")
        except TimeoutError:
            pass
    raise RuntimeError("the locked call would not be answered")


def lock_screen():
    """The phone woken and locked by its power key, whatever it was doing,
    until Android says the lock screen is up. lock_now()'s word is the USB
    service's, which once did not come within 15 s, for a phone asleep since
    the call before (the Android 16 AVD, 2026-11-24; inferred)."""
    sh("input keyevent KEYCODE_WAKEUP")
    time.sleep(1)
    sh("input keyevent KEYCODE_POWER")
    wait_for(lambda: re.search(r"\bshowing=true", sh("dumpsys window policy")), 15, "the lock screen")


def unlock_screen():
    """The phone woken and its PIN typed, until the lock screen is gone; a
    phone not locked is left as it is."""
    sh("input keyevent KEYCODE_WAKEUP")
    time.sleep(1)

    def gone():
        if not re.search(r"\bshowing=true", sh("dumpsys window policy")):
            return True
        sh("wm dismiss-keyguard")
        time.sleep(1)
        sh(f"input text {LOCK_PIN}")
        sh("input keyevent KEYCODE_ENTER")
        time.sleep(1)
        return False
    wait_for(gone, 20, "the lock screen gone")


def in_front(activity):
    """Whether [activity] is the one resumed: "topResumedActivity=" since
    Android 13, "ResumedActivity: " on 12 (its AVD, 2026-11-24)."""
    return re.search(rf"esumedActivity[=:].*{activity}", sh("dumpsys activity activities")) is not None


def ask_button():
    """Ask first's question and its ways to say Record (1.8,
    tmp/ask-first-button/PLAN.md), asked for by a Galaxy A17's owner whose
    phone's pop-ups go by themselves. The button over the call, "display over
    other apps" allowed by the recorder: over the call's screen, dragged and
    kept there, Record recording the call (exact); its cross a Not now, after
    which Record on the call's own notification still records; over a call
    answered on a PIN-locked phone, and not on the lock screen itself; the
    question in the shade and no banner while it is up, unlocked and locked
    (the Honor's owner, 2026-11-25: both were a clutter); not shown once the
    permission is taken back, the question then a banner that stays, which
    the power key makes a window over the call's screen - a tap outside its
    dialog gives the call's back. On Android 14's first release Android
    refuses SystemUI that window (escalation_refused): there the refusal is
    read from Android's log, and the question must still be posted. The PIN,
    the permission and the mode put back after."""
    lock_was_off = sh("locksettings get-disabled").strip() == "true"
    said = []

    def no_banner():
        """The question waits in the shade, two seconds after it was asked:
        a banner of the ordinary kind came with the button at first."""
        time.sleep(2)
        assert question_banners() == 0, "a banner over the call, the button up"
        assert question_posted(), "no question in the shade, the button up"

    def asked_out(button=True):
        """A call placed and answered, asked about."""
        sh("logcat -c")
        sh("logcat -b events -c")
        sh(f"am start -a android.intent.action.CALL -d tel:{STRANGER_OUT}")
        wait_log(r"asking whether to record", 20, "Ask first to ask")
        if button:
            wait_for(button_up, 10, "the button over the call")
            no_banner()
        time.sleep(1)
        adb("emu", "gsm", "accept", STRANGER_OUT)
        time.sleep(2)

    set_prefs(recording_mode="ON_DEMAND")
    start_recorder()
    try:
        set_prefs(call_button_place=None)
        got = diag("callbutton", "--ez", "on", "true")
        assert "recorder true, allowed true" in got, got
        sh("input keyevent KEYCODE_HOME")

        asked_out()
        x1, y1, x2, y2 = button_up()
        drag((x1 + x2) // 2, (y1 + y2) // 2, 300)
        moved = wait_for(lambda: (button_up() or (0, y1))[1] - y1 > 200 and button_up(), 5, "the button to be dragged")
        assert count(r"on-demand recording started") == 0, "a drag was taken for Record"
        tap_button()
        wait_log(r"monitor: on-demand recording started", 15, "the button's Record")
        wait_for(lambda: button_up() is None, 10, "the button to go, the call being recorded")
        time.sleep(4)
        hang_up()
        _, seconds, _ = saved()
        assert seconds > 4, f"{seconds:.1f} s of a call recorded for more than 4"
        said.append(f"dragged {moved[1] - y1} px and kept, Record recorded {seconds:.1f} s")

        asked_out()
        assert abs(button_up()[1] - moved[1]) < 4, f"the button not where it was left: {button_up()} for {moved}"
        tap_button(cross=True)
        wait_log(r"monitor: user declined to record this call", 10, "the cross to say Not now")
        wait_for(lambda: button_up() is None, 10, "the button to go after Not now")
        got = diag("pressaction", "--es", "title", "'Not recording this call'", "--es", "action", "Record")
        assert "pressed Record" in got, got
        wait_log(r"monitor: on-demand recording started", 15, "the call's own notification's Record")
        time.sleep(4)
        hang_up()
        saved()
        said.append("after Not now the call's notification's Record recorded")

        sh("locksettings set-disabled false")
        assert "Pin set" in sh(f"locksettings set-pin {LOCK_PIN}"), "the PIN was not set"
        lock_screen()
        sh("logcat -c")
        sh("logcat -b events -c")
        adb("emu", "gsm", "call", STRANGER_IN)
        wait_log(r"callwatch: ringing", 15, "the call to ring")
        time.sleep(3)
        assert button_up() is None, "the button over a call nobody has answered"
        answer_locked()
        wait_for(button_up, 15, "the button over the locked call's screen")
        no_banner()
        sh("input keyevent KEYCODE_HOME")
        wait_for(lambda: button_up() is None, 10, "the button hidden on the lock screen itself")
        adb("emu", "gsm", "cancel", STRANGER_IN)
        wait_for(phone_idle, 10, "the locked call to end")
        wait_for(lambda: button_up() is None, 10, "the button to go with the call")
        said.append("shown over a PIN-locked call's screen, hidden on the lock screen, and no banner with it")

        # The permission taken back on Android's page: the question as it was.
        sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW deny")
        sh("logcat -c")
        sh("logcat -b events -c")
        lock_screen()
        adb("emu", "gsm", "call", STRANGER_IN)
        wait_log(r"callwatch: ringing", 15, "the call to ring")
        time.sleep(3)
        answer_locked()
        wait_log(r"asking whether to record", 15, "Ask first to ask without the button")
        time.sleep(2)
        assert button_up() is None, "the button shown with its permission taken back"
        wait_for(lambda: in_front("InCallActivity"), 10, "the call's own screen in front")
        wait_for(question_banners, 10, "the question a banner over it, without the button")
        sh("input keyevent KEYCODE_SLEEP")
        time.sleep(3)
        sh("input keyevent KEYCODE_WAKEUP")
        try:
            wait_for(lambda: in_front("RecordPromptActivity") or escalation_refused(), 10,
                     "the question's window, the screen put off under its banner")
        except TimeoutError:
            # Refused where Android should not refuse it: said as such, not
            # as a wait that ran out (review round 2 of 1.13.3).
            if refusal_in(adb("logcat", "-d", "-s", "ActivityTaskManager:W")):
                raise AssertionError("Android refused the question's window as a background start "
                                     "(Background activity launch blocked), not on Android 14's first release") from None
            raise
        if not in_front("RecordPromptActivity"):
            # Android 14's first release (escalation_refused): the window
            # cannot open, and the question must wait to be answered.
            assert question_posted(), "the question gone once Android refused its window"
            said.append("with the permission taken back, Android 14's first release refused SystemUI's start of "
                        "the question's window (fixed in 14 QPR1); the question still posted")
        else:
            time.sleep(1)
            width = int(re.search(r"(\d+)x\d+", sh("wm size")).group(1))
            sh(f"input tap {width // 2} 300")
            wait_for(lambda: in_front("InCallActivity"), 10,
                     "the call's screen back, the question's dialog closed by a tap outside it")
            assert count(r"user declined") == 0 and count(r"on-demand recording started") == 0, \
                "a tap outside the dialog was taken for an answer"
            said.append("with the permission taken back the question's window is a dialog a tap outside closes")
        adb("emu", "gsm", "cancel", STRANGER_IN)
        wait_for(phone_idle, 10, "the call to end")

        # Allowed again by the recorder, over the denial, and taken back by it.
        got = diag("callbutton", "--ez", "on", "true")
        assert "recorder true, allowed true" in got, got
        got = diag("callbutton", "--ez", "on", "false")
        assert "recorder true, allowed false" in got, got
        said.append("allowed again and taken back by the recorder")
        return "; ".join(said)
    finally:
        quietly(no_call_left)
        # Unlocked with its PIN before the PIN goes: cleared under the lock
        # screen, the Android 12 AVD went on asking for it, and the three
        # checks after this one that tap through Settings found its keypad
        # (2026-11-24; each passed on a fresh boot).
        quietly(unlock_screen)
        quietly(sh, f"locksettings clear --old {LOCK_PIN}")
        if lock_was_off:
            quietly(sh, "locksettings set-disabled true")
        quietly(diag, "callbutton", "--ez", "on", "false")
        quietly(sh, f"appops set {PKG} SYSTEM_ALERT_WINDOW default")
        quietly(set_prefs, recording_mode="AUTOMATIC", call_button=None, call_button_place=None)
        # Its PIN lock can end the recorder (usb_charging_only): left down, the
        # checks after it that start none found no recorder - opus_valid's
        # call on the Android 13 AVD, 2026-12-01, where new_messengers, next,
        # had nothing to do before Android 14.
        start_recorder_after()


def usb_default_lock():
    """A screen lock with a data mode as the Default USB configuration (1.7,
    #131, tmp/issue-131/PLAN.md). With a PIN and no cable, AOSP's
    UsbDeviceManager switches the USB functions to charging at every lock and
    back to the default at every unlock ("We are unlocked when the keyguard
    is down or non-secure", MSG_UPDATE_SCREEN_LOCK); with File transfer as
    the default each switch restarts adbd, and the recorder, in adbd's
    cgroup, goes with it - and Android sends no USB_STATE for either, so
    1.6's watch never runs. On the Android 12, 16 and 17 AVDs, 2026-11-23,
    on 1.6: the recorder gone 5 s after the lock and still down 60 s on; a
    lock 5 s into a call saved 5.64 s of a 15.80 s call.

    Here: the kill made first, so the check is seen to see it; then home's
    card (UsbDefault, the recorder's answer and a secure lock); its Set to No
    data transfer, which has the recorder write none and queues the
    USB-state watch, as the write itself restarts adbd here; and then what
    the card is for - locks that keep the recorder, a call while locked and
    a lock during a call recorded whole (exact). The PIN, the lock screen's
    switch and the default put back after, each in an adb call of its own."""
    lock_was_off = sh("locksettings get-disabled").strip() == "true"
    said = []
    start_recorder()
    log_start = revive_log()
    try:
        sh("locksettings set-disabled false")
        assert "Pin set" in sh(f"locksettings set-pin {LOCK_PIN}"), "the PIN was not set"
        usb_default("mtp")
        assert usb_default_now() == "MTP", f"the default reads {usb_default_now()}, not MTP"
        # The change itself can end the recorder (a mode change, 1.6's watch
        # brings it back); opened, JemRec starts it in any case.
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(recorder_answers, 60, "the recorder up with File transfer as the default", step=1)

        # The kill the card is about, first: no check can pass that does not
        # see it.
        before = daemon_pid()
        sh("input keyevent KEYCODE_HOME")
        lock_now()
        wait_for(lambda: daemon_pid() != before or not recorder_answers(), 15, "the lock to end the recorder")
        said.append("the lock ended the recorder")
        unlock_now()

        # Home's card, once a reading has the recorder's answer: opened again
        # until it lands (the open starts the recorder, the reading asks it).
        def card(shown):
            if on_screen("Locking your phone stops the recorder") == shown:
                return True
            sh(f"am start -n {PKG}/.MainActivity")
            return False

        wait_for(lambda: card(True), 60, "home's card about the USB default", step=3)
        assert on_screen("Not now"), "the card has no Not now"
        wait_for(recorder_answers, 30, "the recorder up under the card", step=1)

        # Its button: the recorder writes none after it answers, and is
        # brought back by the watch the tap queues.
        before = daemon_pid()
        sh("logcat -c")
        log_before = revive_log()
        tapped = time.monotonic()
        assert tap("Set to No data transfer"), "the card's button is not on screen"
        wait_for(lambda: usb_default_now() == "none", 20, "the default none after the tap", step=1)
        wait_for(lambda: daemon_pid() not in (None, before) and recorder_answers(), 40,
                 "the recorder back after the tap", step=1)
        took = time.monotonic() - tapped
        assert "cable: USB state changed; watching" in revive_since(log_before), "the tap queued no USB-state watch"
        # Logged before the write: the write can end the recorder at once.
        assert "usb: Default USB configuration asked (1) - USB setting" in log(), "the recorder did not take the set"
        wait_for(lambda: card(False), 30, "the card gone once the default is none", step=3)
        said.append(f"the tap: none, the recorder back {took:.0f} s after")

        # What it is for.
        kept = daemon_pid()
        for _ in range(2):
            lock_now()
            unlock_now()
        assert daemon_pid() == kept and recorder_answers(), f"a lock ended the recorder ({kept} -> {daemon_pid()})"
        said.append("two locks and unlocks kept it")
        sh("input keyevent KEYCODE_HOME")
        lock_now()

        def call(lock_during):
            """An incoming call answered, [lock_during] it locked 3 s in,
            and ended by the caller - the network's end, as a key may do
            nothing on a locked phone."""
            sh("logcat -c")
            rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
            adb("emu", "gsm", "call", STRANGER_IN)
            wait_more(r"callwatch: ringing", rings, 15, "the call to ring")
            time.sleep(2)
            answer_locked()
            wait_more(r"off-hook \(", answers, 15, "the call to be answered")
            time.sleep(3)
            if lock_during:
                lock_now()
            time.sleep(5)
            adb("emu", "gsm", "cancel", STRANGER_IN)
            wait_for(phone_idle, 15, "the call to end")
            return exact("_in_")

        said.append(f"a call while locked: {call(lock_during=False)}")
        unlock_now()
        past_recent_end()  # no early skip within 10 s of the last call's end (rules)
        said.append(f"a lock during a call: {call(lock_during=True)}")
        assert daemon_pid() == kept, f"the lock during the call ended the recorder ({kept} -> {daemon_pid()})"
        # The guard after an off must not blame the off for a USB change: a
        # lock, an unlock and the default set restart adbd. Before 1.7 one
        # loss was noted for good, and it tripped on all four AVDs in this
        # check's lock and unlock (2026-11-23). Now none is counted here -
        # adbd runs again - and none is kept.
        # Each line read as `"..." in l`, which LogLinesTest reads: in a
        # tuple they went unread, and a reworded one passed whatever the
        # app did (review r11d, L1).
        guard = [l for l in revive_since(log_start).splitlines()
                 if "it stays on on this phone from now" in l
                 or "a second in a row keeps it on here" in l
                 or "on this phone it keeps adbd up" in l]
        assert not guard, f"the guard blamed the off: {guard[0]}"
        spared = len(re.findall(r"not its doing", revive_since(log_start)))
        said.append(f"{spared} losses not blamed on the off")
        return "; ".join(said)
    finally:
        quietly(no_call_left)
        # Unlocked with the PIN, not the PIN cleared under a locked phone: on
        # Android 12 that left the keyguard up for good, `wm dismiss-keyguard`
        # and all, with Android's USB service still taking the phone for
        # locked - and the checks after it, newest_version, folder_lost and
        # killed_mid_save, found the lock screen where Settings' gear should
        # be (2026-11-23). On 13, 16 and 17 the same cleared without it.
        if quietly(usb_locked):
            quietly(unlock_now)
        quietly(sh, "input keyevent KEYCODE_WAKEUP")
        quietly(sh, f"locksettings clear --old {LOCK_PIN}")
        if lock_was_off:
            quietly(sh, "locksettings set-disabled true")
        quietly(sh, "wm dismiss-keyguard")
        if quietly(usb_default_now) != "none":
            quietly(usb_default)
        start_recorder_after()

def wifi_on(on):
    sh(f"cmd wifi set-wifi-enabled {'enabled' if on else 'disabled'}")


def wait_wifi_off():
    wait_for(lambda: "Wi-Fi is disabled" in sh("dumpsys wifi | grep -m1 'Wi-Fi is'"), 20, "Wi-Fi off")


def wait_wifi_connected(timeout=60, what="Wi-Fi connected"):
    wait_for(lambda: 'connected to "' in sh("cmd wifi status"), timeout, what)


def ogg_problem(path):
    """What is wrong with the Ogg Opus file at [path] on the device, by RFC
    7845 and RFC 3533 - held to JemRec's own writing, stricter than the RFC:
    no end trimming, no start past 0 - or None: every page's CRC (RFC 3533); each audio page's position
    the 48 kHz samples of every
    packet ended on it and before (from each packet's TOC, RFC 6716 3.1), -1
    on a page where none ends, the stream's last page - and only it - marked
    its end; and, libopusfile's reason to refuse a file, a first audio page
    whose position is less than what plays on it (4.5). And the stream's
    frame (RFC 3533 6; RFC 7845 3): one serial number, the pages numbered on
    from 0 without a gap - how a lost page is told - the first alone marked
    the stream's start, a page marked as carrying a packet on exactly when
    the page before ended mid-packet, OpusHead alone on the first page, and
    OpusTags ending its page, the audio beginning on a new one (review,
    2026-11-18). Read here without the app's code."""
    data = adb("exec-out", f"cat '{path}'", text=False)
    pages, at = [], 0
    while at + 27 <= len(data) and data[at:at + 4] == b"OggS":
        segments = data[at + 26]
        lacing = data[at + 27:at + 27 + segments]
        body = at + 27 + segments
        pages.append((data[at + 5], int.from_bytes(data[at + 6:at + 14], "little", signed=True), lacing, body))
        at = body + sum(lacing)
    if at != len(data) or len(pages) < 3:
        return f"not whole Ogg pages ({len(pages)} read, {len(data) - at} bytes over)"
    # The frame, from each page's header: its start is its body less its
    # 27 bytes and lacing.
    serials, carried = set(), False
    for n, (flags, _, lacing, body) in enumerate(pages):
        head = body - len(lacing) - 27
        serials.add(int.from_bytes(data[head + 14:head + 18], "little"))
        sequence = int.from_bytes(data[head + 18:head + 22], "little")
        if sequence != n:
            return f"page {n} is numbered {sequence}"
        if bool(flags & 2) != (n == 0):
            return f"page {n} {'is' if flags & 2 else 'is not'} marked the stream's start"
        if bool(flags & 1) != carried:
            return f"page {n} {'says' if flags & 1 else 'does not say'} it carries a packet on"
        carried = len(lacing) > 0 and lacing[-1] == 255
    if len(serials) != 1:
        return f"{len(serials)} serial numbers in one stream"
    head0 = pages[0]
    if len(head0[2]) != 1 or data[head0[3]:head0[3] + 8] != b"OpusHead":
        return "the first page is not OpusHead alone"
    # Each page's CRC (RFC 3533), worked out here: the pass over older
    # recordings rewrites their page headers in place (review, 2026-11-18).
    broken = [n for n, (_, _, _, ok) in enumerate(ogg_pages(data)) if not ok]
    if broken:
        return f"page {broken[0]} of {len(pages)} fails its CRC ({len(broken)} in all)"
    packets, total, partial, first_end, first_plays = 0, 0, b"", None, 0
    tags_ended_on = None
    for n, (flags, position, lacing, body) in enumerate(pages):
        off, ended = body, False
        for lace in lacing:
            if tags_ended_on == n:
                return f"page {n}: audio on OpusTags' page - RFC 7845 3 begins it on a new one"
            partial += data[off:off + lace]
            off += lace
            if lace == 255:
                continue
            packets += 1
            if packets == 2:
                tags_ended_on = n
            if packets > 2:  # after OpusHead and OpusTags
                # Said, not an IndexError of this reader's: 122 empty
                # packets ended one on the Android 17 AVD, 2026-12-01, and
                # opus_valid failed with "index out of range".
                if not partial:
                    return f"page {n}: packet {packets} is empty - RFC 6716 3.4 [R1]: at least one byte"
                if partial[0] & 3 == 3 and len(partial) < 2:
                    return f"page {n}: packet {packets} is code 3 without its frame count - RFC 6716 3.4 [R6], [R7]"
                toc = partial[0]
                frames = 1 if toc & 3 == 0 else 2 if toc & 3 in (1, 2) else partial[1] & 0x3F
                config = toc >> 3
                units = [4, 8, 16, 24][config & 3] if config < 12 else [4, 8][config & 1] if config < 16 else [1, 2, 4, 8][config & 3]
                if frames == 0 or frames * units > 48:
                    return (f"page {n}: packet {packets} is code 3 with {frames} frames - RFC 6716 3.4 [R5]: at least "
                            "one, and 120 ms at most")
                total += frames * units * 120
                if first_end is None:
                    first_plays += frames * units * 120
                ended = True
            partial = b""
        if packets <= 2 and position != 0:
            return f"page {n}, a header's, says {position}: RFC 7845 4 has a header page at 0"
        if packets > 2:
            want = total if ended else -1
            if position != want:
                return f"page {n} says {position}, its packets end at {want}"
            if ended and first_end is None:
                first_end = position
        if bool(flags & 4) != (n == len(pages) - 1):
            return f"page {n} of {len(pages)} {'is' if flags & 4 else 'is not'} marked the stream's end"
    if first_end is not None and first_end < first_plays:
        return f"its first audio page ends at {first_end}, less than the {first_plays} on it"
    return None


def muxer_paged_recording(packets=100):
    """An Ogg Opus recording paged as Android's muxer paged every one before
    1.2: each page's position where its packet starts, not ends, and no page
    marked the stream's end - for the pass over older recordings to mend.
    Its audio packets are 20 ms CELT frames (TOC 0xF8) of nothing: the pass
    reads only their TOC."""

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
        head = (b"OggS" + bytes([0, flags]) + struct.pack("<q", position) + struct.pack("<I", 0x4A524543)
                + struct.pack("<I", sequence) + b"\0\0\0\0" + bytes([len(lacing)]) + lacing)
        whole = bytearray(head + packet)
        whole[22:26] = struct.pack("<I", crc(bytes(whole)))
        return bytes(whole)

    opus_head = b"OpusHead" + bytes([1, 2]) + struct.pack("<H", 312) + struct.pack("<I", 48000) + b"\0\0\0"
    opus_tags = b"OpusTags" + struct.pack("<I", 6) + b"JemRec" + struct.pack("<I", 0)
    pages = [page(2, 0, 0, opus_head), page(0, 0, 1, opus_tags)]
    for n in range(packets):
        pages.append(page(0, n * 960, n + 2, bytes([0xF8]) + bytes(10)))
    return b"".join(pages)


def opus_valid():
    """A call's recording is a valid Ogg Opus stream by RFC 7845 and RFC 3533
    (ogg_problem: its page positions where its packets end, its last page
    marked, the stream's frame) - which Android's muxer wrote neither of - and
    the pass over recordings saved before 1.2 (OldRecordingPages, the debug
    build's oldpages) mends one: a recording paged as the muxer paged them,
    planted as the app's own and deleted after, and leaves every one this
    install may write - not empty - so too. Saved with the muxer's, libopusfile
    would refuse them (read in its source), and Android's own decoder cut 6.5
    ms out 13.5 ms in (OggPages)."""
    sh("logcat -c")
    dial(CONTACT, ring_s=2, talk_s=5)
    _, _, name = saved()
    wrong = ogg_problem(f"{RECORDINGS}/{name}")
    assert wrong is None, f"the new recording {name}: {wrong}"
    # One paged as the muxer paged them, planted as the app's own: after the
    # reinstall check nothing old is this install's, and the pass had nothing
    # to mend - this passed whatever the pass did (review, 2026-11-18).
    planted = time.strftime("20200103_%H%M%S_out.ogg")
    store(planted, recordings=True, data=base64.b64encode(muxer_paged_recording()).decode())
    try:
        before = ogg_problem(f"{RECORDINGS}/{planted}")
        assert before is not None, "the planted recording is not paged as the muxer paged"
        said = diag("oldpages", wait=240)
        assert "every recording gone through" in said, said
        after = ogg_problem(f"{RECORDINGS}/{planted}")
        assert after is None, f"the planted recording, after the pass: {after} (before it: {before})"
    finally:
        # For good, not to Recently deleted: the next run's Restore all
        # brought every earlier one back (review, 2026-11-18).
        quietly(sh, "content delete --uri content://media/external/audio/media "
                    f"--where \"_display_name='{planted}'\"")
    # The ones this install may write, as the pass does: after a reinstall
    # (the reinstall check) Android counts the old install's files as
    # nobody's, and those are left as they play. MediaStore says whose.
    # Empty ones aside: published with nothing in them, each a save the
    # emulator was killed seconds after - a power cut to it - before saves
    # were synced (1.2, RecordingTags.synced): 11 on the Android 12 AVD,
    # 2026-11-17, the newest made by a build before the sync.
    rows = sh("content query --uri content://media/external/audio/media "
              "--projection _display_name:_size:owner_package_name:relative_path")
    found = [(m.group(1), int(m.group(2))) for m in re.finditer(
        r"_display_name=(.+?\.ogg), _size=(\d+), owner_package_name=" + re.escape(PKG) + r", relative_path=Recordings/JemRec/", rows)]
    ours = [f for f, size in found if size > 0]
    empty = len(found) - len(ours)
    bad = [(f, w) for f in ours if (w := ogg_problem(f"{RECORDINGS}/{f}"))]
    # Empty packets saved before 1.13.5 from a file a power cut tore (an
    # emulator killed mid-call): the app writes none since, and mends none
    # saved before - the user's choice, 2026-12-01 (tmp/torn-tail/PLAN.md,
    # option D not built). Listed, not failed: this check's own recording and
    # power_cut's hold 1.13.5 to it (review round 1).
    # Older than this install's build only: one saved since is this build's,
    # and fails (review round 2). Names begin with when the call was.
    updated = re.search(r"lastUpdateTime=(\d{4})-(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)",
                        sh(f"dumpsys package {PKG} | grep -m1 lastUpdateTime="))
    since = "".join(updated.groups()[:3]) + "_" + "".join(updated.groups()[3:]) if updated else "99999999_999999"
    torn = [(f, w) for f, w in bad if "is empty - RFC 6716 3.4 [R1]" in w and f[:15] < since]
    bad = [(f, w) for f, w in bad if (f, w) not in torn]
    assert not bad, f"{len(bad)} of this install's {len(ours)} after the pass: {bad[:3]}"
    return (f"{name} valid; {len(ours) - len(torn)} of this install's {len(ours)} recordings valid after the pass "
            "over older ones") + (
        f" ({empty} empty from before saves were synced)" if empty else "") + (
        f"; {len(torn)} with empty packets from before 1.13.5, left as they are: {[f for f, _ in torn][:3]}"
        if torn else "")


def notifications_off():
    """Notifications taken back after setup - in Android's settings, or by
    Android from an app left unused - leave JemRec usable: home, its
    recordings and Settings, with a notice saying what is off; in Ask first,
    whose question is a notification, the header says no call can be
    recorded. Until 1.2 they put it back on setup's first screen. From
    Android 13, where notifications are a permission. And from Android 14,
    full-screen notifications turned off - an app op the user can turn off
    (Android 14 behaviour changes) - leave Ask first's question on screen
    for a minute, not until it is answered (measured, RecordPromptActivity):
    home says so, its Turn on on that page."""
    sdk = int(sh("getprop ro.build.version.sdk").strip())
    if sdk < 33:
        return "Android 12: no notification permission to take back"
    said = "home with the notice; in Ask first, the header says it cannot record"
    try:
        sh(f"pm revoke {PKG} android.permission.POST_NOTIFICATIONS")
        # Opened afresh, on home: the revoke ends the process, and Android
        # brings back the screen it was left on, its state saved - Settings
        # on the Android 17 AVD, 2026-11-28, where newest_version left it
        # (traced from the 1.11 run's logcat, 2026-11-29).
        sh(f"am force-stop {PKG}")
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: on_screen("Notifications are off"), 20, "home's notice")
        assert on_screen("Recordings"), "home's Recordings tab not there"
        set_prefs(recording_mode="ON_DEMAND")
        sh(f"am force-stop {PKG}")
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: on_screen("Tap to turn on notifications"), 20, "the header's way back")
        sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
        if sdk >= 34:
            # What this install was given - the op's default after set_up -
            # and with it no notice: a false warning on every phone would
            # pass a check that looked only for the notice (review round 9).
            given = sh(f"appops get {PKG} USE_FULL_SCREEN_INTENT").strip()
            sh(f"am force-stop {PKG}")
            sh(f"am start -n {PKG}/.MainActivity")
            # The header's "Ready to record" comes once home has read the
            # settings; "Recordings", the tab, is there from the first frame
            # and would pass the absence before anything was read (review
            # round 10).
            wait_for(lambda: header_says("Ready to record"), 20, "home in Ask first, its settings read")
            time.sleep(2)
            assert not on_screen("Ask first's question will not stay up"), f"said with full-screen allowed ({given})"
            sh(f"appops set {PKG} USE_FULL_SCREEN_INTENT deny")
            sh(f"am force-stop {PKG}")
            sh(f"am start -n {PKG}/.MainActivity")
            wait_for(lambda: on_screen("Ask first's question will not stay up"), 20, "home's notice of full-screen off")
            tap("Turn on")
            # The page itself, by its intent's action - not any Settings
            # screen (review round 9).
            wait_for(lambda: "act=android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT" in
                     sh("dumpsys activity activities | grep -m3 'act=android.settings'"), 10,
                     "Android's full-screen notifications page")
            sh("input keyevent KEYCODE_BACK")
            sh(f"appops set {PKG} USE_FULL_SCREEN_INTENT allow")
            sh(f"am force-stop {PKG}")
            sh(f"am start -n {PKG}/.MainActivity")
            wait_for(lambda: header_says("Ready to record"), 20, "home again, its settings read")
            time.sleep(2)
            assert not on_screen("Ask first's question will not stay up"), "still said once allowed again"
            said += f"; full-screen notifications off said in Ask first, Turn on on their page, gone once allowed (given: {given})"
    finally:
        sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
        if sdk >= 34:
            quietly(sh, f"appops set {PKG} USE_FULL_SCREEN_INTENT default")
        quietly(set_prefs, recording_mode="AUTOMATIC")
        start_recorder_after()
    return said


def folder_lost():
    """A folder picked for recordings, then deleted: the next call is saved
    in the standard folder, a notification says so once, and home says the
    folder cannot be reached (FolderAccess). Until 1.2 the save fell back
    without a word."""
    folder = f"/sdcard/{PICKED}"
    sh(f"rm -rf {folder}; mkdir -p {folder}")
    try:
        pick_folder(PICKED)
        sh(f"rm -rf {folder}")
        sh(f"am force-stop {PKG}")
        start_recorder()
        # What the standard folder holds before: a new file there is the
        # call's. The newest of many said nothing - a full run leaves dozens,
        # and a fall back to app storage passed too (review, 2026-11-18).
        before = set(sh(f"ls {RECORDINGS}/").split())
        sh("logcat -c")
        dial(STRANGER_OUT, ring_s=2, talk_s=4)
        saved()
        new = sorted(set(sh(f"ls {RECORDINGS}/").split()) - before)
        assert len(new) == 1 and new[0].endswith(".ogg"), f"not saved in {RECORDINGS}: new there {new}"
        name = new[0]
        notes = sh("dumpsys notification --noredact")
        assert "Recording saved elsewhere" in notes, "no notification that it went elsewhere"
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: on_screen("Your recordings folder cannot be reached"), 20, "home's notice")
    finally:
        quietly(leave_androids_screens)
        quietly(set_prefs, recordings_tree_uri=None)
        sh(f"am force-stop {PKG}")
        sh(f"rm -rf {folder}")
        start_recorder_after()
    return f"{name} saved in the standard folder, said in a notification and on home"


def folder_out_of_reach():
    """A call saved in the chosen folder, then the folder taken away - moved,
    as a file manager or a card taken out leaves it - and brought back
    (1.19.1, 1.19's lows, E1). While it is away, Play on the call's notice
    keeps the notice - the app's log saying it kept it for a place that did
    not answer; the snackbar's words are the unit tests' - the Calls
    tab reads the call OUT_OF_REACH, and the waveform worked out for it is
    not forgotten - aged first past the cache's 10 minutes of grace, so the
    guard, not the grace, is what keeps it. Brought back: listed again, the
    call RECORDED, the waveform the same file. On Android 17 the access goes
    as the folder is moved, and does not come back with it (the 17 AVD, 1.19.1
    and 1.19.2 alike, 2026-12-19; 12 and 16 keep it): the call reads
    OUT_OF_REACH still - for that reason, by the app's log - home says the
    folder cannot be reached, and it reads RECORDED once it is chosen again.
    Until 1.19.1 Play said "no
    longer there" and took the notice down, the call read "Recording
    deleted", and the waveform went, to be worked out again. The Calls tab's
    readings by the debug build's callstatus (calls_tab_readings)."""
    folder = f"/sdcard/{PICKED}"
    away = f"/sdcard/{PICKED}Away"
    sh(f"rm -rf {folder} {away}; mkdir -p {folder}")

    def stamp(path):
        """The waveform file's size and modified time, as `size mtime`; '' where it is not there.
        As root: run-as refuses the shrunk build, which is not debuggable."""
        return su(f"stat -c '%s %Y' {path} 2>/dev/null").strip()

    def readings(until):
        sh("logcat -c")
        read = calls_tab_readings(since, lambda: None, until=until, ms=10000)
        statuses = [l.split()[-1] for l in read]
        assert statuses and statuses[-1] == until, f"the Calls tab did not read {until}: {said_readings(read) or 'nothing'}"
        return said_readings(read)

    try:
        pick_folder(PICKED)
        sh(f"am force-stop {PKG}")
        start_recorder()
        since = int(sh("date +%s").strip()) * 1000
        sh("logcat -c")
        dial(STRANGER_OUT, ring_s=2, talk_s=4)
        _, _, name = saved(folder)
        assert name.endswith(".ogg"), f"not saved in {folder}: newest there {name!r}"
        wait_log(r"aftercall: posted for", 20, "the call's after-call notification")
        # Its waveform, worked out once the list shows it - the newest
        # first - and aged past the grace.
        lvl = waveform_file(name)
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: stamp(lvl).startswith("800 "), 60, "the call's waveform worked out")
        su(f"touch -t 202001010000 {lvl}")
        aged = stamp(lvl)
        assert aged.startswith("800 ") and int(aged.split()[1]) < 1_600_000_000, f"the waveform not aged: {aged!r}"
        sh("input keyevent KEYCODE_HOME")
        sh(f"mv {folder} {away}")

        def kept_line():
            return re.search(r"link: PLAY for a recording not listed while a place did not answer; its notice kept", log())

        def press():
            if kept_line():
                return True
            if not shade_button(lambda text: text.startswith("Recorded, "), "Play"):
                return False
            try:
                return wait_for(kept_line, 5, "", step=0.25)
            except TimeoutError:
                return False

        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh("cmd statusbar expand-notifications")
        try:
            wait_for(press, 60, "", step=1)
        except TimeoutError:
            raise TimeoutError(f"Play on the call's notice said nothing of the folder; on screen then: {_screen_words()}")
        wait_log(r"waveforms: none forgotten, a place did not answer", 20, "the waveform fill-in over the partial list")
        notes = sh("dumpsys notification --noredact")
        assert "33" in after_call_ids() and "Recorded, " in notes, "the call's notice went with the folder away"
        assert stamp(lvl) == aged, f"the waveform went with the folder away: {stamp(lvl)!r}, was {aged!r}"
        while_away = readings("OUT_OF_REACH")
        sh(f"mv {away} {folder}")
        if int(sh("getprop ro.build.version.sdk").strip()) >= 37:
            still = readings("OUT_OF_REACH")
            assert re.search(r"Permission Denial: opening provider com\.android\.externalstorage", log()), \
                "out of reach with the folder back, and not for its access taken away"
            sh("cmd statusbar collapse")
            sh(f"am force-stop {PKG}")
            sh(f"am start -n {PKG}/.MainActivity")
            wait_for(lambda: on_screen("Your recordings folder cannot be reached"), 20, "home's notice that the folder is lost")
            pick_folder(PICKED)
            again = f"{still} still, chosen again: "
        else:
            again = ""
        back = again + readings("RECORDED")
        place, said = trash_place(name)
        assert place == (True, False), f"not listed with the folder back: {said}"
        assert stamp(lvl) == aged, f"the waveform not the same with the folder back: {stamp(lvl)!r}, was {aged!r}"
    finally:
        quietly(sh, "cmd statusbar collapse")
        quietly(leave_androids_screens)
        quietly(set_prefs, recordings_tree_uri=None)
        sh(f"am force-stop {PKG}")
        sh(f"rm -rf {folder} {away}")
        start_recorder_after()
    return (f"away: Play kept the notice, the waveform kept, the Calls tab read {while_away}; "
            f"back: listed, the same waveform, read {back}")


MANY = 300  # folder_of_many's copies


def folder_of_many():
    """A chosen folder with many recordings in it (1.19.2, issue #211): a
    call saved there, and MANY copies of its file under other calls' names.
    The first opening reads each file's length, the second none of them,
    and after one file is written again only that one - by the app's own
    log of what it opened, the list on screen each time. And of the
    waveforms, with none kept, only those of the rows on screen are worked
    out, not the folder's. Until 1.19.2 every opening read every file: 14.6
    ms each on the OnePlus 13, 29 s for 2,000 (2026-12-18). How soon the
    list is there is not held: an emulator beside another has no time of
    its own."""
    folder = f"/sdcard/{PICKED}"
    cache = f"{APP_DIR}/cache/waveforms-v2"
    sh(f"rm -rf {folder}; mkdir -p {folder}")

    def opened(how):
        """The list opened by a new process, on screen: (files whose length
        it read, ms) by its log - every line of it, as a save or the pass
        over older recordings reads the list beside it."""
        sh(f"am force-stop {PKG}")
        sh("logcat -c")
        sh(f"am start -n {PKG}/.MainActivity")
        # The call's own day, over the copies' in January 2020.
        wait_for(lambda: on_screen("Today"), 60, f"{how}: the list on screen")
        read = re.findall(r"lengths: (\d+) of (\d+) read from their files in (\d+) ms(.*)", log())
        assert not [rest for *_, rest in read if rest.strip()], f"{how}: a length not found: {read}"
        return sum(int(n) for n, *_ in read), sum(int(ms) for _, _, ms, _ in read)

    try:
        pick_folder(PICKED)
        sh(f"am force-stop {PKG}")
        start_recorder()
        sh("logcat -c")
        dial(STRANGER_OUT, ring_s=2, talk_s=4)
        _, _, name = saved(folder)
        assert name.endswith(".ogg"), f"not saved in {folder}: newest there {name!r}"
        wait_log(r"aftercall: posted for", 20, "the call's after-call notification")
        sh(f"i=0; while [ $i -lt {MANY} ]; do cp '{folder}/{name}' "
           f"$(printf '{folder}/20200101_00%02d%02d_out.ogg' $((i / 60)) $((i % 60))); i=$((i + 1)); done")
        there = sum(f.endswith(".ogg") for f in lines_in(folder))
        assert there >= MANY, f"{there} files in {folder}, not {MANY} and more"
        # Nothing known of any file, and no JemRec left to read one before
        # the first opening does: its list, open behind the call, or a
        # process a job brought reads the copies as they are made
        # (stop_for_good). The store's backup too, which Android reads in its
        # place where a stop cut a write short (settings_written).
        stop_for_good()
        su(f"rm -f {APP_DIR}/shared_prefs/jemrec_lengths.xml {APP_DIR}/shared_prefs/jemrec_lengths.xml.bak")
        first = opened("first")
        assert MANY <= first[0] <= there, f"the first opening read {first[0]} files' lengths, of {there} there"
        second = opened("second")
        assert second[0] == 0, f"the second opening read {second[0]} files again"
        stop_for_good()  # nor one to read it before the third opening does
        sh(f"touch -t 202002020000 {folder}/20200101_000007_out.ogg")
        third = opened("one written")
        assert third[0] == 1, f"one file written since, and the list read {third[0]}"
        # The waveforms, with none kept: a screen's rows, then no more.
        sh(f"am force-stop {PKG}")
        su(f"rm -rf {cache}")
        sh(f"am start -n {PKG}/.MainActivity")
        kept = lambda: int(su(f"ls {cache} 2>/dev/null | grep -c '[.]lvl$'").strip() or 0)
        wait_for(lambda: kept() >= 3, 60, "the waveforms of the rows on screen")
        last, since, end = kept(), time.monotonic(), time.monotonic() + 120
        while time.monotonic() - since < 10:
            assert time.monotonic() < end, f"still working waveforms out after two minutes: {last} of {MANY}"
            time.sleep(1)
            now = kept()
            if now != last:
                last, since = now, time.monotonic()
        assert last < 40, f"{last} waveforms worked out for one screen of rows"
    finally:
        quietly(leave_androids_screens)
        quietly(set_prefs, recordings_tree_uri=None)
        sh(f"am force-stop {PKG}")
        sh(f"rm -rf {folder}")
        start_recorder_after()
    return (f"{first[0]} lengths read in {first[1]} ms at the first opening, none at the second, 1 after one file was "
            f"written; {last} waveforms for the rows on screen")


def other_apps_files():
    """A chosen folder that is not JemRec's alone (1.29.1). A call made and
    one that came in are saved there. Beside the first, a sound of another
    program's, named by its date and time two seconds later as other
    recorders do; and the second renamed, as a person does in a file manager,
    its date and time kept. The sound's row names nobody and its title as it
    plays is its time; on the Calls tab the call made plays JemRec's file; and
    the renamed one has the number of its own call, which its tags say came
    in. Until 1.29.1 the sound had the number of the call made, played for it
    there as a phone call, and the renamed one had that number too. By the
    player's Details, which say the file."""
    folder = f"/sdcard/{PICKED}"
    sh(f"rm -rf {folder}; mkdir -p {folder}")

    def open_app():
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh(f"am force-stop {PKG}")
        sh(f"am start -W -n {PKG}/.MainActivity")

    def details(play, what):
        """What Details says of what [play] taps, and the title it plays by."""
        title = wait_for(play, 30, f"{what} to play")[2]
        said = tap_until("Details", details_sheet, 20, f"the details of {what}")
        sh("input keyevent KEYCODE_BACK")
        wait_for(lambda: on_screen("Details"), 10, "the player again as Back closes the sheet")
        return said, title

    def row(has):
        """The first row with a word that [has], tapped until it plays, as
        play_row does it - once it stands where it stood a look before: the
        list's tip comes in after a cold start and moves the rows down, and a
        tap aimed before that plays the row above."""
        def place():
            return next((bounds(node) for node in re.findall(r"<node [^>]*>", ui())
                         if any(has(label) for label in labels(node))), None)

        def tapped():
            at = place()
            if at is None or place() != at:
                return None
            sh(f"input tap {(at[0] + at[2]) // 2} {(at[1] + at[3]) // 2}")
            try:
                return wait_for(lambda: session_is("PLAYING"), 4, "")
            except TimeoutError:
                return None
        return tapped

    try:
        pick_folder(PICKED)
        sh(f"am force-stop {PKG}")
        start_recorder()
        sh("logcat -c")
        dial(STRANGER_OUT, ring_s=2, talk_s=8)
        _, _, made = saved(folder)
        assert re.fullmatch(r"\d{8}_\d{6}_out(_\d+)?\.ogg", made), f"the call made saved in {folder} as {made!r}"
        # Its notice's line comes after the save's: past the clearing below
        # it passed for the next call's (2026-12-28).
        wait_log(r"aftercall: posted for", 20, "the after-call notification of the call made")
        sh("logcat -c")
        ring_in(STRANGER_IN, ring_s=2, talk_s=8)
        _, came_s, came = saved(folder)
        assert re.fullmatch(r"\d{8}_\d{6}_in(_\d+)?\.ogg", came), f"the call that came in saved in {folder} as {came!r}"
        wait_log(r"aftercall: posted for", 20, "the after-call notification of the call that came in")
        stop_for_good()
        at = datetime.datetime.strptime(made[:15], "%Y%m%d_%H%M%S") + datetime.timedelta(seconds=2)
        other = f"{at:%Y%m%d_%H%M%S}.ogg"
        with tempfile.TemporaryDirectory() as here:
            write_sound(here, other, 48000, 1, "libopus -b:a 32k")
            adb("push", os.path.join(here, other), f"{folder}/{other}", check=True, timeout=SLOW_ADB_S)
        renamed = f"{came[:15]} about it.ogg"
        sh(f"mv '{folder}/{came}' '{folder}/{renamed}'")

        open_app()
        said, title = details(lambda: play_row(STRANGER_IN, renamed, came_s), "the renamed recording")
        assert said["File"] == renamed and STRANGER_IN in digits(said[""]) and "Incoming" in said[""], \
            f"the renamed recording's row plays {said['File']}: {said['']}"
        assert STRANGER_IN in digits(title), f"the renamed recording plays as {title!r}"

        # Its row's first word is its day and time, where a call's is who.
        open_app()
        said, title = details(row(lambda label: label.endswith(f" {at:%H:%M}")), "the other program's sound")
        assert said["File"] == other, f"the row taken for the sound's plays {said['File']}: {said['']}"
        assert "Phone call" not in said[""] and STRANGER_OUT not in digits(said[""]), f"the sound's Details say {said['']}"
        # "Today 16:02"; past midnight "27 Dec, 23:59", which session_read
        # cuts at its comma.
        assert title in (f"Today {at:%H:%M}", f"{at.day} {at:%b}"), f"the sound plays as {title!r}"

        open_app()
        tap_until("Calls", lambda: tab_picked("Calls"), 20, "the Calls tab")
        said, _ = details(row(lambda label: STRANGER_OUT in digits(label)), "the call made, on the Calls tab")
        assert said["File"] == made, f"on the Calls tab the call made plays {said['File']}, not {made}"
    finally:
        quietly(leave_androids_screens)
        quietly(set_prefs, recordings_tree_uri=None)
        sh(f"am force-stop {PKG}")
        sh(f"rm -rf {folder}")
        start_recorder_after()
    return (f"{other} played as {title!r}, nobody's; the call made plays {made} on the Calls tab; {renamed} is the "
            f"incoming call's")


def stopped_early():
    """The recorder ended in the middle of a call, two ways. Brought back:
    the call's own service watches it (RecorderWatch), says so in the call's
    notification, starts it again while the call is up, and the new recorder
    records the rest - both parts saved, and neither said to have stopped
    early, the second carrying the first on. Measured before the watch on
    the Android 17 AVD (2026-11-18): started again by hand mid-call, a
    recorder recorded the rest; nothing started it. And not brought back -
    Wi-Fi off, so no revive can reach Wireless debugging: the call's
    notification goes once the call is over, though no recorder said so
    (until 1.2's reviews it stayed until the next call), and what it wrote,
    collected once it is back, is said to have stopped early (StoppedEarly) -
    Telecom's end of the call well after its last packet - where until 1.2 it
    was found out by listening. And brought back during an incoming call:
    the new recorder joins it, and its part is saved as that call's,
    incoming, not as no call's "_out" (review round 10), its two rows in the
    list saying "Part 1 of 2" and "Part 2 of 2" (1.14). And lost unnoticed
    just before a hang-up, and a redial: the redial a call of its own, the
    call before's file a part of its call (review rounds 24, 25) - three
    times, each with one rule the one that decides: two that tell the calls
    apart, one that marks the part (redial_pass; round 30). With Wi-Fi off, the call's end is read from the audio mode at
    once (rounds 19 to 25). And brought back when Wi-Fi returns: a try off
    Wi-Fi fails, and the look on Wi-Fi tries at once, not 30 s on
    (wifi_return_pass; 1.16.1, the Honor, 2026-12-09)."""
    said = []
    notes = lambda: sh("dumpsys notification --noredact")

    def call_with_recorder_killed():
        before = count(r"off-hook \(")
        sh(f"am start -a android.intent.action.CALL -d tel:{CONTACT}")
        wait_more(r"off-hook \(", before, 15, f"the call to {CONTACT} to go off-hook")
        time.sleep(2)
        adb("emu", "gsm", "accept", CONTACT)
        time.sleep(3)

    def part_marks():
        # Not "parts": the incoming pass below names its files so, and a
        # nested function reads the enclosing name at the call.
        m = re.search(r'<set name="part_recordings">(.*?)</set>', app_file(PREFS), re.S)
        return m.group(1) if m else ""

    def redial_pass(how):
        """The recorder lost unnoticed just before a hang-up, and a redial: two
        calls, each told, the first's file a part. [how] picks the rule that
        decides - the split for the first two, the part for the third:
        - "telecom": exact call tracking on, redialled the instant the phone
          reads idle - within the end-of-call tone, the mode never normal
          between - so Telecom's list emptying is what ends the call before
          (round 29). One normal between, and the mode could have decided:
          once more.
        - "mode": tracking off, so Telecom binds no call service of JemRec's
          and its list says nothing; redialled a second after the mode goes
          normal (round 24's rule).
        - "started": tracking on, a recorder started again between the calls -
          as another path can (the app opened, the heartbeat, the Wi-Fi revive,
          which on the AVDs fires at most dials and hang-ups) - so the redial's
          start is a fresh one, not joined: only a recorder started since the
          call before's file began says that file is cut (round 30,
          DaemonLauncher.launchedAtMs; saved as a whole call before). In the
          "telecom" and "mode" passes the part is marked by a joined start
          and a recorder started since both (and in "telecom" mostly by the
          loss seen too, on 12 and 17): a recorder that joins was started with a call up,
          after the one before was gone - joined means started since, but for
          a clock set back - so the joined rule alone is unit-tested only
          (aJoinedNextStartMakesTheCallBeforesFileAPart); either fixes lc17,
          where the Wi-Fi revive's recorder, started 5-9 s after the hang-up,
          joined the redial unseen (2026-11-19; review round 32)."""
        try:
            if how == "mode":
                set_prefs(call_tracking=False)
                start_recorder()
            for attempt in (1, 2):
                past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
                sh("logcat -c")
                files_before = set(sh(f"ls {RECORDINGS}/").split())
                call_with_recorder_killed()
                # Telecom's list in play or not, as the pass says: with tracking
                # off, Telecom binds none of JemRec's (the "mode" pass is the
                # mode's alone); on, it does - read the same way, so the reading
                # is known to work (review round 31).
                bound = tracker_bound()
                assert bound == (how != "mode"), \
                    f"Telecom {'bound' if bound else 'did not bind'} JemRec's call service in the {how} pass"
                sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
                normals = count(r"monitor: audio mode 0")
                # The call screen's key, as round 25's pass: the far side's
                # cancel does not end this outgoing call on the AVDs (round 26).
                hang_up()
                skip = None
                redialled = False
                # Counted before each dial: a recorder up by then says the
                # redial's off-hook a fraction of a second after it (review round
                # 31: counted after, the line was in the count, and the wait for
                # one more ran out). The call before's own off-hook is in it.
                starts = None
                if how == "telecom":
                    # At once: hang_up returned the moment the phone read idle.
                    starts = count(r"callwatch: off-hook \(")
                    sh(f"am start -a android.intent.action.CALL -d tel:{CONTACT}")
                else:
                    # The call's mode left - about 1.6 s after Telecom's end on
                    # the 12 AVD (2026-11-19), the end-of-call tone - before the
                    # redial, as a person's.
                    wait_log(r"monitor: audio mode 0", 10, "the call's mode to go normal")
                    # The path this is for: the loss not found before the mode
                    # left (looked at here, where the code decides - round 29).
                    # Found before, the mode ends the call and the redial is the
                    # next call whatever the rule (round 26).
                    if count(r"monitor: the recorder is gone mid-call"):
                        skip = "the loss was found before the mode left"
                    elif how == "started":
                        # Another path's start, through DaemonLauncher, at once:
                        # the app's own - on the AVDs the Wi-Fi revive's often
                        # comes first, about 5 s after the hang-up (rounds 30-32),
                        # and the app's is then a no-op (RecorderLifecycle runs
                        # one start at a time). Not start_recorder(): its pkill
                        # could kill the revive's as it started (round 32). Not
                        # after a wait: by then the call's watch had ended the
                        # call (two looks with no recorder), and the bootstrap's
                        # log clear hid it from the guard below (review round 33).
                        # Both clear the log: before any end of the watch's.
                        connect_app()
                        diag("bootstrap")
                        wait_for(recorder_answers, 30, "the recorder started between the calls", step=1)
                    if not skip:
                        time.sleep(1)
                        # "started": the log perhaps cleared by its start since.
                        starts = count(r"callwatch: off-hook \(")
                        sh(f"am start -a android.intent.action.CALL -d tel:{CONTACT}")
                if not skip:
                    redialled = True
                    time.sleep(2)
                    adb("emu", "gsm", "accept", CONTACT)
                    # Not through call_with_recorder_killed: with no recorder,
                    # no off-hook line comes to wait for. A fresh start where the
                    # recorder was up before the redial.
                    wait_more(r"callwatch: off-hook \(", starts, 90, "the recorder's start of the redial")
                    # The call before ended by the watch's looks before the
                    # redial: the redial is the next call whatever the rule
                    # (review round 30). In "started" the log was cleared by its
                    # start, a few seconds after the mode left - two looks with
                    # no recorder need more (5 s apart, round 33).
                    if count(r"monitor: the call is over and the recorder never said so"):
                        skip = "the watch ended the call before the redial"
                    elif how == "telecom" and count(r"monitor: audio mode 0") > normals:
                        skip = "the mode went normal between the calls"
                    elif how != "started" and not count(r"callwatch: off-hook \(joined mid-call\)"):
                        skip = "the redial's start was not a joined one"
                    elif how == "started" and count(r"callwatch: off-hook \(joined mid-call\)"):
                        skip = "the redial's start was a joined one"
                    time.sleep(4)
                    hang_up()
                if not skip:
                    break
                if attempt == 2:
                    raise AssertionError(f"{skip}, twice: not the case this pass is for ({how})")
                print(f"     ({skip}; the redial pass once more)")
                wait_for(recorder_answers, 90, "the recorder back after the first try", step=1)
                # The first try collected and told in full before the second
                # counts files and notices (review round 27: one late, it made a
                # broken build's second try pass). Its notices may be one, a
                # broken build's - waited for, not asserted.
                wait_for(lambda: "jemrec_rec_" not in sh("ls /data/local/tmp"), 120, "the first try's calls collected", step=2)
                try:
                    wait_for(lambda: calls_told() >= (2 if redialled else 1), 60, "")
                except TimeoutError:
                    pass
                time.sleep(3)

            def two_new():
                new = sorted(set(sh(f"ls {RECORDINGS}/").split()) - files_before)
                return new if len(new) >= 2 else None
            calls = wait_for(two_new, 120, "the call before and the redial both saved", step=2)
            wait_for(lambda: f"<string>{calls[0]}</string>" in part_marks(), 10,
                     f"{calls[0]}, the call before's, to be marked a part of its call")
            # Two calls, told apart: taken as one, the two were saved together
            # and told once. (The redial's file is a part too, rightly, when its
            # recorder joined it part way - "_joined"; round 25's first cut of
            # this check asserted otherwise and failed a healthy run.)
            # Each told: a notice posted for each, or the redial's, and the
            # call before's kept off as an earlier call's - its file, the lost
            # recorder's, is collected by the reconcile after the redial's
            # notice is up (on every AVD in the full run of 2026-12-04), and
            # an earlier call's notice never takes a newer one's place (1.14,
            # AfterCall.newerShown). Kept off only for a newer call's notice.
            wait_for(lambda: calls_told() >= 2, 30, "each call told - two calls")
            text = log()
            kept_off = re.findall(r"aftercall: (\S+) is an earlier call's", text)
            posted = re.findall(r"aftercall: posted for (\S+)", text)
            for name in kept_off:
                assert any(other > name for other in posted), f"{name} kept off, though no newer call's notice is up"
            told = "the call before's notice kept off for the redial's" if kept_off else "a notice for each"
            return f"lost unnoticed before a hang-up, a redial ({how}): two calls, the first's file a part; {told}"
        finally:
            if how == "mode":
                # Not into a call left up by a failure (review round 32).
                quietly(end_any_call)
                quietly(set_prefs, call_tracking=True)
                start_recorder_after()

    def wifi_return_pass():
        """Brought back when Wi-Fi returns (1.16.1, piece 9): a try off
        Wi-Fi fails and waits 30 s, but a look on Wi-Fi the try did not
        begin on tries at once (RecorderWatch's wifi). On the Honor,
        2026-12-09, Wi-Fi dropped as a try connected and was back 0.5 s after
        it failed; the 30 s wait lost the rest of the call. The watch's own
        line is what proves the rule: the Wi-Fi watch (NetworkRevive), if
        something armed it while Wi-Fi was off, can bring the recorder back
        first, and then the rule never ran - so once more, and a second time
        is a failure, not a pass."""
        for attempt in (1, 2):
            if not recorder_answers():
                start_recorder()
            diag("clearnotes")
            past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
            sh("logcat -c")
            call_with_recorder_killed()
            saves = count(r"save: wrote \d+ packets")
            try:
                wifi_on(False)
                wait_wifi_off()
                sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
                # The template's number is not matched: LogLinesTest reads
                # the line as written ("in ${retryMs / 1000} s").
                wait_log(r"monitor: the recorder would not start; trying again in", 30,
                         "the watch's try off Wi-Fi to fail")
            finally:
                wifi_on(True)
            on = time.monotonic()
            wait_wifi_connected()
            joined = time.monotonic() - on
            # Named, so that a slow Wi-Fi is not read as the rule failing: a
            # join after the 30 s retry has the retry, not the rule, try
            # first (review r11, N6; r11b, N3).
            wait_for(lambda: re.search(r"monitor: Wi-Fi is back; trying again now|"
                                       r"netrevive: Wi-Fi is back, reviving the recorder now", log()),
                     25, f"a try on Wi-Fi's return, before the watch's 30 s (Wi-Fi joined {joined:.0f} s "
                         f"after it was switched on)")
            wait_for(recorder_answers, 90, "the recorder back on Wi-Fi's return", step=1)
            back = time.monotonic() - on
            assert not phone_idle(), "the call ended before the recorder was back"
            # The watch's line anywhere, not only first: the Wi-Fi watch's
            # line can come before it with the watch's try still the one
            # that ran (review r11, L3). And that try must not fail: a try
            # that failed, and the 30 s retry after it, is the case the rule
            # is there to end (review r11b, L4; r11d, N1). Revives share one
            # lock, so a try after the Wi-Fi watch's finds the recorder up
            # and says it is back: a failed one failed (r11c, N3). Its end
            # is logged after the revive returns, 0.2 to 1 s after the
            # recorder answers on the AVDs, so it is waited for (r11c, M1).
            def tried():
                text = log()
                at = text.rfind("monitor: Wi-Fi is back; trying again now")
                if at < 0:
                    return "none"
                after = text[at:]
                came = after.find("monitor: the recorder is back")
                failed = after.find("monitor: the recorder would not start")
                if came < 0 and failed < 0:
                    return None
                return "back" if came >= 0 and (failed < 0 or came < failed) else "failed"
            how = tried() or wait_for(tried, 15, "the end of the watch's try on Wi-Fi's return", step=0.5)
            assert how != "failed", "the watch's try on Wi-Fi's return failed; the recorder came back only by a later try"
            by_watch = how == "back"
            time.sleep(4)
            hang_up()
            wait_more(r"save: wrote \d+ packets", saves + 1, 90, "the call's two parts to be saved")
            wait_log(r"aftercall: posted for", 60, "the call's after-call notice")
            told = re.search(r"aftercall: posted for \S+ \([^)]*, (\d+) parts", log())
            assert told and told.group(1) == "2", "the call's notice not told of its two parts"
            if by_watch:
                return (f"the watch tried again on Wi-Fi's return; the recorder back {back:.0f} s after "
                        f"Wi-Fi was switched back on"
                        f"{'' if attempt == 1 else ' (second call: the Wi-Fi watch was first the first time)'}; "
                        f"both parts saved")
            past_recent_end()
        raise AssertionError("the Wi-Fi watch brought the recorder back first twice: "
                             "the call's watch's try on Wi-Fi's return never ran")

    try:
        diag("clearnotes")
        # Brought back during the call.
        sh("logcat -c")
        call_with_recorder_killed()
        saves = count(r"save: wrote \d+ packets")
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        killed = time.monotonic()
        wait_for(lambda: "Trying again - this part of the call is not recorded" in notes(), 30,
                 "the call's notification to say the recorder is gone")
        wait_for(recorder_answers, 90, "the recorder brought back during the call", step=1)
        back = time.monotonic() - killed
        wait_for(lambda: "Recording call" in notes(), 30, "the call's notification back to recording")
        assert not phone_idle(), "the call ended before the recorder was back"
        time.sleep(4)
        hang_up()
        wait_more(r"save: wrote \d+ packets", saves + 1, 90, "the call's two parts to be saved")
        # The early end is told after the publish, after "save: wrote": read
        # once the call's notice is posted, the last of its saves' work, or
        # a broken run passes whenever the read wins (review round 13).
        wait_log(r"aftercall: posted for", 60, "the call's after-call notice")
        # One notice for the call, of both its parts (1.4: until then the
        # longest part's length alone, Play and Delete on that part).
        told = re.search(r"aftercall: posted for \S+ \([^)]*, (\d+) parts", log())
        assert told and told.group(1) == "2", "the call's notice not told of its two parts"
        assert f"in {told.group(1)} parts" in notes(), "the call's notice does not say the call is in two parts"
        # Anchored: the line a part carried on by the next says ends
        # "; another recording carries it on" and is no telling (review
        # round 9).
        assert not re.search(r"save: the recording stopped \d+ ms before the call ended(?!;)", log()), \
            "a part carried on by the next was said to have stopped early"
        said.append(f"the recorder back {back:.0f} s after its end, mid-call, said; both parts saved")
        # Brought back during an incoming call: the new recorder joins it -
        # the off-hook the first state it is told, no ring seen - and its
        # part is matched to the call up at its start: incoming, as the
        # first. Until round 10 it was "_out", no call's, whatever the rules.
        past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
        sh("logcat -c")
        files_before = set(sh(f"ls {RECORDINGS}/").split())
        before = count(r"off-hook \(")
        adb("emu", "gsm", "call", STRANGER_IN)
        wait_log(r"callwatch: ringing", 15, "the ring")
        time.sleep(1)
        answer_ring(f"the call from {STRANGER_IN}")
        wait_more(r"off-hook \(", before, 15, "the incoming call answered")
        time.sleep(3)
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_log(r"callwatch: off-hook \(joined mid-call\)", 90, "the brought-back recorder to join the call")
        time.sleep(4)
        adb("emu", "gsm", "cancel", STRANGER_IN)
        wait_for(phone_idle, 15, "the incoming call to end")
        def two_new():
            new = sorted(set(sh(f"ls {RECORDINGS}/").split()) - files_before)
            return new if len(new) >= 2 else None
        parts = wait_for(two_new, 90, "both parts of the incoming call saved", step=2)
        assert all("_in" in f and "_out" not in f for f in parts), f"a part not saved as incoming: {parts}"
        wait_log(r"aftercall: posted for", 60, "the call's after-call notice")
        assert not re.search(r"save: the recording stopped \d+ ms before the call ended(?!;)", log()), \
            "a part of the joined call was said to have stopped early"
        said.append(f"brought back mid-way through an incoming call: joined, both parts saved incoming ({len(parts)})")
        # The list numbers the call's parts (1.14, PartNumbers): its two rows,
        # the newest on the Recordings tab, say which each is - the first
        # two such words from the top "Part 2 of 2", then "Part 1 of 2" (the
        # first call's above are further down). Until 1.14's review round 1
        # only the JVM's tests read them.
        sh(f"am start -W -n {PKG}/.MainActivity -f {OPEN_FLAGS}")
        seen = []
        try:
            def numbered():
                dump = ui()
                # Drawn "· Part 2 of 2" (RecordingRows), maybe merged into
                # the row's other words: the words wherever they stand in a
                # text (1.14's review round 2).
                seen[:] = re.findall(r'text="[^"]*?(Part \d+ of \d+)', dump)
                if not seen:
                    tap("Recordings")
                return seen[:2] == ["Part 2 of 2", "Part 1 of 2"] and list(seen)
            try:
                shown = wait_for(numbered, 30, "the call's two rows numbered", step=2)
            except TimeoutError as e:
                # Its words too: they say whether the last look read a screen
                # at all (wait_for).
                raise AssertionError(f"the call's two rows not numbered Part 2 of 2, Part 1 of 2 from the top: {seen}"
                                     f" ({e})")
        finally:
            sh("input keyevent KEYCODE_HOME")
        said.append(f"its rows numbered: {', '.join(shown[:2])}")
        # One notification id for every early stop: the next pass reads its
        # own, not one left by these (review round 11).
        diag("clearnotes")
        # The recorder lost unnoticed just before a hang-up, and a redial:
        # the redial a call of its own - not the call before's, as its
        # revived recorder's joined start said until 1.2's round 24 - the
        # call before's file a part of its call, alone (rounds 24, 25). Once
        # for each rule, each made the one that decides: with exact call
        # tracking on, a redial a second after the mode went normal was told
        # apart by the mode and by Telecom's list both, so a pass with either
        # planted out would still pass (review round 30; read from the code,
        # not run).
        for how in ("telecom", "mode", "started"):
            said.append(redial_pass(how))
        # Not brought back: Wi-Fi off before the kill. Its own notices only:
        # the redial pass's part may have been told as stopped early (round
        # 26: the early stop read below took that one).
        diag("clearnotes")
        past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
        sh("logcat -c")
        call_with_recorder_killed()
        wifi_on(False)
        wait_wifi_off()
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: "Trying again - this part of the call is not recorded" in notes(), 30,
                 "the call's notification to say the recorder is gone")
        time.sleep(4)
        hang_up()
        # Ended from the audio mode at once - a phone call's normal comes only
        # with no call active - not the watch's looks later (review rounds
        # 19 to 25: no check had shown it for a phone call). Timed from the
        # mode, not the hang-up: the mode goes normal after the end-of-call
        # tone, about 1.6 s after Telecom's end on the 12 AVD and once 6.2 s
        # on a loaded 17, the call ended 4 ms after it (round 33; a 5 s wait
        # from the hang-up failed that run).
        wait_log(r"monitor: audio mode 0", 15, "the call's mode to go normal")
        wait_log(r"monitor: out of a call, the recorder still lost; the call is over", 2,
                 "the call's end read from the audio mode at once")
        wait_for(lambda: "Trying again - this part" not in notes() and "Recording call" not in notes(), 40,
                 "the call's notification gone after the call, no recorder having said it ended")
        wifi_on(True)
        wait_wifi_connected()
        # Wi-Fi's own run collects the call within seconds and says it - and
        # start_recorder's diag() calls clear the log, the line with it
        # (review round 10). The notification stays: it is what is waited
        # for, the recorder started only if Wi-Fi's run has not said it.
        early = lambda: re.search(r"stopped about (\d+) s before", notes())
        own_run = True
        try:
            m = wait_for(early, 45, "the early stop said by Wi-Fi's own run", step=2)
        except TimeoutError:
            own_run = False
            start_recorder()
            m = wait_for(early, 120, "the early stop to be said", step=2)
        seconds = int(m.group(1))
        # One notice for the call: its after-call notice in the early one's
        # place, not beside it (1.4: the Honor, 2026-11-19, gave "Recording
        # stopped early" and "Last call recorded, but silent" at once).
        wait_log(r"aftercall: posted for \S+ \([^)]*, stopped early", 60, "the call's notice, in the early one's place")
        assert not after_call_up(), "an after-call notice beside the early one: two notices for one call"
        line = re.search(r"save: the recording stopped (\d+) ms before the call ended(?!;)", log())
        # Said by Wi-Fi's own run, nothing cleared the log since: its line is
        # there (review round 11: skipped unseen when absent).
        assert line or not own_run, "the early stop said, its log line not written"
        if line:
            assert (int(line.group(1)) + 500) // 1000 == seconds, f"said {seconds} s, logged {line.group(1)} ms"
        said.append(f"not brought back (no Wi-Fi): the call's notification gone after it, "
                    f"stopped about {seconds} s before the call ended, said")
        said.append(wifi_return_pass())
        return "; ".join(said)
    finally:
        # Failed half way, the call stays up - every call after it call
        # waiting - Wi-Fi off, and the recorder killed for the checks after
        # (review, 2026-11-18).
        quietly(end_any_call)
        quietly(adb, "emu", "gsm", "cancel", CONTACT)
        # And the incoming pass's caller (review round 11).
        quietly(no_call_left)
        quietly(wifi_on, True)
        quietly(wait_wifi_connected)
        start_recorder_after()



def power_cut():
    """A recording cut by a power loss mid-call (1.13.5, tmp/torn-tail/PLAN.md):
    a call rung in, answered and recorded about 12 s, then the emulator killed
    (`emu kill`: no shutdown, nothing flushed - what left a recording ending in
    122 empty Opus packets on the Android 17 AVD, 2026-12-01), booted cold, and
    the recorder's file saved at the app's next start. Before the save, the
    file as the disk kept it - its size and how much of its end is zeros - is
    said (the plan's piece 0); after it, the recording must be a valid Ogg
    Opus file (ogg_problem: no empty packet, RFC 6716 3.4 [R1]), saved once,
    hold the call to within the recorder's sync (Syncer, every 5 s, looked at
    each second) of where the cut came - read from the recording's start in
    its name and the device's clock just before the kill - and leave nothing
    pending. The cut lands anywhere between two syncs: 16 to 21 s in, drawn
    each run - late enough that a recorder syncing once, at 5 s, fails the
    bound (review rounds 1 and 2: at a fixed 12 s, one sync alone passed).
    Where the disk kept zeros at the file's end, the app must have passed
    over them (the 17 AVD, which kept 256 to 273 records of them)."""
    talk = random.uniform(16, 21)
    start_recorder()
    sh("logcat -c")
    rings, answers = count(r"callwatch: ringing"), count(r"off-hook \(")
    adb("emu", "gsm", "call", STRANGER_IN)
    wait_more(r"callwatch: ringing", rings, 15, "the call to ring")
    time.sleep(1)
    answer_ring("the call to be cut")
    wait_more(r"off-hook \(", answers, 15, "the call to be answered")
    # The file's name: its direction tag and suffix are joined in the
    # recorder, so not matched as one piece (LogLinesTest).
    name = wait_log(r"recording: started at .* -> (jemrec_rec_\d+_in)\.dat", 10,
                    "the recording to start").group(1) + ".dat"
    started_ms = int(re.search(r"jemrec_rec_(\d+)_", name).group(1))
    time.sleep(talk)
    # From here on: JemRec's own start at boot can save the file before the
    # check reads it (the 17 AVD, 2026-12-01, 18 s after the boot), and
    # set_up clears logcat after - the save read from the run's keeper.
    mark = KEEPER.mark() if KEEPER else None
    # The recording's length at the cut: the device's clock (whole seconds)
    # against its start, just before the kill.
    recorded = (device_ms() - started_ms) / 1000
    began = time.monotonic()
    # The cut: the emulator killed, then booted cold - set up only after the
    # file is read, as the disk kept it, if it is still there.
    for attempt in (1, 2):
        try:
            cold_boot()
            only_an_emulator()
            break
        except Exception as e:
            if attempt == 2:
                raise BootFailed(f"{home_serial} could not be booted after the cut: {e}") from e
            print(f"     (the boot after the cut failed, booting again: {e})")
    # Errors kept out: a file gone between the look and the read is no bytes.
    # Said, not raised: a read that fails here must not leave the emulator
    # booted and not set up for the next check (review round 2).
    try:
        kept = adb("exec-out", f"cat /data/local/tmp/{name} 2>/dev/null", text=False)
        there = name in sh("ls /data/local/tmp/")
        fs = (re.search(r" on /data type (\w+)", sh("mount")) or re.search(r"(?m)^\S+ /data (\w+)", sh("mount")))
        fs = fs.group(1) if fs else "?"
    except Exception as e:  # noqa: BLE001 - adb's TimeoutExpired too
        print(f"     (the kept file could not be read after the boot: {e})")
        kept, there, fs = b"", False, "?"
    zeros = len(kept) - len(kept.rstrip(b"\0"))
    wrote = rf"save: wrote (\d+) packets, ([\d.]+)s from {re.escape(name)}"

    def saved_line():
        log_text = "\n".join(KEEPER.since(mark)["logcat"]) if KEEPER else log()
        return re.search(wrote, log_text)

    # JemRec's own start at boot saves it, if it is set up from before: let
    # that save end before set_up's install ends the app mid-save (a path of
    # its own, killed_mid_save's; review round 1).
    try:
        wait_for(saved_line, 60, "", step=2)
    except TimeoutError:
        pass
    try:
        set_up(APK)
    except Exception as e:
        boot_afresh(f"a setup after the cut that failed: {e}")
    m = wait_for(saved_line, 90, "the cut call to be saved", step=2)
    seconds = float(m.group(2))
    log_text = "\n".join(KEEPER.since(mark)["logcat"]) if KEEPER else log()
    empties = re.search(rf"save: {re.escape(name)} had (\d+) empty record", log_text)
    empties = int(empties.group(1)) if empties else 0
    if there and zeros >= 12:
        assert empties > 0, f"the disk kept {zeros} zeros at the file's end, and no empty record was passed over"
    newest = sh(f"ls -t {RECORDINGS}/").splitlines()[0].strip()
    wrong = ogg_problem(f"{RECORDINGS}/{newest}")
    assert wrong is None, f"the cut call's recording {newest}: {wrong}"
    # A sync every 5 s, looked at each second; 2 s for the capture's first
    # packet after the name's time and the clock's whole seconds.
    assert seconds >= recorded - 5 - 1 - 2, \
        f"{seconds:.1f} s kept of {recorded:.0f} s recorded at the cut, the sync every 5 s"
    assert seconds <= recorded + 2, (f"{seconds:.1f} s saved for {recorded:.0f} s recorded at the cut: the kill came "
                                     f"late? the cut and the boot took {time.monotonic() - began:.0f} s")
    # The delete follows the save line (RecordingSaver), and may wait for
    # the next collection: waited for, as between checks.
    try:
        wait_for(lambda: "jemrec_rec_" not in sh("ls /data/local/tmp/"), 20, "")
    except TimeoutError:
        raise AssertionError("the recorder's file left pending 20 s after the save")
    # Saved once: counted after the pending wait, so a second save that came
    # with a later collection is counted too (review round 2).
    log_text = "\n".join(KEEPER.since(mark)["logcat"]) if KEEPER else log()
    saves = len(re.findall(wrote, log_text))
    assert saves == 1, f"the cut call saved {saves} times"
    disk = (f"the disk ({fs}) kept {len(kept)} bytes of the recorder's file, the last {zeros} of them zeros"
            if there else f"saved by JemRec's own start before the check read it ({fs})")
    return (f"{disk}; {empties} empty record(s) not written; {seconds:.1f} s saved of {recorded:.0f} s recorded "
            f"at the cut ({talk:.1f} s after the start), saved once, a valid Ogg Opus file, nothing pending")

def killed_mid_save():
    """The app's process killed in the middle of saving a call, as Android
    kills one it needs the memory of. CLAUDE.md lists "a process killed
    mid-transfer" among what Android does to a feature, and no check had
    produced it (review, 2026-11-18). A save takes well under a second, so
    the debug build holds the next one at a point of it (holdsave,
    SaveHold) and the process is killed there as root, SIGKILL as the
    low-memory killer sends: a second into the transfer, written but not
    published, and published with the recorder's copy not yet deleted; and
    the process ending itself straight after the journal's writes - what
    publishing will do, nothing published yet, and the recorder's copy
    deleted with the journal not yet told - so a write not on disk yet is
    lost, as a kill loses it. In the standard folder and in one picked
    through Android's picker, where a file is made under its own name at
    once. Each time the recorder keeps its copy (gone already at the last),
    nothing half written shows in the standard folder, and the app's next
    process - opening JemRec, or Android's own restart for a job due -
    saves the call whole - once, under its own name, nothing left pending -
    and the recorder's copy goes. Before the save journal (SaveJournal), the
    third was saved twice, the second as "(1)" (the Android 17 AVD,
    2026-11-18)."""
    picked = f"/sdcard/{PICKED}"
    said = []
    try:
        for folder in (RECORDINGS, picked):
            if folder == picked:
                sh(f"rm -rf {picked}; mkdir -p {picked}")
                pick_folder(PICKED)
                sh("input keyevent KEYCODE_HOME")
            # And straight after the journal's write - what publishing will
            # do, nothing published, a MediaStore row still pending - and
            # after the recorder's copy went, the journal not yet told: each
            # with the process ending itself there (review round 9).
            for at, die in (("transfer", False), ("publish", False), ("publishing", True), ("published", False),
                            ("done", True)):
                said.append(("picked, " if folder == picked else "") + killed_saving(folder, at, die))
        return "; ".join(said)
    finally:
        quietly(diag, "holdsave", "--es", "at", "none")
        # dial's own hang-up may have failed, a call to CONTACT left up.
        quietly(end_any_call)
        quietly(adb, "emu", "gsm", "cancel", CONTACT)
        quietly(no_call_left)
        quietly(leave_androids_screens)
        quietly(set_prefs, recordings_tree_uri=None)
        sh(f"rm -rf {picked}")


def killed_saving(folder, at, die=False):
    """killed_mid_save's one kill, at [at], saving into [folder]: by SIGKILL
    from here while the save is held, or - [die] - the process ending itself
    at once there, straight after the journal's write, so a write not yet on
    disk would be lost as a kill loses it (SaveHold.die; review round 9)."""
    shown = lambda: {n.strip() for n in sh(f"ls {folder}/").splitlines() if n.strip()}
    pending = lambda: {n.strip() for n in sh(f"ls -a {folder}/").splitlines() if n.startswith(".pending-")}
    copies = lambda: {n.strip() for n in sh("ls /data/local/tmp/").splitlines() if n.startswith("jemrec_rec_")}
    held = diag("holdsave", "--es", "at", at, *(("--ez", "die", "true") if die else ()))
    assert f"held at {at}" in held, held
    files, waiting = shown(), pending()
    # The log read from here to the save, never cleared after the kill:
    # Android may start the app again for a job due within milliseconds,
    # and that process may finish the save before a clear (the Android 16
    # AVD, picked folder, at done, 2026-12-17: started 11 ms after the end,
    # saved 0.16 s after, and the clear after the kill lost the line). The
    # line is taken from a process other than the one that held the save,
    # which logged "wrote" itself before the hold.
    mark = KEEPER.mark() if KEEPER else None
    sh("logcat -c")
    dial(CONTACT, ring_s=2, talk_s=6)
    m = wait_log(rf"(?m)^\S+ \S+\s+(\d+)\s+\d+ \w JemRec\s*:\s+save: held at {at} for (jemrec_rec_\S+\.dat)", 30,
                 f"the save held at {at}")
    pid, recfile = m.group(1), m.group(2)
    f = re.escape(recfile)
    window = lambda: "\n".join(KEEPER.since(mark)["logcat"]) if KEEPER else log()
    if die:
        wait_for(lambda: pid not in sh(f"pidof {PKG}").split(), 20, "the app's process ended at the hold")
        half = shown() - files
    else:
        # Read while the save is held, before the kill: nothing else acts on
        # the recording then, and a kill publishes nothing - after it, the
        # next process may have saved it already (below).
        half = shown() - files
        su(f"kill -9 {pid}")
        wait_for(lambda: pid not in sh(f"pidof {PKG}").split(), 10, "the app's process gone")
    done_line = (rf"(?m)^\S+ \S+\s+(?!{pid}\s)\d+\s+\d+ \w JemRec\s*:\s+"
                 rf"save: (?:wrote \d+ packets, ([\d.]+)s from {f}|{f} was cut short while publishing; \d+ file)")

    def collected():
        """The save line of the app's next process - its next open, or
        Android's own start for a job due."""
        return re.search(done_line, window())

    def deleted_since_the_hold():
        """The recorder's copy deleted after the save was held: by the next
        process, the save finished - not by the held save before its hold,
        which would be a copy gone with the kill."""
        text = window()
        held_line = re.search(rf"save: held at {at} for {f}", text)
        # "-> true": a delete that failed says "-> false" and deleted
        # nothing (1.19's lows, F1).
        return held_line and re.search(rf"scrcpy\s*:\s+session: delete {f} -> true", text[held_line.end():])

    # Killed before the recorder's copy was deleted, it is kept - unless the
    # next process has finished the save and deleted it already: Android
    # started one for a job 14 ms after a kill (the 16 AVD, 2026-12-17), and
    # its save, then the copy's delete, came 0.22 s after it. At `done` it
    # is gone already, and the reconcile's own pick-up finishes it.
    if at == "done":
        assert recfile not in copies(), f"killed at done: the recorder still has {recfile}"
    elif recfile not in copies():
        try:
            wait_for(lambda: collected() and deleted_since_the_hold(), 5, "")
        except TimeoutError:
            raise AssertionError(f"killed at {at}: the recorder's copy {recfile} went with the kill") from None
    # At publishing the process ends itself, and the next may have saved
    # the call before this read: a file shown is the saved one then. It
    # publishes, then says so (RecordingSaver), so the line may follow the
    # file by a moment. The saved file is read by the checks below.
    if folder == RECORDINGS and at in ("transfer", "publish", "publishing") and half:
        if not die:
            raise AssertionError(f"killed at {at}: {sorted(half)} shows in the folder")
        try:
            wait_for(collected, 5, "")
        except TimeoutError:
            raise AssertionError(f"killed at {at}: {sorted(half)} shows in the folder") from None
    sh(f"am start -n {PKG}/.MainActivity")
    m = wait_for(collected, 90, f"killed at {at}: the call collected")
    wait_for(lambda: recfile not in copies(), 20, f"killed at {at}: the recorder's copy deleted")
    new = shown() - files
    assert len(new) == 1, f"killed at {at}: {sorted(new)} in the folder, not one recording"
    name = new.pop()
    assert " (1)" not in name, f"killed at {at}: saved again as {name}"
    size = int(sh(f"stat -c %s '{folder}/{name}'").strip() or 0)
    assert size > 0, f"killed at {at}: {name} is empty"
    left = pending() - waiting
    assert not left, f"killed at {at}: left pending {sorted(left)}"
    sh("input keyevent KEYCODE_HOME")
    if m.group(1):
        seconds = float(m.group(1))
        assert seconds > 5, f"killed at {at}: {seconds:.1f} s of a 6 s call"
        return f"{at}: {'a file showed, ' if half else ''}saved whole, {seconds:.1f} s"
    return f"{at}: finished, saved once"


def doze():
    """Doze, as Android's own test command puts a phone in it (`dumpsys
    deviceidle force-idle`, developer.android.com, Test power-related issues),
    held while it runs: an incoming call is recorded and saved at once -
    Telecom's bind and the recorder's wake start the call's service in the
    foreground - and the recorder ended, a kick brings it back: expedited
    work, which Doze lets run, with the network it asks for ("bypass Doze,
    app standby, and battery saver network restrictions (if the job has a
    setRequiredNetwork(NetworkRequest))", JobInfo.Builder.setExpedited).
    CLAUDE.md lists Doze among what Android does to a feature, and no check
    had produced it (review, 2026-11-18). Let out of Doze after, whatever
    failed."""
    start_recorder()
    said = []
    try:
        sh("dumpsys battery unplug")
        sh("input keyevent KEYCODE_SLEEP")
        forced = sh("dumpsys deviceidle force-idle")
        assert "deep idle" in forced or "Now forced" in forced, f"not put in Doze: {forced.strip()}"
        state = sh("dumpsys deviceidle get deep").strip()
        assert state == "IDLE", f"Doze says {state}"
        sh("logcat -c")
        ring_in(STRANGER_IN, ring_s=2, talk_s=6)
        _, seconds, _ = saved()
        assert seconds > 4, f"in Doze: saved {seconds:.1f} s of a 6 s call"
        said.append(f"a call in Doze saved at once, {seconds:.1f} s")
        # The ringing woke the screen; Doze held all the same (forced).
        sh("input keyevent KEYCODE_SLEEP")
        sh("dumpsys deviceidle force-idle")
        state = sh("dumpsys deviceidle get deep").strip()
        assert state == "IDLE", f"Doze says {state} before the kick"
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: not recorder_answers(), 10, "the recorder gone")
        diag("monitor")
        began = time.monotonic()
        wait_for(recorder_answers, 60, "in Doze: the recorder back by a kick", step=1)
        said.append(f"the recorder ended, back {time.monotonic() - began:.0f} s after a kick")
        return "; ".join(said)
    finally:
        quietly(sh, "dumpsys deviceidle unforce")
        quietly(sh, "dumpsys battery reset")
        quietly(sh, "input keyevent KEYCODE_WAKEUP")
        quietly(sh, "wm dismiss-keyguard")
        quietly(no_call_left)
        start_recorder_after()


def room_to_fill_k(said):
    """/data's room in KB from `stat -f -c '%a %S'`: the blocks left to an
    app or the shell (f_bavail) times their size."""
    available, size = said.split()
    return int(available) * int(size) // 1024


def fill_data(fill):
    """/data filled at [fill], as root, to what an app or the shell can
    write: the recorder's next write fails, and the reserve stays. ext4's
    reserved blocks (fstab's reservedsize=128M, mounted resgid=1065) are
    reserved_disk's - system_server's, not the shell's or an app's. Sized by
    root's `df`, which toybox gives f_bfree, the fill took the reserve too,
    and on the Android 16 AVD system_server died of ENOSPC writing battery
    stats in the middle of early_end (the 1.13.5 full run, 2026-12-02;
    the 16 AVD: 144 MiB reserved, system_server in 1065, the shell not) - a
    full phone its apps can never make."""
    room_k = room_to_fill_k(su("stat -f -c '%a %S' /data"))
    su(f"fallocate -l {room_k}k {fill}")


def full_until(fill, done):
    """A wait's look: [done], or /data filled again at [fill] to what an app
    or the shell can write, and not yet. Room comes back after a fill - a
    cache Android clears, a file another process lets go - and the recorder
    writes on into it: on the Android 14 AVD (2026-12-04) installd cleared
    17 MB of caches within a second of the fill, and on 15 the recorder wrote
    65 KB more after Google's apps had their ENOSPC; neither recorder's write
    failed, and early_end failed on both. Grown to its size and the room
    left, one file still, so every cleanup's `rm` takes it all."""
    def look():
        if done():
            return True
        room_k = room_to_fill_k(su("stat -f -c '%a %S' /data"))
        if room_k > 0:
            size_k = int(su(f"stat -c %s {fill}").strip()) // 1024
            su(f"fallocate -l {size_k + room_k}k {fill}")
        return False
    return look


def early_end():
    """The recorder's encoder ended in the middle of a call - its file's
    write failing, the phone's storage filled as root for a few seconds -
    with exact call tracking off, so Telecom gives the app no end of the
    call: the recorder names the file with what it missed (`_early<ms>`,
    RecordingSession.Ending), and the app says the recording stopped early
    from that alone (StoppedEarly.marked). Without it, a messenger call's
    recording, or one with tracking off, that stopped early was never said
    (review, 2026-11-18). Produced first on the Android 17 AVD the same day:
    "Audio encoding error", 16 s missed, said. And during the call, its own
    notification says the rest of it is not recorded (the recorder's
    RECORDING_STOPPED); and a message the answering machine is taking whose
    recording ends the same way is hung up on at once, what was kept saved -
    its silence watch, reading the caller from that recording, would take a
    caller still talking for silence and hang up 30 s on (read in review,
    2026-11-18; not produced)."""
    fill = "/data/local/tmp/jemrec-fill"
    capture_log = lambda: sh("cat /data/local/tmp/jemrec-capture.out")
    try:
        # Inside the try: a recorder that would not start left tracking off
        # for the rest of the run (review, 2026-11-18).
        set_prefs(call_tracking=False)
        start_recorder()
        diag("clearnotes")
        sh("logcat -c")
        before = count(r"off-hook \(")
        sh(f"am start -a android.intent.action.CALL -d tel:{CONTACT}")
        wait_more(r"off-hook \(", before, 15, f"the call to {CONTACT} to go off-hook")
        time.sleep(2)
        adb("emu", "gsm", "accept", CONTACT)
        # The recording under way before its file is filled - not a sleep
        # that may end before it starts (review round 9).
        wait_for(lambda: "recording: started" in capture_log(), 15, "the recording to start")
        time.sleep(2)
        fill_data(fill)
        # Said during the call, in its own notification - /data kept full
        # until it is (full_until).
        wait_for(full_until(fill, lambda: "The rest of this call is not recorded" in sh("dumpsys notification --noredact")),
                 15, "the call's notification to say the recording stopped")
        assert not phone_idle(), "the call ended before its notification said so"
        # Past the stall watch's 5 s: its "Trying again" once turned the
        # encoder's end for good into a stop tried again (review round 11).
        time.sleep(7)
        said = sh("dumpsys notification --noredact")
        assert "The rest of this call is not recorded" in said and "Trying again - this part" not in said, \
            "the encoder's end for good said as a stop tried again"
        su(f"rm -f {fill}")
        time.sleep(8)
        hang_up()
        m = wait_log(r"save: the recording stopped (\d+) ms before the call ended(?!;)", 60, "the early end to be said")
        named = re.search(r"wake: com\.jemcik\.jemrec\.CALL_ENDED \(jemrec_rec_\d+_early(\d+)_", capture_log())
        assert named, "the recorder did not name the file as ended early"
        assert "tracking: off" in capture_log(), "exact call tracking was on: Telecom's end, not the mark, may have said it"
        # Its seconds as the log's: the notice says the stop this call's save
        # measured (review, 2026-11-18).
        seconds = (int(m.group(1)) + 500) // 1000
        assert f"stopped about {seconds} s before" in sh("dumpsys notification --noredact"), \
            f"no notification that it stopped about {seconds} s early"
        # Said once, the call's notice in the early one's place (1.4).
        wait_log(r"aftercall: posted for \S+ \([^)]*, stopped early", 30, "the call's notice, in the early one's place")
        assert not after_call_up(), "an after-call notice beside the early one: two notices for one call"
        said = (f"said during the call; the file named _early{named.group(1)}; said "
                f"{int(m.group(1)) / 1000:.1f} s early, tracking off")
        # A message whose recording ends the same way: hung up on at once.
        # The machine answers on tracking's word (ARCHITECTURE, Exact call
        # tracking): tracking on again, and a recorder that has it.
        set_prefs(call_tracking=True)
        start_recorder()
        answering_on()
        past_recent_end()  # TelecomAccount's RECENT_END_MS from the call before
        lines = len(capture_log().splitlines())

        def since():
            return "\n".join(capture_log().splitlines()[lines:])

        sh("logcat -c")
        adb("emu", "gsm", "call", STRANGER_IN)
        wait_log(r"answer: greeting played", 30, "the greeting to play")
        time.sleep(2)
        fill_data(fill)
        began = time.monotonic()
        wait_for(full_until(
            fill, lambda: "answer: the recording stopped - nothing more of the message can be kept; hanging up" in since()),
            20, "the answering machine to hang up on a message it can no longer keep")
        took = time.monotonic() - began
        su(f"rm -f {fill}")
        wait_for(phone_idle, 15, "the message's call to end")
        # At once, as said: the silence watch would have waited 30 s.
        assert took < 10, f"hung up {took:.0f} s after the fill"
        # What was kept is saved.
        wait_log(r"save: wrote \d+ packets", 60, "the message kept to be saved")
        return said + f"; a message hung up on {took:.0f} s after its recording ended, what was kept saved"
    finally:
        # The phone's storage given back first, whatever failed.
        quietly(su, f"rm -f {fill}")
        quietly(end_any_call)
        quietly(adb, "emu", "gsm", "cancel", CONTACT)
        quietly(wait_for, phone_idle, 10, "the phone to be idle")
        quietly(set_prefs, call_tracking=True)
        quietly(no_call_left)
        # The machine off again: on, it answers the checks' calls after this
        # one at 5 s - doze's ring_in answers at 2 (review round 9).
        quietly(diag, "answer", "--ez", "on", "false")
        start_recorder_after()


def audio_server_restart():
    """The audio server ended in the middle of a call - as Android ends and
    restarts it itself, 10 to 16 times a run on the Android 17 AVD - and the
    recording goes on, the call saved whole but for the gap. Produced, not
    waited for: the server killed as root, which init starts again.

    What carries it on is Android's own AudioRecord, which restores itself
    after the server's death: on the Android 12 and 17 AVDs (2026-11-18) the
    capture read no error, and the recording had one gap of 1.1 to 1.5 s - 4.7
    s once on the 12 beside another AVD under load - its sound after it as
    before; the gap held under 6 s. A read that does fail is the recorder's
    to make anew (Restarting, RestartPolicy) - said in its log, and here, if
    it came to that."""
    talk_s = 14
    # The recorder up: the Wi-Fi checks before this one may have left it down.
    start_recorder()
    try:
        return _audio_server_restart(talk_s)
    finally:
        # Failed half way, the call stays up - every call after it call
        # waiting (review, 2026-11-18).
        quietly(end_any_call)
        quietly(adb, "emu", "gsm", "cancel", CONTACT)
        quietly(wait_for, phone_idle, 10, "the phone to be idle")


def stall_told():
    """The audio server held down mid-call - stopped (SIGSTOP), as measured
    by hand on the Android 12 and 17 AVDs (2026-11-18): AudioRecord's reads
    only block, none fails, and the restart loop never sees it. The stall
    watch says it as any stop (StallWatch, review round 11): the call's
    notification "Recording stopped - Trying again" within seconds, and back
    to "Recording call" once reads have flowed for 5 s after the server goes
    on. The same recorder throughout, and the recorder's own line of a stop
    (Restarting.Told's): a recorder that died and came back says the same
    words (the call's watch; review round 12). And the file is no early end:
    back before the hang-up, the stall is no loss (RecordingLoss.back)."""
    notes = lambda: sh("dumpsys notification --noredact")
    capture_log = lambda: sh("cat /data/local/tmp/jemrec-capture.out")
    start_recorder()
    server = None
    try:
        diag("clearnotes")
        sh("logcat -c")
        recorder = daemon_pid()
        assert recorder, "no recorder running"
        lines = len(capture_log().splitlines())
        since = lambda: "\n".join(capture_log().splitlines()[lines:])
        before = count(r"off-hook \(")
        sh(f"am start -a android.intent.action.CALL -d tel:{CONTACT}")
        wait_more(r"off-hook \(", before, 15, f"the call to {CONTACT} to go off-hook")
        time.sleep(2)
        adb("emu", "gsm", "accept", CONTACT)
        wait_for(lambda: "Recording call" in notes(), 20, "the call's notification recording")
        time.sleep(3)
        server = sh("pidof audioserver").strip()
        assert server, "no audio server to hold"
        su(f"kill -STOP {server}")
        held = time.monotonic()
        wait_for(lambda: "Trying again - this part of the call is not recorded" in notes(), 20,
                 "the stall said in the call's notification")
        said_after = time.monotonic() - held
        su(f"kill -CONT {server}")
        server = None
        wait_for(lambda: "Recording call" in notes() and "Trying again - this part" not in notes(), 30,
                 "the call's notification back to recording")
        assert not phone_idle(), "the call ended before the recording went on"
        assert daemon_pid() == recorder, "the recorder was replaced: its watch said it, not the stall watch"
        assert "recording: stopped mid-call; telling the app" in since(), \
            "the recorder never said the stall itself"
        hang_up()
        saved()
        wait_log(r"aftercall: posted for", 60, "the call's after-call notice")
        ended = re.search(r"wake: com\.jemcik\.jemrec\.CALL_ENDED \(jemrec_rec_(\S+)", since())
        assert ended and "_early" not in ended.group(1), f"back before the end, named an early end: {ended and ended.group(1)}"
        assert not re.search(r"save: the recording stopped \d+ ms before the call ended(?!;)", log()), \
            "back before the end, said as stopped early"
        return f"the audio server held down: said {said_after:.0f} s in, back once reads flowed, no early end"
    finally:
        if server:
            quietly(su, f"kill -CONT {server}")
        quietly(end_any_call)
        quietly(adb, "emu", "gsm", "cancel", CONTACT)
        quietly(wait_for, phone_idle, 10, "the phone to be idle")


def _audio_server_restart(talk_s):
    sh("logcat -c")
    before = count(r"off-hook \(")
    sh(f"am start -a android.intent.action.CALL -d tel:{CONTACT}")
    wait_more(r"off-hook \(", before, 15, f"the call to {CONTACT} to go off-hook")
    time.sleep(2)
    adb("emu", "gsm", "accept", CONTACT)
    time.sleep(4)
    server = sh("pidof audioserver").strip()
    assert server, "no audio server to end"
    killed_at = int(sh("date +%s%3N").strip())  # the phone's clock, as the recording's start is stamped
    su(f"kill -9 {server}")
    wait_for(lambda: sh("pidof audioserver").strip() not in ("", server), 15, "the audio server back")
    # When Android started it again: init's own time, not JemRec's - 0.1 to
    # 0.2 s on the Android 15 AVD, and now and then 4.8 to 5.5 s (both runs
    # of 2026-11-30: a gap of 6.08 s failed the bound below, 0.9 s of it
    # JemRec's).
    down_s = (int(sh("date +%s%3N").strip()) - killed_at) / 1000
    time.sleep(talk_s - 4)
    hang_up()
    _, seconds, name = saved()
    daemon_log = "cat /data/local/tmp/jemrec-capture.out"
    assert "the recording ends here" not in sh(daemon_log), "the recorder gave its capture up"
    # Recorded past the kill: more than the 4 s before it, most of the call.
    assert seconds > talk_s / 2, f"saved {seconds:.1f} s of a {talk_s} s call"
    # And heard after it, as before it - where a capture brought back silent
    # would have nothing after the kill. Read from the app's own levels,
    # which cover the whole file: the saved file's check (AudioCheck) stops
    # counting once each side has had 3 s of sound, here before the kill - it
    # measured only the call's start, and the first version of this check
    # read it. The emulator's caller is a tone on and off about every 0.6 s
    # (its levels, both AVDs, 2026-11-18): sound in about half of them,
    # before and after alike - so the share after is held to the share
    # before, and no silence after may outlast the tone's own pauses.
    gap_m = re.search(r"then \d+ gap\(s\), ([\d.]+) s", log())
    # Every phone call's save says it - 0 gaps too: missing, the bound below
    # would hold nothing (review, 2026-11-18).
    assert gap_m, "the save did not say the recording's gaps"
    gap = float(gap_m.group(1))
    # Bounded, less the time the server was down (down_s, read to within the
    # half second wait_for looks): 1.1 to 1.5 s of gap measured on each AVD
    # alone, 4.7 s once on the Android 12 AVD beside another under load
    # (2026-11-18). A capture back only after much longer than the server is
    # not the restore measured (review, 2026-11-18).
    assert gap - down_s < 5.0, (f"a gap of {gap:.2f} s at the restart, the audio server down {down_s:.1f} s of it, "
                                f"where 1.1 to 4.7 s was measured")
    # Where the kill is in the file: from Telecom's answer, where the saved
    # call begins - an outgoing call's ringing is not kept (SavePlan) - and
    # with no gap added, which is not in the file: the recording is shorter
    # than its call by it (RecordingSaver). Placed from the dialling and the
    # gap added, as the first version did, `after` began some 4 s past the
    # restart, and a capture back but silent that long passed (review,
    # 2026-11-18).
    _, _, answered, _ = wait_for(tracked, 5, "Telecom's account of the call")[-1]
    assert answered, "no answer in Telecom's account of the call"
    levels = waveform_levels(name)
    level_s = seconds / len(levels)
    at_s = (killed_at - answered) / 1000
    killed = int(at_s / level_s)
    first = int((at_s + 0.5) / level_s)
    before = levels[:killed]
    after = levels[first:len(levels) - len(levels) // 20]  # not the hang-up's last moments
    assert len(before) > len(levels) // 10 and len(after) > len(levels) // 4, \
        f"too little before or after the kill to judge: {len(before)} and {len(after)} levels"
    heard_before = sum(1 for v in before if v > 0) / len(before)
    heard = sum(1 for v in after if v > 0) / len(after)
    quiet = longest = 0
    for v in after:
        quiet = quiet + 1 if v == 0 else 0
        longest = max(longest, quiet)
    # The whole file, a digit a level (0 silent to 9 loudest), every 4th:
    # what a failure says, so a quiet caller can be told from a capture
    # brought back silent.
    profile = "".join(str(min(9, int(v * 10))) for v in levels[::4])
    assert heard > 0.7 * heard_before and longest * level_s < 2, (
        f"sound in {heard:.0%} of the levels after the kill against {heard_before:.0%} before, "
        f"its longest silence {longest * level_s:.1f} s: silent after the server came back? levels: {profile}")
    tries = len(re.findall(r"making it anew, \d+ of", sh(daemon_log)))
    how = f"its capture made anew {tries}x" if tries else "Android's AudioRecord restored itself"
    return (f"the audio server ended 4 s in, back {down_s:.1f} s later; {how}; {seconds:.1f} s of {talk_s} s saved"
            + (f", a gap of {gap:.2f} s" if gap_m else "")
            + f"; sound in {heard:.0%} of the file after it, {heard_before:.0%} before, "
              f"its longest silence after {longest * level_s:.1f} s")


def battery_restricted():
    """JemRec held back by Android's own battery rules, as stock Android can
    hold any app: the user's Battery setting "Restricted" (its appop,
    RUN_ANY_IN_BACKGROUND ignore) and the restricted standby bucket (an app
    left unused for days). Each hold is read back before its call. The
    recorder, the shell's, wakes the app for each call with
    `am start-foreground-service` (Wakes).

    A Restricted app's "foreground services cannot be started unless an app
    activity is in the foreground" (ActivityManager.isBackgroundRestricted):
    with exact call tracking off, Android refuses both of the call's wakes
    ("no service started"), and the call, recorded by the recorder, is saved
    only once JemRec opens - home and a notification then saying why
    (BatteryHealth); in Ask first the question cannot be put, nothing is
    recorded, and the header says it cannot record. With tracking on,
    Telecom binds JemRec's call service for a phone call (InCallController,
    BIND_FOREGROUND_SERVICE), which brings it out of the background before
    the wake, and the call is saved at once. Restricted runs no job: the
    keep-alive's wait on BACKGROUND_NOT_RESTRICTED. The restricted bucket
    holds back jobs and the network of an app in the background, not this
    start, whose service runs in the foreground: saved at once either way;
    and the keep-alive's runs ask for a network, which Android gives a job
    there, so a kick brings an ended recorder back. Measured so on the
    Android 12 and 17 AVDs, 2026-11-18.

    Made to be in force, not only set: on battery (Android's "Test
    power-related issues" unplugs first) and with JemRec's uid idle
    (`am make-uid-idle`): an app counts as active for a minute after it
    leaves the screen (ActivityManagerConstants' background settle time), and
    the Restricted setting drops a start only for one in the background
    (ActiveServices, "due to FAS"). Both holds apply on the charger too (the
    Javadoc; the App Standby Buckets page); unplugged is only the more
    conservative. The first version of this check pressed Home and dialled
    2 s later, the uid still active, and so measured neither (review,
    2026-11-18)."""
    uid = app_uid()
    said = []
    capture_log = lambda: sh("cat /data/local/tmp/jemrec-capture.out")
    # The hang-up's wake, which carries the recording, refused.
    refused = lambda: len(re.findall(r"CALL_ENDED.*no service started", capture_log()))
    restricted = f"cmd appops set {PKG} RUN_ANY_IN_BACKGROUND ignore"
    bucket = f"am set-standby-bucket {PKG} restricted"

    def held(hold):
        """[hold] read back from Android, not only set."""
        if hold == restricted:
            return "ignore" in sh(f"cmd appops get {PKG} RUN_ANY_IN_BACKGROUND")
        return sh(f"am get-standby-bucket {PKG}").strip() == "45"

    def to_background(label):
        sh("logcat -c")
        sh("input keyevent KEYCODE_HOME")

        # Idled once Android has the uid in the background: before that,
        # `am make-uid-idle` passes it over (ActivityManagerService's
        # makePackageIdle takes only a uid with a background time) - on
        # the Android 17 AVD, 2026-11-18, the screen's activity was still
        # stopping 2 s after Home, and the uid stayed active.
        def idled():
            sh(f"am make-uid-idle {PKG}")
            return uid_idle(uid)

        try:
            wait_for(idled, 15, "")
        except TimeoutError:
            raise AssertionError(f"{label}: JemRec's uid is not idle - {uid_record(uid)}")

    def tracking(on):
        """Off as the app's switch turns it off: the recorder started anew
        with it off (JEMREC_TRACK=0), which takes the permission back
        (Tracking.applyTracking). Set by hand alone, the recorder's own look
        every two minutes allowed it again (Tracking.ensureTracking; review,
        2026-11-18)."""
        set_prefs(call_tracking=on)
        start_recorder()
        if not on:
            wait_for(lambda: "tracking: off" in sh("cat /data/local/tmp/jemrec-capture.out"), 15,
                     "the recorder to take tracking off")

    def release():
        sh(f"cmd appops set {PKG} RUN_ANY_IN_BACKGROUND allow")
        sh(f"am set-standby-bucket {PKG} active")

    def keepalive_jobs():
        """What JobScheduler says of each of the app's WorkManager jobs - the
        keep-alive's and the USB watch's: what it waits on, and whether the
        background restriction holds it. Android 16 and 17 print a job's
        worker in its line (WorkManager 2.12.0 sets a trace tag from API 35,
        SystemJobInfoConverter; the 15 AVD does not print it, 2026-11-30);
        before, only WorkManager's service, so it goes by that. The hold is written two ways: Android 17 lists
        BACKGROUND_NOT_RESTRICTED among the unsatisfied constraints, Android
        12 only as "readyNotRestrictedInBg: false" under the job's implicit
        ones (both AVDs, 2026-11-18)."""
        dump = sh(f"dumpsys jobscheduler {PKG}")
        blocks = [b for b in re.split(r"\n\s*JOB ", dump) if PKG in b.split("\n", 1)[0] and "androidx.work" in b]
        jobs = []
        for b in blocks:
            waits = re.search(r"Unsatisfied constraints: ([^\[\n]*)", b)
            waits = waits.group(1).strip() if waits else ""
            jobs.append((waits, "BACKGROUND_NOT_RESTRICTED" in waits or "readyNotRestrictedInBg: false" in b))
        return jobs

    # The recorder up: the Wi-Fi checks before this one may have left it down.
    start_recorder()
    try:
        sh("dumpsys battery unplug")
        for label, hold, on, at_once in (
            ("Battery Restricted", restricted, True, True),
            ("the restricted standby bucket", bucket, True, True),
            ("Battery Restricted, tracking off", restricted, False, False),
            ("the restricted standby bucket, tracking off", bucket, False, True),
        ):
            if not on and "tracking: off" not in sh("cat /data/local/tmp/jemrec-capture.out"):
                tracking(False)
            sh(hold)
            assert held(hold), f"{label}: not held back - {hold} did not take"
            to_background(label)
            if not at_once:
                # Nothing of the app's own left running: the screen's open
                # (tracking's start_recorder, just before) starts a reconcile,
                # which saw the call and saved it once it ended - right for an
                # app opened a moment ago, and no refused wake's doing (both
                # AVDs, 2026-11-29, once start_recorder no longer waited 3 s
                # after the open). Ended as Android ends a cached process, not
                # force-stopped: Battery Restricted is what refuses the wake.
                sh(f"am kill {PKG}")
                wait_for(lambda: not sh(f"pidof {PKG}").strip(), 15, f"{label}: JemRec's process to end")
            refused_before = refused()
            try:
                dial(CONTACT, ring_s=2, talk_s=6)
                if at_once:
                    _, seconds, _ = saved()
                    assert seconds > 4, f"{label}: saved {seconds:.1f} s of a 6 s call"
                    said.append(f"{label}: {seconds:.1f} s saved at once")
                else:
                    wait_for(lambda: refused() > refused_before, 40, "Android to refuse the hang-up's wake")
                    # Past the wake's last try (3, 2 s apart, each up to 10 s:
                    # Wakes) before asking whether it saved (review, 2026-11-18).
                    wait_for(lambda: "wake: com.jemcik.jemrec.CALL_ENDED" in capture_log()
                             and len(re.findall(r"CALL_ENDED.*on attempt 3|CALL_ENDED.*-> exit 0",
                                                capture_log())) > 0, 40, "the hang-up's wake to give up")
                    assert not re.search(SAVE_SAID, log()), "saved, though Android refused the wake"
                    # Opened by a new process, as when the user next opens
                    # it: its start says so once (BatteryHealth).
                    sh(f"am kill {PKG}")
                    sh(f"am start -n {PKG}/.MainActivity")
                    _, seconds, _ = saved()
                    assert seconds > 4, f"{label}: saved {seconds:.1f} s of a 6 s call"
                    wait_for(lambda: on_screen("Battery use is Restricted"), 20, "home to say the battery use is Restricted")
                    assert "Battery use is Restricted" in sh("dumpsys notification --noredact"), \
                        "no notification that the battery use is Restricted"
                    said.append(f"{label}: the wake refused by Android, {seconds:.1f} s saved once JemRec opened, "
                                f"home and a notification saying why")
            except (AssertionError, TimeoutError) as e:
                wakes = [row for row in capture_log().splitlines() if "wake:" in row]
                raise AssertionError(f"{label}: {e} - the recorder's last wakes: {wakes[-4:]}")
            release()

        # Ask first, Restricted, tracking off: no question can be put.
        set_prefs(recording_mode="ON_DEMAND")
        start_recorder()
        wait_for(lambda: "tracking: off" in sh("cat /data/local/tmp/jemrec-capture.out"), 15,
                 "the recorder to keep tracking off")
        sh(restricted)
        assert held(restricted), "Ask first: Battery Restricted did not take"
        sh(f"am force-stop {PKG}")
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: re.search(r'text="Battery Restricted . tap to allow"', ui()), 20,
                 "the header to say Ask first cannot ask, the battery Restricted")
        to_background("Ask first, Battery Restricted, tracking off")
        dial(CONTACT, ring_s=2, talk_s=6)
        time.sleep(5)
        assert "asking whether to record" not in log(), "Ask first asked, though Android refused its wake"
        # Nothing recorded at all: the recorder's own word, not only no save
        # by some moment after the open (review, 2026-11-18).
        assert not re.search(r"recording: started at", sh("cat /data/local/tmp/jemrec-capture.out")), \
            "the recorder recorded a call Ask first could not ask about"
        sh(f"am start -n {PKG}/.MainActivity")
        time.sleep(8)
        assert not re.search(SAVE_SAID, log()), "a call Ask first could not ask about was saved"
        said.append("Ask first, Restricted, tracking off: not asked, nothing recorded, the header saying so")
        # And with tracking on: Telecom binds JemRec's call service for the
        # call, which lets the question through - the header says Ready on
        # that (cannotAsk), so it is produced here, not inferred.
        tracking(True)
        sh(restricted)
        to_background("Ask first, Battery Restricted, tracking on")
        dial(CONTACT, ring_s=2, talk_s=6)
        assert "asking whether to record" in log(), "Ask first did not ask, Restricted with tracking on"
        said.append("Ask first, Restricted, tracking on: asked")
        release()
        # With phone calls off only a messenger's call is asked about, and
        # Telecom binds nothing for one outside it: refused, tracking on or
        # not, and the header says so (HeaderFacts.cannotAsk). Inferred until
        # 1.24, when this was written to measure it.
        if int(sh("getprop ro.build.version.sdk").strip()) >= 34:
            workdir = tempfile.mkdtemp(prefix="jemrec-restricted-")
            adb("install", "-r", "-g", standin_apk(workdir, IMO), check=True, timeout=SLOW_ADB_S)
            try:
                set_prefs(record_phone_calls=False, voip_apps={IMO})
                start_recorder()
                sh(restricted)
                sh(f"am force-stop {PKG}")
                sh(f"am start -n {PKG}/.MainActivity")
                wait_for(lambda: re.search(r'text="Battery Restricted . tap to allow"', ui()), 20,
                         "the header to say Ask first cannot ask, phone calls off and the battery Restricted")
                to_background("Ask first, Battery Restricted, phone calls off")
                sh(f"am start -n {IMO}/{STANDIN_CALL} --ei seconds 12")
                wait_for(lambda: re.search(r"CALL_STARTED.*no service started", capture_log()), 30,
                         "Android to refuse the messenger's question")
                wait_log(rf"voip: call in {IMO} ended", 40, "the messenger's call to end")
                assert "asking whether to record" not in log(), "a messenger's call was asked about, Battery Restricted"
                said.append("Ask first, Restricted, phone calls off: a messenger's call not asked about, the header saying so")
            finally:
                quietly(sh, f"am force-stop {IMO}")
                quietly(set_prefs, record_phone_calls=None, voip_apps=None)
                quietly(adb, "uninstall", IMO)
                shutil.rmtree(workdir, ignore_errors=True)
        set_prefs(recording_mode="AUTOMATIC")
        release()

        # Restricted runs no job of the app's: the keep-alive's heartbeat and
        # the runs that bring a stopped recorder back wait, as JobScheduler
        # itself says. (Ending the recorder and turning Wi-Fi off and on
        # shows nothing: the Wi-Fi watch is armed only by a run off Wi-Fi.)
        start_recorder()
        sh(restricted)
        to_background("Battery Restricted, the keep-alive")
        # Waited for: JobScheduler takes the uid's change from Android's own
        # callbacks, a moment after it.
        held_jobs = lambda: (lambda jobs: jobs if jobs and all(held for _, held in jobs) else None)(keepalive_jobs())
        try:
            wait_for(held_jobs, 20, "", step=1)
        except TimeoutError:
            raise AssertionError(f"Battery Restricted: the keep-alive's jobs not all held: {keepalive_jobs()}")
        said.append("Battery Restricted: the keep-alive's jobs held (BACKGROUND_NOT_RESTRICTED)")
        release()
        # The restricted bucket: a kick - as an open, a restart or a cable's
        # fallback makes it (the debug build's monitor op) - runs as an
        # expedited job asking for a network, which Android gives it there:
        # the recorder ended comes back. Without the network asked, the run
        # started and its revive timed out at every step - an app idle in
        # that bucket has none, 127.0.0.1 included (RecorderKeepAlive).
        start_recorder()
        sh(bucket)
        assert held(bucket), "the restricted bucket did not take"
        to_background("the restricted standby bucket, a kick")
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: not recorder_answers(), 10, "the recorder gone")
        diag("monitor")
        began = time.monotonic()
        wait_for(recorder_answers, 60, "the restricted bucket: the recorder back by a kick", step=1)
        said.append(f"the restricted bucket: the recorder ended, back {time.monotonic() - began:.0f} s after a kick")
        release()
    finally:
        release()
        sh("dumpsys battery reset")
        quietly(set_prefs, call_tracking=True, recording_mode="AUTOMATIC")
        start_recorder_after()
    return "on battery, uid idle - " + "; ".join(said)


def uid_record(uid):
    """Android's running record of [uid] (a number): its line under "UID
    states" in `dumpsys activity processes` (the active uids), or None with
    no process of it alive. The "UID validation" list after it is a copy of
    what was last told to observers (ValidateUidRecord), so it is left out."""
    name = f"u0a{int(uid) - 10000}"
    dump = sh("dumpsys activity processes")
    states = dump.split("UID states:", 1)[-1].split("UID validation:", 1)[0]
    return next((row.strip() for row in states.splitlines() if "UidRecord{" in row and name in row), None)


def uid_idle(uid):
    """Whether Android judges a start for [uid] as for an idle app: its
    record says "idle" - in the background long enough, or made so (`am
    make-uid-idle`) - or it has none, no process of it alive, which a start
    is judged the same as (ActivityManagerService.getAppStartModeLOSP,
    "uidRec == null || ... uidRec.isIdle()")."""
    record = uid_record(uid)
    return record is None or re.search(r"\bidle\b", record.split(" change:")[0]) is not None


# WorkManager's first backoff for the keep-alive's retry (RecorderKeepAlive,
# the default exponential 30 s).
RETRY_BACKOFF_S = 30


def dump_seconds(text):
    """A duration as `dumpsys jobscheduler` prints it (Android's
    TimeUtils.formatDuration): "+1d2h3m4s5ms" or "-32s12ms", leading parts
    left out when 0, "0" for none at all. None for anything else ("none")."""
    m = re.match(r"([+-]?)(?:(\d+)d)?(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s)?(\d+)ms$", text)
    if text in ("0", "+0", "-0"):
        return 0.0
    if not m:
        return None
    d, h, mi, sec, ms = (int(x or 0) for x in m.groups()[1:])
    value = ((d * 24 + h) * 60 + mi) * 60 + sec + ms / 1000
    return -value if m[1] == "-" else value


def keepalive_retry_job(within_s):
    """The keep-alive's first retry, just queued in JobScheduler
    (delayed_job): its delay the first backoff (RETRY_BACKOFF_S)."""
    return delayed_job("RecorderKeepAlive", RETRY_BACKOFF_S - 5, RETRY_BACKOFF_S + 1, within_s)


def delayed_job(worker, least_s, most_s, within_s):
    """A work of [worker]'s with a delay, just queued in JobScheduler: (its
    namespace, or None before Android 14, its job id, and the seconds until
    it is due by JobScheduler's "Run time: earliest", or None if it does not
    say) - WorkManager's job for [worker] with a minimum latency between
    [least_s] and [most_s] and queued in the last [within_s] seconds. Both, as
    neither alone is the retry's: the heartbeat, put anew with a latency of
    whatever is left of its 15 minutes when wifi_back force-stops the app
    (SystemJobInfoConverter), can be queued as recently, or have the latency.
    None if there is none.

    Read it only while the retry's delay still runs. A read of JobScheduler's
    state once a delay is over, before the delay's own alarm has fired - an
    inexact one that does not wake the device - marks the job ready without
    telling the scheduler and, from Android 14, stops tracking it, so the
    alarm finds nothing to report (TimeController.evaluateStateLocked): on the
    16 and 17 AVDs, 2026-11-19, read every 10 s, both retries sat "Ready:
    true" for 4 minutes and more; read not at all, five of six ran within
    their alarm's window."""
    dump = sh(f"dumpsys jobscheduler {PKG}")
    found = []
    # Android 16 and 17 name the worker in the job's line; before, every
    # WorkManager job is the same service, and the latency and the time it
    # was queued pick the retry (the USB watch has no latency). The AVDs'
    # lines, 2026-11-30: 12 and 13 "JOB #u0a254/243: c36e40a
    # com.jemcik.jemrec/androidx.work...", 14 and 15 "JOB
    # androidx.work.systemjobscheduler:u0a194/87: 4a82b86
    # @androidx.work.systemjobscheduler@com.jemcik.jemrec/androidx.work...", 16
    # and 17 "... abcc588 #RecorderKeepAlive#@androidx.work...". Until then
    # this read only 12, 13, 16 and 17's, and wifi_back failed on 14 and 15.
    for m in re.finditer(r"JOB (?:([\w.]+):)?#?u\d+a\d+/(\d+): \S+ (?:#" + worker + r"#|(?:@[\w.]+@)?"
                         r"com\.jemcik\.jemrec/androidx\.work\.impl\.background\.systemjob\.SystemJobService)", dump):
        block = re.split(r"\n\s+JOB ", dump[m.end():m.end() + 3000])[0]
        latency = re.search(r"Minimum latency: (\S+)", block)
        queued = re.search(r"Enqueue time: (\S+)", block)
        due = re.search(r"Run time: earliest=([^,\s]+)", block)
        latency_s = dump_seconds(latency[1]) if latency else None
        queued_s = dump_seconds(queued[1]) if queued else None
        if latency_s is not None and queued_s is not None and least_s <= latency_s <= most_s \
                and -queued_s <= within_s:
            found.append((-queued_s, m[1], int(m[2]), dump_seconds(due[1]) if due else None))
    return min(found)[1:] if found else None


def run_jobs_due(within_s):
    """Run, and wait out, each of JemRec's jobs JobScheduler could start in
    the next [within_s] seconds - for a check that stops JemRec's process,
    where a job started meanwhile gets no answer: a service that never binds
    is an ANR after ActiveServices' timeout, and for an app targeting Android
    14 or later so is an onStartJob that never returns ("No response to
    onStartJob": developer.android.com, Android 14 behaviour changes for apps
    targeting it, "JobScheduler reinforces callback and network behavior").
    Each is read once, while its delay still runs - a read after can lose it
    for minutes (keepalive_retry_job) - its time waited out by the clock, and
    run then with Android's own tool for testing jobs, not sooner:
    WorkManager does not run a periodic work started before its time ("being
    executed before schedule", WorkerWrapper, 2.12).
    Jobs on a content trigger alone wait for the setting they watch, not for
    a time, and are left. Returns what was run, as "namespace/id": only those
    Android said it ran ("Running job", JobSchedulerShellCommand) - a
    one-time job that ended by itself meanwhile is not found."""
    def jobs():
        dump = sh(f"dumpsys jobscheduler {PKG}")
        found = []
        # "JOB " starts only the registered jobs' lines; the pending queue's
        # are "Pending #n:" (JobSchedulerService.dumpInternal), so each job
        # is read once.
        for m in re.finditer(r"JOB (?:([\w.]+):)?#?u\d+a\d+/(\d+): \S+ \S*com\.jemcik\.jemrec/", dump):
            block = re.split(r"\n\s+JOB ", dump[m.end():m.end() + 3000])[0]
            earliest = re.search(r"Run time: earliest=([^,\s]+)", block)
            due_in = dump_seconds(earliest[1]) if earliest else None
            if due_in is None and "Trigger content URIs" in block:
                continue
            found.append((m[1], int(m[2]), due_in))
        return found

    ran = []
    # Read again after the runs: a job that WorkManager did not run, or that
    # came due meanwhile, is in the window still. Three reads at most: one
    # still due at the third is the check's to fail, named with its time.
    for runs in range(3):
        read_at = time.monotonic()
        due = [(ns, job, due_in) for ns, job, due_in in jobs() if due_in is None or due_in <= within_s]
        if not due:
            return ran
        if runs == 2:
            left = ", ".join(f"{ns or ''}/{job} (due in {'?' if due_in is None else due_in} s)"
                             for ns, job, due_in in due)
            raise AssertionError(f"JemRec's jobs still due within {within_s} s after two rounds of runs: {left}")
        for ns, job, due_in in sorted(due, key=lambda j: j[2] or 0):
            time.sleep(max(0.0, read_at + (due_in or 0) + 3 - time.monotonic()))
            target = f"{f'-n {ns} ' if ns else ''}{PKG} {job}"
            if "Running job" not in sh(f"cmd jobscheduler run -f {target}"):
                continue
            # Pending or active once `run -f` returns, then, once it ends,
            # waiting for its next time, or gone; ready if it never started.
            wait_for(lambda: not re.search(r"\b(active|pending|ready)\b",
                                           sh(f"cmd jobscheduler get-job-state {target}")),
                     60, f"JemRec's job {job} to run and end", step=1)
            ran.append(f"{ns or ''}/{job}")


def wifi_back():
    """Wi-Fi coming back starts the recorder within seconds, though a kick of
    the keep-alive is waiting out a long retry. A kick that runs off Wi-Fi -
    the app opened away from home, a cable's or USB debugging's fallback -
    fails and tries again with backoff: 30 s, 60, 120 and on. Until 0.25.3
    the Wi-Fi watch's own kick was the same unique work, KEEP, so it was not
    taken while that retry waited, and the recorder came back on the retry:
    21 s after Wi-Fi on the Honor (2026-10-31, Wi-Fi back 14 s into the
    kick's first 30 s wait); the waits double, so after a long time away
    (inferred, not measured) the heartbeat came first.

    The app is force-stopped first: no screen, whose own Wi-Fi callback
    revives (MainScreen), and no periodic job or watch but what the kick
    arms. A force-stopped app takes an explicit broadcast only when asked to,
    and delivering it takes the app out of the stopped state, so its jobs
    and the watch it arms then work as on any phone. Force-stopped again at
    the end, for the screen: the kick's retry still waiting is the next
    nothing_pending's to end.

    It waits for a retry of the kick to fail, whose next is 60 s off at the
    least, and then reads from the log that Wi-Fi's run came first - not for
    any time JobScheduler keeps: on the Android 17 AVD, 2026-10-31, the third
    try came 114 s after the second, not 60, and on the Android 16 AVD,
    2026-11-05, the second came 189 s after the first, as the app was opened.
    Any retry, not the second: a kick joins one already waiting (KEEP), and
    with one left by an earlier check the first try seen here was number 3
    (Android 12 AVD, the same day).

    The retry's 30 s end loosely: JobScheduler's alarm for them is inexact
    (up to 75% of the wait late) and does not wake the device, and
    WorkManager's own timer runs only while JemRec's process is up and not
    frozen (GreedyScheduler) - and on the 17 AVD, 2026-11-19, the screen on, a
    60 s wait once ran after 299 s, which neither explains. And a read of
    JobScheduler's state once the delay is over can lose the job for minutes
    (keepalive_retry_job), as this check's own reads did in 1.2.1: it was
    written down then as JobScheduler's connectivity batching, whose flag is
    off on these AVDs and the Honor, with JemRec in the ACTIVE bucket there
    (EXEMPTED on the Honor), which the other batching path leaves alone. So
    the retry is read once, while its
    delay still runs, the delay waited out by the clock, and the retry run
    with Android's own tool for testing jobs (`cmd jobscheduler run -f`) -
    not sooner: WorkManager puts off a retry started before its time
    ("Delaying execution ... because it is being executed before schedule",
    WorkerWrapper)."""
    set_prefs(start_without_wifi=False)
    try:
        # For good, and the log read after: the tries counted below are the
        # kick's, not those of a process a job brought.
        stop_for_good()
        log_before = revive_log()
        wifi_on(False)
        wait_wifi_off()
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: not recorder_answers(), 10, "the recorder gone")
        diag("monitor", "--include-stopped-packages")  # the kick, as an open off Wi-Fi makes it

        def failed_retry():
            since = revive_since(log_before)
            for tried in re.finditer(r"keepalive: run \(attempt (\d+)\)", since):
                if int(tried[1]) > 1 and "recorder down" in since[tried.end():]:
                    return int(tried[1])
            return None

        def failed_try():
            since = revive_since(log_before)
            tried = re.search(r"keepalive: run \(attempt (\d+)\)", since)
            return tried is not None and "recorder down" in since[tried.end():]

        wait_for(failed_try, 120, "the kick to fail off Wi-Fi", step=2)
        failed_at = time.monotonic()
        # A retry that failed already - the first try seen here a later one:
        # a kick joins one already waiting (KEEP) - is all this waits for.
        failed = failed_retry()
        if failed is None:
            # Its retry, read now - queued a moment after the try that failed,
            # its delay still running - and not again (keepalive_retry_job).
            namespace, job_id, due_in = wait_for(lambda: keepalive_retry_job(time.monotonic() - failed_at + 10), 15,
                                                 "the kick's retry queued in JobScheduler", step=1)
            read_at = time.monotonic()
            # Until it is due, by JobScheduler's own word, and a little more:
            # WorkManager puts off a retry started before its time.
            due_at = read_at + due_in if due_in is not None else failed_at + RETRY_BACKOFF_S
            time.sleep(max(0.0, due_at + 3 - time.monotonic()))
            failed = failed_retry()
        if failed is None:
            # Its answer kept for a failure's message only: a retry that ran
            # on its own meanwhile is what failed_retry finds either way.
            said = sh(f"cmd jobscheduler run -f {f'-n {namespace} ' if namespace else ''}{PKG} {job_id}").strip()
            failed = wait_for(failed_retry, 60, f"the kick's retry, run once it was due, to fail off "
                              f"Wi-Fi (run -f said: {said[:80] or 'nothing'})", step=2)
        # The watch's run counts from here: one queued before Wi-Fi went off,
        # its process stopped, can run at the kick's start, Wi-Fi still off.
        log_off = revive_log()
        wifi_on(True)
        on_at = time.monotonic()
        wait_wifi_connected()
        wait_for(recorder_answers, 45, "the recorder back while the kick waits out its retry", step=1)
        took = time.monotonic() - on_at
        since = revive_since(log_before)
        assert "keepalive: Wi-Fi run" in revive_since(log_off), "not started by the Wi-Fi watch's run"
        assert f"keepalive: run (attempt {failed + 1})" not in since, "brought back by the kick's next try"
        return f"back {took:.0f} s after Wi-Fi, before the kick's next try"
    finally:
        wifi_on(True)
        sh(f"am force-stop {PKG}")
        try:
            wait_wifi_connected()
            start_recorder()  # the open schedules the periodic job and the watches again
        except Exception as e:  # not in place of whatever failed the check
            print(f"     (the recorder could not be started again afterwards: {e})")


def start_without_wifi():
    """Start without Wi-Fi: on Wi-Fi, a revive has adbd open its classic door
    on JemRec's own number (`tcpip:N`, which sets service.adb.tcp.port - the
    property is what is checked). Since 1.11 the number is JemRec's own,
    picked once for the phone, not 5555; here it is set by the check
    (own_port_for_check), and adb follows adbd to it (follow_port): on N,
    adbd listens on N alone and the emulator's own transport is gone.
    Then, with Wi-Fi off, Turn all debugging off and back on (TurnOnLater, as
    in debugging_off) has the recorder started over that port; before 0.25
    that revive stopped at "not on Wi-Fi". Last, the switch off closes the
    port again on the next revive on Wi-Fi - over Wireless debugging only:
    where the revive comes over the port itself, closing it would cut the
    only line on a phone, so the port must be left open, and that is checked
    instead (and then closed here, as a computer's `adb usb` would, for the
    checks after). And first, where Android has not allowed Wireless
    debugging on the AVD's Wi-Fi - on Android 12 always, its allowance taken
    back first (_forget_wifi_allowed) - that a revive for the port alone does
    not ask again once the question was cancelled, and leaves the port; then
    the Wi-Fi is allowed for the rest. Guarded by the snapshot as
    debugging_off is.

    Each revive here is the debug op "check", sent and not waited on: a
    kick to the keep-alive is not taken while it waits out a retry (as for
    _refused_wifi_left_alone), and the port's change restarts adbd under
    any wait for the op's reply (diag_cut_off)."""
    def port():
        wait_for(adb_ready, 30, "adb to the emulator, by either way")
        return sh("getprop service.adb.tcp.port").strip()

    took_back = int(sh("getprop ro.build.version.sdk").strip()) < 33 and _forget_wifi_allowed()
    try:
        # From the take-back's return on, inside the try: its cleanup gives
        # the allowance back, which a failure before the refusal's part gave
        # it left gone - and the checks after it failed so (allow_this_wifi
        # on the Android 15 AVD, 2026-12-04). Before its return, the
        # take-back gives it back itself.
        own = own_port_for_check()
        log_before = revive_log()

        # Before the switch goes on: from then, any revive - the keep-alive's own
        # included - may open it, and rightly. One open already is an earlier
        # run's: a switch-off written just before the emulator was killed can
        # be lost with the guest's unwritten cache, and set_up's first revive
        # then opened the port before set_up switched it off (the 12 AVD,
        # 2026-10-28). Closed from here, as a computer's `adb usb` does.
        if port() not in ("", "0"):
            adb("usb", timeout=30)
            wait_for(lambda: adb_ready() and port() in ("", "0"), 60, "an earlier run's port closed")
        # Started before the switch goes on, and after any close above (adbd's
        # restart took the recorder). Opened with the switch on, JemRec has its
        # keep-alive open the port, restarting adbd under start_recorder's own
        # commands: since 1.5 that comes once Wireless debugging is switched on,
        # 4 s in, and took the bootstrap's broadcast with it (the 13, 16 and 17
        # AVDs, 2026-11-22). The port is opened below, by a revive asked for.
        start_recorder()
        set_prefs(own_port=own, own_port_armed_boot=None, port_opened_boot=None, port_failed_boot=None,
                  port_close_failed_boot=None)
        follow_port(own)
        set_prefs(off_mode="ALL_DEBUGGING_OFF", start_without_wifi=True)
        try:
            sh("settings put global development_settings_enabled 1")
            # A revive on Wi-Fi opens the port - once Wi-Fi is joined, so one is
            # asked for until it has, as for the close below. On a freshly booted
            # Android 12 AVD, 2026-10-28, the revives three minutes after boot
            # returned without opening it: Android had mobile data as its default
            # network, and the app then took the joined Wi-Fi for none - fixed
            # since (NetworkRevive.onWifi); the retries stay for a slow revive.
            wait_wifi_connected()
            # Asked of Android's list, not the switch: since 1.5 Wireless
            # debugging is off between starts on an allowed Wi-Fi too.
            refused = not _wifi_allowed()
            if refused:
                _refused_wifi_left_alone(port, own)

            def opened():
                diag_cut_off("check")
                # adbd restarts for it, onto JemRec's number: adb follows.
                return wait_for(lambda: adb_ready() and port() == str(own), 30, "")

            wait_on_door(lambda: _quietly(opened), 90, "adbd's classic door on JemRec's number", step=0)
            wait_for(recorder_answers, 60, "the recorder back after adbd's restart")
            # Not adbd's own answer, which its restart can cut off (on the Honor
            # and the 17 AVD, 2026-10-28): the property read back after it.
            assert f"revive: port {own} opened" in revive_since(log_before), \
                "the app never opened the port"
            before = daemon_pid()
            wifi_on(False)
            wait_wifi_off()
            if "OK" not in adb("emu", "avd", "snapshot", "save", USB_GUARD, timeout=SLOW_ADB_S):
                raise RuntimeError("no snapshot to come back to; not switching debugging off")
            try:
                diag_cut_off("switch", "--ez", "on", "false", "--ei", "back_after_s", "30")
                time.sleep(5)

                try:
                    wait_for(lambda: adb_ready() and global_setting("adb_enabled") == "1", TURN_ON_LATER_S, "")
                except TimeoutError:
                    back_from_snapshot("debugging never came back on")
            finally:
                adb("emu", "avd", "snapshot", "delete", USB_GUARD, timeout=SLOW_ADB_S)
            after = wait_for(daemon_pid, 60, "a recorder process")
            wait_for(recorder_answers, 30, "the recorder answering")
            text = revive_since(log_before)
            assert f"revive: connecting on port {own}, no Wi-Fi" in text, "the On did not come back over the port"
            assert after != before, "the same recorder: it never went"
            assert "Wi-Fi is disabled" in sh("dumpsys wifi | grep -m1 'Wi-Fi is'"), "Wi-Fi came back on during the check"
            assert port() == str(own), "the port did not outlive debugging going off and on"
        finally:
            # Not in place of whatever failed the check: with adb gone, these
            # would raise and hide it (as hide_developer_options guards its own).
            try:
                wifi_on(True)
                quietly(set_prefs, off_mode=None, start_without_wifi=False)
            except Exception as e:
                print(f"     (Wi-Fi or the switch could not be put back afterwards: {e})")
        # Switched off, the port it opened is closed at the next revive on Wi-Fi,
        # or left open where that revive came over the port itself. `cmd wifi
        # status` says "connected" once the Wi-Fi is associated, before it has
        # its address, and a revive counts a Wi-Fi only once it is connected
        # (NetworkRevive.connected), so one in between rightly leaves the port
        # for a later one - so a revive is asked for again until one has
        # decided.
        wait_wifi_connected(what="Wi-Fi connected again")
        log_close = revive_log()

        def decided():
            if not adb_ready():
                return False
            if port() == "0":
                return "closed"
            return "left" if "left open: connected over it" in revive_since(log_close) else False

        def settled():
            diag_cut_off("check")
            return wait_for(decided, 30, "")

        outcome = wait_for(lambda: _quietly(settled), 90, "the port closed, or left over its own connection", step=0)
        wait_for(recorder_answers, 60, "the recorder up after the switch went off")
        # That revive switched Wireless debugging on, on the Wi-Fi joined again,
        # and the recorder off once it was up (1.5).
        wait_for(lambda: adb_ready() and global_setting("adb_wifi_enabled") == "0", 30,
                 "Wireless debugging off again after the last start")
        first = ("on a Wi-Fi not allowed, asked no more after Cancel and left the port; allowed, "
                 if refused else "")
        if outcome == "left":
            assert port() == str(own), "left open, yet the port is gone"
            # The cause as the revive's note gives it - one of three since
            # 1.14 (Revive's note: a session already up, Wireless
            # debugging's port not taken, none here) - not one assumed.
            why = re.search(r"left open: connected over it, ([^\n]*)", revive_since(log_close))
            return (first + f"port {own} opened on Wi-Fi; with Wi-Fi off, all debugging off and back on over it; "
                    f"switched off, left open: the revive came over it ({why[1] if why else 'no cause noted'})")
        return (first + f"port {own} opened on Wi-Fi; with Wi-Fi off, all debugging off and back on over it; "
                "closed when switched off")
    finally:
        # Never left on JemRec's number for the checks after: their adb is the
        # emulator's own transport, on 5555.
        if quietly(port) not in ("", "0", None):
            quietly(adb, "usb", timeout=30)
            quietly(wait_for, lambda: _state(home_serial) == "device", 60, "the emulator's own adb back")
        unfollow_port()
        # The allowance taken back above given again where the refusal's part
        # did not: the checks after it start from it (set_up's allow_wifi).
        if took_back and not quietly(_wifi_allowed):
            quietly(allow_wifi)


def port_opened_elsewhere():
    """1.10: Start without Wi-Fi off, and port 5555 opened by someone else - a
    computer's `adb tcpip 5555`, the way Tasker's ADB Wifi guide sets it up.
    JemRec leaves that port alone, since it is not JemRec's to close
    (StartWithoutWifi.portStep), and Settings' line under the switch says it
    is open. Before 1.10 the line said the plain off text, as if the port were
    shut, while When JemRec is off said "Back on: anywhere" (the Honor,
    2026-11-26). Then the computer's `adb usb` closes it, and the plain line
    comes back. The property is what is read, as in start_without_wifi: an
    emulator's adbd listens on 5555 whatever it says.

    The line is read first on the screen left open across the change. The
    recorder coming back after adbd's restart refreshes it (CaptureDaemon
    .changed), so it should follow there, but that is reported, not required:
    the screens read again on every resume, and that is what the second,
    reopened read covers."""
    port = lambda: sh("getprop service.adb.tcp.port").strip()
    # "not JemRec" without its "'s": the raw dump may write the apostrophe
    # as an entity.
    theirs = "not JemRec"
    plain = "Turn JemRec on with no Wi-Fi"

    def close_port(what):
        adb("usb", timeout=30)
        adb("wait-for-device", timeout=60)
        wait_for(lambda: adb_ready() and port() != "5555", 30, what)

    def open_settings():
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        sh(f"am force-stop {PKG}")
        sh(f"am start -n {PKG}/.MainActivity")
        tap_until("Settings", "Back", 30, "the Settings gear")

    def line():
        """Which of the two the switch's line says. Scrolled to the switch
        itself, whose line is under it (scroll_to)."""
        scroll_to("Start without Wi-Fi")
        dump = ui()
        return "theirs" if theirs in dump else "plain" if plain in dump else None

    # An earlier check's port, or an earlier run's, closed as a computer would -
    # and JemRec's notes of it forgotten: a 5555 that 1.10 opened this boot
    # (port_opened_boot) still counts as JemRec's until a restart. Since 1.11
    # JemRec's own port is told by its number, and a computer's `adb usb` then
    # `adb tcpip 5555` after it is checked in port_number_own. The switch off
    # first: left on (a cleanup that failed), the revive after the close's
    # adbd restart would open the port again (review round 2 of 1.10).
    set_prefs(start_without_wifi=False, off_mode="KEEP_DEBUGGING", port_opened_boot=None,
              own_port_armed_boot=None, port_failed_boot=None, port_close_failed_boot=None)
    if port() == "5555":
        close_port("an earlier port closed")
    start_recorder()
    log_before = revive_log()
    followed = False
    try:
        open_settings()
        assert wait_for(line, 15, "Start without Wi-Fi's line") == "plain", "the line said a closed port is open"

        adb("tcpip", "5555", timeout=30)
        adb("wait-for-device", timeout=60)
        wait_for(lambda: adb_ready() and port() == "5555", 30, "the port set by adb tcpip")
        # adbd's restart takes the recorder; a revive brings it back, and must
        # leave the port: nothing of JemRec's to close.
        diag_cut_off("check")
        wait_for(lambda: adb_ready() and recorder_answers(), 90, "the recorder back after adbd's restart")
        followed = _quietly(lambda: wait_for(lambda: line() == "theirs", 20, "")) is not False
        assert port() == "5555", "the port someone else opened was closed"
        assert "closing port" not in revive_since(log_before), "JemRec asked adbd to close a port it did not open"

        open_settings()
        said = wait_for(line, 15, "Start without Wi-Fi's line, reopened")
        assert said == "theirs", f"reopened, the line said the {said} text for a port a computer opened"
        # When JemRec is off, which said so before 1.10 already - reached
        # afresh: the row may be scrolled away above the line just read.
        open_settings_row("When JemRec is off", lambda: "Back on:" in ui(), "When JemRec is off")
        scroll_to("Turn all debugging off")
        assert "anywhere, about 15 s" in ui(), "When JemRec is off no longer says Back on: anywhere"

        close_port("the port closed by adb usb")
        start_recorder()
        open_settings()
        said = wait_for(line, 15, "Start without Wi-Fi's line, closed again")
        assert said == "plain", f"closed again, the line said the {said} text"
    finally:
        if quietly(port) == "5555":
            quietly(close_port, "the port closed afterwards")
        quietly(set_prefs, off_mode=None)
        if not quietly(recorder_answers):
            start_recorder_after()
        quietly(sh, f"am force-stop {PKG}")
    return ("adb tcpip 5555 with the switch off: JemRec left it, Settings said so "
            f"({'on the open screen, and reopened' if followed else 'reopened; the open screen kept the old line'}), "
            "When JemRec is off said anywhere; adb usb: the plain line again")


def _start_without_wifi_line():
    """Settings opened afresh and scrolled to Start without Wi-Fi, and what it
    shows then: the switch's line is under it (scroll_to)."""
    sh("input keyevent KEYCODE_WAKEUP")
    sh("wm dismiss-keyguard")
    sh(f"am force-stop {PKG}")
    sh(f"am start -n {PKG}/.MainActivity")
    tap_until("Settings", "Back", 30, "the Settings gear")
    scroll_to("Start without Wi-Fi")
    return " ".join(html.unescape(t) for t in re.findall(r'text="([^"]*)"', ui()))


def _port_checked_cleanly(port):
    """Every port closed and every note of one forgotten, for a port check's
    start - by `adb usb`, as a computer closes one."""
    set_prefs(start_without_wifi=False, off_mode="KEEP_DEBUGGING", own_port_armed_boot=None,
              port_opened_boot=None, port_failed_boot=None, port_close_failed_boot=None)
    if port() not in ("", "0"):
        adb("usb", timeout=30)
        wait_for(lambda: adb_ready() and port() in ("", "0"), 60, "an earlier port closed")


def _port_put_back(port):
    """A port check's cleanup: the port closed, adb back on the emulator's own
    transport, the switch off, the recorder up."""
    # A port not read (None) may be open still: closed all the same. Left so
    # on the Android 16 AVD, 2026-11-29, its read hung, adbd stayed on the
    # other port, and the unfollow below then dropped the only way in.
    if quietly(port) not in ("", "0"):
        quietly(adb, "usb", timeout=30)
        quietly(wait_for, lambda: _state(home_serial) == "device", 60, "the emulator's own adb back")
    unfollow_port()
    quietly(wifi_on, True)
    quietly(set_prefs, start_without_wifi=False, off_mode=None)
    if not quietly(recorder_answers):
        start_recorder_after()
    quietly(sh, f"am force-stop {PKG}")


def _revived_until_up(what):
    """Revives asked for, each sent without waiting on its reply (adbd may be
    restarting), until the recorder answers."""
    def back():
        diag_cut_off("check")
        return wait_for(lambda: adb_ready() and recorder_answers(), 30, "")

    wait_for(lambda: _quietly(back), 150, what, step=0)


def port_number_own():
    """1.11: whose port it is, told by its number. Start without Wi-Fi on, a
    revive opens JemRec's own number N. Then, away from Wi-Fi - where the
    switch turned off cannot close N yet - a computer's `adb usb` and
    `adb tcpip 5555`, back to back. 1.10 kept a note per boot instead, took
    that 5555 for its own, said so, and closed it at the next revive on Wi-Fi
    (its review round 1). Now, back on Wi-Fi, JemRec leaves 5555, and
    Settings says it is not JemRec's. The number is set by
    the check (own_port_for_check), adb following adbd to it (follow_port)."""
    own = own_port_for_check()
    theirs = "not JemRec's"

    def port():
        wait_for(adb_ready, 30, "adb to the emulator, by either way")
        return sh("getprop service.adb.tcp.port").strip()

    _port_checked_cleanly(port)
    set_prefs(own_port=own)
    start_recorder()
    allow_wifi()
    follow_port(own)
    try:
        log_before = revive_log()
        set_prefs(start_without_wifi=True)

        def opened():
            diag_cut_off("check")
            return wait_for(lambda: adb_ready() and port() == str(own), 30, "")

        wait_on_door(lambda: _quietly(opened), 90, "adbd on JemRec's own number", step=0)
        wait_for(recorder_answers, 60, "the recorder back after adbd's restart")
        assert f"revive: port {own} opened" in revive_since(log_before), "the app never opened its port"

        # Away from Wi-Fi, switched off: nothing can be closed until Wi-Fi.
        wifi_on(False)
        wait_wifi_off()
        set_prefs(start_without_wifi=False)
        log_computer = revive_log()
        # A computer's `adb usb` then `adb tcpip 5555`, back to back.
        adb("usb", timeout=30)
        wait_for(lambda: _state(home_serial) == "device", 60, "the emulator's own adb back after adb usb")
        reach()
        adb("tcpip", "5555", timeout=30)
        wait_for(lambda: adb_ready() and port() == "5555", 60, "the port set by adb tcpip 5555")

        # Back on Wi-Fi, where a port of JemRec's would be closed. No cable on
        # an emulator to have the recorder looked at after adbd's restarts
        # (CableWatch, on a phone): revives asked for until it is back, then
        # two more on Wi-Fi with it up, where a close would be made. Sent
        # without waiting for a reply: a close restarts adbd under the wait.
        wifi_on(True)
        wait_wifi_connected(what="Wi-Fi connected again")
        _revived_until_up("the recorder back after adbd's restarts")
        for _ in range(2):
            diag_cut_off("check")
            time.sleep(10)
        wait_for(lambda: adb_ready() and recorder_answers(), 60, "the recorder up after the revives on Wi-Fi")
        assert port() == "5555", "JemRec closed the port a computer opened"
        assert "closing port" not in revive_since(log_computer), "JemRec asked adbd to close a port it did not open"
        said = _start_without_wifi_line()
        assert theirs in said and "Port 5555" in said, f"Settings did not say whose port 5555 is: {said[:300]}"
        return (f"JemRec's port {own} opened; away from Wi-Fi, switched off, a computer's adb usb and adb tcpip 5555 "
                "back to back; on Wi-Fi again JemRec left 5555, and Settings said it was not JemRec's")
    finally:
        _port_put_back(port)


def port_other_used():
    """1.11: a port someone else opened is used, not moved. Tasker's ADB Wifi
    on a number of its own - here a computer's `adb tcpip P` - and then Start
    without Wi-Fi switched on: before 1.11 JemRec asked adbd for 5555 at once
    and moved the port, Tasker's gone; adbd listens on one at a time. Now
    JemRec leaves P, Settings names P as someone else's, and with Wi-Fi off the
    recorder starts over P."""
    own = own_port_for_check()
    other = other_port_than(own)

    def port():
        wait_for(adb_ready, 30, "adb to the emulator, by either way")
        return sh("getprop service.adb.tcp.port").strip()

    _port_checked_cleanly(port)
    set_prefs(own_port=own)
    start_recorder()
    allow_wifi()
    # JemRec's own number too: moved there by a regression, the AVD stays in
    # reach, the assertion below says why, and the cleanup closes it.
    follow_port(other, own)
    try:
        adb("tcpip", str(other), timeout=30)
        wait_on_door(lambda: adb_ready() and port() == str(other), 60, f"the port set by adb tcpip {other}")
        # No cable on an emulator to have the recorder looked at after adbd's
        # restart (CableWatch, on a phone): revives asked for.
        _revived_until_up("the recorder back after adbd's restart")
        log_before = revive_log()
        set_prefs(start_without_wifi=True)
        # Revives on Wi-Fi, where JemRec's own would be opened - sent without
        # waiting for a reply: an open restarts adbd under the wait.
        for _ in range(2):
            diag_cut_off("check")
            time.sleep(10)
        wait_for(lambda: adb_ready() and recorder_answers(), 60, "the recorder up after the revives on Wi-Fi")
        assert port() == str(other), "JemRec moved a port someone else opened"
        assert "opening port" not in revive_since(log_before), "JemRec asked adbd for its own port over another's"
        said = _start_without_wifi_line()
        assert f"Port {other} is not JemRec's: open" in said, \
            f"Settings did not name the port in use: {said[:300]}"
        # Away from Wi-Fi, the recorder lost: back over P.
        wifi_on(False)
        wait_wifi_off()
        log_off = revive_log()
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: not recorder_answers(), 15, "the recorder gone")
        diag("check", wait=120)
        wait_for(recorder_answers, 60, "the recorder back over the port, no Wi-Fi")
        assert f"revive: connecting on port {other}, no Wi-Fi" in revive_since(log_off), \
            "the revive did not go over the port someone else opened"
        return (f"a computer's port {other} set first; switched on, JemRec left it and Settings named it; "
                "with Wi-Fi off the recorder came back over it")
    finally:
        _port_put_back(port)


def port_note_stale():
    """1.14: this boot's note that JemRec asked adbd for its own port stands
    in for a port property that does not answer, and only for that
    (StartWithoutWifi.notesStale). Left by an ask that never took - the app
    killed between the ask and its read-back, the ask lost on a connection
    that had just died - it counted as an open port for the rest of the boot
    wherever the property read empty (1.11's review, round 2 #4): an empty
    property and one that does not answer were one "cannot be told". Made
    here as such a kill leaves it - the note written, no port set: the debug
    op `port` reads no port of JemRec's at once, and the next revive forgets
    the note and says why."""
    own = own_port_for_check()

    def port():
        wait_for(adb_ready, 30, "adb to the emulator, by either way")
        return sh("getprop service.adb.tcp.port").strip()

    _port_checked_cleanly(port)
    start_recorder()
    boot = int(sh("settings get global boot_count").strip())
    try:
        set_prefs(own_port=own, own_port_armed_boot=boot)
        said = diag("port")
        assert "armed=true" in said, f"the note not written: {said}"
        assert "ours=false" in said, f"a note with no port set taken for JemRec's open port: {said}"
        diag("check", wait=120)
        wait_for(lambda: "own_port_armed_boot" not in app_file(PREFS), 30, "the note forgotten by the revive")
        assert "port: this boot's port notes left, as the property names no port of JemRec's" in log(), \
            "the revive did not say why it forgot the note"
        assert port() in ("", "0"), f"a port opened: {port()}"
    finally:
        quietly(set_prefs, own_port_armed_boot=None)
    assert recorder_answers(), "the recorder stopped answering"
    return f"a note of an ask in boot {boot} with no port set: read as no port of JemRec's, and forgotten by a revive"


def session_proof():
    """1.11: every adb session JemRec makes shows it is the phone's shell
    before anything goes over it (AdbTransport.prove, ShellProof): it reads
    back a value JemRec has just written to its own external files folder,
    which the phone's shell can read. The debug build's stand-in
    (diag standin) answers as a session that is not the shell would: with it
    on, a revive does not start the recorder, and its log says why.

    1.14 (WirelessConnect): a port whose session is not the shell is passed
    over and looked past, and a revive that found no session shown on any
    port says UNPROVED - not NOT_FOUND, which the header read as a Wi-Fi not
    allowed, and after which a revive could switch Wireless debugging off and
    on. With the stand-in on every session, adbd's own port is the one passed
    over: an AVD has one adbd, so the look after it finds nothing more, and
    the outcome is UNPROVED - the attempt names the port, no off and on is
    made, and the header's cause is CANNOT_START. A look past another app's
    port that finds adbd needs a second listener an AVD does not have: it is
    WirelessConnectTest's and AdbdFinderTest's. A connect
    on the classic door - every start off Wi-Fi, and the reconnect after the
    port changes - is let go the same way, and so is a session that answers
    nothing, once the proof's time is up. With the stand-in off, the next
    revive starts the recorder.

    The connects are made with the recorder up, after it is back: a revive
    then finds it answering and makes no session. With it down, the
    keep-alive's heartbeat revived in the middle of them on the Android 17
    AVD (the seventh full run, 2026-11-30). The app has one adb session, so
    each failed proof closed the other's session, and the check's connect
    was told its own was gone before its proof (AdbTransport.GONE). The
    port checks before this one switch Start without Wi-Fi, which updates
    the heartbeat, and it ran within minutes of this check on every AVD in
    the sixth and seventh full runs."""
    start_recorder()
    log_before = revive_log()
    # The classic door adbd listens on: the port set, or an emulator's 5555.
    set_port = sh("getprop service.adb.tcp.port").strip()
    door = int(set_port) if set_port.isdigit() and int(set_port) > 0 else 5555
    try:
        diag("standin", "--es", "as", "wrong")
        # The session start_recorder made was proved when it was made, and a
        # revive goes on using it: dropped, so that the next one is new (the
        # Android 16 AVD, 2026-11-27, restarted the recorder over the old one).
        diag("disconnect")
        sh("pkill -f '[c]om.jemcik.jemrec.shell.Main'")
        wait_for(lambda: not recorder_answers(), 15, "the recorder gone")
        diag("check", wait=120)
        time.sleep(3)
        assert not recorder_answers(), "the recorder was started over a session that did not show itself as the shell"
        said = revive_since(log_before)
        assert "did not show itself as the phone's shell" in said, "the revive did not say why it started nothing"
        assert "revive: no ADB session (UNPROVED)" in said, f"not said UNPROVED: {said[-600:]}"
        assert "switching off and on" not in said, "Wireless debugging was switched off and on after UNPROVED"
        passed = re.findall(r"autoConnect: UNPROVED; not the phone's shell: (\d+)", log())
        assert passed, "no attempt named the port passed over"
        cause = re.search(r'<string name="recorder_down_cause">(\w+)</string>', app_file(PREFS))
        assert cause and cause.group(1) == "CANNOT_START", \
            f"the header's cause: {cause.group(1) if cause else 'none'}, not CANNOT_START"
    finally:
        quietly(diag, "standin", "--es", "as", "none")
    diag("check", wait=120)
    wait_for(recorder_answers, 60, "the recorder back once sessions show themselves as the shell again")
    try:
        diag("standin", "--es", "as", "wrong")
        # The revive's session, proved: dropped, or the connect below would
        # find it up and dial nothing (AdbTransport.connect).
        diag("disconnect")
        said = diag("connect", "--ei", "port", str(door))
        assert f"connect failed: the session on {door} did not show itself as the phone's shell" in said, said
        # One that answers nothing: let go when the proof's time is up
        # (AdbTransport.PROOF_MS, 10 s), and the line says how long it took.
        diag("standin", "--es", "as", "silent")
        said = diag("connect", "--ei", "port", str(door), wait=60)
        assert "did not show itself as the phone's shell" in said, said
        took = re.search(rf"connect: the session on {door} did not show itself as the phone's shell \((\d+) ms\)", log())
        assert took and int(took.group(1)) >= 10_000, f"the silent session's proof: {took.group(0) if took else 'no line'}"
    finally:
        quietly(diag, "standin", "--es", "as", "none")
    assert recorder_answers(), "the recorder stopped answering during the connects"
    return (f"with the debug stand-in, a revive passed over {passed[-1]}, started nothing and said UNPROVED "
            f"(no off and on, header CANNOT_START); a connect on {door} was let go, "
            f"one answering wrong at once and one silent after {int(took.group(1)) / 1000:.1f} s; without it, "
            "the next revive started the recorder")


def background():
    """The daemon watches `dumpsys activity exit-info` for this phone killing
    JemRec in the background, and wakes the app to warn when it sees a new one
    (Checks.backgroundKillStamp picks a system kill out of the record).

    What is checkable here is that the watch runs and parses the device's real
    exit-info at this API level - the log line with its baseline. The kill
    itself cannot be simulated: a stock emulator never kills an app the way a
    vendor power manager does (reason OTHER/FREEZER), and the app-side warning
    is gated on there being a vendor auto-start screen, which an emulator has
    none of. The filter that passes over the user's own Force stop is
    unit-tested (ChecksTest), and the parser reads the Honor's real exit
    records (the 13:52 kill, 2026-10-25). The stop WARNING itself has not been
    seen on a phone yet: in every later try the Honor froze JemRec instead of
    killing it - the freeze warning is the one shown live.

    From Android 15, the open check's other source too: the app's own start
    record says whether it began stopped. A Force stop makes one to read,
    and checks it is not taken for the phone's doing."""
    daemon_log = "cat /data/local/tmp/jemrec-capture.out"
    start_recorder()  # the kill-watch starts with the daemon, like the others
    wait_for(lambda: "killwatch: watching" in sh(daemon_log), 15,
             "the kill-watch to read exit-info")
    line = next(l for l in sh(daemon_log).splitlines() if "killwatch: watching" in l)
    watching = line.split("] ", 1)[-1] if "] " in line else line.strip()
    if int(sh("getprop ro.build.version.sdk").strip()) < 35:
        return watching + "; no start records before Android 15"
    # Android 15's record of the app's own start, which the open check reads
    # to tell a stop that left JemRec stopped (BackgroundKill.startedStopped).
    # A Force stop leaves it stopped too, so the next open is marked - and as
    # the user's own (reason 10) it must not be warned of.
    opens = lambda: [l for l in revive_log().splitlines() if "backgroundkill: on open" in l]
    before = len(opens())
    sh(f"am force-stop {PKG}")
    sh(f"am start -n {PKG}/.MainActivity")
    wait_for(lambda: len(opens()) > before, 20, "the open check to run")
    seen = opens()[-1]
    assert "started stopped true" in seen and "newest exit reason 10 " in seen and "nothing new" in seen, seen
    return watching + "; a Force stop's open read as started stopped, not warned of"


def update_not_a_kill():
    """JemRec updated while it plays a recording - a foreground service, so
    working - is not told as stopped in the background. Where a restart of
    the process was already on its way, Android files the update's exit as
    reason 13 at the restart's time (AOSP: ProcessList's invalid start,
    AppExitInfoTracker overwriting the update's record), and on the Honor
    JemRec said it was stopped in the background after a reinstall (1.4).
    Read from the app's own exit-record checks after the update, in its
    revive log: an AVD has no vendor screen, so a warning is only noted
    here, never posted. Only where the image files the update as reason 13
    is the update's rule (BackgroundKill.UPDATE_MS) what passed it, and the
    result says which of three it read: a reason-13 exit taken for the
    update's; the update filed by its own reason, the rule not reached; or
    a newest exit outside the update's minute, the update's exit not read at
    all (1.14's review rounds 1 and 2). A reason-13 exit at the update not
    taken for it fails."""
    seconds, name = played_recording()
    before = revive_log()
    checks = lambda: [l for l in revive_since(before).splitlines() if "backgroundkill:" in l]
    try:
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: tap_recording(STRANGER_OUT, name, seconds), 30, "the recording's row to tap")
        wait_for(lambda: session_is("PLAYING"), 10, "the recording to play")
        adb("install", "-r", APK, check=True, timeout=SLOW_ADB_S)
        sh(f"am start -n {PKG}/.MainActivity")
        wait_for(lambda: any("backgroundkill: on open" in l for l in checks()), 20, "the open check after the update")
    finally:
        sh(f"am force-stop {PKG}")
    seen = checks()
    told = [l for l in seen if "warning of" in l]
    assert not told, f"the update told as a stop in the background: {told}"
    newest = re.search(r"newest exit (reason \d+ importance \d+)[^;]*?( \(JemRec's update\))?;", seen[-1])
    assert newest, seen[-1]
    if newest.group(1).startswith("reason 13 ") and not newest.group(2):
        raise AssertionError(f"a reason-13 exit at the update not taken for it: {seen[-1]}")
    if not newest.group(2):
        note = "; the update's rule not exercised: the newest exit is not within the update's minute"
    elif newest.group(1).startswith("reason 13 "):
        note = ""
    else:
        note = "; the reason-13 rule not exercised: this image files the update by its own reason"
    return f"updated while playing: newest exit {newest.group(1)}{newest.group(2) or ''}; not told{note}"


def off_just_left():
    """Off from the background, JemRec 20 s off the screen and no call up: the
    process lives. CallMonitorService.stop is a plain start, and the service
    went to the foreground at every start, which Android refused:
    ForegroundServiceStartNotAllowedException, and the process gone, on all
    four AVDs, 2026-11-05 (first in a full run on Android 12, 28 s off the
    screen). 2 s off the screen it was allowed, and so was a tap on the tile
    20 s off, on 12 and 17. An Off that waited behind a revive, the app closed
    from Recents meanwhile, has neither: read from the code, not run."""
    def in_front():
        return PKG in sh("dumpsys activity activities | grep -E 'topResumedActivity|ResumedActivity:'")

    sh(f"am start -n {PKG}/.MainActivity")
    wait_for(in_front, 15, "JemRec on the screen")
    sh("input keyevent KEYCODE_HOME")
    wait_for(lambda: not in_front(), 15, "JemRec off the screen")
    time.sleep(20)
    process = sh(f"pidof {PKG}").strip()
    assert process, "no process to watch"
    try:
        diag("switch", "--ez", "on", "false")
        time.sleep(3)
        assert sh(f"pidof {PKG}").strip() == process, "the process went"
    finally:
        quietly(diag, "switch", "--ez", "on", "true")
    return "the process lived"


def self_test():
    report = diag("selftest")
    assert "PASS" in report, report
    assert "tracking:  on" in report, report
    return next(l.split("] ", 1)[1] for l in report.splitlines() if "PASS" in l)


def reminder_up():
    """OffReminder's notification, by its ID."""
    return re.search(rf"NotificationRecord\(.*pkg={PKG} .*id=41 ", sh("dumpsys notification --noredact")) is not None


def off_reminded(after_s):
    """JemRec switched off, its reminder due in [after_s] seconds and not the
    hour: when that is, by this Mac's clock, and the target `cmd
    jobscheduler` takes for its job. Read once, while the delay runs
    (delayed_job)."""
    diag("switch", "--ez", "on", "false", "--ei", "remind_after_s", str(after_s))

    def queued():
        # Timed from before the dump, whose word the delay is: a slow one
        # would put the due time late.
        read_at = time.monotonic()
        found = delayed_job("OffReminderWork", after_s - 10, after_s + 1, after_s)
        return found and (read_at, found)
    read_at, (namespace, job, due_in) = wait_for(queued, 10, "the reminder queued in JobScheduler")
    return read_at + (after_s if due_in is None else due_in), f"{f'-n {namespace} ' if namespace else ''}{PKG} {job}"


def off_reminder():
    """"JemRec is still off" (OffReminder, 1.21), its hour cut to seconds by
    the debug build - but for one off as the app's own, whose job is read to
    be an hour away. JemRec left off, it comes - not before its time, and no
    job is left or queued to say it again - and Turn on, tapped in the shade,
    opens JemRec, has it on and the notification gone, the recorder the same,
    and a call recorded. Left with Back - which from Android 14 ends a window
    the launcher did not open, its task left in Recents with the link as its
    first intent - switched off and opened from Recents, it stays off: before
    DeepLink.offer refused a link from Recents, it came on by itself (the 16
    AVD, 2026-12-20). On again before the time, nothing comes and no job is
    left; with Remind me switched off on its screen, nothing either. Then
    what Android does to a job: force-stopped, it comes at JemRec's next start
    (WorkManager's ForceStopRunnable); JemRec's process ended and the phone in
    Doze, it waits, and comes once Doze ends; and the phone restarted before
    its time, it comes after the restart. That one last, as JemRec is set up
    again after it; and not near the force stop: Android writes that an app
    is stopped no more up to 10 s later (PackageManagerService,
    WRITE_SETTINGS_DELAY), and `adb reboot`, which ends the phone without
    Android's own shutdown, 3 s after JemRec was opened again left it stopped
    after the boot - never started, no reminder in 5 min, on the 12 and 16
    AVDs, 2026-12-20. `svc power reboot` shuts down as a user's restart does.

    JobScheduler keeps a delay loosely (wifi_back), so a job past its time
    that has not run is run with Android's own tool - but not the three
    after Doze, a force stop and a restart, where that it runs by itself is
    the point."""
    def comes(due_at, target):
        time.sleep(max(0.0, due_at - 5 - time.monotonic()))
        assert not reminder_up(), "the reminder before its time"
        time.sleep(max(0.0, due_at + 3 - time.monotonic()))
        try:
            wait_for(reminder_up, 5, "")
        except TimeoutError:
            sh(f"cmd jobscheduler run -f {target}")
            wait_for(reminder_up, 30, "the reminder, its job run once it was due")

    def in_front():
        return PKG in sh("dumpsys activity activities | grep -E 'topResumedActivity|ResumedActivity:'")

    def tasks():
        """JemRec's tasks in Recents: each one's number, and its first intent."""
        return re.findall(rf"Task\{{\S+ #(\d+) [^\n]*A=\d+:{re.escape(PKG)}\b[^\n]*\n(?:[^\n]*\n){{0,6}}?\s*intent=\{{([^}}]*)\}}",
                          sh("dumpsys activity recents"))

    def switched_off():
        return 'name="recorder_enabled" value="false"' in app_file(PREFS)

    set_prefs(off_mode=None, off_reminder=None)
    start_recorder()
    recorder = daemon_pid()
    said = []
    restarted = False
    settled = True
    try:
        sh("input keyevent KEYCODE_HOME")
        # No window of JemRec's: Turn on's begins a task of its own, the link
        # its first intent, as on a phone where JemRec was not open. Its
        # process goes with them, as by a swipe from Recents.
        for number, _ in tasks():
            sh(f"am stack remove {number}")
        due_at, target = off_reminded(20)
        comes(due_at, target)
        notes = sh("dumpsys notification --noredact")
        assert "Calls are not being recorded." in notes, "the reminder without its words"
        # "unknown" to `get-job-state`: gone, not waiting for another hour.
        wait_for(lambda: "unknown" in sh(f"cmd jobscheduler get-job-state {target}"), 10,
                 "no job left once it was said")
        assert not delayed_job("OffReminderWork", 3590, 3601, 60), "another hour queued once it was said"
        wait_for(lambda: not in_front(), 10, "JemRec off the screen before the tap")
        sh("cmd statusbar expand-notifications")

        def turned_on():
            if in_front():
                return True
            if not shade_button(lambda text: text == "JemRec is still off", "Turn on"):
                return False
            try:
                return wait_for(in_front, 5, "")
            except TimeoutError:
                return False
        try:
            wait_for(turned_on, 30, "", step=1)
        except TimeoutError:
            raise TimeoutError(f"JemRec not opened by Turn on; on screen then: {_screen_words()}")
        wait_for(lambda: header_says("Ready to record"), 30, "JemRec on, by its header")
        assert not reminder_up(), "the reminder still up with JemRec on"
        assert daemon_pid() == recorder, "the recorder was restarted for nothing"
        sh("logcat -c")
        ring_in(STRANGER_IN, ring_s=2, talk_s=6)
        _, seconds, _ = saved()
        assert seconds > 4, f"after Turn on: saved {seconds:.1f} s of a 6 s call"
        said.append(f"it came, and Turn on had a call recorded, {seconds:.1f} s")

        assert any("com.jemcik.jemrec.OPEN" in intent for _, intent in tasks()), \
            f"no task of JemRec's begun by the link: {tasks()}"
        # Back in JemRec, not in the call's screen.
        wait_for(in_front, 10, "JemRec in front before Back")
        # Android's own word for a window ended, in the events log from here.
        sh("logcat -b events -c")
        sh("input keyevent KEYCODE_BACK")
        wait_for(lambda: not in_front(), 10, "JemRec left with Back")
        # From 14 Back ends the window; before, it moves it back, and Recents
        # brings that window as it was (ActivityClientController).
        ends = int(sh("getprop ro.build.version.sdk").strip()) >= 34
        if ends:
            # Ended once the launcher is idle; Android's own timeouts for
            # it are 10 s, more on a loaded Mac. Read in the tasks' own
            # records: on 14, 15 and 17 the rest of the dump still named
            # the window 30 s after Android had ended it and removed its
            # task, 0.2 s after Back (2026-12-21). A dump with no header,
            # adb lost, holds no record either: not taken for an end.
            def ended():
                dump = sh("dumpsys activity activities")
                return "ACTIVITY MANAGER ACTIVITIES" in dump and windows(dump) == 0
            wait_for(ended, 30, "JemRec's window ended by Back")
        else:
            # A window ended stays in the records until it is destroyed:
            # the event says at once whether Back ended it.
            assert not re.search(rf"wm_finish_activity: \[[^\]]*{re.escape(PKG)}/\.MainActivity",
                                 sh("logcat -b events -d")), "Back ended JemRec's window, where 12 and 13 keep it"
            assert windows() == 1, f"{windows()} windows of JemRec's after Back, where 12 and 13 keep one"
        diag("switch", "--ez", "on", "false")
        sh("input keyevent KEYCODE_HOME")
        width, height = (int(v) for v in re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])

        def from_recents():
            # Its card is the newest, in the middle; a tap can be lost.
            if in_front():
                return True
            sh("input keyevent KEYCODE_APP_SWITCH")
            time.sleep(2)
            sh(f"input tap {width // 2} {height // 2}")
            try:
                return wait_for(in_front, 5, "")
            except TimeoutError:
                return False
        try:
            wait_for(from_recents, 30, "", step=1)
        except TimeoutError:
            raise TimeoutError(f"JemRec not opened from Recents; on screen then: {_screen_words()}")
        time.sleep(3)
        assert switched_off(), "opened from Recents, JemRec turned itself on: the link was taken again"
        said.append("opened from Recents, still off" + ("" if ends else " (Back keeps the window before 14)"))
        diag("switch", "--ez", "on", "true")

        # As the app's own off has it, an hour; and On again takes it.
        diag("switch", "--ez", "on", "false")
        wait_for(lambda: delayed_job("OffReminderWork", 3590, 3601, 15), 10, "a reminder an hour away at an off")
        diag("switch", "--ez", "on", "true")
        wait_for(lambda: not delayed_job("OffReminderWork", 3590, 3601, 60), 10, "the hour's job gone with an On")
        due_at, target = off_reminded(15)
        diag("switch", "--ez", "on", "true")
        wait_for(lambda: "unknown" in sh(f"cmd jobscheduler get-job-state {target}"), 10, "the job gone with an On")
        time.sleep(max(0.0, due_at + 5 - time.monotonic()))
        assert not reminder_up(), "a reminder with JemRec on"
        said.append("on before its time, none")

        open_settings_row("When JemRec is off", "Remind me", "When JemRec is off, its screen")
        tap_until("Remind me", lambda: 'name="off_reminder" value="false"' in app_file(PREFS), 15, "Remind me saved off")
        due_at, target = off_reminded(15)
        time.sleep(max(0.0, due_at + 3 - time.monotonic()))
        if "offreminder: nothing to say" not in log():
            sh(f"cmd jobscheduler run -f {target}")
        wait_log(r"offreminder: nothing to say", 30, "the reminder's job to end with nothing said")
        assert not reminder_up(), "a reminder with Remind me off"
        set_prefs(off_reminder=None)
        diag("switch", "--ez", "on", "true")
        said.append("with Remind me off, none")

        due_at, _ = off_reminded(15)
        stop_for_good()
        time.sleep(max(0.0, due_at + 5 - time.monotonic()))
        assert not reminder_up(), "the reminder of a force-stopped JemRec"
        sh(f"am start -W -n {PKG}/.MainActivity")
        wait_for(reminder_up, 60, "the reminder at the start after a force stop")
        said.append("force-stopped, at the next start")
        diag("switch", "--ez", "on", "true")
        wait_for(lambda: not reminder_up(), 10, "the reminder gone with an On")

        sh("input keyevent KEYCODE_HOME")
        wait_for(lambda: not in_front(), 10, "JemRec off the screen")
        # Android stops the activity first: before that `am kill` leaves it.
        time.sleep(2)
        due_at, _ = off_reminded(25)

        def process_ended():
            # Asked again while it works: `am kill` leaves one that is in use.
            sh(f"am kill {PKG}")
            return not sh(f"pidof {PKG}").strip()
        # Its process ended: WorkManager's own timer runs in it, where Doze
        # does not reach while the process is up and not frozen.
        wait_for(process_ended, 10, "JemRec's process ended")
        sh("dumpsys battery unplug")
        sh("input keyevent KEYCODE_SLEEP")
        forced = sh("dumpsys deviceidle force-idle")
        assert sh("dumpsys deviceidle get deep").strip() == "IDLE", f"not put in Doze: {forced.strip()}"
        time.sleep(max(0.0, due_at + 15 - time.monotonic()))
        assert sh("dumpsys deviceidle get deep").strip() == "IDLE", "out of Doze before its time"
        assert not reminder_up(), "the reminder in Doze: the job was not held"
        sh("dumpsys deviceidle unforce")
        sh("dumpsys battery reset")
        sh("input keyevent KEYCODE_WAKEUP")
        sh("wm dismiss-keyguard")
        out_at = time.monotonic()
        # Up to 10 min: a job JemRec's keep-alive asked for in 60 s ran after
        # 299 s on the 17 AVD, its screen on (wifi_back).
        wait_for(reminder_up, 600, "the reminder once out of Doze", step=2)
        said.append(f"in Doze held, its process ended, {time.monotonic() - out_at:.0f} s after it")

        diag("switch", "--ez", "on", "true")
        wait_for(lambda: not reminder_up(), 10, "the reminder gone with an On")
        due_at, _ = off_reminded(45)
        restarted = True
        sh("svc power reboot")
        wait_for(lambda: not adb_ready(), 90, "the phone to go down")
        # Read as boot() reads it: early in a boot the shell can hang.
        wait_for(lambda: adb_ready() and on(serial, "getprop sys.boot_completed", timeout=10).strip() == "1",
                 BOOT_TIMEOUT_S, "the phone back after a restart", step=2)
        wait_for(reminder_up, 600, "the reminder after a restart of the phone", step=2)
        said.append(f"the phone restarted, {time.monotonic() - due_at:+.0f} s against its time")
        return "; ".join(said)
    finally:
        if restarted:
            # As after any boot: settled, then the radio, Wi-Fi allowed, JemRec
            # installed and set up, its recorder started.
            try:
                settle(home_serial, avd or avd_name())
                set_up(APK)
            except Exception as e:
                settled = False
                boot_after_check(f"a setup after the phone's restart that failed: {e}")
        else:
            # Up first: a force-stopped app takes no diag broadcast.
            quietly(sh, f"am start -W -n {PKG}/.MainActivity")
        # Not after a setup that failed: each step would wait out a dead adb,
        # and the fresh boot asked for puts it all back.
        if settled:
            quietly(sh, "dumpsys deviceidle unforce")
            quietly(sh, "dumpsys battery reset")
            quietly(sh, "input keyevent KEYCODE_WAKEUP")
            quietly(sh, "wm dismiss-keyguard")
            quietly(sh, "cmd statusbar collapse")
            quietly(no_call_left)
            quietly(diag, "switch", "--ez", "on", "true")
            quietly(set_prefs, off_reminder=None)
            quietly(sh, "input keyevent KEYCODE_HOME")


CHECKS = [ringing, ringing_gap, unanswered, incoming, after_call_status, quick_redial, rules, succession, caller_id, number_names, self_test,
          answering, greeting_hangup, greeting_hangup_by_user, call_back, message_recorder_lost, answer_rules,
          answer_strangers, answer_after_call, answer_during_voip, mute_after_app_call,
          answer_after_emergency, answer_takeover_ask_first, phone_calls_off, test_call_wifi, greeting_moves, greeting_file, app_call, mode_switch, quiet_side,
          speaker_leak, ear_echo, loud_enough, app_call_in_front, app_call_ringing, app_call_not_listed,
          messenger_recorder_lost, decoder_pause, quality, mono_capture, settings_drift, side_capture,
          background_playback, both_ears, raise_to_listen, seek_preroll, speed_and_pauses, recording_details, all_calls_with, one_window, search_field, process_death, settings_file, language, right_to_left,
          recently_deleted, recently_deleted_folder, aftercall_delete_undo, looks, reinstall, cable, cable_held_back, usb_debugging, adbd_stopped,
          hide_developer_options,
          debugging_off, debugging_off_hidden, developer_options_read, off_after_call, off_just_left, off_reminder, background, update_not_a_kill, allow_this_wifi, framework_restart_reads,
          framework_restart_message, framework_restart_own_call, unlocking_start,
          wireless_between_starts, users_wireless_hidden, mdns_silent, usb_mode,
          usb_default_lock, ask_button,
          refused_grant,
          listener_grant, keep_paired, pairing_card,
          new_messengers, newest_version, opus_valid, notifications_off, folder_lost, folder_out_of_reach,
          folder_of_many, other_apps_files, killed_mid_save, power_cut, early_end, doze,
          # Late, these three: they turn the emulator's Wi-Fi off and on, and
          # a simulated Wi-Fi that does not come back would fail every check
          # after them - so the checks after them start the recorder themselves.
          stopped_early, wifi_back, start_without_wifi,
          # After it, each closing any port and forgetting JemRec's notes
          # first: a computer's 5555, then JemRec's own number and a
          # computer's 5555 after it, then another's number used (1.11).
          port_opened_elsewhere, port_number_own, port_other_used,
          # A note of an ask that never took, forgotten (1.14).
          port_note_stale,
          # Every session shown to be the phone's shell before use (1.11).
          session_proof,
          # And after them, this one. Put here when wifi_back, then two checks
          # after it, saw a kick's 30 s retry come after 5 minutes on the
          # Android 16 and 17 AVDs (2026-11-17) and passed run alone - put
          # down then to the restricted standby bucket's aftermath, not shown.
          # Since 1.2.1 wifi_back runs that retry itself (Android's own
          # timing measured loose), so the order no longer guards it; kept,
          # as it costs nothing. It needs only the recorder up.
          battery_restricted,
          # The audio server ended mid-call: last, as the server it brings
          # back is a new one for every check after it - and held down.
          audio_server_restart, stall_told]


# --- which checks a run takes --------------------------------------------------------
#
# A run need not take all of CHECKS: the core ones, and those tagged for the
# files a change touched (--changed). A change with no platform tag runs them
# on the Android 12 and 17 AVDs. One with a platform tag (PLATFORM_TAGS)
# runs them all on 16 (DEPTH_SDKS); on 12 and 17 the core, and those of them
# that take another path by Android version (VERSIONED); on 13, 14 and 15
# the core, and those whose path changes there. Up to 1.29.2, 12 ran them
# all, and 13 to 15 every version-specific one: a release that reached
# everything took 184 min, and takes 125 so (worked out from the checks'
# medians, tmp/shorter-emulator-runs/PLAN.md, 2026-12-29). A build file, or a
# file no pattern maps, takes every check that way; an SDK change, and the
# weekly run (full_run_due), every check on all six (--full). Big suites elsewhere run in full on one or two
# versions and a short named set on the others, the whole matrix on a
# schedule - Firefox, DuckDuckGo, AndroidX; the oldest version plus a recent
# one per change - Now in Android, NewPipe, AntennaPod: tmp/version-split/
# PLAN.md, 2026-11-30. The pick is per check, by path: we are two modules.

# Checks not run on one Android version for a defect of its emulator image:
# (check, API level) -> (since, why). Only by the user's decision
# (CLAUDE.md); every run's summary lists them, and --with-quarantined runs
# them, reported apart.
QUARANTINE = {
    # It moves a test call's greeting across the call's audio paths, and the
    # 17 image's audio server crashes as they close (audioserver_patchtrack,
    # the emulator's own, AUDIOSERVER_NAMED): it failed 14 first tries of 23
    # there from 2026-11-19, both tries in 9. Its Android 14 and later path
    # still runs on 16, where it passed 22 of 22.
    ("greeting_moves", "37"): ("2026-11-29", "the 17 image's audio server crashes as a call's audio path closes"),
}

# One check for each part every change can break: an outgoing call and one
# nobody answered, an incoming one, the link to the recorder, the answering
# machine, the file format, the three looks, the app back after its process
# was killed, the revive, the trash.
CORE = ("ringing", "unanswered", "incoming", "self_test", "answering", "opus_valid", "looks",
        "process_death", "usb_debugging", "recently_deleted")

TAGS = {
    "call": ("ringing", "ringing_gap", "unanswered", "incoming", "after_call_status", "quick_redial", "rules", "succession", "caller_id",
             "number_names", "self_test", "quality", "mono_capture", "side_capture", "app_call", "mode_switch",
             "app_call_in_front", "app_call_ringing", "app_call_not_listed", "stopped_early", "early_end", "doze",
             "audio_server_restart", "stall_told", "power_cut", "framework_restart_reads", "framework_restart_message",
             "framework_restart_own_call", "unlocking_start", "quiet_side", "speaker_leak", "ear_echo", "loud_enough",
             "aftercall_delete_undo", "folder_out_of_reach", "other_apps_files", "phone_calls_off"),
    "answer": ("answering", "greeting_hangup", "greeting_hangup_by_user", "call_back", "message_recorder_lost",
               "answer_rules", "answer_strangers", "answer_after_call",
               "answer_during_voip", "mute_after_app_call",
               "answer_after_emergency", "answer_takeover_ask_first", "phone_calls_off", "test_call_wifi", "greeting_moves",
               "greeting_file", "side_capture", "framework_restart_message", "framework_restart_own_call"),
    "messenger": ("answer_during_voip", "mute_after_app_call", "app_call", "mode_switch", "app_call_in_front", "app_call_ringing",
                  "app_call_not_listed", "messenger_recorder_lost", "new_messengers", "phone_calls_off", "quiet_side", "speaker_leak",
                  "ear_echo", "loud_enough"),
    # audio_server_restart reads a saved call's 800 levels (waveform_levels).
    # other_apps_files reads what the media controls call a file.
    "play": ("decoder_pause", "background_playback", "both_ears", "raise_to_listen", "seek_preroll", "speed_and_pauses", "other_apps_files",
             "audio_server_restart"),
    "revive": ("cable", "cable_held_back", "usb_debugging", "adbd_stopped", "hide_developer_options", "debugging_off",
               "debugging_off_hidden", "off_after_call", "off_just_left", "off_reminder",
               "settings_drift",
               "background", "update_not_a_kill", "stopped_early", "doze", "battery_restricted", "wifi_back", "messenger_recorder_lost",
               "message_recorder_lost", "framework_restart_reads", "framework_restart_message",
               "framework_restart_own_call", "unlocking_start",
               # The revive's own rules for Wireless debugging, its files' tag.
               "wireless_between_starts", "users_wireless_hidden"),
    "debugging": ("allow_this_wifi", "framework_restart_reads", "framework_restart_message",
                  "framework_restart_own_call", "wireless_between_starts", "users_wireless_hidden", "mdns_silent", "usb_mode", "usb_default_lock",
                  "start_without_wifi", "port_opened_elsewhere", "port_number_own", "port_other_used",
                  "port_note_stale",
                  "session_proof", "keep_paired", "listener_grant", "refused_grant", "pairing_card", "debugging_off",
                  "hide_developer_options", "debugging_off_hidden", "developer_options_read", "off_after_call"),
    "ask": ("answer_takeover_ask_first", "phone_calls_off", "ask_button", "notifications_off", "usb_default_lock", "battery_restricted"),
    "save": ("caller_id", "number_names", "after_call_status", "audio_server_restart", "opus_valid", "recently_deleted",
             "recently_deleted_folder", "aftercall_delete_undo", "folder_lost", "folder_out_of_reach", "folder_of_many", "other_apps_files",
             "killed_mid_save", "recording_details", "reinstall",
             "early_end", "power_cut"),
    "screens": ("looks", "recording_details", "all_calls_with", "one_window", "search_field", "process_death", "settings_file", "language", "right_to_left", "notifications_off", "newest_version",
                "new_messengers", "pairing_card", "folder_out_of_reach", "folder_of_many", "off_reminder"),
    # What only the two language checks read, or read of a file whose own tags are
    # another's: the text, the notifications said again in another language.
    "language": ("language", "right_to_left"),
}
# Where Android's versions differ under the code: a change to it is checked
# on all six (spread).
PLATFORM_TAGS = {"call", "answer", "messenger", "play", "revive", "debugging", "ask"}
# Every Android version JemRec supports (minSdk 31), by its AVD.
AVDS = {"31": "jemrec-api31-0.14", "33": "jemrec-api33", "34": "jemrec-api34", "35": "jemrec-api35",
        "36": "jemrec-api36", "37": "jemrec-api37.2"}
SDKS = tuple(AVDS)
# The oldest and the newest: every check of a change with no platform tag,
# and of a platform change the core and every version-specific check (VERSIONED). 17
# keeps them all, not only the ones whose path changes there: Android still
# changes under it, as its own quarterly update did by hiding Wireless
# debugging (#244), which no table of ours could name.
TWO_SDKS = ("31", "37")
# Every check a platform change picks: 16, with every path that starts at 14
# or 15 and a quarter of 17's emulator faults (9 first tries failed in the
# seven full runs to 2026-11-29, 34 on 17). Up to 1.29.2 12 ran them all too,
# 56 min of checks with one path on every version. What that found on 12
# alone, or a version-specific check on 13, 14 or 15 where its path does not
# change, is KEPT_ON's. A call Android 12 does not have, the kind AntennaPod
# keeps its oldest level for (PR #8097), is lint's to find (:daemon-lint and
# lint's NewApi); and the weekly run has every check on all six.
DEPTH_SDKS = ("36",)
# The versions between: of a platform change, the core and the checks whose
# path changes there.
BETWEEN_SDKS = tuple(sdk for sdk in SDKS if sdk not in DEPTH_SDKS + TWO_SDKS)
# The checks a platform change that picks them still runs on a version where
# nothing else would have them run: those that found a bug of JemRec's there
# alone, and the two that make the same trouble as one of them. By every
# failure on record on one version alone that the rest of the rule would have
# skipped (2026-11-17 to 2026-12-29, tmp/shorter-emulator-runs/skipped.py),
# and 0.24's from before the record.
KEPT_ON = {
    # 0.24's answering during another app's call. And 1.16.1's call that ran on
    # and stayed muted: Android's framework, restarted, lost the call to a race
    # of its own, met on 12 in one run of three to 13
    # (framework_restart_message's docstring) - so the two beside it too, which
    # restart it the same way.
    "31": ("answer_during_voip", "framework_restart_message", "framework_restart_reads",
           "framework_restart_own_call"),
    # 1.13.5's crash as Android took a decoder away: its watchdog is on 12 and
    # 13 alone, and it came on 13 in a run that passed on 12.
    "33": ("decoder_pause",),
}

# The checks that take another path by Android version: the API levels each
# branches at (the first level of the new path). tools/tests holds this to
# the checks' own reads of the version; the ones that read none and still
# differ are in VERSIONED_UNREAD, with why. A platform change runs those of
# its checks named here beside the core: all of them on 12 and 17, and on 13,
# 14 and 15 those whose path changes there (spread).
VERSIONED = {
    "greeting_moves": (33, 34), "mode_switch": (34,), "quiet_side": (34,), "speaker_leak": (34,), "ear_echo": (34,), "loud_enough": (34,),
    "app_call_in_front": (34,), "app_call_ringing": (34, 35),
    "app_call_not_listed": (35,),
    "messenger_recorder_lost": (34,), "decoder_pause": (34,), "wireless_between_starts": (34,),
    # Hidden by Android itself on 17 (its own read), by the debug build before.
    "users_wireless_hidden": (37,),
    "usb_mode": (34,), "new_messengers": (34,), "phone_calls_off": (34,), "notifications_off": (33, 34), "start_without_wifi": (33,),
    # battery_restricted: a messenger's call from 14 (its own read), and
    # JobScheduler's dump, which says it by version: a job's line adds its
    # namespace from 14 and names its worker from 16 (the AVDs, 2026-11-30),
    # and 17 writes the hold otherwise than 12 (keepalive_jobs).
    "background": (35,), "battery_restricted": (34, 36, 37), "ask_button": (34, 35), "wifi_back": (34, 36),
    "power_cut": (37,), "folder_out_of_reach": (37,), "search_field": (37,), "test_call_wifi": (33,), "greeting_hangup_by_user": (33,),
    "greeting_hangup": (33,), "call_back": (34, 35), "developer_options_read": (37,),
    "off_after_call": (37,),
    # Back at 34 (its own read), and its job found in JobScheduler's dump,
    # which differs at 34 and 36 (delayed_job).
    "off_reminder": (34, 36),
    # What the emulator's call has in it at 33 (its own read), and Android's
    # decoder, which could not be given an MP3's or a WAV's end as other
    # files' until 15 (BlockCodec.untrimmed, PlainSound).
    "greeting_file": (33, 35),
    # JemRec's own language from 13, the phone's on 12 (its own read).
    "language": (33,), "right_to_left": (33,),
}
VERSIONED_UNREAD = {
    # The emulator's caller is heard on 12 only as the line goes down, so a
    # hang-up during the greeting keeps nothing there; 13 and later keep the
    # words said over it (_greeting_hangup's docstring; 1.16's review).
    "greeting_hangup": "12 keeps nothing of the caller, 13 and later the words over the greeting",
    # Android starts the phone app from JemRec's PendingIntent, and its rules
    # for an activity started from a PendingIntent changed: from 14 its
    # sender no longer lends its right by default, from 15 its creator
    # neither (developer.android.com, "Restrictions on starting activities
    # from the background", read 2026-12-07). The same page exempts one sent
    # by the system, as from a notification's tap, so neither change should
    # reach this one: run on 14 and 15 to see that it does not.
    "call_back": "Android's rules on an activity started from a PendingIntent changed at 14 and 15",
    # Its retry is found in JobScheduler's dump by its line (keepalive_retry_job),
    # and run by its namespace from 14: it failed on 14 and 15 until the line
    # was read as they print it (2026-11-30).
    "wifi_back": "JobScheduler's dump differs at 14 and 16",
    # What the disk keeps at a cut differs: the 17 AVD kept the file's end
    # as zeros (256 to 273 records of them), where the app's skip is proved;
    # 12 lost the file whole without the syncs (2026-12-01, tmp/torn-tail).
    "power_cut": "the 17 image keeps a cut file's end as zeros, which the app must pass over",
    # Whether Android brings the keyboard back after a turn depends on when
    # the field connects, against the window's focus: with Compose 1.13's
    # wait for the window (the switch JemRecApp turns off), the keyboard was
    # up after all 8 turns on the 12 AVD; on the 17 AVD it was down after 4
    # of 12 - every loss a turn to the side, 3 of the 5 made with it up -
    # and on the Honor (Android 17) after 2 of 2; 13 to 16 not measured
    # (2026-12-04).
    "search_field": "the keyboard's restore after a turn was lost on 17 and kept on 12 with Compose's wait on",
}

# A core check left out of a run that takes the checks making its every
# assertion (the audit of 2026-11-29, tmp/emulator-checks-plan; each check's
# docstring says which of its assertions they make):
# answering - reinstall begins with answering() itself;
# recently_deleted - recently_deleted_folder trashes, restores and deletes for
#   good in Recordings/JemRec too, and the after-call notice goes with it;
# incoming - side_capture's call from the same stranger, answered and saved
#   exactly (exact("_in_")), and succession's from a contact, with no take
#   beside it;
# ringing - number_names' first call, dialled out and saved exactly: to a
#   contact, not a stranger, its name made of the number (the stranger's
#   path through the rules is the rules check's).
# A change to a coverer runs the check it covers too (uncovered), and
# tools/tests holds each coverer to calling what its covered check calls.
COVERED_BY = {
    "answering": ("reinstall",),
    "recently_deleted": ("recently_deleted_folder",),
    "incoming": ("side_capture", "succession"),
    "ringing": ("number_names",),
}

# A changed file's tags, by the first pattern it matches (fnmatch: * crosses
# folders). (): no check, for a file that reaches neither the APK nor a
# check, as docs and tests; ("core",): the core checks alone; ("full",):
# every check, spread as a platform change's - what the build, R8 or the
# manifest change reaches every check. A file no pattern matches is taken as
# full too, and tools/tests holds every tracked file to a pattern: the
# daemon's and the debug build's by name, so a new one is mapped when it
# lands; the app's by its package, which names what it does. When unsure, a
# file gets more tags, not fewer.
_A = "app/src/main/java/com/jemcik/jemrec/"
_D = "app/src/debug/java/com/jemcik/jemrec/diag/"
_S = "shellserver/src/com/jemcik/jemrec/shell/"
FILE_TAGS = [
    # The tests' own modules, their build files too: no APK is made from them,
    # and no check reads them.
    ("app/src/test/*", ()), ("app/pure-tests/*", ()), ("shellserver/tests/*", ()),
    ("shellserver/lint/*", ()), ("tools/tests/*", ()), ("libadb/src/test/*", ()),
    # The build, R8, the manifests. And this script: the checks whose own
    # code a change reaches (script_checks), or every one.
    ("*AndroidManifest.xml", ("full",)),
    ("*.gradle.kts", ("full",)),
    ("gradle/*", ("full",)),
    ("gradlew*", ("full",)),
    ("gradle.properties", ("full",)),  # but a version bump alone: changed_files
    ("app/proguard-rules.pro", ("full",)),
    ("app/lint.xml", ()),
    ("shellserver/build.sh", ("full",)),
    ("tools/emulator_checks.py", ("full",)),
    # The ADB client, built from source since 1.14 (libadb/PATCHES.md): a
    # library every check starts the recorder through. Its lint rules, the
    # tag's hashes and the licence texts run on no phone.
    ("libadb/src/main/*", ("full",)),
    ("libadb/lint.xml", ()), ("libadb/UPSTREAM.sha256", ()), ("libadb/COPYING", ()),
    # The licence texts the app shows, from its assets: in the APK, though
    # no check reads them. Before *.md and *LICENSE* below.
    ("app/src/main/assets/licenses/*", ("core",)),
    # What reaches neither the APK nor a check, and so runs none: the docs
    # and the site, the notes, the store's texts and pictures, GitHub's
    # forms and workflows, the tools no check reads (this script is mapped
    # above; it imports none of them). On 2026-12-12 an Ideas form and an
    # FAQ entry booted the Android 12 AVD for four core checks of an APK
    # they had not changed.
    ("tools/*", ()), ("docs/*", ()), ("fastlane/*", ()), (".gitignore", ()),
    (".github/*", ()), ("*.md", ()), ("*LICENSE*", ()), ("shellprobe/*", ()),
    # The probes the messenger checks build their stand-in calls from.
    ("shellserver/probe/*/LanguageProbe.java", ("language",)),
    ("shellserver/probe/*", ("messenger", "call")),
    # The daemon. Its protocol files are held both ways by their own unit
    # tests (WireTest, ProtocolTest, HandshakeTest), and every check talks
    # through them: the core checks.
    # LogLimit: LoopbackServer's throttled lines (1.14).
    # The main looper run on through a throw with Android's framework gone
    # (FrameworkRestart.loopThrough, 1.16.1): the restart checks too.
    (_S + "Main.java", ("core", "revive")),
    *[(_S + f + ".java", ("core",)) for f in ("Handshake", "LoopbackServer", "LogLimit", "Hop", "Nullable",
                                                 "Closing")],
    # And these carry the call tracker's pictures since 1.13.5 (the 'a'
    # command), which only the call, answer and messenger checks read.
    *[(_S + f + ".java", ("core", "call", "answer", "messenger")) for f in ("Wire", "Commands")],
    # Not protocol files: Android asked for the call path, the answering
    # machine and USB (Platform: Telecom's calls, the audio mode, the USB
    # default), and the dumps they read (Shell.dump: Telecom's list, the
    # audio policy) - mapped as the core alone until review round 1 of 1.13.3.
    (_S + "Platform.java", ("call", "answer", "debugging")),
    # Shell runs every tool the recorder asks Android through, Reads and
    # Child under it: the tags of every reader's caller - the call's
    # (Tracking), the machine's (MissedMark), the shield's and the
    # pairing's (Shield, PairingTimeout, WirelessOff, Listener), the
    # overlay's (Commands) - as Globals and LogLines are theirs (1.16.1's
    # review round 1: unmapped, and Shell mapped as the call's alone).
    *[(_S + f + ".java", ("call", "answer", "revive", "debugging", "ask")) for f in ("Shell", "Reads", "Child",
                                                                                     "LogLines")],
    (_S + "Globals.java", ("debugging", "revive")),
    # A recorder's start: the settings its environment carries, read at every
    # start and written for the fresh recorder after Android's framework
    # restarts (1.16.1) - the mode and the messenger apps among them.
    (_S + "Launch.java", ("core", "call", "messenger", "revive")),
    # What a recorder does after Android's framework restarts (1.16.1):
    # framework_restart_reads', framework_restart_message's and
    # framework_restart_own_call's tags.
    *[(_S + f + ".java", ("revive", "debugging", "call", "answer")) for f in ("FrameworkRestart", "FrameworkWatch")],
    *[(_S + f + ".java", ("answer",)) for f in ("AnswerEffects", "AnswerMachine", "AnswerSettings", "AnswerTest",
                                                 "Answering", "Greeting", "GreetingPlayer", "Forwarding",
                                                 "MissedMark")],
    (_S + "Calls.java", ("call", "answer")),  # markMissed: the machine's calls in the call log
    (_S + "SideCapture.java", ("call", "answer")),
    # The app call tracker's picture, read where the capture and the
    # answering machine ask whether an app's call is in front (1.13.5).
    (_S + "AppCallPicture.java", ("call", "answer", "messenger")),
    *[(_S + f + ".java", ("messenger", "call")) for f in ("Voip", "PolicyUse", "NotTaken", "Reports")],
    # What plays, asked by the machine before it answers, by the messengers'
    # watch and by the look at who is in a call (1.27).
    (_S + "WholeList.java", ("call", "answer", "messenger")),
    # The user's side levelled, in the capture through the mixer (1.18), and
    # their side lined up with its echo there (1.18.2).
    *[(_S + f + ".java", ("messenger", "call")) for f in ("MicLevel", "EchoLineUp", "LagSearch")],
    # Every recording raised as a whole (Loudness, 1.18.2): the answering
    # machine's messages too.
    *[(_S + f + ".java", ("call", "answer", "messenger")) for f in ("Loudness", "Louder")],
    *[(_S + f + ".java", ("revive",)) for f in ("CableWatch", "KillWatch", "RestartLoop", "RestartPolicy",
                                                 "Restarting", "Wakes", "Shield", "Custodian")],
    *[(_S + f + ".java", ("debugging", "revive")) for f in ("DebuggingOff", "WirelessOff", "PairingTimeout",
                                                             "Listener")],
    (_S + "UsbDefault.java", ("debugging", "ask")),
    (_S + "Overlay.java", ("ask",)),
    (_S + "Paths.java", ("call", "save", "answer")),  # syncNames: the message's and greeting's names
    # The recorder's call decisions, by their callers: the call's (Calls,
    # SideCapture), the machine's (Answer*, Answering's message cut by a
    # framework restart), the commands' (Commands: skip, Ask first's start),
    # a start's (Launch: the mode) and a quit's or debugging off's (busy).
    (_S + "CallDecisions.java", ("core", "call", "answer", "revive", "debugging")),
    # A call's start and end: what the answering machine may answer too
    # (answer_after_call, 1.20).
    *[(_S + f + ".java", ("call", "answer")) for f in ("CallStates", "CallWatch")],
    *[(_S + f + ".java", ("call",)) for f in ("AudioScene", "CallCapture", "CallForm", "CallPath",
                                               "CallReport", "Arrivals", "LevelTap", "CallSides",
                                               "MonoCallCapture", "Pcm", "PhoneCapture", "Quality", "RecordingLoss",
                                               "RecordingSession", "StallWatch", "Syncer", "Tracking", "Upsampler")],
    # The recorder's other decisions, by their callers: the call's
    # (RecordingSession, Calls' names - the test call's `_test<ms>`, which
    # test_call_wifi reads through the save and the Calls tab), the
    # machine's (Answer*, GreetingPlayer), the messenger calls' (Voip,
    # PhoneCapture, Platform), the wire's (Commands, LoopbackServer, Wire),
    # the cable's, the kill watch's and the shield's (revive), the
    # listener's and the pairing's (debugging), the overlay's (ask).
    (_S + "Checks.java", ("core", "call", "answer", "messenger", "revive", "debugging", "ask")),
    ("shellserver/src/com/genymobile/scrcpy/*", ("call",)),  # scrcpy's capture, as JemRec's recorder runs it
    ("shellserver/src/android/content/IContentProvider.java", ("core",)),  # a stub to compile against
    # The app.
    (_A + "adb/*", ("debugging", "revive")),
    (_A + "answering/*", ("answer",)),
    (_A + "audio/PacketClock.kt", ("call", "save")),
    (_A + "audio/O*", ("save",)),  # OggPages, OpusHead, OpusOggWriter, OpusPackets
    (_A + "audio/*", ("play", "save")),
    (_A + "calls/Voip*", ("messenger",)),
    (_A + "calls/RecordPrompt.kt", ("ask", "language")),
    (_A + "calls/CallButton*", ("ask",)),
    (_A + "calls/NotificationHealth.kt", ("ask", "screens", "call", "answer")),
    (_A + "calls/MissedCallNotice.kt", ("call", "answer")),
    (_A + "calls/AfterCall.kt", ("call", "answer", "language")),
    # The Calls tab's statuses: test_call_wifi reads the test call's there.
    # The Calls tab's statuses and the missed-call check, which the
    # answering machine's checks read (test_call_wifi, missed calls).
    *[(_A + f"calls/{f}.kt", ("call", "answer")) for f in ("CallHistory", "CallMatch", "CallLedger",
                                                            "CoverageHistory", "MissedCalls")],
    # Who a caller is, asked by the answering machine too: whether it answers
    # them (answer_rules), and when (answer_strangers, 1.20).
    *[(_A + f"calls/{f}.kt", ("call", "answer")) for f in ("CallRules", "KnownCallers", "CallLogLookup",
                                                            "CallLogRows", "PhoneNumbers")],
    (_A + "calls/*", ("call",)),
    (_A + "capture/MessageHangUp.kt", ("answer",)),
    (_A + "capture/PlaybackService.kt", ("play",)),
    (_A + "capture/Usb*", ("revive", "debugging")),
    *[(_A + f"capture/{f}.kt", ("revive",)) for f in ("BootReceiver", "NetworkReviveReceiver", "RecorderKeepAlive",
                                                       "RecorderWatch", "StandDown", "DebugNotificationCleaner")],
    (_A + "capture/CaptureDaemon.kt", ("call", "revive")),
    (_A + "capture/LastCallReport.kt", ("call", "messenger")),
    (_A + "capture/PhoneCallsSetting.kt", ("call", "answer", "messenger", "ask")),
    (_A + "capture/CallNotice.kt", ("call", "ask", "language")),
    (_A + "capture/AudioCheck.kt", ("call", "save")),
    # Bound for apps' calls too since 1.13.5, which it tells the recorder of.
    *[(_A + f"capture/{f}.kt", ("call", "answer", "messenger")) for f in ("CallTracker", "AppCalls")],
    (_A + "capture/CallMonitorService.kt", ("call", "answer", "language")),  # the test call's wake
    (_A + "capture/*", ("call",)),
    (_A + "playback/*", ("play",)),
    *[(_A + f"recorder/{f}.kt", ("debugging", "revive")) for f in ("PortChange", "StartWithoutWifi",
                                                                    "DebugSwitchesOff", "KeepPaired")],
    # The protocol's client, as the daemon's own protocol files: the core
    # checks, which talk through it, and ProtocolTest and HandshakeTest.
    (_A + "recorder/DaemonClient.kt", ("core", "call", "answer", "messenger")),
    (_A + "recorder/SelfTest.kt", ("call",)),
    (_A + "recorder/RecorderSwitch.kt", ("call", "revive")),
    (_A + "recorder/*", ("revive",)),
    (_A + "recordings/MonoCallsSetting.kt", ("call", "screens")),
    (_A + "recordings/RecordingQuality.kt", ("call", "screens")),
    (_A + "recordings/StoppedEarly.kt", ("call", "save")),
    (_A + "recordings/Waveform*", ("save", "play")),
    (_A + "recordings/Honor*", ("save", "call")),
    (_A + "recordings/AfterSave*", ("save", "answer")),  # the machine's rows: its message, the missed-call notice
    # The test call's file noted and dropped (SavePlan's TEST_CALL).
    *[(_A + f"recordings/{f}.kt", ("save", "answer")) for f in ("DaemonFile", "SavePlan", "RecordingSaver")],
    (_A + "recordings/*", ("save",)),
    (_A + "setup/*", ("debugging", "screens")),
    (_A + "system/UsbDefault.kt", ("debugging", "ask")),
    (_A + "system/ShellGrant.kt", ("debugging",)),
    (_A + "system/BatteryHealth.kt", ("revive",)),
    (_A + "system/AppLanguage.kt", ("language",)),
    (_A + "system/*", ("revive", "debugging")),
    (_A + "ui/Answer*", ("answer", "screens")),
    (_A + "ui/CallButtonPill.kt", ("ask", "screens")),
    (_A + "ui/RecordThisCallDialog.kt", ("ask", "screens")),
    (_A + "ui/Trash*", ("save", "screens")),
    # The Calls tab's reading: the recorder's list and the ledger, then the
    # library (1.16.1): after_call_status and the test call read it.
    (_A + "ui/Reading.kt", ("call", "save", "answer", "screens")),
    *[(_A + f"ui/{f}.kt", ("debugging", "screens")) for f in ("PairingService", "SetupScreen", "SetupReport",
                                                               "WhenOffScreen", "TurnOffQuestion", "StartsUnderWay")],
    *[(_A + f"ui/{f}.kt", ("play", "screens")) for f in ("Playback", "WaveformScrubber", "EarCover", "EarWatch",
                                                          "RowWaves", "WaveformFill", "RecordingRows", "SpeedSheet")],
    (_A + "ui/*", ("screens",)),
    (_A + "RecordPromptActivity.kt", ("ask", "screens")),
    (_A + "TurnOffQuestionActivity.kt", ("debugging", "screens")),
    (_A + "JemRecApp.kt", ("call", "revive", "screens")),
    # The text, from its files and Android's menus, and what is said again when
    # its language changes: the language check, and every screen's words.
    (_A + "text/*", ("screens", "debugging")),
    (_A + "LanguageChange.kt", ("screens",)),
    (_A + "MainActivity.kt", ("screens",)),
    (_A + "DeepLink.kt", ("screens",)),
    # Prefs, held by PreferencesInventoryTest; Formats; Cancellation.
    *[(_A + f + ".kt", ("core",)) for f in ("Prefs", "Formats", "Cancellation")],
    # The notifications' icons (1.16): drawn by the call, message, question,
    # playback and pairing notifications, not only on the screens.
    ("app/src/main/res/drawable/ic_notify_*", ("call", "answer", "ask", "play", "debugging", "screens")),
    ("app/src/main/res/*", ("screens",)),
    # The debug build's diag receiver and its ops: what the checks drive.
    *[(_D + f, ("messenger",)) for f in ("FakeAppCall.kt", "VoipAnswerSpike.kt", "ops/AppCallOp.kt",
                                         "ops/StandInOp.kt", "ops/VoipAnswerOp.kt")],
    *[(_D + f, ("debugging", "revive")) for f in ("TurnOnLater.kt", "ReviveLater.kt", "ops/ReviveLaterOp.kt",
                                                  "ops/ArmAdbOp.kt", "ops/AdbdOp.kt", "ops/PortOp.kt",
                                                  "ops/ConnectOp.kt", "ops/DisconnectOp.kt", "ops/PairOp.kt",
                                                  "ops/PairNotifOp.kt", "ops/KeepPairedOp.kt", "ops/RefuseGrantOp.kt",
                                                  "ops/GrantListenerOp.kt", "ops/UsbDefaultOp.kt",
                                                  "ops/HideSettingsOp.kt")],
    *[(_D + f, ("answer",)) for f in ("ops/TakeOp.kt", "ops/FinishOp.kt", "ops/AnsweredOp.kt", "ops/AnswerOp.kt", "ops/GreetingFileOp.kt",
                                      "ops/ArmTestOp.kt", "ops/TalkOp.kt", "ops/HangUpOp.kt",
                                      "ops/MissedNoticeOp.kt")],
    *[(_D + f, ("call",)) for f in ("ops/ClearNotesOp.kt", "ops/CallReportOp.kt", "ops/MonitorOp.kt",
                                    "ops/MonitorStopOp.kt", "ops/AudioCheckOp.kt", "ops/ProbeOp.kt")],
    *[(_D + f, ("save",)) for f in ("ops/M4aHashOp.kt", "ops/PcmHashOp.kt", "ops/RepageOp.kt", "ops/OldPagesOp.kt",
                                    "ops/StoreOp.kt", "ops/TrashOp.kt", "ops/HoldSaveOp.kt")],
    (_D + "ops/WaveformOp.kt", ("save", "play")),
    # The Calls tab's reading, as after_call_status and test_call_wifi take it.
    (_D + "ops/CallStatusOp.kt", ("call", "save", "answer")),
    *[(_D + f, ("play",)) for f in ("ops/DecoderPauseOp.kt", "ops/SeekCheckOp.kt", "ops/SpeedCheckOp.kt", "ops/PlayerChecks.kt", "ops/EarpieceOp.kt",
                                    "ops/CodecRoomOp.kt")],
    *[(_D + f, ("ask",)) for f in ("ops/CallButtonOp.kt", "ops/PressActionOp.kt")],
    (_D + "DemoRecordings.kt", ("screens",)), (_D + "ops/DemoOp.kt", ("screens",)),
    ("app/src/debug/res/*", ("screens",)),
    # Ops every check uses whose own code picks which of the app's writers
    # runs: those writers' tags, for the checks that take the other ways -
    # Ask first, tracking off, a folder let go of (PrefOp.throughItsWriter,
    # 2026-11-30), the switch off and on again later. The core checks take
    # only the way back to the defaults.
    (_D + "ops/PrefOp.kt", ("call", "revive", "save")),
    (_D + "ops/SwitchOp.kt", ("call", "debugging", "revive")),
    # The receiver, its prefs and reports, and the ops every check uses.
    *[(_D + f, ("core",)) for f in ("SpikeReceiver.kt", "DiagPrefs.kt", "ops/Report.kt",
                                    "ops/StatusOp.kt", "ops/CheckOp.kt", "ops/SelfTestOp.kt",
                                    "ops/TestResultOp.kt", "ops/ForgetKicksOp.kt", "ops/VolumeOp.kt",
                                    "ops/SettingsOp.kt", "ops/BootstrapOp.kt", "ops/DaemonOp.kt", "ops/ExecOp.kt")],
]
VERSION_LINE = re.compile(r"^jemrecVersion(?:Name|Code)=")


def tags_of(path):
    """A changed file's tags (FILE_TAGS), or None for one no pattern maps."""
    return next((tags for pattern, tags in FILE_TAGS if fnmatch.fnmatchcase(path, pattern)), None)


def narrowed(asked, files):
    """--narrow's [asked] ("FILE=tags:reason", each) for a change of [files]:
    {file: (its tags for this run, why)}. For a file whose change is smaller
    than its tags: in 1.29.2 a parameter's type in CaptureDaemon.kt and one
    line of Reading.kt took every call, save and answer check. It is a
    person's judgement of a diff, so it only ever takes tags away from a
    file's own (FILE_TAGS), down to "core"; it says why, and the run repeats
    it at its end. A ValueError, saying what is wrong, for: no reason; a file
    the change does not have; one whose tags are every check's - the build,
    R8, the manifest, this script (whose own reach is read from its code) -
    or that takes none, or that no pattern maps; a tag it has not."""
    out = {}
    for each in asked:
        path, _, rest = each.partition("=")
        tags, _, why = rest.partition(":")
        path, tags, why = path.strip(), tuple(t.strip() for t in tags.split(",") if t.strip()), why.strip()
        own = tags_of(path)
        if not tags or not why:
            raise ValueError(f"--narrow {each}: it takes FILE=tags:reason")
        if path in out:
            raise ValueError(f"--narrow {path}: given twice")
        if path not in files:
            raise ValueError(f"--narrow {path}: not in this change")
        if not own or "full" in own:
            raise ValueError(f"--narrow {path}: " + ("no pattern maps it" if own is None else
                                                     "it reaches every check" if own else "it takes no check"))
        if other := [t for t in tags if t != "core" and t not in own]:
            raise ValueError(f"--narrow {path}: {', '.join(other)} is no tag of its own ({', '.join(own)})")
        out[path] = (tags, why)
    return out


def narrow_said(narrow):
    """What the end of a run says of [narrow] (narrowed): a line a file."""
    return [f"narrowed: {path} to {', '.join(tags)} (its own: {', '.join(tags_of(path))}): {why}"
            for path, (tags, why) in narrow.items()]


def pick(files, version_only=(), script=None, narrow=None):
    """What a run takes for [files] changed: (the check names, in CHECKS
    order; whether a tag is a platform one, for all six versions (spread);
    a line per file saying why). Every check, as a platform change, for a
    build file or a file no pattern maps.
    [version_only]: files whose one change is the version (gradle.properties
    at a release), which take nothing beyond the core. [script]: the checks
    a change to this script reaches (script_checks), None for all. [narrow]:
    the files given fewer tags for this run, and why (narrowed). The core
    comes with any check taken; a file that reaches neither the APK nor a
    check (no tags), or a change to this script that reaches no check,
    takes nothing - and files of only those, no check at all."""
    names, platform, why, full = set(), False, [], []
    for path in files:
        if path == SCRIPT and script is not None:
            # Its checks, on the AVDs the app's files ask for - but a
            # version-specific one (VERSIONED) on every version it is run on
            # (spread): its own code takes another path by version, as the 14
            # and 15 job line did (wifi_back, 2026-11-30; review round 1 of
            # 1.13.3).
            if script:
                names.update(CORE, script)
            versioned = sorted(set(script) & set(VERSIONED))
            platform = platform or bool(versioned)
            why.append(f"{path}: " + (f"its checks {', '.join(sorted(script))}" if script else "reaches no check")
                       + (f"; by version: {', '.join(versioned)}" if versioned else ""))
            continue
        tags = ("core",) if path in version_only else tags_of(path)
        if narrow and path in narrow:
            own, (tags, reason) = tags, narrow[path]
            names.update(CORE, *(TAGS[tag] for tag in tags if tag != "core"))
            platform = platform or any(tag in PLATFORM_TAGS for tag in tags)
            why.append(f"{path}: {', '.join(tags)}, narrowed from {', '.join(own)}: {reason}")
            continue
        if tags is None or "full" in tags:
            full.append(f"{path}: {'no pattern maps it' if tags is None else 'reaches every check'}")
            continue
        if not tags:
            why.append(f"{path}: reaches neither the APK nor a check")
            continue
        names.update(CORE, *(TAGS[tag] for tag in tags if tag != "core"))
        platform = platform or any(tag in PLATFORM_TAGS for tag in tags)
        why.append(f"{path}: {', '.join(tags)}")
    if full:
        return [c.__name__ for c in CHECKS], True, full + why
    return [c.__name__ for c in CHECKS if c.__name__ in names], platform, why


def uncovered(script):
    """The checks COVERED_BY would leave out that a change to this script
    reaches ([script], script_checks), or whose coverers it reaches: run in
    their own right, as the change may be one of their own assertions, or
    have taken from a coverer one it makes for them (review rounds 1 and 2
    of 1.13.3). None for [script] - the change reaches every check, or none
    of this script's - keeps none apart."""
    return {name for name, by in COVERED_BY.items() if script and (name in script or set(by) & set(script))}


def spread(names, platform, every=False, keep=(), changed=()):
    """{API level: its checks, in CHECKS order} for a run of [names]: on 12
    and 17 for a change with no platform tag; for one with, all of them on
    DEPTH_SDKS, the core with the VERSIONED ones among them on TWO_SDKS, and
    the core with those whose path changes there on BETWEEN_SDKS; and those
    KEPT_ON names for a version there. 12 also has those in [changed], whose
    own code a change to this script changed (own_changes): a new check or a
    changed one is run on two versions, whatever its path. [every], all of
    them on all six. A
    core check whose every assertion the run's other checks make
    (COVERED_BY) is left out where they run - but one in [keep]
    (uncovered)."""
    if every:
        plan = {sdk: list(names) for sdk in SDKS}
    elif not platform:
        plan = {sdk: list(names) for sdk in TWO_SDKS}
    else:
        def takes(sdk, name):
            return (sdk in DEPTH_SDKS or name in CORE
                    or (name in VERSIONED if sdk in TWO_SDKS else int(sdk) in VERSIONED.get(name, ()))
                    or name in KEPT_ON.get(sdk, ()) or (sdk == SDKS[0] and name in changed))
        plan = {sdk: [n for n in names if takes(sdk, n)] for sdk in SDKS}
    def kept(sdk, checks):
        runs = [n for n in checks if (n, sdk) not in QUARANTINE]
        return [n for n in checks if n in keep or not all(by in runs for by in COVERED_BY.get(n, (None,)))]
    return {sdk: kept(sdk, checks) for sdk, checks in plan.items()}


def sdk_change(diff):
    """Whether a diff of SDK_FILES changes compileSdk, targetSdk or minSdk,
    or the recorder's platform or minimum (shellserver/build.sh's
    ANDROID_PLATFORM and d8 --min-api): which Android behaviour the app opts
    into, on every version."""
    return any(SDK_LINE.match(row[1:]) or RECORDER_SDK.search(row[1:]) for row in diff.splitlines()
               if row[:1] in "+-" and not row.startswith(("+++", "---")))


SDK_FILES = ("app/build.gradle.kts", "build.gradle.kts", "shellserver/build.sh")
# And AGP 9.5's block form, which 1.13.5 moved compileSdk to: `compileSdk {`,
# `version = release(37) { minorApiLevel = 1 }` (review round 2).
SDK_LINE = re.compile(r"\s*((compileSdk|targetSdk|minSdk)\w*\s*[=({]|version\s*=\s*(release|preview)\(|.*\bminorApiLevel\b)")
RECORDER_SDK = re.compile(r"\bANDROID_PLATFORM=|--min-api\b")


def estimate(sdk, checks, rows):
    """Minutes [checks] take on [sdk], from HISTORY's first tries: each
    check's median there, or across versions, or a minute; and 2 for the
    boot and the set-up."""
    seconds = collections.defaultdict(list)
    for row in rows:
        if len(row) > 6 and row[6].isdigit():
            seconds[(row[2], row[3])].append(int(row[6]))
            seconds[(None, row[3])].append(int(row[6]))
    median = lambda xs: sorted(xs)[len(xs) // 2]
    took = sum(median(seconds.get((sdk, n)) or seconds.get((None, n)) or [60]) for n in checks)
    return took / 60 + 2


SDK_OF = {avd: sdk for sdk, avd in AVDS.items()}
# What a full run takes on a version: every check, but a core one the others
# make (COVERED_BY).
FULL = {c.__name__ for c in CHECKS} - set(COVERED_BY)


def part_of(sdk, platform, every):
    """What a version's part of a run is called, in what the run prints."""
    if every:
        return "every check"
    if not platform:
        return "the oldest and newest"
    if sdk in DEPTH_SDKS:
        return "every check picked"
    return ("core and version-specific" if sdk in TWO_SDKS else "core and what changes there") + (
        ", and those kept there" if sdk in KEPT_ON else "")


def tier_of(checks, core=False):
    """A version's run, for HISTORY and full_run_due: core, full - every
    check FULL names - or changed."""
    return "core" if core else "full" if FULL <= set(checks) else "changed"


SCRIPT = "tools/emulator_checks.py"
# What every check goes through: a version read there is every check's, not
# one check's own (the tests' Versioned holds VERSIONED to the reads beyond
# it).
RUNNER = {"main", "check_here", "run", "set_up", "nothing_pending", "order_prep", "boot", "cold_boot", "check_avds",
          "summary", "remember", "LogKeeper", "emulator_fault", "repair", "cancel_rings_in"}


# --- what a check's run is made of: the keys its passes are kept by ------------------
#
# A check's verdict is kept with three keys (PASSES): the APK's content
# (apk_key), the check's code (code_keys) and the AVD's image (image_key). A
# check that passed on an AVD is not run there again while all three hold
# (passed_already). Bazel keeps test results the same way, by every input of
# the test, and reruns one that failed "as otherwise we can get stuck forever
# in the event of a flaky failure" (TestRunnerAction, StandaloneTestStrategy);
# Gradle's up-to-date check never holds for a task that failed. emulator.wtf
# reuses a device test's result only for byte-identical APKs; AGP never skips
# one, "as we don't model the device state as input yet"
# (DeviceProviderInstrumentTestTask). tmp/emulator-pass-records/PLAN.md,
# 2026-12-09.

# What every check runs inside, and what decides its verdict: set up, once
# more on a fresh boot where it fails, the runner and its tries (the
# emulator's faults, their repairs, the wait before each try), a boot and its
# flags, the dialogs answered all the while, the kept logcat the faults are
# read from. Bazel makes its test setup script an input of every test
# (TestRunnerAction). All these reach is part of every
# check's code key, so a change to any of it runs every check again. Strict
# on purpose: in 1.16.1 the runner learnt to run again a pass the audio
# server's crash may have reached (audioserver_in_pass) and to wait before
# every try (settle_audio_server), and a pass from before either was not the
# pass the runner would give.
ENV_ROOTS = ("set_up_and_run", "set_up", "run", "cold_boot", "boot", "EMULATOR_FLAGS", "only_an_emulator",
             "follow_left_open", "watch_for_dialogs", "with_left_up", "put_rules_back", "verdicts", "LogKeeper")
# The files outside this script a name stands for: their contents are part
# of the code key of every check that reaches it. The stand-ins are built
# from them as the checks run, and no APK holds them (review round 1:
# a change to the probes alone would have run nothing). Ekstazi keys each
# test on every file it reads the same way (ISSTA 2015).
INPUT_FILES = {"PROBE_DIR": probe_sources}
# What main, run_avds and check_here use beyond what ENV_ROOTS reach, and
# why it is no part of how a check runs: a change to one of these runs no
# check again. The tests hold every name the three use to one side or the
# other, so a new one is placed, not missed.
NOT_ENV = {
    "AT_ONCE": "how many AVDs boot at once: the Mac's load, which no key holds",
    "AVDS": "which AVD runs which version",
    "SDK_OF": "which AVD runs which version",
    "CHECKS": "which checks there are: each check's own code is its key",
    "CORE": "which checks a run takes",
    "FULL": "which checks a full run takes",
    "QUARANTINE": "which checks a version leaves out",
    "changed_files": "which files a branch changed",
    "SCRIPT": "this file's own path",
    "pick": "which checks a change takes",
    "spread": "which AVDs take them",
    "uncovered": "which covered checks run in their own right",
    "narrowed": "which checks a file's change takes, narrowed by hand",
    "narrow_said": "what a run prints at its end of it",
    "part_of": "what an AVD's part is called",
    "tier_of": "the tier the history keeps",
    "estimate": "the order the AVDs run in",
    "history_rows": "the history, read",
    "remember": "the history, kept",
    "say_if_full_run_due": "whether a full run is due",
    "summary": "what a run prints at its end: its verdicts are verdicts'",
    "check_avds": "the AVDs booted, two at a time: its boots are boot's",
    "check_here": "the checks run on an emulator: what they run inside is ENV_ROOTS'",
    "pass_rows": "the kept verdicts, read",
    "keep_verdicts": "the kept verdicts, written",
    "audit": "what a failure on a kept pass's keys says",
    "run_keys": "the keys a run's verdicts are kept by",
    "image_key": "the AVD's own key",
    "first_stage": "which checks run first",
    "quarantined_alone": "which AVDs boot",
    "quarantined": "which AVDs boot, and which checks run first",
    "known_avds": "which AVDs there are",
    "AUDIT_SAID": "the audit's words, which check_avds repeats in its last lines",
    "own_verdicts": "which verdicts are kept",
    "not_again": "which checks are not run again, said",
    "run_avds": "which AVDs boot, for which checks, in what order",
    "tree_said": "the tree a run's verdicts are kept with, for people",
    "reinstall": "a check: check_here hands it the APK to install again, which apk_key keys",
}


def _defined(source):
    """A version of this script as a graph: {top-level name: (what it is,
    without its docstrings and comments; the top-level names it uses)}.

    A use is a name the code says, not an attribute: `subprocess.run` in adb
    is no use of the runner's run - as one, it took every check to the
    runner, and every change of the script to every check (1.16.1's runs).
    Another check is used where it is called or handed on, not where it is
    compared: order_prep's `check is succession` uses none of succession's
    code. And a global a function sets (`global KEEPER`, then `KEEPER =
    LogKeeper(...)`) uses what it is set to, so a check that reads KEEPER
    reaches LogKeeper, whose code a graph of names alone would miss. What
    STARTS (FSE 2016, 4.3) found static selection missed came from
    reflection and from code left out of the graph: the script looks
    nothing up by name at run time - no globals(), eval or getattr of a
    check or helper - and the tests keep it so; what it reads beyond its
    own code is in INPUT_FILES."""
    tree = ast.parse(source)
    nodes = {}
    for node in tree.body:
        if isinstance(node, (ast.FunctionDef, ast.ClassDef)):
            nodes[node.name] = node
        elif isinstance(node, (ast.Assign, ast.AnnAssign)):
            for target in node.targets if isinstance(node, ast.Assign) else [node.target]:
                if isinstance(target, ast.Name):
                    nodes[target.id] = node
    checks = set(_checks_in(source))
    compared = {id(operand) for c in ast.walk(tree) if isinstance(c, ast.Compare)
                for operand in [c.left, *c.comparators] if isinstance(operand, ast.Name)}
    out = {}
    for name, node in nodes.items():
        # RESETS is no name's: a line of it is its own checks' (code_keys).
        used = {n.id for n in ast.walk(node) if isinstance(n, ast.Name) and n.id in nodes and n.id != "RESETS"
                and not (n.id in checks and id(n) in compared)}
        for sub in ast.walk(node):
            body = getattr(sub, "body", None)
            if isinstance(body, list) and body and isinstance(body[0], ast.Expr) \
                    and isinstance(getattr(body[0], "value", None), ast.Constant) and isinstance(body[0].value.value, str):
                body[0] = ast.Pass()
        out[name] = (ast.dump(node), used)
    for node in tree.body:
        if not isinstance(node, ast.FunctionDef):
            continue
        set_here = {name for g in ast.walk(node) if isinstance(g, ast.Global) for name in g.names}
        for assign in ast.walk(node):
            if isinstance(assign, (ast.Assign, ast.AugAssign, ast.AnnAssign)) and assign.value is not None:
                targets = assign.targets if isinstance(assign, ast.Assign) else [assign.target]
                given = {n.id for n in ast.walk(assign.value) if isinstance(n, ast.Name) and n.id in nodes}
                for target in targets:
                    if isinstance(target, ast.Name) and target.id in set_here and target.id in out:
                        out[target.id][1].update(given)
    return out


def _unplaced(source):
    """The top-level statements of a version of this script that no name
    of _defined holds - tuple or attribute assignments, an if, a call - each
    without its docstrings."""
    out = []
    for node in ast.parse(source).body:
        if isinstance(node, (ast.FunctionDef, ast.ClassDef, ast.Import, ast.ImportFrom)):
            continue
        if isinstance(node, (ast.Assign, ast.AnnAssign)):
            targets = node.targets if isinstance(node, ast.Assign) else [node.target]
            if all(isinstance(t, ast.Name) for t in targets):
                continue
        if isinstance(node, ast.Expr) and isinstance(node.value, ast.Constant):
            continue  # the module's docstring
        out.append(ast.dump(node))
    return out


def _checks_in(source):
    """The names CHECKS lists in a version of this script."""
    for node in ast.parse(source).body:
        if isinstance(node, ast.Assign) and any(isinstance(t, ast.Name) and t.id == "CHECKS" for t in node.targets):
            return [n.id for n in ast.walk(node.value) if isinstance(n, ast.Name)]
    return []


def _resets_in(source):
    """RESETS in a version of this script: [(the checks a line names, the
    line)], none in one from before it."""
    for node in ast.parse(source).body:
        if isinstance(node, ast.Assign) and any(isinstance(t, ast.Name) and t.id == "RESETS" for t in node.targets):
            return [({n.value for n in ast.walk(line.elts[0]) if isinstance(n, ast.Constant)}, ast.dump(line))
                    for line in node.value.elts]
    return []


def _reach(uses, start):
    """Every name [start] reaches through [uses] ({name: the names it
    uses}), itself among them."""
    seen, queue = set(), [start]
    while queue:
        name = queue.pop()
        if name in seen or name not in uses:
            continue
        seen.add(name)
        queue.extend(uses[name])
    return seen


def code_keys(source, files=None):
    """The code key of each check in a version of this script, and the key
    of what every check runs inside: ({check: key}, ENV's key). A check's is
    the SHA-256 of all it reaches and all ENV_ROOTS reach, each name with
    its code (_defined: docstrings and comments are not code), and with the
    files it stands for, by [files] ({name: their key}, INPUT_FILES); of the
    lines of RESETS that name it; and of the top-level statements no name
    holds (_unplaced), which may change any check. A change of words alone
    changes no key; one to a helper changes the key of every check that
    reaches it, and of no other."""
    defined = _defined(source)
    uses = {name: used for name, (_, used) in defined.items()}
    files = files or {}
    env = set()
    for root in ENV_ROOTS:
        env |= _reach(uses, root)
    unplaced = repr(_unplaced(source)).encode()
    resets = _resets_in(source)

    def key(names, check=None):
        digest = hashlib.sha256(unplaced)
        for checks, line in resets:
            if check in checks:
                digest.update(f"reset {line}\n".encode())
        for name in sorted(names):
            digest.update(f"{name}\0{defined[name][0]}\n".encode())
            if name in files:
                digest.update(f"{name}\0files {files[name]}\n".encode())
        return digest.hexdigest()[:16]

    return {check: key(_reach(uses, check) | env, check) for check in _checks_in(source) if check in defined}, key(env)


def script_checks(old, new):
    """The checks a change of this script from [old] to [new] (its source,
    both) reaches: those whose code key changed (code_keys) - their own
    code, or a helper they reach - and the new ones. None, every check, when
    it changed what every check runs inside (ENV_ROOTS) or a top-level
    statement no name holds. A change of words alone, a docstring or a
    comment, reaches none; nor does one to which checks a run takes or what
    it prints (NOT_ENV)."""
    if _unplaced(old) != _unplaced(new):
        return None  # a top-level statement no name holds: no telling what it reaches
    before, env_before = code_keys(old)
    after, env_after = code_keys(new)
    if env_before != env_after:
        return None
    return {name for name, key in after.items() if before.get(name) != key}


def own_changes(old, new):
    """The checks whose own code a change of this script from [old] to [new]
    changed, and the new ones: what they reach of their own, or a line of
    RESETS for them - whatever it changed of what every check runs inside,
    where script_checks can only say every check. Without it, a new check
    in such a change ran on 16 alone (1.17.2, 1.18.3 and 1.19 each had one;
    the review of 2026-12-29)."""
    def own(source):
        defined = _defined(source)
        uses = {name: used for name, (_, used) in defined.items()}
        env = set().union(*(_reach(uses, root) for root in ENV_ROOTS))
        resets = _resets_in(source)
        return {check: ([(name, defined[name][0]) for name in sorted(_reach(uses, check) - env)],
                        [line for checks, line in resets if check in checks])
                for check in _checks_in(source) if check in defined}
    before = own(old)
    return {check for check, code in own(new).items() if before.get(check) != code}


def changed_files(base):
    """The files changed since [base]: committed on this branch since it
    left base, staged, unstaged or new; those of them whose one change is
    the version (gradle.properties); the checks a change of this script
    reaches (script_checks); whether a build file's SDK level changed
    (sdk_change); and the checks whose own code this script's change changed
    (own_changes)."""
    def git(*args):
        return subprocess.run(["git", *args], capture_output=True, text=True, cwd=ROOT, check=True).stdout

    files = set(git("diff", "--name-only", f"{base}...HEAD").split())
    files |= set(git("diff", "--name-only", "HEAD").split())
    files |= set(git("ls-files", "--others", "--exclude-standard").split())
    # Every diff from where this branch left [base]: from base itself, a
    # change made on base since would read as this branch's, reversed - an
    # SDK bump there as one here, every check on all six (review round 1 of
    # 1.13.3).
    fork = git("merge-base", base, "HEAD").strip()
    only = "gradle.properties" in files and version_only_change(git("diff", fork, "--", "gradle.properties"))
    script, own = None, set()
    if SCRIPT in files:
        try:
            old = git("show", f"{fork}:{SCRIPT}")
            with open(os.path.join(ROOT, SCRIPT)) as now:
                new = now.read()
            script, own = script_checks(old, new), own_changes(old, new)
        except (subprocess.CalledProcessError, SyntaxError):
            script, own = None, {c.__name__ for c in CHECKS}
    # Where the app's and the recorder's levels are set; not the test-only
    # builds (shellserver/tests, shellserver/lint), which no phone runs
    # (review round 2 of 1.13.3).
    sdk = sdk_change(git("diff", fork, "--", *SDK_FILES))
    return sorted(files), {"gradle.properties"} if only else set(), script, sdk, own


def version_only_change(diff):
    """Whether a diff of gradle.properties changes the version and nothing
    else but comments and blank lines, as a release's bump does. In 1.16.1
    two comment lines changed beside the version, and every run of the
    branch took every check for them. A line after one ending in a
    backslash continues it, whatever it starts with: then every line
    counts."""
    rows = diff.splitlines()
    changed = [row[1:] for row in rows if row[:1] in "+-" and not row.startswith(("+++", "---"))]
    said = changed
    if not any(row.rstrip().endswith("\\") for row in rows):
        said = [row for row in changed if row.strip() and not row.lstrip().startswith(("#", "!"))]
    return bool(changed) and all(VERSION_LINE.match(row) for row in said)


def let_android_wait():
    """Android's "<app> isn't responding" dialog, if one is up, answered
    Wait. On an emulator under load System UI stops answering now and then -
    the Android 16 AVD in a rerun of 2026-11-17, with mode_switch under way -
    and its dialog holds the screen from the check after it. Wait, not Close
    app: System UI closed starts again, and that takes more from a check.
    JemRec's own is answered as well, and fails its check: app_crashes counts
    it."""
    try:
        if "Application Not Responding" not in sh("dumpsys window | grep -m1 mCurrentFocus"):
            return
        # On the watcher thread, beside a check's reads, or the main thread
        # (nothing_pending): each in a file of its own (dump_screen).
        dump = dump_screen()
    except (subprocess.TimeoutExpired, DumpFailed):
        return  # looked at again at the next watch
    # Which app, as the dialog's title says: JemRec's own is answered too, so
    # the check under way can finish, and fails it (app_crashes).
    who = re.search(r'text="([^"]*) (?:isn\'t|isn&apos;t) responding"', dump)
    for node in dump.split("<node")[1:]:
        box = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if 'text="Wait"' in node and box:
            x1, y1, x2, y2 = map(int, box.groups())
            sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
            print(f"     ({who.group(1) if who else 'an app'} was not responding: Android's dialog answered Wait)")
            time.sleep(1)
            return


def watch_for_dialogs(every=5):
    """For the whole run, [let_android_wait] every few seconds, from a thread
    of its own: a dialog that comes up in the middle of a check holds its
    screen until the check gives up, and before each check is too late for
    that one. It was the user who saw it, twice, on 2026-11-17."""

    def watch():
        while True:
            try:
                let_android_wait()
            except Exception:  # adb gone for a moment: look again next time
                pass
            time.sleep(every)

    threading.Thread(target=watch, name="dialogs", daemon=True).start()


def nothing_pending():
    """Wait for the call before to be collected, so a check that failed
    leaves nothing for the next one to find, end any keep-alive retry it left,
    and then clear the log. A force-stop does not end a retry: WorkManager
    schedules it again at the next start, and on every full run of 2026-11-05
    wifi_back's ran a revive in the middle of the check after it (46 s in on the
    Android 16 AVD, 71 s on the Android 12)."""
    let_android_wait()
    try:
        diag("forgetkicks", "--include-stopped-packages", wait=15)
    except TimeoutError:
        print("     (no answer to end a retry left waiting)")
    try:
        wait_for(lambda: "jemrec_rec_" not in sh("ls /data/local/tmp"), 20, "")
    except TimeoutError:
        print("     (a recording from before was still on the daemon; deleted)")
        sh("rm -f /data/local/tmp/jemrec_rec_*")
    sh("logcat -c")


def what_happened():
    """The call lines from the daemon and the app, for a check that failed."""
    keep = re.compile(r"callwatch|recording:|rules leave|calltrack|save:|reconcile|never answered|answer:|monitor:")
    try:
        lines = [l for l in log().splitlines() if keep.search(l)]
    except subprocess.TimeoutExpired:  # adb hung: the check is still reported, and the next still run
        return "       (no log: adb did not answer)"
    return "\n".join("       " + l[6:170] for l in lines[-25:])


def app_crashes():
    """The crashes and "isn't responding"s of the app Android's DropBox
    holds - each by its entry's own header, its time and kind - or None with
    no adb to ask over, or a dump this cannot read. A check reads what it is
    after, so a crash beside that passes it: the app died in a full run on
    the Android 12 AVD that reported 34 of 34, 2026-11-05, and only a read of
    the logcat found it. DropBox and not the log's crash buffer, which every
    `logcat -c` here clears. Its "isn't responding"s too, which
    watch_for_dialogs answers Wait and the check would otherwise outlive:
    Android files both for an app it did not ship under data_app_<kind>
    (ActivityManagerService.addErrorToDropBox). Entries, not a count: DropBox
    prunes its oldest, and a count taken across that hid a new one (review
    round 9).

    Native crashes too, the app's and the recorder's. The app's go under
    data_app_native_crash, with the same Process: line: it died of SIGSEGV in
    two full runs on the Android 12 AVD that passed, 2026-11-25, and once on
    13, 2026-11-21, a codec released under its decoder (CodecBuffers.kt). The
    recorder is no app to Android: its crash goes only to a tombstone, and
    DropBox's SYSTEM_TOMBSTONE has it on 12 but not on 17, whose UWB HAL
    crashes every few seconds and leaves the tag's entries "contents lost"
    (measured with kill -SEGV, 2026-11-26). So the recorder's are read from
    the tombstones themselves, by their Cmdline, each by its Timestamp line.
    Tombstones are kept 50 at a time: on 17 that flood turns them over in
    about four minutes, so a check longer than that can lose one of the
    recorder's from its start."""
    entries = set()
    for kind in ("crash", "anr", "native_crash"):
        try:
            said = adb("shell", f"dumpsys dropbox --print data_app_{kind}", timeout=30)
        except subprocess.TimeoutExpired:
            return None
        head = None
        found = 0
        ours = 0
        for line in said.splitlines():
            m = re.match(r"^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d) data_app_" + kind + r"\b", line)
            if m:
                head = m.group(1)
                continue
            if line.startswith(f"Process: {PKG}"):
                ours += 1
                if head is not None:
                    n = 1
                    while (kind, head, n) in entries:
                        n += 1
                    entries.add((kind, head, n))
                    found += 1
                    head = None
        if found != ours:
            # A dump this does not read as it should: no answer, rather
            # than a crash missed in silence.
            print(f"     (DropBox's {kind} entries not read: {ours} of the app, {found} placed)")
            return None
    try:
        # The first lines only: Cmdline and Timestamp come before the
        # stacks, and the rest of a tombstone runs to hundreds of KB.
        # Each file read once: on 17 the UWB HAL's crashes turn them over
        # every few seconds, and read twice one could change between.
        said = su("for f in /data/tombstones/tombstone_[0-9][0-9]; do "
                  "h=$(head -n 20 \"$f\" 2>/dev/null); "
                  "case \"$h\" in *'Cmdline: '*com.jemcik.jemrec.shell.Main*) "
                  "printf '%s\\n' \"$h\" | grep -m1 '^Timestamp:';; esac; done")
    except subprocess.TimeoutExpired:
        return None
    for line in said.splitlines():
        if line.startswith("Timestamp:"):
            entries.add(("recorder_native_crash", line.split(":", 1)[1].strip(), 1))
    return entries


def where_things_stood():
    """What a failed check saw, read now: what_happened has the call lines
    alone. On the Android 16 AVD, 2026-11-05, allow_this_wifi and
    start_without_wifi failed in a full run and passed alone, and neither
    left a trace of why: the first's cleanup had moved the screen on, and the
    second's snapshot took the log back. So these checks call this before
    either, and it says so when there is no adb to read anything over."""
    def read(command):
        try:
            return adb("shell", command, timeout=15).strip()
        except subprocess.TimeoutExpired:
            return f"(no answer in 15 s: {command})"

    def screen():
        # Read as the checks read it (dump_screen): an older screen would be
        # recorded as the one at the failure.
        try:
            return " | ".join(re.findall(r'text="([^"]+)"', dump_screen(timeout=15)))
        except subprocess.TimeoutExpired:
            return "(no answer in 15 s: uiautomator dump)"
        except DumpFailed as e:
            return f"(not read: {e})"

    if not adb_ready():
        return "       no adb connection, nothing to read over"
    state = {
        "on screen": screen(),
        "adb_enabled": read("settings get global adb_enabled"),
        "adb_wifi_enabled": read("settings get global adb_wifi_enabled"),
        "adbd": read("getprop init.svc.adbd"),
        "port": read("getprop service.adb.tcp.port"),
        "wifi": read("cmd wifi status | head -2").replace("\n", " "),
        "standby bucket": read(f"am get-standby-bucket {PKG}"),
    }
    jobs = read(f"dumpsys jobscheduler | awk '/^ *JOB /{{on=index($0,\"{PKG}\")>0}} on' | "
                "grep -E 'JOB |[Cc]onstraints|Backoff|Minimum latency|Earliest|Ready|Pending' | "
                "grep -v 'Num Required Constraints' | head -60")
    revive = read(f"su 0 tail -n 30 {APP_DIR}/files/revive.log")
    lines = [f"{k}: {v[:600]}" for k, v in state.items()] + jobs.splitlines() + revive.splitlines()
    return "\n".join("       " + l[:170] for l in lines)


def back_from_snapshot(what):
    """A check that took adb away and did not get it back: the emulator put
    back, so that the checks after it can run, and [what] raised. Where things
    stood is read first: the snapshot takes that back too."""
    print(where_things_stood())
    adb("emu", "avd", "snapshot", "load", USB_GUARD, timeout=SLOW_ADB_S)
    adb("wait-for-device", timeout=60)
    raise TimeoutError(f"{what}; the emulator was put back from the snapshot")


SHRUNK_APK = "app/build/outputs/apk/shrunk/app-shrunk.apk"


def build_shrunk():
    """The shrunk APK, made from the sources as they are now, and copied for
    this run alone. It is built only when asked for, unlike debug's at every
    routine build, so a run that took the one on disk could check yesterday's
    code and pass. Gradle knows every input (the daemon's build.sh included)
    and redoes only what changed. Under the build lock, so two runs started
    together build once; the copy, so a build another run starts later
    cannot change this one's APK under it - reinstall installs it again."""
    try:
        with build_lock():
            print("building the shrunk APK (./gradlew :app:assembleShrunk)")
            done = subprocess.run(["./gradlew", "-q", ":app:assembleShrunk"], cwd=ROOT,
                                  timeout=GRADLE_TIMEOUT_S)
            if done.returncode != 0:
                sys.exit("./gradlew :app:assembleShrunk failed")
            run_dir = tempfile.mkdtemp(prefix="jemrec-checks-")
            atexit.register(shutil.rmtree, run_dir, ignore_errors=True)
            copy = os.path.join(run_dir, "app-shrunk.apk")
            shutil.copyfile(os.path.join(ROOT, SHRUNK_APK), copy)
            return copy
    except (TimeoutError, subprocess.TimeoutExpired) as e:
        sys.exit(f"no shrunk APK to check: {e}")


# AGP writes the commit into the shrunk APK (AGP's default: build.gradle.kts
# sets no vcsInfo), so every commit changes its bytes, a docs commit too; in
# a worktree it finds no git and says so there instead. Measured 2026-12-09
# (JDK 21.0.13, AGP 9.5.3): two builds of one tree byte for byte the same,
# the second with --rerun-tasks; the same code built in the main checkout,
# at another path and on another commit, differing in this entry alone of
# its 202 - and apk_key the same for the two, how each entry is packed
# included, though this entry's size differs.
VCS_ENTRY = "META-INF/version-control-info.textproto"


# Where an entry stored uncompressed must start (packed), as zipalign
# aligns it (developer.android.com, zipalign, read 2026-12-09): a native
# library at 16 KiB, "suitable for mmap(2) in both 16KiB and 4KiB devices"
# - the Android 17 AVD's image is a 16 KB one (google_apis_ps16k) - and
# every other file at 4 bytes: Android 11 refuses an app for it whose
# resources.arsc is compressed or off 4 bytes
# (INSTALL_PARSE_FAILED_RESOURCES_ARSC_COMPRESSED). Only whether it does:
# where it lands beyond that moves with the entries before it, the commit's
# among them, and would change the key by chance (review round 2).
LIBRARY_ALIGNMENT, ALIGNMENT = 16384, 4


def packed(raw, entry):
    """How [entry] of the zip [raw] (its file, open) is packed: its
    compression, and for one stored as it is, whether its data starts where
    zipalign puts it (LIBRARY_ALIGNMENT for a native library, ALIGNMENT for
    the rest)."""
    if entry.compress_type != zipfile.ZIP_STORED:
        return f"{entry.compress_type}"
    raw.seek(entry.header_offset)
    name_length, extra_length = struct.unpack("<HH", raw.read(30)[26:30])
    start = entry.header_offset + 30 + name_length + extra_length
    need = LIBRARY_ALIGNMENT if entry.filename.endswith(".so") else ALIGNMENT
    return f"stored, {'at' if start % need == 0 else 'off'} {need}"


def apk_key(path):
    """The APK as Android installs it: the SHA-256 of each entry's name,
    how it is packed (packed) and its bytes, in name order, VCS_ENTRY left
    out. The signature is no entry (APK Signature Scheme v2 signs the file
    from a block outside them), so it is left out too. emulator.wtf reuses
    a result where "the app and test apks are byte-for-byte the same"
    (changelog, 2023-01-20): this is that, less the commit AGP writes in."""
    digest = hashlib.sha256()
    with zipfile.ZipFile(path) as apk, open(path, "rb") as raw:
        for entry in sorted(apk.infolist(), key=lambda e: e.filename):
            if entry.filename != VCS_ENTRY:
                digest.update(entry.filename.encode() + b"\0" + packed(raw, entry).encode() + b"\0"
                              + hashlib.sha256(apk.read(entry)).digest())
    return digest.hexdigest()[:16]


# --- booting an AVD --------------------------------------------------------------

BOOT_TIMEOUT_S = 6 * 60
SETTLE_TIMEOUT_S = 3 * 60
# How an AVD is started for the checks, by --avds and by a fresh-boot retry:
#   -no-snapshot  cold, from nothing. Never -no-snapshot-save alone, which
#                 loads the quick-boot snapshot at every start and kept the
#                 Android 17 AVD on JemRec 0.9 for eight days (2026-10-28).
#   -memory 4096  twice the 2 GB the AVDs were made with (hw.ramSize): 8 of
#                 the Mac's 32 GB for the two run at once. Whether it makes
#                 System UI stop answering less often (2026-11-17) is for
#                 the runs to show; nothing measured it yet.
#   -no-boot-anim and no cameras: nothing a check looks at, and work for
#                 the emulator while another one runs its checks.
#   -no-window    nor its window on the Mac: the checks read the screen
#                 through adb. Three of the ten crash reports between
#                 2026-11-12 and 2026-11-18 were that window's own (Qt's
#                 menu bar and timers; two at once as the windows were
#                 brought to the front, 2026-11-15).
# -no-audio: no sound on the Mac at all. A run is two hours of calls,
# ringing and recordings on the Mac's speakers, through the user's meetings,
# and a call's own sound - a tone the emulator's audio HAL makes - played in
# full whatever the volumes (QUIET), Android's master mute, or
# QEMU_AUDIO_OUT_DRV=none, which this emulator ignores (each tried, the run
# still heard, 2026-11-20). Without its sound the Android 17 AVD once played
# too slowly to check - answering (the greeting never played),
# background_playback (2.9 s in 5 s) and both_ears failed twice each,
# 2026-11-18 - but measured again, the audio server started afresh before the
# playback checks (fresh_audio_server, since 1.2.1), background_playback
# played 5030 ms in 5 s and the three playback checks passed, the emulator
# holding none of the Mac's audio (2026-11-20). Its CoreAudio output also
# deadlocked now and then, the emulator's hang detector ending it (four of
# the ten crash reports to 2026-11-18: why_emulator_ended) - none left to
# deadlock; three more were its GPU renderer freeing what a process that
# ended had drawn with (gfxstream's cleanupProcGLObjects). A run stops at an
# emulator that ended, and its retry boots it again.
# -crash-report-mode never: an emulator that crashed or hung before leaves a
# report, and the next to start waits on a dialog on the Mac's screen asking
# whether to send it - every boot, until it is answered (both AVDs waited out
# the boot timeout so on 2026-11-18). Never sent, never asked (the
# emulator's own -help); boot() still says so at once if one asks anyway.
EMULATOR_FLAGS = ["-no-snapshot", "-memory", "4096", "-no-boot-anim", "-camera-back", "none", "-camera-front", "none",
                  "-no-window", "-crash-report-mode", "never", "-no-audio"]


def emulator_binary():
    sdk = os.environ.get("ANDROID_HOME", os.path.expanduser("~/Library/Android/sdk"))
    binary = shutil.which("emulator") or os.path.join(sdk, "emulator", "emulator")
    if not os.path.exists(binary):
        raise RuntimeError(f"no emulator to boot it with ({binary})")
    return binary


def adb_devices():
    return subprocess.run(["adb", "devices"], capture_output=True, text=True, timeout=30).stdout


def on(emulator, command, timeout=15):
    """[command] in the shell of [emulator], a serial; "" if it did not answer."""
    try:
        return subprocess.run(["adb", "-s", emulator, "shell", command], capture_output=True, text=True,
                              timeout=timeout).stdout
    except subprocess.TimeoutExpired:
        return ""


def avd_process(name):
    """The pattern for AVD [name]'s process: "-avd name", or the emulator's
    shorthand "@name" - the launcher passes either on to qemu as given
    (review round 10). Bracketed, a pattern starting with - is no option."""
    return f"([-]avd |[@]){name}( |$)"


def avd_stopped(name):
    # pgrep says 1 for no match.
    return subprocess.run(["pgrep", "-f", avd_process(name)], capture_output=True).returncode == 1


def flush(shell, say=print):
    """What was saved on an emulator put on its disk, by [shell], which runs a
    command there; said, by [say], where it was not. shut_down's `emu kill`
    writes nothing out, and Linux keeps what was written in memory for up to
    35 s (dirty_expire_centisecs 3000, dirty_writeback_centisecs 500, the 16
    AVD). Cut 1.3 s after a call was saved, the 16 and 17 AVDs kept its file,
    which JemRec syncs, and lost its row in Android's media index. Android's
    scan put the row back 52 and 45 s after the cut, so decoder_pause, first
    on that boot, read the list without its newest call, then with it; on the
    16 AVD a row written just before the cut was lost 4 times of 4, and
    flushed first, none of 4 (2026-12-28 and 29). For whoever is about to end
    an emulator that has just saved something, and not in shut_down or
    cold_boot: power_cut cuts through them, and what the disk holds after it
    is what it looks at."""
    if "flushed" not in (quietly(shell, "sync && echo flushed") or ""):
        say("     (the emulator's disk was not flushed: what was saved last may be gone after its next boot)")


def flush_saved():
    """flush, for a check that asks for a boot: its last call saved first,
    the recorder's file of it gone - JemRec deletes that once the recording is
    in Android's media index - where the check failed with the call still up,
    and its cleanup has only just ended it."""
    quietly(wait_for, lambda: "jemrec_rec_" not in sh("ls /data/local/tmp"), 20, "the last call to be saved")
    flush(sh)


def shut_down(emulator, name):
    """AVD [name], on [emulator], shut down, and its process gone: it holds
    the port the next one is started on. Killed if it will not go."""
    subprocess.run(["adb", "-s", emulator, "emu", "kill"], capture_output=True, timeout=30)
    try:
        wait_for(lambda: avd_stopped(name), 60, "", step=1)
    except TimeoutError:
        subprocess.run(["pkill", "-9", "-f", avd_process(name)], capture_output=True)
        wait_for(lambda: avd_stopped(name), 30, f"{name}'s process to end", step=1)
    wait_for(lambda: emulator not in adb_devices(), 60, f"{name} to leave adb", step=1)


def settle(emulator, name):
    """Android goes on starting things for a while after it says it has
    booted, and setting up in the middle of it, the Android 13 AVD, just
    booted, had no recorder within 20 s (2026-11-17). So: the one-minute load
    average below the emulator's CPU count - nothing waiting for a CPU - at
    most SETTLE_TIMEOUT_S, and how long it took said, for the runs to show
    whether it is the right wait."""
    began, read = time.monotonic(), []

    def calm():
        said = on(emulator, "cat /proc/loadavg; nproc").split()
        read[:] = said[:1] + said[-1:]
        return len(said) >= 6 and float(said[0]) < int(said[-1])
    try:
        wait_for(calm, SETTLE_TIMEOUT_S, "", step=5)
        print(f"{emulator}: {name} settled {time.monotonic() - began:.0f} s after its boot (load {read[0]}, {read[1]} CPUs)")
    except TimeoutError:
        load = on(emulator, "cat /proc/loadavg").split()[:1]
        print(f"{emulator}: {name} not settled after {SETTLE_TIMEOUT_S} s (load {load}): going on")


def boot(name, port, wipe=False):
    """AVD [name] booted from nothing on [port], with EMULATOR_FLAGS, and
    settled; its serial. Its data stays, as across any boot - or with [wipe],
    goes: -wipe-data, the phone as it came (--avds --wipe), so a run is not
    shaped by the runs before it: 11 empty recordings and hundreds of an old
    install's, nobody's to write, had gathered on the Android 12 AVD by
    2026-11-17. Asked for, never the default: it wipes an AVD's data."""
    emulator = f"emulator-{port}"
    boot_log = os.path.join(tempfile.gettempdir(), f"jemrec-checks-{name}-boot.log")
    with open(boot_log, "w") as out:
        started = subprocess.Popen([emulator_binary(), "-avd", name, *EMULATOR_FLAGS, *(["-wipe-data"] if wipe else []),
                                    "-port", str(port)],
                                   stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT,
                                   start_new_session=True)

    def up():
        if started.poll() is not None:
            raise RuntimeError(f"{name}'s emulator ended as it started (exit {started.returncode}): see {boot_log}")
        # An emulator that crashed or hung before leaves its report, and the
        # next one to start waits for a dialog on the Mac's screen asking
        # whether to send it - every boot, until it is answered: both AVDs
        # waited out the boot timeout so on 2026-11-18, after the Android 17
        # AVD's QEMU hung. Said at once, not after the timeout.
        with open(boot_log) as emulators_own:
            if "Showing crashdialog to get consent" in emulators_own.read():
                # Its whole session: the launcher's QEMU child holds the
                # port, and killed alone the launcher left it there.
                os.killpg(started.pid, signal.SIGKILL)
                raise RuntimeError(
                    f"{name}'s emulator waits for its crash-report dialog: an emulator crashed or hung "
                    f"before. Answer the dialog, or move the reports out of "
                    f"/tmp/android-$USER/emu-crash-*.db/completed, and run again (see {boot_log})")
        return on(emulator, "getprop sys.boot_completed", timeout=10).strip() == "1"
    began = time.monotonic()
    wait_for(up, BOOT_TIMEOUT_S, f"{name} to boot", step=2)
    print(f"{emulator}: {name} booted from nothing in {time.monotonic() - began:.0f} s")
    settle(emulator, name)
    return emulator


# This run's AVD, asked once at its start (main): an emulator that crashed
# cannot say it, and the retry's fresh boot needs it - asked only then, a
# crash left every failure "not run again" (found 2026-11-18).
avd = ""
# Whether its process can be found by that name (avd_process); and the
# process ids it has, for its crash report: with two AVDs at once the newest
# report may be the other's (review round 10). This boot's, and when it was
# noted: a report of an earlier boot in the same run is not this one's
# (why_emulator_ended).
avd_watched = False
avd_pids = set()
# The wall clock, unlike the waits' (time.monotonic): set against the crash
# reports' file times.
booted_at = time.time()


def note_avd():
    """This run's AVD process found, its ids kept - this boot's only - and
    the time: at the start, and after every boot of its own. Every boot's
    ids kept, and the reports looked for since the run began, a second
    ending named the first's report, written before the second's
    (1.14's review R17, L1)."""
    global avd_watched, booted_at
    found = subprocess.run(["pgrep", "-f", avd_process(avd)], capture_output=True, text=True).stdout.split() \
        if avd else []
    avd_pids.clear()
    avd_pids.update(int(p) for p in found if p.isdigit())
    avd_watched = bool(found)
    booted_at = time.time()


def avd_name():
    said = adb("emu", "avd", "name", timeout=15).splitlines()
    name = said[0].strip() if said else ""
    return "" if name == "KO" else name


def cold_boot():
    """This emulator shut down and booted again from nothing, on its own port
    - or, crashed, booted again."""
    global _left_open
    # A door followed goes with the emulator: adb back on its own serial,
    # which names the emulator and its port (a set_up that failed while
    # following one, follow_left_open).
    unfollow_port()
    _left_open = False
    name = avd or avd_name()
    if not name:
        raise RuntimeError("the emulator did not say which AVD it is")
    emulator_binary()  # before shutting it down: none to boot it again with
    shut_down(home_serial, name)
    boot(name, int(home_serial.removeprefix("emulator-")))
    note_avd()
    follow_left_open()


def emulator_gone():
    """Whether this run's emulator has ended - crashed, or killed by its own
    hang detector: its process gone. Asked between checks, after a check's
    failed try, by a fresh boot and at the run's end - when nothing of a
    check restarts adbd - but by the process, not adb, which a check's own
    adbd restart takes away for seconds."""
    return avd_watched and avd_stopped(avd)


def why_emulator_ended(wait=15):
    """What ended the emulator, from the Mac's crash report written since
    its boot (booted_at) by one of its processes (avd_pids), or None -
    looked for [wait] s, as macOS writes it after the process is gone.
    Four of the ten reports between 2026-11-12 and 2026-11-18 were one
    deadlock: a virtual CPU starting the Mac's sound output
    (AudioDeviceStart) under qemu's lock and its voice lock, CoreAudio's
    thread waiting for that voice lock in qemu's own callback, and every
    other thread for qemu's lock - until the emulator's hang detector ended
    it (GenerateDumpAndDie)."""

    def report():
        for path in sorted(glob.glob(os.path.expanduser("~/Library/Logs/DiagnosticReports/qemu-system-*.ips")),
                           key=os.path.getmtime, reverse=True):
            if os.path.getmtime(path) < booted_at:
                return None
            try:
                with open(path) as f:
                    f.readline()  # the report's header line, then its body
                    body = json.load(f)
            except (OSError, ValueError):
                continue
            if not avd_pids or body.get("pid") in avd_pids:
                return path, body
        return None
    found = None
    deadline = time.monotonic() + wait
    while found is None:
        found = report()
        if found is None and time.monotonic() >= deadline:
            return None
        if found is None:
            time.sleep(1)
    path, body = found
    try:
        symbols = [" ".join(frame.get("symbol", "") for frame in thread.get("frames", []))
                   for thread in body.get("threads", [])]
        faulting = symbols[body.get("faultingThread", 0)] if symbols else ""
    except (OSError, ValueError, IndexError):
        return f"a crash report it left: {path}"
    if "HangDetector" in faulting:
        if any("AudioDeviceStart" in s and "ca_update_voice_running_state_locked" in s for s in symbols):
            why = "its hang detector ended it: its sound output on the Mac deadlocked (CoreAudio)"
        else:
            why = "its hang detector ended it: a thread stopped answering"
    elif "cleanupProcGLObjects" in faulting:
        why = "its GPU renderer crashed freeing what a process that ended had drawn with (gfxstream)"
    elif "QCocoa" in faulting or "QCoreApplication" in faulting:
        why = "its window on the Mac crashed (Qt)"
    else:
        why = f"it crashed ({body.get('exception', {}).get('type', '?')})"
    return f"{why} - {path}"


# --- what a run keeps: its folder, its logcat, each failure's evidence -----------

RUNS_KEPT = 5
RUN_FOLDER = re.compile(r"^\d{8}-\d{6}")
LOGCAT_STAMP = re.compile(r"^\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}\s")


def run_folder(name=None):
    """A folder of this run's own in LOG_DIR, named by when it began (or
    [name], the one --avds made for its AVDs), and the oldest beyond
    RUNS_KEPT removed. Before, each run wrote over the last one's
    <avd>.log and kept no logcat, so what a failure left was gone by the
    next run, and the history said PASS or FAIL alone (2026-11-29)."""
    os.makedirs(LOG_DIR, exist_ok=True)
    folder = os.path.join(LOG_DIR, name or time.strftime("%Y%m%d-%H%M%S"))
    os.makedirs(folder, exist_ok=True)
    runs = sorted(d for d in os.listdir(LOG_DIR)
                  if RUN_FOLDER.match(d) and os.path.isdir(os.path.join(LOG_DIR, d)))
    for old in runs[:-RUNS_KEPT]:
        shutil.rmtree(os.path.join(LOG_DIR, old), ignore_errors=True)
    return folder


class Replay:
    """What a keeper's stream, joined again from the last line's time (`adb
    logcat -T`), prints again: the lines it had from that time on, each as
    often as it had it. Those are dropped once each; any other line, two
    alike in one millisecond among them, is kept. A set of the lines seen
    dropped the second of two alike as well: the self-test's two "report
    written" lines, one millisecond, were kept as one (the 17 AVD,
    2026-11-30)."""

    def __init__(self, recent, last):
        self.left = collections.Counter(entry for entry in recent if last and entry[:18] >= last)

    def again(self, entry):
        """Whether [entry] is one the stream had already: then dropped."""
        if self.left[entry] <= 0:
            return False
        self.left[entry] -= 1
        return True


class LogKeeper:
    """This run's logcat, kept from its start to its end: what a failure is
    traced from, and what the emulator's own faults are known by (FAULTS).

    Two streams, each into a file of the run's folder, joined again whenever
    adbd restarts (set_up's adb root, the port checks) - one `adb logcat`
    ends at the first, three minutes into a run, and a kept log's "no FATAL"
    covered only those minutes (2026-11-06; keep_logcat.sh did this by hand
    beside the full runs from 1.10 on). The radio buffer at every level: the
    RIL's requests are D lines, and the radio race is read from them
    (tmp/emu17-call-loss/FINDINGS.md). Main, system, crash and events at
    Info, JemRec and the recorder in full: the crash buffer has a native
    crash's backtrace, and it is read here rather than from the phone,
    whose crash buffer every `logcat -c` of the checks clears. A rejoin
    starts from the last line's time (-T), and the lines it prints again
    are dropped (Replay). A stream silent for SILENT_S is ended and joined
    again (_watch). The lines since the try under way began (begin) are held
    as well, for its window (since). The files are gzipped at stop()."""

    STREAMS = {"radio": ["-b", "radio", "*:V"],
               "logcat": ["-b", "main,system,crash,events", "*:I", "JemRec:V", "scrcpy:V"]}

    # A stream with no line for this long is ended, and joined again from
    # its last line's time. An `adb logcat` begun on a door that had just
    # closed (follow_port) printed nothing and never ended, and the keeper
    # waited on it: the kept log stopped in a port check, and the four or five
    # checks after it were not in it - the 12, 13 and 16 AVDs in the fifth
    # full run, the 16 in the sixth (2026-11-30; reproduced on the 16 at
    # port_other_used, its streams on 127.0.0.1:54155 after adb had dropped
    # it). In those runs the radio buffer's longest quiet was 12.1 s, the
    # others' 9.4 s.
    SILENT_S = 30

    def __init__(self, folder, name):
        self.paths = {key: os.path.join(folder, f"{name}-{key}.txt") for key in self.STREAMS}
        self.window = {key: [] for key in self.STREAMS}
        # The radio's last answer to a data call's setup (data_call_refused),
        # across tries and boots: a fresh boot's own first setup, seconds into
        # it and long before set_up is done, takes the place of the last
        # boot's.
        self.data_answer = None
        self.lock = threading.Lock()
        self.stopping = threading.Event()
        self.procs = {}
        self.heard = {key: time.monotonic() for key in self.STREAMS}
        self.silenced = collections.Counter()
        self.threads = [threading.Thread(target=self._follow, args=(key,), name=f"keeper-{key}", daemon=True)
                        for key in self.STREAMS]
        self.threads.append(threading.Thread(target=self._watch, name="keeper-watch", daemon=True))
        for thread in self.threads:
            thread.start()

    def _follow(self, key):
        last, recent = None, collections.deque(maxlen=5000)
        with open(self.paths[key], "a", errors="replace") as out:
            while not self.stopping.is_set():
                # The emulator's own transport when it answers, and the way
                # the checks reach it otherwise (serial): while a check
                # follows adbd to another port (follow_port), the door. Not
                # serial alone: it still named a door adb had dropped when
                # adbd was back on the emulator's own (SILENT_S).
                target = home_serial if _state(home_serial) == "device" else serial
                command = ["adb", "-s", target, "logcat", "-v", "threadtime",
                           *(["-T", last] if last else []), *self.STREAMS[key]]
                try:
                    proc = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                            text=True, errors="replace")
                except OSError:
                    time.sleep(1)
                    continue
                # Heard first: a new stream gets its SILENT_S from its start.
                self.heard[key] = time.monotonic()
                self.procs[key] = proc
                if self.stopping.is_set():
                    # Begun as stop() ended the others (the get-state above
                    # takes up to 5 s): ended too, or nothing would.
                    quietly(proc.kill)
                replay = Replay(recent, last)
                for entry in proc.stdout:
                    self.heard[key] = time.monotonic()
                    if not LOGCAT_STAMP.match(entry) or replay.again(entry):
                        continue
                    recent.append(entry)
                    last = entry[:18]
                    out.write(entry)
                    self._take(key, entry.rstrip("\n"))
                proc.wait()
                proc.stdout.close()
                out.flush()
                if not self.stopping.is_set():
                    time.sleep(1)

    def _take(self, key, entry):
        """A line of stream [key], into the try's window; the radio's answer
        to a data call's setup kept as its last (data_answer)."""
        with self.lock:
            self.window[key].append(entry)
            if key == "radio" and "< SETUP_DATA_CALL" in entry:
                m = RIL_LINE.match(entry)
                if m and m.group(3) == "<" and m.group(4) == "SETUP_DATA_CALL":
                    self.data_answer = entry

    def _watch(self):
        """Each stream silent for SILENT_S ended, for its _follow to join it
        again."""
        while not self.stopping.wait(self.SILENT_S / 6):
            for key, proc in list(self.procs.items()):
                if proc.poll() is None and time.monotonic() - self.heard[key] > self.SILENT_S:
                    self.silenced[key] += 1
                    quietly(proc.kill)

    def begin(self):
        """A try begins: its window starts empty."""
        with self.lock:
            for lines in self.window.values():
                lines.clear()

    def since(self, mark=None):
        """Each stream's lines since the try under way began, or since
        [mark]."""
        with self.lock:
            return {key: list(lines[(mark or {}).get(key, 0):]) for key, lines in self.window.items()}

    def mark(self):
        """Where each stream's window is now, for since()."""
        with self.lock:
            return {key: len(lines) for key, lines in self.window.items()}

    def stop(self):
        """The streams ended, and their files gzipped: an hour of a run is a
        few hundred MB as text. Said: a stream that went silent, and one
        with nothing from the run's last SILENT_S - lines a reader of the
        kept log will not find."""
        quiet = {key: time.monotonic() - heard for key, heard in self.heard.items()}
        self.stopping.set()
        for proc in list(self.procs.values()):
            quietly(proc.kill)
        for thread in self.threads:
            thread.join(timeout=30)
        for key, times in sorted(self.silenced.items()):
            print(f"     (the kept {key} went silent {times} time(s), and was joined again from its last line)")
        for key, seconds in sorted(quiet.items()):
            if seconds > self.SILENT_S:
                print(f"     (the kept {key} has nothing from the run's last {seconds:.0f} s)")
        for key, path in self.paths.items():
            if any(t.is_alive() for t in self.threads if t.name == f"keeper-{key}"):
                # Still writing to it: left as it is, not gzipped under it.
                print(f"     (the logcat in {path} left plain: its stream did not end)")
                continue
            try:
                with open(path, "rb") as plain, gzip.open(path + ".gz", "wb") as packed:
                    shutil.copyfileobj(plain, packed)
                os.remove(path)
            except OSError as e:
                print(f"     (the logcat in {path} not gzipped: {e})")


# This run's folder and its keeper: set in main for a run of its own.
RUN_DIR = None
KEEPER = None


def keep_evidence(name, attempt, error):
    """What a failed try leaves for its trace, in one file of the run's
    folder: its message, where it failed (the traceback), the logcat and
    radio lines since it began, and Telecom's state and the tombstones as
    they are now. The file's path, for the output; None with no keeper."""
    if not KEEPER:
        return None
    path = os.path.join(RUN_DIR, f"{avd or home_serial}-{name}-{attempt}.txt")
    window = KEEPER.since()
    merged = sorted(window["logcat"] + window["radio"], key=lambda entry: entry[:18])

    def read(command):
        try:
            return adb("shell", command, timeout=20)
        except Exception as e:  # adb gone: the logcat above is the evidence
            return f"(not read: {e})\n"
    with open(path, "w", errors="replace") as out:
        out.write(f"{name}, try {attempt}: {error}\n")
        # Which line failed: a check may read the screen a dozen times, and a
        # failed read's message (DumpFailed) says only that it failed (review
        # round 24).
        out.write("\n== where it failed\n" + "".join(traceback.format_exception(type(error), error, error.__traceback__)))
        out.write("\n== logcat and radio since it began\n")
        out.write("\n".join(merged) + "\n")
        if adb_answers():
            out.write("\n== dumpsys telecom\n" + read("dumpsys telecom"))
            out.write("\n== tombstones\n" + read("su 0 ls -l /data/tombstones"))
    return os.path.relpath(path, ROOT)


# --- the emulator's own faults -----------------------------------------------------
#
# Each known by a signature read from the device, and each with a repair whose
# result is checked; the check is then run once more on that boot (run), or on
# a fresh boot where the failed try asked for one (boot_after_check). A
# failure with no signature is a FAIL: a blanket rerun on a fresh boot,
# before, let a repeating emulator fault fail runs as "chronic" and could hide
# a flaky check of JemRec's behind a retry that passed (the plan,
# tmp/emulator-checks-plan/PLAN.md, 2026-11-29: Android's "Big test
# stability" - retry at the device level, and fix flaky tests).

FAULTS = {
    # The 16 and 17 images' radio HAL (android.hardware.radio-service.ranchu)
    # writes ATA, and the hang-ups' AT+CHLD, without waiting for the modem's
    # OK; a late OK is read by the next AT+CLCC as an empty list of calls, and
    # Android drops a call the modem keeps (AOSP device/generic/goldfish,
    # hals/radio RadioVoice; traced 2026-11-29, tmp/emu17-call-loss).
    "radio_race": "the emulator's radio dropped a call its modem kept",
    # The 17 image's audio server: SIGSEGV in PatchTrack::getNextBuffer as a
    # call's audio path closes, 25 times in a 66-minute run (2026-11-29), or
    # under it a CFI check failing, 4 of 23 in a run (2026-11-30), or a pure
    # virtual call, 1 of 26 in the next.
    "audioserver_patchtrack": "the emulator's audio server crashed in PatchTrack::getNextBuffer",
    # adb's shell stopped answering with the emulator still up: on the Android
    # 16 AVD, 2026-11-29, in port_other_used, every command after it hung its
    # full timeout for the rest of the run.
    "adb_lost": "adb stopped reaching the emulator, its process still up",
    # An app line logcat never kept: on the Android 16 AVD, 2026-11-30, in
    # battery_restricted, the saver's "save: wrote" for a call, the line the
    # checks read a save by. The same thread's lines on either side of it are
    # there (the packet count, then "monitor: saved"), the file was written
    # and published, and the app's liblog counted no drop (its liblog event,
    # AOSP system/logging liblog/logd_writer.cpp); the run's kept stream has
    # none of it either. One of some 45,000 of the app's lines that run.
    "save_line_lost": "logcat lost the app's line saying it wrote a recording it saved",
    # The 12 image's radio after the framework's restarts (the checks' `stop`
    # and `start`): the phone process ends with the framework without ending
    # its data call - no DEACTIVATE_DATA_CALL in the run's radio log - and
    # each setup after a restart got a new cid: 1 at the boot, 2 and 3 after
    # the first two restarts; at the third the radio refused it
    # (GENERIC_FAILURE), and every setup after it, until a boot. The runs of
    # 2026-12-15 and 2026-12-16 lost mobile data alike; in the last
    # (20261216-221728) the other five images answered every setup across
    # the same restarts. With no mobile data the emulator's console
    # forwards nothing into the guest, so the door to adbd's port
    # (follow_port) does not answer - with Android's own data switch off it
    # did not (probe, 2026-12-16) - and a kick off Wi-Fi waits for a network
    # it never gets: start_without_wifi and wifi_back failed so in that run.
    "data_call_refused": "the emulator's radio refused mobile data after the framework's restarts",
    # The 16 image's radio, a call dialled 7 s after the phone process came
    # back with the framework (framework_restart_own_call, 2026-12-17): the
    # DIAL answered at once, and the list of calls read 2 s later - when 39
    # of the run's other 40 dials read their call ACTIVE - came back empty,
    # with no hang-up asked by anyone; Android dropped the call
    # (GsmCdmaCallTracker: "Pending MO dropped before poll"). The modem kept
    # it: 3 min on, in the next check, it was listed ACTIVE again
    # ("Phantom call appeared ... mo"), and that check failed with it - a
    # call dialled out, which the console does not end. Why the list was
    # empty is not known: the HAL waits for the modem's OK to a dial
    # (RadioVoice::dial, tmp/emu17-call-loss), unlike radio_race's answer,
    # and the AT channel was busy with the SIM's reads then (a SIM_IO took
    # 1.7 s). 1 of 16 runs of that check on 16 in the history
    # (~/.cache/jemrec/emulator-checks.tsv).
    "dial_lost": "the emulator's radio dropped a call as it was dialled, its modem keeping it",
}

# The audio server's crash is the emulator's: with JemRec's recorder stopped
# and the app force-stopped, the Android 17 AVD's audio server crashed so 8
# times in 3.7 minutes of plain calls, against 14 in 4.4 minutes of calls
# JemRec recorded, on two cold boots (tmp/emulator-checks-plan/
# ab_audioserver.py, 2026-11-29). Each came as a call ended, Telecom giving
# up its audio focus.
AUDIOSERVER_NAMED = True

RIL_LINE = re.compile(r"^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+\d+\s+\d+\s+D RILJ\s+: \[(\d{4}|UNSL)\]([<>]) (\S+)(.*)$")
RIL_HANGUPS = {"HANGUP", "HANGUP_FOREGROUND_RESUME_BACKGROUND", "HANGUP_WAITING_OR_BACKGROUND"}
RIL_CALL = re.compile(r"id=(\d+),(\w+)")
PHANTOM = re.compile(r"GsmCdmaCallTracker\s*: Phantom call appeared")
PATCHTRACK = re.compile(r"/system/bin/audioserver \(android::PatchTrack::getNextBuffer")


def radio_race(lines):
    """Where the radio dropped a call, from logcat lines (the radio buffer
    and, for a phantom call, the rest): (time, what, kind), or None.

    The first list of calls the RIL reads after an answer comes back empty
    within RACE_MS of the answer's reply - or after a hang-up with two calls
    up, which leaves one - as when the modem's OK to ATA or AT+CHLD is taken
    for the list (FINDINGS.md: "[0225]< ANSWER", then "[0226]<
    GET_CURRENT_CALLS {}" 4 ms later, the call ACTIVE in the modem 20 s on).
    Nothing of the checks' ends a call that soon after answering it. [kind]:
    "answer", a call ringing in that the modem kept; or "hangup", the other
    call, which may be one dialled out."""
    events = [m.groups() for m in map(RIL_LINE.match, lines) if m]
    held = 0
    for i, (stamp, _, way, name, rest) in enumerate(events):
        if way != "<":
            continue
        if name == "GET_CURRENT_CALLS":
            held = len(RIL_CALL.findall(rest))
            continue
        if name != "ANSWER" and not (name in RIL_HANGUPS and held >= 2):
            continue
        reads = [e for e in events[i + 1:] if e[2] == "<" and e[3] == "GET_CURRENT_CALLS"]
        if not reads or RIL_CALL.findall(reads[0][4]) or _ms(stamp, reads[0][0]) > RACE_MS:
            continue
        kind = "answer" if name == "ANSWER" else "hangup"
        what = "as it was answered" if kind == "answer" else "as the other call was hung up"
        shown = any(RIL_CALL.findall(e[4]) for e in reads[1:]) or any(PHANTOM.search(entry) for entry in lines)
        return stamp, f"{FAULTS['radio_race']} {what} ({stamp}{', listed again after' if shown else ''})", kind
    return None


RACE_MS = 100


def dial_lost(lines):
    """Where the radio dropped a call as it was dialled, from the radio
    log's lines: (time, what), or None. The first list of calls the same
    phone process asked for after a DIAL answered without error is empty,
    with no hang-up asked and no call state change from the modem before
    it. Ending a call the checks' way leaves no such list: the end key or
    Telecom's end on a call not listed yet sends nothing to the radio, and
    the list then holds the call, with a HANGUP after it (unanswered's
    dials, 2026-12-17: listed ACTIVE, then HANGUP 2 ms later); a call
    listed is ended by a HANGUP before the next list. A list asked for
    before the DIAL, or by a phone process started since, is not its."""
    events = []
    for line in lines:
        m = RIL_LINE.match(line)
        if m:
            events.append(m.groups() + (line.split()[2],))
    for i, (stamp, serial, way, name, rest, pid) in enumerate(events):
        if way != "<" or name != "DIAL" or "error" in rest or not serial.isdigit():
            continue
        for e in events[i + 1:]:
            if e[5] != pid:
                break
            if e[3] in RIL_HANGUPS or e[3] == "UNSOL_RESPONSE_CALL_STATE_CHANGED":
                break
            # Its serial after the DIAL's, which the log shows mod 10000.
            if e[2] == "<" and e[3] == "GET_CURRENT_CALLS" and e[1].isdigit() \
                    and 0 < (int(e[1]) - int(serial)) % 10000 < 5000:
                if not RIL_CALL.findall(e[4]):
                    return stamp, f"{FAULTS['dial_lost']} ({stamp})"
                break
    return None


def _ms(first, then):
    """Milliseconds from one logcat time to another, the same year."""
    def at(stamp):
        return datetime.datetime.strptime("2000-" + stamp, "%Y-%m-%d %H:%M:%S.%f")
    return (at(then) - at(first)).total_seconds() * 1000


# How long before a failure the audio server's crash is taken for its cause:
# a check's waits are 15 to 30 s. The crash comes at about every other call's
# end on the 17 AVD (8 in 20 plain calls, 2026-11-29), so one found anywhere
# in a long check's window would name almost any failure there - a blanket
# rerun again, hiding a real one (review round 1).
AUDIOSERVER_BEFORE_S = 30


def audioserver_patchtrack(lines, failed_at=None):
    """The time of the audio server's last PatchTrack crash among logcat
    lines, by its backtrace's frame there - the first, or one under a CFI
    check or a pure virtual call failing in it (2026-11-30) - one within
    AUDIOSERVER_BEFORE_S before [failed_at] (a logcat time) when given - or
    None."""
    found = [entry[:18] for entry in lines if PATCHTRACK.search(entry)]
    if failed_at is not None:
        found = [at for at in found if 0 <= _ms(at, failed_at) <= AUDIOSERVER_BEFORE_S * 1000]
    return found[-1] if found else None


# A crash as a call ends, and the server back at once: on the 17 AVD, 15 of
# a run's 16 crashes came 0.97 to 1.38 s after Telecom set a call
# DISCONNECTED, and the new server started 0.09 to 0.21 s after each - the
# call's audio over, nothing left to reach the dead server. The 16th, a
# SIGTRAP mid-call, left a 5.56 s gap in that call's recording, and its
# server took 5.09 s to come back, the recorder's capture and a stand-in
# call's player failing meanwhile; the check passed (2026-12-07, run
# 20261207-143443; tmp/release-1.16.1/PLAN.md, 4b).
CALL_END_CRASH_S = 2
RESTART_S = 1
TELECOM_ENDED = re.compile(r"Telecom\s*: CallsManager: setCallState \S+ -> DISCONNECTED")
# Each Telecom call's state as it changes, by its id (TC@1, TC@2, ...).
TELECOM_STATE = re.compile(r"Telecom\s*: CallsManager: setCallState \S+ -> (\w+), call: \[Call id=(TC@\d+)")
# The states of Telecom's CallState in which a call has call audio - what a
# recording reads. Not a call ringing in (succession rings one a moment
# after a drop, and its recording starts at the answer) nor one being set
# up; DIALING, as an outgoing call's recording starts there.
TELECOM_AUDIO = {"DIALING", "ANSWERED", "ACTIVE", "ON_HOLD", "PULLING", "AUDIO_PROCESSING"}
AUDIO_FATAL = re.compile(r" F libc\s*: Fatal signal .*\(audioserver\)$")
AUDIO_STARTING = re.compile(r"audioserver_main: main: starting")


def audioserver_in_pass(lines, mark=None):
    """The audio server's PatchTrack crash among the logcat [lines] of a
    try that passed that may have reached what the check read: (its time,
    how), or None. Only a crash in [lines][:mark] - those read when the
    check ended - is judged: one after it falls in the pause before the
    next try (settle_audio_server). Not one that came within
    CALL_END_CRASH_S after Telecom ended a call, with no other call of the
    try still up at it, and a new server starting within RESTART_S of it:
    the call's audio was over, and the server back before anything could
    ask it. With another call still up with call audio - call waiting - the
    crash reaches that call's audio (PLAN 4c). A crash on its own is no answer to whether a
    pass stands (FAULTS, audioserver_patchtrack): one after nearly every
    call's end on 17 would run nearly every check there again."""
    def at(line):
        return line[:18]
    judged = lines if mark is None else lines[:mark]
    fatals = [at(line) for line in lines if AUDIO_FATAL.search(line)]
    ends = [at(line) for line in lines if TELECOM_ENDED.search(line)]
    starts = [at(line) for line in lines if AUDIO_STARTING.search(line)]
    states = [(at(line), m.group(2), m.group(1)) for line in lines for m in [TELECOM_STATE.search(line)] if m]
    for frame in (at(line) for line in judged if PATCHTRACK.search(line)):
        # Its own time: its Fatal signal line, a moment before its backtrace.
        crash = max((f for f in fatals if 0 <= _ms(f, frame) <= 2000), default=frame)
        if not any(0 <= _ms(e, crash) <= CALL_END_CRASH_S * 1000 for e in ends):
            return crash, "with no call ending before it: what was playing or recording lost its audio"
        last = {}
        for when, call, state in states:
            if _ms(when, crash) >= 0:
                last[call] = state
        up = sorted(call for call, state in last.items() if state in TELECOM_AUDIO)
        if up:
            return crash, f"as a call ended, with {', '.join(up)} still up: its audio met a dead server"
        if not any(0 <= _ms(crash, s) <= RESTART_S * 1000 for s in starts):
            return crash, f"as a call ended, and no new server within {RESTART_S} s"
    return None


class FaultInPass(Exception):
    """A try that passed with an emulator fault inside it that may have
    reached what it read (audioserver_in_pass): no pass, but an EMU try,
    repaired and run again as a failed one is."""

    def __init__(self, fault, what, result):
        super().__init__(f"passed, but the emulator's fault may have reached it: {result}")
        self.fault = (fault, what)


# The pause before each try: SETTLE_S since the try before ended - a crash
# at its last call's end comes in it - and the audio server running for
# SETTLE_S, so no check starts on a server coming back. On 2026-12-06 a
# SIGTRAP at mode_switch's call end left app_call_in_front's stand-in call
# without a player ("Cannot create AudioTrack"), and the check passed.
SETTLE_S = 2
# USER_HZ: the clock ticks a second that /proc/<pid>/stat's start time
# counts in - 100 on Android, as on Linux generally (man 5 proc,
# "starttime").
CLOCK_TICKS = 100


def audio_server_age():
    """How long the audio server has run, in s; None with none running, or
    its start not read - adb too: the try's own reads say what is wrong
    (adb_lost), never this wait."""
    try:
        return stat_age(adb("shell", "p=$(pidof audioserver) && cat /proc/$p/stat && echo && cat /proc/uptime",
                            timeout=5))
    except Exception:  # noqa: BLE001 - unread, whatever stopped it
        return None


def stat_age(out):
    """How long a process has run, in s, from [out]: its /proc/<pid>/stat,
    then /proc/uptime on a line of its own. The start time is the 22nd
    field from the start, which is the 20th after the name's closing ')':
    a name may hold spaces or a ')' of its own (man 5 proc)."""
    stat, uptime = out.strip().rsplit("\n", 1)
    return float(uptime.split()[0]) - int(stat.rsplit(")", 1)[1].split()[19]) / CLOCK_TICKS


def settle_audio_server(ended):
    """Before a try: SETTLE_S since [ended] (time.monotonic, or None), and
    the audio server running for SETTLE_S - at most 15 s, then the try goes
    ahead, said."""
    if ended is not None:
        left = SETTLE_S - (time.monotonic() - ended)
        if left > 0:
            time.sleep(left)
    try:
        wait_for(lambda: (audio_server_age() or 0) >= SETTLE_S, 15, "")
    except TimeoutError:
        print(f"     (the audio server not running {SETTLE_S} s after 15 s: the try goes ahead)")


# When the last try ended (time.monotonic): the pause before the next.
try_ended = None


# The app saying a recording is saved, after the saver's own line
# (AfterSave): a second witness for the checks that ask whether anything
# was, as logcat may lose one line (FAULTS, save_line_lost).
SAVED_SAID = re.compile(r"JemRec\s*: (?:(?:monitor|reconcile): saved (\S+)$|part: saved (\S+), a part of its call)", re.M)
SAVE_SAID = r"save: wrote|(?:monitor|reconcile): saved |part: saved "


def save_line_lost(lines):
    """The daemon name of a recording the app said it saved, among logcat
    [lines], with no line of its saver's saying it wrote it - or None. Its
    fetch or its packet count must be among them too: a save that began
    before them is not one whose line was lost."""
    text = "\n".join(lines)
    for m in SAVED_SAID.finditer(text):
        rec = re.escape(m.group(1) or m.group(2))
        before = text[:m.start()]
        if not re.search(rf"session: fetching {rec} |save: {rec} - \d+ packets", before):
            continue
        if not re.search(rf"save: (?:wrote \d+ packets, [\d.]+s from {rec}(?:,|$)|{rec} was cut short while publishing)",
                         before, re.M):
            return m.group(1) or m.group(2)
    return None


def data_call_refused(lines):
    """The time of the radio's last answer to a data call's setup among
    radio [lines] where that answer was a refusal - or None: a setup
    answered after it, or none at all. The RIL says "< SETUP_DATA_CALL
    error 2" for one refused, "< SETUP_DATA_CALL DataCallResponse: {...}"
    for one set up (the Android 12 AVD, 2026-12-16). Read from the keeper's
    last answer (LogKeeper.data_answer), not the try's window: Telephony's
    retries were up to 2 min 7 s apart in that boot, and a try between
    two has none of its own."""
    refused = None
    for m in map(RIL_LINE.match, lines):
        if m and m.group(3) == "<" and m.group(4) == "SETUP_DATA_CALL":
            refused = m.group(1) if m.group(5).lstrip().startswith("error") else None
    return refused


# What a lost mobile data call explains: adb through the door gone with it
# (reach and adb_ready over follow_port), and the kick off Wi-Fi waiting for a
# network (wifi_back) - the two failures of 2026-12-16.
DATA_NEEDED = re.compile(r"adb to the emulator|the kick to fail off Wi-Fi")


def data_needed(error):
    """Whether [error], or one it was raised from, is a failure a lost
    mobile data call explains: an adb command that hung on the door - the
    console's forward, which the mobile data takes with it; a hang on the
    emulator's own transport it does not explain - or one of DATA_NEEDED's."""
    seen = set()
    while error is not None and id(error) not in seen:
        on_door = (isinstance(error, subprocess.TimeoutExpired) and error.cmd and len(error.cmd) > 2
                   and error.cmd[0] == "adb" and error.cmd[1] == "-s" and error.cmd[2].startswith("127.0.0.1:"))
        if on_door or DATA_NEEDED.search(str(error)):
            return True
        seen.add(id(error))
        error = error.__cause__ or error.__context__
    return False


def data_connected(registry):
    """Whether Telephony's registry, as `dumpsys telephony.registry` prints
    it, has mobile data connected (TelephonyManager.DATA_CONNECTED)."""
    return re.search(r"mDataConnectionState=2\b", registry) is not None


# The numbers the checks ring in from: what a call the modem kept as it was
# answered is from (ring_in's callers).
RINGS_IN = (STRANGER_IN, CONTACT, WITH_A_PLUS)


def cancel_rings_in():
    """`gsm cancel` for each number the checks ring in from. The 16 and 17
    images' console knows none of the modem's calls - `gsm list` answers
    only OK with two calls up, `gsm accept` and `gsm hold` "no current
    call" - but its cancel ends a call ringing in or answered, and answers
    OK with or without one (the Android 16 AVD, 2026-11-29). A call dialled
    out it does not end (the end key does, while Android knows the call)."""
    for number in RINGS_IN:
        quietly(adb, "emu", "gsm", "cancel", number, timeout=15)


def last_call_list(lines):
    """The calls the last list the RIL read among radio lines holds, or
    None with no read among them."""
    found = None
    for entry in lines:
        m = RIL_LINE.match(entry)
        if m and m.group(3) == "<" and m.group(4) == "GET_CURRENT_CALLS":
            found = RIL_CALL.findall(m.group(5))
    return found


def radio_lists_after(mark, wait=5):
    """The calls the RIL's LAST list read after [mark] (KEEPER.mark) holds,
    [wait] s on - or as soon as one reads empty: the calls it holds, or
    None for no read. The last, not the first: the cancel of the number with
    no call can make the RIL read the list before the kept call's own
    cancel has ended it - on the Android 17 AVD, 2026-11-29, a read 0.1 s
    after the cancels still listed it, nothing read after it, and the AVD
    was booted afresh where the call may well have gone."""
    end, found = time.monotonic() + wait, None
    while time.monotonic() < end:
        found = last_call_list(KEEPER.since(mark)["radio"])
        if found == []:
            return found
        time.sleep(0.5)
    return found


def adb_answers(timeout=10):
    """A round trip to the emulator's shell, now - not adb's get-state,
    which can say device while every shell command hangs."""
    try:
        return adb_ready() and "jemrec-ok" in adb("shell", "echo jemrec-ok", timeout=timeout)
    except Exception:  # timed out, or no way to the emulator
        return False


def adb_hung(error):
    """Whether [error] is an adb command that hung its full timeout - as on
    the Android 16 AVD, 2026-11-29 - and not one that failed at once: adb
    says at once when adbd is gone, as when debugging is switched off, which
    is JemRec's to put back and a check's to fail."""
    seen = set()
    while error is not None and id(error) not in seen:
        # A check may raise its own error from it (logged_as, back_from_snapshot).
        if isinstance(error, subprocess.TimeoutExpired) and error.cmd and error.cmd[0] == "adb":
            return True
        seen.add(id(error))
        error = error.__cause__ or error.__context__
    return False


def emulator_fault(error):
    """The emulator fault the try that just failed with [error] shows, by
    its signature: (fault, what it saw), or None. Its own reads of the
    phone can fail too: a hang is adb lost, anything else no fault -
    never an exception in place of the check's failure (review round 2)."""
    try:
        return _emulator_fault(error)
    except subprocess.TimeoutExpired:
        return "adb_lost", FAULTS["adb_lost"]
    except Exception as e:  # the check's own failure stands
        print(f"     (the emulator's faults not read: {e})")
        return None


def _emulator_fault(error):
    # The radio's refusal first, before anything asks the phone: a door gone
    # with the mobile data takes adb with it (start_without_wifi), as reach's
    # wait or as a hang - read after a hang's wait for adb below, it was
    # adb_lost, put right on the same boot with no data still. Only for a
    # failure a lost data call explains (data_needed): a framework_restart
    # check's own cleanup restarts the framework after a failure of its own,
    # and is refused just the same (review of the run's fixes, 2026-12-17).
    if KEEPER and data_needed(error):
        refused = data_call_refused([KEEPER.data_answer] if KEEPER.data_answer else [])
        if refused:
            return "data_call_refused", f"{FAULTS['data_call_refused']} ({refused})"
    if adb_hung(error):
        try:
            wait_for(adb_answers, 15, "", step=3)
        except TimeoutError:
            return "adb_lost", FAULTS["adb_lost"]
    window = KEEPER.since() if KEEPER else {"radio": [], "logcat": []}
    radio = radio_fault(window["radio"] + window["logcat"])
    if radio:
        return radio
    at = None
    if AUDIOSERVER_NAMED:
        now = sh("date +'%m-%d %H:%M:%S.%3N'").strip()
        # No time for the failure, no crash named: one anywhere in a long
        # window names almost any failure on 17 (AUDIOSERVER_BEFORE_S).
        if LOGCAT_STAMP.match(now + " "):
            at = audioserver_patchtrack(window["logcat"], now)
    if at:
        return "audioserver_patchtrack", f"{FAULTS['audioserver_patchtrack']} ({at})"
    # Only for a check that waited for a save - each wait for the saver's
    # line says "to be saved" - as a lost line anywhere else in its window
    # is not why it failed.
    lost = save_line_lost(window["logcat"]) if "to be saved" in str(error) else None
    if lost:
        return "save_line_lost", f"{FAULTS['save_line_lost']} ({lost})"
    return None


class BootFailed(Exception):
    """The emulator could not be booted afresh and set up: the run ends
    there, every check reported (run)."""


def put_rules_back():
    """The rules' setting put back after every check has reported - never in
    place of the count: an emulator that ended after the last check, or a
    diag that failed, is said, and the summary and history follow. Only
    adb's timeouts were caught, and an emulator gone ended the run in a
    traceback, with no summary and no history row (1.14's review R17,
    L2)."""
    if emulator_gone():
        print("     (the rules not put back: the emulator ended)")
        return
    try:
        set_prefs(rules_other_numbers=True)
    except Exception as e:  # noqa: BLE001 - whatever it is, the count comes first
        print(f"     (the rules could not be put back: {e})")


def say_ended():
    """An emulator that ended said (GONE), its crash report named, unless a
    check's LOST line said it (ending_said): by the boot after it
    (boot_afresh), or at the run's end, where none comes."""
    global ending_said
    if not ending_said and emulator_gone():
        print(f"GONE        the emulator ended: {why_emulator_ended() or 'no crash report found'}")
        ending_said = True


def boot_afresh(why):
    """This emulator booted cold and set up again, for [why] - or
    BootFailed, once more after one that failed, as a setup is. A fresh
    boot a check asked for is this one (boot_after_check). An emulator that
    ended is said here (GONE), its crash report named, unless a check's
    LOST line said it: whatever path boots it during or between the checks
    - a check's start, a repair, a third fault, power_cut's setup after its
    cut - each ending is said once (say_ended). One that ends while this
    boot is set up is said by the setup's failure below, not as an ending."""
    global fresh_boot_asked, ending_said
    fresh_boot_asked = None
    say_ended()
    ending_said = False
    print(f"     ({why}: {home_serial} booted afresh)")
    for attempt in (1, 2):
        try:
            cold_boot()
            only_an_emulator()
            set_up(APK)
            return
        except Exception as e:  # tried again once, then the run ends there
            if attempt == 2:
                raise BootFailed(f"{home_serial} could not be booted afresh and set up: {e}") from e
            print(f"     (booted afresh, but {e}: once more)")


def repair(fault):
    """The emulator put right after [fault], and the repair checked: True
    if it is the same boot still, False if it had to be booted afresh. A
    repair that fails - a read of the phone that hangs, a wait whose time
    is up, adb refusing a command, an assert on what it read - is a boot
    afresh too, as a check's emulator is put right beyond the repairs:
    raised, it ended the run in a traceback with no summary (_tries calls
    this from its handler; review of the run's fixes, 2026-12-17). A
    mistake in the code is still raised."""
    if fault not in FAULTS:
        raise ValueError(fault)
    try:
        return _repair(fault)
    except (subprocess.SubprocessError, TimeoutError, RuntimeError, OSError, AssertionError) as e:
        boot_afresh(f"{fault}: its repair failed ({first_line(e)})")
        return False


def _repair(fault):
    if fault == "dial_lost":
        # The modem keeps the call, dialled out, and the console ends none
        # such (radio_race's repair): left, it failed the next check
        # (unlocking_start, 2026-12-17).
        boot_afresh("a call the radio dropped as it was dialled")
        return False
    if fault == "radio_race":
        race = radio_race(KEEPER.since()["radio"] + KEEPER.since()["logcat"]) if KEEPER else None
        if not race or race[2] != "answer":
            # The other call of a hang-up may be one dialled out, which
            # nothing on the console ends.
            boot_afresh("a call the radio dropped as another was hung up")
            return False
        if not phone_idle():
            quietly(hang_up)
        mark = KEEPER.mark()
        cancel_rings_in()
        # The modem's call ended tells the RIL, which reads the list again
        # (the Android 16 AVD, 2026-11-29: a call cancelled so, then
        # "< GET_CURRENT_CALLS {}"). Empty, it is gone; no read, none was
        # left of those numbers; a call still in it: booted afresh.
        lists = radio_lists_after(mark)
        # No read at all with the radio log silent: the keeper between its
        # rejoins, nothing known - booted afresh (review round 1).
        heard = bool(KEEPER.since(mark)["radio"])
        if (lists == [] or (lists is None and heard)) and phone_idle():
            print("     (the call the modem kept: cancelled)" if lists == [] else
                  "     (no call the modem kept was left)")
            return True
        boot_afresh("a call the modem kept did not end")
        return False
    if fault == "audioserver_patchtrack":
        wait_for(lambda: sh("pidof audioserver").strip(), 30, "the audio server back after its crash")
        print(f"     ({fresh_audio_server()})")
        return True
    if fault == "save_line_lost":
        # The phone is as it should be, the recording saved: nothing to put
        # right but the check's own reading, run again.
        print("     (nothing to put right: the recording was saved)")
        return True
    if fault == "data_call_refused":
        # Only a boot gives the radio's contexts back. Airplane mode off and
        # on, and the modem's data off and on (`gsm data`), brought no data
        # back on the same AVD after a restart that had left it without any
        # (probe, 2026-12-16).
        boot_afresh("the emulator's radio refused mobile data")

        def connected():
            # A short read: one hung for adb's full minute was the whole wait.
            try:
                return data_connected(adb("shell", "dumpsys telephony.registry | grep -m1 mDataConnectionState=",
                                          timeout=10))
            except subprocess.TimeoutExpired:
                return False  # a read that hung: not connected yet, not a second boot (repair)
        try:
            wait_for(connected, 60, "", step=2)
        except TimeoutError:
            raise BootFailed(f"{home_serial}: no mobile data 60 s after a fresh boot") from None
        print("     (mobile data connected again)")
        return False
    if fault == "adb_lost":
        unfollow_port()
        for target in {serial, home_serial}:
            try:
                subprocess.run(["adb", "-s", target, "reconnect"], capture_output=True, timeout=15)
            except subprocess.TimeoutExpired:
                pass
        try:
            # Never `adb kill-server`: the phone on the Mac's USB and other
            # sessions' emulators use the same server.
            wait_for(adb_answers, 30, "", step=2)
            print("     (adb reconnected)")
            return True
        except TimeoutError:
            boot_afresh("adb did not come back")
            return False
    raise ValueError(fault)


# --- what each run found, kept across runs ---------------------------------------

HISTORY = os.path.join(os.path.expanduser("~"), ".cache", "jemrec", "emulator-checks.tsv")
FULL_DUE_DAYS = 7      # a full run is due this long after the last
FULL_DUE_RELEASES = 5  # or after this many releases

# The checks during which JemRec crashed or stopped responding, in any try:
# such a check fails the run whatever a try after it does - a rerun is for
# the emulator's own faults, not the app's (review, 2026-11-18; Gradle's
# test-retry plugin keeps failOnPassedAfterRetry for the same).
CRASHED = []
# The checks after which the runner found a call still up and ended it:
# each fails, its cleanup did not end its call (review round 1 of 1.13.5).
LEFT_UP = []

# The APK this run installs, for a set_up after a fresh boot (boot_afresh).
APK = None


def tree_said():
    """The tree a run checked: its commit, and whether it had changes."""
    try:
        sha = subprocess.run(["git", "rev-parse", "--short", "HEAD"], capture_output=True, text=True, cwd=ROOT).stdout.strip()
        dirty = subprocess.run(["git", "status", "--porcelain"], capture_output=True, text=True, cwd=ROOT).stdout.strip()
        return sha + ("+changes" if dirty else "")
    except OSError:
        return "?"


def history_row(stamp, tree, sdk, name, tries, tier):
    """One check's line in HISTORY, tab-separated: the run's time, tree and
    API level; the check; its first try (PASS, FAIL, EMU - an emulator fault,
    handled - or LOST, the emulator ended); the last try after it, or "-";
    the first try's seconds, its fault (two, joined by "+", where a try that
    passed but for one also had the radio's put right) and its message's
    first line; the run's tier (core, changed or full); and the last try's
    fault, when a
    try came after the first, or "-": a check that passed its rerun and
    then left a call up said "left_up" nowhere in its row (review round 3
    of 1.13.5). Rows before 2026-11-29 have the first six alone, and their
    second try was a blanket retry; rows before 2026-12-02 the first ten."""
    first = tries[0]
    again = tries[-1]["status"] if len(tries) > 1 else "-"
    again_fault = (tries[-1]["fault"] or "-") if len(tries) > 1 else "-"
    said = (first["message"].strip().splitlines() or ["-"])[0].replace("\t", " ")[:200]
    return "\t".join([stamp, tree, str(sdk), name, first["status"], again, f"{first['seconds']:.0f}",
                      first["fault"] or "-", said, tier, again_fault])


def remember(sdk, results, tier):
    """Each check's tries kept in HISTORY across runs, a row each: a
    rerun that passes says nothing of a check that fails its first try run
    after run, and Android's own guidance is to "keep track of and fix flaky
    tests" (developer.android.com, Test stability). Three "flakes" here were
    bugs - answer_during_voip on the Android 12 AVD failed 4 runs of 5
    (0.24)."""
    os.makedirs(os.path.dirname(HISTORY), exist_ok=True)
    stamp, tree = time.strftime("%Y-%m-%d %H:%M"), tree_said()
    with open(HISTORY, "a") as out:
        for name, tries in results:
            out.write(history_row(stamp, tree, sdk, name, tries, tier) + "\n")


def history_rows():
    """HISTORY's rows as lists, the six-column ones from before too."""
    try:
        with open(HISTORY) as kept:
            return [row for row in (entry.rstrip("\n").split("\t") for entry in kept) if len(row) >= 6]
    except OSError:
        return []


def releases_since(sha):
    """How many releases (a commit "1.2.3: ...") came after [sha], or 0."""
    try:
        return int(subprocess.run(["git", "rev-list", "--count", "-E", "--grep", r"^[0-9]+\.[0-9]+(\.[0-9]+)?: ",
                                   f"{sha}..HEAD"], capture_output=True, text=True, cwd=ROOT,
                                  check=True).stdout.strip() or 0)
    except (subprocess.CalledProcessError, ValueError, OSError):
        return 0


def full_run_due(rows, now, since=releases_since):
    """Why a full run is due, or None: none on record on one of the six
    Android versions, or the oldest of their last ones FULL_DUE_DAYS or
    more ago, or FULL_DUE_RELEASES releases or more since its tree. A run
    is full by its tier column; before it, by holding 55 checks or more."""
    runs = collections.OrderedDict()
    for row in rows:
        runs.setdefault((row[0], row[1], row[2]), []).append(row)
    last = {}
    for (stamp, tree, sdk), of_run in runs.items():
        tier = of_run[0][9] if len(of_run[0]) > 9 else ("full" if len(of_run) >= 55 else "")
        if tier == "full":
            last[sdk] = (stamp, tree)
    missing = [sdk for sdk in SDKS if sdk not in last]
    if missing:
        return f"no full run on record for API {', '.join(missing)}"
    stamp, tree = min(last[sdk] for sdk in SDKS)
    days = (now - datetime.datetime.strptime(stamp, "%Y-%m-%d %H:%M")).days
    if days >= FULL_DUE_DAYS:
        return f"the last full run on every version is {days} days old ({stamp})"
    count = since(tree.split("+")[0])
    if count >= FULL_DUE_RELEASES:
        return f"{count} releases since the last full run ({stamp})"
    return None


def say_if_full_run_due():
    why = full_run_due(history_rows(), datetime.datetime.now())
    if why:
        print(f"a full run is due: {why} - python3 tools/emulator_checks.py --full")


# --- what passed already: each check's verdict, kept by its keys --------------------

# One row a check, an AVD and a run, tab-separated: the run's time, its
# folder and tree, the AVD, the check, its verdict (verdicts), and the three
# keys - the APK's (apk_key), the check's code (code_keys) and the AVD's
# (image_key). Beside HISTORY: outside the repository, which a gradle clean
# or a deleted worktree would take with it.
PASSES = os.path.join(os.path.expanduser("~"), ".cache", "jemrec", "emulator-passes.tsv")


def avd_dir(avd):
    """AVD [avd]'s folder: as its .ini says (path=), or <AVD home>/<avd>.avd.
    The AVD home is ANDROID_AVD_HOME, or ~/.android/avd, where the
    emulator looks."""
    home = os.environ.get("ANDROID_AVD_HOME") or os.path.join(os.path.expanduser("~"), ".android", "avd")
    try:
        with open(os.path.join(home, f"{avd}.ini")) as ini:
            for line in ini:
                if line.startswith("path="):
                    return line.split("=", 1)[1].strip()
    except OSError:
        pass
    return os.path.join(home, f"{avd}.avd")


def image_key(avd):
    """What AVD [avd] boots: the SHA-256 of its config.ini - its own
    settings, which the emulator does not write at a boot (their times on
    2026-12-09: written 2026-10-20 to 2026-11-30, booted that day;
    hardware-qemu.ini, written at every boot, is left out) - of its system
    image's source.properties and build.prop (config.ini's image.sysdir.1,
    in the SDK), and of the emulator's source.properties, its revision.
    Bazel's android_device names its system image as one of its inputs
    (system_image). None where one cannot be read: then nothing is skipped
    or kept for the AVD."""
    if not avd:
        return None
    try:
        with open(os.path.join(avd_dir(avd), "config.ini"), "rb") as f:
            config = f.read()
        sysdir = re.search(rb"^image\.sysdir\.1\s*=\s*(.+?)\s*$", config, re.M).group(1).decode()
        sdk = os.environ.get("ANDROID_HOME", os.path.expanduser("~/Library/Android/sdk"))
        parts = [config]
        for path in (os.path.join(sdk, sysdir, "source.properties"), os.path.join(sdk, sysdir, "build.prop"),
                     os.path.join(os.path.dirname(os.path.realpath(emulator_binary())), "source.properties")):
            with open(path, "rb") as f:
                parts.append(f.read())
    except (OSError, AttributeError, RuntimeError):
        return None
    digest = hashlib.sha256()
    for part in parts:
        digest.update(hashlib.sha256(part).digest())
    return digest.hexdigest()[:16]


def files_key(paths):
    """The SHA-256 of [paths]' names, under ROOT, and contents."""
    digest = hashlib.sha256()
    for path in paths:
        with open(path, "rb") as f:
            digest.update(os.path.relpath(path, ROOT).encode() + b"\0" + hashlib.sha256(f.read()).digest())
    return digest.hexdigest()[:16]


def _source_now():
    with open(os.path.abspath(__file__)) as f:
        return f.read()


# This script's source as Python compiled it, read at its import: an edit
# saved during a run is not the code its verdicts are kept with (review
# round 1).
OWN_SOURCE = _source_now()


def run_keys(apk):
    """The keys a run's verdicts are kept by, but the AVD's: (the APK's,
    {check: its code key}) - the code as this run's, and the files its
    names stand for (INPUT_FILES) as they are now."""
    return apk_key(apk), code_keys(OWN_SOURCE, {name: files_key(sources()) for name, sources in INPUT_FILES.items()})[0]


def pass_rows():
    """PASSES' rows, oldest first, each [time, run, tree, AVD, check,
    verdict, apk key, code key, image key]."""
    try:
        with open(PASSES) as kept:
            return [row for row in (entry.rstrip("\n").split("\t") for entry in kept) if len(row) == 9]
    except OSError:
        return []


def keep_verdicts(rows):
    """[rows] added to PASSES, under a lock: two worktrees may run at once."""
    os.makedirs(os.path.dirname(PASSES), exist_ok=True)
    with open(PASSES, "a") as kept:
        fcntl.flock(kept, fcntl.LOCK_EX)
        kept.write("".join("\t".join(row) + "\n" for row in rows))


def passed_already(rows, checks, apk, codes, image):
    """{check: the run it last passed in} for those of [checks] that
    passed on these keys - the APK's, its code's ([codes]), the AVD's
    ([image]) - and never failed on them. One that failed on them, before a
    pass or after, runs every time: Develocity always runs a test that
    failed or was flaky lately, and Bazel one whose last result failed. No
    image key, nothing is skipped."""
    if not image:
        return {}
    passed, failed = {}, set()
    for row in rows:
        if row[6] == apk and row[8] == image and row[7] == codes.get(row[4]):
            if row[5] == "PASS":
                passed[row[4]] = row[1]
            else:
                failed.add(row[4])
    return {name: passed[name] for name in checks if name in passed and name not in failed}


AUDIT_SAID = "failed where it passed on this build and code"


def audit(rows, said, apk, codes, image):
    """[(check, the run it passed in)] for each check [said] failed on keys
    a run before passed it on: the keys miss an input of the check's, or it
    is flaky. Azure's test impact analysis is checked the same way, by
    running every test and comparing with what it picked."""
    passed = {}
    for row in rows:
        if row[5] == "PASS" and row[6] == apk and row[8] == image and row[7] == codes.get(row[4]):
            passed[row[4]] = row[1]
    return [(name, passed[name]) for name, verdict in said.items() if verdict == "FAIL" and name in passed]


def not_again(runs, apk):
    """[runs] - [(AVD, its checks)] - less what passed already on each
    (passed_already), said in a line an AVD: ([(AVD, the checks left)] for
    those with any left, {AVD: how many passed already} for every one)."""
    rows = pass_rows()
    key, codes = run_keys(apk)
    left, done = [], {}
    for avd, checks in runs:
        passed = passed_already(rows, checks, key, codes, image_key(avd))
        done[avd] = len(passed)
        if passed:
            by_run = collections.defaultdict(list)
            for name in checks:
                if name in passed:
                    by_run[passed[name]].append(name)
            print(f"     {avd}: passed already on this build and code, not run: {len(passed)} ("
                  + "; ".join(f"run {run}: {', '.join(names)}" for run, names in by_run.items()) + ")")
        rest = [name for name in checks if name not in passed]
        if rest:
            left.append((avd, rest))
    return left, done


def first_stage(runs, rows, codes):
    """The checks of [runs] - [(AVD, its checks)] - whose code passed
    nowhere yet, on no AVD and no build: the new ones and the changed. On
    the AT_ONCE AVDs that hold the most of them: [(AVD, those checks)].
    They run first, and a failure among them ends the run there, not two
    hours later."""
    proven = {(row[4], row[7]) for row in rows if row[5] == "PASS"}
    fresh = [(avd, [name for name in checks if (name, codes.get(name)) not in proven]) for avd, checks in runs]
    ranked = sorted(fresh, key=lambda run: -len(run[1]))  # stable: the run's order between equals
    return [(avd, names) for avd, names in ranked[:AT_ONCE] if names]


# --- every AVD, booted and checked here ------------------------------------------

AT_ONCE = 2  # more at once makes calls flaky (CLAUDE.md)
RUN_TIMEOUT_S = 3 * 60 * 60  # a full run takes about an hour an AVD
LOG_DIR = os.path.join(ROOT, "app", "build", "emulator-checks")


def running_emulators():
    """{serial: AVD name} of every emulator adb sees."""
    found = {}
    for entry in adb_devices().splitlines():
        emulator = entry.split("\t")[0]
        if emulator.startswith("emulator-"):
            try:
                answer = subprocess.run(["adb", "-s", emulator, "emu", "avd", "name"], capture_output=True,
                                        text=True, timeout=15).stdout.splitlines()
            except subprocess.TimeoutExpired:
                answer = []
            found[emulator] = answer[0].strip() if answer else ""
    return found


def run_avds(runs, parts, args, flags, tier, rank=None, notes=()):
    """[runs] - [(AVD, its checks)], in the order to run them - run on AVDs
    booted from nothing (check_avds), [parts] naming each AVD's part and
    [tier] giving a list of checks its tier. What passed already on an AVD
    is not run there again (not_again), and an AVD left with nothing, or
    with quarantined checks alone, is not booted - but under --full and
    --no-skip; [rank] sorts what is left again, as main sorted it. Then,
    with more than AT_ONCE AVDs left, the checks whose code passed nowhere
    yet (first_stage) run first on the two that hold the most of them, and
    a failure there ends the run. [notes]: lines said with the run's last.
    Exit status: 0 if no check failed."""
    known_avds([a for a, _ in runs])
    apk = args.apk or build_shrunk()

    def given(checks):
        return ["--only", ",".join(checks), "--tier", tier(checks)] + flags

    done, held, table = {}, {}, ([], list(notes))

    def left_to_run(runs):
        # What passed already left out, an AVD left with quarantined checks
        # alone not booted, and the rest in [rank]'s order: before the first
        # stage, and again after it, which passed more.
        runs, passed = not_again(runs, apk)
        for a, n in passed.items():
            done[a] = done.get(a, 0) + n
        if not args.with_quarantined:
            runs, alone = quarantined_alone(runs)
            held.update(alone)
        if rank:
            runs.sort(key=rank)
        return runs

    if not (args.full or args.no_skip):
        runs = left_to_run(runs)
        codes = run_keys(apk)[1]
        # A quarantined check is no new check to run first: check_here
        # leaves it out, or with --with-quarantined runs it apart and keeps
        # no row, so it would never stop being new, and its AVD would be
        # booted for it alone at every run.
        runnable = [(a, [n for n in names if not quarantined(n, a)]) for a, names in runs]
        stage = first_stage(runnable, pass_rows(), codes) if len(runs) > AT_ONCE else []
        if stage:
            print(f"== first, the checks whose code passed nowhere yet - new, or changed since - on "
                  f"{' and '.join(a for a, _ in stage)}: a failure among them ends the run here")
            kept = len(pass_rows())
            code = check_avds([(a, given(names), "new and changed checks first") for a, names in stage], apk,
                              wipe=args.wipe, last=False, table=table)
            # A FAIL kept for one of them ends it; an AVD that gave none (not
            # booted, its run cut short) leaves them to run with the rest.
            fresh = {(a, name) for a, names in stage for name in names}
            failed = sorted({(row[4], row[3]) for row in pass_rows()[kept:]
                             if row[5] == "FAIL" and (row[3], row[4]) in fresh and row[7] == codes.get(row[4])})
            if failed:
                ran = dict(stage)
                left = {a: [n for n in names if n not in ran.get(a, ())
                            and (args.with_quarantined or not quarantined(n, a))] for a, names in runs}
                print(f"== a new or changed check failed ({', '.join(f'{n} on {a}' for n, a in failed)}): the rest "
                      f"not run - " + "; ".join(f"{a}: {len(names)} checks" for a, names in left.items()))
                say_if_full_run_due()
                return 1
            if code:
                print("== the first part left some of its checks with no verdict (an AVD not booted, or a run cut "
                      "short): they run with the rest")
            print("== then the rest")
            runs = left_to_run(runs)
    told = {}
    for a, part in parts.items():
        said = [part] if part else []
        if done.get(a):
            said.append(f"{done[a]} passed already")
        if a in held:
            said.append("quarantined, not run: " + ", ".join(
                f"{name} (since {QUARANTINE[(name, SDK_OF.get(a))][0]}: {QUARANTINE[(name, SDK_OF.get(a))][1]})"
                for name in held[a]))
        told[a] = "; ".join(said)
    return check_avds([(a, given(checks), told[a]) for a, checks in runs], apk, wipe=args.wipe,
                      idle=[(a, told[a]) for a in told if a not in {name for name, _ in runs}], table=table)


def quarantined(name, avd):
    """Whether check [name] is quarantined on AVD [avd]'s version."""
    return (name, SDK_OF.get(avd)) in QUARANTINE


def quarantined_alone(runs):
    """[runs] - [(AVD, its checks)] - less the AVDs whose checks are all
    quarantined on their version (quarantined), which check_here would boot
    to run none of: (those left, {AVD: its quarantined checks} for those
    taken out)."""
    left, held = [], {}
    for avd, checks in runs:
        if checks and all(quarantined(name, avd) for name in checks):
            held[avd] = checks
        else:
            left.append((avd, checks))
    return left, held


def known_avds(names):
    """Ends the run, before any boot, where an AVD of [names] is none the
    emulator knows: a version left out unsaid is a version not checked."""
    known = subprocess.run([emulator_binary(), "-list-avds"], capture_output=True, text=True).stdout.split()
    unknown = [n for n in names if n not in known]
    if unknown:
        sys.exit(f"no such AVD: {', '.join(unknown)} (there are: {', '.join(known)}); "
                 f"--avds names the ones to run")


def check_avds(runs, apk, wipe=False, idle=(), last=True, table=None):
    """Each AVD of [runs] - (its name, the arguments its run is given, the
    part it runs) - booted from nothing, checked by a run of this script of
    its own, and shut down: [AT_ONCE] at a time, in the order given, each
    line of theirs printed as it comes, after its AVD's name, and kept in a
    folder of this run's own (run_folder). The last lines: a line an AVD,
    those of the run's parts before first ([table]: (their lines, the
    audit's lines), this part's added), then [idle] - (AVD, its part) of
    those left with nothing to run - and each check the audit named, which
    would scroll away above. [last]: this is the run's last part, after
    which a full run due is said. Exit status: 0 if no check on any of them
    failed."""
    table = table if table is not None else ([], [])

    def last_lines(folder=None):
        print("\n== every AVD")
        for line in table[0]:
            print(line)
        for name, part in idle:
            print(f"{name:20} nothing to run   ({part})")
        for line in table[1]:
            print(line)
        if folder:
            print(f"logs: {os.path.relpath(folder, ROOT)}/")
        if last:
            say_if_full_run_due()

    if not runs:
        last_lines()
        return 0
    names = [name for name, _, _ in runs]
    passed = {name: passed_on for name, passed_on, _ in runs}
    parts = {name: part for name, _, part in runs}
    known_avds(names)
    # Booted cold, each one: one already up is shut down first. One of any
    # other name keeps its port, and is not touched.
    for emulator, name in running_emulators().items():
        if name in names:
            print(f"{emulator}: {name} is up: shut down, to be booted from nothing")
            flush(lambda command: on(emulator, command))
            shut_down(emulator, name)
    for name in names:
        if not avd_stopped(name):  # up, but not on adb
            subprocess.run(["pkill", "-9", "-f", avd_process(name)], capture_output=True)
            wait_for(lambda: avd_stopped(name), 30, f"{name}'s process to end", step=1)
    taken = running_emulators()
    ports = queue.Queue()
    for port in [p for p in range(5554, 5586, 2) if f"emulator-{p}" not in taken][:AT_ONCE]:
        ports.put(port)
    folder = run_folder()
    printing = threading.Lock()
    results = {}

    def say(name, entry):
        with printing:
            print(f"[{name}] {entry}", end="" if entry.endswith("\n") else "\n")

    def check(name):
        port = ports.get()
        emulator = f"emulator-{port}"
        began = time.monotonic()
        summary, code = None, None
        try:
            boot(name, port, wipe=wipe)
            with open(os.path.join(folder, f"{name}.log"), "w") as kept:
                checking = subprocess.Popen([sys.executable, "-u", os.path.abspath(__file__), "--serial", emulator,
                                             "--apk", apk, "--run-dir", folder, *passed[name]],
                                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, cwd=ROOT)
                timer = threading.Timer(RUN_TIMEOUT_S, checking.kill)
                timer.start()
                for entry in checking.stdout:
                    kept.write(entry)
                    kept.flush()
                    say(name, entry)
                    if re.match(r"API \d+: \d+ of \d+ passed", entry):
                        summary = entry.strip()
                    if AUDIT_SAID in entry:
                        table[1].append(f"{name:20} {entry.strip()}")
                code = checking.wait()
                timer.cancel()
        except Exception as e:  # every AVD reported, whatever one does
            say(name, f"not checked: {e}")
            summary = f"not checked: {e}"
        finally:
            try:
                flush(lambda command: on(emulator, command), lambda said: say(name, said))
                shut_down(emulator, name)
            except Exception as e:
                say(name, f"(not shut down: {e})")
            ports.put(port)
        results[name] = (code, summary, (time.monotonic() - began) / 60)

    if ports.empty():
        sys.exit(f"no emulator port free of {', '.join(taken)}")
    started = []
    for name in names:
        # In the order given, AT_ONCE at a time: the next starts as one ends.
        while sum(w.is_alive() for w in started) >= AT_ONCE:
            time.sleep(1)
        worker = threading.Thread(target=check, args=(name,), name=name)
        worker.start()
        started.append(worker)
    for worker in started:
        worker.join()
    for name in names:
        code, summary, minutes = results.get(name, (None, "not checked", 0))
        table[0].append(f"{name:20} {summary or f'no count (exit {code})'}   {minutes:.0f} min"
                        + (f"   ({parts[name]})" if parts[name] else ""))
    last_lines(folder)
    return 0 if all(results.get(n, (1,))[0] == 0 for n in names) else 1


# How many times one check is run again on its boot after an emulator fault
# (on a fresh one where the failed try asked for it: boot_after_check); the
# next fault boots it afresh for one try more, and one after that fails it,
# naming the fault.
SAME_BOOT_RERUNS = 2


def order_prep(check, previous):
    """What a check takes from the one before it in CHECKS, set up when that
    one did not just run on this boot (a pick of checks, or a fresh boot).
    succession starts from what rules leaves - Other numbers off: before,
    a pick left out the stranger of a check picked to run ahead of it
    (incoming). And taken off again after it, as caller_id, next in CHECKS,
    does: left on, they left out the stranger of a check run after it
    (greeting_hangup, 2026-11-13).

    And JemRec's window made anew, on home, whatever the one before left it
    on: it comes back where it was even after its process ends (SavedPlace),
    so battery_restricted, run right after new_messengers for once, looked
    for home's card on the Messenger calls screen (the 16 AVD, 2026-12-24,
    and again with those two alone). Its process and its recorder stay."""
    if previous:
        sh(f"am start -W --activity-clear-task -n {PKG}/.MainActivity")
    if check is succession and previous is not rules:
        set_prefs(rules_other_numbers=False)
        start_recorder()
    if previous is succession and check is not caller_id:
        set_prefs(rules_other_numbers=True)
        start_recorder()


def first_line(error):
    return (str(error).strip().splitlines() or [""])[0]


def run(checks, no_rerun=False):
    """Each of [checks] run and reported: PASS; FAIL; or EMU, a fault of
    the emulator's own (FAULTS) - in a try that failed, or in one that
    passed where it may have reached what the check read
    (audioserver_in_pass) - repaired and the check run once more on
    that boot (on a fresh one where the failed try asked for it:
    boot_after_check) - SAME_BOOT_RERUNS times, then on a fresh boot, then
    a FAIL naming it. An emulator that ends (GONE, LOST) is booted afresh,
    and the check run on it. [no_rerun]: no try after a fault, for working
    on a check. Returns [(name, tries)], each try a dict: status, fault,
    seconds, message."""
    results = []
    # The crashes the last try ended at: the next starts from them, so a
    # crash or "isn't responding" filed between two - an ANR is filed seconds
    # after the fact - is the next one's, not no one's (review, 2026-11-18).
    seen = None
    previous = None  # the check run just before on this boot (order_prep)
    for at, check in enumerate(checks):
        name = check.__name__
        tries, booted_after = [], False
        try:
            previous, seen, booted_after = _tries(check, tries, previous, seen, no_rerun)
        except BootFailed as e:
            # Every check reported, the rest not run: the summary and the
            # history are kept, as before when a retry's boot failed.
            # Failed, for the run and its history; but no verdict of the
            # check's own to keep (check_here), "ran" False.
            print(f"FAIL {name:11} {e}")
            tries.append(dict(status="FAIL", fault=None, seconds=0.0, message=str(e), ran=False))
            results.append((name, tries))
            for left in checks[at + 1:]:
                print(f"FAIL {left.__name__:11} not run: {e}")
                results.append((left.__name__, [dict(status="FAIL", fault=None, seconds=0.0,
                                                     message=f"not run: {e}", ran=False)]))
            # Not on to the end's say_ended: an emulator still gone after a
            # boot that failed is that failure, said above, not an ending.
            # Where an ending came before the boot - said by the boot itself
            # or by a LOST line, and cleared by the boot - it would be said
            # again, the same crash report named twice (1.14's review R18,
            # n2); and power_cut's own boot that failed would be said as an
            # ending, which its cut was not (R19, n3; R20, n2).
            return results
        # A fresh boot after it is set up anew: nothing of it left for the next.
        previous, seen = (None, None) if booted_after else (check, seen)
        results.append((name, tries))
    # An emulator that ended after the last check's last try, no boot to
    # say it (1.14's review R17, n2).
    say_ended()
    if fresh_boot_asked:
        print(f"     (to boot afresh before using this emulator again: {fresh_boot_asked})")
    return results


# Why a check asked for its emulator to be booted afresh before it is
# used again - the next check, or the asking check's rerun
# (boot_after_check) - or None.
fresh_boot_asked = None
# Whether the running emulator's ending was said, by a check's LOST line or
# by say_ended: the boot after it (boot_afresh) says it otherwise, and
# clears this; the run's end says one no boot came after. An ending belongs
# to a boot, not to a check's tries: a check that ended with it under
# --no-retry, or at its last fault, is followed by the next check's boot
# (1.14's review R16, n1); and an emulator that ended after its check's
# try, while its fault was read, by a repair's boot (n2).
ending_said = False


def boot_after_check(why):
    """This emulator to be booted afresh before it is used again - the next
    check, or the asking check's rerun after a repair - the running one's
    evidence kept by then (_tries): for what only a restart clears. A boot
    that fails there is the next check's, as at any check's start - not the
    asking check's, which may have passed - or the rerun's. The last
    check's is not booted: --avds shuts its emulator down, and an emulator
    given with --serial is said to need it (run). A check that can ask
    it seconds after a call flushes that call too (flush_saved)."""
    global fresh_boot_asked
    fresh_boot_asked = why


def _tries(check, tries, previous, seen, no_rerun):
    """The tries of one check (run), appended to [tries]: (the check run
    just before on this boot, the crashes the last try ended at, whether it
    was booted afresh after the check)."""
    global ending_said, try_ended
    name, booted_after = check.__name__, False
    while True:
        # A fresh boot a check asked for (boot_after_check), before the
        # emulator is used again: the next check, or this one's rerun after a
        # repair on the same boot. Read only at the next check's start, it
        # came after that rerun (1.14's review R13, L1). Any fresh boot
        # clears it (boot_afresh): one for an emulator that ended is that
        # boot too, looked at first so the boot names its crash report,
        # unless a LOST line named it (R14, N1).
        if emulator_gone():
            boot_afresh(f"the emulator ended before {name}"
                        + (f"; and asked: {fresh_boot_asked}" if fresh_boot_asked else ""))
            previous, seen = None, None
        elif fresh_boot_asked:
            boot_afresh(fresh_boot_asked)
            previous, seen = None, None
        elif not adb_answers():
            # A check before lost adb and its cleanup could not tell: not
            # this check's adb timeouts, one after another.
            print(f"     (adb lost before {name})")
            if not repair("adb_lost"):
                previous, seen = None, None
        # A call ringing in that the modem kept, whatever left it.
        cancel_rings_in()
        # And a call dialled out that a check left up - dial raised before
        # its hang-up - which the console's cancel does not end. Up, it made
        # the next check's call one waiting over it, and the app rightly let
        # adbd be mid-call: on the Android 13 AVD, 2026-12-01, opus_valid's
        # failed dial stayed up five minutes, and start_without_wifi and
        # battery_restricted failed under it.
        # A cleanup that left one up fails the check before, which passed
        # with it (review round 1 of 1.13.5); and an adb that hangs here is a
        # call that cannot be ended, not the run's end.
        try:
            wait_for(phone_idle, 5, "")
        except TimeoutError:
            # Before a rerun, the call is this check's own failed try's -
            # failed or put right already, not the check before's - unless
            # that try passed but for the emulator's fault (FaultInPass): its
            # cleanup left the call, as a pass's would, and that fails the
            # check (1.16.1's review). A call state that could not be read is
            # no call proved up (review round 2).
            state = re.search(r"mCallState=(\d)", sh("dumpsys telephony.registry | grep -m1 mCallState=") or "")
            if not state:
                leaver = None
            elif tries:
                leaver = name if tries[-1].get("passed") else None
            else:
                leaver = previous.__name__ if previous else None
            by = (f"{name}'s own try before" if tries else "unknown: the call state could not be read"
                  if not state else leaver or "a step before this boot")
            print(f"     (a call left up before {name}, by {by}: ended)")
            if leaver:
                LEFT_UP.append(leaver)
            try:
                hang_up()
            except Exception as e:  # noqa: BLE001 - adb's TimeoutExpired too
                boot_afresh(f"a call left up would not end ({type(e).__name__})")
                previous, seen = None, None
        except Exception as e:  # noqa: BLE001 - adb's TimeoutExpired too
            boot_afresh(f"whether a call was left up could not be read ({type(e).__name__})")
            previous, seen = None, None
        settle_audio_server(try_ended)
        if KEEPER:
            KEEPER.begin()
        start, crashes = time.monotonic(), None
        try:
            order_prep(check, previous)
            nothing_pending()
            crashes = seen if seen is not None else app_crashes()
            try:
                result = check()
            finally:
                try_ended = time.monotonic()
            after = app_crashes()
            seen = after
            assert crashes is None or after is None or not (after - crashes), \
                f"JemRec crashed or stopped responding during it: {sorted(after - crashes)}: {result}"
            # What it read may have met the audio server's crash (4b): one
            # before the check ended (the mark), judged with what came up to
            # RESTART_S past it - a crash just before the end had its new
            # server's line still to come (PLAN 4c, A5).
            hit = None
            if KEEPER and AUDIOSERVER_NAMED:
                lines = KEEPER.since()["logcat"]
                if audioserver_in_pass(lines):
                    time.sleep(RESTART_S + 0.5)
                    hit = audioserver_in_pass(KEEPER.since()["logcat"], mark=len(lines))
            if hit:
                raise FaultInPass("audioserver_patchtrack",
                                  f"{FAULTS['audioserver_patchtrack']} ({hit[0]}, {hit[1]})", result)
            took = time.monotonic() - start
            print(f"PASS {name:11} {result}  ({took:.0f} s)")
            tries.append(dict(status="PASS", fault=None, seconds=took, message=""))
            break
        except BootFailed:
            raise  # the run's end (run), not this check's failure
        except Exception as e:  # report every check, whatever one does
            took = time.monotonic() - start
            attempt = len(tries) + 1
            faults_before = sum(1 for t in tries if t["status"] in ("EMU", "LOST"))
            if emulator_gone():
                # Its own crash is no crash of JemRec's.
                print(f"LOST {name:11} {first_line(e)}  ({took:.0f} s)\n       -- the emulator ended during it: "
                      f"{why_emulator_ended() or 'no crash report found'}")
                ending_said = True
                tries.append(dict(status="LOST", fault=None, seconds=took, message=str(e)))
                if no_rerun or faults_before > SAME_BOOT_RERUNS:
                    tries[-1]["status"] = "FAIL"
                    break
                continue  # booted afresh at the top
            # A crash or "isn't responding" of JemRec's own: no fault of
            # the emulator's, and kept, so a try after it that passes does
            # not hide it (main) - found or not by the check's own assert.
            crashed = False
            try:
                after = app_crashes()
                seen = after
                crashed = crashes is not None and after is not None and bool(after - crashes)
            except Exception:  # not in place of the check's own failure
                seen = None
            if crashed:
                CRASHED.append(name)
            fault = None if crashed else e.fault if isinstance(e, FaultInPass) else emulator_fault(e)
            evidence = keep_evidence(name, attempt, e)
            if fault and faults_before <= SAME_BOOT_RERUNS:
                kind, what = fault
                print(f"EMU  {name:11} {what}  ({took:.0f} s)\n       the check: {first_line(e)}")
                if evidence:
                    print(f"       evidence: {evidence}")
                tries.append(dict(status="EMU", fault=kind, seconds=took, message=str(e),
                                  passed=isinstance(e, FaultInPass)))
                # Passed but for the fault: a radio race in it too is put
                # right as after a pass, or its call is found at the loop's
                # top and laid at the check's door (review round 2) - and
                # named on the try's row beside the fault, as a pass's row
                # names it (1.19.1's review, round 2).
                found, fresh = race_put_right("the same try") if isinstance(e, FaultInPass) else (None, False)
                if found:
                    tries[-1]["fault"] = f"{kind}+{found}"
                if fresh:
                    previous, seen = None, None
                if no_rerun:
                    # The check's last try, and that repair's boot after
                    # it: said to the run, which hands the next check no
                    # call this one left (1.19.1's review). Run again, the
                    # check's try after it says its own.
                    booted_after = booted_after or fresh
                    break
                # Booted afresh by that already: no second boot, for the
                # third fault or a repair that boots (1.19's lows, F4).
                if fresh:
                    pass
                elif faults_before == SAME_BOOT_RERUNS:
                    boot_afresh(f"{kind} a third time")
                    previous, seen = None, None
                elif not repair(kind):
                    previous, seen = None, None
                print(f"       -- the emulator put right: {name} run again")
                continue
            said = str(e).strip()
            print(f"FAIL {name:11} {first_line(said)}  ({took:.0f} s)"
                  + ("\n" + "\n".join(said.splitlines()[1:]) if "\n" in said else f"\n{what_happened()}"))
            if fault:
                print(f"       ({fault[1]}, for the {faults_before + 1}th time in this check)")
            # After its cleanup: a check that prints it as it fails prints
            # it above this, and a snapshot's load has taken the phone back.
            print("       -- now, the check's cleanup done:")
            print(where_things_stood())
            if evidence:
                print(f"       evidence: {evidence}")
            tries.append(dict(status="FAIL", fault=fault[0] if fault else None, seconds=took, message=said))
            break
    if tries and tries[-1]["status"] == "PASS":
        # A race in a check that passed leaves the call for the next to trip
        # on: on 2026-11-29 caller_id passed through one, and number_names
        # after it failed (FINDINGS.md).
        found, booted = race_put_right("a check that passed")
        if found:
            tries[-1]["fault"] = found
        if booted:
            booted_after = True
    return previous, seen, booted_after


def radio_fault(lines):
    """The radio's fault in [lines], as (kind, what it was), or None. A dial
    dropped first: its repair boots the emulator afresh, which puts a race
    beside it right too, where the race's repair neither ends a call
    dialled out nor reads a list after one - and the try's row names what
    was put right (1.19's lows, F2; 1.19.1's review). Then a race."""
    lost = dial_lost(lines)
    if lost:
        return "dial_lost", lost[1]
    race = radio_race(lines)
    if race:
        return "radio_race", race[1]
    return None


def race_put_right(where):
    """A radio race, or a dial dropped (dial_lost), in the try just ended -
    one that passed, or passed but for another fault of the emulator's
    (FaultInPass) - put right, outside the check's try: a repair that fails
    is no failure of the check's (review round 2 of 1.13.5). Either leaves
    a call in the modem for the next check to trip on. Said with [where].
    (The fault found or None, whether the repair booted the emulator
    afresh.)"""
    lines = KEEPER.since()["radio"] + KEEPER.since()["logcat"] if KEEPER else []
    named = radio_fault(lines)
    if not named:
        return None, False
    kind, what = named
    print(f"     ({what}, in {where}: put right before the next)")
    try:
        return kind, not repair(kind)
    except BootFailed:
        raise
    except Exception as e:  # noqa: BLE001 - the next loop top looks again
        # The phone's own failures boot afresh in repair(); what is left here
        # is anything else, said and not raised: the try is over, and its
        # verdict stands.
        print(f"     (not put right: {e})")
        return kind, False


def with_left_up(results, left_up):
    """[results] with each check in [left_up] failed: the runner found its call
    still up after it and ended it. The summary failed such a check, but its
    HISTORY row said PASS (review round 2 of 1.13.5, S7-history). Its passed
    try is the failure now - as pytest records a test whose teardown failed
    against that test ("failed on teardown", _pytest/junitxml.py) - not a try
    added after it, which would read as a failed rerun. A try already failed
    keeps its own reason."""
    marked = []
    for name, tries in results:
        if name in left_up and tries and tries[-1]["status"] == "PASS":
            tries = tries[:-1] + [dict(tries[-1], status="FAIL", fault="left_up",
                                       message="a call left up after it, ended before the next check")]
        marked.append((name, tries))
    return marked


def verdicts(results):
    """{check: PASS or FAIL} of [results] (run): FAIL where its last try
    failed or the emulator ended under it, where JemRec crashed or stopped
    responding during any try (CRASHED), or where it left a call up
    (LEFT_UP); PASS where its last try passed. One whose last try was an
    emulator fault left as it was (--no-retry) has none."""
    said = {}
    for name, tries in results:
        if tries[-1]["status"] in ("FAIL", "LOST") or name in CRASHED or name in LEFT_UP:
            said[name] = "FAIL"
        elif tries[-1]["status"] == "PASS":
            said[name] = "PASS"
    return said


def summary(sdk, results, quarantined_run, quarantined_left):
    """The run's last lines, the first of them "API <n>: <passed> of <run>
    passed" (check_avds reads it); and whether it failed."""
    counted = [(n, t) for n, t in results if n not in quarantined_run]
    said = verdicts(counted)
    failed = [n for n, _ in counted if said.get(n) == "FAIL"]
    unrun = [n for n, _ in counted if n not in said]  # --no-retry
    passed = len(counted) - len(failed) - len(unrun)
    handled = [f"{n} ({', '.join(x['fault'] or 'emulator ended' for x in t if x['status'] in ('EMU', 'LOST'))};"
               f" then {t[-1]['status']})" for n, t in counted if any(x["status"] in ("EMU", "LOST") for x in t)]
    print(f"API {sdk}: {passed} of {len(counted)} passed" + (f"; failed: {', '.join(failed)}" if failed else ""))
    if handled:
        print(f"     emulator faults, put right: {'; '.join(handled)}")
    if unrun:
        print(f"     not checked, an emulator fault and no rerun (--no-retry): {', '.join(unrun)}")
    for n, t in results:
        if n in quarantined_run:
            print(f"     quarantined, run apart: {n} {t[-1]['status']}")
    for name, (since, why) in quarantined_left:
        print(f"     quarantined, not run: {name} (since {since}: {why})")
    crashed = sorted(set(CRASHED))
    if crashed:
        print(f"API {sdk}: failed - JemRec crashed or stopped responding during: {', '.join(crashed)}")
    left_up = sorted(set(LEFT_UP))
    if left_up:
        print(f"API {sdk}: failed - a call left up after: {', '.join(left_up)}")
    return bool(failed)


def main():
    global serial, avd, home_serial, RUN_DIR, KEEPER, APK
    # Each line as it is printed, into a log file too: Python holds output
    # going to a file until it exits, and a run of an hour showed nothing of
    # where it was (2026-11-17).
    sys.stdout.reconfigure(line_buffering=True)
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--serial", help="an emulator already up, to check (emulator-5554 when no AVDs are asked for)")
    parser.add_argument("--avds", help="comma-separated AVDs to boot from nothing, check and shut down, "
                                       f"{AT_ONCE} at a time, e.g. jemrec-api33,jemrec-api36")
    which = parser.add_mutually_exclusive_group()
    which.add_argument("--core", action="store_true", help="the core checks alone, on the Android 12 and 17 AVDs")
    which.add_argument("--changed", nargs="?", const="origin/main", metavar="BASE",
                       help="the core checks and those tagged for the files changed since BASE (origin/main): "
                            "on the Android 12 and 17 AVDs; for a platform tag, all on 16, the core and "
                            "version-specific ones on 12 and 17, and the core and those whose path changes there "
                            "on 13, 14 and 15; for an SDK change, all on all six; "
                            "none for files that reach neither the APK nor a check")
    which.add_argument("--files", metavar="LIST",
                       help="as --changed, for the files listed in LIST, one a line - with no diff of them read, so "
                            "no SDK change is seen, and a change to this script takes all its checks (only which of "
                            "them it changed itself is read, against origin/main)")
    which.add_argument("--full", action="store_true", help="every check, on all six AVDs: the weekly run")
    parser.add_argument("--narrow", action="append", default=[], metavar="FILE=TAGS:REASON",
                        help="with --changed or --files, give FILE only these of its own tags (comma-separated, or "
                             "core), for a change smaller than they are; the reason is printed at the run's end. "
                             "Refused for a file that reaches every check. Once a file")
    parser.add_argument("--apk", help=f"install this instead of building {SHRUNK_APK}")
    parser.add_argument("--only", help="comma-separated checks to run, e.g. succession,caller_id")
    parser.add_argument("--wipe", action="store_true",
                        help="with --avds, boot each AVD with its data wiped (-wipe-data): the phone as it came")
    parser.add_argument("--no-retry", action="store_true",
                        help="report a check the emulator failed as it is, without putting the emulator right and "
                             "running it again")
    parser.add_argument("--with-quarantined", action="store_true",
                        help="run the quarantined checks too, reported apart")
    parser.add_argument("--no-skip", action="store_true",
                        help="run every check picked, also one that passed already on this build, its code and the "
                             "AVD's image (--full never skips)")
    parser.add_argument("--run-dir", help=argparse.SUPPRESS)  # check_avds' folder for this AVD's run
    parser.add_argument("--tier", default="full", help=argparse.SUPPRESS)  # for the history
    args = parser.parse_args()
    if args.narrow and not (args.changed or args.files):
        parser.error("--narrow goes with --changed or --files")
    tier, only, notes = args.tier, args.only, []
    flags = (["--no-retry"] if args.no_retry else []) + (["--with-quarantined"] if args.with_quarantined else [])
    if args.core or args.changed or args.files or args.full:
        every, own = False, set()
        if args.core:
            names, platform, why = [c.__name__ for c in CHECKS if c.__name__ in CORE], False, ["the core checks"]
        elif args.full:
            names, platform, why, every = [c.__name__ for c in CHECKS], True, ["every check"], True
        else:
            if args.files:
                with open(args.files) as listed:
                    files, version_only, script = [f.strip() for f in listed if f.strip()], set(), None
                # Which checks are new or changed is this branch's to say.
                own = changed_files("origin/main")[4] if SCRIPT in files else set()
            else:
                files, version_only, script, every, own = changed_files(args.changed)
            try:
                narrow = narrowed(args.narrow, files)
            except ValueError as e:
                parser.error(str(e))
            names, platform, why = pick(files, version_only, script, narrow)
            if every:
                names, platform = [c.__name__ for c in CHECKS], True
                why = ["compileSdk, targetSdk or minSdk changed: every check, on all six"] + why
            notes = narrow_said(narrow)
            if narrow and (every or pick(files, version_only, script)[:2] == (names, platform)):
                notes = ["--narrow took nothing away: the rest of the change takes the same checks"]
        if not names:
            # Nothing to build, install or boot for: the APK and the checks
            # are those the last runs had.
            print("nothing to run: no change reaches the APK or a check")
            for reason in why:
                print(f"     {reason}")
            sys.exit(0)
        keep = uncovered(script) if args.changed else set()
        if keep:
            why.append(f"{', '.join(sorted(keep))}: run in their own right, their coverers changed")
        plan = spread(names, platform, every, keep, own)
        # For a run on --serial here: --core is the core's, as before the
        # version split (review round 1 of 1.13.3).
        tier = tier_of(names, args.core)
        print(f"{len(names)} checks:")
        for reason in why:
            print(f"     {reason}")
        only = ",".join(names)
        if not args.serial:
            if args.avds:
                # The AVDs named, each with its own part, or every check picked.
                runs = [(a, plan.get(SDK_OF.get(a), names)) for a in args.avds.split(",")]
            else:
                runs = [(AVDS[sdk], checks) for sdk, checks in plan.items()]
            # Longest first: two at a time, the next as one ends, so the two
            # lanes end about together.
            rows = history_rows()
            runs.sort(key=lambda run: -estimate(SDK_OF.get(run[0]), run[1], rows))
            parts = {a: "the core checks" if args.core else part_of(SDK_OF[a], platform, every)
                     if SDK_OF.get(a) in plan else "every check picked" for a, _ in runs}
            for a, checks in runs:
                print(f"     {a}: {parts[a]}, {len(checks)} checks")
            sys.exit(run_avds(runs, parts, args, flags, lambda checks: tier_of(checks, args.core),
                              rank=lambda run: -estimate(SDK_OF.get(run[0]), run[1], rows),
                              notes=notes))
    elif args.avds:
        picked = only.split(",") if only else [c.__name__ for c in CHECKS]
        runs = [(a, picked) for a in args.avds.split(",")]
        sys.exit(run_avds(runs, {a: "" for a, _ in runs}, args, flags,
                          lambda checks: "changed" if only else tier_of(checks)))
    serial = args.serial or "emulator-5554"
    home_serial = serial
    # Before anything asks the emulator's shell: adbd may be on a port a run
    # cut short left open.
    follow_left_open()
    only_an_emulator()
    avd = avd_name()
    note_avd()
    if avd and not avd_watched:
        print(f"{serial}: {avd}'s process not found by its name: an emulator that ends mid-run will not be "
              f"told apart from a failed check")
    RUN_DIR = args.run_dir or run_folder(f"{time.strftime('%Y%m%d-%H%M%S')}-{home_serial}")
    # check_avds makes its folder first; one named by hand may not be there,
    # and the run's logs and evidence would go nowhere (1.14's review round 22).
    os.makedirs(RUN_DIR, exist_ok=True)
    KEEPER = LogKeeper(RUN_DIR, avd or home_serial)
    try:
        code = check_here(args, only, tier)
    finally:
        for note in notes:
            print(note)
        KEEPER.stop()
    if not args.run_dir:
        print(f"logs: {os.path.relpath(RUN_DIR, ROOT)}/")
        say_if_full_run_due()
    sys.exit(code)


def set_up_and_run(apk, checks, no_retry):
    """JemRec set up on this emulator - once more on a fresh boot where
    that fails, but with [no_retry] - and [checks] run (run), each check
    that left a call up failed (with_left_up), the rules put back after:
    their results."""
    try:
        set_up(apk)
    except Exception as e:
        # The same emulator trouble, before any check: on 2026-11-17 the
        # Android 13 AVD, just booted, had no recorder up within 20 s.
        if no_retry:
            raise
        print(f"-- setting up failed ({e}): again on {serial} booted afresh")
        cold_boot()
        only_an_emulator()
        set_up(apk)
    results = with_left_up(run(checks, no_rerun=no_retry), set(LEFT_UP))
    put_rules_back()
    return results


def own_verdicts(results, apart=()):
    """verdicts of [results], but of a check a failed boot left unrun (run:
    "ran" False) - the run failed, but no verdict of the check's own is
    there to keep, unless it crashed JemRec or left a call up (CRASHED,
    LEFT_UP), which are its own - and but of those run [apart], the
    quarantined ones --with-quarantined runs, which no history or count
    keeps either."""
    last = {name: tries[-1] for name, tries in results}
    return {name: verdict for name, verdict in verdicts(results).items()
            if name not in apart and (last[name].get("ran", True) or name in CRASHED or name in LEFT_UP)}


def check_here(args, only, tier):
    """This emulator set up and checked; the exit status."""
    global APK
    watch_for_dialogs()
    APK = args.apk or build_shrunk()
    key, codes = run_keys(APK)
    # Kept and read only for an AVD this script booted (check_avds gives
    # --run-dir): EMULATOR_FLAGS, in every code key, are its boot's. One
    # already up (--serial alone) may have been booted any way, from a
    # snapshot too (review round 1).
    image = image_key(avd) if args.run_dir else None
    sdk = sh("getprop ro.build.version.sdk").strip()
    print(f"{home_serial}: Android API {sdk}")
    picked = only.split(",") if only else None
    checks = [c for c in CHECKS if not picked or c.__name__ in picked]
    if args.run_dir and not image:
        print(f"     {avd or home_serial}: no key for its image (its config.ini or system image not found): "
              f"nothing is skipped or kept for it")
    reinstall.apk = APK
    if tier == "full" and not FULL <= {c.__name__ for c in checks}:
        tier = "changed"  # a pick of checks (--only) is no full run, for full_run_due
    left = [(c.__name__, QUARANTINE[(c.__name__, sdk)]) for c in checks if (c.__name__, sdk) in QUARANTINE]
    quarantined_run = {name for name, _ in left} if args.with_quarantined else set()
    if not args.with_quarantined:
        checks = [c for c in checks if (c.__name__, sdk) not in QUARANTINE]
    results = set_up_and_run(APK, checks, args.no_retry)
    # Not a run with --no-retry: working on a check fails it often (review,
    # 2026-11-18), and its faults went unrepaired.
    if not args.no_retry:
        remember(sdk, [(n, t) for n, t in results if n not in quarantined_run], tier)
    failed = summary(sdk, results, quarantined_run, [] if args.with_quarantined else left)
    said = own_verdicts(results, quarantined_run)
    if image:
        for name, run_passed in audit(pass_rows(), said, key, codes, image):
            print(f"     {name}: {AUDIT_SAID} (run {run_passed}): the keys miss an input of the check's, "
                  f"or it is flaky")
        stamp, tree, folder = time.strftime("%Y-%m-%d %H:%M"), tree_said(), os.path.basename(RUN_DIR)
        keep_verdicts([[stamp, folder, tree, avd or home_serial, name, verdict, key, codes[name], image]
                       for name, verdict in said.items() if name in codes])
    return 1 if failed else 0


if __name__ == "__main__":
    main()
