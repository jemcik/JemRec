# How JemRec works

The design, the measurements behind it, and every feature in depth. The
[README](../README.md) is the short version; this is the long one, for anyone
who wants to know why a call recorder for unrooted Android is built the way
this one is - or to check that it does what it says.

**Contents**

- [The fact and the obstacle](#the-fact-and-the-obstacle)
- The recorder: [ADB host and device](#the-phone-is-both-adb-host-and-adb-device) ·
  [bootstrap, not transport](#adb-is-a-bootstrap-not-a-transport) ·
  [the daemon records](#the-daemon-records-the-app-collects) ·
  [the authenticated socket](#the-socket-is-authenticated-in-both-directions) ·
  [inside the recorder](#inside-the-recorder) ·
  [staying alive without Wi-Fi](#staying-alive-without-wi-fi) ·
  [starting without Wi-Fi](#starting-without-wi-fi) ·
  [unplugged from a computer](#unplugged-from-a-computer) ·
  [a USB mode changed](#a-usb-mode-changed-with-the-cable-in) ·
  [a screen lock and the USB default](#a-screen-lock-and-the-usb-default) ·
  [after a restart](#after-a-restart) ·
  [after Android's framework restarts](#after-androids-framework-restarts) ·
  [coming back without you](#coming-back-without-you) ·
  [settings kept in step](#settings-kept-in-step) ·
  [Wireless debugging, only to start](#wireless-debugging-only-to-start) ·
  [finding Wireless debugging's port](#finding-wireless-debuggings-port) ·
  [stopped in the background](#stopped-in-the-background) ·
  [a phone that dies mid-call](#a-phone-that-dies-mid-call)
- The features: [recording and being asked](#recording-and-being-asked) ·
  [phone calls left to the phone](#phone-calls-left-to-the-phone) ·
  [the button over calls](#the-button-over-calls) ·
  [quality and size](#quality-and-size) ·
  [exact call tracking](#exact-call-tracking) ·
  [whose calls to record](#whose-calls-to-record) · [file names](#file-names) ·
  [messenger calls](#messenger-calls) ·
  [messenger apps read from their code](#messenger-apps-read-from-their-code) ·
  [phone calls through the mixer](#phone-calls-that-play-through-the-mixer) ·
  [your side's level](#your-sides-level) ·
  [the call-type microphone](#the-call-type-microphone-tried-and-not-taken) ·
  [the other side's level](#the-other-sides-level) ·
  [their voice in your microphone](#their-voice-in-your-microphone) ·
  [their side lined up with its echo](#their-side-lined-up-with-its-echo) ·
  [a phone call's two sides](#a-phone-calls-two-sides) ·
  [how loud a recording is](#how-loud-a-recording-is) ·
  [phone calls in mono](#phone-calls-in-mono) ·
  [Google Meet and other apps' calls](#google-meet-and-other-apps-calls-through-telecom) ·
  [the answering machine](#the-answering-machine) ·
  [whether a message would be kept](#whether-a-message-would-be-kept) ·
  [a call you did not take](#a-call-you-did-not-take-is-a-missed-call) ·
  [the Calls tab](#the-calls-tab) · [whose file it is](#whose-file-it-is) ·
  [reading the lists](#reading-the-lists) ·
  [how the lists move](#how-the-lists-move) ·
  [playing a recording](#playing-a-recording) ·
  [playing in the background](#playing-in-the-background) ·
  [playing at your ear](#playing-at-your-ear) ·
  [both sides in both ears](#both-sides-in-both-ears) ·
  [speed and long pauses](#speed-and-long-pauses) ·
  [a recording's details](#a-recordings-details) · [three looks](#three-looks) ·
  [the language](#the-language) ·
  [a tap while it checks](#a-tap-while-the-app-is-checking) · [one window](#one-window) ·
  [keeping and deleting](#keeping-deleting-and-cleaning-up) ·
  [marks inside the recording](#marks-inside-the-recording) ·
  [settings to a file and back](#settings-to-a-file-and-back) ·
  [notifications](#after-the-call-and-when-something-is-wrong) ·
  [the last call's report](#the-last-calls-report) ·
  [a notification's last words](#a-notifications-last-words)
- The phone: [permissions](#what-it-does-not-ask-for) ·
  [reading the debugging switches](#reading-the-debugging-switches) ·
  [when the phone refuses the grant](#when-the-phone-refuses-the-grant) ·
  [what stays switched on](#what-stays-switched-on) ·
  [keeping the pairing](#keeping-the-pairing) ·
  [off, and debugging with it](#off-and-debugging-with-it)
- The code: [errors and cancellation](#errors-and-cancellation) ·
  [where coroutines run](#where-coroutines-run) ·
  [a decoder taken away](#a-decoder-taken-away) ·
  [the ADB client, built here](#the-adb-client-built-here)

## The fact and the obstacle

The whole design follows from one fact and one obstacle.

**The fact.** Android's `voice-call` audio source carries both sides of a call,
and reading it needs `CAPTURE_AUDIO_OUTPUT` and
`CAPTURE_VOICE_COMMUNICATION_OUTPUT` — signature-level permissions no ordinary
app can hold. But `com.android.shell`, the UID an ADB session runs as, holds
them both.

**The obstacle.** Getting shell privilege normally means a computer, or root, or
a second app like Shizuku that you keep alive. JemRec needs none of them,
because the phone can be its own computer.

## The phone is both ADB host and ADB device

The app embeds an ADB client. It pairs, over `127.0.0.1`, with the phone's own
Wireless debugging — the same SPAKE2 pairing a laptop does, with the six-digit
code, except both ends are on the same handset. Nothing leaves the phone, and no
network is involved beyond the loopback interface.

## ADB is a bootstrap, not a transport

The session exists for a few seconds. In it the app runs `pm grant` to give
*itself* `WRITE_SECURE_SETTINGS`, allow-lists a notification listener if you
asked it to hide Android's debugging notification, and launches a small Java
daemon with `app_process` from a jar it carries as an asset. Then it closes the
session. The *session* is short, and so is Wireless debugging: since 1.5 it is
on only for a start, and USB debugging stays on — see [Wireless debugging,
only to start](#wireless-debugging-only-to-start) and [What stays switched
on](#what-stays-switched-on).

That matters because ADB is not there when you need it. With Wi-Fi off, `adbd`
tears its listener down completely, and the shell UID may not pin a port — so
anything that needed ADB at the moment a call arrives would simply not record.
A process spawned from an ADB shell, on the other hand, **outlives the
connection**. Start it once; talk to it forever over a loopback socket that
needs no network at all.

## The daemon records; the app collects

The daemon watches the call state itself and writes the call to a file. The app
is not on the audio path at all.

That split was forced by measurement. When the app muxed the live audio, this
phone's process manager froze it while the dialer was in front, its socket
reader stalled, and the tail of every call was lost: a 76.7-second call arrived
as 14 to 44 seconds. The daemon runs as shell, outside app management, and is
never frozen. Afterwards the app fetches the finished file at whatever pace the
system allows — a freeze there costs a slower copy, never a lost second.

**Two collect it, by one set of rules.** The call service collects a call's
recording as the call ends. Whatever a wake that did not land leaves on the
recorder is collected later: by the keep-alive, and, with exact call tracking,
a few seconds after the last call. Both go through one saver, and what each
does after a save is one table, so where the two differ it is written down:
only the call service tells you at once of a recording that came out empty or
could not be saved; only a later collection keeps trying a file that fails,
and gives it up after a week, deleting the recorder's copy. The missed-call check runs after both: after a
call the call service saved, and after each of the keep-alive's collections.

- A recording is noted as saved before the recorder's copy is deleted, so a
  copy that outlives its save — a delete that did not get through — is only
  deleted next time. A messenger call's too, since 0.27; before, it was saved
  a second time.
- A save cut short - the app's process killed in the middle of it, as Android
  kills one it needs the memory of - is finished or undone by the next save
  of that file (1.2, `SaveJournal`). Before each step the save writes down
  what it is about to do, at once (`commit`: `apply` "starts an asynchronous
  commit to disk", and a kill meanwhile loses it). Killed while writing, the
  places it opened are deleted - a MediaStore row still pending, a picked
  folder's file already under its own name - and the recorder's copy is
  saved anew under the same names; killed while publishing, every part
  written whole, the next save reads what each place holds before it changes
  anything - still pending, there, gone - publishes what is pending, notes
  each as the save would have, says it stopped early if it was to be (decided
  before the publish, and written down with it), and deletes the recorder's
  copy. A place whose provider will not say what it holds leaves it all for a
  later collection: taken for published, an unanswered question had the
  recorder's only copy deleted (review round 9). After a week of that silence,
  timed apart from a failing save's week, the recorder's copy is saved anew
  where saving goes now and nothing is deleted - if the place answers again,
  the call may then have two copies (round 11). A part lost - abandoned when
  it would not publish, or its pending row expired - is saved again from the
  recorder's copy, only parts no one has seen deleted first; each part is
  written down as published as it is, so one the user deleted since is told
  from one lost. With the recorder's copy already gone, nothing is undone.
  Produced on the Android 17 and 12 emulators (`killed_mid_save`, 2026-11-18),
  the debug build holding the save where the check kills it (`SaveHold`), or
  ending the process itself straight after a write of the journal: before, a
  kill right after publishing saved the call twice, the second as "(1)" -
  the ledger's note and the recorder's delete come after the publish, and
  `NonCancellable` keeps out a cancellation, not a kill - and a kill while
  writing left its MediaStore row pending, hidden, for Android's seven days;
  in a picked folder the file under the recording's own name showed. With
  the journal, the six kills first produced - mid-transfer, before and after
  publishing, in the standard folder and a picked one - were each saved
  whole and once, nothing left.
- A recording of two calls (call waiting) is saved as one file each, and noted
  only once every file is saved: a part that would not save is saved at the
  next try, the others again with it, rather than lost.
- A fetch says how long the file is before it sends it (1.2; the recorder's
  `fetch-length`, said in its answer to a ping), and one that brings fewer
  bytes is a transfer cut short - the recorder ended in the middle of it, as
  an Honor's unplug or Android's memory reaper does - and the recorder's copy
  is kept for the next try. Before, the bytes that came were taken for the
  whole recording and saved, and at the next collection the recorder's whole
  copy was dropped as one saved already. A recorder from before 1.2 says no
  length, and is read as it always was: an app talks to one for days after an
  update, until a revive replaces it.
- The recorder's list of its files ends with how many it sent (1.2; its
  `list-end`, said in its answer to a ping), and a list without that end is
  no answer: one cut short - the recorder ended mid-reply - read before as
  "these are all", let a pass take a file missing from it for gone, and a
  save it then finished let the next collection delete the recorder's only
  copy of a part that was lost (review round 10). A recorder from before 1.2
  says no `list-end`, and its list is read to its end as before - but not
  trusted for "gone": until round 11 of the reviews every list of one was no
  answer, and nothing it held was collected nor any missed call told until a
  revive replaced it.
- A recording is dropped when recording is switched off at its call's end;
  switched off and on again before the end, it is kept whole (the Honor,
  2026-11-02). Both collectors judge that moment: the call service reads the
  switch as the call's end reaches it; a later collection goes by the end
  Telecom gave, or else by the recording's own end, which is when the
  recorder's wake to the call service goes.

## The socket is authenticated in both directions

Loopback is shared by every process on the phone, so the daemon's port would
otherwise let any app fetch a recording, delete one, or open a live capture of
the call in progress. Each connection now proves itself with an HMAC exchange
over a token the app generated and handed to the daemon in its environment:

```
app    ->  'A' + client nonce
daemon ->  daemon nonce + HMAC(token, "jemrec-daemon" | nonces)
app    ->  HMAC(token, "jemrec-client" | nonces) + command
```

The daemon proves itself **first**, because anything can bind that port while
the daemon is down and a scheme that sent the token as a password would hand it
over. The token never crosses the socket, and both nonces are fresh, so nothing
can be replayed. A bare ping needs no handshake and answers with the protocol
version and the daemon's build hash — which is how the app spots a daemon left
behind by an older install, and replaces it. A connection turned away is logged
with the uid that made it, read from `/proc/net/tcp`. A TIME_WAIT row says uid
0, and up to Linux 6.16 so does a socket its owner has already closed, so since
1.13.5 such a client is logged as gone instead of as uid 0: JemRec stopped by a check mid-connection read "uid 0"
on the Android 15 and 16 AVDs (2026-12-02). A client gone mid-handshake is
turned away the same way, however it ended: closed, silent past the time limit,
or reset. A process killed with the recorder's reply unread in its socket ends
with a reset, and until 1.14 that went past the refusal to the recorder's own
error line, stack trace and all (JemRec force-stopped by a check between its
nonce and its proof, the Android 13 AVD, 2026-12-04); the refusal now names how
it ended. Refusals are logged at most once in 10 s, with a count, as any app
can cause one in a loop; so, each kind on its own, are a connection past the
eight sessions open at once and a bare ping gone before its answer. After the
proof, a client's end (a reset, a broken pipe, a silence, a greeting's upload
cut short) is one line at info, as nginx and OpenSSH log one, and the
recorder's own errors keep their stack trace. On the app's side, a command that
reached the recorder and failed - before its first byte, during the handshake,
or sending it - is logged with its reason, for every command: the best-effort
pushes dropped theirs. The two sent on a timer - the apps'-calls picture each
second of a call, the ping until a recorder answers - are logged once a minute
each, with a count of the ones held back.

Every connection the app opens with a time limit to the phone's own loopback -
the recorder's commands, the look for a recorder on its port, the checks for
adbd - goes through one function (`LoopbackSocket`) that tries a connect again,
on a fresh socket, when it said EAGAIN. A timed connect can say it though the
kernel goes on to connect: Android's `IoBridge` makes the socket non-blocking
for a timed connect, throws on anything but EINPROGRESS, and the socket is
closed. The EAGAIN is not the kernel's answer - Linux answers a non-blocking
connect it goes on with by EINPROGRESS (connect(2)) - and which layer on the
way up to Java puts it there was not traced. On the Android 12 AVD
(2026-12-02), a probe of 150 recorder starts saw
4, each within a second of a start: three reached the recorder and closed
before their first byte, one found nothing listening. In the emulator checks'
runs such closes sat in the slot of a push the app never knew it had lost -
once the Off, which left the recorder recording with JemRec off until the next
push. The run after the fix saw one more on the Android 15 AVD, a check for
adbd seconds after adbd's restart, found on the next try; the runs before
could not say, as every such failure was dropped unsaid. Three tries; every other
failure (a refused port, a time limit) is the caller's, as before. libadb's own
connect to adbd is a blocking one, which does not take that path; its retry
rule tries an EAGAIN again too.

## Inside the recorder

The recorder is the package `com.jemcik.jemrec.shell`, beside the part of
scrcpy it keeps (`shellserver/PATCHES.md` lists both). Until 0.31 most of it
was one file of 3,559 lines; each part has a class of its own now:

- **The start** (`Main`): the main looper prepared before anything else
  touches Android, the environment read, the threads started in their order.
- **A capture that fails** (`Restarting`, `RestartLoop`, `RestartPolicy`): a read of nothing
  is read again for a while, and a failed one - Android's `AudioRecord` says
  `ERROR_DEAD_OBJECT` "needs to be recreated" - makes the capture anew, up to
  three times within a minute, each time noted in the call's report; past
  that the recording is said to have stopped - the call's notification says
  so during the call, and the answering machine hangs up on a message it can
  no longer keep - and a capture is made once every 10 s for the rest of the
  call, the recording going on, a gap in it, once one reads (said too). Every
  recording ended at its first failed read before 1.2 (scrcpy's encoder, as it
  came), and until 1.2's reviews at the fourth within a minute, the rest of
  the call unrecorded for a failure that may pass. Within a minute, not a recording: three
  a recording, as 1.2 first had, never came back, and an hour's call whose
  audio server went down four times, far apart, would have ended at the
  fourth - an Erlang/OTP supervisor, the practice this follows, gives up only
  on more than its intensity of restarts within a period; here, as the call is
  not the recorder's to end and a capture costs little once in ten seconds,
  that slows the restarts down rather than ending them. The call's end
  interrupts the slow wait (the encoder interrupts its input thread before
  the capture is stopped), so a hang-up's save does not wait it out; the
  wait is cut into one-second slices besides. A stall in which no read
  fails - a read that only blocks: the audio server held down, AudioRecord
  came back by itself after 22.5 and 23.7 s (below) - is said as any stop
  since round 10 of 1.2's reviews: five seconds with nothing delivered is
  told stopped, and back once reads have flowed for five seconds, as the
  restart policy's own back (`StallWatch`), where the call's notice went on
  saying it recorded. A stall still not back at the recording's end - one
  read or two since, or the restart loop's own stop since - is a loss from
  the last read to the end, and the file is named as ended early; reads
  still flowing at the end are back, no loss (review rounds 12 and 13). Each restart waits
  first, longer each time - 250, 500 and 750 ms - for an audio server still
  coming back, and a new capture that will not start uses a restart without
  the failed one being read again: without either, the three would have gone
  in milliseconds. The failed capture is stopped before the new one is made,
  and the new one is given it to take up where the call stood: left running
  through the wait, a phone call's mode thread could swap captures under the
  one being made (all three read in review, 2026-11-18; not measured). Not
  every failure of the audio server reaches it: killed in the middle of a
  call on the Android 12 and 17 emulators (2026-11-18), the server came back
  and Android's own `AudioRecord` restored itself, no read failing, a gap of
  1.1 to 1.5 s in the recording and its sound after it as before (the release
  check `audio_server_restart`). A read that fails all the same is what this
  is for; none has been produced on an emulator - held down by init for 2 and
  then 5 s mid-call on the Android 12 emulator, and for 20 s on the 12 and 17
  (2026-11-18), the server came back and AudioRecord restored itself each
  time, gaps of 3.2, 5.7, 22.5 and 23.7 s and no read failing; and a phone
  call on the mixer (the 17 emulator, the stand-in call's "communication"
  mode), the server killed or held down 5 s, had the copy's sound back with
  the server, no read failing either. So its decisions are plain Java, held by the daemon's
  tests (`RestartLoopTest`, `RestartPolicyTest`, `CallPathTest`); how
  `PhoneCapture` and `Voip` put them to use is read in review, not produced.
  A messenger call's capture, and a phone call's through the mixer, fail the
  same way when the other side's record does (`Voip.Capture.read`) - until
  1.2's reviews it went on as silence, unsaid; the microphone's failing lets
  the microphone go and opens it again once, said in the call's report, and
  the other side goes on - unlike the guard's giving it back, which is the
  call's for the rest of it. While a messenger capture is made anew, its
  audio policy is held: stopped first, with the messenger list emptied during
  the call, it would have let the policy go, and the call with it. A capture
  made anew takes up where the call stood, from the one read last
  ([`CallPath`](../shellserver/src/com/jemcik/jemrec/shell/CallPath.java),
  one value replaced whole): on the mixer or the call capture, as the
  call's mode had decided, with the checks for another app's call kept, and
  without the microphone where the guard had given it back to the call. A
  mixer that would not come - at the call's first look or later - is tried
  again each second, five times; refused at the first look, it was never
  asked for again, and the call lost its other side, which VOICE_CALL does
  not hear in such a call. Made as at the call's start, a capture made anew
  had put a call in "communication" mode straight on the mixer, past the
  check that keeps a Meet call over a held phone call out of its recording
  (read in review, 2026-11-18; not produced). A recording whose encoder ends
  before its call - the codec or the file failing, or a stop it never came
  back from (a capture that kept failing, tried slowly, or a stall) - is
  named so (`_early` and how much it missed,
  `Checks.earlyRecfile`), and said at once (the recorder's `RECORDING_STOPPED`
  wake), for the app to say it [stopped early](#after-the-call-and-when-something-is-wrong)
  of any call, a messenger's or one recorded with call tracking off too.
  Produced end to end on the Android 17 emulator (2026-11-18): the phone's
  storage filled for 6 s mid-call, tracking off, the encoder's write failed,
  the file was named `_early16085`, and the app said so (the release check
  `early_end`).
- **The port** (`LoopbackServer`, `Handshake`): bound to `127.0.0.1`, each
  connection on a thread of its own, who connects checked, then the proof
  above. **The commands** (`Commands`, `Wire`): what each does, and its bytes.
- **The call** (`CallWatch`, `Calls`, `CallDecisions`, `RecordingSession`,
  `Wakes`): the phone's call state as the recorder hears it; the call's state
  and what is done as it starts and ends; the rules for when a call is
  recorded, asked about or left out; one call's recording; the wakes to the
  app, in order.
- **The answering machine** (`AnswerMachine`, `Answering`, `AnswerEffects`,
  `AnswerTest`), and **the background jobs**: the uninstall watch
  (`Custodian`), the off-Wi-Fi shield (`Shield`), the cable (`CableWatch`),
  a background kill (`KillWatch`), exact call tracking (`Tracking`),
  debugging off (`DebuggingOff`); and the app's notification listener
  allowed, as only the shell can (`Listener`).
- **What is reached by reflection** (`Platform`): the telephony, audio and
  telecom services rebound to the shell's context, the USB service, system
  properties - each a place one phone can differ from another.

**What is tested without a phone.** The decisions are plain Java, compiled by
`shellserver/tests` without Android: the call's rules (`CallDecisions`, as
tables of every combination), the call states, the answering machine, the
protocol's lines and frames (`Wire`), the handshake (`Handshake`), the hop
to the main looper (`Hop`), the messenger copy's policy (`PolicyUse`), and
the call's file closed again if its recording fails to start before the
encoder has it (`Closing`; until 1.0 its descriptor was left to the
garbage collector). The protocol is written twice, in the app and here: every reply line is in
`shellserver/tests/fixtures/protocol.txt`, which the app's parsers read and
`Wire` builds, and one handshake worked by hand,
`shellserver/tests/fixtures/handshake.txt`, holds both sides' proofs.

**One lock, for the call.** A call's start and end, a recording begun and
stopped, a message split off, the Record yes, a skip, the list of
recordings, a quit's and debugging off's look at whether a call is up: one
lock (`Calls.LOCK`). The refusals' log, which held it too, across a read of
`/proc/net/tcp`, has its own since 0.31.

**What Android's tools say is a value only after an exit 0.** The recorder
reads Android's state through Android's own tools, run as children:
`cmd settings get`, `cmd appops get`, `content query` (`Shell.read`,
`Reads`). While Android's framework restarts, `settings get global
adb_enabled` exits 20, with nothing on stdout and "cmd: Can't find service:
settings" on stderr (the Android 12 and 17 emulators, 2026-12-07,
`framework_restart_reads`; AOSP's `cmd.cpp` says so). Until 1.16.1 the
recorder read stdout and stderr together, whatever the exit, and took that
line for the setting: the off-Wi-Fi shield set out to turn USB debugging
back on (its line, on both emulators). Read from the code, not produced:
exact call tracking's permission was written again, a write that failed
too with the service gone, and Keep JemRec paired's put-back took such an
error for a timeout someone else had set: it forgot its own record and
left Android's pairing timeout off. Now a read is its
stdout, and only after an exit 0 within 10 s (5 s for the missed-call
mark's look at the call log); anything else is unknown, never a value, and
each reader takes it as no answer:

- the shield writes nothing, and looks again ten seconds later;
- a write's read-back is read once more half a second on, and one still
  unread is logged as unread, not as refused;
- Wireless debugging is not switched off while USB debugging is unread
  (`WirelessOff`);
- exact call tracking's permission is allowed again only where a read says
  it was taken back;
- notification access and display over other apps answer the app "not
  allowed" and "not taken";
- the pairing timeout's put-back keeps its record for its next try.

A failed read is logged once while it keeps failing the same way ("read:
... - exit 20: ..."), and the first read to answer after it says so ("read:
Android's tools answer again"). The missed-call mark, whose call log could
not be read at its last look, says so in the call's report ("could not be
read when the 15 s were up"). `content query` exits 0 with the framework
gone too, nothing on stdout and "Error while accessing provider:call_log"
on stderr (the Android 12 emulator, 2026-12-07), so its reader takes only a
row or "No result found." on stdout for an answer. `dumpsys` exits 0 with a service gone and says
so in its output, which none of its readers takes for an answer
(`ChecksTest`). Writes (`settings put`, `appops set`) are run, not read:
what they print is logged.

**Every tool a child, capped, run directly.** Each tool the recorder runs -
a read, a write, a wake, a dump - is a child run for at most its cap, both
its pipes read while it runs (`Child`): a child that prints past a pipe's
64 KiB waits to be read, and read only after its end it was ended by the
cap instead. On Android, ending a child is SIGTERM to the child alone, so a
tool is run directly, never through a script: `settings`, `am` and `pm` are
scripts that run `cmd` without exec (AOSP frameworks/base `cmds`), and a
capped end of one left `cmd` running. So the recorder runs `cmd settings`,
`cmd activity` and `cmd package` itself.

**The main looper is waited for one second.** The answering machine lives on
the recorder's main looper, where telephony delivers its events; a command
from the app - the go-ahead for a ringing call, Talk to them, Hang up, the
settings, a test call's arming - is handed to it and waited for. The app
waits a second and a half for the first three; the recorder waited two
seconds, and what it gave up on still ran when the looper came to it, after
the app had said it was not taken. Since 0.31 it waits one second, and what
has not started by then never runs (`Hop`) - with what it guards: the
settings are taken with the machine's own, a test call's "already one under
way" is asked with its arming. Settings that come before the machine is
made, as the recorder starts, are kept for it; a machine made meanwhile is
configured again from what is kept when its looper comes to that, which is
not waited for, so it ends with the last settings kept. The custodian's
hang-up of a message after an uninstall, which no app waits on, is still
left to run when the looper comes to it.

**Every change to the recorder replaces it.** The app compares the recorder's
build - the first eight hex digits of its jar's SHA-256 - with the jar it
carries, and replaces a recorder that differs at its next revive with an ADB
session: a quit, waited out during a call. An app talks to an older recorder
until then, for days off Wi-Fi, so a reply changes only on both sides at once,
and an addition goes where an older one reads past it (the ring's time after a
go-ahead since 0.17, a test call's id since 0.31).

## Staying alive without Wi-Fi

Losing Wi-Fi restarts `adbd`, and the restart kills everything `adbd` spawned —
including the recorder. The counter is one setting: with USB debugging enabled
(the setting, no cable involved) the framework keeps `adbd` alive through the
loss of the wireless transport. The daemon minds that switch itself, every ten
seconds, because this phone turns it off on its own.

Proven on the device: no cable, Wi-Fi off, a real call recorded while `adbd` and
the daemon kept their process IDs across the outage.

**Why it turns off on its own** was found on 2026-10-26, on the Honor (Android
17) with no cable: the phone's own Settings app writes USB debugging off each
time the Developer options screen is shown — 21 to 60 ms after it opens, again
on coming back to it from Wireless debugging, and again on unlocking the phone
onto it. Four times out of four. On this phone that stops `adbd` at once,
Wireless debugging on or not, and the recorder with it, so the daemon's own
ten-second check never gets to answer. So the app asks Android to wake it when
the setting changes (`UsbDebuggingWatch`), and then turns the switch back on and
starts the recorder itself - not by kicking the keep-alive, which a keep-alive
still waiting out a failed attempt's backoff ignores (found on the Android 17
emulator). With a cable in, that took about six seconds.
Without one, Honor holds every background app's scheduled work while the phone
is in use and lets it run for the app in front: the recorder came back when
JemRec was opened, or — with the phone locked straight after — 37 seconds after
the switch went off. Off Wi-Fi nothing can bring it back until there is Wi-Fi -
unless *Start without Wi-Fi* has opened its port (next section) - so on such a
phone Developer options is best left alone away from it.

**Any joined Wi-Fi counts, internet or not.** A Wi-Fi without internet - a
car's, a hotel's before its login page, another phone's hotspot with no data -
stays joined while Android sends everything else over mobile data, and
Wireless debugging, which asks only whether Wi-Fi is joined, works on it. The
app asked whether Android's *default* network was Wi-Fi, and so took such a
Wi-Fi for none: on the Android 12 emulator, 2026-10-28, with the Wi-Fi's
internet blocked, it stayed joined while mobile data became the default, and
the revive stopped at "not on Wi-Fi". It now asks whether any joined network
is Wi-Fi (`NetworkRevive.onWifi`); the same emulator, with port 5555 blocked
for the app so that only Wireless debugging over that Wi-Fi could do it, had
the recorder back.

When the daemon does die — a reboot kills it outright, unplugging the phone
from a computer can (see the next section), and the system reclaims it
eventually — it has to be started again, and starting it is the one operation
that needs ADB and therefore Wi-Fi, or the port of [Starting without
Wi-Fi](#starting-without-wi-fi). A scheduled job and a system-held Wi-Fi
watcher do it without you: the app is woken when a network appears, rebuilds the
recorder in a few seconds, and stands the ADB session back down.

Both of those have to survive a reboot, and both are armed by the boot
broadcast — so on a phone whose ROM declines to start the app at boot, neither
exists and the repair never begins. That is the case in [After a restart](#after-a-restart), and it is why the
manual says to open the app once after a restart rather than trusting the
machinery. **Between the restart and that moment nothing is recorded**, which is
why the header says so plainly rather than looking healthy - and after two
minutes of it, a notification does too.

## Starting without Wi-Fi

**Starting the recorder takes an adb connection, and the only one a phone
offers an app on its own is Wireless debugging - which Android allows only on a
Wi-Fi network the phone has joined.** `AdbDebuggingManager` switches it off
with "Not connected to any wireless network. Not enabling adbwifi." whenever
the phone has no Wi-Fi client connection, and the phone's own hotspot is not
one (read in AOSP's source, and measured on the Honor, 2026-09-09). So after a
reboot, or after *Turn all debugging off*, nothing could start the recorder
until there was Wi-Fi - and someone travelling often has none (issue #37).

`adbd` has a second door, the one `adb tcpip` opens: its `tcpip:N` service
sets `service.adb.tcp.port` to N and restarts `adbd`, and from then on every
start of `adbd` listens on port N - on every interface, loopback included,
Wi-Fi or not - until a reboot clears the property; `usb:` sets it to 0
(AOSP's `daemon/restart_service.cpp` and `daemon/main.cpp`, main, read
2026-11-27). Only `init`, `adbd` and `system_server` may set it (AOSP's
sepolicy), so the shell cannot, but any adb client can ask `adbd` to.
Settings → *Start without Wi-Fi* (`StartWithoutWifi`), off until switched on,
has JemRec ask, once each boot, over Wireless debugging; after that the
recorder can be started over `127.0.0.1:N` with no network at all. Apps may
read the property (`get_prop(appdomain, adbd_config_prop)`), which is how
JemRec knows the port will be there while `adbd` is stopped and nothing can
answer on it.

**Which number.** Since 1.11 N is JemRec's own: picked at random once, at the
first open, between 61000 and 65535, and kept until the app's data is cleared
(Start fresh keeps it). That is in IANA's dynamic range, where no service is
assigned (RFC 6335, section 6): a number among the registered ports could be
one a phone already runs - Syncthing listens on 22000 - and then JemRec's port
could never open (review round 3 of 1.11). It is also above the phones'
ephemeral range (`ip_local_port_range` 32768-60999 on the Honor and the
Android 16 emulator, 2026-11-27), so no outgoing connection can be holding the
number, and above the Honor's 71 reserved ports (5060, 7275, and 69 between
40002 and 50061); and, where one of twenty tries is free, it is not one
something answers on as it is picked. Before 1.11 it was 5555 - the number a computer's `adb tcpip` and
Tasker's ADB Wifi open too - so the number said nothing of whose port it was,
and JemRec kept a note per boot instead. 1.10's review found that note wrong
two ways: written only after the property read back, it was lost with an app
killed in between, leaving JemRec's own port open until a restart; and never
forgotten, it took a computer's `adb usb` then `adb tcpip 5555` in the same
boot for JemRec's, and closed it. Now the number says it
(`StartWithoutWifi.isOurs`): the property naming JemRec's number is JemRec's,
whatever the notes say; any other is someone else's, left as it is - a 5555
that 1.10 opened this boot excepted, still JemRec's to close until the
restart clears it. With the switch on, a port someone else set is used, not
moved: `adbd` listens on one TCP port at a time, so opening JemRec's would close
theirs (before 1.11 the switch's revive asked for 5555 and moved such a port -
read from the code, not measured). A note is still written, before the ask, for a property that cannot
be read, and dropped again with an ask the property never answered: the
property reads empty after every restart until the first open, and a note left
behind counted as an open port there (review round 1 of 1.11). Since 1.14
an empty property and one that does not answer are told apart
(`StartWithoutWifi.PortReading`). Until then both were one "cannot be told",
in case a build denied apps the read, which prints the same empty line - no
phone was seen so, and AOSP's sepolicy lets apps read both properties
(`adbd_config_prop` in `app.te`, `default_prop` in `coredomain.te`). The
merge cost two faults (1.11's review, rounds 1 and 2): a getprop that timed
out read as no port set, and the switch opened JemRec's number over a port
someone else had set; and an empty property after the app was killed
mid-ask let the ask's note stand for an open port for the rest of the boot.
Now a value read decides whose port it is: a property that does not answer
in getprop's 2 s leaves the port as it is, neither opened nor closed, and
only there do this boot's notes stand in for it; a note a value read denies -
no port set, closed, or someone else's - is forgotten by the next revive,
under its lock. After an open, a property that does not answer, or is still
empty, leaves a connection taken on JemRec's own number to say it opened: CallVault takes the property as a positive signal only, having read
it still unset 2 s after an arm that had landed, on a booting OnePlus 12
(`LoopbackArmWait`, 1561721). The
property is read as `adbd` reads it: `service.adb.tcp.port`, and where that
is empty `persist.adb.tcp.port` (AOSP `daemon/main.cpp`; Shizuku and its
forks read the two in that order), a number at the value's start, as
`sscanf("%d")` takes it. Once a number
is picked, a revive with the switch off reads the property to see whether
JemRec's port is set, where before only a boot with JemRec's note did. Others pick a
number of their own the same way: CallVault at random in 47000-59999 per
install, inside the ephemeral range (`AppPreferences.getLoopbackAdbPort`,
2026-11-15), Stellar in 1000-9999, among registered ports, with a list of known
ones left out
(`StellarSettings`, 2026-10-18); thedjchi's Shizuku uses 5555 by default and,
its TCP mode switched off, closes the port whoever opened it
(`AdbStarter.stopTcp`, 2026-07-14). Measured
2026-11-27, `adb tcpip 23456` from a computer: on the Honor, the S20 (One UI
5.1, Android 13) and the OnePlus (LineageOS 23.2, Android 16) the property
read 23456, `adbd` listened on 23456 alone and took a key there (on the Honor
JemRec's own, connected at once, as on 5555), and `adb usb` gave back 0. On the Android 16
emulator the computer's own adb then loses the emulator, whose transport is
its 5555; the emulator checks reach it again through the emulator console's
port forward (`follow_port`). Its limits: a number something else holds
leaves `adbd` unable to listen on it, so the start with no Wi-Fi fails as it
would with 5555 held (on Wi-Fi it starts over Wireless debugging once the
connects on the port have failed - three, a second apart, each up to 10
seconds; not seen, and the range makes it rare); a computer's `adb tcpip` on JemRec's own number would be
taken for JemRec's; JemRec's port open while its data is cleared or it is
reinstalled reads as someone else's after, and stays open until a restart, as
1.10's 5555 did; and a `getprop` that does not answer within its 2 seconds,
twice in one revive with the switch on, reads as no port set, so JemRec opens
its own over someone else's - as 1.10 did with 5555.

Measured on the Honor (MagicOS 11, Android 17), 2026-10-28, off the cable,
on 5555 (the port before 1.11):

- With the port open and Wi-Fi off, *Turn all debugging off* from the tile
  stopped `adbd` and the recorder; On from the tile, 38 seconds later,
  switched USB debugging back on, `adbd` came back on 5555 with the property
  kept, took JemRec's paired key there without asking, and the recorder was
  up 6.1 seconds after the tap. A call half a minute later, Wi-Fi still off,
  was recorded both sides (16.5 s, -26 dB each).
- Unplugged from a computer with Wi-Fi off, the recorder died with `adbd`
  5 seconds later; the revive switched Wireless debugging off and on, which
  had Android start `adbd` with no Wi-Fi, connected on 5555, and the recorder
  was back 16.6 seconds after the cable came out.
- The switch, on Wi-Fi: on, `adbd` answered "restarting in TCP mode port:
  5555", listened 1.1 seconds later, and the recorder was back within 5
  seconds; off, `usb:` restarted `adbd` before its own answer could arrive
  ("Stream closed."), and the property was cleared all the same.
- The first command after any reconnect failed "Stream closed": the app kept
  its shell from the connection before, a stream of the dead one. A new
  connection now drops it (`AdbTransport.forgetShell`).

**When the port is opened and closed.** Changing it restarts `adbd`, and the
recorder with it, so it is changed only where the recorder can be started
again at once: on Wi-Fi, never in a call, and only while the switch still asks
for it, both asked again once the revive has connected, up to half a minute
on - and not while *When JemRec is off* has debugging switched off, which a
revive would have to switch Wireless debugging on for; the change waits for
On. After a reboot the first start opens it before starting the recorder, so
nothing restarts twice. Every flip of the switch has a revive of its own, and
what is due is asked there, under the recorder's lock: asked before it, a flip
that came while a revive was changing the port found nothing to change, and on
the Honor, 2026-11-05, on and straight off left 5555 open under a switch that
says off for nine minutes, until the next keep-alive closed it. A close still due
after that revive is tried once more ten seconds on: `adbd`'s restart takes
Wireless debugging's advertisement with it, for over 9 seconds on the same phone,
and a revive that can connect only over the port does not close it. Switched on
while the recorder runs, the next revive - the switch's own, at once on Wi-Fi -
opens it and restarts the recorder; switched off, the next revive on Wi-Fi
closes it (`usb:`), but only JemRec's own number: one a computer or another
app opened is theirs - and never over the port itself: on a Wi-Fi Android has
not allowed Wireless debugging on, a revive's connection falls back on the
port, and closing it would leave nothing to start the recorder over until
another Wi-Fi. On such a Wi-Fi, switching Wireless debugging on
for a change has Android ask "Allow wireless debugging on this network?", as
it does for any revive there. Android 17 leaves the switch on after Cancel and
does not ask again; Android 12 keeps it off while it asks and after Cancel, so
each keep-alive asked again while a change waited. Measured on the Android 12
emulator, 2026-10-28: refused, the switch read 0 with the question up; allowed,
it read 1 - for 25 seconds after *Turn all debugging off* and back on, and
after a revive's own switch-on. So a switch-on that reads off again is taken
for a refusal of that Wi-Fi connection (`NetworkRevive.noteWirelessRefused`,
keyed to the boot and the network): a revive for the port alone waits 20
seconds for Allow, and no revive switches it on again on that connection - as
on Android 17, which leaves the switch on and never asks twice - until it is
found on after all, an Allow tapped later on the question that stayed up,
which ends the refusal. Asking again
is left to "Allow this Wi-Fi", in the header and the alert, and to Start
without Wi-Fi's switch flipped by hand, whose user is there to answer.
After a refusal, mDNS can still hand out the port of a connection made before
it, and a connect there is turned away at once: nothing listens. Measured on
the Android 16 emulator, 2026-11-03: three revives in a row were given the
port of a connection 45 seconds earlier, each turned away within 2 ms, and as
two refusals in a row mean a lost pairing, the header said Pair again - whose
tap forgets a pairing that works. A refusal with the switch read off is now
taken for nothing advertised (`RecorderHealth.meant`), and the header asks to
allow the Wi-Fi. Since 1.9 such a port is checked by `adbd`'s own answer
first and never counted as a refusal ([Finding Wireless debugging's
port](#finding-wireless-debuggings-port)).
Measured on the Android 12 emulator, 2026-10-28, with port 5555 blocked for
the app so that nothing but Wireless debugging could start the recorder:
before, with JemRec open, each revive asked again over it (and, by the code,
the cause could not be "not allowed", which wanted the switch on, so the
header offered no Allow this Wi-Fi); now the revive left the
switch alone, the header said "Tap to allow this Wi-Fi", the tap put the
question up, and Allow had the recorder back 6 seconds later. The alert,
posted by the keep-alive's own retry 237 seconds after the recorder went
down, said "Android has not allowed Wireless debugging on this Wi-Fi" with
its "Allow this Wi-Fi" button; tapped in the notification shade, it put the
question up, Allow had the recorder back 6 seconds later, and the alert went
with it. And the switch
flipped by hand after a refusal noted in the background asked at once, and
Allow had the port open 14 seconds after the flip. An ask after which the property
does not say JemRec's number is not repeated until the next boot, and the switch says so -
as for a close after which it still does, which leaves the port JemRec's to
show, open until a restart (an ask lost on a connection that had just died);
a slow `adbd` is not taken for that, and where the property does not answer,
or is still empty, a connection taken on JemRec's own number is. The reconnect after a change switches
Wireless debugging back on where `adbd`'s restart left it off: on the Honor,
2026-10-28, it read 0 after one open of the port and 1 after another. Start
fresh closes it, over the port itself, under the recorder's lock, read back
as a revive's close is. Off Wi-Fi with the port open, every revive - the
keep-alive, a cable from a computer, On after *Turn all debugging off* -
connects on it rather than standing down - on the port the property names,
JemRec's or anyone's. Every connect of JemRec's, setup's included, dials only a
port `adbd`'s own properties name (`PortChange.classicPorts`): the one they
name - `service.adb.tcp.port`, or `persist.adb.tcp.port` where that is empty
(set by some ROMs and rooted phones, which the fallback on 5555 before 1.11
reached when it was 5555) - JemRec's or anyone's, and no other, as `adbd`
then listens nowhere else (AOSP `daemon/main.cpp`); with none named, or "0",
5555 only on an emulator, where `adbd` listens there by default, having no
USB; and where they do not answer, the one JemRec asked for this boot, and
5555 where 1.10 opened it this boot or on an emulator. CallVault keeps the
same rule (`LoopbackPorts`).

**Every session shows it is the shell.** Since 1.11 a new adb session - the
revive's, setup's, the pairing's, Start fresh's, over the classic port or
Wireless debugging - is used only once it has read back, with `cat`, a fresh
random value JemRec has just written to its own external files folder: a
folder this phone's shell can read (Android 11 and up), the same one the
recorder's jar is handed over through (`ShellProof`,
`AdbTransport.prove`). Until then the session counts as not connected for
every caller, and nothing queued behind the proof runs on it. One that gives
back anything else, or nothing within 10 s, is closed before anything else
can use it: a connect that failed, never a key turned away, so no lost pairing
is read into it. The proof opens the session's shell - about 400 ms of
settling, 0.42 s for the whole proof as a rule and 0.48 s at most, over 297
proofs in the release checks on the Android 12, 13, 16 and 17 emulators
(2026-11-28), its time on its log line - which the recorder's start then goes
on to use.
With no external files folder there is no proof, and no start either; nor
where the phone's storage is too full for the value's file to be written,
which also holds back the switch's close of the port and Start fresh's until
there is room, or until a restart closes the port. An emulator check uses the
debug build's stand-in (`diag standin`) to fail it on purpose: answering
wrong, and answering nothing.

**What it costs.** The port is open on every network the phone joins - home,
a hotel's Wi-Fi, mobile data - whenever `adbd` runs, which is whenever USB
debugging is on: while JemRec is on, and while it is off unless *Turn all
debugging off* goes with it. *Hide Developer options*, the first choice for a
bank, leaves USB debugging on, so the port stays open while JemRec is off; the
*When JemRec is off* screen says so while the switch is on. `adbd` can be kept
to loopback only through `service.adb.listen_addrs`, which only
`system_server` may set. A computer that reaches the port - or any app on the
phone, at `127.0.0.1` - still needs its key accepted on the phone, but it can
put the question on screen; Wireless debugging, which takes pairing, never asked
about unknown keys. And `adbd` announces the port on every network the phone
joins, over mDNS, as `_adb._tcp` named after the phone's serial number
(`daemon/mdns.cpp`): measured on the Honor, 2026-10-28, a Mac on its network saw
`adb-<serial>` offered on 5555 (the port then) while it was open, and no more
once it was closed. A number of JemRec's own is not adb's default, 5555
(AOSP's `DEFAULT_ADB_LOCAL_TRANSPORT_PORT`), the first a search for open
debugging ports would try - inferred, not measured - but the announcement names
it all the same. Wireless debugging announces that name too, but only on a Wi-Fi it is
allowed on; the port's announcement goes out on a hotel's as well, which makes
the phone easy to find there. With all
debugging off, `adbd` is stopped and nothing listens. Uninstalling leaves the property
until the next reboot, with USB debugging off, so nothing listens then either
unless debugging is switched on again by hand. That is why it is a switch of
its own, off by default, and why its summary says the port is open whichever
way it is set.

**A port JemRec did not open.** A computer's `adb tcpip 5555`, or Tasker's ADB
Wifi (its guide sets it up that way, on 5555 or a number of its own), sets the
same property. JemRec leaves that port alone, with the switch off or on, since
it is not JemRec's to close or move. But
the port is just as open to every network, and JemRec uses it: off Wi-Fi a
revive connects on it, turning off with *Turn all debugging off* asks
nothing, and On comes back anywhere. Since 1.10 the switch's line says so
(since 1.14 "Port 5555 is not JemRec's: open to any network until a restart",
or with debugging off "...not JemRec's. Debugging opens it until a restart"),
as *When JemRec is off*, the header and the question already did, since all
of them go by the property.
Before 1.10 it gave the plain off text, as if the port were shut. Found
while answering discussion #144, and measured on the Honor, 2026-11-26: after
`adb tcpip 5555`, *When JemRec is off* said "Back on: anywhere" while
Settings said "Opens debugging port 5555".
Since 1.11 every line names the port by its number, JemRec's own or anyone's.
One test runs every combination of switch, port, whose, debugging off and a
failed open or close through the functions behind all five places, each
Settings line sorted by what it says of the port, for JemRec's number, a
computer's 5555 and Tasker's own, and each place naming the same one
(`SettingsSummaryTest.everyPlaceThatSaysThePortAgrees`). Others close only their own port too:
CallVault leaves "armed by another app" ports, and the Shizuku fork that
closes any port it finds open has an open request not to kill a user's
`adb tcpip` (thedjchi/Shizuku#237, 2026-07-07). AOSP's Settings app shows
nothing for this port.

**What it does not do.** After a reboot the first start still needs Wi-Fi: the
property is gone, and the one property that would outlive a reboot,
`persist.adb.tcp.port`, takes root (Shizuku-Next's own code says a stock
Samsung refuses it). There is a way around that on some phones, a race: with
the phone's own hotspot up, writing Wireless debugging on every 20 ms or so
until one write lands before the framework takes it back (found by Shizuku
users in March 2026, confirmed on Galaxy S22 Ultra, S23, S23+ and M34). It
depends on a bug, and it fails on the Honor: 1682 offs and ons in 120 seconds,
hotspot up, and `adbd` never opened its port once - the framework checked for
Wi-Fi before telling `adbd` to start, every time (2026-10-27). It is not built.

## Unplugged from a computer

**On some phones, pulling the cable out of a computer stops the recorder, and
JemRec starts it again by itself.** Measured on the Honor (Android 17),
2026-10-24: three seconds after the cable came out - Android's debounce of a USB disconnect -
the phone took USB debugging off the cable's functions and `adbd` was stopped.
The recorder was started through `adbd`, so it is in `adbd`'s cgroup, and
Android kills the whole group: the recorder went at the same instant. Shell
cannot move a process out; every `cgroup.procs` belongs to the system. Then
nothing: `adbd` stayed stopped with both debugging switches still on, there was
nothing to connect to, and the app took that for a Wi-Fi Android had not
allowed. The day it was found, that cost 74 minutes of calls.

So the recorder watches the USB port, once a second, and spends its last three
seconds waking the app, which zygote started in a cgroup of its own and which
lives through it. The app watches for eight seconds. If the recorder goes, it
switches Wireless debugging off and on - the one thing that had Android start
`adbd` again - and starts the recorder. Measured on the same phone with the
screen on: recording again 12 and 16 seconds after the cable came out in the
two runs that were timed, nothing tapped, and back by itself in a third.
With Wireless debugging off between starts (1.5), about the same: recording
16 seconds after the recorder's wake, 2026-11-22. Off
Wi-Fi, the next revive on Wi-Fi does the same.

**With the screen off it needs JemRec allowed to run on its own** - the
setting [After a restart](#after-a-restart) is about. A cable usually comes out
with the screen off. On *Manage manually*, measured: recording again 13
seconds after the unplug, JemRec started from nothing by the wake and done two
seconds later. On *Manage automatically*, Honor's power manager freezes JemRec,
foreground service or not, and takes its wake lock away; its own log says so.
Measured 2026-10-25: unfrozen for the recorder's wake at 00:10:09.72,
`freeze pid=... reason=PG` with the wake lock released half a second later,
three seconds' thaw when JemRec's notification appeared, then frozen until the
phone was plugged in at 00:14:46 - and nothing an app may do outranks that.
The same happened in two earlier runs, once before the recorder was started
and once after. The watch keeps the phone awake while it works, a minute and a
half at most, because a foreground service keeps its process and not the CPU.

The setting decides the keep-alive too: on *Manage automatically* the
15-minute job waited on a condition of Honor's own, `HN_USER_EXPERIENCE`, that
was not met; switched to *Manage manually*, it was met at once.

A wall charger, plugged in or pulled out, stopped nothing, and the app's watch
ends before Android would show its notification. Plugging the Honor into a
computer stopped nothing either, the three times it was measured.

**Other phones do it differently, and the same watch covers them.** On a Galaxy
S20 (One UI 5.1, Android 13), 2026-11-04, it was the other way round. Pulling
the cable out stopped nothing. Plugging into a computer restarted `adbd`, all
three times, by its process's age, and took the recorder with it. The first
time's log shows why: about four seconds in, `android.process.media` had the
USB functions set again, and the USB configuration went to none and back. The
two times a recorder was running, the app's watch saw it go and had it back
15.5 and 19.7 seconds after the plug-in. On a OnePlus 13 (LineageOS 23.2,
Android 16), the same day, neither stopped it.

The recorder polls rather than listens: Android refuses a broadcast receiver to
a process it did not start ("registerReceiverWithFeature: no app for null", on
the Android 17 emulator), as it refuses it a settings observer. The shell may
read the USB port's status, a binder call of about 0.2 ms, and that changes
the moment the cable does.

## A USB mode changed with the cable in

**Since 1.6, a USB mode chosen with a computer's cable in no longer leaves the
recorder down.** On a phone whose `UsbDeviceManager` uses AOSP's legacy
handler - there is no USB gadget HAL - any change of the USB functions first
sets `sys.usb.config` to none (`UsbHandlerLegacy.trySetEnabledFunctions`:
"Kick the USB stack to close existing connections"), and init's rule for none
is `stop adbd` (`init.usb.rc`, read 2026-11-21). The recorder lives in
`adbd`'s cgroup and goes with it. Measured on a Galaxy S23 (One UI 9,
Android 17), 2026-11-21, on 1.4: file transfer chosen in Settings 22 s after
the plug-in, after the cable's watch had ended, and `adbd` stopped and started
again; the recorder died, and nothing noticed it in the 109 s before the
test's next step started it again. The same on the four emulators, 2026-11-22:
`svc usb setFunctions mtp`, the call Settings makes, killed the recorder every
time, and on 1.5 nothing brought it back within 40 s.

**Phones differ.** On the Honor (MagicOS 11, Android 17), 2026-11-22, changes
between file transfer, PTP and MTP kept `adbd`: only its USB link was cut and
opened again, and the recorder kept its process. Charging only did not: the
Honor's charging functions leave `adb` out ("Setting USB config to mtp"),
`adbd` stopped at once and stayed stopped, as at an unplug, and 1.5 left the
recorder down until its next heartbeat - 2 min 25 s that time, 15 minutes
or more where Android holds the job back. That Honor's `allow_charging_adb`
read 0. A phone with a USB gadget HAL takes another path in AOSP, which
starts `adbd` for USB and leaves a running one alone (`UsbHandlerHal`,
`AdbService.startAdbd`) - read, not measured.

**The recorder cannot see it coming.** Its poll reads the cable's port, which
a mode change leaves as it is, and where a change kills, the kill is its first
step. Android tells apps instead: `UsbManager.ACTION_USB_STATE`
(`android.hardware.usb.action.USB_STATE`, `@SystemApi`, a protected
broadcast), sent with `FLAG_RECEIVER_INCLUDE_BACKGROUND`, which lets it reach
the manifest receiver of an app that is not running (AOSP main and the 12, 13,
14 and 16 tags). Measured with JemRec's process killed: delivered on the four
emulators - also in the restricted standby bucket and with Battery set to
Restricted - the receiver running 86 to 143 ms after the kill; and on the
Honor, Android starting JemRec "for broadcast", 337 ms after the change -
with App launch on Manage manually, as *Survive a restart* asks (read that
evening; Manage automatically not measured); a phone that holds
JemRec back holds this too ([Stopped in the
background](#stopped-in-the-background)). Delivery rests on that flag, not on
Android's list of implicit broadcasts a manifest may still receive, which
does not name `USB_STATE` - as AOSP's own `MtpReceiver` receives it, from
its manifest. A
real gadget sends three to a change (configured, not configured, configured
again), the first 61 ms after the Honor's charging only; an emulator sends
one. None is sent whose extras match the last one sent
(`isUsbStateChanged`): on the Honor that was a change to the same functions,
which killed nothing either.

**What JemRec does with it** (`UsbStateReceiver`, `UsbStateWatch`): on a
phone set up, the receiver queues an expedited job, which asks, as the USB
debugging watch does, whether JemRec stands down, and then runs the cable's
own watch ([Unplugged from a computer](#unplugged-from-a-computer)) - three
seconds of looks, not the cable's eight, a revive if the recorder went,
three tries, then the keep-alive. The cable's note - which has the next revive switch Wireless
debugging off and on whatever it did on this Wi-Fi before - only where
`adbd` reads stopped when the recorder is found gone: the Honor's charging
only leaves it stopped, also with Wireless debugging on, as an unplug does.
Not otherwise: a running `adbd` needs no switching, one off between starts
is started by the revive's switch-on (the Honor, the heartbeat's, 2026-11-22),
and USB_STATE also comes as a boot completes (`finishBoot`), where no cable
stopped anything (review rounds 1 and 2). A job, not the cable's
foreground service: a broadcast is not among the exemptions that let an app
in the background start one (developer.android.com, "Restrictions on starting
a foreground service from the background"), so this shows no *Checking the
recorder*. Three broadcasts would have queued three watches; they are queued
by the keep-alive's own rule instead (`RecorderKeepAlive.queuePolicy`): one
waiting takes the next, one running gets one behind it. Three seconds, as
where a change kills the kill comes with the broadcast or before it - the
emulators' second, their old configuration set again, 1.1 s after the first -
and each run is an expedited job, whose time comes out of the expedited
quota JemRec's kicks share: five minutes a day in the restricted standby
bucket (developer.android.com, "Power management resource limits"). Two runs
to a change, six seconds where nothing died; out of quota, a run waits as a
regular job, and the heartbeat is still there. Measured with the
emulator check `usb_mode`, 2026-11-22, shrunk build: on the Android 16 and 17
emulators recording again 12 s after the change's adb came back, over Wireless
debugging; on 12 and 13 17 to 18 s, over port 5555. On the Honor, the same
day, debug build: charging only chosen in its USB chooser, and the run the
broadcast woke had the recorder back 15.8 s after it began, still on
charging only, at its first try (Wireless debugging switched off and on, as
for a cable); a real call was recorded after. Each change between data
modes cost two runs of 3.3 s that found the recorder up. On the Galaxy S23,
the same day, debug build: file transfer chosen in Settings minutes after
the plug-in, the recorder back 15.1 s after the run began (charging chosen:
15.3 s), `adbd` already running again, so Wireless debugging was only
switched on. An unplug from file transfer while locked killed it, as on
1.5; the cable's watch and the run looked at once, one revive had it back
in 17 s, the phone still locked, and the other found it answering. Locks
and unlocks with the cable in killed nothing: a lock left a connected
cable as it was (Samsung's USB restriction read off), a plug-in while
locked had the restriction on until the unlock, and the unlock changed no
function.

**Not over Wireless debugging on the Android 12 and 13 emulators.** There an
emulator's `adbd`, which always listens on 5555, starts `mdnsd` itself as it
starts ("Setup mdns on port= 5555"), netd's mDNS side then finds it running
when NsdService starts it ("Failed to start: Service already running"), and
every app's search fails after (`DNSServiceBrowse -65540`); the run's three
revives over Wireless debugging found nothing (the 13 emulator, 2026-11-22).
A phone's `adbd` announces itself as it starts only with a port to announce:
Start without Wi-Fi's port, which a revive then uses, or Wireless debugging
already on - and the S20 (Android 13), on 1.4 with Wireless debugging on, was
found again after its `adbd` restarted ([Unplugged from a
computer](#unplugged-from-a-computer)). Not measured: an Android 12 or 13
phone after an `adbd` restart with Wireless debugging off between starts.

**What keeps it from happening at all.** Shizuku's server is started the way
the recorder is and dies the same way; its author calls it intended, with no
solution (Shizuku #366, 2023), and the forks restart it with a foreground
service always on, listening for the server's binder to die (Shizuku-Next,
thedjchi's, Shizuku+; their code, read 2026-11-22) - JemRec keeps nothing
running between calls and uses Android's own broadcast instead. Shizuku's
guide gives the advice that applies here too: Developer options' *Default USB
configuration* left at *No data transfer*. Set to anything else, Android
switches to it at every unlock, and to charging at every lock with no cable
in, where the lock is a PIN, pattern or password (`MSG_UPDATE_SCREEN_LOCK`) -
on the emulators, which have no cable, both killed the recorder: [the next
section](#a-screen-lock-and-the-usb-default).
And Android Auto over a car's cable killed Shizuku at the car's start and at
its stop on a Galaxy S26 Ultra (thedjchi #173, 2026). Not measured here:
cars.

## A screen lock and the USB default

**With a PIN, pattern or password, and a data mode as Developer options'
*Default USB configuration*, every lock and every unlock can stop the
recorder. Since 1.7 JemRec says so, and sets it to *No data transfer* with one
tap.** [Issue #131](https://github.com/jemcik/JemRec/issues/131), a Redmi
Note 9S (MIUI 14, Android 12) on 1.2.1: calls while the phone was locked went
unrecorded; with no screen lock, or with MacroDroid opening JemRec at each
incoming call, they were recorded. Not measured on a Xiaomi; what follows
fits all three.

**Why.** AOSP's `UsbDeviceManager` takes the phone for unlocked "when the
keyguard is down or non-secure" (`onKeyguardStateChanged`): a swipe lock never
counts as locked. Locked with no cable in, it sets the USB functions to none -
charging; unlocked, it sets the default again, with no cable check
(`MSG_UPDATE_SCREEN_LOCK`; the Android 12 and 16 sources, read 2026-11-23).
Where the default is a data mode those are changes, and with the legacy
handler each one sets `sys.usb.config` to none first, which init answers with
`stop adbd` ([the section above](#a-usb-mode-changed-with-the-cable-in)): the
recorder goes with adbd. Android sends no `USB_STATE` for it - nothing at the
lock, and at the unlock only extras it has sent before (`isUsbStateChanged`) -
so 1.6's watch does not run: the recorder stays down until something else
starts it - JemRec opened, a call's end (8 s after one, on the Android 12
emulator), the keep-alive's next run - and the next lock or unlock ends it
again.

**Measured**, 2026-11-23, on 1.6 (`tmp/issue-131/FINDINGS.md`):

- The Android 12, 16 and 17 emulators, no cable, a PIN and *File transfer*,
  shrunk build: the recorder gone 5 s after the lock and still down 45 to
  60 s on; the unlock restarted adbd again, the recorder still down 40 s and
  more after it; no `USB_STATE` at either. A lock 5 s into a call saved
  5.64 s of a 15.80 s call, said to have stopped early. With a swipe lock,
  adbd kept its process through two locks and unlocks (Android 12); with *No
  data transfer* and the PIN, so did the recorder, a lock in the middle of a
  call too, the call saved whole.
- The Honor (MagicOS 11, Android 17), debug build, a PIN, no cable: at the
  lock its charging functions (`hisuite,mtp,mass_storage`, no adb), at the
  unlock `mtp` - adbd ended both times, from its own log. It does send
  `USB_STATE` for both, so 1.6 had the recorder back 16 s later each time,
  the first while still locked. After that unlock adb stayed off the cable
  once one was plugged in, until the USB mode was chosen again.

**What JemRec does** (`UsbDefault`). The recorder reads the default as the
shell (`IUsbManager.getScreenUnlockedFunctions`, under `MANAGE_USB`, which the
shell holds and an app cannot), at each of home's readings and each
keep-alive run; the app keeps the last answer for while the recorder is
down - which is when it matters, a lock having just ended it. With a data mode
there, a PIN, pattern or password (`KeyguardManager.isDeviceSecure`), and
JemRec on and set up, home shows a card, *Locking your phone stops the
recorder*, and a notification says it once - new words, another data mode or
the way by hand, said again in place and quietly while it is up, never posted
anew by a reading; *Not now* puts the card away until the setting or the lock
changes, and a reading that finds it no longer so takes the notification back.
*Set to No data transfer*, the card's button and the notification's, starts
the recorder first if it is down (where that fails, it says why, in the words
of Diagnostics' *Start recorder*); the recorder
answers, then writes none (`setScreenUnlockedFunctions(0)`) - never while a
call rings or is up, or a fetch is under way (any call Telecom holds -
ringing, dialled, held, an app's own - `TelecomManager.isInCall`: the
recorder's own busy rule, shared with a quit, leaves a ring out), and not
where it is none already, as setting none again
switches the current functions to charging and would cut a computer's file
transfer for nothing. The write itself can restart adbd - the Android 12
emulator's did - so the tap queues 1.6's USB-state watch, which brings the
recorder back. On the Honor, the cable in and *File transfer* chosen, setting
none ended nothing: the transfer, adbd and the recorder all kept. Read as a
data mode after a tap - the recorder unable to ask Android, Android refusing
the write after the recorder had answered, a phone that did not keep it, or
the user's choice since - the card adds the way by hand: Developer options,
*Default USB configuration*, *No data transfer*; a snackbar's words go in
seconds. As the recorder answers before it writes, the reading after a tap
waits until it reads none, for about a second (`UsbDefault.settle`, 1.19.2): one
in between took the mode before for one that did not stay.

The cost: with *No data transfer*, a phone plugged into a computer only
charges until *File transfer* is chosen in the USB notification.

**How others handle it.** CallVault 1.4.5 (2026-07-24) found the same on
OnePlus, Xiaomi and Samsung phones - locking the screen during a call
restarted the USB connection and the recorder with it - and sets *Charging
only* from the app: a setup step, a setting, and a prompt while a data mode is
set. Shizuku's thedjchi fork has its users set it by hand (its wiki, "Shizuku
keeps stopping randomly"). JemRec asks the USB service directly rather than
reading `dumpsys usb`, whose lines vary by phone (CallVault's notes), and says
nothing where the lock is not secure.

**The emulator check** `usb_default_lock` (2026-11-23, shrunk build): the
lock ends the recorder; home's card; its tap - the default none, the
recorder back 16, 16, 11 and 10 s later on Android 12, 13, 16 and 17; two
locks and unlocks keep it; a call while locked, and a lock 3 s into a call,
saved whole. On 16 the first run's call was dropped by the emulator's modem as
it was answered (`INCOMING_MISSED`, from Telephony's own log); on a cold
boot, it passed.

Not measured: a Xiaomi; a phone with a USB gadget HAL, where AOSP starts adbd
for USB and leaves a running one alone (`UsbHandlerHal`, read).

The Honor's sessions (debug build, 2026-11-24): the card and the
notification's button set the default and took the card and notification
away; with no cable the write stopped `adbd` and the recorder, which the watch
had back 16 s later. With *No data transfer* the recorder kept the same
process through a lock and a call while locked, and a lock during one, both
saved whole; through a restart the default stayed none, the recorder was back
by itself 14 s after the boot's first look, and a lock kept it. With *File
transfer* a lock 1.4 s into a 42 s call ended the recorder: 1.4 s and 26.6 s
saved, as two parts, the 14 s between lost - back 14 s after the lock, by the
USB-state watch. Asked while a call rang and while one was up, the button set
nothing and said why; with the recorder down it started it first, and off
Wi-Fi said what it needs and set nothing. JemRec's process ended, one
keep-alive run said it once, the next not again; switched off, card and
notification went.

Two things of this phone's own. With *No data transfer* as the default,
MagicOS still offered a computer File transfer
(`hisuite,mtp,mass_storage,adb`), so "a computer only charges" is AOSP's
behaviour, not this phone's. And with *File transfer* as the default, after a
lock, two plug-ins gave the computer the phone with no USB debugging on it
(on the Mac's USB, not in `adb devices`), until the default was none and the
cable plugged in again.

## After a restart

**A reboot kills the recorder, and building it again takes a few seconds of
Wi-Fi.** Whether that happens without you comes down to one phone setting.

**Allow JemRec to start automatically.** JemRec's Settings has a *Survive a
restart* row that opens the right screen on your phone; on an Honor
that is Settings → Battery → App launch → JemRec → *Manage manually*, with
*Auto-launch* on. Measured on that phone: the app started at boot, and the
recorder was back **ten seconds** after Wi-Fi came on, with the app never
opened.

**Without it, nothing happens by itself.** Same phone, auto-launch off: the
system declined to start the app for the boot broadcast — `don't meet
cpuload`, in its own log — so neither the scheduled job nor the Wi-Fi watcher
was ever armed, and seven minutes after Wi-Fi returned nothing had come back.
**Opening JemRec once** had it recording sixteen seconds later. That is the
fallback, and it always works.

**A restart can leave Wireless debugging switched on and not running.**
Measured on the Honor (MagicOS 11, Android 17), 2026-10-28, with no cable:
after the restart both switches read on and Android believed both on, but
adbd was not running - `AdbDebuggingManager` logged "adbd_auth domain socket
unavailable" once a second. Every revive found nothing advertised; the header
said *Tap to allow this Wi-Fi*, for a Wi-Fi allowed long before; and the
recorder stayed down until that tap switched Wireless debugging off and on.
adbd was up two seconds later, the recorder a minute after that, at the
keep-alive's next try. So a revive now reads whether adbd runs, from init's
own note of it (`init.svc.adbd`, `AdbdState`) - readable by apps, measured on
the Honor and the Android 12, 13, 16 and 17 emulators - and with adbd stopped
switches Wireless debugging off and on itself. The same phone rebooted with
that build: JemRec's first try, as the phone was unlocked, read adbd stopped,
switched it, and had the recorder up **eleven seconds** later, the app never
opened. Where the note cannot be read, a revive that finds nothing switches it
off and on once per Wi-Fi connection: that starts an adbd not running, and on
a Wi-Fi Android has not allowed it asks once (`cycleAfterNotFound`). *Tap to
allow this Wi-Fi* is now said only with adbd running, or after that once
(`RecorderHealth.notAllowed`), and the tap starts the recorder itself, waiting
for a start under way instead of cutting it off.

**Since 1.5 Wireless debugging is off before a restart**, unless the user had
it on, and switching it on is what starts `adbd`. Measured on the same phone,
2026-11-21, on the 1.4 debug build with the switch written off before the
restart and the cable out before the boot, nothing tapped: the run Wi-Fi
started at 19:39:28.5 read `adbd` stopped and the switch off, switched it on,
which alone started `adbd`, and had the recorder up at 19:39:38.9 - 10.4 s
after that run began, about 13 s after JemRec's first try, about 38 s after
the boot. The off and on above stays, for a Wireless
debugging the user had on.

**Android decides when the boot reaches JemRec.** Nothing of JemRec's runs
until Android hands it `BOOT_COMPLETED`, which it gives apps one after another,
and the queue hardly moves while the phone sleeps. Measured on a Galaxy S20
(One UI 5.1, Android 13), 2026-11-04, the phone locked again straight after the
first unlock: the broadcast was queued at 23:46:17, the phone slept from
23:46:59 to 23:50:40 but for a few wakes of a second or two, JemRec's turn came
at 23:51:03, and the recorder was up at 23:51:18, the app never opened. That is
five minutes after the unlock, about 70 seconds of them awake. How long it
takes with nobody waking the phone was not measured. Opening JemRec does not
wait for it.

**Android can cut the first start.** On a OnePlus 13 (LineageOS 23.2, Android
16), 2026-11-04, three seconds after JemRec connected at boot Android logged
`Detected wifi network change. Disabling adbwifi` and the session went, half way
through starting the recorder. The keep-alive's retry had it up 82 seconds
after the first try, the app never opened.

Wi-Fi is needed to *rebuild* the recorder, never to use it. Once it is up,
recording carries on with Wi-Fi off, on mobile data, anywhere.

## After Android's framework restarts

**Android can restart without the phone restarting.** When `system_server`
ends - a crash, its watchdog, a "soft reboot" - init starts zygote again, and
with it the audio server, the camera server, media, netd and wificond
(`onrestart restart`, AOSP system/core `rootdir/init.zygote64.rc`). Every
app's process ends with it, JemRec's too, and is started again as Android
comes back. The recorder is not: started by the shell, not by zygote, it
runs on. The app, back with the framework, finds it answering and keeps
it.

**Until 1.16.1 that recorder was deaf.** All it registered went with the
`system_server` that ended - the call watch with its TelephonyRegistry, the
audio mode listeners and the messenger watch with its AudioService - and
nothing registered them again. On the Android 12 and 17 emulators, with the
framework stopped and started under a running recorder, a call rang for 7 s
afterwards and the recorder logged nothing, while JemRec looked fine
throughout (2026-12-07).

**Now the recorder starts a fresh copy of itself** (`FrameworkRestart`,
`FrameworkWatch`). It links to the death of the `telephony.registry` binder,
which `system_server` hosts, and when that ends:

1. the recording in progress, if any, is closed, for the app to collect -
   nothing else of a call's end, as its wake, the answering machine's end
   and the missed-call mark each go through a service that went with the
   framework. It is named as at a call's end, by one rule for both, from
   the answering machine's call as it stands, read on the thread the
   machine keeps it on: a test call's as a test's, for the app to drop; a
   message's with where it starts; a call the user took over from when they
   took it; one that had stopped before it was closed as stopped early. A
   message still being taken is handed to the fresh recorder (below);
2. it waits for Android's services: every one a recorder's start uses that
   was there when this recorder started - a build with no `phone` service,
   a tablet without telephony, would otherwise wait out the cap - all there
   at once, looked at every second - as Shizuku's `waitSystemService` looks
   (RikkaApps/Shizuku) - for at most five minutes;
3. it starts a fresh recorder, `setsid app_process` as the app's launch
   does, with the settings as they are now in its environment (`Launch`),
   not as at its own launch: a mode, a quality or a messenger list sent
   since then is kept;
4. it ends, and the fresh recorder takes the port once it is free. A file
   the restarted app was fetching from it is cut short: the app tells that
   from a finished one by its length, keeps the recorder's copy, and
   fetches it again from the fresh one.

Meanwhile the recorder's main thread runs on through a throw that comes of
the framework's end. Android's managers throw once the framework they reach
has ended - AudioManager's `isMicrophoneMute` and `getMode` give a
`DeadSystemException` (`rethrowFromSystemServer`, AOSP android12-release) -
and the answering machine asks them from that thread, every 500 ms while it
greets or takes a message. Such a throw ended the recorder before it had
started its fresh copy (review round 2 of 1.16.1). Now a throw on the main
thread asks first whether the framework has ended - the steps begun, or the
watched binder not answering a ping - and if it has, the steps start, if they
had not, and `Looper.loop` is entered again; any other throw ends the
recorder, as before. Cockroach does the same for every throw on an app's main
thread (android-notes/Cockroach); Android's `Looper.loop` logs being entered
again and runs on. The log says which way the steps began: the death notice,
the binder gone as the watch began, or a throw and an unanswered ping.

Shell may run `app_process`, so this needs no ADB: off Wi-Fi too, where the
app's own start cannot reach adbd. Ending instead, for the app's revive to
start a recorder, would leave such a phone unrecorded until Wi-Fi came back.
Registering again in place, as Nightzuku's NightDog does for its few
observers (kerneldroid/Nightzuku, `docs/nightdog.md`), would mean resetting,
by reflection, each binder Android's managers cached against the process
that ended - TelephonyRegistryManager's `sRegistry` is set once and never
reset (AOSP frameworks/base) - and one missed is a deaf watch again, unseen.
A fresh process caches nothing yet. Android not back within the five
minutes, or the fresh recorder not started: the recorder ends all the same,
as deaf is worse than down, and the app's revive starts one once it can
reach adbd.

**A message cut by the restart is hung up.** AudioService keeps the mute
an app set in `system_server` (`mMicMuteFromApi`), and gives it back to an
audio server that restarted on its own (`onAudioServerDied` calls
`setMicrophoneMuteNoCallerCheck`, AOSP android12-release) - but a fresh
`system_server` starts with it off, and Telecom adopts the radio's call
unmuted (`CallAudioRouteStateMachine.getInitialAudioState`; `isMuted:
false` on the 12 emulator, 2026-12-07): the caller would hear the room. Nothing of the machine that answered is left,
and Android cannot say that the call up at the fresh recorder's start was a
message - Telecom keeps no way for the call it adopts, and a mute marker is
also left by a recorder killed mid-message, whose mute lives on in
AudioService. So the old recorder hands the message over in the fresh one's
environment (`JEMREC_MESSAGE_CUT`, which the app's launch never writes). The
fresh one mutes the microphone at its start, before Telecom has the call,
and settles the message by the call states it is told. Off-hook - the call
up as it began to watch - it mutes again and hangs the call up through
Telecom, asked again every half second while Telecom adopts the call: for
10 s, and until past 15 s from its start (`CallDecisions.hangUpTries`).

A call of your own is never hung up for it (1.17). `TelecomManager.endCall`
names no call: it ends the one in front, one connecting ahead of one that is
up, one dialing with the other on hold (`TelecomServiceImpl.endCallInternal`,
`CallAudioManager.updateForegroundCall`; AOSP
android12- and android16-release), and to the call states the two are both
off-hook. So before every ask the recorder reads Telecom's own list of calls
(`dumpsys telecom`, its `mCalls:`; `Checks.usersCall`), off the main thread.
A call there being placed - connecting, choosing a SIM, dialing or being
pulled over - or an app's call in front is yours: nothing is hung up, the
asks end, and your microphone comes back at once - also where the 15 s end
with your call still connecting, its off-hook not told yet: the list is read
then too. The message's own call is
never in those states: Telecom takes it up active on the 12 emulator (three
runs) and new on the 16 (two; `onSuccessfulUnknownCall` in their logs,
2026-12-09). Where the list cannot be read, nothing is asked that time, and
where it never can be, nothing at all: the microphone stays muted until the
call ends. The list and not the precise call state, CallVault's way (1561721,
`AnswerWait.kt`: dialing or alerting in `dumpsys telephony.registry`): a
call you place is in Telecom's list as connecting before the phone process
is told to dial - 0.7 s before on the Android 12 emulator, 5.8 s on the 16
(2026-12-10) - and the hang-up would end it there. ShizuCallRecorder (0205f73)
and BCR hang no calls up.
Left: a call placed between the read and the ask that follows it, and one
answered at the far end before the first read. Where the message's caller is
still on, their call is in front, and hears your microphone, until yours is
dialed and puts it on hold - the seconds above that yours reads connecting
(by the code, not measured) - and for good where yours comes to nothing:
theirs is yours to end then. And a call placed within about two seconds of
the hang-up, or once the asks have run out, is muted until it ends: by the
code, the two are one call to the call states.

Idle settles nothing: Android's telephony registry tells a new listener the
state it holds at once, where the phone's id is valid - idle until the
phone process, started afresh, has told it (`TelephonyRegistry.listen`,
AOSP android12-release) - so idle may be that and not the call's end, and
the mute is kept for the state after.
Never seen: the first state was off-hook in every run, 0.002 to 5.1 s
after the watch registered on the 12 and 17 AVDs (2026-12-07), 6.8 s on the
16 (2026-12-08). Ringing, or no off-hook or ring within 15 s,
it gives the mute back as at any start, kept while a call's audio is up
unless Telecom's list has a call of your own. A
ring is never hung up: Telecom's `endCall` ends its foreground call, and
with only a ringing call up that is a new caller's, rejected. An
emergency call up, at the start or at any state or ask, is never muted or
hung up: the mute is given back at once and the message settled, as
Telecom turns the mute off as an emergency call dials and mutes none while
one is up (`CallsManager.maybeTurnOffMute`, `CallAudioManager.mute`), and
refuses to end one (`TelecomServiceImpl.endCallInternal`); a mute set
straight on AudioManager, as the recorder's is, would get past that.
Telecom is asked through `isInEmergencyCall`, which needs
MODIFY_PHONE_STATE, a permission the shell holds. The
mute is given back at the call's end, from its marker, as its audio mode
leaves the call (below) - kept if the unmute throws, for the next look. A recorder whose call watch does not start
settles the message by the 15 s cap as at a start with no call up - not at
once, as a registration that throws may be the framework ending again,
and the message then goes on to the next recorder. Until the message is
settled - waiting, or its hang-up still asked, as read when the
framework's end is noticed, before the half minute of waiting in which
the main thread may settle it - Android's framework ending again hands it
on to the next recorder; and the hand-over is written every time, "0" too,
as a recorder's environment is the one it was started with and an
unwritten name would pass on to every recorder after. So the
machine does with any message it can no longer keep (a recording that
stops): what was said before the restart is saved, the message it was -
during the greeting too, named as a recording that stopped, never as a
caller who hung up during the greeting, unless telephony had said the
call over first. The message is handed over then too: an idle may be
false - the call outlives it by 6 s or more, as the answering machine's
own rule has it (`FALSE_IDLE_MS`) - and the fresh recorder is the one
that can mute that call. Its part is then named as a hang-up during the
greeting though the call went on, and with the call truly over the fresh
recorder holds the microphone muted for up to 15 s with no call up.

The old recorder's log is kept as the `.1` log by the fresh one's start; an app
launch of its own straight after - the app finding no recorder in the
second between the two - would rotate it out. `framework_restart_reads`
holds all of it on the emulators: the framework stopped for 25 s under a
recorded call, the call's part before saved, a fresh recorder at the quality
the app had sent after the launch, the next call recorded.
`framework_restart_message` stops it mid-message: the main thread runs on
through its throws, the message's part is saved as a message, and the call
is hung up by the fresh recorder, not by the check - or, where Telecom never
took the call (below), ended by the caller and seen ending on the SIMs.

**Measured** on the Android 12 and 17 emulators (shrunk build, 2026-12-07),
the framework stopped with `stop` - which asks init to stop zygote, then the
audio server, surfaceflinger and netd, and keeps them down until `start`
(AOSP system/core `toolbox/start.cpp`, android12-release) - and started 25 s
on:

- The end was seen 0.3 s after the audio server's death was on the 12
  (19:29:58.8 and 59.1), 0.5 s on the 17.
- The recording's close went with the audio server. On the 12 the capture
  waited for it - Android's `AudioSystem` waits for `media.audio_flinger`
  to be published again - and the recording stopped 1.0 s after that wait
  returned, 27 s after the end. On the 17 the capture tried to make its
  `AudioRecord` again and failed three times, 5.5 s apart (`createRecord_l
  ... status: -32`), and the recording stopped at the third, 16 s after the
  end, 10 s before the audio server was back (all three runs). Past the 10
  s the close is given, the recorder said so
  (`the recording did not close within 10 s; going on`) and went on to
  wait for the services. When `system_server` ends on its own, the audio
  server is restarted with zygote (`onrestart restart audioserver`, above),
  not kept down for as long as `stop` keeps it.
- Every service back 28 to 29 s after the end on both, about 3 s after `start`; the
  fresh recorder listening 0.2 s after that, at the 64 kbps the app had sent
  since the launch.
- The emulator's radio kept the call through it, and the fresh recorder
  joined it (`joined mid-call`; at once or 1.5 s after its start on the
  12, 4.5 s on the 17). Both parts were saved, as two recordings, not as one call's
  parts: Android itself no longer knows the call it was. The phone process
  is started afresh with the framework (a new pid on the 17), and the new
  one finds the call up. It knows the call is incoming (`incoming: true
  state: ACTIVE`), but hands it to Telecom as an unknown call
  (`PstnIncomingCallNotifier: addNewUnknownCall`; `onCreateUnknownConnection`
  with `is_unknown_call=true`), and Telecom keeps no way for it. Android's
  call log then holds one row for the call, outgoing, dated from the
  restart: 36 s after the ring on the 12, 37 s on the 17, the call's
  incoming start gone from it (run 20261207-214156). The part before the
  restart is saved as the incoming call it was; the joined part goes by
  what Android says of its call, as every joined part does
  (`SavePlan.decide`), and is saved as that outgoing call - when Telecom
  has the call within 3 s of the fresh recorder's start (`CallTracking`'s
  slack for a joined part's own call): 0.4 and 0.2 s on the 12, 1.1 s for
  the recorded call on the 17 (run 20261207-231738). Later than that, the
  joined part is cut where Telecom took the call up: the stretch before it
  goes to the call Telecom told of before the restart, whose end no one
  told, and is saved as that incoming call, the rest as the outgoing one.
  For the cut message's call on the 17 Telecom took 4.4 s, and its joined
  part was saved as 4.3 s incoming and 3.4 s outgoing. Nothing is lost
  either way. The app learns of Telecom's call through its own call
  service, started afresh too, and a call that ends before that service
  is bound is never in it: the fresh recorder hung a message's call up at
  once, Telecom disconnected it at 19:59:49.822 and gave the app's call
  service, connected at 50.233, no call (the 12, run 20261208-215814).
  The whole joined part then went to the call told before the restart,
  and was saved as the incoming call it was. Read from the code, not seen: a fresh recorder told idle
  first - the registry's own state before the phone process has told it -
  takes the off-hook after for a call starting then (`CallStates`: an
  off-hook first is joined; an idle first, or a ring first over a call
  already up, only with the audio in a call and a phone call in Telecom,
  which has not adopted it yet), and saves the part as an
  outgoing call of its own, not as a joined part. In every run the first state was the
  off-hook.
- With a message being taken (`framework_restart_message`, the same run),
  the end was noticed by the answering machine's throw and an unanswered
  ping on both, before the death notice came. The fresh recorder found the
  microphone unmuted, as the fresh framework has it, and muted it at its
  start; at the call's off-hook it hung the call up through Telecom - at
  once on the 12, where Telecom already had the call, and on the 17 4.6 s
  after the off-hook, 0.3 s after Telecom took the call up.
- On the 12, in two runs of three, Telecom told a second off-hook a second
  after the first, as it took the call up; the recorder logged `a call is
  already being recorded` and kept the one recording.
- Telecom may never take the call at all. The new phone process tells
  Telecom once of a call it finds up, and in one run of three on the 12
  (run 20261208-201739) it told it 59 ms before Telecom's listener for
  such calls registered (`Notify unknown` at 18:27:41.581,
  `PstnIncomingCallNotifier` registering at .640): the notice was lost,
  Telecom never held the call, and Android's call log has no row for it.
  The fresh recorder was told the call's off-hook once, as it registered,
  and nothing after: the registry tells a new listener on the default SIM
  the phone's own state, and after that only Telecom's (AOSP android12
  `TelephonyRegistry`: `notifyNow` per phone, then
  `notifyCallStateForAllSubs`). No idle came at the call's end, and the
  audio mode, which Telecom sets, stayed normal through it. Until 1.16.1
  the recording ran on, and a message's mute stayed until the next
  recorder's start. Now a call Telecom holds nothing for at its off-hook
  is watched on the SIMs' own state every 2 s while it is up
  (`CallStates.simLook`): `TelephonyManager.getCallStateForSubscription`
  for each visible active SIM, which reads the phone's own `Phone.getState()` -
  the IMS phone's first, so VoLTE and Wi-Fi Calling count
  (`PhoneInterfaceManager`, `GsmCdmaPhone`, android12 to main). Once a
  look has seen the call up, every SIM idle stands in for the idle that
  never comes, and is confirmed as any idle is: the end check 2 s on reads
  the SIMs again, and a SIM with a call keeps the call going. So the
  recording stops at the call's end and its part is saved, and the mute
  kept for the call Telecom could not hang up is given back then. An idle
  read before any look saw the call ends nothing: AOSP reads idle where
  it cannot reach the phone service (`TelephonyManager.getCallState(int)`:
  no `ITelephony`, or a `RemoteException`), as while the phone process
  starts again. The looks go on while Telecom
  holds another call: a call that rings over this one is a phone call
  Telecom holds, and its idle is not this call's end - an idle while a
  SIM still has a call goes on. The message's call itself cannot be hung
  up: Telecom's `endCall` finds no call, and nothing public ends a call
  Telecom does not hold. A recorder that joins a call Telecom holds reads
  the SIMs once and logs it (`callwatch: the SIMs' own call state`), so
  every run that joins one shows the read working. The fresh recorder may
  also be told nothing at all: the registry tells a new listener the
  phone's state only once the default SIM's subscription is back
  (`validatePhoneId` in `TelephonyRegistry.listen`), and in the kept runs
  the recorder registered before it - on the 12 at 16:07:19.395, the
  subscription back at .845 (run 20261208-173955); on the 16 it was told
  first by Telecom, 6.8 s on (run 20261208-201739); the race run above
  was told the off-hook by 50 ms. Had it lost that race too, a call
  Telecom also missed would never be heard of: a handed-over message's
  mute given back 15 s on with the caller still on, and the rest of the
  call not recorded. So from the watch's start, while no call is up, the
  SIMs are looked at every 2 s, six times - the last at 12 s, inside those
  15 s (`CallStates.startLook`). A SIM off-hook at two looks running, with
  Telecom holding no call at either (`isInCall` and `isInManagedCall`
  both false), is joined as a call Telecom has not taken and watched as
  above, the answering machine and a handed-over message told as at a told
  off-hook. Telecom holding no call is what tells it from a call placed
  once Android is back, which Telecom holds; a call ringing on the SIMs is
  never taken. "Not taken" may also be a call Telecom is still adopting:
  `isInCall` counts a call only once it is in an ongoing state, and an
  unknown call joins Telecom's list only once its connection is made, in
  the state it reports (AOSP `CallsManager`, `onSuccessfulUnknownCall`) -
  active 4.8 s after Telecom created it on the 16 (20:27:43.630 to 48.387,
  run 20261208-201739). Telecom's own off-hook then comes as a second one
  for the same call (`a call is already being recorded`), and a
  handed-over message's hang-up, asked until past 15 s from the watch's
  start - the latest a told off-hook could come at - hangs up what the told
  off-hook would have (`CallDecisions.hangUpTries`). A told off-hook early
  asks as long: it may come seconds before Telecom has the call (4.3 s on
  the 17). 10 s of asks otherwise, as before, so the slowest settle and the
  latest ask, 24.5 s from the start, stay as they were, but for the read of
  Telecom's list before each. The asks go on only
  while Telecom holds no call - the first one ends a call it holds - or its
  list is not read, and stop
  at a call the user places (above), which Android is ready for by then: the
  home screen was up 0.45 s after the fresh recorder started (the 12, run
  20261208-215814). How others fare: BCR and
  ShizuCallRecorder's in-call mode record through Telecom's `InCallService`,
  which never hears of such a call; CallVault watches the default SIM's
  `TelephonyCallback`, as this recorder did; ShizuCallRecorder's
  phone-state mode reads the `PHONE_STATE` broadcast, which carries only
  Telecom's state - each phone's own goes out as `SUBSCRIPTION_PHONE_STATE`
  (`TelephonyRegistry`, android12 to main) - so it would not see the end
  either. No issue in them or in Shizuku mentions a call surviving a framework
  restart (searched 2026-12-08). `framework_restart_message` takes both
  outcomes: where Telecom found no call to hang up, the caller hangs up, and
  the check asks for the end seen on the SIMs - or at Telecom's idle, where
  Telecom took the call only after the hang-up's tries - the mute given back
  and the fresh recorder's part saved, and says when the call was found on the
  SIMs at the start. Measured end to end on the shrunk build, in 13 cold boots
  of the 12 AVD with this check alone (2026-12-09): Telecom missed the call
  once (run 20261209-023248). The fresh recorder was told nothing, found the
  call at its second look, 4.0 s in, asked the hang-up until 15.1 s, kept the
  mute, read the SIMs idle 0.6 s after the caller hung up, confirmed the end
  2 s on, gave the mute back and saved its part. In three others it was told
  the off-hook while Telecom was still adopting the call, and an ask hung the
  call up 0.6 to 1.2 s after it; a fourth saved its parts as those three did,
  its logs not kept. In the other eight Telecom held the call from the fresh
  recorder's first state.

**JemRec may be started before the phone is unlocked again.** Android
unlocks the user afresh as its framework comes back - by itself, PIN or not:
the storage key has not left the kernel (`CE storage for users [0] is
already unlocked`, the 16 emulator, 2026-12-11) - and goes from
RUNNING_UNLOCKING to RUNNING_UNLOCKED, 62 to 1,079 ms apart in some 70
unlocks in the logs kept from runs on all six Android versions. It starts an
app that is not `directBootAware` from the first of the two on, its storage
open by then (`ComputerEngine.updateFlags`, `isUserUnlockingOrUnlocked`),
and three things start JemRec right there: the recorder's wake, Telecom's
bind for a call the radio kept, and SystemUI's of the Quick Settings tile.
WorkManager, since 2.12.0 (JemRec's since 0.25.3), works only from the
second: its first step in a process throws before that (`ForceStopRunnable`:
"WorkManager can't be accessed from direct boot"; 2.11.2 has no such look),
where nothing catches it. WorkManager started itself in every process of
JemRec's, so until 1.17.2 each of the three crashed it - measured on the 16
emulator with the moment held long (below), the tile twice in five seconds
and with Android's crash dialog - and the full run of 2026-12-11 met it by
chance, in `framework_restart_reads`.

Now JemRec starts WorkManager (`JemRecApp`; its own start is out of the
manifest, the way Android's guide has it, "Custom WorkManager
configuration"), and where the user is not unlocked yet gives it an executor
that keeps what it is given until `ACTION_USER_UNLOCKED` (`WorkAfterUnlock`,
`HeldTasks`). All WorkManager does of its own goes through that executor, in
order: so the first step still comes first, with it the jobs JobScheduler
lost with the framework, and what JemRec asked for meanwhile after it. At
any other start its configuration is the one it makes itself. Nothing is
caught: an exception handler that only logs (AMARadio 9df5953, its issue
177) or an executor that catches whatever is thrown (ShizukuPlus 48c1001,
issue 176) would hide a job database that is really broken too, and after
the handler WorkManager leaves the rest of that step undone, so the jobs
would stay gone until JemRec's next start (read in 2.12.0's sources). Nor
does the recorder wait for the unlock before it wakes JemRec: the tile and
Telecom would not. ShizuCallRecorder (0205f73) and BCR (8c80dc6) have no
WorkManager, and CallVault (a19f55b) has 2.10.0, from before the look.

`unlocking_start` holds the moment by pausing `storaged`, which Android's
unlock waits for. On the shrunk 1.17.1 the 16 emulator's JemRec crashed in
it; with this, on all six emulators (2026-12-11), it stays up, its jobs -
none left in JobScheduler meanwhile - back after the unlock. The check tells
them by their JobScheduler ids, which WorkManager keeps when it puts a work
back but not across a periodic work's run: after a run it cancels the work
in every scheduler and schedules it anew (2.12's Schedulers and
SystemJobScheduler), so the jobs due within the check are run before it -
the heartbeat, due while the unlock was held, ran at it on the 12 and 16
emulators and came back under a new id (2026-12-16). A call that ends in the
moment is saved there and then, but on the 13: no MediaStore volume yet
there ("Volume external_primary not found"), nor JemRec's own folder, so the
recorder keeps its copy and JemRec's first look after the unlock saves it.
Google's own Phone app crashed there on the 17 image, on the same words of
WorkManager's.

## Coming back without you

Six things bring a stopped recorder back with nobody touching the phone: a
heartbeat every 15 minutes (`RecorderKeepAlive`; since 1.2 it never asks to be
retried, as WorkManager runs periodic work that does by its backoff - 30 s
doubling up to five hours - not its period, and a day off Wi-Fi had put the
next heartbeat hours away), and five that cut it short -
a one-time run at a restart, another when Wi-Fi returns (`NetworkRevive`), the
watch on USB debugging (`UsbDebuggingWatch`, a one-time run itself), after
a cable is pulled the app's own revive (`CableWatch`), which falls back to a
one-time run, and since 1.6 that same watch run as a job when Android says
the USB state changed (`UsbStateWatch`, [A USB mode
changed](#a-usb-mode-changed-with-the-cable-in)). Opening JemRec starts it
too, on the app's own. Each of these
jobs asks for a network, and the one-time runs but the USB watch are
expedited - its content trigger keeps it a regular job ("Expedited jobs may
only set network, storage-not-low, and persistence constraints",
`JobInfo.Builder.setExpedited`), so in the restricted bucket it waits for
the day's session: the revive
reaches adbd and the recorder over 127.0.0.1, and Android takes the network,
the loopback with it, from an app idle in the rare standby bucket or below
on battery - giving it back to a job only if it asks for one ("bypass Doze,
app standby, and battery saver network restrictions (if the job has a
setRequiredNetwork(NetworkRequest))", `JobInfo.Builder.setExpedited`). In the
restricted bucket, JemRec idle on battery (2026-11-18): without it, on the
Android 17 emulator, a kick's run started and its revive timed out at every
step, 15 to 18 s each - so too with the emulator's charger in, though whether
Android took that for charging, which lifts the standby firewall (AOSP's
AppStandbyController), was not read; with it, on the Android 12 and 17
emulators, the recorder was back 4 s after the kick.
Any network, not validated internet: WorkManager's "connected" becomes
JobScheduler's "any network", which asks for validated internet (the Android
12 emulator's dump), and on a Wi-Fi without internet with no mobile data -
where Wireless debugging works, as above - no job would have run; with a
request of its own, on the Android 17 emulator (2026-11-18) with its Wi-Fi
not validated and mobile data off, the jobs had their network and a kick
had an ended recorder back in 4 s. With no network at all - no Wi-Fi joined
and mobile data off, as a traveller often has it, calls still coming - a
revive over Wireless debugging could not succeed anyway, and the runs wait
for one, the collecting of a stranded recording, the missed-call check,
auto-delete and the recorder-down alert a revive posts with them - all but a
kick made while JemRec is in front - an activity on the screen, or a
foreground service such as the call's (its end, its watch's end and revive,
said so outright as the service may stand down before the kick is read;
review round 13) - which asks for none when there is none: the loopback is
never taken from an app in front
("visible or in foreground state: Network: No restrictions"), and a kick that
waited kept every kick after it (review round 9). A kick waiting on a network
ask that no longer fits is replaced. Not with Start without Wi-Fi on: its port needs no
network, so the heartbeat and the USB watch ask for none
(`RecorderKeepAlive.constraints`) - a run that waited for one never came
there (reviews, 2026-11-18) - and a one-time run asks for one unless the port
is open and the phone has no network (`runConstraints`): after a restart the
port is closed, a revive needs Wi-Fi to open it again, and a run that asks
keeps the network a job is given in the buckets and in Doze. The trade, for
that switch: in the rare or restricted bucket on battery a run that asks for
none finds no loopback, as every run did before 1.2.
The user's Battery setting *Restricted* runs none of them while JemRec is in
the background ([Stopped in the background](#stopped-in-the-background)).

**What each does is one table** (`Triggers.kt`): what each of these, boot,
opening the app, its check of setup, On and Off arms to keep the recorder
alive (`armedBy`); whether it goes on, by what it finds (`admit`) - boot and
Wi-Fi coming back ask whether the phone is set up, not the switch, as the
recorder is kept for an On anywhere; the app's own ask the switch; the
keep-alive and the USB watch ask setup, then whether JemRec is standing down;
and every revive asks that first; and what follows a revive (`followUp`) -
the keep-alive's Wi-Fi watch off Wi-Fi and its retry, the watches' hand-over
of a recorder still down. `RecorderLifecycle` reads what the table needs,
holds the recorder's lock, and is the one place in the app that writes the
debugging switches. A revive that has the lock runs to its end, as Start
fresh does: its changes come in pairs - Wireless debugging off and on, adbd
on the port and the port noted as JemRec's, an old recorder retired and the
new one started, Wireless debugging on and, once the recorder is up, off
again - and one cut between
the two, by a worker stopped or a screen closed from Recents, left the first
half alone (shown in the unit tests on a stand-in phone; what that left behind
is read from the code). Closing from Recents ends the screen; from Android 14
so does Back, for a window the launcher did not open - one a notification, the
tile or App info's *Open* opened (AOSP, `ActivityClientController`; seen on the
Android 16 emulator, 2026-12-20). Back moved it to the background on 12 and 13,
as it does a window the launcher opened.
Measured on the Honor,
2026-11-04: Start without Wi-Fi switched off and JemRec closed from Recents
6 seconds into the revive, with adbd's restart having taken the recorder: the
screen went, the process stayed, the revive ran on, and the recorder was back
3.7 seconds later.
Start fresh ends the recorder under the same lock, from asking it to quit to
forgetting the pairing key: a revive under way finishes first, and one queued
behind finds no key and starts nothing. Asked to quit before the lock, a
recorder a revive was starting could come up after the quit and run on - read
from the code, not seen on a phone; the unit tests show the order. A recorder
that refuses - busy with a call, a file or a message handed over - is stopped
over ADB, which takes a session: one is open with Start without Wi-Fi's own
port, opened for the reset, or just after a start. With none, it carries on:
its call or message ends as usual, and it stays up, recording later calls
and answering them with the answering machine on, until adbd or the phone
restarts or the next setup's start finds it; the log says the stop did not
land (read from the code; a known limit, review of 2026-12-08).

**In the release build, from 0.5 to 0.25.2, no one-time run ran**
([#69](https://github.com/jemcik/JemRec/issues/69)): not the restart's, not
Wi-Fi's, not the USB debugging watch, not the cable's fallback. The cable's
own revive, the heartbeat and an open of the app were left. Before each
one-time run WorkManager builds, by reflection, the small object that merges
the run's input (`OverwritingInputMerger`), and its own keep rule let R8
remove that object's constructor: each run ended failed before it began. The
debug build is not shrunk, so neither the emulator checks nor the Honor, which
run it, ever showed it. Measured on the Honor (MagicOS 11, Android 17),
2026-10-31, with shrunk builds - the debug build's tools through R8 with the
release's rules: Wi-Fi back with the app not on screen, the old code had no
recorder after 120 s and WorkManager's own record of the run read FAILED, 0
attempts (that build still debuggable, so R8 in its debug mode, which removed
the constructor as the release's pass did); 0.25.3's first build, not
debuggable, had it back in 21 s, and after a restart 7 s after the app
started, never opened. WorkManager 2.12 keeps the constructor itself, and the
checks now install the shrunk build ([DEVELOPMENT.md](DEVELOPMENT.md#build)).

**Wi-Fi's run is a run of its own.** A one-time run that finds no Wi-Fi tries
again with backoff - 30 s, then 60, 120 and on - and Wi-Fi's run used to be the
same work as the rest, kept rather than started while one waited. On the Honor
test above the recorder came back on the waiting run's next try, not on
Wi-Fi's. The waits double, so from the sixth a waiting try can be further off
than the heartbeat (WorkManager's backoff, not measured). Now Wi-Fi's run has
its own name, and tries again only while it is on Wi-Fi: off it, the watch is
armed again and starts a new one. Measured on the Android 17 emulator,
2026-10-31, with a run two minutes from its next try: 0.25.3's first build had
no recorder 45 s after Wi-Fi; with this, it was back in 10 s (`wifi_back`). On
the Honor the same day, the kick 58 s from its next try: Wi-Fi's run began 3 s
after Wi-Fi, and the recorder answered at 9 s.

## Settings kept in step

Each of the recorder's settings - the mode (on, off or Ask first), the
messenger apps, call tracking, quality, Phone calls in mono, the greeting and
the answering machine - is sent to it once, when the user changes it or a
recorder starts, and a send can fail: the recorder's eight sessions all
taken, its reply read past the app's 3 s. Until 1.14 nothing sent it again,
so an Off lost that way left the recorder recording calls with JemRec off
until a setting changed or a recorder started afresh (1.13.5's review, low 3;
read from the code, not seen on a phone).

Since 1.14 (`SettingsSync`) the recorder says each setting it holds in its
watch reply, in the form the app sends it, and every revive that finds the
current recorder up - the keep-alive's runs every 15 minutes, JemRec on or
off - and every self-test sends again what differs: one round trip when
nothing does. Each goes by the same call the user's own change makes, which
reads the setting as it sends, one send at a time - the mode's sends under
one lock, the others' under another - so a change made meanwhile is never
undone by an older reading. The user's own sends outlive the screen they
were made on: one waiting behind a revive's is still made when the screen
is closed (1.14's review round 2, A L1). A failed send of the messenger
apps, call tracking, quality, mono or the answering machine says the
recorder will pick it up at JemRec's next check, usually within 15 minutes.
With the answering machine off, the greeting is only dropped where the app
has none, never sent: one the recorder could not take would be read and
sent again, up to 2.9 MB, at every run, for a machine that plays it to no
one. With the machine on, the screen's every send of its settings - the
machine switched on, say - sends the greeting first. A recorder from before
1.14 already says its mode and call tracking, and none of the other five in
a form that can be compared: the revive
never meets it here, replacing it as it does every recorder not of this
build, and the self-test says `settings: not compared` for it. The revive's
log says what it sent (`revive: settings ...`), the self-test's report a line
of its own (`settings:`), beside its `mode:` line, which put the mode right
before 1.14 too; a greeting not taken fails the self-test only with the
answering machine on. `settings_drift` makes the miss on the emulator: the app's
settings written alone, the recorder still on the old ones, the next
keep-alive run sending both and the run after it nothing.

**Which greeting the recorder has** is told by its length and the first eight hex
digits of its SHA-256, as the recorder's build is (`sumOf`, on both sides), here
and at every push of the settings. Until 1.22 it was the length alone, and a new
greeting as long as the old one was taken for it: one whose sending failed was
never sent again, and callers went on hearing the old one. An audio file, new in
1.22, can be chosen with the recorder stopped, and would have gone the same way.
Greetings are trimmed in steps of 20 ms, so a sentence said again within 0.3 s of
its old length has about one chance in 30 of matching it (worked out from the
code; nobody reported it). The length alone still decides with a recorder from
before 1.22, still up after an update, and where a side cannot read its file.
adb's sync and rsync go by size and time, rsync with `--checksum` for what that
misses; CallVault tells its model files by their SHA-256 (bcfab70, 2026-12-12).

## Wireless debugging, only to start

**Since 1.5, Wireless debugging is on only while JemRec starts its recorder.**
A start switches it on where it is off, gives `adbd` four seconds to
advertise, connects, starts the recorder and closes the session; then the
recorder switches Wireless debugging off again (`Revive.askWirelessOff`). Until
1.5 it stayed on from setup on, though nothing needed it between starts - and
while it is on, on that Wi-Fi, any computer ever paired with the phone can open
a shell on it with no question on the phone (a paired key is let in without
asking, AOSP `AdbDebuggingManager`; with *Keep JemRec paired* no pairing ever
expires), the phone announces itself over mDNS as `_adb-tls-connect._tcp`,
named after its serial number (`adb-<serial>-<six random characters>`, adbd's
`daemon/mdns.cpp`, read 2026-11-21), and `adbd`'s TLS port is open to the
network. Raised in discussion #124, which asked for Shizuku.

**Why off keeps the recorder.** The recorder lives in `adbd`'s cgroup, and
USB debugging is what keeps `adbd` up: AOSP's `AdbService.stopAdbd` stops it
only once neither transport is enabled, and every start switches USB
debugging on first (see [Staying alive without
Wi-Fi](#staying-alive-without-wi-fi)). Measured on the Honor (MagicOS 11,
Android 17): on 2026-10-26, Wireless debugging written off with USB debugging
on and no cable, the recorder kept its process from 20:51 to 21:01 through
Wi-Fi off and on, almost six minutes locked and a real call, recorded both
sides; on 2026-11-21, with a computer's cable in, `adbd` and the recorder
had the same process IDs 8 s after the off, and `adbd` kept its ID through six
starts after. On a Galaxy S23 (One UI 9, Android 17), 2026-11-21, with no
cable, five locks of about a minute with Wireless debugging on killed
nothing, and neither did the locks after with it off: the recorder kept its
process from 20:05:46 to 20:43:00. LineageOS switches it
off by itself a second after a start (the OnePlus 13, 2026-11-12, [What stays
switched on](#what-stays-switched-on)), and two Shizuku forks, which start
their service the same way, ship the off: thedjchi's after every start,
Stellar's after a start it has confirmed (their code, read 2026-11-21).

**The recorder switches it off, not the app** (`COMMAND_WIRELESS_OFF`,
`WirelessOff`). It is the shell, so it reads both switches' true values:
Android 17 hides USB debugging from apps on Pixels, and Android 17 QPR2 hides
Wireless debugging too ([Reading the debugging
switches](#reading-the-debugging-switches)). It writes the switch off only
while USB debugging reads on - off with USB debugging off would stop `adbd`,
and itself - and answers what it found: off, off already, USB debugging off (nothing written), or refused (an
OPPO, OnePlus or realme phone with *Disable system optimization* off refuses
the shell's writes). The app asks once the recorder is up and current and the
session that started it is closed - a session left open, by a missed ping, is
closed first; only for a Wireless debugging JemRec switched on; not during a
call - it is not switched off mid-call, as the port is not changed mid-call,
and the call's end has the keep-alive look again; and only in a process that
can switch it on again for the next start. Setup's own process cannot: the
app's `WRITE_SECURE_SETTINGS` is live only from the next one, so a start
there - the recorder dying, *Start without Wi-Fi* flipped right after setup -
would find nothing to connect to, where 1.4 found it on. So setup's end notes
it as JemRec's, and the first look in a later process switches it off; the
same keeps it on where the permission was taken back.

**A guard after the off.** A phone where the off stops `adbd` though USB
debugging is on has not been seen - not on the Honor, the S23 or the four
emulators, and not by the titles of thedjchi's Shizuku fork's issues, which
ships the off - but on one, every start would end with the recorder gone
and nothing would say so. (`AdbService` 12 to 17 stops `adbd` once neither
transport is enabled, and `UsbDeviceManager` takes the USB one off for
functions that hold no adb (read in Android 12 and 16) - which stock Android
adds whenever USB debugging is on, but a vendor's may not: the Honor's lock
leaves `hisuite,mtp,mass_storage`, and with Wireless debugging off nothing
would then keep `adbd`, inferred from that and not measured.) So after an answer of off, or none (a recorder taken with
`adbd` can go before it answers), the app waits 2 s and asks the recorder the
confirmed way. Gone, it is the off's doing **only if nothing else explains
it**: the recorder gone before it answered, with Wireless debugging still on;
`adbd` running (given 2 s to land, as it reads unknown while it restarts); or
a USB change that stopped it, which the cable's watch notes
(`CableWatch.stoppedAdbd`). A loss left counts. Two in a row keep Wireless
debugging on there, until Start fresh (`NetworkRevive.noteOffLoss`); an off
the recorder answered and survived clears the count. Either way the revive
goes round once more - switched on, recorder started - asking no second off
in it; after a first counted loss the next look asks again. The guard itself
was the user's choice, 2026-11-21: the plan had dropped any check, as nothing
showed the case.

Until 1.7 a single loss was noted for good, and it misfired: a USB change in
the 2 s after the off - a lock, an unlock, the Default USB configuration set -
restarts `adbd`, and the recorder in its cgroup goes with it. Measured
2026-11-23 on the Android 12 and 16 emulators (shrunk build, cold): of 12
locks and default changes inside the 2 s, 11 tripped it (the twelfth lock
changed nothing), `adbd` down 0.05 s and running again before the check each
time, from init's own lines - what the app itself reads of it there is
inferred; with nothing in the 2 s, or a lock with *No data transfer*, none of 6
did (on 16). The old note (`wireless_debugging_keeps_adbd`) is not read any
more. On the Honor (debug build, 2026-11-24) `adbd` reads STOPPED 4 s after a
lock and after an unlock, where the emulators had it running: there a loss in
the window counts unless the cable's watch has noted the USB change. Three
offs in that minute were each survived. Produced there the same day (debug
build of the final tree, the cable in): charging only, set by a script on the
phone 0.4 s after an off, stopped `adbd` and took the recorder. The watch
noted it 2.8 s after the off, the guard decided 6.4 s after it and counted
nothing, the recorder was back 17 s after the change, and the next off was
survived. An unlock did it by itself that afternoon, with *File transfer* as
the default: the off held back by a call came after it, the unlock's USB change
0.2 s after the off, and the loss was not counted either. The recorder killed
0.04 s after an off, `adbd` running, and killed before it answered one, were
not counted too. With the screen off, or JemRec held back by the phone, the
note's time was not measured.

**Whose it is.** The app notes that JemRec switched Wireless debugging on
(`NetworkRevive.noteJemRecs`): a start's switch-on from off, a switch off and
on from off (after a cable, or Allow this Wi-Fi's), and setup's end, where the user switched it on to
pair. One found on is the user's - for a computer, or another app - and stays
on, a start's off and on included. The note goes when the recorder answers
off or off already, and at Start fresh. Where it did not go off - USB
debugging read off, a refusal, no answer, a call - the next look that finds
the recorder up asks again: the heartbeat, opening JemRec, Wi-Fi coming back,
a call's end. One note, not one per Wi-Fi connection or boot: Android 17
keeps the switch on across Wi-Fi changes and restarts - its
`AdbDebuggingManager` writes it off on a Wi-Fi change only without the
`allow_adb_wifi_reconnect` flag (android17-release), whose
`AdbWifiNetworkMonitor` the S23 logged ("Received the same Wi-Fi SSID.
Ignoring."), and the 17 emulator kept it on across a restart - and a note per
connection, as first built, went void while JemRec's switch stayed on. What
one note leaves: an off by someone else - Android's, at a Wi-Fi change before
17 - and the user switching it on before JemRec's next look, after an off of
JemRec's was missed; that switch then goes off once. Found on or off is the
app's own reading of the switch at the start, the only one there is with the
recorder down; where Android 17 QPR2 hides the switch, `adbd` itself is
looked for ([Reading the debugging
switches](#reading-the-debugging-switches)). The off itself is decided
by the recorder's reading, which Android does not hide. Installs from before
1.5 had it on with no note: the first start after the update takes it over,
once (the user's choice, 2026-11-21), and with it any When JemRec is off
record of it, which On would otherwise put back as the user's for good; an
open of JemRec before that start does not use the once up. With JemRec off and Developer options
hidden, a Wireless debugging JemRec switched on is not written down for On to
put back ([Off, and debugging with it](#off-and-debugging-with-it)).

**What it costs: four seconds a start.** From a revive's start to the
recorder up, measured 2026-11-21 (the AVDs on the shrunk build; the Honor on
the debug build, with a computer's cable in and JemRec brought to the front):
with Wireless debugging on, 5.94-6.03 s on the Android 16 emulator, 5.88-5.99
s on 17, 6.27-6.31 s on the Honor; switched on by the
revive, 9.95-10.03, 9.92-10.01 and 10.28-10.33 s. The four seconds a revive
gives `adbd` after a switch-on (`ADBD_SETTLE_MS`) stay: without them mDNS
hands out the port of the last switch-on - a new one each time - and on the
Android 16 emulator two of five connects got nowhere in 25 s; after them,
all fifteen switch-ons on 16 and 17 connected at once. Since 1.9 an old port
no longer fails a connect ([Finding Wireless debugging's
port](#finding-wireless-debuggings-port)); the four seconds stay for `adbd`
to come up, not measured shorter. Nothing else changed
that was measured. No notification is posted for Wireless debugging being on:
on the Honor, with a computer's cable in (off the cable not read), "Wireless
debugging connected" only while a start's session is open, as in AOSP (`showAdbConnectedNotification`: "Show when at least one
device is connected"). With USB debugging on, switching Wireless debugging on
or off never writes Android's list of keys ([Keeping the
pairing](#keeping-the-pairing)). After a restart it depends on the phone: the
Android 16 emulator switched it off across a restart even when it was on, 17
kept it; the Honor with it off is in [After a restart](#after-a-restart).

**Android 12 and 13: found again.** There `adbd` announces itself through
the native `mdnsd`, and NsdService stops `mdnsd` 10 s after the last app's
request ends (`CLEANUP_DELAY_MS`, AOSP android12-release and
android13-release); the announcement goes with it, and is not made again
until the next switch-on. Measured on the Android 12 emulator, 2026-11-21:
found right after setup; after 15 and 30 s with nobody browsing, `mdnsd`
stopped and nothing found; switched off and on, found in 0.3 s. The emulator
checks do it on the 12 and 13 emulators (`wireless_between_starts`,
2026-11-22): the recorder killed 15 s after the last look, the start switched
Wireless debugging on and found `adbd`. Before 1.5 a
revive there that found Wireless debugging on and `adbd` running - a recorder
dead alone, or an older one an update was to replace, which was then kept -
found nothing, and the header
said *Tap to allow this Wi-Fi* for a Wi-Fi allowed long before; the emulator
checks never saw it, their revives falling back on port 5555. Every start
from off now switches it on afresh; one that finds it on - the user's, or
JemRec's whose off was missed - and nothing advertised switches it off and on
once per Wi-Fi connection, which announces it afresh, as a revive does where
`adbd` cannot be read (`cycleAfterNotFound`). And on 12 and 13 the app holds
an mDNS request of its own open from before the switch-on to the connect
(`AdbTransport.holdMdns`): a request active cancels a stop pending from an
earlier look (`storeRequestMap`), which could otherwise land just after the
new announcement - one NOT_FOUND after a switch-on on the 12 emulator, read
as that race, not proven. The request resolves nothing: NsdService takes one
resolve at a time from an app and turns a second away
(`FAILURE_ALREADY_ACTIVE`), so one that resolved could take the connect's. Android 14 moved
NsdService to an mDNS stack of its own, and the 16 and 17 emulators kept
finding `adbd` with nobody browsing.

**A Wi-Fi allowed once asks at every start.** Android keeps a Wi-Fi's
allowance only for *Always allow* (`MSG_ADBWIFI_ALLOW`); allowed once, it
asks again at the next switch-on, which since 1.5 is every start. An *Always
allow*-ed access point never asks - except on Android 12 after a restart:
Android 12 reads its own list back wrongly as its framework starts, the
parser one tag past the root, so the first key or network is taken for it
and nothing is read ("Expected keyStore, but got tag=adbKey"; AOSP
android12-release
`AdbDebuggingManager.AdbKeyStore.getTrustedNetworks`, the same in 12L,
rewritten in 13). Every always-allowed network is forgotten, and the first
switch-on after a reboot, or a restart of the framework, asks again. Measured
on the 12 AVD (2026-12-08; on the AVD only): allowed always, then a plain
reboot - the error logged, the network gone from Android's file 4 s later,
and the switch-on asked at once; and allowed, then two framework restarts,
asked again. Paired computers, JemRec among them, are kept: re-read from
`adb_keys` (`addUserKeysToKeyStore`).

Not measured: a phone where Wireless debugging off with USB debugging on stops
`adbd` - none seen; phones that lose the recorder at a screen lock with only
USB debugging on, as a Lenovo tablet and an Oppo phone did for a Shizuku fork
(thedjchi #108), where Wireless debugging on kept it - the S23's locks killed
nothing either way, and its USB mode change killed the recorder with Wireless
debugging on too, which 1.6 brings back ([A USB mode
changed](#a-usb-mode-changed-with-the-cable-in)); and whether a banking app
that looks at Wireless debugging alone now opens.

## Finding Wireless debugging's port

`adbd`'s Wireless debugging server takes a new port at every switch-on (its
TLS server binds port 0, `daemon/adb_wifi.cpp`), and JemRec learns it over
mDNS as `_adb-tls-connect._tcp`. Until 1.9 it took the first port a look
gave, through libadb's `AdbMdns`, and a look that gave none - or one `adbd`
had left - failed every connect while `adbd` listened. Issue #140: a
Motorola edge 50 neo on Android 15 paired, then stayed on *Finish
connecting* for good. The investigation, with every measurement:
`tmp/issue-140/PLAN.md` (not in the repository; its findings are here).

**Why mDNS gives no port that answers.** Two ways, measured or read:

- *An old port from Android's cache.* NsdService answers a look from its
  cache within milliseconds, and a resolve takes the first answer and ends
  (`NsdService.java`, android15-release); a newer port for the same name
  reaches a look only as an update, which a discovery's listener never
  hears. After Wireless debugging went off and on, measured 2026-11-26 with
  JemRec's own connect: on the Honor (Android 17) one look got the cache's
  answer and failed, and 2.5 s into it the cache took an update - the next
  look connected; on the Android 15 emulator the old port came back for 40 s
  of looks; on the Android 16 emulator for all of five minutes. A start
  switches Wireless debugging on, so every start since 1.5 meets it, and so
  does setup, which looks the moment the switch reads on, before pairing.
- *No announcement at all.* `adbd` registers the service once per
  switch-on, through the native `mdnsd` on the Android 15 emulator (on the
  Honor system_server's own advertiser did it), and does not try again: on a
  Moto G05 on Android 15, in another app built like JemRec
  (thisisankit27/VoiceMail-Android PR #12, 2026-11-23), the registration
  failed with -65563 because `mdnsd` was not running yet after a boot.

Which of the two #140's phone met is not known; its reporter was asked.
Pairing being found says nothing about either: the pairing service is
registered by system_server through NsdManager (`AdbDebuggingManager.java`),
the connect service by `adbd`.

**Since 1.9** (`AdbdFinder`, `MdnsLook`, `AdbdCheck`, `LoopbackProbe`):

- Every port a look gives is checked by `adbd`'s own answer: a CONNECT, as
  adb opens a connection, which the TLS server answers with STLS before
  anything else (`adb.cpp` `handle_new_connection`). A port that merely
  accepts is no proof - on loopback a connect can land on its own socket
  (TCP's self-connect), which showed as "open" ports that changed from run
  to run. The look is JemRec's own (`MdnsLook`): it drops nothing, resolves
  one at a time (NsdService turns a second resolve away,
  `FAILURE_ALREADY_ACTIVE`), and is stopped even when closed before its
  discovery started.
- The caller's look time is the deadline for finding `adbd`, which may
  need all of it: *Allow this Wi-Fi* gives the user 20 s to answer
  Android's question before `adbd` starts its server at all. A port that is
  not `adbd`'s brings the probe forward to half a second after it; a probe
  that finds nothing is made again every 3 s while there is time, the last
  at the deadline, the switch read again each time (Android sets it back off
  while its question is up, `AdbDebuggingManager` 12 to 16), and mDNS is
  heard meanwhile. A first cut of 1.9 ended the look half a
  second after an old port, and so ended that wait 4.5 s in, the question
  still on screen (review round 1).
- The pairing notification's service starts a try only where a whole one -
  look, probe, connect and port 5555, 26 s - fits before its deadline, so its
  last try cannot run past Android's cap on the service.
- With no port that answers, the loopback probe asks every port of the
  range the kernel picks from, 32768-60999 - the app cannot read
  `ip_local_port_range` (EACCES on the Honor and both emulators), so it is
  Linux's default - 32 at once, 200 ms each, until `adbd` answers, within
  10 s. Measured as the app's uid, 2026-11-26: the whole range in 1.2 s on
  the Honor, 2.5-3.5 s on the emulators, `adbd` found in every run. Each
  listener in the range gets one CONNECT, 31 bytes, and is let go. A closed
  port is asked first: one that times out instead of refusing means the
  uid's loopback is dropped (Doze, power saving, a restricted app -
  `bpf_progs/netd.c` applies those to loopback), and no sweep is made. With
  Wireless debugging read off, or no Wi-Fi - Android runs it only on a Wi-Fi
  network and switches it off when the Wi-Fi goes (`AdbDebuggingManager`) -
  nothing is probed: there is no server. A caller that goes, a screen closed
  mid-connect, stops the look and the probe at their next turn. JVM tests that
  run the real connect do it off Wi-Fi: on Wi-Fi the probe would sweep the
  test machine's own ports - in a first run it sent its hello to Gradle's
  worker, which logged "Did not receive connection preamble".
- A connect that fails within a moment of `adbd` answering the check is made
  again, half a second later, up to three times: `adbd` names a connection
  after its socket's number (`host-90`) and turns a new one away while a
  connection of that name, just closed, is still listed
  (`validate_transport_list`, `adb_wifi.cpp`) - the check's own, whose
  number the new one reuses. Measured on the Android 13 emulator under load,
  2026-11-26: 8 and 4 connects in 20 failed so, `adbd`'s own trace saying
  "socket transport host-90 is already in transport_list and fails to
  register"; with the second try, none in 20, four of them on it. The 1.9
  release run met it twice on 13 before this.
- REFUSED now means `adbd` answered as `adbd` and turned JemRec's key away
  at TLS, every try - a lost pairing. Before, a port `adbd` had left counted as a
  refusal too; `RecorderHealth.meant` still treats a refusal with the switch
  off as nothing advertised.
- Each connect is kept in memory, the last five, ports and Android's words
  only, and logged in one line (`AdbTransport.Attempt`). libadb wraps a
  socket it could not open in an exception with no message, which left the
  log saying "refused us - null" whatever happened; the cause is read now.
- Setup's *Finish connecting* says which: nothing on the phone answers for
  Wireless debugging - switch it off and on, from Settings, where the connect
  runs - or Wireless debugging turns JemRec away - Pair again, the header's
  path ([Keeping the pairing](#keeping-the-pairing)). That card and a failed
  last step have *Copy a report*: this phone, the step, the switches and the
  last connects (not the pairing card, every user's busiest, whose failures
  the pairing notification says). Until 1.9 nothing in setup could give one -
  Settings opens only once setup is done - and #140's came empty.
- The Android 12 and 13 hold (`holdMdns`) looked for `adb-tls-connect`,
  libadb's bare name, where NsdManager takes `_adb-tls-connect._tcp`, and so
  never held: 1.8.1's emulator runs logged "mdns: the held request did not
  start (0)" on the 12 and 13 emulators. It uses the full type now. And a
  revive's off and on after nothing found, on 12 and 13, now answers a
  switch read on with no server answering - the probe finds a server that
  only lost its announcement.

**Since 1.14** (`WirelessConnect`), a port whose session does not show itself
as the phone's shell (1.11's proof, in [Starting without Wi-Fi](#starting-without-wi-fi)) is passed
over and looked past: the look is made again without it - mDNS's answer for
that port not taken, the loopback probe not dialling it but counting it as
another listener - up to three ports in one connect, a look after a port
passed over getting what is left of the caller's time and at least 5 s, a
sweep or two of the probe. Until then the first port that answered was the
only one tried, and the probe stops at the first port that answers as
`adbd`, so with mDNS silent - often on the Android 12 and 13 emulators -
another app's listener below `adbd`'s port would have failed every start
while it was there (1.11's review round 2; read from the code, not seen on a
phone). Of the other tools that start over `adbd`, Shizuku (`AdbMdns`), LADB
(`DnsDiscover`) and App Manager (`AdbUtils`) take the first answer; Stellar's
starter and CallVault's loopback move on to the next candidate when one
fails; none of them proves the session is the shell (clones read
2026-12-03). A session that was taken but not shown - passed over, or gone
before its proof, as when `adbd` restarts - is UNPROVED, no longer
NOT_FOUND: something answered, so neither the header's *Allow this Wi-Fi*
nor a revive's off and on, both for an `adbd` that was not found, is for it
(1.11's review round 4). Setup's *Finish connecting* says so in its first
sentence - something answers for Wireless debugging, but JemRec could not
confirm it is this phone's own - and gives NOT_FOUND's remedy, Wireless
debugging off and on from Settings. The connect's log line names each port
passed over.

**The emulators.** No release emulator checks a paired key: they are
userdebug builds, and `adbd` there takes any key (`ro.adb.secure` 0 on the
Android 15 emulator; the checks never pair, and their Wireless debugging
connects pass). libadb's bind test never ran on them either (it binds
10.0.2.2 there), so an old port was taken and refused where a phone would
have dropped it. Nor does the cache keep an old port on demand there: on the
Android 16 emulator it gave the old port in one run and the live one in the
next (2026-11-26), and checks that waited for it passed on 1.8.1. So
`mdns_silent` makes it certain: after a look, mDNS is dropped on the
emulator (UDP 5353 going out) and Wireless debugging switched off and on,
with port 5555 shut; setup's connect must land on the new port by the probe,
and a start must bring the recorder back.

Not measured: the Motorola itself; Android 14, which no emulator here runs;
how long other phones' caches keep an old port; a vendor daemon sharing
`adbd`'s port, as `hdbd` on a HONOR 70 does for another app (wangzan101/Mika
#123), which the CONNECT would not take for `adbd`.

## Stopped in the background

The same App launch setting decides more than a reboot. Some phones stop apps
in the background to save power. The recorder runs on as the shell user, but a
stopped JemRec cannot start it again once it goes — after an unplug or a
restart — so calls go unrecorded until the app is opened.

**Measured on an Honor (MagicOS 11, Android 17, 2026-10-25).** With App launch
on *Manage automatically*, turning the screen off had the system **kill**
JemRec eight seconds later — mid-service, `reason=13 (OTHER KILLS BY SYSTEM)`,
`iAwareR[SmartClean]` — and then mark it *stopped*, which cancels its keep-alive
job, so nothing brought the recorder back. On *Manage manually* the same test
left it running and the recorder returned on its own in **fifteen seconds**.

JemRec cannot read or change that setting, so it does three things around it,
each only on a phone that has such a screen (none on a Pixel):

- **Asks during setup.** A step offers to open the phone's own screen for it,
  before the first call rather than after the first lost one. It is asked once
  — JemRec has no way to check the setting — and blocks nothing. The card and
  the warnings name that screen and say what to do on it in its maker's words
  ([`AutoStart.instructionFor`](../app/src/main/java/com/jemcik/jemrec/system/AutoStart.kt)):
  *Manage manually* in an Honor's or Huawei's App launch, a switch in a
  Xiaomi's Autostart, OPPO's startup manager or vivo's, *Never sleeping apps*
  on a Samsung's battery page. Honor's is measured; the others follow
  dontkillmyapp.com and have not been tried on those phones.
- **Warns the moment it happens.** The daemon runs as the shell user in its own
  session, which the power manager does not freeze, so it is left watching when
  the app is killed. It reads `dumpsys activity exit-info`
  ([`Checks.backgroundKillStamp`](../shellserver/src/com/jemcik/jemrec/shell/Checks.java)):
  a newest exit that was a system kill while JemRec was working, or one that
  left it *stopped*, wakes the app to post a notification. Not every system
  kill: reason 13 is also how Android reclaims an idle app, and on the same
  Honor 2,015 of its 2,062 such records were idle apps cleaned up
  (importance 400, "iAwareK", "too many empty"), none left stopped. That costs
  JemRec nothing — the recorder runs on and wakes it for the next call — so
  it is not told. A stopped app loses its scheduled jobs and the boot
  broadcast. The daemon reads that flag directly; an app running again is no
  longer stopped, so the app trusts its wake. The user's own Force stop never
  counts. Nor, since 1.14, does JemRec's own update: the installer ends the
  process as an update, but where a restart of it was already on its way -
  a foreground service's, as while a recording plays - Android notes that
  restart's invalid start as reason 13 over the update's record, at the
  service's importance (AOSP `ProcessList`, `AppExitInfoTracker`), and on
  the Honor in 1.4's testing a reinstall while a recording played was told
  as a stop in the background. An exit within a minute either side of the
  app's `lastUpdateTime`, which the install sets as it commits, is the
  update's whatever its reason says - for the daemon's wake too, which the
  app judges. A real kill in that minute goes unsaid; the update ends that
  process anyway. avid-viewer, for the same record after a self-update
  (#28), passes over every exit before the last update; the minute keeps a
  kill before it that was not yet told. Each look then counts from past the
  update's exit, told or not: Android keeps exit records across an update
  and drops them only by count (`AppExitInfoTracker`,
  `AppExitInfoContainer`), so at the next update, a minute from no update,
  it would be told after all.
- **Warns when JemRec next starts.** At every start of its process, and
  again at every open, the app reads its *own* exit records
  (`getHistoricalProcessExitReasons`, the same decision in
  [`BackgroundKill`](../app/src/main/java/com/jemcik/jemrec/recorder/BackgroundKill.kt)),
  as a net for a stop the daemon's wake did not land — the recorder down, say.
  Starting clears the stopped flag, but from Android 15 Android's record of
  the process's own start says whether it began stopped
  (`ApplicationStartInfo.wasForceStopped`). Its own record is the process
  start launched closest before the process started, within a minute. The
  stamps leave out the time the phone sleeps - on the Honor its records'
  launch stamps advanced 8,506 s while Android's creation times advanced
  12,934 s - so each is set against the process's start in uptime and in
  elapsed time (`Process.getStartUptimeMillis`, `getStartElapsedRealtime`;
  AOSP stamps a service's start on the second). Android keeps the
  records across a restart, and a launch stamp counts from its own boot, so
  neither the latest launch (until 1.13.3) nor the list's order picks it:
  after a restart the latest launch was a boot before's on the Android 17
  emulator, and a stop went unwarned; Android 15 sorts the list by those
  stamps, and on its emulator after a cold boot the first process start was
  a boot before's, marked stopped - a false warning (both 2026-11-30). On a
  full list Android 15 drops the smallest stamp, after a restart this boot's
  own: then nothing is warned of. Measured on the same Honor: the
  open at about 14:00, eight minutes after the 13:52 kill and with no exit
  between, was marked so. And after a Force stop, Android started JemRec
  again for its notification listener within a second, with no activity and
  the flag already clear before the daemon could look — which is why the
  check runs when the process starts, not only when the app is opened. Before
  Android 15 there is no such record, so an idle JemRec stopped while the
  recorder was down is not told. The two share one "last warned" time, so a
  stop is reported once.

  Since 1.17.3 each of the app's two reads, when it throws, is tried again 200
  ms later, three reads at most
  ([`BackgroundKill.readRetried`](../app/src/main/java/com/jemcik/jemrec/recorder/BackgroundKill.kt)).
  Android 15 and later hand out their live start records, not copies, and
  write the reply after letting go of their lock, while the newest - this
  start's own - is still being stamped (`AppStartInfoTracker.getStartInfo`;
  `ApplicationStartInfo.writeToParcel` writes the stamps' count, then loops
  over them; android15-release to main, read 2026-12-12). A stamp landing
  after the count is written and before the loop ends writes one pair more
  than the count says, and with more than one record kept the reader, lost,
  throws. On the Android 16 emulator one read in a day of checks threw so
  (2026-12-11): a `NullPointerException` in `BaseParceledListSlice`, just
  after a Force stop - the start this read is for - so that start's "started
  stopped" went unread. Android's own reader, given JemRec's real records
  written that way on that emulator, threw just that in all ten cases tried;
  the race itself did not come up in 497,787 reads through 28 cold starts
  (2026-12-12). Its window is one record's write, so a read 200 ms later is
  very likely whole. Each failed read is logged, put right or not. The exit
  records are handed out live too, but of what Android changes in them later
  (`AppExitInfoTracker`, and `NativeTombstoneManager.collectTombstones`, which
  only ever sets a tombstone binder), each number and the description is
  written from a single read, and only clearing the trace binder mid-write
  (`AppExitInfoTracker`'s `destroyLocked`) can make a read throw:
  `ApplicationExitInfo.writeToParcel` checks it, then reads it again.
  CallVault reads its own start records the same way, with no second read
  (madkongo/CallVault `AppStopHistory.kt`, 2026-12-12).
- **Warns when it is held back.** More often the phone does not kill JemRec
  but freezes it, which leaves no exit record. Tried twice on the same Honor
  (2026-10-25), it froze JemRec both times and killed it in neither; after an
  unplug with the screen off, the recorder stayed down **8.5 minutes**, until
  the screen was touched. While the cable watch brings the recorder back it
  reads the clock once a second, from its last look that found the recorder
  up (or its start), and once more as the restart ends; a gap of a minute or more between
  two reads - JemRec not run in between, frozen or its wake lock taken -
  posts the same warning
  ([`CableWatch.ticking`](../app/src/main/java/com/jemcik/jemrec/recorder/CableWatch.kt)),
  as jHiccup measures a platform's stalls by a fixed interval's overshoot -
  unless the recorder ran through the gap: it answers when JemRec runs
  again, and was not started inside the gap. Only JemRec starts it, and
  notes when (`DaemonLauncher.startedSince`, the comparison the call path
  makes for a recorder started since a call began; the note this reads, on
  the clock since boot, is taken once the launch command has returned and
  the start needs nothing more of JemRec - the call path's, on the wall
  clock, just before the command), so one that answers and was not started
  since was started before the gap - up by then, or seconds into it on its
  own - and recorded through it.
  One started inside the gap - at the thaw, by a restart that ran on before
  the tick did, or in a sleeping phone's short wakes - came up only then:
  the restart was held back until then, and that is told. So is one whose
  launch command the freeze held back, and one started in the seconds a gap
  can begin before its freeze (the restart's first, from the last look up
  across the look that found the recorder gone): those err toward telling.
  A freeze that falls after the command reached adbd and before it
  returned reads either way - told where the command's return runs before
  the tick at the thaw, run through where the tick reads first - and either
  is fair of it: the recorder came up seconds into the freeze, on its own.
  Only while JemRec is kept awake: the clock since boot runs on while the
  phone sleeps, so a gap read once the watch's wake lock is past its
  backstop, or once the service or job running the watch has stopped -
  after which Android may deny it the lock: a cached app holds none (AOSP
  `PowerManagerService`) - is not told. The USB state's job runs at every
  USB state Android sends, a cable in or out among them - so, where the
  recorder sees the cable change too (the Honor's unplug), beside the
  cable's own watch - and Android gives it a limit: as an expedited job
  three minutes guaranteed, and at most ten from Android 15; before it up
  to thirty - thirty while charging, otherwise what JemRec's expedited
  quota has left; once that quota is spent, it runs as a regular job, ten
  guaranteed (AOSP `JobSchedulerService` `getMinJobExecutionGuaranteeMs`
  and `getMaxJobExecutionTimeMs`,
  `QuotaController.getMaxJobExecutionTimeMsLocked`; android12, 13, 14 and
  15-release). A freeze longer than that has Android stop
  the job, which a frozen JemRec cannot answer. Produced on the AVDs
  (2026-12-04: JemRec stopped with SIGSTOP and the job timed out by
  JobScheduler's own `timeout` command, as at its limit). On Android 12 and
  13 the job is stopped silently and JemRec hears of it at the thaw: told
  where the tick reads first - as it did, by milliseconds, on the 12 AVD
  (stopped 70 s, "held back 70525 ms"); a race. From Android 14, for an app
  targeting it, an unanswered stop is an ANR ("No response to onStopJob",
  developer.android.com, Android 14 behaviour changes): the 16 AVD killed
  JemRec about 20 s after the job's stop was sent, exit reason 6, "bg anr:
  No response to onStopJob" - the restart dies with the process, and
  nothing is told: the stop warning reads only the system's kills (reasons
  13 and 14). With the cable's own watch running beside the job - read in
  JemRec's code and AOSP, not produced - it differs: on 12 and 13 that watch's service is not
  stopped, so its tick tells the freeze at the thaw; from 14 JemRec then
  holds a foreground service and is no background app, so Android shows
  its "isn't responding" dialog where it can (the screen on and unlocked)
  and closes JemRec, the cable's watch with it, untold, where it cannot -
  as when a phone that froze JemRec sleeps - or where the user closes it
  from the dialog (AOSP android14-release
  `ProcessErrorStateRecord.isSilentAnr`, `ProcessRecord.isInterestingToUserLocked`,
  `AppErrors.handleShowAnrUi`; `canShowErrorDialogs`: not asleep, no
  keyguard showing). What brings the recorder back after such a
  close (by the platform's rules, not waited for in the probe):
  JobScheduler reschedules a job whose stop went unanswered (its backoff:
  due 30 s after that on the 16 AVD, and not run 4.7 s past it when the
  probe opened JemRec, at which start WorkManager replaced it; which run
  brought the recorder back the log does not show), WorkManager runs work
  left running again when JemRec next starts (`ForceStopRunnable`), and
  the keep-alive's run at the latest. Not new in 1.14 (the USB state's job is
  1.6's; any of JemRec's jobs frozen past its limit ends so); left so
  (1.14, decided 2026-12-04, for the user).
  Until 1.14 a restart was called held back once it took longer than a
  restart can by itself, a sum of its steps' timeouts (90 s) - a sum each
  new path had to join; the paths it left out (each connect's closing
  probe, the second connect after the switch cycle, and in 1.14 other
  apps' ports passed over) could warn of a hold-back no phone made, against
  12–16 s measured on *Manage manually* (1.14's review of round 2's
  fixes). The watch keeps the phone awake until it ends, 75 minutes at
  most: every step of three attempts at its slowest, and a revive ahead of
  them. It does not wait for the restart to finish: on the
  Honor the phone froze JemRec again mid-restart, so the recorder came back
  only when the app was opened, seven minutes on. Instead the warning goes up
  the moment JemRec runs at all - two reads of the clock, a second apart in
  intent, found minutes apart - and the finished restart then updates it with
  the whole time, if JemRec is kept awake still. Measured on the Honor after that change (2026-10-25): frozen
  three seconds after the unplug, the warning went up 3.5 minutes in, on the
  lock screen, waking it; the recorder was back half a minute later, and the
  notification read "about 4 min". (Before it, the same freeze showed nothing
  until the app was opened seven minutes on.)
  A restart that fails quickly, off Wi-Fi, leaves no gap and no warning, so a
  missing network is never taken for this. A hold made of short ones, each
  under a minute, is not told: the holds measured were minutes at a time,
  and the Honor's own fast freezes of one to three seconds, at an activity's
  start or the status bar pulled down (2026-11-27), must stay untold; it is
  left so (1.14's second review of fixes). A freeze after the recorder has
  started, in the restart's last steps, finds it answering and is not told
  (since 1.14's third review of fixes; until then it was told as the
  restart held back); a warning an earlier freeze put up then keeps its own
  time, for the restart was done before this one.

The notification points at App launch; it does not claim JemRec can fix the
setting, because it cannot.

**Stock Android's own rules hold any phone's app back too**, and JemRec says
so. Measured on the Android 12 and 17 emulators (2026-11-18), on battery and
with JemRec's uid made idle - an app counts as active for a minute after it
leaves the screen (ActivityManagerConstants' background settle time), and
Android holds it back only once it is not. (Not the charger: the user's
setting and the restricted bucket both hold while charging - the Javadoc
below, and Android's App Standby Buckets page. A first measurement,
2026-11-17, seconds after JemRec left the screen, found nothing: review,
2026-11-18.)

- **The restricted standby bucket**, which an app left unused for days
  falls into: a call was recorded and saved at once, exact call tracking on
  or off: the call's service runs in the foreground, which has the network
  and is not rationed. The keep-alive is: a regular job runs "once per day
  for up to 10 minutes", and an app there in the background has no network,
  127.0.0.1 included. So its one-time runs are expedited and ask for a
  network ([Coming back without you](#coming-back-without-you)): a kick, the
  recorder ended, brought it back in 4 s (the release check), where without
  the network asked every step of its revive timed out. The heartbeat and the
  USB watch are still regular jobs there, once a day. With Start without
  Wi-Fi on, its runs ask for no network - its port needs none - and there
  they time out as before. A restart in that bucket brought the
  recorder back 51 and 164 s after the boot on the Android 12 and 17
  emulators - but Android had JemRec in the active bucket again by then, so
  what the bucket does at a real restart is not measured. An app falls into
  it after days unused (8 from Android 13, Android's App Standby Buckets
  page).
- **The user's Battery setting *Restricted*.** Android's word: "jobs and
  alarms will not execute and foreground services cannot be started unless
  an app activity is in the foreground", charging or not
  (`ActivityManager.isBackgroundRestricted`), and from Android 13 the boot
  broadcast waits until the app is started for another reason (Background
  optimization). Measured: every one of the keep-alive's jobs waiting on
  `BACKGROUND_NOT_RESTRICTED` in JobScheduler's own dump (Android 17), so a
  recorder that stops may stay down until something starts JemRec. At a
  restart, measured on the Android 17 emulator (2026-12-04): set in its own
  Settings (Allow background usage off), Restricted outlived the restart -
  the app op still read "ignore" - and the boot broadcast started JemRec
  16 s after the boot all the same, the keep-alive ran a second later, and
  the recorder was up about 30 s after the boot. Its standby bucket read 10
  (active), not the restricted bucket; whether Android holds the boot
  broadcast back by the app op or by that bucket is not read. The shell's
  own ways do not outlive a restart there - the app op written out
  (`cmd appops write-settings`) or the restriction level set
  (`am set-bg-restriction-level`) read "allow" after the boot
  (2026-11-18) - and a recorder back 114 s after one,
  measured earlier and said here, was the setting already gone. The Honor
  has no Restricted in its Settings, only Launch settings; set as Android's
  Settings sets it (the app op ignored, off the battery allowlist,
  `BatteryOptimizeUtils`), it read "allow" again after a restart, and the
  recorder was back about 47 s after the boot (2026-12-04). After a restart
  any start would do: its jobs are not kept over one, and WorkManager,
  finding them gone, hands its work to its own scheduler in the app's
  process (GreedyScheduler), whatever JobScheduler holds back - with a
  network asked, only where the app's network is not blocked (read from
  WorkManager 2.12.0's sources; not measured). Not at a plain start of the
  process, where that scheduler is handed only work enqueued then. Auto-delete and Recently deleted's 30
  days wait with the keep-alive, a day or more late. (A first probe also ended the recorder and turned Wi-Fi off and on,
  and nothing came back - nor would it have on an app held back by nothing:
  the Wi-Fi watch is armed only by a run off Wi-Fi, which a few seconds off
  it never had. Not evidence, and not said.) With exact call tracking off, Android refused both of a
  call's wakes ("Error: Not found; no service started"): the call recorded by
  the recorder, but saved, and told of, only once JemRec was opened. With
  tracking on, a phone call was saved at once: Telecom binds JemRec's call
  service for the call first, which brings it out of the background; a
  messenger call outside Telecom has no such bind, and its wake was refused
  with tracking on (the Android 16 AVD, 2026-12-22); one through it, as
  WhatsApp's and Meet's, binds JemRec too, and whether that lets its wake
  through is not measured. In Ask first, a
  call whose question cannot be put is not recorded: with tracking off that
  is every call, and the header says *Cannot record*, as it does for Ask
  first's notifications off; with it on, a messenger call outside Telecom,
  and the header says Ready, which a phone call is. With [phone
  calls off](#phone-calls-left-to-the-phone) only a messenger's is asked about,
  so there it says *Cannot record*, tracking or not (1.24).
  So JemRec says so: on home while it is set, and once in a notification at
  a start of its process, with the way to App info, where it is lifted
  ([`BatteryHealth`](../app/src/main/java/com/jemcik/jemrec/system/BatteryHealth.kt);
  *Not now* puts the card away, but not in Ask first). JemRec does not go
  round the setting - the shell could let each wake past it - as it is the
  user's.

The release check `battery_restricted` keeps each of these so.

## A phone that dies mid-call

A battery that runs out, a crash or a forced restart in the middle of a call
cuts the recorder off with its file half written. Since 1.13.5 such a call is
saved up to a few seconds before the cut; before, the whole call could be
lost.

**What a cut leaves.** The recorder writes each packet straight to its file,
and until 1.13.5 nothing asked for it to reach the disk: the kernel writes a
file back when it chooses. Where the data partition is f2fs, AOSP sets its
checkpoint to every 200 s, with its own warning that this "may bring userdata
loss" for those not using fsync (`init.rc`, android15-release).
`power_cut`, a release check, kills the emulator 16 to 21 s into a recorded
call - drawn each run, so the cut lands anywhere between two syncs, and late
enough that a recorder syncing only once would fail it - and boots
it cold (the emulators' `/data` is ext4). With the syncs planted out, at 12 s,
the call was lost: its file gone after the boot on Android 12, there but
empty on 17 (2026-12-01).

**Now.**
- **The recorder syncs its file every 5 s**, and once more as the recording
  stops (`Syncer`). The stop's line in the recorder's log says how many
  syncs there were and the longest, and how many failed with the first
  failure; a failed sync does not stop the recording. In `power_cut` on 12
  and 17, at 12 s, 9.5 to 9.9 s were saved, the call kept; the check holds
  the saved length to within the sync of where the cut came. One more sync
  comes as soon as the encoder ends before the call does, not only at the
  stop. The stop's sync and its close of the file are one step under the
  sync's own lock, and no sync comes after it: that early sync could land
  after the close, and count as failed a sync of a closed file (review
  round 2 of 1.13.5; read in the code, not seen in a run).
- **The recorder's names are put on the disk too.** A finished file is
  renamed - stopped early, a message, a call taken over from the answering
  machine - and a file's own sync does not carry a new name: "an explicit
  fsync() on a file descriptor for the directory is also needed" (fsync(2)),
  and f2fs follows POSIX by default (`fsync_mode=posix`). So the folder is
  synced after each rename (`Paths.syncNames`), and the greeting is written,
  synced, renamed and its name synced. Without it a message could come back
  under its old name after a cut, saved as an ordinary recording, greeting
  and all (inferred from the file system's design, not measured).
- **The app saves what reached the disk.** A file whose end never got there
  reads back as zeros, and each 12 of them as a packet of no bytes: 256 to
  273 at the end of the 17 emulator's file. An Opus packet is at least one
  byte (RFC 6716, 3.4 [R1]), and scrcpy's own reader of this format refuses
  a length of 0, so the app skips them and writes none into the recording
  (`AudioStream`, `OpusOggWriter`). Up to 1.13.4 they went into the
  recording as they came: ffmpeg calls such a recording invalid, though
  Android's decoder steps over them. The decoder's input passes over them
  too, in recordings saved before: in the block model (below) Android
  refuses to be handed one.
- **Nor a packet no decoder takes.** A torn file's stale bytes can read as a
  record of a plausible length before the tear is seen. Every packet is held
  to RFC 6716 3.4's rules, [R1] to [R7] (`OpusPackets.problem`), and one
  that breaks them is not written and is said: at one breaking [R2] to [R7]
  Android's Opus decoder stops the whole recording (`C2SoftOpusDec`), so the
  waveform, the silence check and Share would all lose it ([R1]'s empty one
  it steps over, measured above). No encoder writes one.
- **A file torn mid-packet** - a length no recorder writes - is saved up to
  its last whole packet when the whole file arrived; one torn at its very
  first record is an empty recording. A transfer cut short is still fetched
  again, as before.
- **The recorder writes no empty packet itself:** an encoder buffer with
  nothing in it is skipped (`Streamer`, a change to scrcpy's of this
  release's).

Other recorders do less here: BCR syncs once, as a recording ends, and leaves
a torn file as it is; ShizuCallRecorder and CallVault sync nothing (read
2026-12-01). What a sync every 5 s costs on a phone is read from the
recorder's log line above. The stop's sync and the names' run under the
lock a next call's start waits on, and on f2fs a folder's fsync is a
checkpoint of the whole file system (`fs/f2fs/file.c`, android15-6.6): not
measured - the emulators' `/data` is ext4 - so the recorder logs how long
each took, the stop's in the longest sync of that line, the names' in a line
of their own.

## Recording, and being asked

Automatic mode records every call from the moment it goes off-hook, but for
any that [*Whose calls to record*](#whose-calls-to-record) leaves out, and for
phone calls with [*Phone calls*](#phone-calls-left-to-the-phone) off. Ask-first
mode records **nothing** until you tap Record on the start-of-call notification,
so a declined call is never written to disk — the setting means what it says,
and the cost is the few seconds before the tap. Until the call ends, the call's
own notification has Record as well, since 1.8: *Not now* answers the question,
not the call, and a banner swiped away or gone by itself is no answer at all.
Its Record carries a ticket of its own (`RecordPrompt.keepRecord`), as the one
the question carried is spent by *Not now* - what kept a copy of that
notification no longer starts one (GHSA-hf4v-7hwh-hx7w). A Record that did not
take, the recorder down, leaves it there too, to be tapped again. From Android
14 the user can swipe the call's own notification away as well, on an unlocked
phone ("Changes to how users experience non-dismissible notifications",
Android 14's behaviour changes), and Record with it; it is not put back against
them. JemRec switched off mid-call takes the question and its ticket down
(`CallMonitorService.stop`): no end of that call comes to do it. Any app can
end the service of a call being asked about (`stopService`, the service being
exported): the button goes with it, and after *Not now* that Record - no
recording, and no call recorded unasked.

The ticket is stored, and the call's end takes it. An end the app never hears
leaves it: the recorder gone before saying so, or its wake refused (Battery
Restricted), with the service stopped by Android before its own watch sees the
call over. The next call the app is told of drops it as it begins, unless it
asks a question of its own (1.24): a call taken from the answering machine with
*Phone calls* off, neither recorded nor asked about, offered the old one's
Record (the 12 and 13 AVDs, 2026-12-23). A phone call with *Phone calls* off is
not told of, so till then that question stays in the shade, and its Record
records the call that is up: a tap of the user's own.

The question vibrates, with no sound. That is JemRec's own vibration, since 1.8
(`RecordPrompt.vibrateInACall`): Android drops every notification's while
telephony is not idle (`NotificationAttentionHelper.disableNotificationEffects`,
"callState"). On the Honor (MagicOS 11, Android 17) a question posted 0.3 s
after an answer left nothing of JemRec's in the vibrator's log, which lists
other apps' notifications outside a call (2026-11-24). It is as the question's
channel has it, and a notification's vibration to Android, so silent mode, the
notifications' vibration strength and Do Not Disturb hold. A messenger's call
may go through Telecom, as Google Meet's do, and telephony is then off-hook as
in a phone call ([Google Meet](#google-meet-and-other-apps-calls-through-telecom));
where it does not, Android vibrates for the channel too - not for a question
with [the button](#the-button-over-calls) up - and the later takes over from
the other (read, not measured). A tap on the question opens its
window (`RecordPromptActivity`), and leaves the question in the shade.

Recordings are Opus in an Ogg container, in the phone's standard
`Recordings/JemRec` folder, where any file manager or music app can open them.
You can point the app somewhere else.

**Two channels.** Every recording is stereo. A messenger call, and a phone call
that plays through the mixer (both below), have you on the left channel and the
other person on the right: JemRec takes the two sides from two sources and puts
them there itself. An ordinary phone call has what the phone's own audio driver
gives the call capture (`VOICE_CALL`, asked for in stereo). On the Honor
(MagicOS 11, Android 17) that is the two sides apart, you on the left: the left
was all zeros while the answering machine had the microphone muted
(2026-10-22); the 7 phone calls among the recordings checked on 2026-10-26 and
27 all had channels too different to be one mix copied twice (an eighth, an
answering-machine message, had its left silent, muted); and played on
the phone's two speakers, its owner's voice came from one and the other
person's from the other (2026-10-27). One call of ten checked on 2026-10-20
had nearly all its sound on one channel, both voices in it; why is not known.
On a Pixel with Android 17 both channels carry the same mix (reported in
[issue #20](https://github.com/jemcik/JemRec/issues/20), 2026-10-27, not
measured here). Splitting such a call would take two captures at once, the
call's uplink and downlink, which other recorders report working only on some
phones; it is not built. Played in JemRec, the two sides are heard in both
ears unless you choose otherwise, and the file keeps them apart either way:
[both sides in both ears](#both-sides-in-both-ears). A phone whose call
capture gives only your own voice in stereo can be switched to ask for it in
mono: [phone calls in mono](#phone-calls-in-mono).

A Quick Settings tile turns recording on and off without opening the app. It
is the same switch as the one in the app's header. A long press on it opens
JemRec, not App info: the main activity takes `ACTION_QS_TILE_PREFERENCES`, as
Android's Quick Settings tiles guide says (asked for in issue #37).

## Phone calls left to the phone

*Phone calls* in Settings, on unless switched off, is for a phone that records
phone calls itself, where JemRec kept each one twice
([#147](https://github.com/jemcik/JemRec/discussions/147), 1.24). Off, a phone
call is not recorded and not asked about, and the recorder tells the app
nothing of it; messenger calls, Google Meet's among them, go on as Automatic
recording says.

**The recorder decides, not the app.** The mode is one byte the app sends it
(0 off, 1 automatic, 2 ask first), and phone calls off is two more: 3 and 4,
the same two for messenger calls alone (`PhoneCallsSetting`,
`DaemonClient.currentMode`). One tested function turns the mode into what it
means for one call (`CallDecisions.forCall`), and all that decide about a call
go through it: its start, its end, and the answering machine's takeover. As
part of the mode it needs nothing new to reach the recorder, to be put right
when a send is lost ([settings kept in step](#settings-kept-in-step)), or to
pass to the next recorder after a restart of Android's framework. One from
before 1.24 refuses the two and keeps the mode it had; it answers with that
mode, which the app now reads, and is replaced at its next start.

So the call's audio is never opened, unless the answering machine takes it or a
question already up is answered Record. *Whose calls to record* set to nobody
was the way round before, and not as good: an outgoing call was recorded for a
moment before the rules were read, every call to its end with exact call
tracking off, each was asked about in Ask first, and the answering machine
answered no one. Two recorders on one call may each lose a side or the sound:
BCR's author expects it "to not work properly" ([BCR
#524](https://github.com/chenxiaolong/BCR/issues/524)), where one user has both
working on a Galaxy A52s. Not tried here. CallVault has had the same switch
since its 1.5.6 (2026-07-31, read 2026-12-22), and its code warns that the
missed-call check must know of it, or each call left alone is reported.

**When it takes effect.** From the next call, as the mode does. A recording
under way as it is switched off is finished and saved, and a question already
up still records at a tap: both were begun under the other rule. Switched off
while the phone rings, that call is not recorded.

**What the app hears.** From the recorder, nothing of such a call, so no
notification flashes for it. Exact call tracking, while on, still hears of it
from Android and notes its times, as of every phone call. The end is told only
where the app was told of the call: one asked about, or answered by the machine
(`CallDecisions.endWakes`). The machine, by its own switch, answers as before,
and a caller's message is kept. Taken over, the call is split there as in Ask
first, but with nothing asked: the app is told of the takeover alone, and the
call's notification says *Not recording this call*, *Phone calls are off in
Settings*. Switched off during a recorded call whose recorder is then lost, the
new recorder leaves the rest of that call to the phone, the notification stops
saying *Trying again*, and goes as the call does. A messenger switched off
during its own call is left alone the same way (`stillRecorded`), but for
Record, which goes: the new recorder does not see that app's call.

**Said where it could be forgotten.** The header, for a switch forgotten here
loses calls: *MSG ONLY* on Deck and Multitrack, *Messengers only* on Memo; with
no messenger on, *ANS ONLY* and *Messages only*; and with no answering machine
either, *Cannot record*, a tap on it opening the switch. The Calls tab reads
**Phone calls off**, from the history the missed-call check reads too
(`CoverageHistory.State.PHONE_CALLS_OFF`), so neither calls it missed. For a
call that began recorded automatically it goes by the switch as the call was
answered, or dialled: switched off during the talk the recording goes on, and
one lost then reads *Not recorded*, in red. One begun in Ask first reads as
that. *Whose calls to record* then decides only whom the answering machine
answers, as in Ask first. On Android 12 and 13, where no messenger's calls are
recorded, the switch is there all the same: hidden, a settings file could turn
it off with nothing to show it.

**The emulator check** is `phone_calls_off`.

## The button over calls

Ask first's question is a notification, and how long one stays in front is the
phone's. On stock Android it stays until it is answered, the full-screen intent
behind it holding it ([notifications off](#after-the-call-and-when-something-is-wrong));
on the Android 16 emulator in a call it was up at 75 s (2026-11-24). A user of a
Galaxy A17 (Android 16, One UI 8.5) found it "too small", gone too fast, and
hard to get back to. Not measured there: One UI's *Brief* pop-up style is the
likely reason, and whether a full-screen intent holds one is written nowhere.
ShizuCallRecorder met the same on a Xiaomi (its issue #68, July 2026), and
answered it as Cube ACR does, with a button over the call.

*Record button over calls* (`CallButton`), off until switched on, shown in
Settings only in Ask first, is that: a window of JemRec's own,
`TYPE_APPLICATION_OVERLAY`, as small as what it draws (`CallButtonWindow`). It
takes no focus, so the call's screen keeps its keys and Back, and every touch
outside it reaches what is under it. `FLAG_SHOW_WHEN_LOCKED` puts it over a
call's screen on a locked phone; the lock screen itself hides it
(`DisplayPolicy.shouldBeHiddenByKeyguard`), and so do screens that hide such
windows, Android's permission questions among them. Checked on the Android 12,
13, 16 and 17 emulators, shrunk build, unlocked and locked with a PIN
(`ask_button`, 2026-11-24). Android posts a note of its own, "displaying over
other apps", at its lowest importance while it is up.

- **The permission.** "Display over other apps" (`SYSTEM_ALERT_WINDOW`) is an
  app op nobody has until it is allowed. The switch has the recorder allow it,
  as the shell (the daemon's `Overlay`, as `Tracking` does exact call
  tracking's): Android's own page is, from Android 11, a list of every app to
  find this one in, and from Android 15 turns away an app whose installer it
  does not trust - a downloaded APK always, a store where the phone lists its
  own - until its restricted settings are allowed as well (AOSP
  `EnhancedConfirmationService.isPackageEcmGuarded`). Where the recorder does not - none
  up, an older one, a phone that refuses the shell - that page opens. Off takes
  it back; with no recorder to, it stays allowed and unused, and JemRec says so.
  Taken back on Android's page, it is never allowed again but by the switch,
  which stays on and says the button is not shown, until it is switched off -
  and which stays in Settings while it is on in automatic mode too, its
  permission still held. Start fresh has the recorder take it back, if one is up.
- **What it says.** *Record* and a cross, which is *Not now*; *Starting* from a
  Record until the recorder answers, *Recording* for three seconds from then,
  and gone - while it is up, whichever of the button, the question and the
  call's notification was tapped. A Record that did not take takes it down, and
  leaves Record in the notification. Switched off in Settings mid-call it goes
  at once: the permission taken back is at its default, and Android hides a
  window already up only where it is refused (`WindowState.updateAppOpsState`).
  A second call's question puts it up for that call, and the first's answer does
  not change it (`CallButton.next`).
- **One path.** Its taps carry the question's ticket to the same place the
  question's buttons go. A touch that passes through another app's window over
  it is not taken (`filterTouchesWhenObscured`).
- **Where.** At the right edge, a third of the way down until it is dragged, and
  then where it was left, as a share of the room there is, so it stays on a
  screen that turns, folds or splits. Mid-height, the first choice, covered the
  Speaker key of Android 12's phone app.
- **The question with it** has no banner and no full-screen intent: it vibrates,
  and waits in the shade with its *Record* and *Not now*. A banner of the
  ordinary few seconds came too at first; the two at once cluttered the call's
  screen (the Honor, 2026-11-25). It is on the one channel, posted as the child
  of a group whose summary is to do the alerting (`GROUP_ALERT_SUMMARY`), with
  no summary there - what AndroidX's `setSilent` does, and ShizuCallRecorder by
  it while it records - of which SystemUI shows no heads-up (AOSP,
  `NotificationInterruptStateProviderImpl.canAlertCommon` on 12 to 14,
  `CommonVisualInterruptionSuppressors` on 15 and 16). Not one on the Android
  12, 13, 16 and 17 emulators, unlocked and locked with a PIN (`ask_button`,
  shrunk build, 2026-11-25), nor on the Honor in real calls (debug build, the
  same day). A phone whose own SystemUI does not mind it shows the short banner.
  But for a phone asleep as it is asked - a call taken on a headset, the phone
  in a pocket - where the lock screen hides the button until something is over
  it: there the question's window opens, as it does without the button, and the
  button with it.
  On a lock screen lit and in front the question is in that screen's list (read,
  not produced: it takes the call's own screen not being there), and the button
  is there once the call's is.
- **Notifications off** do not stop Ask first while the button works: home and
  the header do not say it cannot ask.

The question's window opens over a call at a tap on the question and, without
the button, in one case seen: the power key with its banner up, which SystemUI turns into its full-screen
intent as the phone goes to sleep (`maybeEscalateHeadsUp`). On the Android 16
emulator in a locked call (2026-11-24) it filled the screen, the hang-up key
under it. Since 1.8 it is a dialog over the call's screen, and a tap outside it
closes it and answers nothing; it closes by itself once its question is answered
elsewhere or the call is over.

Android 14's first release does not let that one case through. Its SystemUI
sends the full-screen intent there without opting in to background starts,
which Android 14 asks of a sender, and Android blocks the start ("Without BAL
hardening this activity start would be allowed!"). The question stays posted,
to be answered from its notification. Seen on the Android 14 emulator, whose
image is UE1A.230829.050 (`ask_button`, 2026-11-30), with the overlay
permission taken back: JemRec itself may start a window from the background
only with it. Fixed in 14 QPR1 (AOSP commit 17f7c255, "Opt in systemui for
BAL", from android-14.0.0_r16); the same step opens the window on 15, 16 and
17. Nothing in the app can stand in: Android 14 lets the app that made the
intent through only by its own exemptions, and a broadcast that starts the
window instead is refused to apps targeting 12 or later
(`NotificationTrampolineCallback`).

## Quality and size

A recording takes about 12 MB an hour since 1.2, a fifth of what it did.
Settings → Saving → **Quality** has four choices, each with its size an hour:
Smallest, 24 kbps, about 9 MB - "the two sides of a call may blend into
one"; Standard, 32 kbps, about 12 MB, the default, for updates too; High,
64 kbps, about 29 MB; Highest, 128 kbps, about 58 MB, what every recording
was before - less the pages: with Android's muxer's page to every packet, the
same rate came to about 63 MB an hour (below). A choice is for calls recorded from then on: the recorder reads
the rate once, as a call's recording starts. Asked for in discussion #84.

- **Why 128 was too much.** It was scrcpy's default. The 101 recordings on
  the Honor (MagicOS 11, Android 17) averaged 139.9 kbps, 1.05 MB a minute,
  about 63 MB an hour (MediaStore's sizes and lengths, 2026-11-16). A call
  carries far less: on the phone network AMR-WB, 50 to 7000 Hz in at most
  23.85 kbps (GSMA IR.36), or EVS (GSMA's HD Voice+ asks at least 13.2 kbps
  for super-wideband, 24.4 for fullband); in a messenger, Opus at a few tens of
  kbps (WebRTC's default is 32 for fullband). RFC 6716 puts Opus's own sweet
  spots at 16-20 kbps for wideband speech and 28-40 for fullband.
- **A blind test.** On the Honor, 2026-11-16: about 45 s of a phone call, 45 s
  of a messenger call and 26 s of an answering-machine message, each encoded on
  the phone with its own Opus encoder at 24, 32, 48, 64 and 128 kbps, the
  letters shuffled and the key read only after the answers. Its owner heard no
  difference through the phone's speakers, nor through earbuds, but for one:
  the messenger call at 24 kbps "sounds in mono". That fits what libopus's
  source says its speech mode does - narrow the stereo when the share of bits
  for what both sides have in common falls below its minimum
  (`silk/stereo_LR_to_MS.c`, "reduce stereo width", read in 1.3.1) - though
  the encoder was not asked; below about 19 kbps it codes stereo as mono
  outright (`opus_encoder.c`). So 32 is the default, and 24 is offered saying
  what it costs.
- **What each choice came to** in that test, kbps for the phone call, the
  messenger call and the message - Opus gives quiet stretches fewer bits, so
  a recording is about this, not exactly: 24 → 18.2, 23.1, 17.0; 32 → 23.4,
  30.0, 21.6; 64 → 65.1, 65.1, 63.3; 128 → 129.4, 129.5, 125.2.
- **Fewer page headers.** Android's Ogg muxer (AOSP's `OggWriter`, behind
  `MediaMuxer`) ends a page after every packet: 20 ms of sound to a page, 50
  pages a second, each with a 27-byte header and its lacing - about 11 kbps,
  whatever the bitrate (read in its source; on the Honor, the pages read of a
  recording each 960 samples on from the last and about 350 bytes, 29 of them
  header). At 24 kbps that
  would be a third of the file. The copy that puts the
  [marks](#marks-inside-the-recording) into a recording now joins its audio
  pages about a second to a page (`OggPages`; RFC 7845 allows 255 packets to
  a page and sets no limit on how long one plays), every packet as it was.
  Every page is also given the position Ogg Opus means (RFC 7845, 4): where
  its last packet *ends*, in 48 kHz samples from the start, worked out from
  each packet's own first byte - and the last page is marked the stream's
  end. The muxer writes where that packet *starts*, and marks no page last
  (measured on the Android 12 and 17 emulators, 2026-11-17). RFC 7845 calls
  such a stream invalid - its first audio page at 0 with 960 samples on it -
  and libopusfile refuses to open it (`op_find_initial_pcm_offset`, read in
  its source, not run), so players built on it would have too; CoreAudio,
  AVFoundation, ffmpeg, Chromium and
  Android, all that had been tried, played it. And Android heard it wrong:
  its extractor stamped each page a packet early, and its decode **cut 312
  samples a channel, 6.5 ms, at the start of the second packet, 13.5 ms in** -
  through MediaExtractor and MediaCodec on the Android 17 emulator, a 34 s
  test call's sound jumped from 15456 to -334 there; with the positions
  written so, it decoded without the cut, 1701 × 960 - 312 samples a channel
  as RFC 7845 counts them, its start as libopus (ffmpeg) decoded it, and
  MediaPlayer gave it 20 ms more, its last packet. The same on the Android 12
  emulator, six calls in all (the debug build's `repage`). Through 1.1 this
  note read those 312 samples the other way - that joining the first page
  made Android play the pre-skip as sound; it was this cut, gone.
  The first audio page is still not joined: MediaPlayer and ExoPlayer landed
  on the same millisecond at five seeks either way, MediaStore gave the same
  length, and the file went from 9,490,960 to 8,773,057 bytes (the Honor,
  2026-11-16). In the test above the joined pages saved 10.5 to 10.6 kbps at
  every rate.
  A save retried without a work file - storage for one copy, not two - is
  written straight into place and keeps the muxer's pages, as it keeps no
  marks; their positions and last mark are written where they lie
  (`OggPages.mend`), each page its own length, and the file synced before
  the recorder's copy may go.
  **Recordings from before 1.2** get the same where they lie: each
  keep-alive run, every quarter hour or so, goes on through JemRec's own a
  minute at a time until it has been through every one once - once for each
  folder chosen in turn, and only with that folder there - passing over
  any already marked after a look at its last
  page (`OldRecordingPages`). Only Opus streams, only names JemRec gives,
  only files this install may write - after a reinstall, Android counts the
  old install's as nobody's, and those play as they did. Stopped part way, a
  file's positions still only go on.
- **Not offered.** Recording in mono: with Opus a bitrate sets the size, not
  the channels, so mono would make a file no smaller at the same rate, and the
  two sides, once mixed, never come apart again - the after-call check that
  finds a dead side needs them. Other formats: Android guarantees no MP3
  encoder,
  uncompressed stereo at 48 kHz is 11.5 MB a minute for a call that was lossy
  already, and Share's `.m4a` already reaches Apple's and Windows' players.
- **To the recorder.** The rate goes in the recorder's environment at its
  start (`JEMREC_QUALITY`) and as command `Z` on a change, the way the
  messenger apps and exact call tracking go; a value that is not a rate keeps
  the one there was. A recorder from before 1.2 hangs up on it and records at
  128 kbps until the app replaces it, at its next revive. *Copy a report* says
  the rate a call was recorded at.
- **Checked** by the emulator check `quality`: each of three rates chosen in
  Settings is the rate the recorder starts the next call at, a recorder
  started afterwards takes it from its environment, and the file has its
  first audio page alone, no other page more than a second of audio, each
  page's checksum good and its last position its length, to the second.

## Exact call tracking

The daemon starts at off-hook, and an outgoing call goes off-hook as it is
dialled - so its recording began with the ringing, and a call nobody answered
was saved as a recording of ringing. Android knows exactly when each call is
answered, but tells only the dialer and apps holding `MANAGE_ONGOING_CALLS`, a
permission no app can ask the user for. The shell can allow it, so the daemon
does, for JemRec alone, and Android then tells JemRec, as it happens, which
way each phone call went, when it was answered, and when it ended. With that:

- **A recording starts at the answer.** An outgoing call's ringing is cut, and
  a call nobody answered is not saved at all.
- **Call waiting gives one recording per call**, each from where it was
  answered; while one is on hold, its stretch goes to the other.
- **Whose calls to record decides before recording** - see below.
- **The end of a call reaches the app directly**, a second way to collect the
  recording beside the daemon's own.
- **Apps' own calls are told to the recorder** (1.13.5), which then needs no
  dump of Telecom's list to know whether one is in front of a phone call on
  the mixer - see [phone calls through the
  mixer](#phone-calls-that-play-through-the-mixer). They are counted only:
  JemRec keeps nothing of them.

Call tracking reads. The permission would let an app answer, hold and end
calls; JemRec's service answers and holds none, shows no screen, and ends one
call only: the answering machine's, when its recorder is lost mid-message
(1.2, `MessageHangUp`, below). (The
[answering machine](#the-answering-machine), when you switch it on, is the
recorder's doing, under the shell's own permissions: it answers, mutes and hangs
up the calls it takes messages on, and nothing else - but for that one hang-up,
its recorder gone.) It is on unless you
turn it off in Settings (*Exact call tracking*). Off, the daemon takes the
permission back and JemRec works exactly as it did before 0.14. The answering
machine answers on tracking's word, so it goes off with it: with the machine
on, the switch first asks *Turn off the answering machine too?* - until 0.19
it turned the machine off without a word (the user found it, 2026-10-24), and
until 0.30 it still did in the moment after the app opened, before the screen
had read the machine's setting - and the machine's row in Settings then says
it is off for want of tracking. JemRec keeps what Android said about the last 40 calls - when each began, was answered and
ended, which way it went, how far apart the phone's two clocks were during it
(below), and the number only with the call-log permission.

Measured on an Honor (MagicOS 11, Android 17): an outgoing call answered 3.6
seconds after dialling had 3.6 seconds of ringing at the start of its
recording. Allowing the permission for the app's package was not enough there;
Android bound nothing until it was allowed for the app's user ID, which is how
the daemon allows it. With tracking, on the same phone: an outgoing call that
rang for 45 seconds was saved as its 14 seconds of conversation, matching
Android's answer and end to a twentieth of a second; one nobody answered was
not saved; a number the rules left out was stopped a quarter of a second after
dialling and deleted; and all of it held after a restart. Call waiting has not
been tried on a phone yet.

**Where the call is in the recording.** The cut is made in time, and the
recording's packets were placed in it by counting - one every 20 ms from the
first. Over Wi-Fi Calling on a Pixel 11 Pro XL (Android 17) the capture gave
nothing while an outgoing call rang, so counting from the dialling put the
answer past the last packet: a call that rang for 32 seconds and lasted 20.5
was deleted as having no audio
([issue #40](https://github.com/jemcik/JemRec/issues/40)), and a call longer
than its ringing would have lost its start without a word. Each packet now
goes where its own time - which the recorder writes beside it - says it was
captured, wherever the capture lost more than half a second; Android's times
and the recorder's are on two clocks, which the app reads together during the
call. A recording of one call that the cut would still leave empty is saved
whole, ringing and all, rather than deleted. On the emulator, with the
recorder stopped for 1.4 seconds from its first moment, the call was saved to
within a hundredth of a second of Android's account (2026-10-24). On the
Pixel, with 0.21, the reporter's outgoing Wi-Fi call that rang about 33
seconds was saved whole from its answer, 52 seconds with speech from the first
second, and a second Wi-Fi call kept both voices (2026-10-26).

A packet's time is when its first sample was captured (1.13.2): the capture's
own clock gives a frame's capture time and its place among the frames it
made, and the encoder's count of samples leads each packet back to the chunk
it came from (`ChunkStamps`, `CaptureTimes` in the recorder). Before, it was
the time the packet left the encoder, scrcpy's way: audio the capture held in
its buffer through a stall came stamped as late as it was read, and a gap was
counted that much too long - 0.08 to 0.18 seconds on the Android 13 emulator,
where `ringing_gap` failed for it (2026-11-29). The messenger copy, whose
chunks are counted rather than read off a clock, keeps the encoder's time.

## Whose calls to record

Settings can narrow down which calls are recorded: your contacts - all, all
but some, only some, or none - and, separately, other numbers: ones not in
your contacts, and hidden ones. Nothing is narrowed until you choose.

It was *Whose calls to keep* until 1.17.1, a name from 0.12, when every call
was recorded and one left out was deleted as it ended. But *keep* is also the
bookmark's word, for a recording auto-delete never takes, and the row above
said *Record every call*: a user took it for a way past auto-delete, and the
calls it left out were never recorded
([#186](https://github.com/jemcik/JemRec/issues/186)). CallVault renamed its
own for not saying what it does (47bc2db7, 2026-11-03); ShizuCallRecorder,
BCR and Samsung's Phone all say *record* (read 2026-12-11). The switch above
it is *Automatic recording* since, and Memo's header says *Automatic*, where
both said *every call*.

With exact call tracking, JemRec knows who a call is with while it still rings
or is being dialled, and a call your choice leaves out is not recorded at all.
When that word comes only after the call has gone off-hook, the recorder stops
the recording it began and deletes it, and names the file in the end it sends
the app, so the app does not ask for it: until 1.13.2 it did, and found it
gone (the Android 17 AVD, 2026-11-29; nothing was lost).
With a second call already up, the shared recording is split instead, and only
the calls your choice keeps are saved.

Without it, who a call is with is known only once it has ended: the call-state
callback carries no number, by design. So every call is recorded, and as it
ends JemRec reads the call log: a call your choice leaves out is deleted from
the recorder there and then, before it is ever saved. Either way, if the
lookup fails, or the log has no entry for the call, the recording is kept - it
can be deleted later, and a lost one cannot be made again. A hidden number is
no failure: it is a number not in your contacts. This needs the call-log and contacts
permissions, to tell who a call was with.

Ask-first mode asks about every call, whoever it is with, and a call you tap
Record on is always kept: your choice decides there only whom the answering
machine answers, and both the row and its screen say so (1.17.1 - until then
the row could warn in red that no call would be kept, with each asked about).

One recording can hold two calls - call waiting - and the rules may leave
out one and keep the other. The call left out is noted in the ledger (the
missed-call check reads it) only as the kept part is safely saved, with the
part's own entry, or as an empty recording is dropped: the recording's own
call is noted at the file's start, which tells the next collection the file
was saved, so noted before the write, a save that failed - the recorder out
of reach, the app's process killed, a full phone - had its retry delete the
recorder's only copy and the kept call was lost. A save cut short after
publishing notes it as it finishes (the save journal carries it; 1.2's
capped review, reproduced in RecordingSaverTest).

## File names

- **Date and time**, the default - `20261020_165705_out.ogg`.
- **With the caller** - `20261020_165705_out_Priya Raman.ogg`.
- **With the phone number** - `20261020_165705_out_+447700900123.ogg`: the
  number even for a contact, for a program that sorts the files by who the
  call was with ([#71](https://github.com/jemcik/JemRec/issues/71)). That
  place in the name holds a number or nothing, never a name. It is written
  with its country code, read in the country the call log gives each call
  (`UA` on all 178 calls on the Honor, 2026-11-01) - else the one the phone's
  network or SIM is in - so `050 123 45 67` dialled and `+380501234567`
  ringing in are one number in the names; a short code such as `477` keeps its
  digits. A hidden number leaves the date, time and direction, and so does a
  code such as `*86`; `#31#` or `*31#` in front of a number, to hide or show
  caller ID for that call, is left out, and so is an extension dialled after a
  pause. A messenger call has no number: its name is the date, direction and
  app, and its caller is kept as for the date format.
- **For Honor's Phone app** - `Priya Raman@+447700900123_20261020165705.ogg`,
  or `+447700900123_20261020165705.ogg` for a caller with no name, in
  `Sounds/CallRecord`: the name and folder Honor's own recorder uses.
  Honor's Phone app then shows a play button on the call in its history.
  Offered only on a phone that has that app. Tested on an Honor: the time
  may be anywhere inside the call, the number has to be the call's, and the
  part before the `@` is not matched - but the Phone app reads it as a
  regular expression, to take the `_` out of it. Until 1.2 a caller with no
  name got the number there too, `+447700900123@...`: a pattern with a
  dangling `+`, which the Phone app fails on, reading no number, so those
  calls had no play button (the Honor, 2026-11-17: a real call and two
  copies had none, the same recording named with the number alone got one;
  the cause read in the Phone app's code, HnContacts 19.0.8.606). Now a
  name loses what a pattern gives a meaning to, and a caller with no name
  gets the number alone (`FileNames.honorWho`, `HonorNames`); a test reads
  every name JemRec makes the way the Phone app's code does. Recordings
  already in `Sounds/CallRecord` under a name the Phone app reads no number
  in - by that same reading of its code (`HonorPhoneApp`) - are renamed to
  the one 1.2 gives the same call, as the folder is read and while it is the
  folder recordings go to (`HonorRenames`); one it reads keeps its name,
  odd characters and all - in review, "Dr. Who" and "Mom (work)" were found
  renamed for nothing (2026-11-18). What JemRec remembers of each by name -
  kept, a message, which way the call went - goes with it, a name already
  taken is left as it is, and one restored from Recently deleted is put
  right at the next read.
  Honor's own Recorder app does not list them, though it plays one the Phone
  app hands it: its lists scan `Sounds` and `Sounds/CallRecord` and keep only
  names ending `.amr`, `.m4a` or `.wav` (`FileUtils.AUDIO_EXTENSIONS`, read in
  Recorder 17.0.2.705), so an `.ogg` is dropped before anything else is
  looked at - its log on the Honor, 2026-11-17, found 0 files in a folder
  holding 2; the `.nomedia`, Honor's recording databases and the names play
  no part, and the Phone app's play button goes straight to the file. Only an
  `.m4a` would be listed, and that is a second format, which 1.2 does not
  have (the user's decision): AAC holds speech worse than Opus at these
  rates, so the same sound would take about twice the size (the codecs'
  known behaviour, not measured here); everything that reads a recording -
  its tags, pages, waveform, the check of its two sides - reads Ogg Opus;
  and the Recorder deletes and renames what it lists, which JemRec would see
  only as recordings gone or renamed.

The caller and the number come from what Android gave exact call tracking,
or else from the call log as the call is saved - either way, only with the
call-log permission. Without it, or for a call neither knows, a recording is
named by date and time. A name is given once and never changed. If a file of
that name is already there, Android makes another, ` (1)` before the extension,
in the Recordings folder and in a folder you chose alike (the Android 12 and 17
emulators, 2026-11-06), and JemRec does the same in app storage. That is the
recording's name from then on: JemRec reads it back as it saves, and goes by it
for everything a name is kept for. Up to 0.28 it went on with the name it asked
for, so the marks landed on the other file. Such a name reads as the one asked
for: the same time and direction, and any caller in it; after a caller the
` (1)` stays, as it may be the caller's own. The one exception to "never
changed" is a recording restored onto a name taken meanwhile: in app storage it
gets a ` (1)`, what Android's providers do then was not measured, and a mark
kept only in the app stays with the old name.
Google's Phone app has no equivalent: it keeps its own recordings in a
database of its own, and nothing in it is open to another app.

## Messenger calls

WhatsApp, Telegram, Signal, Viber, imo, Messenger, Google Voice, Zoom,
WeChat, Jitsi Meet and Microsoft Teams calls can be recorded too, both sides,
each app switched on separately in Settings - and Google Meet's calls and
meetings, though Meet reaches the recorder another way (below). Nothing is
recorded from any of them until you do.

Each build of an app is an app of its own to Android, and has to be named in
the manifest's `<queries>` or Android 11 and later hide it from JemRec.
Telegram from telegram.org is `org.telegram.messenger.web`, and Settings called
it not installed until 1.0 ([#93](https://github.com/jemcik/JemRec/issues/93));
Telegram's source builds a beta as `org.telegram.messenger.beta` too
(`applicationIdSuffix` ".web" in `TMessagesProj_AppStandalone`, ".beta" in
`TMessagesProj_AppHockeyApp`, read 2026-11-14). Settings lists them as
*Telegram (telegram.org)* and *Telegram Beta*, beside the Play Store's
*Telegram*; everywhere else each is Telegram - the ask-first prompt, the
file's `_telegram` tag, and the reading of a caller's name, which drops a
notification text naming the app. A test (`PackageQueriesTest`) holds every
package JemRec looks for to the manifest's list. The recorder takes any
package it is sent.

**Android 14 or newer.** Copying another app's call audio takes
`CAPTURE_VOICE_COMMUNICATION_OUTPUT`, and stock Android gives the shell that
permission only from Android 14 (AOSP `packages/Shell/AndroidManifest.xml`: not
in 12, 12L or 13). Without it, Android's audio service refuses the copy
(`AudioService`), and its audio engine leaves call audio out of any copy made
without it (`AudioPolicyMix`). JemRec asks Android whether the shell holds the
permission rather than going by the version, so a build that grants it earlier
gets messenger calls; anywhere else, Settings says why there are none. 0.13
offered the switches on Android 12 and 13, where they recorded nothing.
Measured on emulators, 2026-10-20: on Android 12 and on Android 13, Android
refused the copy ("Audio capture for voice communication requires
CAPTURE_VOICE_COMMUNICATION_OUTPUT system permission"); on Android 17 it was
registered, and on the Honor (Android 17) the calls were recorded.

The daemon asks Android for a copy of every app's voice-call audio - an audio
policy, under the `CAPTURE_VOICE_COMMUNICATION_OUTPUT` permission the shell
already holds - while the call still plays in your ear. Your side comes from
the microphone, opened so that it never takes the microphone from the call app;
if Android ever reports the call app's own capture silenced while JemRec
records, JemRec drops its microphone at once. A call is the phone's audio in
"communication" mode with a switched-on app both playing call audio and
capturing - so a voice message played at the ear is not one. You are on the
left channel and the other person on the right, where a phone call's recording
has them on a phone that splits the two sides
([two channels](#recording-and-being-asked)), so the sides never swap with the
kind of call. Up to 0.24 a messenger call had them the other way
round, and recordings made then stay so. Measured on the Honor, 2026-10-27,
played on its speakers: a Telegram call recorded by 0.24.1 had its owner's
voice from the same speaker as the phone calls, and one recorded by 0.24 from
the other.

- **An app can refuse.** Android lets an app mark its audio as not capturable,
  and honours that whatever the recorder holds. JemRec does not try to get
  round it. AOSP checks it for every copy that leaves the call playing
  (`AudioPolicyMix`, loopback-render mixes), the kind a call recorder needs;
  only a copy that takes the sound away from the phone skips it.
  CallVault, ShizuCallRecorder and scrcpy all leave it so (read 2026-11-28).
- **Not phone calls.** Android's call log has no messenger calls - Google
  Meet's are in it, and JemRec leaves them out (below) - so their recordings
  are in Recordings, marked with the app's icon, and not in the Calls tab.
  *Whose calls to record* does not apply to them: the app's switch is the rule.
- **Who called.** Only the app's own call notification says. *Show who
  called* reads it, with notification access, which Android grants to all
  notifications. JemRec keeps the caller's name, the time and whether the call
  rang first - from the call notifications of the apps switched on, for the
  last 60 call notifications (a repeat within two minutes not noted again),
  each with which app it came from - deleted when Show who called is turned
  off - and, once a recording is saved, its caller by the recording's file
  name (`name_callers`, with its other marks: the newest 2000). A caller there
  for a name that says no app is a messenger recording you renamed ([whose file
  it is](#whose-file-it-is)).
- **Speakerphone.** Your side is the microphone, without the call app's echo
  cancellation, so on speakerphone the other person is on your side too.
  Where it comes within about a sixth of a second of their side, as on the
  phones measured, it is brought down well under their own side, and your
  raise lifts it to about 14 dB under it, 12.8 at worst; much later, it is
  left about as it came (1.18.2, [their voice in your
  microphone](#their-voice-in-your-microphone)). Their first 4 to 5.5
  seconds of talk, and as many after the call's route moves, come as they
  are, and their next 1.5 to 4.5 seconds after its volume moves.
- **A quiet side raised.** Where the phone gives your side quietly, the
  recorder raises it (1.18, [your side's level](#your-sides-level)), and
  brings the other side down to meet it where theirs is much louder (1.18.1,
  [the other side's level](#the-other-sides-level)).

Tested on an Honor (MagicOS 11, Android 17) with Viber, Telegram and WhatsApp,
both directions: both sides recorded, the caller named, and the other person
heard the call throughout; and with Google Meet, calls both ways and a meeting
(below). Signal takes the same path and has not been tested yet; nor have imo,
Messenger, Zoom, WeChat, Jitsi Meet and Microsoft Teams, read from their code
(below). Google Voice was tested by a user on a Pixel (#95).

## Messenger apps read from their code

imo, Messenger, Google Voice, Zoom and WeChat came in 1.12, asked for by their
users ([#151](https://github.com/jemcik/JemRec/discussions/151),
[#135](https://github.com/jemcik/JemRec/discussions/135),
[#95](https://github.com/jemcik/JemRec/discussions/95),
[#99](https://github.com/jemcik/JemRec/discussions/99); WeChat outside GitHub).
None was installed on the Honor or the release AVDs: each was read from its own
APK on 2026-11-28 - imo, imo HD, imo Lite, Zoom and WeChat from the developers'
own downloads, Messenger and Google Voice from APKMirror, each signature checked
and the two from APKMirror matched to its SHA-256 - with the SDK's `aapt2`,
`dexdump` and `apksigner`, jadx 1.5.7 and `llvm-nm`. Looked for: what the
recorder's rule needs - communication mode, the app playing
`USAGE_VOICE_COMMUNICATION` and capturing - and any `ALLOW_CAPTURE_BY_NONE`.

- **imo** 2026.10, and **imo HD**, the same build: a self-managed
  `ConnectionService` and Jetpack's core-telecom, so a call may go through
  Telecom as Meet's do; communication mode during calls, except on one model
  on its list ("Pixel 3"); the call on the voice-call stream - but on the media
  stream with a Bluetooth media device connected and not the headset's call
  channel (`ji7.c`, `kd3`); capture policy never NONE; Android's call
  notification with the caller.
- **imo Lite** 9.8: communication mode for calls; its native engine asks for
  the voice-call or the music stream (`MacawAudioStreamThread`), and when it
  asks for music is not in its Java.
- **Messenger** 588.1: Telecom's self-managed path, a fallback that sets the
  mode itself ("telecom fallback path"), and WebRTC's own
  `enableCommunicationMode`; both of its WebRTC players at voice-communication usage,
  which nothing in its dex changes; capture policy ALL. Its native code is
  packed (Superpack) and was not read. Another recorder's user said Messenger
  calls were recorded on a POCO with HyperOS (CallVault #80).
- **Google Voice** 2026.11.08: a self-managed `VoipConnectionService`;
  communication mode for calls; WebRTC at voice-communication usage; capture
  policy ALL. A user's own build (#95: a Pixel 11 Pro XL, Android 17) recorded
  incoming calls over Wi-Fi, both sides, with the caller's name; its tag,
  `gvoice`, is kept so those files read back.
- **Zoom** 7.2.5: a meeting plays on the voice-call stream in communication
  mode; *Original sound for musicians* keeps the phone in normal mode, so the
  call is never seen - where Zoom sets the mode itself: with its own Telecom
  path on, which its settings decide (`isEnableConnectionServce`), Android's
  call service sets the mode instead. Hence "may" in Settings. In a meeting it sets the whole app to
  `ALLOW_CAPTURE_BY_SYSTEM`, which the copy takes (`AudioPolicyMix` refuses
  only NONE for voice communication); its NONEs are on audio-focus requests,
  which play nothing.
- **WeChat** 8.0.80: communication mode for VoIP; the call's stream type comes
  from its native engine (Tencent's liteav). Its capture of the phone's own
  sound (`SystemLoopbackRecorder2`) sets the whole app to NONE and never back,
  and AOSP keeps an app's policy by uid until the app sets ALL again
  (`PlaybackActivityMonitor.setAllowedCapturePolicy`, read on main
  2026-11-28) - so afterwards its calls are recorded one-sided until the phone
  restarts. Only Tencent's streaming SDK starts it, from native code: which
  feature does was not read. Its call notification titles the contact, and a
  group call "Voice Call", which the name rule keeps as the caller.

Jitsi Meet ([#172](https://github.com/jemcik/JemRec/discussions/172)) and Microsoft
Teams ([#163](https://github.com/jemcik/JemRec/discussions/163)) came in 1.17, read
the same way on 2026-12-10 and not installed here either: Jitsi from its source
(jitsi-meet 7cf47c2), Teams from its APK (APKMirror's, its SHA-256 and
Microsoft's signature checked; llvm-objdump for the native engine).

- **Jitsi Meet** (`org.jitsi.meet`): a self-managed `ConnectionService`, on by
  default, in voice mode (`setAudioModeIsVoip`); where it is off, its own
  handler sets communication mode; WebRTC's own player at voice-communication
  usage; no capture policy set anywhere. Joined muted it may not open the
  microphone, and the recorder's rule, playing and capturing, then waits for
  the unmute. Its notification is a call's, titled "Ongoing meeting" or
  "Joining meeting" in English or Russian, which would be kept as the
  caller: no name is taken from it (`VoipApps.CallerIn.NOWHERE`).
- **Microsoft Teams** 1416/1.0.0.2026223202 (`com.microsoft.teams`): a
  self-managed `ConnectionService` in voice mode, and communication mode set
  by itself; its native engine plays a call on OpenSL ES's voice stream, or,
  where Microsoft's server says (`ECS_AudioDL_EnableAAudio`), on AAudio at
  voice-communication usage, shared. Nothing in it sets a capture policy but
  its media player. That server can also ask AAudio for low latency; the
  output that cannot be copied (MMAP), Android refuses while JemRec's copy is
  set up, and gives an ordinary one (AOSP `AudioPolicyMix`, "Rejecting
  MMAP_NOIRQ request", android14- to android16-release; read 2026-12-10).
  A call's notification is
  titled with the person or the meeting, over "Tap to return to the call":
  the title is the name, also where it has Teams in it ("Microsoft Teams
  Meeting"), but not "Teams" alone; the text is not (`CallerIn.TITLE`). Teams is often in a
  work profile alone; Android shows JemRec its own profile's apps, and Settings
  then lists none.

ShizuCallRecorder (0205f73) records any app's call Telecom knows - Teams'
came with no number and crashed it at every call until fixed (#95 there) -
and CallVault (1561721) every app's unless switched off; BCR records phone
calls only.

Settings says, under an app's switch, where its code shows a way a recording
can fail (`VoipApps.App.note`): imo's and imo HD's Bluetooth route, imo Lite's
music stream, Zoom's Original sound and WeChat's shared sound - reasons, not
"not tested" (the user's choice, 2026-11-28), as Material 3's list items carry
supporting text under the label (m3.material.io, Lists, read 2026-11-28).

**The app's own name in a notification.** A text naming the app is the app
talking about itself, not the caller. Up to 1.12 that was any text containing
the label, and imo's three letters would have dropped Simona, Timofey or
Dimon. Now (`VoipCallNotes.namesApp`) only a letter or digit of the label's own
script right against it makes it part of another word; punctuation and another
script still name the app ("WhatsApp-call", "Telegram's", "WeChat语音通话").
Not `BreakIterator`: the JVM's, which the tests run on, keeps "WhatsApp-call"
one word where Unicode's word rules split it (jshell, JDK 21, 2026-11-28).
A file from an app not on the list was labelled "Messenger" until 1.12, then
"Other app", so Meta's Messenger keeps its name; and a tag never leaves the
list, or its files would lose their app (`VoipTest.noTagEverLeaves`).

**A call not taken** (`NotTaken`, 1.12). The rule takes a call only as above,
and until 1.12 a call it missed left a line in the recorder's log alone, out
of any user's reach - CallVault's LINE on HyperOS 3 (#80) was answered the
same way, with a report of who played and who captured. Now a switched-on app
both capturing and playing anything, in any audio mode, for 3 s with no call
taken, is looked at once: what plays and captures, the mode, and which part of
the rule it missed - kept in memory and in `jemrec-nottaken.txt`, and added
to Copy a report after the last call. Not a voice message played at the ear
(nothing captured), one being recorded (nothing played), or an app dialling in
silence; and if the call is taken after all in the same stretch - a ringback
played as media, then the call - the look is dropped. The watch hears of
players and captures from Android (`registerAudioPlaybackCallback`,
`registerAudioRecordingCallback`), so an app that never sets the mode is seen
too; it polls only while a stretch waits out its 3 s. Measured on the Android
17 AVD with a stand-in under imo's name (2026-11-28): a call recorded as imo,
and one played as media and one that never set the mode each said in the
recorder's log and the report 3.0 s after its call came up.

**What plays, when Android's list is spoilt** (`WholeList`, 1.27). The watch, the
look above and the answering machine - which asks whether anyone is in a call
before it answers - all go by Android's list of players. On Android 13, and on 14
as first released, the audio service copies that list under one lock and changes it
under another (`PlaybackActivityMonitor`, AOSP 13.0.0_r1 to r83 and 14.0.0_r1;
right in 14's later updates, 14.0.0_r30 among them), so a sound that starts or
stops during the copy spoils it: an empty entry on 14, and on both, where the copy
throws inside the service, a list with nothing in it - no error reaches the caller.
An empty entry made the machine leave a call unanswered, and a ringing phone
starts and stops sounds; an empty list says nobody is in a call. An empty entry was
seen by itself once, on the 14 AVD (2026-12-25). Made to happen with two threads starting and
ending a thousand players a second for a minute (2026-12-26), in readings spoilt
of those made:

| Android | 12 | 13 | 14 | 15 | 16 | 17 |
|---|---|---|---|---|---|---|
| Before | 0 of 216,738 | 422 of 189,937 | 257 of 184,122 | 0 of 250,069 | 0 of 170,049 | 0 of 162,130 |
| Read by JemRec now | - | 0 of 157,450 | 0 of 178,747 | - | - | - |

So all of them read it through one function, which reads a spoilt list again, three
times in all. At more than twice the rate three in a row were spoilt on 13 for 55
of 23,527. The list of what records is copied under the right lock.

## Phone calls that play through the mixer

A phone call is normally carried by the modem, and the recorder hears it
through Android's call capture (`VOICE_CALL`). Some phones carry a Wi-Fi
Calling call like a messenger call instead: through Android's own mixer, with
the phone's audio in "communication" mode. The call capture then hears
nothing at all - and such a phone call is recorded the way a messenger call is
(above): the other person from a copy of the call's audio, you from the
microphone, never taking it from the call.

Measured on a Galaxy S23 (One UI, Android 16), 2026-10-24, over Wi-Fi Calling:
the call ran in "communication" mode from the dialling, its far side played by
the call stack as voice-communication audio. `VOICE_CALL` at 48 kHz stereo,
16 and 8 kHz mono, and the downlink and uplink on their own, all delivered
silence at the full rate for the whole call - 0.19.2 saved such calls as
silent recordings. The copy had the other person, the microphone her; the
call's own microphone was never silenced, and both people heard each other.
Recorded this way - the mode read as the call went off-hook, the packets
counted - an outgoing and an incoming call came out with both voices, each on
its own channel, to within 0.03 seconds of Android's account. The switch below,
and placing such a recording's packets by their stamps (exact call tracking,
above), came after those calls; with both, an outgoing Wi-Fi call on the S23
switched to the mixer once the mode answered, 0.37 seconds after off-hook, and
came out at 21.45 seconds for Android's 21.49, her voice on the left and the
other person's on the right.

So a phone call is recorded through the call capture from its first moment,
as always, while the recorder asks the audio mode on a thread of its own: if it
says "communication", on Android 14 or newer (the copy needs the same
permission as messenger calls), the recording switches to the mixer a few
milliseconds in. Any other mode - every phone call measured before, on the
Honor and the emulators - and nothing changes. The mode is never waited for:
while Telecom moves the phone into a call, Android answers it only once the
move is done - 0.87 seconds later for an incoming call on the Android 13
emulator, which a recording that waited lost from its start. The copy is armed
for that call alone, whether or not any messenger is switched on, and disarmed
when it ends - once no capture reads through it: each claims it as it starts
(since 0.31; a call flipping to the mixer, back and to it again could find it
disarmed under its new capture, and record that stretch silent on Wi-Fi
Calling - read from the code). You are on the left channel and the other person on the right,
as the call capture has them; on speakerphone the other person is on your side
too, and your side is raised where it comes quiet, the other side brought
down toward it where much louder, as with messenger calls
([your side's level](#your-sides-level),
[the other side's level](#the-other-sides-level)). The answering machine works on such
calls as well (above, in its own section).

**The mode is followed to the end of the call** (0.24). Up to 0.23 it was
read that once, and a call whose mode changed afterwards stayed where the first
answer put it: one that turned "communication" only after the off-hook, or was
handed over between mobile and Wi-Fi, lost the other person from then on. A
Galaxy M34 (Exynos, Android 16) recorded a Wi-Fi call with its owner's voice
alone ([issue #37](https://github.com/jemcik/JemRec/issues/37), 2026-10-26) -
not measured there, but it is what this would do on that phone: Samsung's
Exynos audio code turns a call capture outside the in-call mode into an
ordinary microphone capture (the open SLSI `audio_hw.c`, read 2026-10-27). Now
each change of mode that holds for half a second moves the recording: to the
mixer when it says "communication", back to the call capture when it says "in
call", nothing for any other. The new capture is started first and takes over
between two reads.

**Only on top of what 0.23 did.** A call that began on the mixer stays there as
0.23 kept it, and leaves it only for the modem's voice path, where the mixer
has nothing. A call that began on the call capture goes to the mixer only while
no app is in a call of its own through Telecom, and only while Telecom holds a
phone call. In the middle of a call, "communication" can also be another app's
call brought to the front over a phone call on hold - Telecom gives Google
Meet's that mode - and the mixer would record it with the phone call. Telecom
is asked app by app, whatever each plays: on a Galaxy S23, Samsung's Routines
and Viber played voice-call audio all through a Wi-Fi call with no call of their
own (2026-10-24), so what plays cannot tell. A call that went to the mixer this
way is asked again every second. Whatever Android will not answer, the call
stays as 0.23 recorded it.

**An app's call in front, not Telecom's yes alone** (1.13.4,
[issue #159](https://github.com/jemcik/JemRec/issues/159)). A Samsung on
Android 17 saved a Wi-Fi call as digital silence: the call started in mode 2,
turned "communication", and stayed on the call capture as "another app's
call", with only the SIM call in Telecom's list. Samsung's Wi-Fi calls start
that way:
- On a Galaxy S23 on One UI 9 (2026-12-01), Telecom set "in call" at the
  off-hook. It moved to "communication" at the answer of an outgoing call,
  13.5 s in, and 2.0 s after an incoming call's answer.
- Other recorders measured 0.28 to 0.7 s on Galaxy S25 Ultras and a Fold2
  (ShizuCallRecorder #136, CallVault #45).

The S23 changed this itself: in October, on Android 16, it started Wi-Fi calls
in "communication".

What kept the call off the mixer is one of Telecom's answers. `isInSelfManagedCall`
also counts calls still being set up, and a call Telecom never lists never
leaves that count: only `addCall` and `removeCall` take a call out
(`CallsManager`, Telecom's android15- and android17-release, read 2026-12-01).
Neither runs for an app's incoming call that fails to connect
(`onFailedIncomingCall` marks it ended and nothing more), or that Telecom
refuses before listing it (`notifyCreateConnectionFailed`: not permitted beside
another call, too many ringing, an emergency call up). On the Android 17 emulator, a stand-in
app's incoming call whose connection came after Telecom's 5 s left Telecom
saying yes for that app with nothing in its list. It still did at idle a minute
later, and after the app's next call had ended normally, until a restart. A
call the app refuses outright (`Connection.createFailedConnection`, as an app
refuses a call it cannot take) did the same on the Android 15, 16 and 17
emulators; Android 15's Telecom only notes a slow connection and waits for
it. From
then on, on Android 15 and later, every phone call that turned "communication"
after its start would have stayed on the call capture (Android 14 already read
the list).

So Telecom's no is still the answer, and the list is not read. Its yes, or a
refusal, is now only what its list of calls shows: an app's call in front of
the phone call.

**"In front", not any state.** Until 1.13.4 an app's call in any state counted,
as `isInSelfManagedCall` counts them. While a call is active or dialing,
Telecom's audio focus is that call's, held calls come next, and ringing calls
only after them (`CallAudioModeStateMachine.calculateProperStateFromArgs`).
So while the phone call is active or dialing, an app's call that only rings
over it, waits on hold or is ending does not hold the mode. Under the old rule it took a call put on the
mixer mid-call back to the silent capture at the next look, and kept it there
until the mode changed again.

A call being set up is not in the list yet, so it is read as none until it is
listed: a second later at most, at the next look, as on Android 14 since
1.13.3. The S23's list took 57 to 253 ms to read (6 to 15 ms on the
emulator). Copy a report names each app Telecom said yes for, and what its
list showed.

**Only a list read since the mode changed counts.** Each read is stamped as it
is asked for, and the capture and the answering machine take only one begun
at or after their mode's change. One begun before may still show an app's
call the user is just answering as ringing, so "none in front", against
Telecom's live yes: the greeting would be cut and played again in the user's
app call (the second review of 1.13.4).

**Where the list cannot tell.** This is a dump that fails, or one not read in
time.
- **The capture** waits up to 2.5 s for the list. Where it still cannot
  tell, the call stays where it is, and is looked at again a second later:
  - off the mixer, as 0.23 kept it, asked up to five times a second apart,
    as for a mixer that was refused;
  - on the mixer a change put it on, for as long as it is there.

  The first review of 1.13.4 found the other way round silences a call. With
  a stale yes every look at a call on the mixer reads the list, and one read
  that failed took the call to the call capture. Nothing looks again from
  there until the mode changes, and on a Samsung Wi-Fi call it stays
  "communication", so the rest of the call was silent. The second review
  found the same from the other side: a read that failed as the mode turned
  "communication" left the call on the call capture, never asked again.
  AudioService does the same with a mode owner it cannot judge yet, and
  looks again after a grace period (`MSG_CHECK_MODE_FOR_UID`).
- **The answering machine** waits only 100 ms, since it shares the call
  watch's thread. Then:
  - after Telecom's yes it takes an app's call for now, as 1.13.3 did on
    Android 15 and later, and looks again 0.4 s apart, up to three times,
    until the list has landed: a mode Android applied to the mixer is then
    acted on, or not, as the list shows;
  - after Telecom's refusal (Android 14) it counts the phone call's, as
    1.13.3 did.

  Waiting on the list and counting a late one as the phone call's, a
  WhatsApp or Meet call the user took over the greeting had the greeting cut
  and played again on the call-screening route in it, the microphone muted
  again (the same review).

**The cost of a stale yes.** Without exact call tracking, every look at a
call put on the mixer mid-call reads the list, once a second, until the phone
restarts: 57 to 94 ms of Telecom's own work on the S23 during its calls.
Telecom dumps without taking its lock (`TelecomServiceImpl.dump`,
`CallsManager.dump`), so its calls are not held up. The cost is CPU time, for
the length of such a call.

**The call tracker tells instead (1.13.5).** With exact call tracking on,
Telecom binds JemRec's call tracker for apps' own calls too
(`android.telecom.INCLUDE_SELF_MANAGED_CALLS`, as ShizuCallRecorder declares
it, and BCR since its #812 - its issue #804: without it Telecom logged
"doesn't support self-mgd calls" and bound nothing for a VoIP call): the
calls of its list,
added and removed where the list adds and removes them (`CallsManager.addCall`,
`removeCall`). From Android 14, where the recorder asks (before it never does),
while any call is up the app tells a recorder whose pong says `app-calls`,
over the authenticated loopback, how many apps' calls are in front by the
list's own rule, how many ring and how many there are - each second, at each
change, and right after each change of the audio mode (`AppCalls`). A
recorder that does not answer - down while it is started again mid-call - is
asked again the next second; one whose pong has no `app-calls`, or that turns
a picture away, half a minute on (until the full run of 2026-12-02 a recorder
down counted as one turning it away: half a minute of the list after each
revive, and a warning). Each
picture is made on the app's main thread, behind the call states Telecom has
sent there, and stamped with `SystemClock.elapsedRealtime`, the recorder's
clock too. The recorder takes it in place of the list (`AppCallPicture`):
- only a picture made at or after the mode's change, waited for within the
  list's own wait, and only while pictures keep coming - with none for 2.5 s
  the list at once, as without tracking, also at a later look at the same
  change (the first review of 1.13.5);
- not where an app's call rings and none is in front: Telecom shows an in-call
  service an ANSWERED call as RINGING (`ParcelableCallUtils`), and the list,
  which names ANSWERED, counts it in front - there the list is read;
- not where an app's calls may be kept from the tracker, which the recorder
  reads from Telecom's accounts first - those Telecom said yes for, every
  account where it would not say (Android 14): an account of another user or
  profile (a work profile's WhatsApp; Telecom gives an in-call service only
  its own user's calls, `InCallController`), one whose
  `EXTRA_ADD_SELF_MANAGED_CALLS_TO_INCALLSERVICE` is false, one that could
  not be read, or none read at all. There the list, and Copy a report says
  why after its answer.

Copy a report then says "the call tracker shows" where it said "its list
shows". The app's own calls go to `AppCalls` alone: never counted, logged,
ruled or answered as phone calls. `app_call_not_listed` answers a stale yes
three ways: the tracker's with tracking on - its report holding no list - the
list's with the stand-in's account kept from trackers, and the list's with
tracking off; a ringing app's call is still the list's (`app_call_ringing`).

What the picture does not cover, read in AOSP and not produced: a call
handed over to an app's account (`Call.handoverTo`) is never shown to in-call
services - Telecom sets the visibility of self-managed calls only where they
are made, not for a handover's - so the picture misses it where the list has
it. Not measured: what a picture a second costs on a phone, and what apps do
with Telecom's word that a service other than their own now follows their
call (`Connection.onTrackedByNonUiService`), which every app's call gets
while the tracker is bound - as with ShizuCallRecorder's and BCR's trackers,
whose issues hold no report of it.

Android 14 lets only the system ask Telecom whether a package is in a call of
its own (`isInSelfManagedCall` in AOSP's `TelecomServiceImpl`,
android14-release: "Only the system can call this API"); from 15 the shell's
`READ_PRIVILEGED_PHONE_STATE` will do. There, with exact call tracking off
or where the call tracker's picture cannot answer (above), the recorder reads
Telecom's list of its calls in `dumpsys telecom`, where an app's own call is marked
self-managed (`prop=[ self_mng]`, Telecom's mark for `PROPERTY_SELF_MANAGED`) -
most of what Telecom itself answers from: an app's call still being set up is
not listed yet, and is read a second later at most. The dump is read on a
thread of its own and capped at 2 s; the answering machine, on the thread the
call watch shares, waits for it at most 100 ms and otherwise takes the last
answer (8 to 13 ms each on the 14 emulator, a call up or not). A list it cannot
read, or one with no marks printed, leaves the call as 0.23 recorded it. Before 1.13.3 the refusal itself did, so on
Android 14 a call turned "communication" mid-call stayed on the call capture:
found by the first run of the checks on the Android 14 emulator (2026-11-30),
where a stand-in app call over a held phone call was marked so, and the phone
call alone was not.

On the Android 17 emulator (2026-10-27), with a stand-in call taking the mode
from a phone call for five seconds and playing a tone: the recording went to
the mixer 0.6 seconds after the change, the tone at -13 dB in its copy, and
back to the call capture half a second after the mode was - saved as 10.96
seconds for Android's 10.97. The copy there was armed after the tone's player
had started, and still had it: Android re-routes the players already playing
when a policy is registered. And with a stand-in app call of the debug build
placed over a phone call being recorded, as a Meet call taken with the phone
call on hold, the recording stayed on the call capture each time, half a second
after the mode changed - also when the stand-in could not make a sound. Both
held on the Android 15 and 16 emulators too (16 is what the Galaxy M34 runs),
where Telecom answered the shell the same way.

Not known yet: which other phones carry Wi-Fi Calling this way.

Only a phone call goes this way: a call Telecom holds as the phone's own.
Google Meet's calls are in "communication" mode too, and up to 0.21 they were
recorded through here as phone calls (next).

## Your side's level

In a messenger call, and in a phone call that plays through the mixer, your
side is the microphone as the recorder opens it (`MediaRecorder.AudioSource.MIC`),
and how loud it comes is the phone's choice. The call app's own capture is
`VOICE_COMMUNICATION`, which Android documents as one that "will for instance
take advantage of echo cancellation or automatic gain control if available"
(developer.android.com, `MediaRecorder.AudioSource`): the other person hears
your voice levelled, and the copy of their side comes levelled by their phone
and the app. Up to 1.17 the recorder put your side in the file as it came.

On a POCO F1 (custom ROM, Android 15,
[#198](https://github.com/jemcik/JemRec/issues/198)) the owner's voice was hard
to hear in WhatsApp, Telegram and Messenger calls, the other person loud: its
report had your side at -30.3 dB over a WhatsApp call on the speaker (3
seconds in, its one look), their side at -22.6 dB. The Honor did the opposite: counting in a WhatsApp
call (2026-12-12), its owner's voice came in at -23.1 dBFS at the ear and
-20.1 on the speaker - louder there, not quieter. What decides it is the
phone's audio path, not the distance to the mouth. Custom ROMs for the POCO
F1 build on LineageOS's Qualcomm driver for its chip (the reporter's ROM is
not named; `android_hardware_qcom_audio`, lineage-23.2-caf-sdm845, d5ad5c1,
`platform_get_input_snd_device`, read 2026-12-12): while a call holds
communication mode every capture, the recorder's too, goes to the call's
microphones, on the speaker the "back mic", with the level the ROM tunes it
to - read from the code, not measured on the phone.

So since 1.18 the recorder levels your side before the file is written
(`MicLevel`), every 20 ms block:

- **Your voice** is a block 10 dB over your side's noise floor and over -60
  dBFS, with a fifth of its power or more over 150 Hz (1.18.2): under that it
  is a rumble - a table, wind, a hand on the phone. Of six recorded voices'
  blocks 0 to 0.3% fall under it, of a rumble's under 80 Hz 95 to 100%, with
  hiss 15 to 40 dB under it; a rumble reaching from 100 to 200 Hz is not told
  from a deep voice (2026-12-14). Taken by its level for a voice, a rumble
  alone brought their side down to -31 dBFS (a review's simulation). A mean
  frequency was tried first: hiss 40 dB under a 50 Hz rumble read it as 118
  Hz. The floor is the quietest block of the last 5 seconds, as noise
  trackers take it ("minimum statistics", Martin, 2001): speech has pauses,
  and their quiet is the noise. The blocks while the other person talks are
  left out, so it follows a noisier room within 5 seconds of their silence,
  not sooner: on the speaker the room's echo fills the gaps between your
  words, and a 2-second window took that for the noise rising in every
  sentence, the gain dropping with it (a review's simulation, 2026-12-12).
  WebRTC takes its noise floor over 5 seconds, never under 2: "A too small
  value may cause noise level overestimation" (`noise_level_estimator.cc`).
- **Your level** is your voice's mean power over the last 3 seconds of it, a
  sliding window: the short-term loudness of loudness meters (EBU Tech 3341: 3
  seconds, rectangular), here over your speech alone. A running mean keeps a
  loud stretch too long: on the Honor (2026-12-12) a whisper at -40 to -55
  dBFS after a normal "hello" at -20 was raised by +3.1 dB at most over the 15
  seconds of it. A mean in dB, which WebRTC takes
  (`speech_level_estimator_impl.cc`), sits under a voice's RMS without a
  speech detector to leave out its soft edges and breaths: it raised speech
  the Honor gives at -23 dBFS by +2 to +9 dB (a review's simulation). In the
  window, a voice dropping from -20 to -45 dBFS is raised by +14.6 dB 6
  seconds on (simulated). On the Honor (2026-12-13) a whisper after counting
  aloud was raised by +9 dB about 8 seconds in and reached the +18 dB cap
  about 13 seconds in: its words were short, and only speech fills the window.
  No block counts as more than 10 dB over the median of your last second of
  speech: a cough or a knock is no measure of your voice, while a voice that
  really changed is followed within half a second, as the median turns
  (1.18.2; up to 1.18.1 the cap was 10 dB over the level itself, which held
  back the level of a voice back from a whisper for seconds). Nothing is
  raised before half a second of it, and in that half second no block counts
  as more than 10 dB over its median one, so the thump of the phone set down
  as the call goes to the speaker is no measure either. Counted whole, a cough
  held a voice at -40 dBFS at +3.7 dB for 3 seconds of speech and a thump at
  +4.8 dB 4 seconds on, against about +15.7 (simulated). WebRTC takes its
  level only from blocks its speech detector is sure of (`agc2_common.h`);
  with no detector here, the median stands in.
- **Back from a whisper** (1.18.2): the gain is never more than 3 dB over
  what your speech of the last half second asks - -25 dBFS less its level -
  so your normal voice after a whisper is not raised as one: the test's
  voice comes back at +12.9 dB by the end of its first 20 ms, +2.2 at 0.14
  seconds, 0.2 at 0.22 and none from 0.24, its peaks held by the limiter
  (`MicLevelTest`, 2026-12-14). Up to 1.18.1 it came out at -9.5 to
  -14 dBFS for its first second, and the gain was under 1 dB only 2.6 to 4.8
  seconds on (simulated); on the Honor (2026-12-13) numbers counted aloud
  after quiet sounds were raised by up to +7 dB, and still +1 dB 6 seconds
  on. A cough or a knock takes the raise away until it leaves that half
  second: back 0.8 seconds after the start of a knock of 0.1 or 0.3 seconds
  (simulated, 2026-12-14). WebRTC instead lets its gain fall at most 6 dB a
  second (`adaptive_digital_gain_controller.cc`) and holds the peaks with its
  limiter (`limiter.cc`).
- **The gain** brings your level to -25 dBFS: never down, at most +18 dB, and
  never so far that the noise between your words comes out over -50 dBFS. It
  rises by at most 6 dB a second as your level asks, and falls by up to 60.
- **While the other person talks** - their side over -50 dBFS - your raise
  drops within 2.5 ms to what keeps their voice in your microphone 14 dB under
  their side - all of it at the ear or on a headset, where little of them
  comes in, none on a loud speaker, once how loud they come in is learnt, and
  none before - and their voice in your microphone is brought down where it is
  shown to come in ([their voice in your
  microphone](#their-voice-in-your-microphone), 1.18.2; up to 1.18.1 the gain
  went back to 0 dB): their voice can reach your microphone in the same 20 ms
  as their copy. After they stop it stays there for 0.4 s, or 0.1 s if your
  microphone has gone quiet since, and comes back over 0.2 s. On the speaker
  their voice comes into your microphone and the room echoes it; without the
  call app's echo cancellation the recorder cannot take it out (with it, your
  own voice suffers: [the call-type
  microphone](#the-call-type-microphone-tried-and-not-taken)), and while it
  lasts your microphone is not quiet: this way it is not raised as yours.
  Where none of it comes in, a reply as quick as most - a tenth of a second
  after them (Stivers et al., PNAS 106(26), 2009, face to face) - is raised
  from near its start, where a fixed 0.4 s left its first half second as it
  came. Some phones bring it in at the ear too: CallVault, recording the same
  way, found a OnePlus's as loud as their copy, 60-76 ms after it
  (`EchoAligner.kt`, bcfab70, 2026-12-12); the hold lasts there as on the
  speaker, if their voice comes within 0.1 s of their copy. On the Honor's
  speaker (2026-12-13, WhatsApp's ringing tone, which comes in their copy) the
  sound reached the microphone 10-20 ms after their copy and was 40 dB down
  30-96 ms after it stopped; the gain stayed at 0 dB until 0.2-0.4 s after,
  and none of it was raised (1.18.1). One that comes later, as through a car
  kit, can bring a pause between their last words after their copy has
  stopped; where your kept raise cannot hold all of yours, that quiet ends the
  hold only once their voice has had time to come back - the delay learnt
  ([their voice in your microphone](#their-voice-in-your-microphone)) - and
  before it is learnt, in their first turn, their last word can be raised with
  yours, by up to 2 dB. Asking for the quiet at 0.1 s itself instead held a
  reply begun sooner - about half of them - until its first pause or 0.4 s.
  Their side as the recorder reads it can come after their voice reaches your
  microphone: the microphone paces the reads, and their copy may wait up to
  200 ms behind it. So what of it has come and waits counts too, and a reply
  is raised that much later - their side is that much later in the file too.
  While you both talk, yours is raised where it is heard over their voice in
  your microphone, and heard so after they stop, the hold is over (1.18.2); up
  to 1.18.1 yours was left as it came the whole time they talked.
- **No raised sample goes past -2 dBFS** (-1 up to 1.18.1): a loud sound gets
  less gain, brought down by the first sample that would pass it, and the cut
  gives way at 50 dB a second, as WebRTC's limiter's does (1 dB each 20 ms,
  `fixed_digital_level_estimator.cc`). The gain moves sample by sample, so a
  change does not click. -2 for the Opus encoder after it, as the whole
  recording's raise holds (below); by sample, not true peak, since finding the
  peaks between samples would delay your side against theirs.

A voice that comes in at -25 dBFS or louder is left sample for sample as it
was: the Honor's, 2 dB louder than that at the ear, is not touched. Nor is a
microphone that hears only its own noise: a steady noise never comes out
over -50 dBFS, so the app's check of a call's two sides still finds a dead
side dead. A noise that rises, as on walking out into a street, can come out
over it until the floor follows, within 5 seconds of the other person's
silence; one that swings by more
than 10 dB between your words is not told from a voice by its level.
The figures follow WebRTC's own gain control (AGC2's adaptive digital
controller: at most 6 dB a second up or down, its noise kept under -50
dBFS, a limiter after it; `api/audio/audio_processing.h`, read 2026-12-12),
which works after echo cancellation. Here the gain falls faster, so a noise
that rose is not raised over -50 dBFS for long; the raise held off while the
other person talks, and their voice in your microphone brought down, stand
in for the echo cancellation.
ShizuCallRecorder levels both sides of a call toward -22.3 dBFS by up to
+18 dB and turns a side down while the other talks
(`PcmVadDuckingProcessor`, its #132, 2026-10-20), holding that 400 ms after
they stop unless the side it turned down speaks; CallVault takes the
microphone as it comes, and its #86 (a Pixel, open) reports your voice much
quieter than the other person's and asks for a balance at playback or for
levelling; BCR declined a microphone gain setting (its #410).

- **Not in a call the answering machine answered.** You are not in it, and the
  machine reads that side as the phone gives it: its sounds and the test
  call's tone.
- **Learnt again** when the call moves to the speaker, the earpiece or a
  headset (looked at five times a second): your voice comes through another
  microphone, at another level, and the gain goes back to 0 dB over a block.
  Started again when the microphone is opened again or the capture made
  anew.
- **An app whose side never comes** (one that refuses the copy): with nothing
  to tell when they talk, their voice coming into your microphone is raised
  with yours. Copy a report says so.
- **Recordings from before 1.18** are as they were recorded.

*Copy a report* says how much your side was raised - "raised by up to +12.0
dB, +8.0 dB on average while you spoke; your voice came in at -36.0 dB, heard
alone for 41.2 s" - and the device the call was heard through each time it
changed: up to 1.17 the one look 3 seconds in said "earpiece" for a call put
on the speaker after it. How long your voice was heard alone says whether
there was much of it to measure: a copy of their side that is never quiet
leaves little.

`MicLevelTest` holds each rule, and each was broken by hand once to see a test
fail. The emulators have no sound (`-no-audio`), so `quiet_side` feeds the
recorder's microphone a voice at -40 dBFS through an audio policy's injector
(`MicFeedProbe`), in a phone call moved to the mixer: raised with the other
side silent, as it came with their tone playing.

## The call-type microphone, tried and not taken

Android's call-type microphone (`VOICE_COMMUNICATION`) comes with echo
cancellation where the phone has it, and ShizuCallRecorder records your side
of app calls from it (5753bdb, 2026-12-16). Compared with the plain one on the
Honor, 2026-12-19, in two WhatsApp calls, one at the ear and one on the
speaker: `VoipProbe` gave each microphone two turns of 30 seconds in each call.
The phone lay on a desk, a Mac beside it spoke as you, and the other person
counted aloud in another room. These are the microphones as they came, without
`MicLevel`:

| | Plain, ear | Call-type, ear | Plain, speaker | Call-type, speaker |
|---|---|---|---|---|
| Their voice in your side, dBFS | -27 | -94 to -96 | -16 to -19 | -62 to -67 |
| Your voice alone, dBFS | -26 to -27 | -36 | -27 to -28 | -33 |
| 20 ms blocks of your speech under -60 dBFS | none | 6-8% | none | 8% |

So it takes their voice out almost whole, and takes some of yours with it: 9
dB quieter at the ear and 6 on the speaker, with gaps of up to 60 and 80 ms.
Played back at one loudness, the speaker's call-type turn sounded "a bit
muffled sometimes" to the phone's owner and the plain one good; at the ear the
call-type one had no fault they named. The limits, set before the calls, were
6 dB quieter and 3 dB more cut while both talk. The first was missed at the
ear. The second measured nothing: the plain microphone's level while both talk
has their voice in it. Quiet can be raised, gaps cannot be filled, and
their voice in the plain microphone is already [brought
down](#their-voice-in-your-microphone), so your side stays the plain one. On
the speaker the plain microphone's second turn is in the table but not in the
differences: the counting in it was too loud for the script to be sure of the
Mac's words. Not measured: the two beside each other after `MicLevel`,
another phone, a phone held to the head, a headset.

What a later try needs to know:

- **The private mark must be off** (`setPrivacySensitive(false)`). Android
  sets it for this source, and of two private captures in a call the call
  app's wins: ours read all zeros on the Android 14 and 17 emulators with it
  on, and was live with it off. CallVault leaves it on, and its
  comment says the source is "zero-filled for the whole call"
  (`VoipCaptureSession.kt`, bcfab70).
- **It shares the call app's stream**, at the app's 16 kHz on the Honor. While
  ours was open, Android paused WhatsApp's own echo cancellation and noise
  suppression there and ran ours; WhatsApp's was back on in the plain turn
  after. Its microphone was never silenced, and the other person noticed no
  echo of themselves in either call.

## The other side's level

1.18 raised your side to -25 dBFS, and the reporter of
[#198](https://github.com/jemcik/JemRec/issues/198) answered that it was
still low (2026-12-13): an outgoing Messenger call on the POCO's speaker,
your side raised by +6.0 dB on average and +15.4 at most, your voice in at
-28.9 dB, while their side read -17.9 dB over the whole call. So your speech
came out at about -23 (inferred: the average raise added to the level it came
in at), and their speech was louder than -17.9 with the call's pauses left
out, and its ringing counts in that -17.9 too, at a level the report does not
give (inferred: the report gives the whole call's level). The +18 dB cap was
never reached: the target held the raise (inferred: +6.0 on average puts
speech near it; the +15.4 at most may have been the noise rule's). The Honor's own messenger calls come in loud too: 35 of them had
your side at a median of -18.6 dBFS and theirs at -17.4 (1.2's measures,
2026-11-16). Where the other side comes that loud, your side raised to -25
sits 5 to 10 dB under it (inferred, from one phone's medians and one report).

Raising yours further runs into its peaks. WebRTC's gain control aims a
voice's level 5 dB under full scale less a margin for its peaks, a margin it
keeps between 12 and 25 dB (`headroom_db` in its adaptive digital
controller; `kMinMarginDb` and `kMaxMarginDb` in its saturation protector).
A voice raised to -18 dBFS whose peaks sit more than 16 dB over its level
would have them pass the limiter's ceiling, where it cuts them, and would pump
(inferred).
Bringing their side down cannot clip. So since 1.18.1 the recorder does that
(`MicLevel.balance`), every 20 ms block of a call through the mixer, phone
calls and messenger calls alike:

- **Each side's level** is its mean power over its last 10 seconds of
  sound. Yours as your level counts it - your speech with their side quiet,
  past its first half second - and as it goes into the file, with the raise
  your level asks (1.18.2; up to 1.18.1 as it came). Theirs: each block over
  -50 dBFS as the file gets it - the mean of the copy's two channels - its
  first half second with no block counted over 10 dB above its median, so a
  click as the copy opens is not their level. After that no block of either
  side counts over 10 dB above the median of its own last second (1.18.2;
  up to 1.18.1 theirs above their 10-second level, yours above your
  3-second level): a 0.3-second bang at -2
  dBFS moves the cut under 1.5 dB, and a second of a shout at -2 dBFS
  counts, moving it 5.0 dB for its 10 seconds (`MicLevelBalanceTest`,
  2026-12-14). Ten seconds, not your level's three: this is a balance
  between two people, not a gain riding each phrase: their turns two at -16
  dBFS, then two at -22, move the cut by a quarter of a dB, where a 3 s
  window moves it by 6.5 (`MicLevelBalanceTest`, simulated).
- **Weighed for the ear** (1.18.2): both sides' power is K-weighted, as
  loudness meters weigh sound (ITU-R BS.1770-4: a +4 dB shelf over about
  1.5 kHz, then a high-pass near 38 Hz; the filters as libebur128 makes them
  for any rate, which at 48 kHz are BS.1770's own), for the measure only:
  nothing heard changes. A rumble on a speakerphone's microphone - a table,
  wind, handling - does not count as your voice: with a 30 Hz rumble at -29
  dBFS inside your words, your voice ends within 1.5 dB of theirs
  (`MicLevelBalanceTest`), and a rumble alone is not your voice at all
  (above). Up to 1.18.1 plain power counted it.
- **Gated** (1.18.2): each side's level is the mean of its blocks no more than
  10 dB under the mean of them all - BS.1770's relative gate, as integrated
  loudness leaves out quiet stretches; over its 400 ms blocks there, 20 ms
  here, so the quiet tails of words drop out too. Once their voice is there, a
  quiet ringing tone before the answer and the quiet tails of words drop out:
  after 20 seconds of a ring at -40 dBFS (1 s on, 3 off), their voice at -15
  is brought down 8.1 of its 9.3 dB 8 seconds after the answer and all of it
  12 seconds after, where 1.18.1 had 0.3 dB at 12 seconds and the whole only
  about half a minute on (`MicLevelBalanceTest`, 2026-12-14). WebRTC's level
  counts only frames its speech detector is sure of (`agc2_common.h`); with no
  detector here, the gate stands in. On both sides, so the same voice reads
  the same on each.
- **Where they are brought** is your side as it goes into the file, so where
  your raise falls short - held back by your noise (raised noise is kept
  under -50 dBFS), or +18 dB not enough - they follow you down; but never
  more than 6 dB under -25 dBFS, the level your side is raised to: their
  level is not brought under -31 dBFS. Balanced first, since a quiet file
  can be turned up and a lopsided one cannot, but not a whole call near
  silence for a voice that barely came in. Up to 1.18.1 they stopped at -25,
  and the two stayed apart.
- **How far:** up to 3 dB over that, their side is left as it came. From 3
  to 6 dB over, the cut grows twice as fast as the gap, so it never jumps;
  from 6 dB over, it is the whole gap; never more than 18 dB, the raise's
  own most, so a copy at -7 dBFS still meets a voice raised to -25 (1.18.2;
  up to 1.18.1 10 dB, the reporter's gap of 7 to 10 inferred from the
  report, which left a copy louder than -15 dBFS over you). It does not ask
  whether your side was raised: on the Honor, your voice at the ear at
  -23.1 dBFS, as the counting gave it, against a copy at -17.4 would be
  brought down about 5 dB (inferred from those two figures).
  ShizuCallRecorder brings a side down by up to 8 dB as it levels it, and
  7 dB more while the other side talks.
- **How fast:** at most 6 dB a second, as WebRTC's gain moves, sample by
  sample across each block. So at a call's start their side fades down
  over a second or two once both sides are known: in the reporter's call,
  simulated, 9.4 dB over 1.6 s. It holds where it is until 1.5 s of
  your speech is heard (your level's half-second warm-up, then a second)
  and a second of theirs. When your level is learnt anew - the call moved
  to the speaker, the earpiece or a headset, or the microphone opened again
  - it holds where it is until 1.5 s of your speech is heard again. With
  the microphone dropped and no capture made anew, it follows their level
  against your last. It is applied on every read, with your microphone or
  without, so their side never jumps as the microphone is dropped or opened
  again. At 0 dB their side is not touched, sample for sample; zeros stay
  zeros.
- **Their level is kept** when the call moves between the earpiece and the
  speaker; yours is learnt again. AOSP gives an output to a remote submix
  for a policy's mix fixed volume (`SwAudioOutputDescriptor::isFixedVolume`,
  "unit gain if rerouting to external policy", `AudioOutputDescriptor.cpp`,
  frameworks/av main, read in the code 2026-12-13), so their copy should not
  follow the call's volume. On the Honor (Android 17, a WhatsApp call at
  the ear, 2026-12-13) three steps of the call's volume down did not lower
  their copy, while their voice through the earpiece into your microphone
  fell about 2 dB. On the emulators a
  messenger stand-in's copy of a tone reads the same on 14 to 17; on 17 a
  phone call's copy of the same tone reads 2 to 3 dB louder, with sound at
  full scale in it that the tone does not have, its peaks at 0.0 dB (the
  emulator checks' logs, 2026-11-20 to 12-12): something added, not a gain.
- **A phone call moving between the call capture and the mixer** is
  balanced only on the mixer, as your side is raised only there (1.18): on
  the call capture both sides come as the modem's path gives them, already
  at other levels, so each move steps both (inferred).
- **A copy never quiet** - their noise over -50 dBFS throughout - leaves
  your voice never heard alone: nothing is learnt of it, and their side is
  left as it came. *Copy a report* says "no voice of yours heard with the
  other side quiet".
- **Recordings from before 1.18.1** are as they were recorded.

By these rules the reporter's call, simulated with your voice at -29 dBFS and
theirs at -15, comes out with both sides at about -25, and a call at the
Honor's two medians is left as it came (`MicLevelBalanceTest`). The costs:

- Where your microphone is quiet, the whole file is quieter: both sides at
  about -25 dBFS, near where broadcast puts a programme (-23 LUFS in EBU
  R128, roughly: another scale), and about 7 dB under the -18 LUFS asked of
  speech streamed online (AES TD1008, read through a web search); down to
  -31 where your raise falls short, and under that the two stand apart by
  as far as it fell short.
- A loud sound of theirs before a quieter voice - a loud ringing tone at
  -15 dBFS before their voice at -25 - holds their level high, and their
  voice brought down too far, until 10 seconds of their sound have passed:
  in a call of turns the cut was 6.1 dB 20 seconds after the answer, and
  gone 26 seconds after (`MicLevelBalanceTest`, 2026-12-14).

Their voice coming into your microphone on the speaker was not brought down
up to 1.18.1, and could end near their copy brought down, or over it: on
the Honor's speaker (a WhatsApp call, 2026-12-13) it came into your side
about 4 dB over their copy brought down, where at the ear it stayed about
6 dB under; the POCO's report had your side at -24.0 dB over the whole call,
its peak at 0.0. Since 1.18.2 it is brought down well under their side
([their voice in your microphone](#their-voice-in-your-microphone)).

Others: Auphonic's multitrack leveller brings every speaker to a similar
loudness, knowing who talks in which track (its own description, read
through a web search, 2026-12-13); ShizuCallRecorder brings both sides to
-22.3 dBFS block by block, up and down (`PcmVadDuckingProcessor`), which here
would change both sides on every phone, balanced ones too, and ride each
word; CallVault's #86 asks for a slider, or levelling, that would touch only
playback or a processed copy, leaving the recording as it was; here the cut
is in the only file, as the raise is, and a balance at playback a shared file
would not keep.

*Copy a report* says "Their side: brought down by up to 10.0 dB to meet
yours, 7.7 dB on average while they spoke; their voice came in at -15.0 dB,
your microphone at -24.1 dB while they spoke", or "not brought down"; where
the cut stopped short of your side, why: ", 18 dB at most", or ", never
under -31 dB for a voice of yours the raise could not bring up". Their
voice's figure counts every sound of their side, a ringing tone too; your
microphone's, every block while they spoke, your voice over theirs too.
`MicLevelBalanceTest` holds each rule, each broken by hand once to see a test
fail. `quiet_side` plays the stand-in call's tone, at -15 dBFS, after a few
seconds of the fed voice alone, and the report must say their side was
brought down by the gap; then the tone from the start, and the file's right
channel must come brought down by that cut.

## Their voice in your microphone

On the speaker the other person's voice comes back into your microphone, and
the room echoes it; with no echo canceller of the recorder's own it stays in
your side. Up to 1.18.1 it was left as it came, and on the Honor's speaker
(WhatsApp, 2026-12-13) it came into your side about 4 dB over their copy
brought down: they still sounded louder, and a listener with both channels
heard them twice. And your voice was left at 0 dB the whole time they
talked, so every word of yours over theirs stayed as quiet as it came. Since
1.18.2 the recorder brings that voice down while they talk, keeps your raise
as far as it can without lifting theirs, and raises yours in full where it
is heard over it (`MicLevel.level`). It tells your voice from theirs by how
far it stands over their copy, as echo cancellers tell double talk: Geigel's
detector takes the near side for speech where it is over the far side's peak
less a fixed loss, "usually 6 dB" (patent US6775653, which learns that
threshold instead; US5577097 learns the echo's loss where a fixed 6 dB is
"typically" assumed). Here the loss is learnt. Every 20 ms block:

- **Their copy's level for it** is its loudest of the last 150 ms, what of it
  has come and waits included, then falling 60 dB a second: their voice comes
  into your microphone up to 76 ms after their copy (CallVault's OnePlus
  earpiece, above), and the room's echo of it dies away after. Their voice 280
  ms late is still under it by the 9 dB asked of yours (below); 300 ms late,
  one block at the end of each word is not. Falling from each block's own
  level instead, their voice stepping down 16 dB, back 180 ms late, was raised
  4 dB (`MicLevelLeakTest`), and recorded speech 140 to 240 ms late in up to 7
  blocks of 857; held 250 ms, your reply inside their echo was raised 0.1
  seconds later (simulated, 2026-12-14). Falling 120 dB a second, their soft
  syllables taught a coupling of -7.1 dB against -6.0 to -6.6, and dropping at
  once, their voice 300 ms late was raised 4 dB (`MicLevelLeakTest`); 30 dB a
  second changed nothing measured: their voice raised in no block, the rest
  within 0.5 dB and 0.1 seconds (100 calls of recorded speech, 2026-12-14).
  Once the delay of their voice is learnt (next), their copy as it was that
  long before, a block either side, counts too.
- **The coupling** - how far under that their voice comes into your
  microphone - is learnt from their speech: the blocks their level counts
  (within 10 dB of it, not their words' tails), not a tone nor a sound held at
  one level (next), with sound in your microphone, and at each delay only
  where their copy that long before was within 3 dB of the loudest your
  microphone is read against, or over it. At each delay of their voice behind
  their copy, 0 to 300 ms in 20 ms steps, and ahead of it as read, up to 200
  ms, it is the median of your microphone less the louder of that loudest and
  their copy's block over their last 4 seconds of such talk; the coupling is
  the highest of the 26, once the longest delay has a second of it, and its
  delay is the learnt delay. Ahead, as the follow check pairs them: their copy
  waits to be read up to 200 ms (`Voip.Capture`), and your microphone then
  hears their voice before its copy is read. CallVault searches about the same
  span for its echo ("Search up to 250 ms; the reports measured 59 and 75 ms",
  `EchoAligner.kt`, bcfab70). One median over every block of their talk
  counted each phrase's first blocks, before a late echo has come, and learnt
  it low: recorded speech back 220 to 300 ms late was taken for yours over
  them and raised in up to 76 blocks of 857, by up to 7.7 dB, where 1.18.1
  raised none. Read against their copy's loudest of the last 150 ms, a soft
  syllable's echo after a loud one reads 7 to 23 dB low, most 13 to 17, and
  their level, its loud blocks capped near the soft ones' median, let such
  syllables past the 10 dB: their voice loud for 100 or 150 ms, then 15 or 18
  dB softer for 300 or 250 ms, was learnt 9 to 16 dB low, taken for yours over
  theirs and raised by up to 7.6 dB (`MicLevelLeakTest`, from the code
  review's probe, 2026-12-14). Held to 3 dB both ways, some delays never had
  their second of talk and nothing was learnt; one way, a block louder than
  that loudest - their voice back after its 150 ms hold - still teaches, read
  against itself: against that loudest alone, past its hold, a loud block
  followed by soft ones read up to 8 dB high, 300 ms late. With their copy
  read 100 to 200 ms after their voice, every block read against the loudest
  of what waits, the same soft syllables taught it up to 18 dB low (9 to 18
  from 140 ms late) and their voice was raised by up to 7.6 dB, until the
  delays ahead (review, simulated, 2026-12-14). The median, not lower: a 20th
  percentile took their voice for yours and raised it in up to 242 blocks of
  857, where their copy is read 100 ms after it. Over 4 seconds, so their
  voice coming back louder with nothing said - the phone laid on a table - is
  learnt within their next 2 to 4 seconds of talk. Simulated with recorded
  speech (2026-12-14: five macOS voices, the leak high-passed at 300 Hz as a
  phone's speaker gives it, with a room's echo, 15 to 400 ms after its copy or
  with its copy read 40 and 100 ms after it, 4 to 18 dB under it), it came
  within 1.3 dB over the leak put in from 15 to 140 ms (1.0 under to 0.0
  before the 3 dB rule), 0.3 to 1.5 dB over from 170 to 300 ms (0.5 under to
  1.2 over), and 0.0 to 1.3 over where its copy is read after it (3.7 to 0.8
  under). The 26 medians cost about 90 µs a block on a Mac, 127 in all: 0.64%
  of the block's 20 ms (2026-12-14).
- **A tone teaches nothing**: a block of their copy whose spectrum is as
  narrow as a ringing or dial tone's (its spread, the variance of the
  spectrum about its mean over the mean squared, under 0.3, measured on
  their copy low-passed at 2 kHz) is left out of the coupling and of the
  check below. Every ringing and dial tone measured stays under it at any
  level from -20 to -50 dBFS: 425 Hz 0.01, 440 and 480 Hz 0.16, 350 and 440
  Hz 0.18, 400 and 450 Hz 0.03, 400 Hz fully modulated 16.7 or 25 times a
  second 0.29 or 0.23, but for 0.30 at -50 dBFS in about one block in a
  thousand,
  and three tones 25 Hz apart 0.25 (0.30 at -60 dBFS);
  the tests' voice reads 0.65, and 0.9 to 4.6% of the blocks of five
  recorded voices that would teach (within 10 dB of their level) fall under
  0.3 and teach nothing (2026-12-14). Not low-passed, a
  tone's rounding to whole samples - white noise to 24 kHz, which the
  measure weighs more the higher it goes - read every one of those tones at
  -40 dBFS as no tone (425 Hz 0.43 to 0.57, 350 and 440 Hz 0.52 to 0.99,
  over 300 phases), and a quiet
  ringing tone, as on the POCO's call, taught their voice's level: raised by
  up to 7.7 dB after the answer (the docs review, 2026-12-14). Not every
  ring: the three-tone special information tone passes 0.3 in one block of
  its 0.82-second cycle at some alignments, and a 400 Hz tone switched on
  and off 16.7 or 25 times a second in up to all of its blocks, 61 to 85% on
  average, by where its edges cut the wave - to this rule those blocks are
  a voice's. A phone's speaker
  can give one frequency back 20 dB under its copy where it gives a voice
  back 10 under (a review's simulation, not measured); learnt from the
  tone, their voice after the answer was taken for yours and raised.
  WebRTC's echo canceller adapts no filter while the far end is that narrow
  ("Do not update the filter if the render is not sufficiently excited",
  `refined_filter_update_gain.cc`, `render_signal_analyzer.cc`).
- **Nor a sound held at one level, or dying away at one rate**: a block of
  their copy on a straight line in dB with its last four (each second
  difference within 0.3 dB), and the six blocks (120 ms) after one - a ring's
  notes, their decay, the step to the next note, a ringing or dial tone of one
  frequency, a long note of hold music. For the coupling it is judged when its
  line is seen, four blocks (80 ms) late, so the blocks that start a held run
  teach nothing either. All the blocks of a ring of four notes with harmonics
  (made up for the test; no messenger's ringback was measured), none of the
  tests' voice, and 2.0 to 18.5% of the blocks of five recorded voices that
  would teach (3.0 to 22.7% with the tone's, above); their voice learnt,
  followed and brought down as before, within 0.8 dB (2026-12-14). Such a ring
  is no tone by its spectrum, and a level held still reads the same at every
  delay: back 24 or 30 dB under its copy, it taught that, and their voice
  after the answer, back 8 dB under, was taken for yours over theirs and
  raised by up to 11.7 dB for 3.3 seconds, to 18 dB over their own side
  (`MicLevelLeakTest`). Held flat alone - each block within 0.3 dB of the last
  four - the ring's notes dying away 3 to 48 dB a second, or 0.25 to 1 dB
  apart, taught it again (up to 109 blocks raised); judged as each block came,
  each burst's first four blocks taught, and a ring of 60 seconds raised their
  voice in 40 blocks by up to 11.7 dB, notes rising over 20 or 40 ms in 11 to
  36 (the code reviews, simulated, 2026-12-14). The hangover of 6 blocks: with
  4, a 60-second ring of notes rising over 40 or 80 ms taught it again, 11.7
  dB raised; 5 is the least that held them. Not caught: a ring wavering 1 dB
  or more, a tremolo, and a long ring of notes rising over about 100 ms or
  more (125 ms over 10 seconds), which teach as a voice: their rise is neither
  held nor near a held stretch, and a hangover of 12 blocks held them to 120
  ms (150 over 10 seconds), not past. WebRTC's echo canceller has a hangover
  too, each on its own safe side: it calls a band stationary only once it has
  been so for `kHangoverBlocks` (`stationarity_estimator.cc`), where this one
  keeps a held verdict past the line; and what it calls stationary is a far
  end near its own noise.
- **Shown to be their voice**: your microphone must rise and fall with their
  copy - Pearson's r of the two blocks' levels over their last 12 seconds of
  talk, once 4 seconds of it are heard, at the best delay up to 140 ms either
  way, at least 0.5 - before anything is brought down. Talking through all of
  their talk, your voice is most of what the microphone hears while they talk
  and is learnt as the coupling; by levels alone it cannot be told from their
  voice coming back louder, and it held you down by up to 8 dB on a headset
  with no leak at all. Over 4 seconds from their first, at 0.4, your voice
  through theirs with no leak passed in about three quarters (34 or 35) of 48
  simulated calls, for up to about 22% of their talk; over 12 from 4, at 0.5,
  in none. With recorded speech (2026-12-14): your voice through all of
  theirs, with none of theirs in your microphone or theirs 14 dB under yours,
  r under 0.5 throughout, 0.34 at most at the end (96 calls). Their voice back
  up to 140 ms late, or with their copy read after it, followed in every call
  (r 0.61 to 0.96 at its median); 170 to 220 ms late in 50 of 60, 240 to 300
  ms late in 7 of 60, from 320 ms in none: each voice stops following
  somewhere from 190 to 260 ms. Delays out to 240 ms let your voice pass in 4
  of 48 calls, for up to a third of their talk. Until it follows, nothing is
  brought down: their first 4.1 to 5.5 seconds of talk where it comes back 4
  to 10 dB under its copy, at the call's start and after a route move; back 18
  dB under - already about 12 dB under their side as it comes, the duck asked
  about 2 dB - from their second turn (recorded speech, 2026-12-14).
- **Brought down** while they talk and you are not heard over them: by 14 dB
  and the cut on their side, less how far under their copy their voice comes -
  their voice 6 dB under its copy and their side cut 8 dB: 16 dB - from 0 to
  30 dB. Their voice in your side then sits about 14 dB under their copy's
  level as it goes into the file: with recorded speech, 12.8 to 13.8 dB under
  their side over their turns 15 to 140 ms late, 12.9 to 13.8 with their copy
  read after it, 6.0 to 14.1 where it follows 170 to 220 ms late, the least
  where it follows for only part of the call. Down as the hold closes, within
  2.5 ms of their copy; back over 0.2 s as it opens.
- **Your raise kept while they talk**, as far as what your microphone hears of
  them stays 14 dB under their side: the same sum read the other way, so at
  the ear or on a headset, where it hears little of them, your gain holds
  steady through their talk - once how loud their voice comes back is learnt:
  before, in their first 1.5 to 3 seconds of talk and as long after a move of
  the route, 1.5 to 4.5 seconds after one of the volume, it goes to 0 dB while
  they talk, as up to 1.18.1.
  Raised only on your words over theirs, it flipped word by word, 8.4 to 9.5
  times a second at a 35 dB coupling; kept, none, and your words in double
  talk raised by 11.5 dB on average, against 6.8 (recorded speech, review,
  2026-12-14). Their voice there is raised with yours to about 14 dB under
  their side, and no further: with their copy read after it, before the delays
  ahead, the coupling was learnt up to 2.4 dB low, and their voice raised by
  up to 1.9 dB in up to 281 blocks of 857; now in none (recorded speech,
  2026-12-14). Where the keep cannot hold the whole raise, a quiet in your
  microphone before their voice has had time to come back (the learnt delay)
  does not end the hold: it ended on such a quiet, and their voice back 280
  and 300 ms late was raised by up to 4.6 dB.
- **You heard over them**: your block 9 dB over their copy's level plus the
  coupling, a block at once: asked for two in a row, their voice was raised
  in no more blocks and your words over theirs lost one each; a knock in your
  room, one loud block, is held by the half-second ceiling on your raise
  (above). With 6 dB their voice was taken for yours and raised in up to 25
  blocks of 857 with their copy read 100 ms after it, and in 3 to 10 with it
  15 ms after or read 40 ms after (simulated, 2026-12-14). Then your whole
  raise, as if they were quiet, across the block; heard over their echo
  after they stop, the hold is over. Your level still learns only while they
  are quiet. Raised as when they are quiet in 90% or more of your words'
  blocks 10 dB over their voice in your microphone (`MicLevelLeakTest`'s
  voices). Recorded speech is less even: many of your words within about 20
  dB of it are brought down (the costs, below).
- **Learnt again** with your level, when the call moves to the speaker, the
  earpiece or a headset, or the microphone is opened again; and alone, when
  the call's volume moves (the route's look, five times a second, reads it
  too): their voice comes back louder or softer by as much, their copy not (a
  policy mix's output is at unit gain, above). Turned up 16 dB halfway through
  their turn and unsaid, their voice was taken for yours over theirs and
  raised by up to 7.6 dB in 123 blocks of that turn and their next two, 1.2 dB
  under their own side from their next turn, against 8.2 said; said, it is
  raised only until the look sees the move, up to 0.2 s later - in 9 blocks at
  most, by up to 7.6 dB - and their next 2 seconds of talk (1.5 to 4.5 with
  recorded speech) come as they are before it is brought down again, 13.6 dB
  under their side from the turn after (`MicLevelLeakTest`, 2026-12-14). Each
  route has an index of its own: after a route move, the next look's is the
  one the volume is read against. WebRTC tells its echo canceller of a playout
  volume change as an echo path change
  (`RuntimeSetting::CreatePlayoutVolumeChange`, webrtc:10608).

The costs:

- Where their voice comes into your microphone within about 20 dB of yours, or
  louder - a loud speaker, you far from the phone - your words over theirs
  cannot all be told from it, and many are brought down with it. With recorded
  speech (2026-12-14), of your words' blocks while they talk, breaking in: 7
  dB over it, up to all of them brought down, by up to 12 dB; 12 dB over it
  with their voice back 4 dB under its copy, a loud speaker, up to 90%, by up
  to 12 dB; 13 dB over it with their voice 10 dB under its copy, up to two
  thirds, by up to 6 dB, 2 on average; 18 dB over it, up to 25%. Talking
  through all of their talk: 7 dB over it, up to 64%, by up to 15 dB; 12 dB
  over it on a loud speaker, up to 42%, by up to 18 dB; 13 dB over it, up to
  20%; 18 dB over it, up to 9%. The coupling learnt to within a dB or two, not
  low, costs this: learnt low, before the 3 dB rule above, 13 dB over it lost
  up to half. A headset or an earpiece with little of their voice in it has
  little or nothing brought down. Grading the duck by how far a block stands
  over their voice, as WebRTC's suppressor grades its gain from an echo it
  leaves to one it takes out (`enr_transparent` to `enr_suppress`,
  `suppression_gain.cc`), kept more of your words 13 dB over it, 58% at least
  against 48 (on the code before that rule), but left their voice up to 4.6 dB
  louder where their copy is read after it, and 1.2 dB at other delays
  (simulated, 2026-12-14): not taken.
- Their first 4 to 5.5 seconds of talk on the speaker, at the call's start and
  after each move of the route, come as they are, and their next 1.5 to 4.5
  seconds after a move of the volume: nothing is brought down before their
  voice is shown to follow their copy and how loud it comes back is learnt. In
  their first turn, before its delay is learnt, their voice 280 to 300 ms late
  can be raised with yours by up to 2 dB for 60 ms at a word's end; waiting
  for it there would hold a quick reply of yours as it came.
- Their voice 240 ms or more after its copy - a long path through a car kit,
  say - is seldom shown to follow it, and is left as it came, as up to 1.18.1:
  simulated 240 to 320 ms late, from 12.5 dB under their side to 4.1 dB over
  it where not shown to follow, raised in 1 block of 857 at most. Past 320 ms
  its delay is not learnt, and your kept raise lifts it in up to 106 blocks of
  888, ending about the same against their side as it came. Nor ahead past 200
  ms, all that waits: their voice heard 240 to 300 ms before its copy is read,
  back 18 dB under, was raised in up to 523 blocks of 1421, back 4 or 10 dB
  under in 16 at most; 220 ms before, in none (five voices, simulated,
  2026-12-14).
- Their voice louder with nothing said - the phone laid on a table, a hand
  over it - is taken for yours over theirs until the coupling catches up,
  within their next 2 to 4 seconds of talk. So is a ring before the answer
  that wavers in level, a tremolo, or a long one of notes rising over about
  100 ms or more: it teaches as a voice (above).
- With no copy of their side (an app that refuses it), nothing tells when
  they talk, and their voice in your microphone is raised with yours, as up
  to 1.18.1; *Copy a report* says so.

Others: ShizuCallRecorder turns a side down by 7 dB while only the other
talks, and lets it back over 200 ms in double talk
(`PcmVadDuckingProcessor`); CallVault's answer to the same echo (#69, 2.4.9,
`EchoAligner.kt`, bcfab70) delays its clean copy to land on it in a mono mix,
"never makes the other person quieter" - here the two sides are apart, so on
the Honor's speaker, where it came back 4.4 ms after their copy, the echo is
the level problem; at its earpiece, 74 ms after, it was heard as an echo, and
their side is lined up with it as CallVault does (next); WebRTC's echo canceller (AEC3) takes the echo
out with a frequency-domain filter adapted every 4 ms block
(`adaptive_fir_filter.h`, `aec3_common.h`), not ported to the recorder.

*Copy a report* says "Their voice in your microphone: brought down by up to
18.0 dB, 14.7 dB on average while they spoke; your microphone 6.0 dB under
the loudest of their side while they spoke, rising and falling with it at r
0.91 (theirs from 0.50); you heard over them for 3.2 s", or "not brought
down", and under *Along the way* "the call's volume moved: how loud their
voice comes back learnt again" each time it did. A low r with your
microphone near their side says it was your voice over theirs.
`MicLevelLeakTest` holds each rule against a call of turns with their voice
back 0 to 12 dB under its copy, 20 to 300 ms after it or with their copy
read 40 ms after it, each rule broken by hand once to see a test fail.
`speaker_leak` (Android 14 and later) places its own phone call and moves it
to the mixer with the stand-in call, which plays a voice's spectrum, its
level swaying 1.5 dB each way ten times a second as a voice's does;
`MicFeedProbe` plays the same voice, without the sway, into the recorder's
microphone 6 dB under, both 6 dB softer every other two seconds of the
phone's clock, and the call's volume
is turned up and back down in the second stretch: the report must say it
was learnt near that, taken for their voice and brought down by 14 dB and
their cut less the coupling, and that the volume moved, and the file must
hold your side well under theirs. Then a second call, your voice loud
through all of theirs with none of theirs in the microphone: nothing brought
down, and your side as it came.

## Their side lined up with its echo

At the earpiece their voice comes back into your microphone too, and late:
on the Honor Magic 8 Pro (WhatsApp, 2026-12-15) 74.0 ms after their copy in
the file, upside down, steady through the call and across presses of the
volume, and 13 to 14 dB under their side as written once brought down
(above). On its speaker it came 4.4 ms after. Two copies of a voice 74 ms
apart are heard as an echo - listening, the user heard "significant echo",
then a hollowness - and the same call with that voice 10 dB further down
was still hollow; with their side moved 75 ms later, onto it, it sounded
better to them.
Since 1.18.2 the recorder moves their side onto their voice in your
microphone (`EchoLineUp`), as CallVault does for its mono mix (a OnePlus
earpiece 60 to 76 ms late, as loud as the copy; `server/echo`, bcfab70).
The file then holds their voice when you heard it, too.

- **Where it is** (`LagSearch`): GCC-PHAT (Knapp and Carter, 1976) between
  your microphone and their copy as captured, before any level moves them,
  each made mono at 16 kHz, over the last 2.048 s, once a second on a thread
  of its own: their cross-spectrum with each frequency brought to one, back
  to time. Your voice, not in their copy, is a low, flat floor there; a copy
  of theirs, one sharp peak at its lag, whatever its level. Lags 20 to 250
  ms after their copy are searched, and 20 to 200 ms before it - their copy
  read late, as it waits up to 200 ms (above). A peak counts where it stands
  8 times over the rest (CallVault's bar; 12.1 to 32.5 where it counted on
  the Honor's ear call) and over any copy within 20 ms, which is one voice
  with it, not an echo: on the Honor's speaker call 12 of 158 searches
  passed the bar at some far lag, 1 with this. CallVault has no such rule:
  its source notes a copy at about 0 ms, peak 0.47, "seen in a real call"
  (`EchoLagEstimator.kt`), not saying on which phone, and its line-up is
  marked verified on one OnePlus CPH2747 (its CHANGELOG, 2026-11-02). Where
  such a closer copy is the stronger, lining up a later one would put the
  stronger that far off, an echo of its own, so nothing moves here; on a
  phone whose 0 ms copy is the stronger and whose late one is still heard,
  that late echo stays. GCC-PHAT gives a peak its sign: on the Honor's
  earpiece it is negative, their voice upside down. A plain correlation
  read for its highest positive peak put it at 74.9 ms, a side peak 0.94 ms
  off.
- **When it moves**: once 4 of the last 5 searches with their side sounding
  find it within 1 ms of one another, and again where it is 1 ms or more
  off. CallVault asks 3 in a row; searches a second apart share a second of
  sound, so two talkers alike for a moment can give the same false lag twice
  running. With the Mac's own speech voices, one in their copy and another
  in your microphone, and no echo, 33 of 6039 searches found a lag in 36
  calls of 170 s with pauses between their turns, and 7 of 6048 in 36
  without, and none moved (2026-12-15); their voice back 74 ms late,
  each call was lined up 7.0 s into their talk on average, 7.6 at most; 40
  ms ahead, 9.0 s, 15 at most.
- **How**: a delay line on their side, or on yours where their voice comes
  before its copy, after the levels (`MicLevel`), so no level rule sees
  anything moved. A move repeats or skips the sound between the two delays:
  it is made once all of that, and the 20 ms around it, is under -36 dBFS -
  not only the last 20 ms, as CallVault waits for, which can still hold the
  end of their last word - and after 10 s with no such moment, faded across
  20 ms.
- A route change takes it back to none and learns it again, the lag being
  the route's: 74 ms at the ear, 4.4 on the speaker. So does the microphone
  opened again. A capture made anew drops it at once, not where quiet: the
  file has a seam there, and the last capture's end, held back by the
  delay, would come out first. A volume change keeps it.
- Their first seconds of talk come as they are. Replayed through it, the
  Honor's ear call was lined up 32.1 s in, after 13 s of their talk in all,
  by 74.0 ms, and moved once; its speaker call, and two recordings of the
  emulators' checks, never.
- A search that fails ends the searches for that recording, said once in
  the recorder's log and in the report. What was applied stays, but a change
  of route still takes it back to none: a lag kept from the earpiece would
  put their voice 74 ms off its copy on the speaker.
- Their voice back under 20 ms is not moved: 20 ms is CallVault's floor.
  Where two copies of a sound are heard apart runs from about 2 ms to 100 ms
  or more by the sound and the listener (the precedence effect; Litovsky et
  al., JASA 106(4), 1999); the Honor's speaker's 4.4 ms was heard as one
  voice. Nor is it taken out: an echo canceller (AEC3, above) is not ported.
- What it costs. Their side's last lag's worth - 74 ms on the Honor - is
  never written when the call, or the capture through the mixer, ends. With
  *Both sides in both ears* the two are played together, and their voice in
  your microphone, upside down, now lands on theirs: on the Honor's ear call
  lined up by hand, their voice alone came out 0.7 dB softer that way (the
  median of 969 blocks; 1.6 dB in a tenth of them), where as captured it
  came out with its echo (measured on the file, 2026-12-15). And the quiet a
  move waits for is a fixed -36 dBFS peak: where your microphone never falls
  under it - a loud room - a move of your side is made only after 10 s,
  faded, repeating or skipping up to 200 ms of sound once. WebRTC's NetEq
  judges quiet against the noise it measures, and stretches speech a pitch
  period at a time (`time_stretch.cc`); for one move per route, the fade is
  kept.

*Copy a report* says "Lined up: their side 74.0 ms later, onto their voice
in your microphone (upside down), first 32.1 s into the mixer's capture;
found in 129 of 149 searches, the last at 74.0 ms", "your side ... later"
where it came before its copy; "their side 74.0 ms later (upside down),
going to none, waiting for a quiet moment" - or going to another lag -
where a move was still waiting at the end, "nothing yet, their side to go
... ms later" where the first was, or "nothing now" where it came back to
none and a new one waits; "nothing now, the two as captured since the last
change of route or capture"; "nothing,
a lag found and settled on, then dropped by a change of route or capture
before a quiet moment"; "nothing, their voice found in your microphone 20
ms or more from their side, but not at one lag in 4 of 5 searches"; or
"nothing, their voice not found ..." - where nothing is applied, with what
the last search saw: its best lag, and the closest copy within 20 ms.
`LagSearchTest` and `EchoLineUpTest` hold each rule with a talker of
syllables at pitches of their own, each rule broken by hand once to see a
test fail. `ear_echo` (Android 14 and later) moves a phone call to the mixer
with the stand-in call playing such a talker, and `MicFeedProbe` plays the
same talker into the recorder's microphone 14 dB under it, 250 ms after the
stand-in plays it. Where that lands against their copy is the emulator's -
the same 150 ms came 51 ms after it on one boot of the Android 16 AVD and
200 ms before it on another - so the report is held to what came: lined up
20 to 250 ms later (200 before), its last search within 2 ms of that, the
move in the recorder's log (or settled on, the move waiting for quiet); or
nothing found where it can be: within 20 ms the closest copy over the rest,
or the best on the floor's edge, and in the second call also nothing
standing out, or standing out in a quarter of the searches or fewer, the
echo beyond the range: taken for noise crossing the recorder's own bar now
and then (3 of 29 searches, weak, on the Android 15 AVD, 2026-12-17), where
an echo in reach was found in 17 of 30 or more; or found in under half of
them, the last within 5 ms of an end of the range, the echo just past it
(201.6 ms before their copy, found in 8 of 29, on the Android 16 AVD,
2026-12-25). A second call is aimed at
the other side of their copy by the first's delay - which moved by up to 111 ms
from one call to the next of one boot - or, where the first moved nothing, 40 ms to
your side, in the middle of the 14 to 334 ms that delay was seen to be; and one call
at least must be lined up.

## A phone call's two sides

On the Honor a phone call's capture (`VOICE_CALL`) keeps the two sides apart,
you on the left and the other person on the right, and up to 1.18.1 they
went into the file as they came. In its six latest phone calls (2026-12-15,
measured with ffmpeg's `ebur128`) your side was 3.6 to 10.2 dB under theirs,
7.8 at the median: #198's complaint, on phone calls, which the levelling of
messenger calls never reached. BCR records the two sides apart where a phone
allows it and leaves the balance to Audacity
([BCR #410](https://github.com/chenxiaolong/BCR/issues/410),
[#566](https://github.com/chenxiaolong/BCR/issues/566)); CallVault's
[#86](https://github.com/madkongo/CallVault/issues/86) asks for it,
unanswered (2026-12-15).

Since 1.18.2 the call capture's two channels go through the same leveller as
a messenger call's (`MicLevel`, above): your side raised where it comes quiet,
theirs brought toward it, read by read (`CallSides`, run by `CallCapture`).

- **Not where the two channels are one signal.** A Pixel gives one mix of
  both sides in both channels ([#20](https://github.com/jemcik/JemRec/issues/20)),
  the OnePlus of [#145](https://github.com/jemcik/JemRec/issues/145) only its
  owner's voice in both: levelled as two, one signal would only be moved
  apart. Nothing is changed until a second of sound has come; then the two
  are taken for one signal by *Copy a report*'s own rule - the same sample in
  both channels in 99% or more of the frames with sound
  (`CallReport.oneSignal`) - and left alone for the rest of that capture. On
  the six AVDs the call capture is one signal: 32 stretches of 32 in the run
  of 2026-12-15.
- **Not in mono** (*Phone calls in mono*, below), and not in a call the
  answering machine takes: there is no "you" in it to meet, as for its
  messages through the mixer.
- **The left is what the phone sends, the right what it receives**, both in
  each read: none of theirs is waiting ahead, and nothing is lined up
  (`EchoLineUp`), the two coming on one clock. Whether the phone's own echo
  canceller has taken their voice out of your side was not measured: the
  leveller brings down only what rises and falls with their side (above), and
  *Copy a report* says what it found. The call capture reads 1024 frames,
  21.3 ms, where the mixer's blocks are 20 ms: the leveller's windows are in
  seconds, and its few counts in blocks come 7% longer.
- **Once a capture is taken for two sides**, your level is learnt again
  (`MicLevel.reset`), as a messenger capture's start does, and after the
  mixer's, their side's level too: the mixer's copy of their voice and the
  call capture's downlink come at levels of their own, and judged against 10
  s of the other's their side was brought down by the wrong measure (round 1
  of the review). Their side's cut starts from none: CallSides' first
  second went out as it came, and the mixer's 14 dB held there landed on
  their side from one sample to the next as levelling began (round 2). A
  capture taken for one signal leaves the leveller as it was: reset as it
  started, it lost what *Copy a report* says of the mixer's stretch and
  undid the line-up on the mixer's last read, which was still under way
  (round 1). The mixer's capture readies the leveller at its own first
  read, on the encoder's thread, for the same reason the other way round:
  readied as it started, on the thread that moves the call, the call
  capture's last reads went out with your raise dropped in a step (round
  2).

*Copy a report* gives such a call the "Your side" and "Their side" lines a
messenger call has. `CallSidesTest` holds the Honor's gap brought within 3 dB,
one signal left sample for sample and the leveller with it, the first second
untouched, a silent left leaving their side as it came, and their side
learnt anew after the mixer's, each rule broken by hand once to see a test
fail. On the emulators the call capture is one signal, so the balance
itself is held by those tests and the Honor's phone calls.

## How loud a recording is

Listened to beside a video at the same volume, every recording sounded quiet
(the Honor's owner, 2026-12-15). Measured with ffmpeg's `ebur128` (ITU-R
BS.1770): the Honor's 6 latest phone calls came in at -15.5 to -22.5 LUFS,
its 6 latest WhatsApp calls at -17.4 to -23.9; a Redmi Note 10T's report gave
its mono capture at -32.9 dB, pauses included
([discussion #74](https://github.com/jemcik/JemRec/discussions/74)).
AES TD1008 (2021) recommends -18 LUFS for speech streams
([AES](https://aes.org/?p=31628)); YouTube turns a louder video down, never
up, by a mastering engineer's reading of its *Stats for nerds*
([Production Advice](https://productionadvice.co.uk/stats-for-nerds/)), how
far it does not say, and it was not measured here. Other
recorders leave it: BCR saves what Android gives and suggests Audacity
([#410](https://github.com/chenxiaolong/BCR/issues/410),
[#566](https://github.com/chenxiaolong/BCR/issues/566)); ShizuCallRecorder
levels each side toward -22.3 dBFS, and its
[#142](https://github.com/kitsumed/ShizuCallRecorder/issues/142), "Recorded
audio volume / gain is extremely low", was closed unanswered; CallVault has no gain.

Since 1.18.2 every recording - phone, messenger, the answering machine's
messages - is raised as a whole where it comes quiet, the last step before
the encoder (`Loudness`, put in by `Louder`). It comes after the level tap,
so the answering machine's "the caller made a sound" and the report's levels
read the capture as it came.

- **Measured as BS.1770 measures** (BS.1770-5, 2023; its gating unchanged
  since -2): each channel K-weighted, the two powers summed, over 400 ms
  blocks every 100 ms, gated at -70 LUFS and then 10 LU under the mean.
  `LoudnessTest` holds the meter to the EBU's own test signals (Tech 3341,
  cases 1 to 5, within 0.1 LU) and BS.1770's full-scale sine (-3.01 LUFS); on
  the P7 ear call it read -22.85 where ffmpeg read -22.9. The relative gate
  goes by bins as libebur128's does (`ebur128_calc_relative_threshold`), but
  each bin keeps its blocks' exact power where libebur128 takes the bin's
  middle.
- **Over the last 30 seconds.** Over the whole call so far, a loud hello held
  the gain back for minutes: the ear call's first 5 s measured -16.6 LUFS, the
  rest mostly -23 to -29 (its 3-second loudness after 8 s, the middle 80%,
  ffmpeg), and it came out at -19.7, its gain +1.6 dB at 10 s and
  +4.8 only at 135 s. Over 30 s it came out at -18.5, another quiet call at
  -18.5 where the whole call gave -19.5; over 10 s at -18.0 and -18.2, but the
  gain swung 7.5 dB within a call (those before the ceiling and the guard
  below; with them the 30 s window gives -18.7 and -18.6). The cost: a call
  loud as a whole has its quieter half-minutes raised - one at -17.4 LUFS by
  up to 3.4 dB, coming out at -17.0 (three Honor WhatsApp calls,
  2026-12-15). BS.1770 gates over any
  interval, and libebur128 offers a window too (`ebur128_set_max_history`).
- **The gain** is -18 LUFS less that measure: never under 0 dB, so a call loud
  enough throughout is saved sample for sample as it came (5.1 ms late,
  below); never over 15 dB, so a call measured at -33 LUFS still reaches -18.
  Nothing moves until 3 s of sound have passed the gates.
- **Its noise raised to -50 LUFS at most**, as WebRTC's AGC2 keeps the noise
  it puts out under -50 dBFS (`max_output_noise_level_dbfs`,
  `LimitGainByNoise`): the noise is the quietest 50 ms of the window. Up to
  round 1 of 1.18.2's review the cap came from the whole loudness, not the
  noise: hiss alone at -38 LUFS was raised 12 dB (the review's simulation).
  Hiss at -40 dBFS a channel is now left as it came; at -60 it is raised until
  its noise reaches -50. Silence is left out: a piece under -84 LUFS, as
  WebRTC's noise estimate ignores frames "when muted or below the minimum
  measurable energy", -84 dBFS (`noise_level_estimator.cc`), or with 1 ms of
  both channels under 3, as ShizuCallRecorder takes a block peaking under 3
  for silence (`AudioConfig.kt`). Counted, a capture's silent first reads, a
  mute, a 48 ms dropout and the bit of hiss at their edges read as noise far
  under the hiss around them, and let it be raised for the window's 30 s
  (round 2 of the review). And noise is what is heard for a while: only sound
  that runs 1 s without a pause counts - a pause being 120 ms or more of
  silence in a row, counted in samples, so a shorter dropout is bridged
  wherever it falls. Where silence is a quarter of the window or more since
  its first sound, once 10 s of that are in, the call is taken as often silent
  and the sound must run 6 s: its quiet is silence, as speech through a noise
  suppressor that gives zeros is, and its shorter runs are words. It stays so
  until its silence is under 15%, and a move between captures keeps it: with
  one threshold, speech near a quarter flipped between the two from read to
  read, up to 66 times in 120 s, a flip back, where a run of 1 s held a
  quieter piece, cutting the gain at once to what that piece allows (15 to 0
  dB within a read, for gated speech at -28 dBFS), and a move took a gated
  call to 0 dB for 6.3 to 6.7 s (rounds 5 and 8). Two thresholds are
  hysteresis, as Opus's encoder picks its mode, bandwidth and FEC
  (`opus_encoder.c`, each threshold moved by the last choice). Opus centres
  its band; this one lies under the quarter, as a higher threshold on would
  leave more gated speech unraised, and the way back sits at 15%: gated
  speech, once taken as often silent, dips to 0.195 (the Honor's calls below)
  and to 0.186 in round 5's 32 synthetic calls of 120 s, and 15% keeps a
  margin under both; made 30 minutes long, those dip to 0.148, and one of them
  changes its way three times, 5 s more at 0 dB. 0.18 is the most at which
  each 120 s call keeps its way, and 8 of the 30-minute ones would not; a
  lower share keeps more hiss raised (below), and the tests allow 12% at the
  least (reviews 8 to 10). The way now changes once in each of the Honor's
  calls gated 54 ways and at most once in round 5's 120 s ones (6 of them
  never reach a quarter); dense gated talk, 15 to 20 ms gaps in runs of 6 to 8
  s, of 50 to 60 s alternating with 8 to 10 s of listening, still changes it 5
  to 7 times in 4 minutes (reviews 8 and 9, simulated). With no such run in
  the window, the call's quiet is silence and the noise holds nothing back.
  How it came to this, in the review of 2026-12-15 (simulated where not said):
  with silence merely left out, a call whose pauses are digital silence - a
  microphone Android gives JemRec silent, their pauses zeros - had only its
  words to take the noise from, and was barely raised (round 2); with the
  noise dropped wherever silence was 15% of the window, loud hiss with a 1 s
  mute near its start was raised 15 dB, and a quiet call over a loud room 13.8
  where 2.1 was due (round 3); with runs of 1 s alone, speech whose syllables
  are parted by shorter silence ran past a second and its quietest syllable
  held it back (round 4) - measured: two of the three Honor calls above, one
  side zeroed and the other gated to zeros 15 to 25 dB under its speech, came
  out at -26 to -27 LUFS, as they came in. Gated so they are 46 to 78% silence
  and run at most 4.9 s between pauses; ungated, the other person's side of
  those WhatsApp calls is already 50 to 54% silence; with the rule, all 30
  (each side of each call alone, ungated and gated four ways) were saved at
  -17.0 to -19.1. Round 3's hiss and rooms were up to 20% silence. Speech's
  brief pauses are under 200 ms (Campione and Véronis 2002, five languages).
  The tests pass with a run of 0.5 to 1.45 s (not 0.45: words of 0.5 s, 0.45 s
  of whole pieces, held; not 1.5: hiss in 1.5 s stretches raised), a pause of
  110 to 150 ms (not 100: 100 ms dropouts end runs; not 160: 150 ms pauses
  bridged), a long run of 6 to 6.5 s (not 5.5: gated speech in runs of 4 to 6
  s held; not 7: hiss under it raised too long), a share of 0.22 to 0.25 (not
  0.2: hiss after a 2 s mute raised; not 0.28: speech near a quarter not taken
  as often silent), a wait of 9 to 11 s before the share counts (not 8: hiss
  after a 2 s mute raised; not 12: gated speech not yet raised at 14 s) and a
  way back under 12 to 18% (not 10%: hiss with 12% silence after gated speech
  raised for good; not 20%: gated speech near a quarter changing its way
  again). What timing cannot tell apart, and so the cost - each needs both
  channels silent between sounds - their side gated to zeros and your
  microphone silenced, or one side alone with the other silent throughout
  (your side of one Honor call alone, as it came, changed its way three times,
  its gain the same as with the way held: review 9); on the Honor's three
  calls as they came, both were silent at most 21% of a window, under the
  quarter: speech gated to zeros that is under a quarter silence is held back,
  as in round 4 (simulated: 25 ms gaps in runs of 4 s, not raised); in an
  often silent call, a stretch of 6 s without a 120 ms pause sets the noise
  for the window, the gain cut at once to what that run's quietest piece
  allows for as long as the run is in the window, up to 30 s (simulated: 15 to
  0 dB at -28 dBFS, to 2.2 to 3.2 dB at -40; three such calls sat at 0 dB for
  41, 55 and 66 s of 105, and the 32 made 30 minutes long for 4 to 71% of
  theirs, saved at -19.9 to -27.6); measured on the Honor's three calls, each
  side alone and both, gated 15 or 25 dB under their speech and held open 0,
  150 or 300 ms (54 ways), runs reached 8.7 s, the way changed once in each,
  and all were saved at -16.9 to -19.1; hiss broken into stretches under 6 s
  by silence that is a quarter of the call or more is taken for words and
  raised (round 5: 12 to 15 dB), and so is hiss with 15% to a quarter silence
  after an often silent stretch, to the end of the call, where one threshold
  held it once the speech had left the window (review 8, simulated: 90 s at
  +15 dB); loud hiss that starts under an often silent call is raised for 6 s
  before its noise holds it; and sound only in stretches under a second with
  pauses between is taken for words. Telling them apart by what the sound is
  was tried on the same calls, gated 30 ways, and round 3 and 5's noise (on
  the Mac, 2026-12-15): WebRTC's classic VAD (`common_audio/vad`) calls white
  hiss speech in its modes 0 to 2, as its users report (py-webrtcvad #60,
  #70), and misses gated speech in mode 3; RNNoise 0.1.1's network, which
  WebRTC's AGC2 VAD descends from, at 0.95 in 12 frames in a row as AGC2 uses
  it (`agc2_common.h`), held every noise but left gated calls at -22.7 to
  -27.4: the pieces it calls no speech there sit at a word's edge, next to the
  zeros (19 of the 20 quietest, on one call; 100 ms more around its speech
  brought the calls to -19.2 to -23.9, at 0.5), and they became the noise; at
  0.5 it calls hiss speech. On the Honor's three calls as they came, every
  rule and every detector saved the same, and so did no cap at all: the cap
  never binds on them. WebRTC's estimator keeps its last estimate over muted
  frames and has no switch; it works on a microphone, which gives noise
  between words. BCR and ShizuCallRecorder look for silence only to find a
  recording silent throughout (BCR #530, ShizuCallRecorder #138).
  `LoudnessTest` holds hiss with its start, a mute, a capture's silent start,
  dropouts across pieces and a dithered mute's edge not raised, a quiet call
  over a room and their side over a room with your side silent held by the
  room through mutes, hiss under an often silent call held within 7 s, hiss in
  1.5 s stretches held and 0.5 s ones raised, a call whose pauses are silence
  and gated speech raised, speech near a quarter silent keeping its way, gated
  speech raised by 14 s, in runs of 4 to 6 s and through a move, and hiss
  after gated speech held once the speech has left the window.
- **The present held near -16 LUFS**: the gain is never more than would take
  the last 3 s as they came - EBU's short-term loudness, ungated - 2 LU over
  the target, as ffmpeg's `loudnorm` follows the short-term loudness in its
  dynamic mode. The 30 s window lags what is heard now: after 40 s of noise,
  a voice came out at -14 to -16 for 20 s (the review's simulation). Without
  the guard, `LoudnessTest`'s voice after noise reached -13.0 LUFS over 3 s,
  and in one signal with two talkers 13 dB apart, as a Pixel gives, the
  louder -12.9 after 30 s of the quieter; with it the tests hold both at -16
  within 0.5 LU, the louder talker from 3 s into its talk, since the guard's
  own measure takes 3 s to catch up. Within those 3 s the ceiling below holds
  its peaks.
- **It rises at most 6 dB a second**, as WebRTC's AGC2 does
  (`max_gain_change_db_per_second`), and falls at once. On the three calls
  above the fall rate changed nothing (2 or 6 dB a second, or at once): the
  measure never fell faster, and the sharpest drops were the limiter's.
  A known limit (the user's choice, 2026-12-18): in an often silent call, a
  run of gated speech as long as the stretch that sets the noise (6 s with
  no 120 ms pause, above) is taken for its noise, and the raise goes within
  about 40 ms and stays off while that run is in the 30 s window -
  simulated only; the Honor's calls gated 54 ways never held it 6 dB under
  the target. WebRTC's AGC2 caps its fall at 6 dB a second as well as its
  rise, and its noise floor rises at most halfway at the end of each 5 s
  (`noise_level_estimator.cc`), which - read from its code, not measured -
  slows such a fall without stopping it; ShizuCallRecorder's ducking takes
  its raise away within about 1.6 ms (`PcmVadDuckingProcessor.kt`,
  d292812; both read 2026-12-18). Telling speech from noise there needs a
  voice detector, which JemRec does not have.
- **No true peak past -2 dBTP where it raises** - neither channel, nor the
  two mixed as JemRec plays both sides in both ears ((L + R) / sqrt 2,
  `BothEars`). EBU Tech 3344 asks for a -2 dBTP limiter before the encoder,
  lower at low bitrates (Tech 3343 gives -2 for MPEG-1 Layer 2 and AC-3),
  and `loudnorm` defaults to -2; and
  Android builds libopus in fixed point (`external/libopus/Android.bp`), where
  its decoder has no soft clip (`opus_decoder.c`), so a sample Opus
  reconstructs past full scale is cut flat. The true peak is read with
  BS.1770-5 Annex 2's interpolator, four points between each two samples,
  each frame with the peaks on both sides of it known 6 frames on. The
  ceiling is as BS.1770's
  meter reads it: four points can miss a peak between them, by
  20·log(cos(π·f/(4·fs))) at most by its own reckoning (0.1 dB at 10 kHz),
  and its filter droops near the top; a 16 times reference read -1.7 dBTP
  on bursts near 9.8 kHz (round 2 of the review). Where it raises, a peak
  that came in over the ceiling is brought to it; a call it does not raise is
  not limited at all. Measured (2026-12-15): at -1 dBFS by sample, the three
  calls above, raised and encoded again at 32 kbps, clipped 36, 1 and 11
  samples; at -2 dBTP, 2 (the first was clipped already as saved), 0 and 0.
  So -2 holds at JemRec's 32 kbps, which Tech 3344 would have checked. A
  talker encoded once, its peaks raised to -1 dBFS, decoded at -1.28, -1.07
  and -0.78 dBFS at 24, 32 and 64 kbps. The file's own output gain (RFC
  7845) was the lossless way, but Android's Opus decoder applies it with no
  limiter (`C2SoftOpusDec.cpp`, `OPUS_SET_GAIN`), and the quiet calls above
  already peak within 2.1 dB of full scale.
- **It looks 5 ms ahead**, so the gain never steps: each frame's cut is held
  over the 5 ms before it and then averaged over as much, a straight ramp that
  reaches each peak's own cut as the peak goes out (every value averaged is at
  most it), as ffmpeg's `alimiter` ramps its gain over its look-ahead (5 ms by
  default, `af_alimiter.c`). The recording goes into the encoder 245 frames,
  5.1 ms, late: the interpolator's 6 and the look-ahead's. Up to round 3 of
  the review the gain moved per read, from the last read's: where a read's
  first frame already needed a cut, it stepped there, 5.8 dB between two
  samples on a move to a call capture at -8 dBFS (round 2, simulated);
  WebRTC's limiter looks no further than its own 10 ms frame (`limiter.cc`).
  The cut gives way at 50 dB a second, as your side's limiter does (above,
  after WebRTC's `fixed_digital_level_estimator.cc`), and it is the signal's:
  a raise that falls takes the cut down with it - kept apart from the signal,
  it stacked on the fall, -5.9 dB where -2.1 was the most asked (round 2). On
  the three calls above it worked in 2.5, 3.4 and 2.8% of the reads, its ramps
  and its way back included, and they were saved at -17.0, -18.7 and -18.6
  LUFS; 160 s of a call took under a second on the Mac, Java's start included.
  The running minimum lets the frame leaving the look-ahead go before it takes
  the next, as a streaming minimum does (Lemire, "Streaming maximum-minimum
  filter", 2006): taking first, 5 ms of cuts each lighter than the last - a
  30 Hz thump falling - overran it, and clicks after went to +3.2 dBTP (round 4,
  simulated). `LoudnessTest` holds no change of gain over 0.25 dB between two
  frames - the steepest a straight ease takes, at the end of an 18 dB cut - on
  a move and around clicks, and the ceiling after such a thump.
- **A move between the call capture and the mixer** measures again from the
  move: the two come at levels of their own. The gain goes up only once 3 s
  of the new way are in, and down from its first block - by the target and
  the guard alone, not the noise: by the noise too, a move landing on half a
  second of room noise dropped the raise to 0 dB from 0.5 to 3.3 s after
  the move, back only at 6.1 s (the review's simulation). So for those 3 s
  the new way's noise is not yet weighed. On the
  emulators the call capture comes at about -8 dBFS beside a mixer raised by
  13 dB, and held there the limiter would have squeezed the first 3 s of each
  move back.

Re-encoding after the call would have measured the whole call at once, at
the cost of a second lossy encode and minutes of work for a long call;
raising only in JemRec's player would have left shared files quiet.

*Copy a report* says "Made louder: by up to +6.1 dB as a whole, +6.1 dB at
the end; it came in at -24.1 LUFS, saved at -18.3 LUFS, the last 30 s at
-18.0 LUFS", with "; peaks held under -2 dBTP in" how much of it where the
limiter worked, or "Made louder: no; it came in at -15.1 LUFS, loud enough"
(or "too little sound to measure", "its noise too loud to raise"), or
"Made louder: no; no sound to measure". The
levels above it are before this step.
`LoudnessTest` holds each rule, each broken by hand once to see a test fail.
`loud_enough` (Android 14 and later) moves a phone call to the mixer with a
voice at -40 dBFS fed to the microphone and the stand-in's talker, with its
pauses - a tone held through yours would be the call's quietest, taken for
its noise - reads the report after 24 s there - the last stretch at -18
within 2 LU, raised by 3 dB or more - and again after the move back to the
call capture's -8 dBFS: +0.0 dB at the end.

## Phone calls in mono

A phone call's capture (`VOICE_CALL`) is asked for in stereo at 48 kHz, and
what comes back is up to the phone's audio hardware: the Honor keeps the two
sides apart, a Pixel gives one mix in both channels (two channels, above). A
OnePlus Nord CE 2 Lite (Snapdragon 695, OxygenOS 14, Android 14) gave only its
owner's voice ([issue #145](https://github.com/jemcik/JemRec/issues/145),
2026-11-27). In its report the two channels had the same level, the same peak
and the same share of exact zeros: one signal, copied into both.

**Why is not in any code that can be read.** The phone runs Qualcomm's older
audio HAL: LineageOS's tree for it builds `audio.primary.holi` from the
sm8350 family (`android_device_oneplus_sm6375-common`, `sm6375.mk`). In that
HAL a call capture asked for in stereo has the DSP put the uplink on the left
and the downlink on the right, and one asked for in mono gets both in one channel
(`hal/voice.c`, `hal/msm8974/platform.c`). OnePlus's own published kernel for
the phone says the same: "Tx on left channel and Rx on right channel"
(`q6voice.h`, branch `oneplus/sm6375_u_14.0.0_nord_ce_2_lite_5g`). Either way
both sides should be there. The phone's own build of that HAL is closed.

**Other recorders.**
- **ShizuCallRecorder** asked for the call capture the way JemRec does, through
  scrcpy at 48 kHz stereo. It lost the other person on a OnePlus Nord CE 5G (on
  loudspeaker, its issue #57) and a Galaxy S20+ (earpiece and Bluetooth, #130).
  Its 2.0 asks for 16 kHz mono instead, and both users then had both sides
  (2026-10-16 and 2026-10-15).
- **BCR** asks for mono too.
- **The other way round** is measured as well. On a Sony Xperia XZ2 Compact
  (Snapdragon 845, LineageOS 22.2), mono gave silence and stereo gave both
  sides (BCR #943, 2026-09-10).

Nothing in a recording tells one signal that holds both sides (the Pixel)
from one that holds the uplink alone (this OnePlus). So the choice is the
listener's: *Settings → Troubleshooting → Phone calls in mono*. It is off
unless turned on, and applies to calls from then on.

A Redmi Note 10T (Snapdragon 480, MIUI 14, Android 13, rooted) needs this
switch for its answering machine (discussion #74, 2026-12-01 to 2026-12-04):

- In stereo, "the greeting playback and recording did not work correctly";
  with the switch on, callers heard the greeting, and a message was saved
  "with a duration matching the caller's message"
  ([2026-12-01](https://github.com/jemcik/JemRec/discussions/74#discussioncomment-20039966)). A report of such a call
  ([1.13.3, 2026-12-02](https://github.com/jemcik/JemRec/discussions/74#discussioncomment-20074321)) shows the capture in mono at 16 kHz
  and -32.9 dB, the greeting played into the call, and 28 s recorded.
- With the switch on, the messages hold the caller's voice
  ([2026-12-04](https://github.com/jemcik/JemRec/discussions/74#discussioncomment-20123354)).
- With it off, a call answered by hand recorded both voices: the report shows
  48 kHz stereo, one signal in both channels, 100% of the sound
  ([2026-12-04](https://github.com/jemcik/JemRec/discussions/74#discussioncomment-20123362)).

So on that phone stereo records a call answered by hand, and fails a call the
answering machine takes. Why is in its audio HAL, which is closed. In Android
13, `AudioFlinger::setMicMute` only hands the mute to the HALs; in Qualcomm's
open HAL (LineageOS `android_hardware_qcom_audio`, branch
lineage-22.2-caf-sm8350, read 2026-12-04) the capture's channel count goes to
the DSP as "Voc Rec Config", with nothing tied to the mute or to in-call
music. A message the owner called "still completely silent", and that day's
test call, which said INCONCLUSIVE, came without saying how the switch was set
([2026-12-03](https://github.com/jemcik/JemRec/discussions/74#discussioncomment-20094068)). A stereo WAV put in the greeting's place by hand
played distorted: the greeting is kept as raw 16-bit mono PCM at 48 kHz
(`Greeting`), so a stereo file plays at half speed. The switch sets only how
the call is captured: the answering machine and its greeting's playback never
read it (`Answering`, `GreetingPlayer`). Since 1.15 the answering machine's
test call names the switch when its recording stops or nothing of the caller
reaches it (see "The answering machine").

**How.**
- **The capture.** Mono is the call capture asked for as ShizuCallRecorder 2.0
  asks for it: 16 kHz, mono, a buffer of eight times the minimum. Each 20 ms
  read is upsampled to 48 kHz and put in both channels. That is the PCM every
  other capture gives the encoder, so the file, the player, and a move to the
  mixer and back work as for any call.
- **The upsampler** interpolates by three through a 108-tap Kaiser-windowed
  sinc. It is flat to 7 kHz within 0.003 dB (AMR-WB, the usual wideband call
  codec, carries under 7) and at least 69 dB down from 9 kHz, where a 7 kHz
  tone's first image falls: computed from its taps, and measured on tones off
  the phone. Its 1.1 ms delay is left in.
- **One form per call.** A call keeps the form it started in.
- **Mono refused.** A phone that will not open mono is recorded in stereo, and
  the log and the report say so. That call stays in stereo: a capture made
  anew later in it, or one swapped back from the mixer, does not try mono
  again, so one recording never changes form partway.
- **The platform's byte order.** The mono capture writes its upsampled
  samples, and the level count behind the report reads every capture's, in the order Android
  says its codec and capture buffers hold - "native byte order" (MediaCodec,
  Raw Audio Buffers), "native endian" (AudioRecord.read(ByteBuffer)) -
  through one function (`Pcm`), as the messenger capture already did. The
  greeting's own PCM stays little-endian by its format; at its edges with
  Android it is samples - `AudioRecord.read(short[])` for a take,
  `AudioTrack.write(short[])` to play - as Android's reference asks of 16-bit
  PCM in arrays, its bytes made in the format's order (1.13.1; the same bytes
  on every Android ABI there is).
- **Never two call captures at once.** A mono capture that failed is closed
  before the stereo one opens. On a OnePlus 12, a second voice capture open
  beside a call's recording made the recording lose its owner's side, with no
  error anywhere (CallVault, an A/B on real calls, 2026-08-23).
- **The self-test.** For the same reason, Diagnostics' Self-test no longer
  opens its capture while a phone call is up or a call is being recorded:
  until 1.13 it opened one beside the call's, and in Ask first a Record tapped
  during the test would have opened the call's beside it. It captures in the
  chosen form, and says which it asked for.
- **A call ends the recorder's own captures** (1.13.1). The self-test's
  capture and a greeting take - the recorder's only captures outside a call's
  recording - are each refused while a call is up or recorded, and a call
  that comes up while one runs ends it first, recorded or not
  (`Calls.onCallStart`; `Calls.beginRecording`, the one place every recording
  starts, ends any left): stopped, its capture released, and only then the
  call's opened, the call waiting at most a second for them all
  (`SideCapture`). Until 1.13.1 a call rung in and answered within the
  self-test's fraction of a second opened beside it, and a greeting take had
  no guard at all. A self-test cut short so says "During a call this is
  expected" - or, with no call on the phone, that the recorder believes in
  one that is over - not PASS. The recorder answers a take refused for a call
  apart from one refused as busy ("TAKE call"), and the answering machine's
  screen says so; a take a call cut off is stopped and not made a greeting:
  callers would have heard one ending mid-word.
  Android's own rule is that the call always receives audio
  (developer.android.com, Sharing audio input); the loss is the vendor's, as
  measured. Other recorders open no capture of their own outside a call (BCR,
  ShizuCallRecorder), and none of the three read ends one and waits for its
  release before the call's opens: CallVault's app-call capture lets go of the
  microphone at a carrier call's answer without waiting (read 2026-11-29).
  The emulator check side_capture ends a take with a call.

**Measured.** On the Android 12, 13, 16 and 17 emulators, in a call
(2026-11-28):
- Mono opened and gave 16,000 frames a second, with the same signal as stereo.
- The emulators' call capture gives one fixed signal whichever way it is
  asked, so they cannot show whose voice mono carries.
- Asked for in stereo, they too gave one signal in both channels.
- Android opened mono at 16 kHz on 13, 16 and 17, and at 44.1 kHz on 12,
  which opens every capture there at 44.1.

Not measured on the reporter's phone.

**The report says more**, for issue #145's kind of call:
- **One signal.** "One signal in both channels" when nearly every sample is
  the same in both: at least 99% of the frames that have sound.
- **The format Android opened** for each capture, against the one asked for
  (`AudioRecordingConfiguration.getFormat` and `getClientFormat`).
- **Where the call is heard** (`AudioManager.getCommunicationDevice`), since
  ShizuCallRecorder's #57 lost the other person on loudspeaker alone.
- **The setting** in the report's settings line: phone calls in mono on or
  off. The call's own form is in its own lines (the call capture in mono, or
  the stereo it fell back to), never this line (1.13.1).

## Google Meet, and other apps' calls through Telecom

Google Meet does not play its calls the messengers' way. It puts them through
Telecom, Android's call service, on a "self-managed" account of its own - so do
Gmail and Slack, and `dumpsys telecom` on the Honor lists all three. Telecom
then reports Meet's calls in the call state the recorder watches: ringing,
off-hook, idle, as for a phone call. Meet even writes them into the phone's
call log, with the other person's number.

So 0.21 took them for phone calls. Measured on the Honor (MagicOS 11,
Android 17), 2026-10-26, with Meet on another phone: an incoming and an
outgoing call and a meeting were each recorded as a phone call - both sides,
through the mixer (above), since Telecom put the phone in "communication"
mode for them - with no switch for it, named like phone calls, nothing saying
they were Meet's. And a Meet call the other person declined, followed at once
by their phone call back, came out as one recording: their call rang before
the call state ever went idle, the recording set up for Meet ran on, and their
side of the phone call was not in it.

Telecom knows which of its calls are the phone's own ("managed"):
`TelecomManager.isInManagedCall`, which the shell may ask. Now a ring or an
off-hook while Telecom holds no phone call is another app's call, and the
recorder leaves it to the messenger watch (above), which records it only if
that app is switched on - Google Meet is on the list, off until you turn it
on; Gmail and Slack are not. The answering machine never counts such a ring
either - nor could it act on one: JemRec's call tracker was not bound for
self-managed calls (`dumpsys telecom`, the same day), and since 1.13.5, when
it is, it hands them to `AppCalls` alone, so no go-ahead comes.

- **A state handled late** is judged by Telecom as it arrived, too. The
  states wait on the recorder's main thread, behind whatever it is doing. On
  the Android 13 AVD, 2026-11-30, the answering machine's mute waited 1.7 s
  on a busy audio service. The caller hung up meanwhile, and the off-hook,
  handled after the call had ended, found no phone call in Telecom: taken for
  an app's call, the answered call was read as a ring that ended unanswered.
  So Telecom is also looked at on the binder thread each state arrives on
  (`Arrivals`), and a state is another app's only on Telecom's own evidence:
  a call held (`isInCall`) that is not a phone call (`isInManagedCall`), at
  arrival or now, and a phone call at neither. "No phone call" alone is not
  enough: telephony tells a ring before Telecom has added its call (the same
  AVD, 5 ms before), and both looks can fall in that gap. A look Telecom
  would not answer counts as a phone call, as before: a phone call taken for
  an app's would go unrecorded.
- **A phone call during an app's call** is a phone call: it rings with
  Telecom holding it, and is recorded on its own - once the Meet call ends, if
  that one is being recorded, as with any messenger call.
- **A phone call hung up while the app's call goes on** gets no idle: the
  call state stays off-hook for the app's call. The audio mode changes, though,
  and a change with no phone call left in Telecom ends the phone call's
  recording, confirmed as any end is. The same holds for a WhatsApp call taken
  over a phone call: its "communication" mode used to count as the phone call
  still being up (found reading the code). The app's call, if switched on, is
  recorded from then.
- **Which way.** Meet's ring reaches the recorder through Telecom, so it
  knows whether a Meet call rang before it began, and writes that into the
  recording's name; the app takes it over Meet's notifications, and for a
  call that rang, the caller's name from the ring. Those notifications name
  one caller two ways - the ring by the person's name, the in-call
  notification by their account (the Honor, 2026-10-26) - which the
  notification rule read as a missed ring and a call placed to someone else:
  every incoming Meet call came out outgoing.
- **The call log.** The Calls tab, the names of phone recordings, the
  missed-recording check and the self-test read only the rows of the phone's
  own account (Telephony's, `com.android.phone`); a Meet call in the call log
  was otherwise a phone call that was "not recorded".
- **Telecom cannot be asked** - an exception, a phone without it: every call
  is a phone call, as before. And the audio mode back to normal then stands
  in for an idle that never came - not a ring's or a call screening's mode,
  which a live call can pass through - and confirmed by the end check
  finding the mode still normal (1.13.1): until then a lost idle left such a call up for good, and
  with it every self-test refused and the call's saving put off. Traced in
  the code, not seen (`CallStatesTest`).

Measured on the Honor with 0.22, 2026-10-26, Meet switched on: an incoming
and an outgoing Meet call and a meeting were each recorded as Meet's, both
sides (-23 to -26 dB in speech), each named from Meet's notification, the
incoming one incoming - Telecom's ring - and Meet's microphone never
silenced. A Meet call the other person declined, then their phone call back,
made two recordings, the phone call with both sides (theirs -26 dB). The
Calls tab listed only the phone calls, and no call was reported unrecorded.
A meeting's notification names no person; its recording is called what Meet
calls it, "Your video call".

Measured on the emulators, Android 12, 13 and 17, with a stand-in from the
debug build - a call of its own on a self-managed account, as Meet's are: the
call state went off-hook for it there too, and the recorder left it alone; a
contact's phone call rung in over it was recorded on its own, and ended where
it was hung up - on 17, its log showed, with the stand-in call holding the
audio mode and no phone call left in Telecom; and the
stand-in's row in the call log was not counted as a call that went
unrecorded - a row Android 12 and 13 wrote, and the check wrote on 17, whose
emulator logs no such call (`tools/emulator_checks.py`, app-call).

## The answering machine

**Off until you switch it on.** It answers the phone calls you do not take,
plays your own greeting to the caller with your microphone muted, and keeps
their message as a recording marked as one. Phone calls only: messenger calls
are not in Telecom, where the recorder answers from. Whether they could be is
[a spike of its own](VOIP-ANSWER-SPIKE.md).

**The app decides who; the recorder decides when.** While a call rings, JemRec's
call tracker knows who it is and applies *Whose calls to record*. Anything it
cannot be sure of means no answer: a caller it cannot identify where those rules
leave anyone out, another call already up, roaming, recording switched off. So does a messenger or meeting
call in progress, which the tracker does not judge - since 1.13.5 Telecom
shows it apps' calls too, but it counts them for the recorder and nothing
more (`AppCalls`), and a messenger outside Telecom it never sees - and which
the mute would silence: the audio mode says one is up, and
the recorder asks again before answering, by the app playing and capturing
call audio, because a phone call ringing over it may take the mode. On Android
12 the shell is not told whose each player and capture is (it lacks
`MODIFY_AUDIO_ROUTING` there; 13 grants it), and up to 0.23 that second look
found nothing: on the Android 12 emulator (2026-10-27) the machine answered a
call ringing over a stand-in messenger call in four runs of five, whenever the
ringtone got the mode first. Where Android hides the owners, call audio playing
and a call's kind of capture (voice communication, the microphone) now count as
a call between them, and the phone rings on. Recording keeps a call when unsure,
because a recording can be deleted later; an answered call cannot be unanswered.
The tracker sends the recorder a go-ahead with the delay - 5 to 30 seconds, about
two rings when Do Not Disturb would silence the caller - and the recorder runs
the timer, because the app can be frozen while the dialer is in front. Without
a go-ahead for the ring in progress, nothing is answered.

**A stranger can be answered at once** (1.20, discussion #104): *Numbers not in
your contacts*, off until chosen, sends a delay of 0 for a caller the user does
not know (`KnownCallers`). A number the caller hid is a stranger's. So is one in no
contact - neither by JemRec's own lookup nor by the name Telecom hands the call
screen, which looks in a work profile's contacts too (read in AOSP 12 and 16, not
tried) - that has no outgoing call in the call log either: somebody the user rang is
expected to ring back. Up to iOS 18 the iPhone's Silence Unknown Callers let recent
outgoing calls through
(support.apple.com/guide/iphone/iphe4b3f7823/18.0/ios/18.0; Apple's later pages no
longer say so), and the app Silence can be set to (its 88db207). Whatever cannot be
told - the call log or the contacts not allowed, or held back in app ops, a lookup
that failed, a provider that gave no cursor, a number the network did not pass on
(`PRESENTATION_UNKNOWN`, which may be a contact's) - is never taken for a stranger:
that call waits as long as everyone's. An emergency number is none either. *Whose
calls to record* still comes first, with every other reason not to answer.
The outgoing calls are read whole and their numbers compared by JemRec: by the last
seven digits, and, where a whole number has fewer, with the country code of the call's
own country put in front. The log's own filter by a number misses some from Android 13 on: its
provider hands the number over with quote marks inside it (AOSP `CallLogProvider`,
`CALLS_FILTER`), and a short number, or a Russian one dialled with 8 and calling back
with +7, then matches nothing (`OldPhoneNumberUtils.cpp`; read, not tried). The log
forgets too: it keeps the newest 500 calls of a SIM (`CallLog.Calls`), and a number
called before those is a stranger's.

The phone still rings for a moment, since the tracker learns of a call as it starts
to ring: 0.02 to 0.04 s on the Android 12 emulator and 0.04 to 0.30 s on 16, and 0.04
to 0.22 s with JemRec's process ended before the call (shrunk build, 2026-12-19). On
the Honor Magic 8 Pro (Android 17, the debug build, 2026-12-20, a hidden number) it
rang for 0.03 and 0.04 s with the phone awake, and 0.05 s locked, with JemRec closed
from Recents and its process started afresh by Android 25 s before.
Android can silence a call before it rings, but only for the carrier's app and one
more: the app holding its call screening role or, with none, the phone app
(`CallScreeningService`, `setSilenceCall`). JemRec would take that place from Google's
or the user's own spam filter. SpamBlocker, which holds it, silences and answers that
way (29e98e1). JemRec does not ask for it.

**A call that rings as another ends is a call of its own** (1.20). Telephony's idle is
a claim, checked against the audio mode two seconds later (`CallStates`), and until
then the recorder counts the first call as up. A ring in that time was taken for call
waiting. The answering machine refused it for good, whatever the delay: on the
Android 12 and 16 emulators (2026-12-19) no call that rang within a second of
another's end was ever answered. And picked up by hand just after a message, it was
taken for the message going on: the microphone muted in the user's own call, on both
emulators, and the message's limit left to hang up on them. Two things changed:

- A ring after that idle, with the audio mode out of the call, confirms the end there
  and then. It is the evidence the check waits for: Android leaves a live call's mode
  for a ring's only with no call active (AOSP `CallAudioModeStateMachine`). Each call
  is then recorded on its own, too.
- Where the mode has not left yet, the ring is remembered with the app's go-ahead for
  it, which can come before telephony's word of the ring (by 0.12 s on 16). Once the
  end is confirmed, if it still rings, it is a ring like any other, its delay counted
  from when it began. Until then the message's limit, its silence and *Hang up* end
  nothing: Telecom's end call would reject the one that rings. And an off-hook with
  the microphone open is the user's own call, since Telecom takes a mute off as a
  ringing call is answered (AOSP `CallAudioManager.onIncomingCallAnswered`) and once
  no call is left: one they dialled just after a message was muted in the same way.

A call that rings while a message is still being left is the same harm by another way
(review of 1.20, simulated; the release before did it too): once the message's caller
hangs up, telephony has nothing to say, its one state ringing on, and whoever picked the
other call up was muted in it. The audio mode leaving the call while another rings now
says that caller has gone. That call is not answered, as no waiting call is; picked up
by hand, it goes on in the recorder's file of the message, and the saver, where exact
call tracking is on, makes each call an ordinary recording of its own, the message among
them: no longer told as a message, nor marked missed, and one with no word in it not
kept - in Ask first, the message stays a message and the rest is asked about. The same once the machine, or your *Hang up*, has
ended the message while another call rings: its limit went on, and hung up on whoever
was talking when it ran out. Tested in `AnswerMachineTest` alone: the emulator's modem
says OK to a second call while one is up, and never rings it (12 and 16, 2026-12-19).
Nor was it seen on a phone: on the Honor, 2026-12-20, the operator told the second
caller the line was busy and passed nothing on, call waiting switched on with `*43#` -
which the phone's own IMS service answered in under 11 ms, on 2G only too.

On the same emulators, with callers the user does not know answered at once, a call
that rings as the user's own ends is now answered after 0.08 s of ringing on 12 and
0.25 s on 16, one that rings as a message ends after 0.12 and 0.19 s, and one picked
up by hand as a message ends keeps its microphone open (`answer_after_call`, the
shrunk build, 2026-12-19).

A call that rings while another is really up is still left alone: the app, which asks
Telecom how many calls there are, sends no go-ahead for it. One case is left as it was:
on Android 16 with the ringer silent, a call that rings within half a second of
another's end rings on, because the first call's audio mode stays for as long as the
second rings. Picked up by hand, it is the user's, in the recorder's file of the call
before, and the saver keeps both: until 1.20 it looked there only for a call answered
within two seconds, and one picked up later was in no recording at all
(`CallTracking.callsIn`; on 16, 5 s after its ring began, both were saved,
2026-12-19). ShizuCallRecorder too drops a call that comes while it still follows
another, and its author has a like cure in mind: keep a list of calls, and go to the
next when one ends (its issue #167, open on 2026-12-19).

**For a day after a call to an emergency number** it answers nothing, so an
emergency service calling back rings until the user can pick up. The callback
cannot be recognised - it comes from an ordinary number, or a withheld one -
so phones pause instead: iPhone turns its call screening off for 24 hours after
an emergency call, and Android turns call blocking off, 2 hours by default
(`KEY_DURATION_BLOCKING_DISABLED_AFTER_EMERGENCY_INT`). Android's own
emergency callback mode, which the recorder asks about too, starts only on
CDMA, or on LTE where the carrier opts in (AOSP, read 2026-10-22): on GSM it
never does. The call tracker notes an emergency call - to a number Android
calls one, or one the network marks - and counts the day from its end;
Telecom's own record of the last one, on a ringing call, counts too, and a call
the network marks as a callback is never answered. The user can end the pause
early, warned. No test call answers anyone in that day either - a test answers
whoever calls in its three minutes - and none ever dials an emergency number:
Telecom does not place one for the shell, but opens the dialer with it (AOSP
`NewOutgoingCallIntentBroadcaster`, read 2026-10-22), and a tap on Call there
would have been taken for the test's call. A call of the user's own while a
test waits ends the test.

**How the greeting reaches the caller.** No app can play sound into a call:
Android lets a call's uplink be written only by a holder of
`MODIFY_PHONE_STATE`, which the shell holds and no app can be granted. The
recorder plays the greeting as a plain media track aimed at the call's uplink
device, which Android's audio policy marks as *in-call music* - the output
Qualcomm mixes into what the caller hears. A call that goes through the mixer
instead, as Wi-Fi Calling does on a Galaxy S23, has no such output to mix into:
it gets Android's call-screening route (below).

Measured on an Honor (Snapdragon, MagicOS 11, Android 17), 2026-10-22, with a
caller on another phone:

- The in-call music route: heard in full. Without a 1.5-second lead-in the
  greeting's first words were lost while the call's audio came up.
- Android's own call-screening API (`getCallUplinkInjectionAudioTrack`): it
  played, at real-time pace and with no error anywhere, to an output Qualcomm's
  audio routes nowhere. The caller heard nothing, though Android's own
  `isPstnCallAudioInterceptable` said yes.
- Call-redirect mode: the phone's microphone and earpiece leave the call and the
  caller's voice can be captured cleanly, but nothing at all reaches the caller.
- `setMicrophoneMute`: the room stays out, the greeting does not. Telecom
  adopts the mute and shows it on the call screen; it held through a switch to
  speaker and back, and the phone cleared it as the call ended.

Measured on a Galaxy S23 (One UI, Android 16), 2026-10-24, over Wi-Fi Calling -
a call that plays through the mixer (below):

- The call never takes Android's in-call mode, and the machine took that for a
  call whose audio never came up: it answered, waited, and hung up on the
  caller. It now counts the call's own mode, as the recorder does.
- In-call music has nothing to mix into: the call's voice does not go through
  the modem. An audio policy that swaps the call's own microphone for the
  greeting (the messenger route) left it on the microphone.
- The call-screening route carried the greeting: the caller heard it, at
  real-time pace. With it, a real unanswered call was answered after ten
  seconds, her microphone muted, the greeting heard, and the message saved
  with the caller's voice from its first second.
- The machine's test filed that call under VoLTE: Android's voice network type
  says LTE for a Wi-Fi call there. Since 0.31 the recorder reads Telecom's own
  mark instead - the call's `wifi` property, the one the call log's Wi-Fi flag
  is taken from - in `dumpsys telecom`'s list of the calls there are now, two
  seconds into each greeting a test plays (three until 1.22), together with the
  route and the voice type, so a result is named by the path its route was checked on. On the
  same S23, then on Android 17 (2026-11-12), every Wi-Fi call carried the mark;
  the one test made with it read - cut off by the move below, read as the
  machine hung up on it - was filed as Wi-Fi Calling.

Measured on that S23 on Android 17, 2026-11-12: a call answered on LTE can be
handed over to Wi-Fi while the greeting plays. Two of the five calls of that
session began on LTE. One, a test call on the call-screening route, was cut off
2.2 s after the greeting's track began: Android releases a call-screening track
the moment the audio mode it applies leaves the family the track was made in
(`CallInjectionModeChangedListener`, in AOSP's `AudioManager`) - in call, call
screening and call redirect for a phone call's, communication and its redirect
for one through the mixer - so the track died with the move, as it does at
every call's end, and the machine, taking it for a greeting that could not
play, hung up on the caller. The other, on the in-call music route, played on
through its move. Since 0.31 a greeting whose track is released under it is
played again from the start once the call's audio is back - at most twice a
call - the microphone kept muted, put back if the move dropped it, and held so
through the 1.5 s the greeting begins with. Back is the mode Telecom asked for,
once Android has applied it too (below) - where Android does not say, the mode
asked for alone, as AOSP's `AudioService.getMode()` gives it, which Android
applied 0.37 s after the cut there. While telephony says the call is over, the
cut is the end's: nothing plays, and it hangs up only if the mute will not go
back on. Seen on that S23 the next day, on a build that played again on the
mode asked for: a test call answered on LTE, its Wi-Fi turned on as it was
answered, was handed over 12.7 s into its greeting; the greeting played again
from its start 0.05 s after the cut, on Wi-Fi, to the beep, and the caller
heard it, the microphone muted throughout. Android applied communication 0.55 s
after that cut, which a greeting played again now waits for.

Measured on that S23, 2026-11-13, over VoLTE, its Wi-Fi off: the call-screening
route's greeting played in full - its 11.6 s in 13.0 s - with no error, and the
caller heard nothing, as on the Honor; the in-call music route's was heard,
from its start to the beep. Over Wi-Fi Calling it is the other way round:
the call-screening route was heard (above), and in-call music was not, on a
call that moved to Wi-Fi 1.5 s into its greeting (2026-11-12). Until 0.31 one route served every call on a phone, so the S23 could
greet callers on one of the two; and after a VoLTE test the caller did not
hear, the app kept the call-screening route, as it had passed over Wi-Fi
Calling. Since 0.31 the route follows the call: one through the mixer gets the
call-screening route, the one that reached it on the S23, and one on its voice
path the route the phone's tests found - on the S23, in-call music. A test
through the mixer stands for neither route the app chooses between: its pass
keeps nothing, its failure moves nothing. On the update to 0.31, a phone a
failed test had moved to the call-screening route, though its checks found
in-call music, is put back on in-call music once, its test results cleared -
they could not tell a call through the mixer from one on its voice path - so
its settings say it is not tested - and, on a phone that comes to 1.0 from
0.30 or earlier, why (a phone that ran 0.31's step was told nothing then, and
is not now). On the update to 1.0,
every phone's VoLTE result goes, once, with its mixer mark and a question
about it still to be asked: until 0.31 a test over Wi-Fi Calling was filed
under VoLTE where the voice network read LTE through it, as the S23's did,
and a stored result does not say which version filed it. The two steps run
as one, under one lock, at the first read of the route, the results or the
pending test; the Test call row says an update cleared them, and why, and
Settings' Answering machine row, while the machine is on, to test again -
until a test is filed. A call that moves while its greeting plays
has the greeting stopped by the recorder as Android applies the new mode, and
played again from the start on the route for its new path, counted with the
cuts above: in-call music's track is not released by a move - on that S23 one
played on after its call went to Wi-Fi, all 11.6 s of it in 12.3 s, its output
left with no device (Android's log: it refused the speaker). Every greeting,
the first too, waits for Android to apply the mode Telecom asked for, which
came 0.3 to 1.7 s later on the S23 as a call moved: a call-screening
track made before a mode in between is applied goes with that mode (AOSP's
AudioManager), and an in-call music track made before in call is applied may
get no in-call music output, which is chosen as the track is made and only
while in call is applied (AOSP's AudioPolicyManager). Past 2 s without
Android's word, the mode asked for goes, as before 0.31, and a greeting on the
call's voice path plays again once Android says it applied it; one through the
mixer, whose injected track takes no output from the mode applied, has its mute
put back and held instead. Communication mode is a move only while no other app
is in a call of its own and Telecom holds the phone call, or cannot say - the
recording's questions, though where Telecom cannot be asked whether an app is
in a call of its own, that counts as no app's call here, and as one for the
recording. A mode that leaves the call's way and comes back to it - in call,
normal, in call - is not taken for a move: not seen on a phone, and a greeting
played again for each would count towards the hang-up.

Measured on that S23 on Android 17 with 0.31's recorder, 2026-11-13, four test
calls, each greeting begun only after Android's word. Over VoLTE, Android
applied in call 0.55 s after Telecom asked for it, and the greeting began on
in-call music 0.14 s later; over Wi-Fi Calling it applied communication 0.44 s
after, and the greeting went on call-screening. Both were heard. A call
answered on LTE, its Wi-Fi turned on 1.6 s into the greeting, went in call,
normal for 0.28 s, then communication: its in-call
music greeting played on through normal, was stopped as communication was
applied, 10.8 s in, and played again on call-screening 0.26 s after Android
applied it - the greeting heard twice, the beep only after the second, the
microphone muted throughout the move. A call answered on Wi-Fi, its Wi-Fi turned off 1.7 s into the
greeting, went to normal 1.65 s later, which released the call-screening track
before the greeting's words began; in call was applied 0.84 s after that cut,
and the greeting played again on in-call music 0.12 s later and was heard once,
in full. Its test was filed under VoLTE, the path its greeting was heard on.

**A message's length** is the user's: 30 seconds to 2 minutes, then the
recorder hangs up - or no limit, which ends the call after 30 seconds without a
sound from the caller, because a pocket dial or a line left open would
otherwise hold the phone in the call for as long as it stayed open. Whatever
the length, a greeting or a message whose recording stops - its capture
failed too often, or its file could not be written - is hung up on at once
(1.2's reviews): nothing more of it can be kept, and the silence watch, which
hears the caller through that recording, would take a caller still talking for
30 seconds of silence (read in review; not produced). Stopped as the call is
answered, before the greeting, it is remembered and no greeting is played into
it; nor is a call the user is taking over hung up. Produced on the Android 17
and 12 emulators, the phone's storage filled mid-message (`early_end`): hung up
1 to 3 s after the recording ended, what was kept saved. Too short to be said
to have stopped early, which a recording is from 5 s missed.

**During a message**, a notification - *Taking a message* - offers *Talk to
them* (the greeting stops, the microphone opens, the call carries on) and *Hang
up*. Unmuting on the call screen does the same as *Talk to them*, and so does
answering a second call - a waiting one, or one the user places - which the
call tracker sees become active: left to the machine, the greeting would play
into it, the microphone stay muted, and the message's limit hang it up. A call
taken over is the user's own: an ordinary recording, not a message, from just
before they took it - or the caller's first words, if those came first; kept
from the answer, it began with the user hearing their own greeting in silence.
In Ask first, and with phone calls off, where nothing is then asked, the
takeover ends the message there instead: what the caller said
is saved as the message, and the user is asked, as at the start of any call,
whether to record the rest - the caller agreed to leave a message, not to a
recorded conversation, and answering machines have always stopped recording
when picked up (Gigaset, BT, VTech manuals; Pixel's Take a Message). Another
app's call taken instead - a messenger or meeting call - is not seen as a
takeover: the microphone stays muted, unmuted only by Telecom for a call
answered through it or by a tap, and the message's limit hangs up the call in
front, which may be the app's, as before 0.31. The machine does not yet tell
such a call ringing from one under way: AOSP's isInSelfManagedCall counts
both, and Telecom's list of calls, which can tell (read for the mixer since
1.13.4), is not asked there. The recorder leaves a marker while it holds the mute, and a recorder
started after a crash gives the microphone back - at once between calls, or as
the call in progress ends: muted, the room stays out of a message whose caller
is still on. The end is read from the audio mode leaving the call (1.16.1): a
phone call's end can come first, with Telecom's disconnect tone still holding
the call's mode - 2 s on the Android 12 AVD, the mute kept (2026-12-08) - and
another app's call, not recorded, has no end of its own there
(`mute_after_app_call`). It is looked at only with no phone call up by the
call states: a live call passes through a ring's mode, and a radio call
Telecom has not adopted sits at normal - Telecom sets the mode, and it
stayed normal through such a call on the Android 12 AVD (2026-12-08). Debugging off waits up to 10 s for
it before adbd goes, as nothing gives the mute back after it until the next
start; a quit and debugging off also wait out a message handed over and
still settling, whose caller may still be on (Start fresh does not wait:
[Coming back without you](#coming-back-without-you)) - 25 s at most, Telecom's
answers and the last read of its list, inside the 30 s the app gives a BUSY with no call's audio mode
before it stops a recorder as wedged. Settled is not idle: a call Telecom has
not adopted by the hang-up's last try stays up by the call states until the
SIMs say it is over ([After Android's framework restarts](#after-androids-framework-restarts)), the
recorder busy with the mode normal; an update before then stops it after the 30 s,
and the next recorder, reading the mode alone at its start, gives the mute
back with that call up (a known limit, 2026-12-08). A recorder ended mid-message takes the machine with it - its
greeting, its limit, its hang-up when the recording stops - and from 0.17 the
caller heard silence until they hung up: a recorder started again cannot tell
that call from one of the user's. The call's own service can, with exact call
tracking on (1.2, review round 13, `MessageHangUp`): Telecom binds
`CallTracker` into every call, and ending a call through its own
`android.telecom.Call` ends that call and no other (AOSP Telecom's
`InCallAdapter.disconnectCall` takes the call by its id, for any in-call
service bound; read, not produced). So its watch, finding the recorder gone
while a message is taken, hangs up the message's call - the one call up and
active as the message started - while it is still that call, still active,
and the microphone still muted (given back, someone took the call); where
Telecom has not told the tracker which call it is, it leaves the call up, as
before. The message's file, which the
recorder names as one only as its call ends, is saved as a message - whole,
the greeting at its start - by when its greeting began (`LostMessages`), and
a test call's is not kept (review round 14). Telecom gives the microphone
back by itself as the call ends (AOSP `CallAudioRouteStateMachine`, its
reinitialize), and the recorder started again clears the mute it left. The
release check `message_recorder_lost` kills the recorder mid-message. The mute comes as soon as the call's audio is up - on the Honor
that is before the network connects the call (2026-10-22: 14 ms after the
answer, connected at 235 ms) - and the greeting, and the app's *Taking a
message*, wait for the off-hook: a caller gone in that moment left no call, and
nothing to undo but the mute.

**The message** is saved from half a second before the caller's first words,
never later than the beep, or the greeting's end where it is off - the silence of their listening to the greeting is
cut, and words said over it are kept. Words are a run of sound with half a
second of sound in it: on the Honor (2026-10-22) a click as the call connected
started a message there, and the caller's ten silent seconds were kept. The
caller is the one sound in the recording - this phone's side is muted - unless
a phone mixes the greeting into its recording: there the greeting is not taken
for the caller, and words over it count in its pauses. On the Honor
(2026-10-22) this phone's side was all zeros while muted. A caller who hangs
up during the greeting, having said nothing, leaves nothing; the Calls tab says
so, and JemRec posts a missed call. Either way, unless you hung up yourself,
the call is missed in the phone's call log ([a call you did not take](#a-call-you-did-not-take-is-a-missed-call)).
A message is posted on its own notification channel, with a sound and the
light on, and is never removed by the short-calls auto-delete rule.

**Your greeting** is recorded by the recorder, not the app, which holds no
microphone permission; the app trims the silence at both ends and evens the
level, because a call's uplink plays at full volume with no control over it.
From Record until the recorder answers Stop, the greeting takes no tap -
over the loudspeaker it would go into the take - and Record and Delete are
greyed until the take is a greeting (until 0.30 Record then did nothing,
with no sign, and a Delete was undone when the new greeting was saved). A
preview of the old greeting ends as the new one is saved, and a greeting
that cannot be saved - a full disk - is said on its row, as a take the
recorder did not send is (it was "Nothing was heard"), and one with nothing
in it ("Nothing was recorded"). A take stopped is made a greeting of past its
screen - closed from Recents while the take was fetched, the greeting was
never saved - and meanwhile no window starts a take, which would overwrite
the file being read, or deletes the greeting, which the saving would undo; a
screen opened meanwhile shows the new greeting once it is saved - or, when
the take is no greeting, why. A
Stop the recorder does not answer holds the
greeting until its own thirty seconds are out - let go by that take only.
Leaving the screen - Back, a link - stops a take still recording, and one
asked to start once the recorder has started it (a stop sent first is lost
to the start), and does not keep it: it went on unseen. A notification's
Play plays once the recorder has answered that stop, waited for up to five
seconds (in 0.29 it played into the take, which was kept). While a take may
have the microphone, as far as the app knows, nothing JemRec plays starts -
from any of its screens or the media notification - and no other screen
starts a take, previews the greeting or deletes it - Record, Delete and the
preview are greyed there too - and a preview already playing in another
window stops as the take begins; one preview plays at a time. Left in the
background - Home, another app - a take records on to its thirty seconds and
is kept, and a recording played over the loudspeaker then would have become
the greeting (read from the code). The hold is the take's own, let go by that
take only, and timed on a clock that setting the phone's time does not move.

**Or from an audio file** (1.22; discussions
[#146](https://github.com/jemcik/JemRec/discussions/146) and
[#187](https://github.com/jemcik/JemRec/discussions/187)). The app makes the file
into the sound a take becomes - one channel, 16 bits, 48 kHz - so the recorder,
its protocol and the call know nothing of files. Android's picker hands over the
one file; no permission is asked. It is copied first, as CallVault copies the
audio it imports (bcfab70, 2026-12-12) - a file in a cloud may come as a stream
that cannot be wound back, which a decoder needs - into a file whose name is
taken off it at once, so nothing of it stays in the cache even where the process
ends under it, and then decoded by Android's own
decoder, never asked to cut the silence an MP3's or M4A's encoder put at its
ends: on Android 12 to 14, in the block model JemRec's decoders run in
([A decoder taken away](#a-decoder-taken-away)), it cuts it in a block that can
only be read, and the first MP3 picked on the 12 emulator killed the process
(2026-12-21; AOSP `CCodecBufferChannel.cpp`, put right in 15). A WAV or a FLAC
goes to no decoder at all: what Android's extractor gives of one is the sound
already, and its "raw" decoder, which hands back what it is given, killed the
process in the same model there (`PlainSound`). An M4A's first packet may be
stamped before the start, and a time below 0 is no end of the file
(`CodecBuffers.kt`). What decides is whether a file decodes, not its name or
type; of one cut off part-way, by a broken download, what there is of it is the
greeting, as Android tells such an end from no other. The channels are averaged,
and another rate is converted by a low-pass (`FileSound`). The greeting before
stays until the new one is made.

Refused, with the reason on the row: what does not decode, over 30 seconds (cut
there it would end mid-word, unnoticed), silent, under 0.8 s, over 50 MB (thirty
seconds of the largest there is, 192 kHz stereo in 32 bits, are 46), not read in
30 seconds.

A take's trimming is not used on a file. It counts as speech what stands 10 dB
above the take's own quiet, the room between the words; a file has no room in it.
On sound made up on a computer (2026-12-21) that rule called music at a steady
level silence, cut the 2 s of music before the words spoken over it, and cut 1.5 s
of a fade-in. A file loses only what is under -50 dBFS at its ends, and all of
those stayed whole. Its level is evened as a take's is.

**The beep** after the greeting can be switched off (1.22): a greeting that says
when to speak, or a file with a beep of its own, needs none. The app says beep or
not with each go-ahead and each test call it arms, in one byte at the end; only a
0 leaves it out. Not in the machine's settings, which would have been one place:
a recorder from before the update takes a line with a field more for "off", and
the machine would have been silently off until that recorder was replaced, days
later away from Wi-Fi. That recorder beeps until then. Switched while a call
rings, the call goes by what was set as it began to. The half second before the
beep is played all the same: a phone that mixes the greeting into the recording
still has its last word on the way as the track ends. But everything counted from
the beep's end - the message's start, its length, the silence with no limit, a
test's sound of the caller - is then counted from the greeting's own end, as a
caller who hears no beep speaks as the words end. A greeting played again
after a move to Wi-Fi has no beep either.

**Whether it works on a phone** is found out, not assumed. Android's own answer
said yes on the Honor for a route that failed, so the app checks three ways:

1. Without a call: the recorder holds the permissions, and the phone's audio
   setup declares an in-call music output. The emulator declares none (Android
   17, 2026-10-22), nor does the published audio setup of a Huawei Kirin 970
   (read, not tried on a phone); there only Android's call-screening route is
   left to try, which reached nobody on the Honor.
2. A test call: someone calls, or the recorder dials a line that answers by
   itself. The recorder checks the greeting played on the in-call music output,
   at real-time pace (the route that failed was consumed three times too fast),
   and looks for a check tone in the phone's own recording of its side - which
   proves the route when found, and proves nothing when not: on the Honor's 2G
   calls it never was, though the caller heard it. An armed test is kept until
   it is read (until 0.30 it went with the screen that armed it, and one
   closed while arming went unread): the screen opened again, or back at the
   front, asks the recorder how it went, and the recorder keeps that until
   the next test. One restarted since keeps none, and the screen says so; a
   recorder that cannot be asked, or a call still under way, leaves the test
   for the next opening, and it is read before another is armed. One test is
   armed at a time, an arming that outlived its screen included, and a
   screen opened while it is under way shows the test once it is noted, or,
   if it armed nothing, why. Each arming carries an id, the test's window's
   end, and the recorder names its results with it (since 0.31): an arming it
   did not answer is read back - armed, and watched, or not - and a result
   that is another test's is never read as this one's. The recorder answers
   an arming before an outgoing test's call goes out, and gives the check that
   the number is no emergency one two seconds, counting one not answered by
   then as one. Until 0.31 it checked with no time limit and placed the call
   first, and said nothing of whose its results were, so an arming it did not
   answer was told as "may have armed", and not watched; a recorder before
   0.31 still is. Each result is acted on once, and the question below is
   asked until it is answered, put aside, or a new test is armed. What answers a tap on
   the answering machine - an arming, the carrier's answer, a take's upload,
   a delete the recorder missed - and, while its screen is shown, a test
   call's ending and a setting that did not reach the recorder, is a
   snackbar as well as a line in Diagnostics' log; the rest, such as the
   checks run on opening, is the log's alone, as all of it was until 0.30.
   The screen that arms
   or watches a test greys the greeting's Delete meanwhile: with no greeting
   the recorder answers no incoming call, a test's included, and an outgoing
   test plays nothing (until 0.30 the screen then waited out an incoming
   test and said no call came, or put the route down as not working on an
   outgoing one).
3. After a test someone made, one question: did they hear it?
4. Whether a message would be kept (1.15): [its own section](#whether-a-message-would-be-kept).

Results are kept per call type - 2G, VoLTE and Wi-Fi Calling take different
paths; a call Telecom marks as on Wi-Fi is Wi-Fi Calling (above), any other is
named by the voice network type, as before - each with whether its test went
through the mixer, where the route is the call-screening one whatever the
phone's (since 0.31), and what it showed of a message (since 1.15,
[below](#whether-a-message-would-be-kept)), and *Copy a report* puts the phone
and the results on the clipboard for a report, with nothing about any call. On
the Honor, VoLTE could not be tried: its carrier would not register it for
VoLTE.

**Your carrier's voicemail** takes unanswered calls after its own timer, so the
answering machine has to answer first. The recorder can ask the carrier for that
timer (`getCallForwarding`, 6 to 18 seconds on the Honor), and, on your tap,
make it wait the longest it allows, 30 seconds, keeping your carrier voicemail
for calls JemRec does not take. That timer is the carrier's, on its network:
it outlasts JemRec, which does not keep what it was before.

## Whether a message would be kept

A test call's verdict (the answering machine's stage 2, above) says the
greeting reached the caller; this says whether the caller would reach the
recording. The recorder notes whether the test's recording stopped (a failed
read, or nothing delivered for 5 s - `StallWatch` - back since or not), the
sound after the greeting and its beep (from 300 ms past the end, the mute's
settle, for the beep's own tail; chunks at or above -45 dBFS, as the machine counts a caller's
words), and the capture form the call got (`CallForm.said`: stereo, mono, or
stereo with mono refused). The app files per call type: the recording stopped;
nothing of the caller after them, under half a second of sound (an
incoming test only: someone was asked to speak); or the caller's side
recorded. Each is kept until a newer test of that type tells, and a stop goes
once one runs through, even one that could not judge the caller's sound (an
outgoing test into silence). A stop or a silence puts a **Messages** row under
Test call naming *Phone calls in mono* the other way - not for a call through
the mixer, where the setting is not used, nor where the phone would not open
mono, nor once the switch no longer asks for the form tested. Its tap shows
the switch in Settings only where it names it. After a stop the caller is not
asked whether they heard the greeting: it was not played into a dead
recording, or was cut short, and a No would move the greeting's route, which
is not what failed.

Why: the Redmi Note 10T in [Phone calls in mono](#phone-calls-in-mono). From
the code, a capture's form can fail a call the machine answers in two ways:
the recording stops (no greeting is played into it, and the test said only
INCONCLUSIVE), or it runs without the caller (the test passed, and the message
is silent). Which one that phone met was not measured. Left out:
- A notice after a real message whose capture was exact zeros, BCR's
  rule (`RecorderThread.kt`, `wasPureSilence`): it waits for that
  measurement, as a dead capture there need not be zeros.
- Mono for every call the machine answers: on a Sony Xperia XZ2 Compact
  VOICE_CALL in mono was "pure silence" where stereo held both sides
  ([BCR #943](https://github.com/chenxiaolong/BCR/issues/943)).
- Reopening in mono mid-call: one form per call, and never two call
  captures at once ("Phone calls in mono").

No other recorder answers calls (ShizuCallRecorder, CallVault and BCR,
searched 2026-12-02), so none tests this. BCR and ShizuCallRecorder
([#138](https://github.com/kitsumed/ShizuCallRecorder/issues/138)) delete
a recording that was silent throughout (BCR, every sample zero) or for
its first 25 s (ShizuCallRecorder); a recording that stops, or a caller
missing from a capture that carries the greeting, is no such silence.

## A call you did not take is a missed call

**Since 1.16** (issues #138 and #174), a call the answering machine took,
unless you took it over or hung up, is a missed call in the phone's call
log, message or not. When a caller hangs up during the greeting without a word, you get
JemRec's own *Missed call* notification. Until then Telecom logged every such call as
answered, which it was: no missed call in the phone's history, no
notification, no light. A caller who hung up at the greeting left no trace
outside the Calls tab.

**Why the call log, and not the dialer's own notification.** Telecom picks a
call's type once, as it ends: an incoming call is missed only if its
disconnect cause is MISSED, and only then does it ask the dialer for its
missed-call notification, with a broadcast that only the system may send
(AOSP `CallLogManager`, `MissedCallNotifierImpl`, `BroadcastController`, read
2026-12-06). No app can send it later, and neither can the shell. But the
call log's provider asks only for `WRITE_CALL_LOG` to change a row, and the
shell holds that permission. So the recorder, as the shell, changes the
call's type to missed at the call's end, and the dialer lists the call as
missed.

**Which calls.** Every call the machine took that you did not: a message, a
hang-up during the greeting, and a greeting that could not play. A call you
took over (*Talk to them*, unmuting, answering a second call) is yours, and a
test call is your own: both stay answered. So does a call you hung up
yourself with *Hang up* on *Taking a message*: you saw it, as Telecom keeps
a call you turn down apart from a missed one (`REJECTED_TYPE`), and it gets
no *Missed call* either. Only the recorder knows whether its *Hang up* acted
(a tap can come as the call ends), so it says so in the recording's file
name, `_byuser`, and the app reads that for the notification: a flag of the
app's own was lost with its process, and set for a tap that came after the
call was over (1.16's review round 2). The save reads it too, for the Calls
tab: there the caller's hang-up during the greeting is missed (a red arrow)
and yours answered, so the words say who, **You hung up at the greeting**
(the ledger's `u`, apart from the caller's `g`), as long as the caller's:
"You hung up during the greeting" was cut short in Deck and Multitrack on
the Honor. Both said "Hung up during the greeting" until the Honor showed
them side by side (2026-12-06). A message ended because JemRec was
uninstalled stays answered too: someone is at the phone. So does a call
that lasted under a second, which
Telecom logs as 0 s: so it logs every missed call, and marked, it could not
be told from one (below). Others that answer for their
user do the same. Avaya's desk phones log an auto-answered call nobody
touched as missed, and a carrier's voicemail leaves a missed call. Pixel's
*Take a Message* files its calls among the missed and declined ones.

**Which row** (`MissedMark`, plain Java with its tests). Telecom dates a call
from when it made it, before the call's filters run: a block list, a
screening app, up to 5 s in all (`Timeouts.getCallScreeningTimeoutMillis`).
It writes the row once the call is over. The recorder waits up to 15 s for
a row that is incoming, dated from 6.5 s before the ring it heard to 1 s
after, no longer than the call it answered (with 2 s to spare), and written
since the call rang. The ring's wall-clock time is read as it rings, so a
time correction during the call cannot move the window. Telecom stamps the
row by the clock as it writes it, so where a correction set the clock back
during the call, the row is accepted from the ring as the clock at the end
puts it.
The provider stamps every write in `last_modified`, and the first look can
come before Telecom's write, when only earlier calls' rows are there. If
more than one row fits, it takes the one nearest the ring. It changes that
row alone, `WHERE _id=? AND type=1 AND date=?`, so it can change no other row
and nothing twice, and then reads it back, once more if that read did not
show the row. It runs Android's own `content`
tool, as it runs `cmd` and `dumpsys`, and logs what the tool printed when
the mark fails: the tool prints a provider's refusal and still exits 0. A
recorder replaced, or debugging switched off, at the call's end waits for
the mark first. For a call the recorder recorded, the last call's part of
*Copy a report* says what came of it: marked, left answered as under a
second, could not be marked (a phone whose call log refuses the change),
could not be read back, or no entry found.

**The duration is kept**, and it tells these rows from Telecom's own: Telecom
writes every missed call with 0 s ("Rejected and missed calls have no age",
AOSP `Call.getAgeMillis`). So JemRec reads a missed call with a length as the
answered call it was (`CallLogRows.answeredByMachine`). Its message is named
after its caller. The Calls tab shows one that left no message as missed,
with what came of it under it: **Hung up during the greeting** or **Greeting
could not play**; one that left a message shows as that recording, as any
recording does. The check for calls that went
unrecorded still counts it. A call of 0 s is never marked, so every marked
row has a length.

**Measured** on the Android 17 emulator (Google Phone) and the Android 12
emulator (AOSP Dialer), 2026-12-06, with the change made by hand as the
shell: the row became missed and kept its duration, and both dialers listed
it as missed. No notification came at the change. After a reboot, both
dialers posted their own *Missed call* for it: Telecom posts one at boot for
every missed call nobody has seen.

**Measured on the Honor** (Magic 8 Pro, MagicOS 11, Android 17, Google
Phone), 2026-12-06, the debug build of 1.16, real calls from another phone.
The 13 missed calls already in its call log were all 0 s. Two callers who
hung up during the greeting: each row marked missed with its length kept
(4 s, 5 s), dated 312 and 293 ms before the ring the recorder heard, and
JemRec's *Missed call* posted. A message: marked missed (17 s, 268 ms before
the ring), its notification, no *Missed call*. A call taken over with *Talk
to them*, and one ended with *Hang up* during the greeting: both left
answered, no *Missed call*. Google Phone listed the marked calls as missed.

**The notification**, for a hang-up during the greeting only: a message has
its own, and a call you hung up yourself has none. *Missed call from X*
gives the contact's name, else the call log's, else the number. The call is
found in the log as a recording finds its call (`CallLogLookup.callFor`):
leaving out the entries other recordings' calls claim, saved or still on
the recorder, as the closest entry before Telecom writes this call's is the
call before it. It is posted on its own channel, *Missed calls*, with a
sound and the light on, on a phone that has one. *Call back* opens the dialer
with the number, and a tap opens the Calls tab. The button names the
default phone app, as Telecom gives it when the notice is posted: Android's
"Pending intents" risk page asks for the package set, and CodeQL counts an
intent with it as explicit (PR #188). With no default phone app there is
no *Call back*. On the lock screen it says
only *Missed call*. With a withheld number, or without call-log access, it
says *Missed call* and has no *Call back*. There is one per call, kept until
dismissed. Its tap leaves *A call was not recorded* up. Since 1.16 the
*Messages* channel has the light on too. Android sets a channel's light only
when the channel is made, so it is a new channel that takes the old one's
importance, sound, vibration and badge; not its lock-screen or Do Not
Disturb setting, which only the system sets
(`NotificationChannel.setLockscreenVisibility`). The messages up on the old
channel stay there: posted again on the new one, each would alert a second
time, as the old channel's delete can take the old notification down before
the new post lands, which then is a new notification (AOSP
`NotificationManagerService`, read 2026-12-06). Deleting a channel, even one
that is not there, also cancels every snoozed notification of the app,
whatever its channel. So JemRec deletes a channel only if it is there, and
only while nothing of its own is up or snoozed but its ongoing
notifications; the app's list of its notifications holds the snoozed ones
too (`deleteChannelWhenSafe`). Until such a moment the old channel stays,
called *Earlier messages*.

**Not covered.** A call whose recorder was lost mid-message, and hung up by
exact call tracking, is not marked: the recorder that would mark it at the
call's end is gone. After a reboot the phone app posts its own *Missed
call* for every marked call not yet seen in its call log, on top of
JemRec's: the recorder changes the row's type alone, and leaves its new and
read flags as Telecom wrote them. Calls from before 1.16 are never touched. Right
after the update to 1.16, the recorder an earlier version started goes on
until JemRec replaces it at its next start of the recorder: when JemRec is
opened, at the keep-alive's next run (every 15 minutes or more), or sooner,
as when Wi-Fi comes back; never once a call is answered, and, as any start
of the recorder, with Wi-Fi or Start without Wi-Fi. Until then calls are not
marked, and a *Hang up* during the greeting is taken for the caller's, with
its *Missed call*: the old recorder's file names have no `_byuser`. And if
Android ends JemRec between noting a hang-up during the greeting and
posting its *Missed call* - up to about 7 s, as the post waits for the call
log's row (8 tries, a second apart) - that call gets none: the recorder's
copy is deleted by then, or the next collection drops it as already noted
and posts nothing (`RecordingSaver.dropFromDaemon`). The call log still
lists it missed. Both
are known limits (the user's choice, 2026-12-07). There is no switch: a missed
call is what the phone would show if JemRec had not answered.

## The Calls tab

Beside Recordings, a Calls tab shows the phone's call log, under the same
Today, Yesterday and Earlier headings as the recordings. A recorded call has
the play mark and plays on a tap, like the Recordings tab. A call without a
recording says why, where JemRec knows:

- **In Recently deleted**, or **Recording deleted** - recorded, then deleted.
  The second is known for a week: the call ledger's entries are read for
  their week only - each by the latest call it accounts for, a call begun
  while its recording ran included - also where nothing was written since
  to drop the older ones (until 1.19.1 those were read on).
- **Recording out of reach** - recorded, and in no list while the place it
  was saved in did not answer: a chosen folder moved, deleted, on a drive
  taken out, or its access taken back; MediaStore giving no cursor; or a
  folder chosen before, which JemRec no longer reads. It may be there
  still, so it is not said deleted; with no mark, in the plain colour.
  Until 1.19.1 it read **Recording deleted**. Known for the same week. One
  JemRec deleted for good - Recently deleted's Delete, or a yes to
  Android's question about it where its row is gone after (Android answers
  yes to a delete that failed too: MediaProvider's PermissionActivity) -
  with no copy by its name still listed, has its ledger entry marked gone,
  found by the start the saver noted, which is the entry's own, and reads
  **Recording deleted** whichever folder is chosen after; one deleted by
  another app from a folder JemRec no longer reads is out of reach, as
  JemRec cannot know. The 30 days' purge marks nothing: a recording waits
  there 30 days, the ledger keeps a week. A call that only rang - its
  recorder's file never saved - is marked gone as it is noted.
- **Left out by your settings** - a call *Whose calls to record* left out.
  Also known for a week.
- **Too short** - under five seconds.
- **Recorded, not saved yet** - on the recorder: being written, or waiting
  for the app's save. Every call reads so from its hang-up until its save
  (below). One the hang-up's save missed is collected when it can be: after
  a restart, the next Wi-Fi; after a hang-up whose hand-over did not land,
  the next pass.
- **Recording was off**, **Phone calls off** (1.24), or **Ask first, not
  recorded** - from a record of the switches and the mode that JemRec keeps
  from 0.12 on. **Recording was off**
  also for a call that ended with recording switched off: its recording is
  dropped then - by the switch at the hang-up, or by that record at a save
  after it (`SavePlan.switchedOff`) - and until 1.16.1 the tab read the
  switch at the call's start alone, and said **Not recorded**, in red, for a
  week. Since 1.16.1 each drop - at the hang-up, at the save before the
  write (`SavePlan.switchedOff`, by Telecom's end) or after the read
  (`SavePlan.offAt`, by the recording's end) - is noted in the ledger as it
  is made, and the tab reads what was done: each call Telecom says the
  file held - the file's own from the file's start, another from its
  answer (a second past the revive at the earliest, in a part joined
  mid-call) - to Telecom's end, or, at the hang-up, to the wake where
  Telecom has none yet; an own call never answered, 0 s (`SavePlan.switchedOffNotes`, shared by
  the hang-up and the save); or each part written. Without
  Telecom's account the hang-up notes one entry, the file's start and its
  length to the wake, which holds call waiting's other call, and nothing
  for a part joined mid-call, whose way and call are a guess then. The
  hang-up reads the switch as it handles its wake, seconds after the call
  ended, not at the end: turned off in between, a recording made with the
  switch on is dropped, and its call reads **Recording was off** - for a
  joined part with no account from Telecom, **Not recorded** where its row
  is stamped, and **Recording was off** where it is not and the 30 s after
  the log's end hold the wake (a known limit, from before 1.16.1). A file
  whose name says its fate - the answering machine's test call, a message
  hung up or failed at the greeting - is not dropped as switched off: the
  saver drops it for that, and each is told as on any collection: a
  **Missed call** for a caller who hung up at the greeting, the greeting's
  failure as an alert, a test call not at all. A call with no drop noted - switched off during its ring or its
  dialling, or in Ask first before the tap - reads by the switch as it
  ended: its end by its row's stamp, as the log's length leaves the ring
  and the dialling out, which is a guess where something wrote the row
  again after the call (below); with no stamp, the log's end and 30 s
  after it. Switched off and on again during a call, its recording is
  kept, and a call that then has none still reads **Not recorded** - so
  too one with a stamp switched off and on just after it; with no stamp,
  an off within the 30 s reads **Recording was off**.
- **Hung up during the greeting**, **You hung up at the greeting**, or
  **Answering machine test** - a call the answering machine answered that
  left nothing to keep: the caller said nothing before hanging up, the user
  tapped *Hang up* during the greeting before the caller said anything (named
  by the recorder, `_byuser`), or
  it was a test, whose recording is not the user's. A message itself is a recorded call, marked **Message**.
- **Greeting could not play**, in red - the answering machine answered and hung
  up without taking a message: the greeting would not play, the microphone
  would not mute, or the call's audio never came. The user is told then, by
  whichever collects the call: the hang-up's save, or a later pass.
- **Not recorded**, in red - recording was on and automatic, and still nothing
  was saved. This is the one to worry about. Said only for the last week:
  past that, a recording deleted or a call left out looks exactly the same.
  A call whose recording had no call audio in it reads so too, as its notice
  said ("No call audio came through"; the self-test is the next step), in
  Ask first too, where the user had said Record: the ledger notes it as a
  kind of its own, `e`, for each call the file held as the saver found it -
  a part joined mid-call by its call's start and way, not its own start and
  the recorder's guess at the way, which took another call or none; a
  messenger's file not at all, as no phone call's. Until 1.16.1 it was
  noted as a recording of 0 s, by the file's start, and read **Recording
  deleted**.
- **No recording** - from before that record began, with no guess at why;
  or made while setup was being done again after Start fresh, or begun
  recording automatically and ended while it was being done again, its end
  read as for **Recording was off** (`CoverageHistory.State.SETUP`, 1.21);
  one begun off or in Ask first reads as it began.

**Right after a call.** The recorder writes the call's file until it has
seen the call end; then the app saves it: the recording published, the
call noted in the ledger, the recorder's copy deleted. The tab says
**Recorded, not saved yet** until the save, then shows the recording - 3
to 4 s after the hang-up on the Android 12 and 17 emulators
(`after_call_status`, shrunk build, 2026-12-07). Until 1.16.1 it said **Not
recorded**, in red, until the file closed - the recorder's list left out
the file it was writing - and then **Recording deleted** for one reading
the save fell inside, its recordings read before the publish and its
ledger after the note (the same emulators, the same day). Now the recorder
lists the file it is writing too (`open <name>`, which the app never
fetches), and the tab reads the recorder's list and the ledger before the
recordings (`CallHistory.before`): wherever the save's steps fall among
the reads, the call is on the recorder or among the recordings
(`CallHistoryTest`, every order; `after_call_status` on the emulators).
Recordings/JemRec and its trash are read in one query, each row's
`IS_TRASHED` saying which: in two, as until 1.16.1, a recording restored
from Recently deleted between them was in neither, and its call read
**Recording deleted** for that reading.

The same holds for the calls that share a file or have none to keep:

- **A call soon after another's recording** - calling straight back, or a
  waiting call picked up once the first is over - is not in the first one's
  file. The recorder never closes a file with a call up, so a call in one was
  up while it ran: it began by the file's end, and its talk fits before that
  end; or, in a file cut short under it, it was answered before the end, by
  the time its row was written less its talk (`CallMatch.upWhileItRan`, for
  the tab and the missed-call check alike). Until 1.30 any call begun by five
  seconds past the end counted as in the file: a call back 0.8 s after the
  file's end read **Recorded** and played the call before until its own
  recording was saved, and one that was not recorded at all read so for good
  and was never told of (the Android 16 emulator, 2026-12-30: `quick_redial`;
  `QuickRedialTest`). A call with a file of its own - on the recorder, in
  Recently deleted or, for its week, in the ledger - was not in the file of
  the call before, and one with a part of its own, saved by a recorder started
  again mid-call, is in no other call's part: it reads by its own
  (`CallMatch.ownCalls`). Left out by the rules, or its recording deleted, it
  read **Recorded** with the first one's before 1.30, and does so again past
  that week where it was answered while the first was up. A short waiting call
  can fit before the end by its talk alone though its row says it was answered
  after it. The row may have been written again since, so with no file of its
  own it reads as in the first one's, and is not told of, a known limit: it
  takes a waiting call picked up as the first ends, over within five seconds
  of it by its talk, and a recorder lost. Another: a file's end is its start
  and the length of its sound, too early where the capture left some out - the
  whole ringing on the Pixel of issue #40. With call tracking on each call has
  a recording of its own; with it off, a call waiting answered there in the
  file's last stretch reads **Not recorded**, and is told of.
- **Call waiting.** One file holds both calls. The list's entry for a file
  on the recorder has no length, so until 1.16.1 the call the file did not
  start with read **Not recorded** until the save. Now the open file holds
  every call begun after it started - the recorder writes one file at a
  time - and a closed one waiting for the save holds the calls begun during
  a call it holds, by the call log's times (`CallMatch.waitingHolds`). The
  open file's own call is not in the call log until it ends (Telecom's
  `CallLogManager` writes the row then), never the nearest call of its
  way: that was the call before, up to three minutes earlier, which read
  **Recorded, not saved yet** in place of its own status until the save
  (review round 2). Nor, by its log span alone, the call before: a call
  the caller hung up 5 s into the greeting, called back seconds later,
  read so through the whole callback. The file's own call is told by when
  its row was written: Android's call-log provider stamps every insert and
  update (`LAST_MODIFIED`, AOSP ContactsProvider
  `DbModifierWithNotification`, android12-release and main), and the own
  call's row is written after the file began, a call before's usually
  before it (`CallMatch.openOwn`). Usually: the stamp is every write's,
  not Telecom's insert alone - the answering machine marking a row missed
  (within about 15 s of its call), a dialer caching the caller's name or
  marking missed calls read (AOSP Dialer's `CallLogCacheUpdater`,
  `CallLogQueryHandler`) - so a call before written again after the file
  began reads **Recorded, not saved yet** until the file closes; without
  the ring's length nothing tells it from a long ring. Where the stamp
  says nothing - 0, or before the row's own logged end, as after the clock
  stepped back - the log's span decides, as before. Either way it is a
  guess, and anything the ledger noted of the call - **Hung up during the
  greeting**, **Left out by your settings** - wins over it
  (`CallHistory.classify`).
- **The answering machine's test call.** Its recording is not the user's.
  The recorder used to delete it as the call ended and then wake the app to
  note the test, and until the wake landed (up to three tries of 10 s, or
  never, with the app frozen or killed) the call read **Not recorded**, in
  red, and where the wake never landed the missed-call check would tell the
  user so (read from the code). Now the recorder keeps
  it under a name that says it is a test (`_test<ms>`, with the call's
  length) until a save takes it: the save notes the test, then deletes the
  file, as for every recording it drops, and the call reads **Recorded, not
  saved yet** and then **Answering machine test**
  (`test_call_wifi` on the emulators).
- **A recorder from before 1.16.1** sends no `open` line and deletes a test
  call's file itself. Until the app replaces it, at its next revive with an
  ADB session ([Inside the recorder](#inside-the-recorder)), a call
  reads **Not recorded** until its file closes, and a test call until the
  wake lands, as before.

Missed, declined and blocked calls are marked as such. So is a call the
answering machine took that left no message, missed in the call log since
1.16, with what came of it under it
([above](#a-call-you-did-not-take-is-a-missed-call)); one that left a message
shows as its recording. Calls Google Meet puts
in the call log are not listed: they are not phone calls (above). The tab needs
call-log access, the same optional permission that names callers in the list.

**Finding a call.** Both tabs can be searched - by name or number, and on
Recordings by the time the row shows - and narrowed by chips: favourites,
kept, messages, and on Recordings the phone and each messenger, on Calls the
calls that connected and were not recorded. Chips of one kind widen (WhatsApp
and Telegram), chips of different kinds narrow (and favourites). A chip is
drawn only where it would leave some of its list, not all of it and not none:
one that would change nothing is noise, and one that would empty the list is
a trap. One that is on stays, so it can be turned off. Whether a chip is
drawn and what it leaves are one rule in the code, so a chip offered never
leaves something other than it promised.

A number is found however it is typed (1.30). What is typed is looked for as it
stands, and where it is nothing but a number's own characters with five digits
or more, by its digits too, less the zeros it begins with: *050 123 45 67* and
*00380 50 123* find +380501234567. A row's number of seven digits or more is
found too when it ends what is typed: *+380501234567* for a call that has
0501234567. Until then only what stood in the row was found, so a number typed
with its spaces, or as it is dialled at home where the country's code does not
end in that zero (07700 900461 for +447700900461), found nothing. Fewer digits,
or a time - 16:02 - are no number: read as one, 1602 would be in many. Not
found: Russia's 8 for +7, a digit that is no zero.

A narrowed list says so. A line under the chips names what narrows it - whose
calls they are ([below](#all-calls-with-one-person)), each
lit chip, what is typed - with how many of how many are shown, and *Show all*
turns every chip off and folds the search away - over a list with nothing
in it, on either tab, there is nothing to narrow and no line; and a chip
lit past the row's edge is scrolled into view as the screen opens. On the Honor
(2026-10-23) Messages was lit off the screen's edge and the list showed 2 of
52 with nothing saying why: recordings that seemed gone. The row's chips
cannot all be in view on a phone with three messengers; the line can.

**A call in parts** (1.14). A call a lost recorder left in parts - the part
cut when the recorder was lost, and the one a revived recorder began while
the call was up, which carries its call's start (`JEMREC_CALL`) - says on
each of its rows which part it is: *Part 1 of 2*, on both tabs and in every
look. On a row short of room the time gives way first, then the part. The
parts are counted among the recordings listed (`PartNumbers`), the trash's
not, and a phone call's only: the joined parts of one call start that went
one way, and before them at most one part not joined - one that went the
same way, began in the window the list's labels go by (`CallMatch.sameCall`:
from 30 s before the call to 3 minutes into it) and before the first joined
part, and ended after the call began - it was recording when the recorder
was lost during the call, where an earlier call's that stopped early ended
before (its length read where the list has it) - the closest to the call's
start. A call has only one such part, every later one being joined, and a
later call's recording that stopped early, a part too, began after this
call's joined parts. A part alone - stopped early, or joined with nothing
recorded before it - is not numbered: there is no other to count it against.
Until 1.14 the parts were rows with nothing to tie them; the mark was kept
and never drawn (1.4).

## Whose file it is

A folder you choose may hold more than JemRec's recordings - another
recorder's calls, voice memos, music - and you can rename any of them. So may
Recordings/JemRec, where JemRec may read audio files. JemRec lists every `.ogg`
in the first and every audio file in the second, and takes for a phone call only
what it knows to be one (`Recording.phoneCall`): a file with a name JemRec gives
a phone call, or one whose notes say it was a call. That one answer decides
whether a recording is looked up in the call log for its caller, whether it
stands for a call on the Calls tab, whether it counts among a call's parts, and
what the row, the details, the Phone chip and the media controls call it.

Until 1.29 each of them asked only whether the name said a messenger, and took
the rest for phone calls. The row's marks and the chip changed in 1.29, the
others in 1.29.1. Each fault was made to happen in a test first (2026-12-28):

- **Another app's file.** One named by its date and time was matched to a
  call by its time, as a call made. Its row had the name, photo and star of
  whoever you had called at about then. On the Calls tab it played for that
  call, over JemRec's own recording where it began later, and a voice memo
  running as a call began made a call JemRec had not recorded read as
  recorded. Now it has its time and nobody's name, and plays under that.
  Files of ShizuCallRecorder and CallVault are such: by default they are named
  `20260825_130207.420+0300_out_` and the number or the name, of which JemRec
  reads the time and nothing after it.
- **A recording you renamed**, its date and time kept, is still its call's by
  its own tags ([marks inside the
  recording](#marks-inside-the-recording)): which way the call went and when it
  began. Both are on it before anything is worked out from them
  (`RecordingMarks.withNoted`). Until 1.29.1 the direction was put on after the
  call log was asked, so a call that came in was looked for among the calls made,
  and had no name, or that of somebody you had called a minute before. A part of
  such a call was counted among the calls made too, and neither it nor the call's
  other part was numbered. With no date and time in its new name it is any file.
- **A messenger recording you renamed.** Its name no longer says the app. A
  caller in its tags does: a phone call's tags have never named one, in any
  version since they began (0.19.2). So it has that caller, and is no phone
  call, also where its new name keeps the `_in` or `_out` of one. Two cannot be
  told apart from a phone call's: one whose notification said which way the call
  went and not who, and one an earlier version had read already.
- **One renamed that has no tags** - saved before 0.19.2, or at a retry on a
  phone with no room - cannot be told from another app's file, and goes with
  them. Until 1.29.1 it had its caller where the call was one you made.
- **One in Recently deleted as JemRec is installed again** is unknown until it
  is restored: tags are read of the recordings listed, not of the trash. Till
  then one you renamed has no caller, and its call reads *No recording*; a
  messenger recording renamed to the name of a phone call passes for one.

What another recorder's name says of the call is not read, unless it is written
as one of JemRec's own: CallVault's preset for Honor's Phone app is, and such a
file is taken for JemRec's. Others match by time too, as JemRec does its own
recordings. CallVault takes a recording's length, and its arrow where the name
says no direction, from the call-log entry nearest its start, within two
minutes, and the number for a contact's photo where neither its name nor its
notes have one (`CallDurationLookup.kt`, `ContactNumberSources.kt`) - but audio
you bring in is "never a call" to it (`CallOrigin.kt`). Ever-Call-Recorder looks
for the number of a call it has just recorded the same way, where the phone gave
it none. BCR and bcr-gui go by what was written as the call was recorded (their
source, read 2026-12-28).

The emulator check `other_apps_files` has the first two in one chosen folder: a
sound named by its time beside a call made, and an incoming call's recording
renamed.

## Reading the lists

The recordings and Recently deleted are read again each time JemRec comes to
the front, after a save, and as the Calls tab is opened; the call log with
them while that tab is up. They are read from the phone itself - Android's
media index, the chosen folder's provider, app storage - and never from a
stored copy, which could show a recording whose file is gone. Until 1.19.2
that took 32.6 s with 2,000 recordings in a chosen folder, at every opening
and every return (issue #211; the OnePlus 13, Android 16, the shrunk build,
the recorder switched off, 2026-12-18).

| Recordings | 1.19.1 | 1.19.2 | 1.19.2, the first time |
|---|---|---|---|
| 22, the standard folder | 2.6 s | 0.16 s | - |
| 100, a chosen folder | 4.1 s | 0.2 s | - |
| 500, a chosen folder | 10.1 s | 0.4 s | 0.8 s |
| 1,000, a chosen folder | 17.5 s | 0.6 s | 1.3 s |
| 2,000, a chosen folder | 32.6 s | 1.2 s | 2.4 s |
| 2,000, the Calls tab opened | 43.9 s | 1.1 s | - |

From JemRec's process starting to its list on screen, the mean of two
openings or more; the first time for 1,000 and both of the Calls tab's once.
The Calls tab's are from the tab being opened, in 1.19.1 with waveforms being
worked out beside it, as they were after every opening. Each chosen folder
had the standard folder's 22 beside it. The first time is of files Android's
media scanner knew already, as it does a recording JemRec saved (below). A
slower phone takes longer throughout; how much was not measured.

**Each recording's length is read once.** Android's media index gives the
length of a recording in the standard folder with the listing. A chosen
folder's provider does not, nor does app storage, and JemRec opened every
file there at every reading, one after another, with Android's
`MediaMetadataRetriever`: 14.6 ms a file. Now the length is remembered
(`RecordingLengths`), in a preferences file of its own under a hash of the
recording's name, size and date: a file written since - the keep mark writes
its file - is another to it and is read again, and no name is kept, which can
hold a caller's. Moved to Recently deleted and back a recording keeps all
three, so nothing is read. A length not found is not kept, and is asked for
again at the next reading; what is no longer listed is forgotten, but not
while the folder does not answer.

A new one is read from the file's last page: its position, less the first
page's pre-skip, is how long it plays (RFC 7845, 4.3; `OggPages.millis`), so
the first page and the last 64 KB do, however long the call. Android's own
reader goes over every page of the file to say the same (AOSP,
`OggExtractor.cpp`, `buildTableOfContents`). Four files are read at once
(`sideBySide`), most of the time being another process's: Android's own
folder provider hands each file to the media scanner before it opens it
(AOSP, `FileSystemProvider.openFileForRead`), which passes over one whose
size and date it knows (`ModernMediaScanner`). One it does not know, as in a
folder copied to the phone and not scanned yet, is scanned then, 11 ms a
file: the first opening of 2,000 such took 23 s, once. A recording JemRec
saves there is scanned as it is saved. For 500 recordings: 7.0 s as it was,
3.3 s by the last page, 0.33 s by the last page four at once.

The number is Android's own, rounded as Android rounds it: the same for those
500, and for five files paged as JemRec pages a recording, now and before
1.2, which end on half a millisecond (1013.5 is 1014) where the 500 end on a
whole one. A recording from before 1.2 says where its last packet starts, 20
ms short, and is given as that, as Android gives it: no row's length changes
by who read it. What the last page does not settle - another kind of file,
one cut short or damaged, a place that gives no file to look at the end of -
Android's reader is asked, as before. New lengths are kept 200 at a time, so
a first reading cut short goes on from there, and two readings at once open
each file once between them. The tags of recordings JemRec has not met yet,
all of them after a reinstall, are read four at once too.

**The lists do not wait for the recorder.** A reading took in the lists, the
settings and whether the recorder runs, and put them on screen together.
With the recorder down or switched off the last takes 2.4 s: five tries, so
that one slow answer is not taken for a recorder that is gone
(`DaemonLauncher.isRunningConfirmed`). Now it is two halves side by side
(`Reading`), each on screen as it comes: what the phone holds, and what the
recorder says. With JemRec on the header needs both, and says **Checking...**
until both are in; nothing is started over a recorder not asked yet, and one
found down is started again at once, whether the lists are in or not. Nothing
in the lists' half asks the recorder anything, but the Calls tab's, which has
to know what is being saved: one that hangs holds that tab a few seconds. An
older reading's half never goes over a newer one's. And setup's check, for a
phone already paired and set up, no
longer asks whether the recorder runs: it is the same answer either way.

**Waveforms only for the rows on screen.** After each reading the list went
on to work out a waveform for every recording without one, newest first: 0.05
to 2.6 s each, 0.3 s on average, so ten minutes and more for 2,000, up to
four decoders at a time. It came after the list, so it held back no first
opening, but while it ran the next reading's opening of the files took 43%
longer (40.2 s against 28.2), and a row scrolled to waited behind every newer
recording. Now a row with none asks while it is on screen
(`RowsWithoutWaveform`), and those are worked out, newest first, one at a
time (`WaveformFill`). One that cannot be decoded, or not kept for want of
room, waits half an hour and holds up no other.

**A chosen folder is asked for less**: which files have Android's restore
flag, only from Android 17, where it means something
([keeping and deleting](#keeping-deleting-and-cleaning-up)). The
listing of 2,000 files went from 1.1 s to 0.8 s.

**A reading that does take a while says so**: after half a second a progress
circle stands where the list will be, where it was a blank. Material has no
indicator for what takes under 200 ms (m3.material.io, Progress indicators,
read 2026-12-18).

**Not a stored list.** CallVault keeps every recording in a database and
shows that at once (bcfab70). It would win what is left, the folder's own
listing - about a second at 2,000 - for a second copy on the phone of who
called and when, and rules for a row whose file was moved or is gone.
Android's media index knows lengths in a chosen folder as well, in 20 ms for
500, but only with the audio permission, and not on a memory card it has not
indexed, in a cloud folder or a hidden one.

## How the lists move

From 1.31 what changes in a list is seen changing: a tapped recording's row
grows and its player comes in under the name, and folds the same way; a call
deleted fades and the ones under it move up into its place, the day's heading
with its last call; one that is restored, or comes in, makes its own room.
0.3 s, Material's standard easing, no bounce (`RowMotion`; m3.material.io,
Styles > Motion > Easing and duration). Until then each was a jump: with its
player a row is 64 dp taller in Memo, 109 in Deck and 63 in Multitrack, and
the list under a finger was that much further down a frame later.

| What happens | What moves |
|---|---|
| A recording tapped, or its player folded | Its row grows or shrinks; what is under it goes with it |
| Another tapped while one is open | One closes as the other opens |
| Played from a notification, at the screen's foot | The list follows the row as it grows, as before |
| Deleted by hand, from a notification or by its age; restored; a new call | The other rows, to their new places; the one that goes fades in 0.1 s |
| A new call while the list is at its top | It comes in there, the first of a day with its heading |
| A new call while the list is scrolled down | Nothing on the screen |
| A chip, the search, "All calls with" | Nothing: what stays is in its place at once, what goes fades in 0.1 s |
| The app opened, a tab changed, the phone turned, a list read for the first time | Nothing |
| "Remove animations" on | Nothing: Compose takes Android's animator scale into all of it |

**The rows move by Android's list animation**, `animateItem`
(developer.android.com, Lists and grids, Item animations), and only in the
one drawing where the list has other rows than before, compared by their keys
(`rememberListChanged`). Left on, it takes every new place of a row for a
move. A player opening moves the rows under it a little at each frame, and
each of those began a move of its own: the rows came 0.1 s after the card,
and arrived 0.2 s late. A chip would send every row across the screen. Every
refresh brings another copy of the same list, so a copy is not a change: it
was, at first, and a player opened just after a refresh was late the same
way. A day's heading has the day for its key, not its place in the list, or
Today's became Yesterday's where it stood.

**Rows that move stand on the list's own ground**, so one that slides over a
row that goes hides it. Deck's and Multitrack's rows have no ground of their
own, and two names were read through each other for a tenth of a second. Only
while rows are on their way, or one that was drawn goes and fades
(`rememberListMotion`): at rest it painted the whole list twice, in every
frame of a scroll. What goes is told by the keys the list draws with, not by
the calls: a call that gets its person's name is another row, and so is a
day's heading as the day turns. The words that take the last rows' place, "No
matches" and the empty lists', stand on it too.

**A scroll is as smooth as before.** The list of 2,000 recordings flung 28
times on the Android 16 emulator, both shrunk builds, by `dumpsys gfxinfo`
(2026-12-31 and 2027-01-01):

| | Slow frames | A frame, median | The app's own part, 9 in 10 under |
|---|---|---|---|
| 1.30, five runs | 0.5 to 1.1% | 28 to 32 ms | 2.1 to 2.6 ms |
| The ground always there, every row ready to open, two | 5.1 and 8.4% | 47 ms | 3.1 and 3.7 ms |
| 1.31, four | 0.8 to 1.2% | 28 to 29 ms | 2.6 to 2.9 ms |

The ground was most of it. The rest was a row's parts that open and close,
made in all of them: a row has them only from its first opening. What is left
is under half a millisecond of the app's own work in the heavier frames, not
traced further: slow frames stay at about 1%. The emulator draws without a
graphics chip ("forcing software rendering", its log), so its whole frame is
no phone's: only the comparison counts.

On a phone nothing of it shows. An Honor Magic 8 Pro at 120 frames a second,
its own list of some 50 calls flung 24 times in each look, shrunk builds
(2027-01-01): 0.04 to 0.35% of the frames late in 1.30, 0.13 to 0.30% in 1.31.
A player opened and closed twelve times: 0.3 to 0.7% late.

**A row with a player is the same row.** Deck's and Multitrack's were each two
composables, one taking the other's place, and nothing can move between two.
Now one draws both and all between: Deck's face comes in from the list's
sides, Multitrack's clip opens from beside the photo across the lane, its
player drawn only as far as the clip has come. At rest both are what they
were, within a pixel, by the screen tests' pictures. Three things that only
the frames between show, each held by a test that reads them one by one
(`RowMotionTest`):

- The waveform's line is under the player's corner buttons, not beside them:
  beside them it was at once narrower by a button or two, and its own Keep
  and Share jumped aside.
- Every length on its way is in whole pixels. 7.5 pixels are 8 at rest and 7
  just before it, and a Multitrack row ended its move 2 pixels low, then
  jumped.
- The plain slider is as tall as the waveform that takes its place, 44 dp. It
  was 48, and a new recording's row jumped by 4 dp as its waveform came.

**The player opens with the tap**, as long as the list says the recording is,
until the session has opened the file and says so itself (AntennaPod shows
the length it has stored until then too, `AudioPlayerFragment`, 0c6697b2). It
waited for the session, which was only a moment, but another recording's
player began to close in it: the rows under both went up, then down. One
whose length could not be read still waits. So the player is there to be
touched before the session is, and three things hold for that:

- The two lengths differ by 6 or 7 ms: Media3's counts the pre-skip. A
  finger on the waveform or the slider as the second one comes keeps its tap
  or its drag.
- A seek, or the earpiece, asked for while the first play since JemRec was
  opened is still reaching the session waits until that play is on it
  (`Playback.tooSoon`). Another recording tapped, or the player folded, drops
  it.
- Stopped by a headset or a car, the file is closed and the player stays, at
  0:00, where until 1.31 it folded. A seek opens the file again, as Play does.

**The pinned bar has a height**, its rule's 1 dp, also with its chips beside
the list on a phone on its side. Android's list passes over an item of no
height: at its top it took itself for scrolled, the rule showing, and took
the day's heading for the first thing in it, so the first call of the next day
came in over it, out of sight. (With one key for whatever heading is first,
as until 1.31, the call was in sight.)

**A closing player draws what it had and asks for nothing.** The recording is
let go at once, its place and length with it: the player ran back to 0:00 on
its way out, and a tap on it then would have sought in another recording.
Tapped again before it has closed, a row opens a player of its own, not that
one, which kept where its last seek or drag had been.

## Playing a recording

A recording plays inside the app, never handed to another: the first version
let Android choose, which on the Honor meant YouTube Music's preview bar, and
gave a third-party app the audio of a private call at every tap. Sharing is a
separate, deliberate action.

The player under the row is the recording's **waveform**: a bar for each slice
of it, as loud as the loudest twentieth of a second in that slice, so words
stand out of the pauses and a long silence reads as one. A tap or a drag on it
seeks; to a screen reader it is a slider, read as a time. The loudness is
worked out from the file itself, decoded by Android's own decoder - the one
the silence check after each call already uses - so there is no library, no
native code, and nothing new for the reproducible build to match. It is
worked out as a call is saved, an older recording's once its row is on
screen (the rows there without one, newest first, one at a time, stopping
with the screen: [reading the lists](#reading-the-lists)), or one played before
then - with a plain slider until it is there - and kept in the app's cache: 800
levels, a byte each, under a hash of the file name, which can hold a
caller's, until the recording is deleted. A recording in no list is taken
for deleted only where every place answered that reading: one a place did
not answer forgets none (1.19.1). A recording still being written is left
until it is finished, and one decode runs at a time a recording. Android's `Visualizer`, which draws whatever is playing, was not an
option: it needs the microphone permission this app does not hold.

**Fast, for a long call.** Android's decoder runs in a process of its own,
and every packet handed to it is a trip there and back. So the packets go six
to one - Opus lets a packet hold up to 120 ms of frames, which decode to the
same samples - and up to four decoders work at once, each on a stretch of the
call, lined up against each other where the stretches overlap. Joined, the
samples are the same CRC for CRC (two phone calls' middles and a messenger
call's whole file, on the Honor), but for the encoder's first 6.5 ms, which
the decoder trims from a single frame and keeps from a joined one - less
than a bar. Lined up, because after a jump
into a file, Android's times for the app's own recordings were a 20 ms packet
early. Measured on the Honor (2026-10-23), a 30-minute call took 24.5 s a
packet at a time with one decoder, 6.9 s joined, and 2.5 s joined four at
once; a 58-second call, 1.0 s and then 0.14 s. Drawn, the bars match the one
decoder's within 10%.

**A seek lands where it is sent** (1.4, 1.14). Opus is decoded from at
least 80 ms before a seek's place, and what comes before the place dropped
(RFC 7845, 4.6). Android's Opus decoder drops those 80 ms itself after every
flush - at every seek once it has decoded (AOSP `C2SoftOpusDec`) - but
Media3's Ogg reader feeds it from the packet that holds the place, none
before (Media3 1.11.1 `StreamReader`): the 80 ms dropped were the place's
own. Measured by the sound itself - what the player's sink was given after
each of 20 seeks, matched against a straight decode - it began up to 93 ms
past the place on the Android 12 and 17 emulators (2026-11-20); the
player's own position, which an earlier probe read, did not show it. So
once its decoder has decoded the player is sent 90 ms early
(`OpusPreRoll`): the decoder's own drop ends at a packet's start, on the 17
emulator up to 7 ms past the place, and 10 ms more cover that - a little
repeated, never lost. The playhead shows the place meanwhile, playing or
paused: the player's own word reads short until the sound is under way
(`PlayClock.sentTo`).

A seek that cannot be sent its pre-roll gets a fresh decoder (1.14): one
into the first 90 ms, a replay from the start among them, and one before the
decoder has decoded. The player's renderer (`OpusRenderer`) is told by a
message handled on the playback thread in turn with the seek, and lets its
decoder go at that seek; the fresh one drops only the stream's pre-skip, as
at the stream's start. "Decoded" is the decoder's first output, read on the
playback thread: 1.4 went by an analytics event, after the playback thread
had made the decoder, and a seek in between lost 80 ms; one made but given
no headers yet repeated up to 80 ms (1.4's review rounds 1 and 2). And until
1.14 a seek into the first 80 ms had nothing before it to send the player
to: a replay from the start lost 87 ms, a seek to 40 ms 47, on the 12 and 17
emulators (2026-12-03) - the decoder's own rule for a seek to zero, dropping
only the pre-skip, is keyed on an input timestamp of 0, and ExoPlayer stamps
every sample past its renderer offset of 1e12 us (Media3 1.11.1
`MediaPeriodQueue`). A fresh decoder is fed from the packet that holds its
place, and its sound began past it - 8 to 28 ms on a reopen, 13.5 on a seek
before the decoder had decoded - so it is sent 30 ms early. A file opened
again where it was - a move to the earpiece, Both sides in both ears, another
speed - is opened there, on a fresh decoder, not opened and then sent: on the 17
emulator one reopen of three in a run lost 74 ms so, its decoder up before
the seek came. At 0 there is nothing before: a replay from the start begins
13.5 ms in on both emulators, while a file opened at 0 begins at 0. Only
preparing the player again would make that exact, which takes the session
through buffering - not done for 13.5 ms at a recording's very start. The
release check `seek_preroll` holds every seek on Android's own decoder to
nothing lost, at most 45 ms heard twice - and a seek to 0 to 15 ms lost.

## Playing in the background

A recording plays on with the screen off and the app out of sight, under the
phone's own media controls - the notification, Quick Settings, the lock
screen, a headset's buttons - and, on the Honor, in MagicOS's pill at the top
of the screen. It is Android's documented route: a Media3 media session in a
foreground service of the media-playback type (`PlaybackService`), with
nothing Honor-specific. Measured with a probe, 2026-10-23: on the Honor
(MagicOS 11) the pill showed it from the standard session alone, and it
played 59.2 s in 60.3 s with the screen off; on the Android 17 emulator it
played on as well. An emulator check plays a recording from its row and
holds all of this below on each release AVD.

- **No caller on the lock screen.** The controls name the caller once the
  phone is unlocked, and say only *Call recording* while it is locked: a lock
  screen is read by whoever holds the phone, and with Media3's defaults the
  Honor's showed the name. One session feeds every surface, so the session
  itself is renamed as the screen goes off and as the phone is unlocked; a
  Bluetooth device or a car sees the same. The unlock is SystemUI's
  `USER_PRESENT`, and SystemUI is an app, so its receiver is exported -
  registered not exported, it never heard the unlock on the Honor and the
  name did not come back; the broadcast is protected, so no other app can
  send it. Measured on the Honor, 2026-10-23: *Call recording* on the lock
  screen, the name again within two seconds of unlocking.
- **The player.** Recordings play with ExoPlayer since 1.2, cut down to
  what a recording needs, for [both sides in both ears](#both-sides-in-both-ears);
  until then with `MediaPlayer`, chosen for its size - the session alone
  added 0.56 MB to the release APK, and ExoPlayer with its default factories
  would have added 1.54 MB (9.19 MB before, measured 2026-10-23). Either way it
  is wrapped for the session (`SessionPlayer`), and ExoPlayer's own audio
  focus and becoming-noisy handling stay off: what a player should do is
  written out (`PlaybackRules`), from Android's audio-focus guide: a ringing
  call holds it back and it plays on after; another app taking the audio
  pauses it until you play it again; asked to duck, speech pauses instead,
  so no word is missed; headphones coming out pause it, so a call never
  moves to the loudspeaker by itself. During a call it does not start -
  Android refuses it the audio - and the app says so; nor while a greeting
  is being recorded, as over the loudspeaker it would go into the greeting:
  the app's Play says why, and the notification's Play does nothing.
- **Who may use it.** Android lets any app ask to connect to a session. JemRec
  alone chooses what plays; the system's controls, and apps the user lets read
  notifications - which see the media notification anyway - may play, pause
  and seek; any other app is turned away. Playback resumption, the system's
  offer to start the last recording again after a reboot, is off: it would
  name a caller.
- **It no longer pauses when you leave.** Until 0.19 a recording paused when
  the app went out of sight, and on another tab or in Settings: the row's
  player was its only control, and one left playing in a pocket could not
  have been stopped. With the system's controls it plays on. The end still
  rewinds to the start, paused; swiping JemRec away in Recents leaves a
  playing recording playing, as music apps do; the notification's pause, or
  the row's chevron, stops it. Reopened while it plays, the app shows it
  where it is, waveform and all.

## Playing at your ear

Held to the ear while it plays, a recording moves to the earpiece and the
screen goes dark, as in a call; lowered, it goes back to the loudspeaker and
plays on. Asked for in discussion #83. The parts are the ones Signal plays
voice notes with (`VoiceNoteProximityWakeLockManager` and
`VoiceNotePlayerCallback` in its source, read 2026-11-14):

- **The earpiece is voice-call audio.** A recording plays as `USAGE_MEDIA`,
  which goes to the loudspeakers or the headphones; at the ear it plays as
  `USAGE_VOICE_COMMUNICATION`, which Android sends to the earpiece as it does
  a call's. The audio mode is left alone: the answering machine and the
  recorder read "in communication" as another app's call (`CallTracker`,
  `Voip`), and nothing here needs it. Measured with a probe on the Honor,
  2026-11-15: voice-call audio on the earpiece with the mode normal, heard
  there "as in a call", and the recorder, watching four messengers, logging
  no messenger call - it takes one only from an app that plays call audio and
  records at once. A move opens the file again where it was, with the new
  attributes - as `MediaPlayer`, which takes them only before `prepare()`,
  had to: 69-83 ms on the Honor with it, heard as smooth; with ExoPlayer,
  raised and lowered on the Honor it moved as before (2026-11-16). Not
  changed on the player as it plays, which ExoPlayer allows: its audio sink
  lets its AudioTrack go with them, with what the track held and had not
  played - up to its 500 ms buffer (Media3 1.11.1's `DefaultAudioSink.flush`) -
  and a seek back is done for nothing when it is to the player's own
  position, to the millisecond (`ExoPlayerImplInternal.seekToInternal`): on
  the Android 17 emulator (2026-11-18) a raise so skipped 390 ms with no seek,
  400 to 460 ms with that seek. Stopping the player and preparing it again
  first lost nothing, and cost what opening it again does - a new decoder,
  the file read again - so a move opens it again, as Both sides in both ears
  does (`SessionPlayer.reopen`): one way. Opened at its place, not opened and
  then sent there: a seek meeting a decoder already up lost 74 ms (1.4; see
  [Playing a recording](#playing-a-recording)). The release check
  `raise_to_listen` holds it: each move opens the file again within 50 ms of
  where the playhead's clock had the sound (`SessionPlayer.reopen` logs
  where and when it aims), and its sound runs on no more than about a
  quarter second ahead across the move.
  The volume keys follow it: at
  the ear they moved the call volume, on the Honor's 1.1 build (Media3 hands
  the session's attributes to Android's media session).
- **The screen goes dark** by Android's `PROXIMITY_SCREEN_OFF_WAKE_LOCK`, the
  lock a phone app holds in a call. On the Honor: dark at the ear with JemRec
  still in front - not paused or stopped by it - a cheek pressed on it
  changing nothing, and the power key at the ear lit the screen rather than
  locking the phone. It is let go only once the phone is away from the ear
  (`RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY`), so a recording that ends at the ear
  does not light the screen against the cheek. Not every phone darkens it,
  though: the Honor on its side ignores the sensor ("Not response proximity
  sensor for rotation" in its log, 2026-11-15), and the screen stayed on at
  the ear while a cheek pressed the player's buttons. So JemRec covers its own
  screen as well while a recording plays at the earpiece at the ear - black,
  at the window's lowest brightness, taking every touch, nothing under it for
  TalkBack (`EarCover`) - and the sensor is watched for that at a chosen
  earpiece too. The cover stays until the phone leaves the ear: a recording
  that ends or is paused there does not take it off at the cheek, nor is a
  turn of the phone, which remakes the screen, counted as leaving it. On the
  Honor, 2026-11-16, turned to landscape at the ear, JemRec's screen was made
  again in 37 ms while the recording played on in the earpiece and the
  screen stayed dark, until the phone came down. The system's bars are hidden
  under it, shown again by a swipe from their edge: a cheek's swipe up had
  gone home through it, twice, on the Honor.
- **The proximity sensor** is read while a recording plays with JemRec in
  front and, once the phone is at the ear, until it comes down - the
  recording ended or JemRec's screen gone meanwhile included - and while a
  call the user is on holds a recording back to play on after it (below).
  Otherwise nothing starts away from JemRec's screen: in a pocket, under a
  call that only rings or that the answering machine takes, or with
  headphones or Bluetooth in, no raise begins;
  at an earpiece already chosen the sensor only covers the screen. A reading is near as Signal reads one: closer than 5 cm and not
  the sensor's far value. Signal ignores readings for half a second after
  Play; here one in the half second after Play, or after a move, waits and
  counts only if it still holds then - so a finger near the sensor from the
  tap on Play moves nothing, and a raise that wobbles stays at the ear.

**Lowered, the loudspeaker.** Taken down from the ear, a recording goes back to
the loudspeaker it was started on and plays on - the user's choice
(2026-11-15), over pausing as Signal does. Pausing kept a private call from
going out loud to whoever is near once the phone came down; but it had been
started on the loudspeaker, and a hand passing over the sensor paused it: on
the Honor, a hand held there 0.64 s on purpose. Now nothing the sensor reads
pauses a recording; a hand only dips the sound for a moment. Left at the ear
by a cheek's swipe home, it stays at the earpiece until the phone comes down,
whatever screen is up. If JemRec's screen is closed for good at the ear,
nothing is left to see the phone come down: the recording is paused and put
back on the loudspeaker.

**A call.** A call holds a recording back, as it always has, and it plays on
after the call - where the phone is then. The sensor follows the phone while a
call the user is on holds the recording back: a phone call made or answered -
not one only ringing, which has an audio mode of its own - or a messenger call
in its call mode, as Android's audio mode tells (the session says only that it
is held back, which a phone call's ringing does too). Not a call JemRec's
answering machine takes (call screening), nor one whose audio goes to another
device (the redirect modes): the phone may be in a pocket then. Lowered to answer and raised for the call, the
recording is moved to the earpiece while it waits, plays on there, and goes to
the loudspeaker once the phone comes down. Before, nothing watched under the
call's screen: on the Honor, 2026-11-16, lowered to answer and raised for the
call, it played on 1.8 s from the loudspeaker at the ear when the other side
hung up - heard so, on the second run - until JemRec's screen came back and
moved it. Android had given it the audio back 0.26 s after the call's mode
ended, with the call's screen still up for 1.3 s more. With the watch, the
same test on the Honor the same day: lowered to answer, it waited on the
loudspeaker; raised for the call, it was moved to the earpiece 0.53 s after
the call's mode began, while held back; and when the other side hung up it
played on at the earpiece 0.29 s after the mode was normal again - its
loudspeaker player never started, and it was heard at the earpiece. A call only ringing
moves nothing: a phone left ringing in a pocket would have moved it to the
earpiece there. On the Honor, a call ringing unanswered at the ear held it
back, with JemRec still in front and the phone still at the ear, and it
played on in the earpiece once the ringing stopped. The watch is the
screen's (`EarWatch`, in the view model): with JemRec's screen closed for good -
from Recents, the recording playing on under the system's controls - nothing
follows the phone through a call, and it plays on where it was, as before 1.1.
A test runs 2,000 random runs of
everything that can happen: an earpiece the button or the setting chose is
never left by the sensor, and the earpiece of a raise lasts only while the
sensor is watched (`AtTheEarTest.aChosenEarpieceStaysAndARaiseLastsOnlyWhileWatched`).

**Settings → Playing → Play recordings** chooses where recordings play:
*Loudspeaker*, where holding the phone to the ear changes nothing - for a
sensor a hand keeps setting off (people report it with Signal's); *Loudspeaker,
earpiece at your ear*, the default, as above; or *Earpiece*, where each
recording opens at the earpiece and is never moved to the loudspeaker by
itself (asked for by the user, 2026-11-15). Headphones or Bluetooth, when in,
come first in each - but not Bluetooth for calls alone (SCO without A2DP, a
car kit, say), which by the Bluetooth profiles carries no media: the
recording plays on the loudspeaker there, and the earpiece is offered. That
is inferred, not tried; only buds, listing SCO beside A2DP, were (the Honor,
2026-11-15). With Earpiece set, a recording's attributes are given
before it is opened, so it is never a moment on the loudspeaker first. The
setting shows only on a phone with an earpiece, and its middle choice only
with a proximity sensor. A tablet has neither, and nor does an emulator: the
Android 17 AVD lists a speaker and Telephony Tx (2026-11-15). The emulator
check `raise_to_listen` sets the sensor through the emulator's console and has
the debug build act as if there were an earpiece, so it holds all of this but
the sound.

**The button.** The loudspeaker button at the top right of the playing card shows where a
recording plays - a loudspeaker, or an ear in the look's colour for on - and a
tap moves the recording playing to the other, until the next one. The user
picked it from three drawn (2026-11-15); the first, a phone handset, was
tapped for Play on the Honor, and in a call recorder can read as "call back".
In the player's bar beside the time it cut Multitrack's timecode off at
360 dp, so it sits beside the name. It is the screen's alone: the system's
controls - a lock screen, a car - may play, pause and seek, never move it
(`SessionPlayer.TRANSPORT`). JemRec reopened while one plays at an earpiece
the button chose finds it there.

Where it lives: `AtTheEar` decides, in plain Kotlin; `EarWatch` reads the
sensor, holds the lock and watches for headphones; `PlayThroughSetting` keeps
the choice; `SessionPlayer` opens the file again for the output that Media3's
`setAudioAttributes` asks for.

## Both sides in both ears

A recording plays with both sides of the call in each ear: one earbud hears
the whole call, and an answering-machine message, its left side silent, is
not in one ear only. Settings → Playing → **Both sides in both ears**, on
unless switched off, for updates too; off, each side plays in its own ear,
as it was recorded. The file keeps the sides apart either way, and Share's
converted `.m4a` follows the switch. Asked for in discussion #92: "I am heard
in one earpiece and the interlocutor in the other".

- **Why ExoPlayer.** `MediaPlayer` cannot put one channel into the other:
  `setVolume(left, right)` only scales each, and nothing in
  `android.media.audiofx` mixes. Media3's `ChannelMixingAudioProcessor` does,
  in ExoPlayer, and Android's `MediaPlayer` page recommends Media3 for new
  playback. Cut down to the Ogg extractor and one audio renderer it added
  511,036 bytes to the release APK (10,240,823 to 10,751,859, measured
  2026-11-16); with its default factories it had come to about a megabyte. What
  `MediaPlayer` did, and how each still holds, is listed in `RecordingPlayer`.
- **The mix.** Each ear gets both sides at 1/√2 - the mix that keeps the
  loudness - chosen by ear on the Honor over 0.5 (every voice 6 dB down) and
  1.0 (a plain sum). Over the 101 recordings there, 7.3 hours decoded on the
  phone: a plain sum would have gone past full scale 113,936 times in 27 of
  them, 21 of those loud messenger calls; this one 922 times in 6, about 19
  ms in all, and none was heard. What goes past is held at full scale, as Media3
  holds its 16-bit output, and Share's copy is mixed by the same formula
  (`BothEars`), in the encoder's buffer - the decoder's is read-only. A mono
  file plays as it is.
- **Switched while it plays,** the recording opens again with the sides
  mixed or apart - the mix is part of the player as it is built - and goes on
  from where the sound was, by the playhead's clock - the place a move to
  the earpiece goes back to: `PlaybackService` watches the setting.
- **A smooth playhead.** ExoPlayer runs its playback loop as rarely as it can
  (dynamic scheduling, on by default), and the position it gave the app stood
  still and then jumped about 256 ms, four times a second, where
  `MediaPlayer`'s was worked out when asked. The media session handed that on,
  and every three seconds the screen's reading was put right by 110 to 210 ms,
  back about one time in three, where the playhead - which never goes back -
  stood still; its user saw it slow down (the Honor, 2026-11-16). Turning the
  scheduling off smoothed it, at half again the app's CPU while playing (7.1%
  of a core to 10.8%, measured with the probe running), and the switch is one
  Media3 marks experimental, to be renamed or removed. So
  the position comes from the clock once the sound is under way - Media3 says
  when playout started - with ExoPlayer's own word while it is not, or when
  the clock runs behind it, or more than a second ahead (`PlayClock`), or
  after the audio track says it ran dry (Media3's `onAudioUnderrun`), until
  the word moves on: a shorter stall left the clock ahead of the sound for
  good, and a move then skipped as much (reviews, 2026-11-18; the release
  check `both_ears` stops the app 0.8 s to make one); and
  the sound getting under way reaches the controllers at once, as a jump in
  position, not at the session's next word. After: over 40 s, the screen's
  reading ran at exactly the clock's pace, put right once, by 104 ms, a
  quarter of a second after Play. Its user: "Smooth now". The screen's
  playhead reads the sound's place every frame since (`SoundPosition`,
  `PlayheadGlide`).
- **Paused where the sound stopped.** Paused, ExoPlayer's own word is its
  last step, and the session showed it until the next play: at four pauses on
  the Honor, 2026-11-17, the player went on 112 to 231 ms past the position
  shown, and the screen's playhead went back to it at each pause (read from
  its rules, not seen). A pause now
  keeps where the clock had the sound (`PlayClock.pausedAt`): at the fourth,
  worked out from the log's times, 10 ms short of where the player went on.
- **The playhead from the player itself.** With an earbud (Bluetooth) the
  playhead slowed again after Play and after each tap: the screen's
  controller ran on from Play while the sound started 0.67 s later, Media3
  said the sound was under way 2.1 s after Play, and the controller was put
  back 0.5 s then (the Honor, 2026-11-17). The player itself said 0:00 until
  the sound started and moved with it from there. So while it plays the
  screen reads the position from the player, in this process, at every frame
  (`SoundPosition`), not the controller's working-out: the playhead waits at
  the start for the sound and runs with the clock. Paused, it shows the
  controller's word, which is where the player paused (the clock's place) and
  has a seek in it before the player does. The controller is kept for
  playing, pausing and seeking; the system's controls still follow the
  session's word.
- **What a frame log showed then** (a debug probe, every frame's drawn
  position, the same day): on the loudspeaker the playhead waited 75 ms for
  the sound after Play and 25 to 60 ms after a tap, then ran at the sound's
  pace within about a pixel. On the earbud two things were left. ExoPlayer's
  word stood still and stepped on about 257 ms at a time, and the clock ran
  up to 359 ms ahead of it in one run and past 400 in another, which the
  clock took for a stall: the playhead went back 389 ms and on again. So a
  stall is now more than a second (`PlayClock.MOST_AHEAD_MS`). And until
  Media3 said when the sound started, ExoPlayer's word ran 104 to 132 ms
  behind it and then jumped: the playhead now takes such a correction at a
  tenth faster or slower than the sound, over about a second, and a word
  that moves in steps in small ones (`PlayheadGlide`).
- **A frame before the last one** (1.24.1). JemRec crashed on the Honor while
  a recording played (Android 17, 2026-12-21): a frame's time was 1 ms before
  the last one's, and the range the playhead's pace is kept in had its ends
  the wrong way round. Compose promises frame times that only go up
  (`MonotonicFrameClock`) and hands on Android's as they come. Since Android
  16 those can go back: while `Choreographer` recovers from a full queue of
  frames it takes one frame's length off the time it gives out, but checks
  that time has not gone back before taking it off, so a screen slowing down
  just then - each frame twice as long - can get the same time again, or one
  just before it. That is read from AOSP's source (android16-release and
  android17-release). The recovery itself does run in JemRec on the Honor:
  once in 163 s of playing, seeking and scrolling (atrace, 2026-12-23),
  8.3 ms off each of 12 frames. The screen stayed at 120 Hz through it, and a
  time going back was not seen. So a frame before the last moves the playhead
  no further, and the next is counted from the latest of them.
- **Tried on the Honor** on the 1.2 build, 2026-11-16, with earbuds: both
  sides in both ears and in one earbud, the switch off and on while playing,
  seeking, pausing, the end, raised to the ear and lowered, the screen off
  with the lock screen's controls, and a shared `.m4a` played in another
  app, mixed. The emulator check `both_ears` holds the wiring - the recording
  opening mixed, apart when switched off while it plays and on from where it
  was, and back; what the ears hear, an emulator cannot say.

## Speed and long pauses

The playing card's corner shows the speed - *1x* - and a tap on it opens a
sheet: 0.75, 1, 1.25, 1.5 or 2 times as recorded, and **Skip silence** under
it. Both hold for every recording until changed (`PlayedAs`), so the button is
always there and is lit while either is on: a voice that hurries explains
itself. Asked for in discussion #194 (1.32). Apple's Voice Memos and Samsung's
recorder have the two together; CallVault's button steps through the speeds,
and bcr-gui added one on request (its issue 198).

- **The speed** is Media3's (`SonicAudioProcessor`), which keeps the voices'
  pitch; the time, the length and the waveform stay the recording's own, and
  the file and Share's copies are not touched. Changed while it plays, the
  recording opens again at the new speed from where the sound was, as Both sides in
  both ears does. ExoPlayer can change it on the way, but with up to half a
  second of the old speed still to be heard, and AntennaPod's users met squeals
  there (its issue 7203).
- **The clock goes as fast.** The place shown comes from `PlayClock`, which
  counted a second of sound in a second; it and the playhead's glide
  (`PlayheadGlide`) now count the speed's. The session says it to the system,
  whose bar on the lock screen moves by it.
- **Skip silence is a jump, not a cut in the sound.** The recording is read
  ahead by the waveforms' decoder, its pauses noted as they are found
  (`Pauses`), and the player sent over each as the sound comes to it, as a tap
  on the waveform would send it. The app Tubular goes over SponsorBlock's segments
  so, on the same player. Until the reading has got somewhere - a recording of
  5 min 42 s took it 1.7 to 3.3 s on the emulators, half an hour 6.9 s on the
  Honor (2026-10-23) - and if the file cannot be read, it plays as recorded.
- **What counts as a pause:** neither side over -40 dBFS, a click or a breath
  included, for 1.25 s or more. A second of it is left, half at each end, so no
  word loses its edge; a shorter one is played whole, and talk keeps its
  rhythm. At twice the speed it takes 1.5 s: the jump is silent itself, for
  about a tenth of a second on the emulators and 0.2 to 0.3 s on the Honor, at any
  speed, and is made where it takes out a quarter of a second or more. Music on
  hold is sound, and so is a line that hisses: those are not skipped.
- **Why not Media3's own skipping.** With its own numbers it would have cut
  inside talk about 2,100 times an hour in 49 recordings of one phone
  (2026-12-31); AntennaPod's users call that abrupt (its issue 4229). With
  these it was built first, and a pause of five minutes stopped the recording
  for good on the Android 12 and 17 emulators (2027-01-01, Media3 1.11.1):
  ExoPlayer loads 50 s past the place being heard, the skipper took all of them
  in and gave nothing out, and the place, standing still, had no more loaded. A
  pause of 30 s took 0.7 to 0.8 s to read through with half a second of sound
  in hand, and the sound ran dry. It also says the sound is further on than it
  is just before a cut (androidx/media issue 3472, fixed in 1.12).
- **Measured** on those two emulators the same day, the recorded second and the
  jump together: a pause of 30 s and one of 5 minutes were each heard for 1.09
  to 1.13 s at 1x and 0.57 to 0.62 s at 2x, one of 0.7 s whole; six seconds
  lasted 8.03 to 8.05 s at 0.75x and 3.02 to 3.05 s at 2x. On the Honor
  (Android 17, 2027-01-02, the debug build) the two long pauses were heard for
  1.23 and 1.26 s at 1x, 0.88 to 0.96 s at 1.5x and 0.78 to 0.79 s at 2x, and the
  six seconds lasted 8.01 s, 4.81 s at 1.25x and 3.03 s. By ear there, a made-up
  talk with pauses of 20, 8 and 30 s lost no word at 1x or at 1.5x, nor did the
  user's own calls at 1.5x. The release check `speed_and_pauses` holds the times,
  and the button, its sheet and the session's speed.
- **The button's room** is the name's: the gap between them is 2 dp, as the
  earpiece's icon has 10 dp of nothing round it, and 8 dp with headphones in,
  where the speed comes first and its words fill their button. With 12 dp,
  "Olivia Bennett", with a favourite's star, was cut in Memo on the Honor, whose
  font is wider than Android's own.

## A recording's details

The ⓘ in the playing card's corner opens a sheet with what a recording is: who,
which way and when, its length, size and sound, its file and folder. Asked for
in discussion #194 (1.29). It is the last thing in the corner because it is
always there: headphones going in take the earpiece button away, and move
nothing. Two other recorders have the same - CallRecorder an ⓘ in its bar,
Ever-Call-Recorder an item in a row's menu, each to a dialog (their source, read
2026-12-28).

- **What the list knows is up at once**; the file is asked only for its sound,
  off the main thread, as a cloud's folder may take seconds to give its first
  bytes. Its first page and no more (`SoundFacts`): the header, OpusHead, is alone
  on it (RFC 7845, 3). bcr-gui made its player ready to show a recording, which
  took about a minute for an hour's call (its issues 130 and 162). For a file
  that is gone, out of reach or not Opus the sound *Could not be read*, and the
  rest stands.
- **The bitrate is an average**, the size over the length, and is said to be:
  the quality a recording was made at is not in its file, and the two differ -
  23.4 kbps for a phone call at 32, where Opus gives quiet stretches fewer bits,
  129.4 for one at 128 (above, [Quality and size](#quality-and-size)). The kHz is
  the rate the encoder was given, which is what OpusHead holds; at 0,
  "unspecified" (RFC 7845, 5.1), it is left out.
- **Nothing guessed.** A messenger call whose app did not say which way it went
  has no direction there, as its row has no arrow. The rows did guess for two
  kinds of file until 1.29. Another app's, in a folder the user chose, was drawn
  as a phone call made, and the Phone chip kept it. One named for Honor's Phone
  app had the arrow of a call made where nothing had noted its direction.
  Neither has it now (`Recording.phoneCall`, `directionKnown`). A name that only
  begins with a date and time, as other recorders' do, is another app's too: each
  of JemRec's says a direction, an app or a number (`FileNames.Parsed.ours`).
  Until 1.29 auto-delete, which leaves other apps' files alone, took such a one
  for JemRec's, and so did the pass over old recordings' pages ([Quality and
  size](#quality-and-size)), which writes to them. What else took such a file
  for a call until 1.29.1 is in [Whose file it is](#whose-file-it-is).
- **On the Calls tab it is that call's.** Without exact call tracking two calls
  may share one recording (call waiting): who, which way and when are those of
  the row the player is open under, the rest the recording's (`forCall`, which
  left the first caller's number until 1.29).
- **The sheet stays as it was opened** when its recording is deleted or renamed
  meanwhile, as Share's does, and playing goes on under it. In another language
  it closes: the size and the name an app's call goes by were said in the old
  one. It opens whole: Material stops a sheet at half the screen to keep its top
  actions near, and the one there is here, [All calls with ...](#all-calls-with-one-person),
  is at the top either way.

Checked by the emulator check `recording_details`: the length against Android's
media index, the rest against the file itself, from both tabs, and with the file
spoilt under the open player.

### All calls with one person

*All calls with Olivia Bennett*, under who the call was with, narrows the list
the details were opened from to that person's calls (1.30, asked for in
discussion #194 as grouping by contact). On the Calls tab the calls with no
recording are among them.

- **A list narrowed, not a list grouped.** The way from one call to all with
  that person is what CallVault was asked for too, and left to its search (its
  issue 87); Samsung's phone app opens a person's history from a call, and
  AOSP's call log groups only calls that follow each other
  (`CallLogGroupBuilder`; all read 2026-12-30). Here it is the narrowing the
  chips and the search already are, with their line and their *Show all*, and no
  second list to keep in step.
- **All means all**: the chips and the search are turned off by it. Used after
  it, they look among that person's.
- **Back undoes it**, after a selection and before leaving the app, and lets go
  of whatever else narrows the list with it, as *Show all* does. A list
  narrowed by chips alone is left to *Show all*, as before.
- **Offered where it would change the list**, by the chips' own rule: there is
  another row of theirs, and one of someone else's. A hidden number and
  *Viber call* are nobody, and have no such line.
- **Who is the same person** (`OnePerson`): one name, or one number, and what
  those lead to. A row does not say which contact it is with. A phone call's
  name comes from its number, a messenger's from its notification with no number
  at all, so the name is what joins the two; the number joins the calls from
  before the contact was saved or renamed. Every name one of their numbers has
  and every number one of their names has count, so the list is the same from
  whichever of their calls it is asked.
- **Names** are compared as a file's name keeps them, since an old recording
  has no other: *A/B Plumbing* is *A B Plumbing* there. Letter case aside, and
  an accent written as one character or two.
- **Numbers** are compared with their countries, by Android's own library and
  the SIM's country (`PhoneNumbers.sameWithCountry`), not by their last seven
  digits as a call is matched to its row in the log: by those 0501234567 is both
  +380501234567 and +380671234567, and it made two people one (tried
  2026-12-30). The log's match has the call's time to go by too; this has
  nothing else.
- **What it gets wrong, and is left so.** Two contacts with exactly the same
  name are one list, as their rows look the same. A contact renamed since has
  their old messenger recordings under the old name, unless a recording with the
  number has it too.
- The row it was asked from is brought into view in the shorter list, with its
  player, by the same code as a notification's Play (`RowBroughtIntoView`).
  Whose calls they are is kept with the chips when the phone is turned or
  JemRec's process ends (`SavedPlace`).

Two thousand rows take about 2 ms on the Mac's JVM (2026-12-30), less than the
search over the same rows. `OnePersonTest` holds the rule, `AllCallsWithTest`
the screens, and the emulator check `all_calls_with` both over an emulator's own
call log, in the shrunk build.

## Three looks

The app comes in three looks, picked in Settings → Theme: **Memo**, the
default and the app as it was, so an update changes nothing unasked; **Deck**,
a pocket recorder, with a REC key and an LCD; **Multitrack**, a sound editor,
each caller's calls in a colour of their own. Each is light, dark, or as the
phone - Android's words and order for an in-app choice ("Implement dark
theme"), told to Android as the app starts (`setApplicationNightMode`, from
API 31, the minimum here), so the launch screen is drawn in it too.

They are one app drawn three ways, not three apps: the same screens from the
same state, and only the colours, the type and the home screen's own pieces -
the header, the rows, the player - and Settings' bar and groups differ. What
each look shows is the same: the header's one strip (the record control, the
state, a line of marks or of what to do, the gear, the tabs) is one height in
every state and at every text size, and each setting the header marks -
AUTO or ASK, ANS, MSG, DEL - carries the same mark in Settings, from one
function; with phone calls off the header alone adds *ONLY* to what is left,
and puts AUTO or ASK out where that is no call. To a screen reader
each header is one sentence, the same in all three: the state,
then what is on (Memo's read its marks' own names until 0.30). And only it:
Compose hands accessibility a merged node's children as
well, all but those under a node that clears them, and Memo's title, merged
under the sentence but not cleared, was said after it - *Ready to record.
Records every call. Messenger calls is on. Ready to record.* (TalkBack 17.1
on the Honor, 2026-11-20) - so Memo's words sit in a cleared box, as Deck's
and Multitrack's do (1.4), and one setting on takes its own verb. A look
draws nothing that is not data: no meter moves between calls,
no LED is lit for show. Opened, until its first reading of the phone and its
first look at the recorder are both in, the header says *Checking* and draws
it still, no mark lit and none spoken: nothing is starting, and nothing it
marks has been read. Until 1.2 it showed
the defaults for that moment - *Cannot record*, seconds with the recorder
down - and in 1.2's first rework *Starting*, its animation running and the
answering machine's and messengers' marks growing as the reading landed
(reviews, 2026-11-18).

The Theme screen previews the picked look with the home screen's own parts,
drawn over five invented calls: a preview of the user's calls would put them
on a settings screen, and the hand-drawn pictures it replaced had already
fallen behind the headers they showed. It is a picture: nothing in it can be
tapped or heard by a screen reader - both held by tests - or focused.

The looks' type is four fonts in the APK, unmodified from
[Google Fonts](https://github.com/google/fonts) under the SIL Open Font
Licence ([NOTICE.md](../NOTICE.md)): Doto for Deck's LCD word and Share Tech
Mono for everything else in Deck, its names and keys included; Space Grotesk
for Multitrack's names and titles and JetBrains Mono for the rest of it. They
grew the APK from 8.83 to 9.13 MB. Each look's theme carries its type for
every screen drawn in Material's text styles - Settings' screens, Recently
deleted, the dialogs and sheets - not only for the look's own pieces: until
0.19 those were in the phone's font in every look, and Deck's names and its
Recordings and Calls keys with them (the user found it, 2026-10-23).

Multitrack gives each caller a colour of their own, and keeps it. By the
name's hash alone, two callers shared one of its six colours one time in
six - on the Honor the user's two most frequent callers were both blue. Now a
caller seen for the first time gets the colour fewest of the callers in the
lists have (most frequent first, when many are new at once), so the first six
are six colours, and the colour stays theirs. What is kept is a one-way key -
the first 12 hex digits of the SHA-256 of the name - and the colour's number,
in private storage that no backup takes. Colours are given only while
Multitrack is the look, and kept after a change of look, so a caller's colour
is still theirs on the way back; uninstalling deletes them.

None of Share Tech Mono, Space Grotesk or Doto has Cyrillic (0 of the 64
letters each, read from their character maps), so Android drew a Cyrillic
name in the phone's font. Deck's face is now a chain Android builds
(`Typeface.CustomFallbackBuilder`): Share Tech Mono, then JetBrains Mono at
weight 400 for Cyrillic - every Ukrainian letter and the apostrophe U+02BC,
and Share Tech Mono's weight (a capital's stem 0.123 of its cap height, to
0.125) - then the phone's monospace. Of eight candidates drawn on the Honor
the user picked it; Anonymous Pro, as wide as Share Tech Mono, drew Cyrillic
visibly lighter (0.102). Multitrack's Cyrillic names stayed in the phone's
sans until 1.25; with JemRec itself in Ukrainian its titles are Cyrillic too,
and both take JetBrains Mono ([The language](#the-language)).

On a phone on its side - a window under 480 dp tall, Android's compact
height, and wider than it is tall - home's header becomes a side panel at the
left, at its portrait width, its ground the full height: the state at the
top, the list's chips and search in the middle, named there (the row has room
only for icons), and the tabs at the foot, under the left thumb. The list
beside it takes the full height, with no chip row of its own. Turned either
way, the list stays where it was scrolled to: until 0.30 it went back to its
top.
On top, the header and the chips took half a landscape screen and left about
one row in view (800 x 360 dp, every look). Android's window size classes put
"99.78% of phones in landscape" in compact height, and show the top app bar
only from medium height up in their example; the width is where the room is.

## The language

JemRec is in English, from 1.25 in Ukrainian, from 1.26 in Spanish, Portuguese
(Brazil), Italian, Simplified Chinese and Japanese, from 1.27 in German, French,
Turkish, Hindi and Indonesian, and from 1.28 in Hebrew. It is in the first of the
phone's languages it has, else in English; on Android 13 and later Settings →
*Language* opens Android's own page for it, where JemRec can have one of its
own ([app languages](https://developer.android.com/guide/topics/resources/app-languages)).
JemRec keeps no list and no choice itself. CallVault does, and its notifications
came out in the wrong language until each was given a context of its own
(madkongo/CallVault, read 2026-12-23). The price is that Android 12, which has no
such page, offers no choice.

A language stands for its other countries: Android takes text in the same
language and the same letters as the phone's (`LocaleList`), so a phone in Mexico's
Spanish has the Spanish, one in Portugal's Portuguese the Brazilian - with its
own phone's menu names in it - and one in Singapore the Simplified Chinese. A
phone in Taiwan's or Hong Kong's, written in other characters, gets the next of
its languages that JemRec has. `PhoneLanguagesTest` holds it to this, with the
counts and dates, and the emulator check `language` opens JemRec on a phone of
each. 1.26's five are the ones users asked for (#78, #146, #175), and so is Turkish
([#203](https://github.com/jemcik/JemRec/discussions/203)).

Indonesian is `id`, and its folder `values-in`; Hebrew is `he`, and its folder
`values-iw`: Android looks for the codes the languages had until 1989. Indonesian was
tried first alone (2026-12-26): with JemRec's own language set to `id-ID`, `in-ID` or
`id` its texts are there on Android 16 and 17, counted right, and Android's own page
lists the language.

**One function.** Every text is in `res/values/strings*.xml`, and all code -
screens, notifications, plain functions - reads it through `words(id, ...)` and
`counted(id, n, ...)` (`text/Words.kt`), from the application's own resources.
Android keeps those in the right language in a service, a receiver and a process
with no screen, after a change of the phone's language and of the app's own:
measured with a test app on the Android 12, 13, 16 and 17 emulators
(2026-12-23). Counting is the exception: on a phone in a language JemRec is not
in, the text is English, and Android picks "1 call" or "5 calls" by the phone's
rules - "1 calls" in Korean, "21 call" in Russian (`ResourcesImpl`, AOSP 12 to
17). So a count is read from resources in the text's own language. A text is read
as it is said and never kept: in an enum's constant or an object's `val` it would
stay in the language of then, and a test looks for that.

**Only JemRec's languages are in the APK.** The libraries bring text in some
80. Android takes the first of the phone's languages an app has *any* text in, so
on a phone in Polish, then Ukrainian, the test app was in English for one
library's word in Polish (12 and 17 emulators, 2026-12-23). `localeFilters` in
`app/build.gradle.kts` leaves them out, and the list Android's page shows is made
from the same folders (`generateLocaleConfig`).

**How texts are put together is the language's too.** Two sentences said one after
the other have a space between in English and none in Chinese and Japanese:
Android's own Settings has one in 0 of 339 and 0 of 386 texts there (AOSP,
2026-12-25). So `sentences()`, `clauses()`, `listed()` and `strung()` join them
by a text of the language's own, and no code does: `TextInCodeTest` reads the
code for it, and the screen tests look for such a space on every screen in
Chinese and Japanese. Until 1.26 some 30 places wrote the space or the comma
themselves.

**Capitals are the language's.** Deck and Multitrack write titles in capitals, and
an initial is one. Turkish has "İ" for "i" and "I" for "ı", and Kotlin's
`uppercase()` is English's everywhere: "Bildirimler" came out as BILDIRIMLER. So
`capitals()` and `capitalFirst()` (`text/Words.kt`) go by the language of the text -
but for a messenger's name, which is of none (`capitalsOfName()`: Viber came out as
VİBER) - and `TextInCodeTest` lists the files that still use the other: codes, tags, the
log. A search finds a name by any of the four letters.

**Android's menus by the names the phone shows.** A text that sends the user to
one has a token, `{wireless_debugging}`, and `Menu` puts the name in: read from
the phone's own Settings app, in the language the phone is in, and Android's
official one (AOSP) where that has none. Makers rename them: the Honor
(Android 17) has «Номер збірки» for Android's «Номер складання», and labels of
its own for the row that opens Developer options and for Do Not Disturb. Its copy
of Android's label for that one still says "Interruptions", which is not what its
screen says (2026-12-28), so a maker's label is looked up first. The phone's
language is asked of `LocaleManager` from Android 13, and on 12 of the system's
own resources: an app's there have the app's language first. Reading them takes no
permission and no `<queries>` entry (the four emulators and the Honor,
2026-12-23). In English the names are the ones JemRec always wrote. A maker's own
menus - App launch, Autostart - and the buttons of Android's questions are in no
label of the Settings app's JemRec knows, so they are in the text files, in the
maker's words where a source for them was found. Honor's are read from the phone
itself: in Spanish, Portuguese and Italian it shows other names than the makers'
support pages and guides do (MagicOS 11, 2026-12-26). 1.27's five languages have
Honor's from support pages and other apps' translations. A name no source gives has
the English one after it, in brackets, or is the English one alone. The button Allow
is three texts, for a permission, a Wi-Fi network and a folder: Android's Hebrew has
another word on each (AOSP main, read 2026-12-27), the other languages one for all.
All of these are said in the phone's language too
(`phoneName`): on the Honor in English, JemRec in Ukrainian sent the user to
«Запуск додатків», a menu that phone calls "App launch" (2026-12-25).

**When it changes** (`LanguageChange`), what JemRec said before is said again:

- the names of its notification channels, each with the importance it has -
  Android lowers a channel made again as less important while the user has
  changed nothing on it;
- the notification during a call, by the service that has it up. The recording is
  the recorder's, a process of its own, and nothing touches it;
- the notifications on Battery *Restricted* and the Default USB configuration, if
  up, without a sound.

Others in the shade stay as they are until they go. Screens are drawn anew by
Android, and what was read before is read again; an error line on the greeting's
row or on an import, and an import's open question, are put away. A process
running hears of the change through its configuration, and one that is not is
started by `ACTION_LOCALE_CHANGED`, which Android sends for the app's own change
too, to that app alone (AOSP `LocaleManagerService`, Android 16).

**What stays English:** logcat, the self-test's lines and the reports copied for
GitHub, so that what a user sends can be read. A number in any of them is written with
`Locale.US`: in Ukrainian "7.7s" was "7,7s" in logcat, and the emulator checks
missed the line (2026-12-23). A sentence a report shares with the screen is read
in English for it (`Words.inEnglish`). Diagnostics' log is English too, but for
two things: what JemRec told the user where they were, in the language it was
told in, and what a step of setup says, as setup's own screen shows the newest of that
log.
File names,
folders, the marks inside a recording and the settings file hold no words of any
language. Times and dates are in the language of the text, not of the phone, and
in Latin digits: the looks' fonts have no others. A time is always of 24 hours, and
what stands in it is the language's: 16:02, and 16.02 in Indonesian, as Android
writes it there.

**Letters the looks' fonts lack.** Doto (Deck's display) and Space Grotesk
(Multitrack's titles) have no Cyrillic, and Android would put the phone's plain
font in their place. JetBrains Mono comes first (`VariableChain` in
`ui/theme/LookColors.kt`), as it does for Deck's labels (`EngravedChain`), whose
Share Tech Mono has no Cyrillic and lacks five of Turkish's letters. Hindi's are in
none of the four and come from the phone, and so do Hebrew's.

**Right to left** (Hebrew, 1.28). Which way the screens are laid out goes with the
language of the text (`Words.rightToLeft()`, by the letters of `language_name`), and
not with the phone's: on a phone in Arabic, which JemRec is not in, the
text is English, and its screens are English's. Compose mirrors the rest by itself -
rows, paddings, the arrow back, corners. What it does not know was tried first, with
Hebrew letters in place of every text (about 190 pictures of the screens, 2026-12-27),
and is these:

- *What runs with time stays from left to right:* the waveform, the slider before it,
  the clocks at its ends, the bar that moves while setup works, Deck's running block
  (`LeftToRight`). So
  [Material 3](https://m3.material.io/foundations/layout/bidirectionality-rtl) has it
  for Hebrew by name: timelines, media controls and linear progress keep their direction. Its play
  button stands with the card's other parts, at the card's start: there is no "next"
  beside it whose side would say a direction. CallVault mirrored its waveform for Arabic
  at first, and then turned it back (madkongo/CallVault, read 2026-12-27).
- *A value keeps its own order in a line of the other.* Android orders a line by its
  letters, so in Hebrew "+44 7700 900461" was drawn "900461 7700 44+", and in English a
  line that began with a Hebrew or an Arabic name had its times the wrong way round
  and before the name, until 1.28. `whole()` puts Unicode's isolates round such a value
  ([UAX #9](https://www.unicode.org/reports/tr9/)); `words()`, `counted()`, `dotted()`
  and the menus' names do so to every value by themselves, and what is drawn with no
  text round it - a row's name, the clock, a folder - asks for it. In a language
  written from left to right, nothing but a value with a Hebrew or an Arabic letter gets
  any. A path or a file's name runs from left to right, each part after the one before
  it, whatever letters they are in (`leftToRight()`).
- *A text of ours reads its own way in a notification too* (`ordered()`). A screen goes by
  JemRec's language. A notification goes by the first letter that is in no isolate, and
  where there is none by the phone's language (AOSP `TextDirectionHeuristics`). So a
  Hebrew text whose first letter is Latin, "JemRec", or that has none outside an isolate,
  gets a mark in front: without it, JemRec in Hebrew on a phone in English had the second
  of two sentences first. In English on a phone in Arabic or Hebrew, a text with no
  letter gets the mark for the other way, and so does a caller's number that is a
  notification's whole title (`titled()`): it was "900461 7700 44+" there before 1.28
  too. A name that is a title gets none - it goes by its own letters, and one watch app
  drew Signal's isolates as squares
  ([coredevices/mobileapp#60](https://github.com/coredevices/mobileapp/issues/60)). `ordered()`
  also keeps a number before its unit: "12 MB" was drawn "MB 12".
- *No translation holds a mark*, and a test says so: the code puts them. They are for
  showing alone: none is in a file's name, the settings file, logcat or a report, and a
  search looks past them. What a contact's name or number brought along from a paste is
  taken out where it would undo them. Diagnostics' log, which keeps what a snackbar and
  setup said, has them, and lays each entry out by its own first letter. A field where
  something is typed has none, or a copy would take one along: its line goes by what is
  typed, and stands where the screen's lines begin (`asTyped()`).
- *Icons that point or read a way* are mirrored where Material's own are
  (`autoMirrored`): a speaker, a chat, call merge, open in new, undo, send, missed call.
  The arrows of a call's direction were drawn for both ways since 1.14.

An arrow between two values ("90 days → Never", in the list of what a settings
file changes) is a text of the language's, "←" in Hebrew: an arrow character does not turn
round by itself. The button over a call stays at the right edge of the screen, at the
height it was left at: Android takes no window's gravity for a side of the text's
(AOSP `Gravity.apply`, 12 and 16). The screen tests read their screens in Hebrew too, but for the
few that hold the clock, and measure where each letter was drawn (`DrawnOrder`).

How a language is added, and what checks a translation:
[docs/DEVELOPMENT.md](DEVELOPMENT.md#adding-a-language).

## A tap while the app is checking

Each time JemRec comes to the front it checks where setup stands and reads
again everything it shows - the recordings, the recorder, every setting.
What a tap does meanwhile is one table, an action a row with its reason (`Action`, in
`ui/Actions.kt`):

- **Not taken, the control greyed meanwhile:** Diagnostics' Self-test and
  Start recorder, Recently deleted's Restore and Restore all, auto-delete's
  choices, Messenger calls' caller-names switch, the folder dialog's Use
  default and home's lost-folder notice's Use the standard folder, setup's
  buttons that only move it on. The check itself is one of
  these: one at a time is enough, and the next return asks again.
- **Waits its turn, then runs:** an answer already given in a dialog that has
  closed - Delete, Delete all for good, Start fresh - and a control that is
  never greyed: the record control, setup's Open settings, Settings' switch
  for Android's debugging notification. Dropped, each did nothing, without a
  sign. A delete takes what its question counted, not what is selected when
  its turn comes: until 0.30 a row picked in the wait went too. Said yes to
  twice in the wait - nothing seen to happen - the second takes only what the
  first did not: each counted the same rows, and the second moved them again,
  "could not move" after a delete that worked. A row gone by its turn - from
  its notification, or auto-delete - is left out, as is one gone from
  Recently deleted, where Delete all for good takes every copy of a name - one
  for each place it is trashed in; where Android must be asked about two
  deletes, it is asked about each in turn. Delete, Delete all for good, Start
  fresh and the debugging notification's switch wait their turn past the
  screen, as the record control's own turn does: closed from Recents in the
  wait, each runs all the same, where it went with the screen, without a
  word. A delete, or Delete all for good, has any list open - a screen
  opened meanwhile - read again.
- **Taken at once:** what a picker brings back - a contact for the rules, a
  folder - which arrives as the app comes back to the front, while it
  checks (dropped, the contact was picked and nothing added: measured on an
  emulator while 0.12 was made, 2026-10-20); a chosen contact's removal, one
  preference written, as File names' and Whose calls' choices are; the call
  log's Allow, Android's own question, wherever it is offered; and
  Diagnostics' Copy a report, which changes nothing; and what the recorder is
  told as a setting changes, as the next call can come seconds later. Each of
  these stays live while the app checks: until 1.2 Settings greyed some of
  them there, and home did not (review, 2026-11-18).
- **Allow this Wi-Fi** waits for the check, then asks Android, with
  *Starting* in the header meanwhile rather than the screen held still.

## One window

JemRec's own ways in to its screen - the Quick Settings tile, the media
notification, every notification that opens it - start it with
`MainActivity.open`'s flags: NEW_TASK, CLEAR_TOP and SINGLE_TOP, as deep links
did already. A plain tap - a notification without a button, the tile, the
media notification - is a link of its own (`DeepLink.home`) to the recordings
list and its header, nothing narrowing it and nothing selected, as a Play
link opens it; until 0.30 each of these opened a window of its own on that
list. A notification's button opens what it names; Play and Share also bring
the recording's row into view unless it is in view already, below the pinned
header and with its day's heading when it is the first of its day, the
list's window widened to hold it - from a list left scrolled down, the
recording played with its player off the screen - and followed for a few
seconds as its player opens, which grew a row at the screen's foot past the
edge. While setup shows in the list's place - the pairing lost - a link's
row is let go, not kept to jump to later. Any link lets a question
left open go - "Start fresh?", "Delete all for good?": left, it came back
unasked on the next visit. The window there is comes forward, its intent
through `onNewIntent`, and what is on top of it in its task, such as a picker
opened from JemRec, is finished - Android's permission question too, which
is then no answer: the call-log offer stays, where it went for good. For an
opening - a plain tap, or the
launcher with JemRec on top - what a new window did, the keep-alive armed,
the notification listener rebound, a background kill looked for, the window
brought forward does too; a button's link never opened a window, and does
not. The activity is `singleTop`, so the tile's long press, which Android
starts, reaches it when it is on top. The launcher brings JemRec's task
forward with a picker left open still there. Over a task JemRec began
another way - by a notification, the tile - the launcher makes a new window
over the picker (measured with `am start` on the Android 12 and 17 AVDs,
2026-11-08), which
goes at once and leaves the task as it was (on a fresh start only: remade,
as when the phone is turned, a window stays); started into another app's
task, it opens there, as ever.
(`singleTask`, tried in review, finished the picker on a tap of the launcher
too, and a permission's question, and "delete this recording?".)
Notifications posted by 0.29 keep their old intents until they are posted
again. Until 0.30 the tile, the media notification and a
notification's tap each could open a second window over the first - read from
the code, not measured: their intents had no CLEAR_TOP, and only the media
notification's had SINGLE_TOP - and two answering machine screens could then
arm a test, or play the greeting into a take, unseen by each other. The
record prompt's full-screen window (opened while the phone sleeps or its lock
screen is in front, and over a locked call where no heads-up can show or the
power key is pressed under one: *Notifications off*, in
[after the call](#after-the-call-and-when-something-is-wrong), has the
measurement) has a task of its own: in
JemRec's, its NEW_TASK and CLEAR_TASK cleared that task, and the window in
it (read from the code; 0.29 did the same).

The window comes back where it was left after Android ends JemRec's process
in the background, as Android does whenever it needs the memory: the screen,
the home tab, each list's search and chips, the recordings picked. A
ViewModel does not outlive its process, so it keeps them in its
`SavedStateHandle`, saved with the window's state - "Save UI states" on
developer.android.com, for state a view model holds - and one made new takes
them back from there (`SavedPlace`); one that lived through - the phone
turned - has them already. Until 1.2 it came
back on home's first tab, the search and the selection gone (the practice
audit, 2026-11-17). An emulator check ends the process with `am kill` -
which ends only a process it is safe to, one in the background - from
Settings over the Calls tab, and finds both again; a Robolectric test makes
the window again from its saved state with a view model made new
(`ProcessDeathTest`).

## Keeping, deleting and cleaning up

- **Keep** - the bookmark on each row marks a recording to keep. A Kept chip
  shows only those, and auto-delete never touches them.
- **Delete goes to Recently deleted** - from the list, or in one tap from the
  notification after a call, which then offers Undo. A deleted recording
  waits 30 days, can be restored until then, and is then removed for good. In the standard Recordings folder that
  is Android's own trash, so other apps stop seeing the file at once. In a
  folder you chose, the file is renamed the way Android's trash names it
  (`.trashed-<expiry>-<name>`, hidden from most file managers), and JemRec
  removes it when the 30 days are up. In a name Honor's Phone app could match
  (`HonorNames`) the `@` is written `%40` and the `_` `%5F`, as it plays any file in its folder that
  holds the number and the time: with the `@` gone alone, a deleted recording kept
  its play button and played; with the `_` gone too, the button went (the Honor,
  2026-11-06). Recently deleted restores one at a time, or
  all at once (*Restore all*), and *Delete all for good* empties it now,
  after a question saying it cannot be undone - wherever each waits, with
  Android's own dialog for a file it does not count as JemRec's. Until 0.19
  only time emptied it, by choice; the user asked for both (2026-10-23). An
  emulator check taps both in the real screen and finds the file gone from
  Android's trash and the disk; Robolectric has no MediaStore to try it on.
  Android 17 added a trash to folders, and its folder provider reads the
  renamed file as trashed: it reports `.trashed-<expiry>-<name>` as `<name>`,
  marked restorable (the Android 17 emulator and the Honor, 2026-10-26), where
  the Android 12 and 13 emulators report the name as given. Up to 0.21, JemRec
  read only that name, so on Android 17 a recording deleted in a chosen folder
  stayed in the list, never reached Recently deleted and was never removed
  (issue #51). It now reads the name from the end of the document's ID, which
  still holds it, and takes the restorable mark alone as "in the trash" where
  the ID does not say. Android 17's own folder trash was tried and set aside:
  `trashDocument` moves the file out of the folder, to
  `/sdcard/.trash-storage`, and restoring it from there was refused to
  JemRec's grant on the folder. A second emulator check repeats the first in a
  folder picked through Android's picker, and backdates one there for the
  daily pass to remove; on the code before the fix it fails on Android 17.
- **Every copy is a row.** In Recently deleted a file is a file with a time
  left, so two of one name - the same call in two places, or one saved twice -
  are two rows, each restored or deleted on its own. Up to 0.28 it showed one
  per name: the other could be neither restored nor deleted, *Delete all for
  good* left it there, and it went unseen when its time was up. The list keeps
  one row per name, as a row there stands for a call. One file is one row, even
  with `Recordings/JemRec` itself chosen as the folder, where it is seen through
  both Android's trash and the folder, by one name and one expiry. In app
  storage a restore, the rename into the trash and a save each take a free name
  if that one is taken: a rename replaces the file that has it, and until 0.29 a
  restore there did, and a retried save truncated it.
  An emulator check saves one name twice in each of the two places Android
  runs, trashes the same name in both, and taps Restore all and Delete all for
  good on the four rows; a unit test holds app storage, which it does not reach.
- **Auto-delete** - off until you choose. It removes recordings older than 30
  days, 90 days, 6 months or a year, and calls shorter than 5, 10 or 30
  seconds - wrong numbers, hang-ups. A short call is caught as it is saved,
  so it never gets a notification. Only names JemRec gives
  (`FileNames.Parsed.ours`): another app's file in a chosen folder is left
  alone. What auto-delete removes goes to Recently deleted like anything else. The pass, and Recently deleted's 30 days, run
  once a day at most in a keep-alive run, so they wait with it: for a
  network, which its runs ask for ([Coming back without
  you](#coming-back-without-you)), and under the Battery setting
  *Restricted* for JemRec to be opened - a day or more late then, and
  nothing lost (review, 2026-11-18).
- **Share's `.m4a` is a copy of the call** - made in the app's own folder on
  the phone (`Android/data/…/files/shares`), handed out by the FileProvider
  one file at a time. It goes once it is six hours old - a share in flight is
  minutes old - swept at every share, every keep-alive run and every start of
  the app's process, and when its recording leaves the list, the way its
  notification does (`Trash.left`) - its last copy by the name, as the
  notification's - unless it was made in the last ten
  minutes: shared and deleted at once, an app that reads its share later - a
  queued upload - would lose it. Until 1.2 copies were swept only at
  the next share: a phone that never shared again kept every one, and a call
  deleted for good went on as its copy (the practice audit, 2026-11-17).
- **A recording not finished is not listed.** In the Recordings folder Android
  keeps it out of sight until it is finished. A folder you chose and app storage
  have nothing of the kind, and the file is there under its name while it
  fills: a save creates it at the first packet and fills it at the end, so a
  save under way, or one killed half way, was a row of 0 B. The list now leaves
  out what this process is writing, and an empty file wherever it is. A folder
  that does not say how big its files are keeps them listed, and a file said to
  be 0 bytes is looked at first: unknown is not empty. A file left empty by a
  save that was killed stays in the folder, unlisted, as nothing can tell it from
  somebody else's.
- **Recordings Android does not count as JemRec's** - typically ones made
  before a reinstall. Android asks before JemRec may move them, in its own
  dialog. Deleting them from the list, or changing an auto-delete rule, shows
  that dialog. The daily auto-delete pass has nobody to ask, so it leaves them
  alone.
- **One rule for the three places.** A recording reaches the rest of the app
  as a uri and, for app storage, a path. Which place that means is worked out
  once (`RecordingLocation`), and each place keeps its own ways of writing,
  listing, trashing, restoring and deleting (`MediaStoreRecordings`,
  `FolderRecordings`, `AppRecordings`). The screen reads the recordings and
  Recently deleted together (`RecordingLibrary`), from one listing of a chosen
  folder, as auto-delete's pass does for its purge and its rules.
- **A place that does not answer.** A chosen folder whose access is gone, or
  that was moved, lists nothing, and so does MediaStore where it gives no
  cursor - which reads as if their recordings were gone. A reading says
  which places answered (`PlacesAnswered`), and since 1.19.1 a recording
  missing from the list is not taken for one gone where its own place did
  not answer - or, where its place is not known, where any place did not.
  The Calls tab, by where the call's recording was saved - which the call
  ledger keeps since 1.19.1, so a call noted before asks every place -
  says **Recording out of reach**, not **Recording deleted**; no waveform is
  forgotten, where the pass forgot those of every recording in neither
  list, to be worked out again when the folder came back; a recording
  playing plays on where its place did not answer; and a notification's
  Play or Share, whose link carries where the recording was saved, keeps
  the notice and its Share copy, saying *JemRec could not reach the folder
  that holds that recording*, where it took them down as for a file a file
  manager deleted. A document in a folder chosen before is in a place no
  longer read: out of reach too, for the readers that know its place; its
  waveform, kept by name alone, is forgotten once every place read
  answers, as before 1.19.1. Delete and Undo after a call read each
  copy by its own place's answer (below). One reading is taken as it is,
  a place silent or not: after a move to Recently deleted or a delete for
  good, a name in no list read then has its notice and Share copy go
  (`Trash.leftUnlessListed`) - the copy acted on is known to have gone,
  and another by its name in a place that did not answer is not known of.
  An emulator check (`folder_out_of_reach`) moves a chosen folder away
  after a call and taps the notice's Play: the notice stays, the app's log
  saying it kept it for a place that did not answer; the Calls tab reads
  the call out of reach; the waveform's file is untouched. Then it moves
  the folder back: the call is listed again and read as recorded, its
  waveform the one kept. The snackbar's words, Share and a recording
  playing on are held by unit tests. On Android 17 the folder moved back is
  not enough: the access goes as it is moved away, and does not come back
  with it (the 17 emulator, 1.19.1 and 1.19.2 alike, 2026-12-19). So
  Android documents it for every version - an app "doesn't retain access"
  to what is moved or deleted (developer.android.com, "Access documents and
  other files from shared storage") - but the emulators of 12 to 16 kept it. The call stays
  out of reach, home asks for the folder, and once it is chosen again all is
  as it was, the waveform too.

## Marks inside the recording

What a row shows beyond its file name - that it is a message, that it is
kept, who a messenger call was with, and for Honor's names which way the
call went - used to live only in the app's preferences, by file name. An
uninstall deletes those and leaves the recordings, so after a reinstall on
the Honor (2026-10-24) the Messages chip found none and every messenger call
was "Telegram call". The file is the one thing that outlives the app, and
the one thing the three places a recording can live have in common, so each
recording now carries its own marks.

- **Where.** An Ogg Opus file's second page is its tags (OpusTags, RFC 7845
  section 5.2): a vendor string, then `NAME=value` fields, then optional
  zeros. MediaMuxer writes it with "libopus" and no fields, and cannot be
  told to write any (read from a recording's first bytes on the Honor). So
  the muxer writes each recording into a work file in the app's private
  storage (not its cache, which Android empties when storage runs low), and
  the file is copied into place with that one page swapped for JemRec's:
  `JEMREC=1`, and `JEMREC_MESSAGE`, `JEMREC_DIRECTION`, `JEMREC_CALLER`,
  `JEMREC_KEEP`, and from 1.2 `JEMREC_START` (when it began, in UTC),
  `JEMREC_PART` (one of a call's parts) and `JEMREC_CALL` (a part joined
  mid-call: its call's start), as they apply. The OpusHead page and the first audio page
  are the muxer's, byte for byte, and the tests hold the checksum to the two
  the Honor's own file carries; the other audio pages are joined in the same
  copy, every packet as it was ([quality and size](#quality-and-size)). A copy that fails is a recording not saved: the recorder's copy
  is kept for a retry, as when the muxer cannot finish. A work copy and then
  the copy into place need the recording's size free twice, so a recording
  whose save has failed once is saved the old way at the retry - straight
  into place, untagged, its marks in the app alone - rather than risk a
  week of failures and the recorder giving it up. Work files a save killed
  half way left behind, a day old or more, are deleted once in a process,
  before its first save. Until 1.14 every new work file swept them by the
  wall clock, and a clock set forward over a day between a save's two parts -
  a phone booted with a wrong date, then set by the network - deleted the
  first part's file mid-save (read from the code and the tests run a day
  ahead, not seen on a phone). OkHttp's and Glide's disk caches delete
  half-written entries the same way, once, as they open.
- **Measured on the Honor** (2026-10-24, a 20 s tone, not a call): Android's
  media scanner read a copy tagged this way as 20 s, as it did the untagged
  one; with a standard `ARTIST` field added it showed that artist, so it
  reads the page, zeros and all; the `JEMREC_*` fields show in no music app.
  A message JemRec saved and tagged on an emulator, put in
  `Sounds/CallRecord` under the Honor name of a real call, got that call its
  Play button in Honor's Phone app, which played it to the end in Honor's
  Recorder. And the 0.19.2 debug build, installed fresh beside 50 older
  recordings and two tagged ones, read all 52 once its audio access was
  allowed in setup, and noted the tagged message as a kept message and the
  Telegram call's caller by name.
- **Keep, after the save.** The tags are written at a fixed size (512 bytes,
  more for a long name) with room for the keep mark, so marking a recording
  kept, or not, rewrites that one page in place at the same length - a few
  hundred bytes, not the file. A recording from before this has no room,
  and after a reinstall Android counts the old install's files as nobody's
  and will not let JemRec write them without asking (a
  `RecoverableSecurityException`, on the Android 17 emulator, 2026-10-24);
  for those the mark is kept in the app only, as every mark was before - so
  a mark changed on such a file goes back to what the file says at the next
  reinstall.
- **Reading back.** The list reads the first two pages of any recording it
  has not read before - every one, after a reinstall; afterwards, only one
  copied in from elsewhere, or renamed - and notes what they say where the
  marks have always been read, before auto-delete can ask. Each file is read
  once. An emulator check saves a message, keeps it from its row, uninstalls and
  installs again: on Android 17 and 13 the row is a kept message again
  (2026-10-24), and Android's index still reads the file's full length.
- **Still read after it has left the list.** A file leaves the list for Recently
  deleted, for a query that failed, for a permission taken back or another
  folder chosen, and comes back the same file. Up to 0.28 its name was forgotten
  as it left, so the file was read again on its return, and a keep mark taken
  off a file JemRec may not write came back from the file. A name that is not
  listed now stays read, the newest 2000 of them, so the record does not grow
  with every recording ever deleted; past that a name goes, and its file is read
  again if it ever returns.
- **What holds to 2000, and what does not.** A message, a part, a direction,
  a start and a messenger's caller outlive their recordings in the app's
  preferences, so those five keep the newest 2000 names. A name the list has read stays past that, or
  is reading, as it does all of them after a reinstall: an old message used to
  lose its mark with its file still there, and with it the short-call rule's
  exception, so auto-delete could take it for a wrong number. Keep marks have no
  bound.
- **A row's time is the call's.** Writing the keep mark moves the file's
  date (by 4 s on the Android 17 emulator), and a row with no caller showed
  that date: it would have jumped to the moment of the tap. It now shows the
  call's start, from the name - as the day it is listed under, and a named
  row's time, already did. Only a file with no date and time in its name
  still shows its own date.
- **Seeing them at all.** After a reinstall Android counts the old
  install's files as nobody's, and an app sees those only with a permission:
  `READ_MEDIA_AUDIO` from Android 13. Android 12 has only
  `READ_EXTERNAL_STORAGE`, which reads every photo, video and audio file;
  JemRec did not ask for it, and on 12 listed no recording from before a
  reinstall, tags or none (the emulator check, 2026-10-24). The user chose to
  ask for it there too, on the same card, capped at 12 in the manifest.
- **What it does not cover.** A phone call's caller is still the
  call log's, as it always was. A folder you chose must be chosen again: its
  address was in the preferences too, and until then its recordings are not
  listed. Recordings in the app's own storage - only ever a last resort -
  are deleted with the app. Multitrack's caller colours belong to callers,
  not recordings, and are given out again.

## Settings to a file and back

*Export settings* writes the user's choices to a JSON file they save through
Android's own save screen, and *Import settings* takes them from one: for a new
phone, or after a reinstall (1.23,
[discussion #164](https://github.com/jemcik/JemRec/discussions/164)).
Android's own backup and its transfer to a new phone stay off for all of
JemRec: they take the preferences file whole, and it also holds the
recorder's token, the debugging port and setup's state. The backup would put a
copy on Google Drive, too; a file goes only where the user puts it.

**What travels is a list** (`SettingsFile.SETTINGS`, and the rules on whose
calls to record): 24 settings, each under its preference's own name, with how
it is read, checked, worded and saved. Nothing off the list is written, and
any other setting in a file is left out and counted: "2 settings in the file are
not ones this version of JemRec can use". `SettingsFileTest` holds every
preference JemRec has to one side or the other, so a new one is sorted as it
is made; CallVault once gave one no import rule, so a file's value for it was
passed over (c47b442b, 2026-12-03). What stays behind, and why:

- What Android asks about on each phone: the recordings folder, *Show who
  called* for messenger calls, *Record button over calls*.
- What is one phone's own: JemRec being on, the pairing, *Keep JemRec paired*
  and *Hide the debugging notification*, which setup asks about; the greeting,
  the SIM and the answering machine being on; *Phone calls in mono*.
- *Start without Wi-Fi*: it opens a port to every network the phone joins, and
  a file someone else could have edited must not do that.

Of six of these - the folder, the answering machine, the button, *Show who
called*, *Start without Wi-Fi* and mono - the file says that the phone had them
on, no more (`by_hand`), so that the other one can list them under *Left to do
here*. A line goes once its thing is done, wherever that is done; the list is in
memory only, and *Done* clears it.

**Every value is checked before any is used**, each by its own rule: a choice
this version has, a number from its own list, a messenger it knows. One it
does not take is left out and the rest go in. CallVault's was checked only in
part until its 0ad60a4a (2026-11-29), and a file from another version could stop
its recording or crash its settings. `format` is raised only for a file an older
JemRec would misread; a new setting is no reason to.

**An import does what the switches do.** Each setting but the rules on whose
calls to record, below, is saved by the function its own switch calls, so call
tracking still takes the answering machine with it and auto-delete runs at
once; only the recorder is told once for all of them, by `SettingsSync`, which
sends it whatever it holds otherwise ([settings kept in
step](#settings-kept-in-step)), and before auto-delete, which can take a while
over many old recordings. CallVault wrote its preferences alone at first: app
calls switched on by a file read *On* and were not recorded until the app
started again (its ee295d48, 2026-11-21). With the recorder out of reach the
settings are saved, and it gets them at its next start or check, as after any
change.

**What is shown is what is done.** The lines on the screen and the saves come
from one look at the phone (`SettingsPlan`). *Import* looks again, and if the
answer is another - a messenger installed, a contact deleted - shows that
instead of doing it.

**The people** under *Whose calls to record* are kept as links into this
phone's contacts, which another may not know: a contact of the same synced
account is found there, but for one of no account the link is an internal
number, and there it can come to someone else (AOSP's
ContactsProvider, read 2026-12-22). So the file has each one's phone numbers,
with the country code where the phone knows it, as CallVault's does, and only
while the choice is *only some* or *all but some*. On import:

- Each number is looked up as a caller's is (`CallLogLookup.contactFor`), and
  everyone in the file comes out in one of three ways (`ChosenPeople.match`): as
  a contact of their own; missing, by a number of theirs no contact here has; or
  with each of their numbers in a contact found for someone else, two in the file
  who are one here. A person's contact is the one with the most of their
  numbers: a landline two people share does not bring in the other. Where some
  tie, someone moves over for one who could be nobody else. Three patches for
  one case each had let the next through (1.23's reviews): two of one number came
  back as one, one took the only contact another had, and with only Mum in the
  contacts, Dad of the same landline was neither found nor missing. So it is
  one rule now, held to by 20,000 made-up cases (`ChosenPeopleTest`).
- Someone found by one number may have others in the file that no contact found
  has: a new mobile, or the contact is someone else of the same landline. Calls
  with those go by whoever has them here, a contact not chosen or the switch for
  other numbers, so the list says it under the name (`Found.apart`).
- The choice, the switch for other numbers and the people go in together, in
  one save, or not at all: *only these* with nobody chosen would record no
  contact, and saved one after another there was a moment for *all but* the old
  people and the new, which left out calls that neither rule does (1.23's
  review). Where they cannot go in - nobody found, the contacts not allowed or
  not answering - this phone's stay, and the screen says so and why: with
  nothing said, such an import read as a phone that had the file's settings
  already (1.23's review).
- Someone not in this phone's contacts is one of the numbers not in your
  contacts to the rules, so that switch decides. The list names each such
  number and says which it comes to.
- Contacts that stop answering part-way leave the people out of the file, and
  the export says so: a list short of someone would leave their calls out on
  the other phone without a word. Reading them with the function the screen
  uses, which passes over whom it cannot read, did that (its test,
  2026-12-22). The file then says how many people there were
  (`people_left_out`), for the other phone to say it too.
- A file with more than 500 people is taken without them, as each is looked
  for. A number saved with the caller ID hidden or shown for one call
  (`#31#`, `*31#`) goes without that code, as in file names.

**The file itself.** Android's pickers do both, so JemRec asks for no storage
permission. The open one takes files of any type: a cloud or a messenger can
hand a `.json` back under another type, and Android's picker greys out what
does not match exactly; what is inside decides. A file over 1 MB, one that is
no JSON, and one of nothing but brackets, which ends Android's JSON reader
(`StackOverflowError`), are not JemRec's. A comma too many in a list is no
error to that reader: it leaves a Java null there, and asking for it throws, so
the lists are read past it. A provider gets 30 s, as an audio file for the
greeting does: past that the read is let go and the file closed under it. A
save goes over a longer file with `wt`, or its old end stays; one that fails
part-way is deleted, and so is the empty file the picker made.

*When the fault is the file's, the words say what to do*, and the log says
only the kind of error: a provider's own words may hold the file's name.

`settings_file` does it on the emulators through Android's own screens, with
JemRec's process ended under each: every setting but the messenger apps
(Android 12 has no such choice), the file brought back under a type Android
does not know, two people found again after their contacts were deleted and made
anew, a third not, entries no file may have left alone, the answering machine
left off and said to be left to do, and the recorder told its share of it by the
import. On the Honor (Android 17, debug build, 2026-12-22), through MagicOS's
pickers: the owner's settings to a file and back again unchanged; in between, a
file with two contacts chosen, which were found, and one number nobody there
has, which was named, with the recorder at the file's quality at once.

## After the call, and when something is wrong

A recorder that stops recording without saying so is worse than none: you find
out on the day you need the call. So JemRec says so, in notifications - and
on its home screen, where a notification cannot.

- **After each call** - who it was with and how long, with Play, Share and
  Delete. An icon in the status bar but no sound, one at a time, and it can be
  switched off in Settings. Delete moves the recording to Recently deleted
  in one tap, and only with the phone unlocked (1.2,
  `setAuthenticationRequired`: from a lock screen, a recording of a call was
  one tap from the trash). Until 1.19 it asked first, in the notification
  itself - a question from when a delete was final (#165, #212). Now the
  notice turns into *Moved to Recently deleted* with **Undo**: Material asks
  no confirmation for what can be undone and acknowledges it with an undo
  (M2, Confirmation & acknowledgement), and CallVault's after-call notice
  does the same. Android closes the shade after a button that needs the
  unlock, locked or not (SystemUI's `StatusBarRemoteInputCallback`, AOSP
  main, read 2026-12-17), so the Undo waits there; Undo needs no unlock and
  changes the notice in place. It brings back only the copies that Delete
  moved, each known by its name and its expiry in Recently deleted, read
  just after the move: a part restored in the app and trashed again, or
  another copy by the name, stays where it is, as CallVault's Undo restores
  exactly its own. Of several copies by the name, the one moved is the one
  whose expiry is nearest to the 30 days a move gives now: the newest,
  unless the clock was set back since an older one went. Where a copy of
  the name does not say when it goes (a provider that hides it), the
  newest by the name is taken, as before.
  Undo puts the call's notice back as it was, in the Undo's place, so a
  message's does not sound again - where the recording its Play opens is
  listed; where it is not, or a newer call's notice is up (a message's
  aside), or the notice was switched off, the Undo's goes instead. A Delete
  that finds the recording in Recently deleted already - another app's
  trash - moved nothing and offers no Undo: *Already in Recently deleted*.
  Where one part of a call moved and another could not, the Moved notice
  offers the Undo for the one moved and says why the others stayed: *1 of
  2 parts moved to Recently deleted ... 1 could not be deleted.*, or *1
  more needs Android's yes: delete it from JemRec's list.* where MediaStore
  asks the user, which only the app can show. Until
  1.19's last review a note said *Could not delete the recording.*, the
  moved part with no way back from there. A Delete sent again from such a
  notice - a stale one, or a second tap - keeps the Undo of what the first
  moved and adds what it moves itself; until 1.19.1 its own Undo took the
  first's place, or a note with none, and the part moved first could only
  be found in Recently deleted. Where part of a call is back -
  by the Undo, or by the app's Restore before it - and the rest could not
  be brought back, the note speaks of the rest: *Could not bring it all back: the
  rest is in Recently deleted.*, *Open JemRec to bring the rest back, from
  Recently deleted.* where MediaStore asks the user, or *part of it was
  deleted for good*; where part of it was deleted for good and the rest
  stays in Recently deleted, both: *Could not bring it all back: part of
  it was deleted for good, the rest is in Recently deleted.*, whose tap
  opens it there (until 1.19.1 it said only the first). Where the app's
  Restore brought the recording back before the Undo, the Undo does not
  put the call's notice back: the Restore took the Moved notice down, and
  the call's notice, posted then, would come as new - a message's sounding
  again.
  The Moved notice and the notes Delete and Undo leave are silent, posted
  anew where the trash took the call's notice down, and never over a newer
  call's notice; a tap on the Moved notice, or on a note saying the
  recording is in Recently deleted, opens it there. The Moved notice, and
  such a note, goes once none of the copies it speaks of is left there -
  restored in the app, or deleted for good - and lasts no longer than
  Recently deleted keeps the
  recording, where the call's notice had no timeout (a message's, an early
  end's): a note about copies in Recently deleted already goes when the last
  of them does, by each one's own expiry, a minute at least, where until
  1.19.1 it lasted from the note as long as the call's notice would have,
  or 30 days where that had no end. Delete and Undo find the recording by name in one look at every
  place, no file opened for its length: the list's own read opens each
  file whose length it does not know yet, a chosen folder's every one the
  first time, in a broadcast's time. A place that
  does not answer - MediaStore giving no cursor among them, which
  `ContentResolver.query` does when the provider crashes - is never read
  by Delete or Undo as the recording deleted for good, and a copy Undo
  cannot find where its place did not answer is said to be out of reach.
  Each copy is read by its own place's answer: until 1.19.1 any place
  silent made every copy unknown, so with a chosen folder lost, a call in
  the standard folder that another app had trashed read *Could not
  delete*, and one deleted for good *could not reach*. They,
  the app's Restore and its delete for good run one at a time, and Delete
  all for good leaves a recording that is back in the list: Recently
  deleted read on the screen, then an Undo, and MediaStore's delete by
  the row's uri took the row restored too - the recording the user had
  just got back. Its words in the log - and in a snackbar, where any could
  not be deleted - *asking Android about N*, count those Android is asked
  about; until 1.19.1 one left for being back in the list was counted
  too. Android's own folder provider gives a renamed file's old
  uri no answer, so there it counts as one that could not be deleted. The
  call's notice goes when its
  recording goes to the trash or for good, from the list, by auto-delete or
  on Android's own yes - unless another copy by its name is still listed,
  whose notice it is as much (until 1.19.1 it went with either copy): a message's has no timeout, and one
  deleted from the list stayed, with Play, Share and Delete on nothing (the
  Honor, 2026-11-06).
  One a file manager deleted goes at the Play or Share that finds it gone.
  One notice for a call, whatever it is in (1.4). A call a lost recorder left
  in parts says so - *Recorded in 2 parts, 1:49; about 13 s between them not
  recorded* - with Play on its first part, as the Calls tab plays it, and
  Delete on every part, told as *Both parts moved* - or *1 of 2 parts*,
  where one was trashed from the list before or could not be; no Share, one part being
  half the call. Until 1.4 it was told by its part with the most audio alone,
  with that part's length and Play, Share and Delete on that part: *Recorded,
  1:13* and *Recorded, 1:41* for calls of about 1:50 in two parts (the Honor,
  2026-11-19). A call whose recording stopped early has its notice in the
  early notice's place (below), and a message cut short says so in its own.
  Since 1.14 the notice is the last call's: an earlier call - saved over 30
  minutes after it, or begun before a call an after-call notice shows (the
  everyday one, the early one or a silent warning; compared on the clock
  since boot, which no setting of the date moves: a phone booted with a
  wrong date, then set by the network, made the newer call the older) -
  never takes its place. Each call's start is read on the wall clock and
  turned to the clock since boot when it is compared or its notice posted.
  A date moved by more than the time between the two calls' starts, from
  one call's start until its start is turned and not in the other's -
  forward in the newer call's, or back in the older's; by hand, or the
  network's time arriving mid-call after a dead battery - reads the two
  the wrong way round: where the newer call's notice comes second, it is
  withheld and the older call's stays; where the older call's comes second,
  collected late within the 30 minutes, it takes the newer call's place.
  The list has both recordings. Reading the start on the
  clock since boot as the call begins would mean carrying it through the
  save and the recorder's file; it is left so (the user's decision,
  2026-12-03, 1.14's review of round 2's fixes). Its everyday notice is not posted, the list has
  it; a silent one is told, unless a newer call's silent warning is up; one
  stopped early keeps the early notice's place, unless a newer call's early
  notice is there - neither its save's early notice nor its own takes that
  one's place (1.14). Nor does an earlier call
  take a newer call's notice down, the date left alone: one collected late,
  within the 30 minutes, did (1.4's review round 3). Since 1.14 the silent warning,
  titled *Call recorded, but silent*, with who in its text and the call's
  time beside it, has an id apart from the everyday notice: the older
  call's everyday notice gives way to it, as to any newer call's notice,
  and the next call's everyday notice stands beside it. Until then they
  shared one id, and the next call's notice took the warning down before it
  was seen (1.14's review round 1). There is one such id: a newer silent
  call's warning replaces an older one's; the older recording is in the
  list, its waveform flat.
  ShizuCallRecorder keeps its error notice apart from the one after a
  recording, and CallVault has one per kind of failure. A call's parts are gathered by Telecom's id for the call, not by
  its start, which a part not joined does not carry: two calls of a call
  waiting under a revived recorder could be told as one call in two parts
  (1.4's review round 1; read in the code, not produced on a phone).
- **Missed call** (1.16) - a call the answering machine took whose caller
  hung up during the greeting, said as a dialer says a missed call: on its
  own channel, *Missed calls*, with a sound and the light on, *Call back*,
  and a tap to the Calls tab ([a call you did not take](#a-call-you-did-not-take-is-a-missed-call)).
- **The recording came out silent** - every recording is decoded and measured
  once it is saved. A muted capture still produces a file of the right length;
  this is what catches it. A recording with only one side is NOT reported,
  because it cannot be told reliably: on the phone this was built on, a call
  with both voices audible had one channel all but silent - the other carried
  the whole call. Nor one under ten seconds (1.4): the first seconds after an
  answer often hold no voice yet, and a 5.5 s part a lost recorder left of a
  WhatsApp call - 4.5 s of live line, -62 to -73 dB, then about a second of
  voice - was told
  silent (the Honor, 2026-11-19), the floor being half a second of sound. A
  capture muted on every call is said at the next call of ten seconds or
  more; one muted only on some - Wi-Fi calling, on some phones - goes unsaid
  on a call under ten. A call in parts is silent only if every part long
  enough to judge is. Since 1.14 a recording saved over 30 minutes after its
  call - by a reconcile, the recorder long down - is checked too, and told
  only if silent, as an earlier call's (above): until then it was not
  checked, and a silent one never said (1.4). On a phone call, where Phone
  calls in mono is off, the warning names it - what brought the sound back on
  some phones (#145; BCR #214 and #530, a silent Xiaomi capture fixed by
  16 kHz) - as something
  that *may* help: on a Sony it was mono that came out silent (BCR #943). A
  messenger call's warning does not: the setting is the phone call's capture
  alone.
- **The recorder is down** - after two minutes, with the reason: it needs a few
  seconds of Wi-Fi, or Android has not allowed Wireless debugging on this Wi-Fi
  (with *Allow this Wi-Fi*), or it cannot connect and the pairing is probably
  gone (with *Pair again*), or it could not start. It goes away when the
  recorder is back. The home screen's header says the same at once, each cause
  with its own line, and only off Wi-Fi does it say to join one. A pairing
  turned away twice in a row sends home to setup's pairing step instead, which
  says why: through 0.19 the header told the user to join a Wi-Fi they were on,
  their pairing deleted (the Honor, 2026-10-24). Since 1.1 it also says, with
  Android's pairing timeout on, that Android deletes a pairing 7 days after it
  is made (see [Keeping the pairing](#keeping-the-pairing)).
- **A call was not recorded** - in automatic mode, with call-log access, the
  call log is held against what was recorded, and an answered call with nothing
  to show for it is reported once. Recordings you delete do not count as missed:
  the app notes each call as it saves it.
- **Recording stopped**, during the call (1.2's reviews) - the call's own
  silent notification says *Recording stopped* the moment the recorder says
  so: *Trying again - this part of the call is not recorded* while its capture
  is made anew every 10 s, or nothing has reached the recording for five
  seconds (a stall no read fails in), back to *Recording call* once reads
  have flowed for five seconds, or *The
  rest of this call is not recorded* when the encoder or its file ended
  (`CallNotice`; the recorder's `RECORDING_STOPPED` and `RECORDING_BACK`
  wakes, dropped once the call is over). Silent, as the call's notification
  always is: a sound mid-call is what it must not make. Produced on the
  Android 17 emulator, the phone's storage filled mid-call (`early_end`). A
  recorder ended mid-call cannot say it, so the call's service watches it
  (`RecorderWatch`, 1.2's reviews): every 5 s it asks
  whether the recorder answers - one ping, then the five a destructive step
  asks - and gone, the notification says *Recording stopped* and the
  recorder is revived, again 30 s after one that would not start (timed,
  not counted in looks, which take ~2.4 s of pings each with the recorder
  down; the looks go on meanwhile, so a call that ends then is read as over) -
  or at once, at the first look on Wi-Fi the failed try did not begin on
  (1.16.1). A try needs Wireless debugging, which needs Wi-Fi, and one that
  failed for want of it waited the 30 s out though Wi-Fi was back: on the
  Honor, 2026-12-09, Wi-Fi dropped as a try connected (802.11 reason 34), was
  back as a new network 0.5 s after the try gave up, and Android had Wireless
  debugging on again 18 ms later; the next try came 37 s after, a second
  before the call ended. Each Wi-Fi connection is a network of its own (146,
  then 147), so the watch reads the network before each try, and a look on
  another - or on one where there was none - tries then (`stopped_early`'s
  `wifi_return_pass`); a try that failed on the Wi-Fi it began on - a network
  Android refuses, a pairing lost - still waits the 30 s. A Wi-Fi counts once
  it is connected (`NetworkRevive.connected`, for every revive and for the
  keep-alive's choice of a network): Android lists a network from the moment
  it registers, before it has its address (152 ms on the Honor that day),
  and on Android 12 to 16 Wireless debugging switched on then is switched off
  again by Android's own Wi-Fi receiver ("Network disconnected. Disabling
  adbwifi."), which a revive would note as the Wi-Fi refused (review r11; read
  from AdbDebuggingManager, not produced). Of two Wi-Fi networks, the phone's
  own - internet as a capability, unrestricted - is read before a second one
  (OEM-paid, or local-only for another app), which Wireless debugging does
  not follow; two that both carry internet and are unrestricted are read in
  Android's order, as an app cannot always tell which is the phone's own
  (the default network usually can, but not under a VPN, with mobile data
  the default or for a blocked app). *Blocked* counts as connected: it is
  what Android tells an app whose own sockets it blocks (Doze, the standby
  buckets, Battery Saver, an always-on VPN that blocks without it) in place
  of the state, and says nothing of the Wi-Fi - Wireless debugging is
  Android's, up whatever JemRec's block. Not covered: for a blocked JemRec a
  Wi-Fi still getting its address counts as before (a call's service is blocked only by such a VPN, down; a stated
  limit until someone reports it, the user's decision of 2026-12-09); a Wi-Fi
  kept with no address after its DHCP times out (an overlay AOSP has off) is
  no Wi-Fi to JemRec, though Wireless debugging could run there; and a roam
  to another access point of the same Wi-Fi keeps the network, while Android
  12 to 16 switch Wireless debugging off at a new BSSID ("Detected wifi
  network change"), so a try a roam breaks waits the 30 s - an app reads the
  BSSID only with the location permission, which JemRec does not ask for.
  Started again while the call is up it records the rest of the call, a
  recording of its own, the time between lost - measured on the
  Android 17 emulator first by hand (4.2 s and 10.8 s saved, 8.8 s between
  lost) - neither said to have stopped early. A recorder started mid-call
  sees the call's off-hook as the first state Android tells it, no ring
  before it - or a ring over the call already up (call waiting: the next
  off-hook is the joined call's, unless an idle or the mode leaving the call
  says it ended first; only a ring that sounds, or, with a Bluetooth
  headset connected, one Do Not Disturb lets through, changes the mode - or
  another app's call ringing through Telecom (a self-managed call: Meet's) -
  Telecom plays no ring for it but takes the ring's mode, unless the work
  profile is quiet - AOSP's Ringer.startRinging), or,
  the call
  on the SIM that is not the default, an idle with Telecom holding a phone
  call and the audio in a call (read in AOSP's TelephonyRegistry, not
  produced) - so it cannot tell which way the call went: it names the file
  `_joined` and says so in the call's start, and the saver takes the call
  that was up at the recording's start, whichever way - Telecom's call made
  active last before it, or the call log's entry whose span holds it, waited
  for before one held only by the slack for a ringing - so its caller, its
  rules and its way are that call's.
  Until round 10 of 1.2's reviews such a part was matched to no call: kept
  as an unknown outgoing call whatever the rules (read in review, not
  produced). In Ask first a phone call's start asks nothing again: a call answered
  Record is recorded on, one answered Not now is left - the answer
  forgotten once the audio mode goes back to normal, or to a ring's (the
  call up hung up while a waiting one rings - not a ring over a call on
  hold, which goes on, its Record with it - not a Not now; rounds 26, 27), so a call redialled quickly is
  asked about - except a joined start that came through a ring, which may be
  the waiting call itself, the call up having hung up while it rang
  silently: asked again, never given the other call's answer (round 13).
  A messenger call's revived start says no "joined" - the recorder names no
  messenger file so - and is asked about again: one call swapped for the next
  in the app, no mode change between, cannot be told from it, and an answer
  carried over would record a call nobody was asked about (review round 18).
  Its first part is kept with it: only the revived recorder's own first start
  of the same app's call, after the loss, is taken for it (round 17 had the
  first part dropped; round 18 any start until the call's end kept). A
  joined start continues a phone call only: one over a messenger call whose
  recorder was lost is a phone call rung in during it, asked about and
  saved on its own (round 19). And with the recorder lost and not yet back
  in the call, the call's mode left ends the call there and then: the
  revive, tries of seconds each, can land in the next call, whose start was
  taken for this one's (round 19). Left: normal, or for a phone call a
  ring's mode - a waiting call ringing once the call up hung up never
  passes normal (AOSP CallAudioModeStateMachine; round 20) - but not a ring
  over a call on hold (below; rounds 25, 26). A phone call at
  once: Telecom sets those only with no call active (UnfocusedState,
  RingingFocusState), so a waiting call answered at once - End and answer -
  is the next call whatever the mode says by then (round 21). A messenger
  call after 1.5 s out without a break, as an app switching its route flips
  the mode and the recorder's own watch waits as long (Voip; rounds 20,
  21). Not when the recorder was back as the mode left - the watch says so,
  by its own revive or a look that finds it up again, or one ping at once for
  one back since that look - its start
  perhaps still on its way (a wake: up to three tries of 10 s, about 34 s at
  most), nor once a revived recorder
  has said the call: their own end ends it, the parts saved together (round
  20). One back later is in no call of this one's: a ping and five more,
  2.4 s, let a revive landing in them keep the call, and the next call's
  start was taken for it (round 22). A call whose kind was switched off since
  it began - Phone calls, or its messenger - is ended with nothing asked, a
  messenger's after the same 1.5 s: a recorder back leaves it alone and says no
  end of it (1.24; `endsIt`), unless it was back before the switch, or its
  Record was tapped and took, or it was never gone: its pings failed with no
  other started, so it records on, says the end, and the notification says
  *Recording call* again (before 1.24, *Trying again* to the hang-up). "Back"
  is the watch's word since
  this loss: a revived recorder lost again before the watch's next look,
  or one whose revive began before a phone call rang over a messenger call
  that then ends under the ring (the recorder finds a messenger call only in
  communication mode, Voip; the watch starts none under a ring it takes for
  the call, round 26), leaves the end to the watch's two looks - each
  a second fault within seconds (round 23); so does a recorder revived
  before the mode left whose call ended before it found it - a messenger
  call from the same app within those looks is then taken for this one's,
  as a redial was in round 18 (round 24). A phone call's mode left - normal,
  or a ring's - ends it for the next start, of a file begun after or of
  none, even with the loss found only after the hang-up: the redial is the
  next call (round 24) - when the mode leaves the call; a redial within
  the end-of-call tone (about 1.6 s after Telecom's end on the 12 AVD,
  2026-11-19) never passes normal - AOSP OtherFocusState keeps the call's
  mode through the tone - and with exact call tracking on, Telecom's own
  list emptying ends the call there instead (round 29; off, such a redial
  is taken with the call before): Telecom sends the call's DISCONNECTED to
  the in-call services (InCallController.onCallStateChanged, updateCall),
  and android.telecom.Call takes it out of the list on that update
  (internalUpdate, fireCallDestroyed, Phone.internalRemoveCall,
  onCallRemoved), while CallAudioManager starts the end-of-call tone on the
  same DISCONNECTED (playToneForDisconnectedCall) - read in AOSP main, and
  produced by `stopped_early`'s "telecom" redial pass on the 12 and 17
  AVDs (2026-11-19): no normal between the calls, the redial told apart;
  with the list's line planted out, the two were one call (12). Only the last call gone counts: one of two hanging up -
  a held call's other - leaves a call up (CallTrackerTest, round 30); and
  not a ring's over a call on hold, which is
  still up (AOSP OtherFocusState: a new ringing call goes to
  RingingFocusState unless the phone is at the ear; read in AOSP, not
  produced), told by Telecom's own call list with exact call tracking on -
  for the mode's end, the watch's looks (which take that ring for the call,
  and try no revive under it: one started then sees the ring first and its
  start is no joined one - the loss said all the same, round 27) and a
  Record kept - not a Not now: the recorder itself asks at the call answered
  over the held one (round 27); with it off a held
  call can be split in two there (rounds 25, 26). A waiting call that rings
  silently sets no mode at all: only a ring that sounds, or, with a
  Bluetooth headset connected, one Do Not Disturb lets through, does - or
  another app's call ringing through Telecom (a self-managed call: Meet's) -
  Telecom plays no ring for it but takes the ring's mode, unless the work
  profile is quiet (AOSP Ringer.startRinging, shouldAcquireAudioFocus;
  RingingFocusState) - so its answer is not seen and it is taken with the
  call before, as the recorder's own call waiting is (Calls.onCallStart,
  RECORDING_ALREADY; round 21). A phone call ringing over a messenger call
  whose recorder is lost is the messenger call still, for the watch too -
  four minutes at most, timed, as with a recorder (round 21: it ended the
  messenger call after two looks; round 22: counted in looks, which take
  their pings with no recorder, it was six). What the lost recorder left of a call -
  ended so, by a new call's start, at a message's start, or at an end with
  no file of its own - is a part of it, one file alone too: no short call;
  and the loss is that call's, not the next one's (round 21). Lost unseen
  too: killed in the call's last seconds and found down only at a look
  after its mode left (round 29), or started again by another path between
  the watch's looks - on the 12 and 17 AVDs (2026-11-19) the Wi-Fi revive,
  its line a quarter to half a second after the hang-up, started a recorder 5-9 s
  later that joined the redial, no look having found the loss (on the AVDs
  that revive fires at most dials and hang-ups; a phone on steady Wi-Fi
  should not - inferred). A joined start (a recorder whose watch began with
  a call up), or a recorder started since the newest file of the call
  began (DaemonLauncher.launchedAtMs: one is started only when none
  answers, once an out-of-date one has quit, which it does only with no
  call, recording or fetch under way, or once a wedged one was killed) - timed by the file's own start, not
  by when its wake came - says the recorder writing it is gone; what it
  left is a part (round 30: saved as a whole call). Gone perhaps only after
  the call's end, its end's wake not yet in: the part is then a whole call,
  which errs safe - a part only escapes the short-call rule (round 31). An
  end that names no file marks the files held only on such a sign: the end
  of a call whose start never came - left out by the rules, or its
  recording would not start - names none either (round 31). A message under
  way so is still a message (LostMessages), noted before its file's hold
  goes, and its call hung up as at a loss the watch finds (round 31; the
  hang-up with exact call tracking on, as every message hang-up) - its
  window ending before what the recorder after it began, which is not the
  message (round 33). That file, begun in the message's own call while
  nobody has it (the microphone still muted), is the caller's: a part by
  its joined name, and a test call's noted with the lost message and
  dropped by whichever save meets it, no second test call counted (rounds
  32, 33); not asked about in Ask first. Its joined start ahead of the
  message's own wake - each up to about 34 s - loses the message the same
  way, nobody taking it up, by the joined file's own start (rounds 32, 33;
  with exact call tracking on: the message's call is Telecom's). A
  messenger call's recorder lost unseen and started again mid-call by
  another path is saved as two calls - the first's file a part, the rest a
  call of its own, each told - where a loss the watch saw keeps one call:
  the revived recorder's first start is taken for the same call only after
  a seen loss (round 17), and telling such a start from a redial in the
  same app would need the messenger's confirmed time out of its mode,
  which the service keeps only with the loss seen (round 31; read from the
  code, not produced). The release
  check `messenger_recorder_lost` ends the stand-in messenger's call during
  the revive: ended from the mode, its file saved as a part (Android 16 and
  17 AVDs, 2026-11-18).
  Call waiting at the revive is followed: the recording's own call is the
  one made active last before it, the other call up in the file too. The
  part before is saved at the call's end by the call's own service, with the
  part after, every file claimed before the first is saved, and the call is
  told of once, by the part with the most audio - its notice, which since 1.4
  speaks for every part saved (above), or what went
  wrong if none saved; the others have no notice of their own, so an empty
  end no longer says "Call not recorded" of a call with minutes saved
  (rounds 12, 13), and a part that could not be saved says *Part of a call
  not saved* (round 14); either failure's alert goes once every file it was
  about is saved after all (rounds 15, 16). Where the call's end does not save them - the watch
  ends the call with no recorder to say it, a process killed mid-save - the
  service has noted them as one call's (`CallParts`), and a reconcile saves
  them together and tells the call once, leaving a part alone while its
  call's service is still saving the other. Such parts are no short calls to
  the short-call rule (marked by name, and in the file's tags where known
  before it is written: after a reinstall, a file known as stopped early
  only from Telecom's end is judged by its length again). The service
  keeps the call's file names from its starts, and a reconcile does nothing
  while a call is up: its call is not in the log yet, and whatever it saved
  would post a notice. One so left is owed, process-wide, and the next
  call's end kicks for it: a kick made for what a lost recorder left, its
  run landing in a redial, left those files to the heartbeat - the service
  that owed it stood down in between (review round 25). A call's end kicks
  under a work name of its own, so a run begun before the end - its
  reconcile left for the call - never takes that kick for itself (KEEP)
  and ends with the files uncollected (rounds 26, 27) - and one of its own
  name still running has it queued behind it, not dropped (round 28). A
  reconcile leaves alone any file the call's service holds - from the
  call's start until its end's save has claimed it - so it never saves a
  call's own file in the seconds before the end's wake, with one read of
  a call log not written yet (round 28) - nor a message's, which the
  recorder names only at its end: while one is under way, any file begun
  from a minute before it started (round 29). Its end holds the file by
  name before it lets go of the message, and the reconcile reads the two
  the other way round, so the file is one or the other at every moment
  (round 30). The missed-call check waits out a ring too. A part joined mid-call - the call's only
  recording, its recorder revived minutes in - counts as that call's in the
  missed-call check, the Calls tab and the list's labels by the call's own
  start, which the saver found and the file keeps (its tags, and the app's
  note of its start), the ledger too for the missed-call check; by any start in
  a call's logged span, as round 11 had it, a redial's recording was taken for
  the call before (review round 12). Each ledger entry accounts for one call,
  the closest of its way, as each recording plays for one: by every call of
  its way within three minutes, a redial's recording gave the call before
  its status and silenced its missed-call alarm (review round 12). While
  such a part waits on the recorder it counts for the call it began in,
  either way. Every match of a recording to a call is by when it began in
  UTC, noted as it is saved - by name, and in the file's tags for a
  reinstall: its name holds only the wall clock where it was recorded, read
  in the zone the phone is in now, and after travel every older recording
  was matched hours off its call (round 13, read in the code); a recording
  saved before 1.2 has only its name. And
  "JemRec is not recording calls", due two minutes into a recorder down, is
  posted silently while the audio mode is anything but normal: Android mutes
  every notification while telephony is not idle, a ring included (AOSP
  NotificationAttentionHelper.disableNotificationEffects), and in an app's
  call outside Telecom plays it as a tone in the earpiece
  (playInCallNotification); held to the call's end instead, it went untold
  when no service saw the call (review rounds 10, 11). It is posted again
  with its sound once the mode is normal - at the call's end by its service,
  else at the next revive (rounds 12, 13: marked said, it was never heard) -
  unless the user swiped it away or opened JemRec (round 14). The reconcile and the call's watch with no
  recorder count a call up only in a call's mode - a phone call's or an
  app's - not a ringtone's, which another app can leave set: they waited on
  it for ever (read from AOSP, not produced) - but a messenger call's watch
  counts a phone call ringing over it as the call (rounds 21, 22), and a
  held phone call's watch a ring over it (round 26); a watch
  whose recorder has said the call waits for normal, as the recorder
  records on through a waiting call's ring (round 13) - a ring's mode four
  minutes at most, timed, as a call can ring three minutes or more (3GPP TS
  24.008 T301; rounds 14, 15, 22). The watch holds a wake lock while it runs: with the recorder gone
  nothing else keeps the CPU up on a call with the screen off by the power
  key (inferred, for the Honor session). The service is there
  for every call the recorder announced, call tracking on or off. And when
  it cannot come back - no Wi-Fi to revive over - the call's end is read
  from the audio mode: once the loss is said, at once for a phone call and
  after 1.5 s out for a messenger call (the revive rule, above; review
  rounds 19 to 21),
  and otherwise - a loss found after the call ended - two looks with no
  recorder (six with one, which says
  the end itself seconds after - two with one the watch brought back that
  has not said the call's start: it never saw the call) - what it left a
  part if the recorder was down at any of those looks, or one was started
  since the newest file began - gone, perhaps only after the end; a part
  errs safe (rounds 29-31): until 1.2's reviews only the recorder's end
  took the service down, and its notification stayed up after such a call,
  until the next call's end. The release check `stopped_early` makes six
  passes: brought back mid-call, brought back during an incoming call (the
  joined part saved incoming), lost unnoticed just before a hang-up and a
  redial - two calls, each told, the first's file a part - three times,
  each with one rule the one that decides (round 30: with tracking on, a
  redial a second after the mode went normal was told apart by the mode
  and by Telecom's list both, so the pass would pass with either planted
  out - read from the code, not run; and on the 17 AVD the first's file was
  saved whole, the revive's recorder having joined the redial unseen):
  redialled the instant
  the phone reads idle with exact call tracking on (Telecom's list), a
  second after the mode went normal with it off (the mode; the check reads
  `dumpsys telecom` to see Telecom bound no call service of JemRec's then,
  and did with tracking on), and after a recorder started between the calls
  (a recorder started since, which marks the part; in the other two a
  joined start and a recorder started since both held, so the joined rule
  alone is unit-tested only - joined means started since, but for a clock
  set back, round 32) - PASS on 12 and 17 with no try again (2026-11-19),
  and each rule planted out FAILs its own pass on 12 (round 30's tree):
  Telecom's list and the mode at "each call's after-call notice - two
  calls", the launcher's mark at "the call before's [file] to be marked a
  part" - the last run again on round 32's and 33's trees, the same
  (2026-11-19); and
  with Wi-Fi off not brought back - the call's end read from the audio mode
  within 2 s of its normal (round 25; timed from the mode since round 33:
  on a loaded 17 AVD the mode went normal 6.2 s after Telecom's end, the
  call ended 4 ms after it, and a 5 s wait from the hang-up failed) - in which
  pass, until round 10, the watch slept through its 30 s wait after a failed
  revive and kept the notification up to 40 s after the hang-up (both AVDs,
  2026-11-18). The by-hand measurement before the watch (4.2 s and 10.8 s
  saved, 8.8 s between) was the Android 17 emulator's, 2026-11-18.
- **Recording stopped early** (1.2) - a recording that ended more than 5 s
  before its call, known two ways. A phone call's last packet against the end
  Telecom gave the call: its capture failed or stalled and never came back
  (tried again every 10 s since round 10, so one that comes back is no early
  end), the encoder ended, or the recorder was ended mid-call. Normally the
  recorder runs a second or two past a call's end. And the recorder's own
  mark in the file's name (`_early`), where the recording ended or stopped
  for good before the call (`RecordingLoss`): what tells a messenger call, a
  phone call with call tracking off, a message, and a recording holding two
  calls (call waiting), which Telecom's one end does not judge - these were
  never told until 1.2's reviews. A recorder ended mid-call leaves no mark,
  so for those it goes unsaid. The mark runs a second or two over the loss (the recorder
  stops after the call); where Telecom has an end, that is what is said.
  Telecom's end is not used for a message, which a takeover in Ask first
  ends on purpose while the call goes on; the mark is, as a takeover stops
  the recording before its encoder can end early, so a marked message is one
  whose capture was lost under the caller. Nor where another recording of the
  call carries it on - a recorder
  brought back while the call was up starts one (`SavePlan.carriedOn`). Until
  1.2 such a recording was found out by listening.
  Said the moment its save finds it, kept in the save's journal until said -
  so a process killed before the call's own notice still leaves it (review
  round 9) - and then replaced in place by that notice, which says it: one
  notice for the call, on *Recording problems*, kept until dismissed, its
  sound made once (1.4). Until then the two came together: after a recorder
  lost with Wi-Fi off came back, *Recording stopped early* and *Last call
  recorded, but silent* at once (the Honor, 2026-11-19). A message cut short
  says so in the message's own notice, and the early one goes. Since 1.14 the
  call's notice that replaces the early one is posted silent - in a group
  whose summary alone may alert, with no summary, as AndroidX's `setSilent`
  does it, the platform's builder having no such switch - so the call makes
  its one sound, the early notice's, even where that was dismissed first,
  which Android posts as a new notification, sound and all (1.4's review
  round 1; "Update a notification", developer.android.com). The early notice
  is tagged with its recording: it goes with it - to the trash by the
  short-call rule among others - and a message's own notice takes down only
  its own call's (1.4's review round 3). And the save's journal keeps the
  early stop once said, so a process killed between the journal's "told" and
  "done" leaves its pick-up the stop to carry into the call's notice, not a
  second notice beside it (1.4's review round 2).
- **Recording saved elsewhere** (1.2) - once, at the first call saved away from
  the folder chosen in Settings because JemRec can no longer reach it: moved,
  deleted, its drive taken out, or its access taken back (Android may let a folder's grant go when
  the folder moves, and 17 does). Home says the same while it lasts, with *Choose again*, and
  Settings' *Saving to* with *Change* - each naming the same causes, as two of the three had lost the drive. Choosing a folder Android would not let JemRec keep is
  refused, and said, rather than taken and fallen back from at every call; a
  folder chosen before lets its grant go. Saved in the folder again - a drive
  put back - what was said goes, so its next loss is said again.
- **Battery use is Restricted** (1.2) - once, at a start of JemRec's process
  while the user's Battery setting for it is *Restricted* and JemRec is on
  and set up, and on home while it lasts, with *Open App info*
  (`BatteryHealth`). Lifted, it goes at the next reading of the window or the
  keep-alive's next run, which reads it. What it costs is under
  [Stopped in the background](#stopped-in-the-background).
- **Locking your phone stops the recorder** (1.7) - once, at a start of
  JemRec's process, as JemRec is switched on, or at a keep-alive run, while
  the Default USB configuration is a data mode, the lock is a PIN, pattern or
  password, and JemRec is on and set up; and on home while it lasts, the card
  and the notification with *Set to No data transfer* (`UsbDefault`). Set,
  set by hand, or the lock no longer secure, it goes at the tap or the next
  reading; *Not now* on home takes it away too. See [A screen lock and the
  USB default](#a-screen-lock-and-the-usb-default).
- **JemRec is still off** (1.21) - once, an hour after JemRec is switched off
  and left so, with *Turn on* (`OffReminder`). It goes once JemRec is on. See
  [Off, and debugging with it](#off-and-debugging-with-it).

**A tap, and a button.** A problem's tap opens JemRec where the problem is
shown - home's card or header, the Calls tab narrowed to the calls not
recorded, Settings with its row for the phone's background settings brought
into view for a phone stopping JemRec in the background - and its one button does the
fix: *Open App info*, *Set to No data transfer*, *Turn on*, *Choose again* (Android's folder picker at once),
*Self-test*, the phone maker's screen, *Allow this Wi-Fi* or *Pair again*.
Each tap and button names JemRec's own activity - a deep link, which then
opens Android's screen - never an implicit intent: one in a notification's
PendingIntent can be answered by another app's activity claiming the same
action. *Open App info* was the one that did not, until CodeQL's
java/android/implicit-pendingintents found it (PR #105, 2026-11-19).
Android's guide: "Don't include text actions that duplicate the behavior of
tapping on the notification body", and a tap "must display UI that relates
directly to that notification" (developer.android.com, Notifications). Until
1.2's reviews every button went where its tap did (`AfterCall.problem`, held
by `ProblemNotificationTest` and, for its callers, `ProblemButtonsTest`).

**Notifications off.** Home says what is off and what it costs: all of
JemRec's, *Record this call?* in Ask first - then no call is recorded, and the
header says *Cannot record* with *Tap to turn on notifications*, unless
[the button over calls](#the-button-over-calls) asks in its place - or
*Recording problems*. And in Ask first, its question turned down - below *Urgent*, the
only importance that "appears as a heads-up notification" (Android's
Notification channels), so it waits in the shade, missed mid-call - or, from
Android 14, its full-screen notifications turned off - given at install, an
app op the user can turn off, and Google Play takes it from apps that are not
calling or alarm apps (`canUseFullScreenIntent`, Android 14's behaviour
changes; AOSP's Full-screen intent limits) - so it stays a minute
(`sticky_heads_up_notification_time`), not until it is answered: measured on
the Android 17 emulator in a call (2026-11-18), allowed it was up all 100 s
watched, turned off it went between 57 and 60 s. Its full-screen window opens
while the phone sleeps or its lock screen is in front - not over a call's own
screen in the calls measured that day, locked and unlocked, where it came as
a heads-up - and, from SystemUI's FullScreenIntentDecisionProvider, over a
locked call's screen only where no heads-up can show (Do Not Disturb set not
to pop notifications; read, not measured) - and, measured since, where the
power key puts the screen off under its banner
([the button over calls](#the-button-over-calls)) - so its length is all it
costs. Its *Turn on* asks Android's question again, or opens
the setting - the question's channel, or full-screen notifications' own page.
The two that leave calls unrecorded cannot be put away with *Not now*; the
question turned down or brief still asks, in the shade, and can. One put away
stays away while it is off, and the next one down is shown - one hid every one
below it until round 9 of the reviews - and once it is no longer off it is
forgotten, so the next time it is, it is said. The battery card's *Not now*
takes its notification down too, whose tap would open home with the card put
away; and a change of the mode or tracking re-words that notification only
while it is up - re-posted after the user put it away, it came back with its
sound (`setOnlyAlertOnce` holds only for one "already showing"). Until
1.2 notifications refused after setup - in Android's settings, or taken back
from an app left unused - put JemRec back on setup's first screen, recordings
and Off out of reach, while the recorder went on recording. The channels for
after each call, recording problems, messages and *Record this call?* are
made at the app's start, so each can be found in Android's settings before
its first use - and the two this checks, checked; the call's own, pairing's
and playback's are made as they are first used.

None of it needs a permission the app did not already have.

## The last call's report

A call that comes out wrong on a phone nobody here has held can only be
understood from that phone. A Galaxy M34's Wi-Fi call came out with one side
([issue #37](https://github.com/jemcik/JemRec/issues/37)), and nothing on the
phone could say why: the recorder's log says which way each call was recorded,
but it is out of reach without a computer, and replaced at the recorder's next
start.

So the recorder keeps an account of the last call it recorded, and
*Settings → Diagnostics → Copy a report* puts it on the clipboard, after this
phone's make, model and Android build and the settings that decide how a call
is recorded (automatic recording, phone calls, messenger calls, exact call
tracking, the answering machine, phone calls in mono, on or off) and whether
*Whose calls to record* leaves any out - not whose, nor how many are in its list
(1.17.1: in
[#186](https://github.com/jemcik/JemRec/issues/186) finding that out took a
question and four days):

- which way the call was recorded - the call capture (in stereo or in mono),
  the mixer, or a messenger's - from when, and how loud each channel came out
  each way, with digital silence (every sample zero) said as such, and one
  signal in both channels too (1.13);
- the audio mode as it changed, and what the recorder did about it;
- in a call through the mixer, how much your side was raised, how loud your
  voice came in and for how long it was heard alone
  ([your side's level](#your-sides-level)), how much the other side was
  brought down, how loud theirs came in and how loud your microphone was
  while they spoke (1.18.1,
  [the other side's level](#the-other-sides-level)), how far their voice in
  your microphone was brought down and how long you were heard over them
  (1.18.2, [their voice in your microphone](#their-voice-in-your-microphone)),
  and the device the
  call was heard through each time it changed - the earpiece, the speaker, a
  headset - looked at five times a second, six notes at most (1.18);
- what was playing and capturing three seconds in, and three seconds after
  each change of way: which app or system uid, for what (voice call, media...),
  whether it lets the system capture it, by what kind of player, to or from
  which device; for a capture, the format Android opened for it against the
  one asked for, and the device the call is heard through (1.13).

Nothing about the call itself: no number, no name, no sound. The account is
kept in `/data/local/tmp/jemrec-lastcall.txt` until the next call replaces
it, so a recorder started again since still has it, and it leaves the phone
only if you copy it and paste it somewhere. Android 13 and later confirm a copy
themselves; on 12 the app says *Report copied*, as Android's guidance asks
("Copy and paste", developer.android.com) - which the answering machine's
*Copy a report* had not said until then.

## A notification's last words

Three of JemRec's notifications are a foreground service's own: the call's, the
pairing card, and playback's, which is Media3's to post. Android shows such a
notification from a queue, not in the call that hands it over, and until 1.8.1
what JemRec said last in the first two could be lost there.

**The queue** (`ServiceRecord.postNotification`, read in AOSP on Android 12,
13, 14, 15, 16 and 17, 2026-11-25: the same in all). `startForeground` keeps
the notification for the service and queues its showing on the activity
manager's handler. Having shown it, the handler writes it back over the one
kept - "save it for amending next time" - without the lock the rest is under.
A plain `notify()` goes past that queue.

**The call's.** A wake of the recorder's that changes what the notification
says posts twice, about a millisecond apart: as it comes, which Android is owed
after a `startForegroundService` before anything can stop the service, and once
what it says is done. Written back between the second's being kept and its
being queued, the first is shown again and the second never, and nothing puts
that right before the next post. Measured on the shrunk 1.8, Android 13
emulator, 2026-11-25: the check `stall_told` went wrong 3 times of 30, "Recording stopped"
staying over a call being recorded again; such wakes one after another,
1 of 780. Since 1.8.1 a post less than half a second after the one before
is followed by one more, alone, half a second after the last of them, saying
what is so by then (`CallMonitorService.again`); the recorder's end of the call
drops one still to come, or "Call in progress" would be up while the call is
saved. It puts right a loss of JemRec's own too: the posts come from the main
thread and the jobs', each reading the state and then posting, so an older
reading could be posted last (read in the code, not produced).

Left aside: one post a wake, with the state already changed - it needs the same
rule, as Record's two posts, two wakes in a row and the threads remain, and the
post Android is owed would move next to the stops; the second post held back
until it is alone - "Recording call" would come half a second into every call;
reading back what Android shows and posting only if it is wrong
(`getActiveNotifications`) - the same wait, more code, and the buttons to
compare; `notify()` for the one more - one that comes once the service has gone
would leave a notification nobody takes down, where Android drops a
`startForeground` of a service it no longer has. Three posts a wake stay under
Android's limit of five updates a second on average: 3.4 for wakes a second
apart on 12 to 14, 3.7 on 15 to 17, by its own estimator (`RateEstimator`; a
long row of them less than 0.8 s apart would pass it, and a call has a handful).

**The pairing card.** A code that is not six digits was answered with
"Pairing…" by `startForeground` and then, at once, out of the foreground and
the last words by `notify()`. Leaving the foreground queues the kept card once
more (`setServiceForegroundInnerLocked`, "if it's been deferred, force to
visibility" - any card Android has not marked as shown, and it marks only those
it held back), so "Pairing…" came out of the queue twice, after the words, and
stayed, with no field to type in: on the shrunk 1.8, 27 of 100 such codes on
the Android 17 emulator and 3 of 100 on the 13 beside it, and 71 of 150 on the
13 under load (2026-11-25). A pairing failing later left the foreground in the
same order, with the first "Pairing…" long shown (read, not produced). Since
1.8.1 the code is read before the card is posted, so a wrong one's words are
the only ones the card is given - by the foreground, and by `notify()` too, as
under Battery Restricted Android drops the foreground's post without a word; a
second code while one is tried leaves the card to the pairing under way; and
a failure is posted before the foreground is left, as Media3 does after its
play button kept the wrong state ([androidx/media
#192](https://github.com/androidx/media/issues/192), fixed in e1d12fc,
2023-02-10).

## What it does not ask for

No `RECORD_AUDIO`. This app never records — the shell-side process
does the capturing, including your greeting for the answering machine, and only
while you are recording it — and a call recorder that asks for the microphone
anyway is asking for something it does not use.

This is the whole list, in the order F-Droid's listing page shows it, because a
permission a call recorder does not explain is one its user has to guess at:

| Permission | Why |
| --- | --- |
| `INTERNET` | Not about the internet: Android requires it for any TCP socket, including one to `127.0.0.1`. |
| `ACCESS_NETWORK_STATE` | To tell whether there is Wi-Fi to rebuild the recorder over, instead of trying and failing - and for the background checks to ask Android for a network to run with (from Android 14 a job that asks for one needs it). |
| `WRITE_SECURE_SETTINGS` | Granted by the app to itself over its own ADB session. Nothing but a shell can grant it, so no user can be talked into it. It lets JemRec switch Wireless debugging on for each start of the recorder, USB debugging back on when the phone turns it off, and debugging off with JemRec when you ask it to. |
| `POST_NOTIFICATIONS` | The recording notice, the notice after a call, of a message taken or of a caller who hung up at the greeting, the ask-first prompt, the pairing code box, and alerts such as a call not recorded or JemRec left off. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | To stay alive while a call is being recorded and while the finished file is collected; while the recorder is restarted after a computer's cable comes out; and for the seconds it takes to warn that the phone stopped JemRec in the background. `SPECIAL_USE` is the honest type: the microphone type would need a microphone permission this app does not hold. |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | To play a recording on with the screen off, in `PlaybackService` ([playing in the background](#playing-in-the-background)). It plays; it never records. |
| `RECEIVE_BOOT_COMPLETED` | A reboot kills the recorder; this is what arms the job that rebuilds it. |
| `READ_MEDIA_AUDIO` | To list recordings made before a reinstall. Refusing it only hides those. |
| `READ_EXTERNAL_STORAGE` | Android 12 only, which has no `READ_MEDIA_AUDIO`: the same, to list recordings made before a reinstall. It covers photos and videos too; JemRec reads only its own folder. Refusing it only hides those. |
| `READ_CALL_LOG`, `READ_CONTACTS` | Optional. The only way to know who a call was with: to label a recording, to name a file after the caller or their number, to record or leave out a call by who it was with, to tell the answering machine a stranger from someone you know, to put the numbers of the people you chose in a settings file and find them from one, and, for the call log, to notice a call that went unrecorded. |
| `MANAGE_ONGOING_CALLS` | For exact call tracking. Not one an app can ask for: the daemon allows it, as the shell, while the switch is on. Android then tells JemRec when each call is answered and ends. Tracking acts on a call in one case only: it hangs up the answering machine's call if the recorder is lost mid-message. The machine's answering is the recorder's, as the shell. Android also shows it other apps' calls that go through its call service, as WhatsApp's and Meet's do; from Android 14 it counts them for the recorder, to know whether one holds the phone's audio, and keeps nothing of them. |
| `USE_FULL_SCREEN_INTENT` | Keeps Ask first's question on screen during a call until you answer it, on phones that show pop-ups as Android does; without it, a minute. Given at install; if you turn it off in Android's settings, the question still waits in the shade, and in Ask first home says what it costs. Not used while the button over calls asks. |
| `SYSTEM_ALERT_WINDOW` | For Ask first's *Record button over calls*, and nothing else is drawn with it. Not held until you switch the button on: the recorder then allows it, as the shell, or Android's own page does (*Display over other apps*); switched off, the recorder takes it back, and where none is running JemRec says it is still allowed. |
| `VIBRATE` | So Ask first's question can be felt in a phone call, where Android drops every notification's own vibration - only if its notification vibrates in Android's settings. Given at install. |
| `WAKE_LOCK` | So the keep-alive job can finish its few seconds of work, and so a phone with its screen off stays awake while it brings the recorder back after a USB cable, until it is back or left to the keep-alive, 75 minutes at most. WorkManager declares it too. And for the lock a phone app holds in a call, which darkens the screen at the ear ([playing at your ear](#playing-at-your-ear)); the proximity sensor it goes by needs no permission. |

The recorder, as the shell, also writes to the phone's call log: once a
call, for a call the answering machine took, unless you took it over or
hung up, it marks that call missed ([a call you did not take](#a-call-you-did-not-take-is-a-missed-call)).
The shell holds `WRITE_CALL_LOG`; JemRec does not ask for it.

No request to any server either. *Newest version*, in Settings' About,
hands GitHub's address for the newest release to the browser, which makes
the request; JemRec has no updater, which would need both the internet and
the right to install apps. The version shown beside it is the one a copied
report gives (`appVersion`).

Two more (`READ_PHONE_STATE` and `WRITE_EXTERNAL_STORAGE`) are actively
**removed** from the manifest, because the ADB library's own manifest would
otherwise pull them in; the third it pulls in, `READ_EXTERNAL_STORAGE`, is
declared instead, capped at Android 12, for the row above. One more that cannot be removed and means nothing:
`com.jemcik.jemrec.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which AndroidX
defines for this app alone when it registers a receiver as not-exported.

## Reading the debugging switches

Setup reads three settings like any app: `development_settings_enabled`
(Developer options), `adb_enabled` (USB debugging) and `adb_wifi_enabled`
(Wireless debugging). On is what Android calls on: AOSP's Settings counts
Developer options on for any value but 0 (`DevelopmentSettingsEnabler`,
`!= 0`), and AdbService the two debugging switches for any value above 0
(`> 0`). Both write only 0 and 1 (the android14 and android17 sources, read
2026-12-16).

Some phones do not tell apps. Android 17 marked the first two
`@Readable(redactedValue = "0")`. Pixels from the September 2026 update read
both as 0 whatever the switches say, while the Honor still reads the truth.
Android 17 QPR2 (37.2) marked the third the same way: [Wireless debugging
hidden](#wireless-debugging-hidden). Maybe not only 17:

- CallVault's code says Android 16 custom ROMs backport it. It names none,
  and LineageOS 23.2's own framework does not.
- On LineageOS (Android 16 QPR2) a Shizuku fork read USB debugging off while
  adb read it on; the reporter suspects the ROM (thedjchi/Shizuku #204).
- Xposed modules hide all three, and adbd's state, from the apps they are
  given (IAmNotADeveloper, ImNotADeveloper).
- A OnePlus 9R on Android 14 stayed on setup's Developer options card while
  its user says they were on (#208). Why is not known: really off, hidden
  from apps, or a value other than 0 and 1, which JemRec read as off before
  1.18.3.

So a 0 from either of the two is *cannot tell* (UNKNOWN) where the phone may
hide them:

- from Android 17;
- during setup, once the user has said on the Developer options card that
  they are on while they read 0. *They are on already* is there on every
  Android version since 1.18.3;
- after setup, where Developer options read 0 at its end.

Setup's end follows its connect over ADB, before it writes any debugging
switch, and adbd runs only with USB or Wireless debugging on. AOSP's Settings switches both off when Developer
options go off (`DevelopmentSettingsDashboardFragment.disableDeveloperOptions`).
So a 0 there is hidden, or a tool that wrote 0 and kept debugging on
(Shizuku-Next's *Disable Developer options*), taken the same. That reading
replaces the user's word:

- a phone that showed them on loses a word given wrongly, before the seven
  taps;
- a hiding phone whose user went to Wireless debugging first, and never saw
  the card, is marked all the same.

Either way the mark counts only while Developer options read 0, and it is
kept until Start fresh or the next setup's end. Only setup's end notes it:
after setup JemRec switches debugging on itself (the revive, the shield), so a
0 with debugging up no longer means hidden. An install set up before 1.18.3,
on a phone that hides them before Android 17, is marked only at its next
setup (Start fresh, or pairing again); until then a 0 reads off, as in
1.18.2. On a phone marked as hiding, whenever they read 0
(*Hide Developer options*, *Turn all debugging off*, the user's own off), the
readers take an UNKNOWN as on Android 17:

- the pairing card asks for USB debugging without saying it is off;
- the revive writes the shield every time;
- *Turn all debugging off* waits for the recorder to go, rather than reading
  whether its writes landed;
- an off the recorder was to finish after a call is asked of the recorder at
  the next look, and with none answering is taken as done (see [Off, and
  debugging with it](#off-and-debugging-with-it)).

Where adbd's port property does not answer (getprop's 2 s), Start without
Wi-Fi's port probe goes by adbd's own state, not by USB debugging alone
(1.18.4): it is skipped only where adbd reads stopped and USB debugging does
not read on. Until then an unknown read of USB debugging counted as adbd
off, and the probe was skipped with adbd up. A port a computer's `adb usb`
had closed then passed for open, and *Turn all debugging off* away from
Wi-Fi went ahead without its question.

Wireless debugging was left readable until Android 17 QPR2, and its being on
counts Developer options on by itself. Settings shows it only inside Developer
options. A tool can keep it on with them off, but a wrong ON costs only the
pairing card's *Not there?* line. Since 1.18.3 the pairing notification tries a
connect unless it reads off, whatever USB debugging reads, as opening JemRec
does.
Where USB debugging really is off, the try fails and the wait goes round. Or
it lands, and the end of setup turns USB debugging on itself.

### Wireless debugging hidden

Android 17 QPR2 marks `adb_wifi_enabled` too (`android17-qpr2-release`; not in
`android17-release`, and 37.1 has no public source: Nightzuku's table of images
has it marked from a QPR2 beta on). Up to 1.29.1 JemRec took the hidden 0 for
off: a revive switched on a Wireless debugging that was on already, noted it
as JemRec's, and the recorder switched the user's off once it was up (#244).
Made on the 37.2 emulator image (revision 8, 2026-12-29) with the recorder and JemRec's process
ended, and there by a plain restart of the phone too. The checks had not seen
it. The image they ran on until then hid nothing, and on the new one only a
process's first read is hidden: once Android's settings provider has counted a
change, made by the app or by anyone, that process reads the truth, and the
checks' had seen them switch it several times.

So from 37.2 (`SDK_INT_FULL`, `GlobalSettings.wirelessMayHide`) a 0 is *cannot
tell*. A 1 is always on. What each reader does with it:

- **A revive on Wi-Fi looks for adbd's server** (`AdbTransport.wirelessServer`:
  the loopback probe of [Finding Wireless debugging's
  port](#finding-wireless-debuggings-port)), after `adbd` has settled. A server
  there: the switch is on, and stays as it is and whose it was. None: switched
  on and noted as JemRec's, as from off. It need not wait for the server: on
  the image `adbd` listened in the millisecond the Wi-Fi came up (two returns
  of the Wi-Fi and one restart), and a revive has spent 2.4 s finding the
  recorder gone by then. A look that left a port `adbd` could have been late on
  is made once more, both within 10 s. It took 0.1 to 0.7 s with the server up
  and 1.5 s with none (the image, 2026-12-29); with none, twice that where
  another app's port has it look again. On the Honor (Android 17, 37.0, the
  switch hidden by the debug build, the same day): 0.06 s with the server up,
  2.5 s with none.
- **With loopback dropped for JemRec** (Doze, a restricted app) the switch is
  neither written nor noted. The recorder, which may be up, and `adbd` are both
  reached over it, so the connect that follows most likely fails too. *Allow
  this Wi-Fi* is the exception: the user asked for that off and on, so it is
  made and noted as with no server found, though the log has said just before
  it that the switch was left as it is.
- **A hidden read-back is no refusal.** Only a switch that reads off after a
  switch-on is one: Android 12 keeps it off. Android 17 leaves it on after
  Cancel. A refusal noted from a hidden 0 by 1.29.1 is forgotten at the
  next one.
- **The header** names the Wi-Fi as not allowed where a revive switched it on
  on this connection, `adbd` runs and nothing is found.
- **Setup** tries a connect on Wi-Fi once JemRec has a key, and the pairing
  notification tries at each turn, asking for both switches without saying
  either is off. Setup's steps and cards count it as on where the connect they
  go by was answered (`Setup.wirelessDebuggingOn`), or a lost pairing would lead
  to turning Developer options on and never to *Pair again*. A step and its card
  go by one connect, the look's own, or the app's last where it made none
  (`Setup.Look`). Until 1.29.3 the card read the app's last one after the look,
  and another connect, or a revive starting, could change it in between.
- **When JemRec is off** asks the recorder, which reads it as the shell: found
  on, or on and refusing to go off, it is recorded for On; found off, On leaves
  it off.

What is left, all of it on 37.2 and later only:

- A switch that is on can have no server: while `adbd` is stopped - after a
  cable, say - on a Wi-Fi Android has not allowed, or one allowed without
  *Always allow* and joined again, on a Wi-Fi without internet, and, by AOSP's
  `AdbWifiNetworkMonitor` (android17-qpr2-release), on the same Wi-Fi again
  after a moment Android could not read which it was. A revive then takes it
  for off and notes it as JemRec's, so a user's goes off after the next start,
  once.
- *When JemRec is off* chosen with no recorder to say - none up, no answer, or
  USB debugging off: a user's switch goes off, and On does not put it back. It
  may go the same way where JemRec's process ends while it asks (about 11.5 s
  at most).
- With `adbd`'s state not readable either, a revive does not switch it off and
  on by itself.

Not taken: asking the settings provider without the key it hides by, which
gives the truth today. It goes around what Android means to hide.

Not taken: CallVault counts USB debugging on, or adbd running, as proof that
Developer options are on. Neither is a proof:

- JemRec's own *Hide Developer options* keeps USB debugging on with them off
  (measured on the Honor, 2026-10-26: [Off, and debugging with
  it](#off-and-debugging-with-it)).
- Shizuku-Next's *Disable Developer options* does the same.

The Developer options card has *Copy a report* since 1.18.3, tapped before
*They are on already*, which moves setup on. The report gives the three
settings as JemRec is given them, adbd's state and the mark (the user's word
in this setup, or an earlier setup's end, which pairing again keeps), which
help tell the causes apart:

- turned off in Settings reads 0 for all three (Developer options unset if
  never turned on), with adbd stopped;
- a phone that hides them may read 0 while adbd runs (a module can report
  adbd stopped too);
- a value Settings never writes shows as itself.

## When the phone refuses the grant

Setup ends by granting JemRec `WRITE_SECURE_SETTINGS` over its own ADB session.
OPPO, OnePlus and realme phones refuse it out of the box: their system takes a
list of permissions away from the shell while `persist.sys.permission.enable`
is `true`, which is how they ship, and `pm grant` answers *Neither user 2000 nor
current process has android.permission.GRANT_RUNTIME_PERMISSIONS*. Two reports:
a Nord CE5 on OxygenOS 16 (issue #64, which quoted that line) and a OnePlus 10R
on Android 15 (#61), which 0.25.1 told to look for a Xiaomi switch.

The way past it is the user's: the last switch in Developer options' Apps
section, **Disable system optimization** on ColorOS and OxygenOS 15 and 16,
**Disable permission monitoring** before; some label it just *Permission
monitoring*, on by default, to be turned off (Shizuku's setup guide; Octoclip's
notes, ColorOS in Chinese). Some builds show it only in English.
Nothing else gets past it: while it is off, the shell's own `settings put` and
`appops set` are refused too. None of that was measured here, with no such
phone. CallVault measured it on a OnePlus 9 (OxygenOS 14) and a OnePlus 12
(OxygenOS 16) on 2026-09-16: the property reads `false` once the switch is on,
and a grant made then outlives the switch going off again, and a restart.

So, since 0.25.2:

- On an OPPO, OnePlus or realme phone the pairing card names the switch, while
  the user is in Developer options anyway - unless the app can read the
  property and it says the switch is on.
- A refused grant is told from one that never ran by what `pm grant` printed,
  and the card names the switch: that one where the property reads `true` or
  the phone is OPPO-family, *USB debugging (Security settings)* on a Xiaomi,
  both anywhere else. **Open settings** sits beside **Try again**.
- The grant is read back from the package's own record (`dumpsys package`),
  not taken from `pm grant` saying nothing: a Xiaomi on HyperOS 3 was reported
  to CallVault granting nothing, silently. The app cannot ask for itself, as a
  grant reaches it only once it restarts. Where dumpsys does not list the
  package, the grant's exit status counts, as before.
- The recorder writes settings as the shell too, and those writes are read
  back and logged as refused where they were: USB debugging kept on (the
  app's own write, holding the permission, puts it back - UsbDebuggingWatch),
  and both switches off for *Turn all debugging off*, which the app then
  finishes itself once the recorder has gone (inferred: an emulator does not
  refuse the write). The one nothing can finish is
  the recorder's off when JemRec is uninstalled: the app is gone. So the
  cards and docs say to leave it that way.
- The recorder logs what Android said when it could not allow exact call
  tracking, and on these phones the self-test names the switch.

Measured here: the read-back on the Android 12 and 17 emulators (2026-10-29),
granted and revoked, and the `refused-grant` emulator check, where the debug
build answers with #64's refusal and Try again then grants for real.

## What stays switched on

**USB debugging stays on while JemRec is on; Wireless debugging only while it
starts its recorder** - and while JemRec is off too, unless you choose
otherwise (see [Off, and debugging with it](#off-and-debugging-with-it)). USB
debugging is what keeps `adbd` alive when Wi-Fi drops or Wireless debugging
goes off; with both off, `adbd` stops and the recorder with it. (Measured on
the Honor, 2026-10-26: Wireless debugging switched off with USB debugging on
and no cable, the recorder kept its process for ten minutes through Wi-Fi off
and on, a lock and a call; with a computer's cable in, the same process IDs
two and a half minutes later.) So the daemon puts USB debugging back on within ten seconds if
it goes off while `adbd` lives, the app does when the switch-off took `adbd`
with it (see [Staying alive without Wi-Fi](#staying-alive-without-wi-fi)), and
the app switches Wireless debugging on for each start, the recorder off again
once it is up ([Wireless debugging, only to start](#wireless-debugging-only-to-start)).
One you switch on yourself stays on.

**One more of the phone's settings, only at your tap** (1.7): Developer
options' *Default USB configuration*, set to *No data transfer* by *Set to No
data transfer* on home's card or its notification ([A screen lock and the USB
default](#a-screen-lock-and-the-usb-default)). JemRec never sets it back - not
at Start fresh, nor when it is uninstalled; it is yours to change again in
Developer options.

What that means for the phone: while USB debugging is on, a computer you have
authorised before can open an ADB shell on it over a cable; while Wireless
debugging is on - a start's seconds, or while you have it on - a computer that
has been paired with it can do the same from the same Wi-Fi. An unpaired
computer cannot. Check *Wireless debugging → Paired devices* now and then and
remove anything you do not recognise. With *Start without Wi-Fi* on, its
debugging port is open too, on every network the phone joins; a computer that reaches it, or
an app on the phone, can ask to debug the phone, and only a yes on the phone
lets it (see [Starting without Wi-Fi](#starting-without-wi-fi)).

Android shows a notification while something is connected to debugging:
"Wireless debugging connected" for the seconds a start's session is open, and
its USB twin while a computer's cable is in - on the Honor, 2026-11-21, with
the cable in (off the cable not read), the first posted for each start and
taken down as its session closed, nothing for Wireless debugging merely being
on, as AOSP has it
(`showAdbConnectedNotification`). Setup says all of the above before you
switch anything on, then asks whether JemRec should hide that notification.
Only on a yes does it get notification access, and it then snoozes nothing
but Android's own debugging notifications, matched by their system ID, or by
the word "debugging" on a ROM that numbers them differently. Settings can
change the answer at any time. The same access serves one other, separate
choice: *Show who called* for messenger calls (see Messenger calls), which
notes the caller's name from the switched-on messengers' call notifications
and reads nothing else.

Setup grants that access over its own ADB session. From Settings, since 0.31,
the recorder grants it: it is the shell, as a session is, and allows only
the app's own listener, which it names itself, then reads Android's list
back for up to two seconds - Android writes the list a quarter of a second
after the grant (read in AOSP) - and the app's own read of the access has
the last word. Settings opened a session for it before, which needs
Wireless debugging on - and LineageOS switches that off by itself a second
after a revive's session has started the recorder, so on the OnePlus, on
Wi-Fi, Show who called said "it needs Wi-Fi" and could not be turned on
(2026-11-12; Hide the debugging notification goes the same way, read from
the code). Where no recorder answers - none up, one from before 0.31, one
slow to answer - a session was still the way until 1.5; since then JemRec
starts the recorder, as *Tap to start again* does, and asks the one then up:
the start replaces an older one and finds a slow one up. Where none can be
started - no Wi-Fi and no port, JemRec off with all debugging - it is no
answer, as no session could be had either.

Either grant runs to its end once begun, and only then saves its switch on.
Since 1.0 Settings follows both switches as saved, as it follows the record
switch: JemRec closed from Recents during a grant and opened again showed the
switch off until the screen was next read, though the grant then saved it on.

To switch debugging off for good, uninstall JemRec first. If the recorder is
running, it notices the uninstall within a few minutes, turns both switches off
and exits - on an OPPO, OnePlus or realme phone only while its *Disable system
optimization* switch is set as setup asked ([when the phone refuses the grant](#when-the-phone-refuses-the-grant));
either way, once JemRec is gone nothing turns them back on. Its off-Wi-Fi
shield stands down first, as for debugging off: until 0.31 its ten-second
check could put USB debugging back on in the moment before the recorder
exited (read from the code).


## Keeping the pairing

Android forgets a debugging pairing a week after it is made. Each paired key
has a time, set when it pairs and by each connection signed in adb's older way,
over USB or to `adbd`'s TCP port (adbd tells Android of those, and Android notes the
time) - never by a connection over Wireless debugging - and a key older than
`adb_allowed_connection_time` (7 days where nobody set it) is deleted the next
time Android writes its list of keys: when a computer's cable goes in or out,
at its daily check, or as debugging starts - the phone's start, or a switch-on
with the other debugging switch off, which a revive's Wireless debugging off
and on can be (`AdbDebuggingManager`, read in AOSP, android11-release and main,
2026-11-15; `adbd_notify_framework_connected_key` in adbd's `adb.cpp`). With
USB debugging on, as JemRec keeps it, switching Wireless debugging on or off -
each start's, since 1.5 - writes nothing: the thread that keeps the list
counts its users, and writes the list only as the first starts
(`startAdbDebuggingThread`, read 2026-11-21). USB debugging switched back on
with Wireless debugging off - after the Honor's Developer options, say - is
debugging starting, which does; the daily check would within the day anyway.
JemRec connects over Wireless debugging - to `adbd`'s classic port only where
one is set, Start without Wi-Fi's or one a computer or another app opened, whose
connects would renew it (read, not measured) - so its
pairing ends a week after setup, however often it connects. The recorder runs
on - once up it needs no ADB - but the next time it has to be started, after a
restart or a cable out on the Honor, the phone turns JemRec away, and home goes
to the pairing step.

Measured on the Honor, 2026-11-15: at 19:44:46 the cable to a computer came
out, `adbd` stopped as it does there ([Unplugged from a
computer](#unplugged-from-a-computer)), Wireless debugging was switched off and
on, and each of five connections in the next two minutes was refused; `dumpsys
adb` then listed the computer's key and not JemRec's. The same unplug at 01:13
that day had brought the recorder back in 16.6 s. On the Android 17 emulator
the same day, with the time set to two minutes: JemRec paired at 20:47:49,
connected anew at 20:51:01, and its key was gone at 20:51:05, three seconds
after the change - the connection already open kept working. Set to 0, the key
stayed past the same two minutes, through a new connection and the same check.
(The emulator lets any key in, so the refusal itself shows only on a phone.)

0 is what Developer options' *Disable adb authorization timeout* writes, on
phones that show it - the Honor's Settings has no such switch, only *Revoke USB
debugging authorizations* (its resources, read 2026-11-15) - and it keeps every
pairing - a computer allowed over a cable too - so
setup asks first: *Keep JemRec paired*, right after the debugging question,
and once of installs set up before 1.1. Settings → Keep JemRec paired changes
the answer. The switch shows Android's setting as it is: turned back on by hand,
it shows off, and nothing turns it off again.

The recorder writes it, as the shell, and first keeps what it was in a file of
its own in `/data/local/tmp`. Turned off in Settings, at Start fresh, and when
JemRec is uninstalled (the recorder notices within five minutes, as for the
debugging switches above), it puts that back - while the setting still reads
off: a value changed since is left as it is. Only a running recorder can: at
Start fresh with none up, the put back waits for the one the next setup
starts, and JemRec uninstalled while it is off with all debugging off leaves
the timeout off. A timeout off before JemRec asked
is the user's: nothing is kept, nothing put back. A choice made with no
recorder up - setup asks before pairing - waits, and goes to the next recorder
the app finds up, with the settings it sends each.

## Off, and debugging with it

**Some banking apps will not open while Developer options or debugging is on**
(issue #37). Settings → *When JemRec is off* chooses what goes off with JemRec,
by the record button or the Quick Settings tile (`DebugSwitchesOff`):

| Choice | Switches off | Back on |
| --- | --- | --- |
| Keep debugging on (the default) | nothing else | instantly, anywhere |
| Hide Developer options | Developer options | instantly, anywhere |
| Turn all debugging off | Developer options, USB debugging | needs Wi-Fi - or a debugging port open (*Start without Wi-Fi*'s, or a computer's) - about 15 s; no answering machine until then |

Wireless debugging is in neither since 1.5: it is off already while JemRec
runs ([Wireless debugging, only to start](#wireless-debugging-only-to-start)),
and the screen says so under the choices. One you switched on yourself goes
off with the last two, and On puts it back.

The three are what each switch costs, measured on the Honor (Android 17),
2026-10-26:

- **Developer options' own switch** (`development_settings_enabled`) is only
  the menu. Written off, `adbd` and the recorder went on as before, and the menu
  was gone from Settings - which, on this phone, also means nobody opens it and
  has its Settings switch USB debugging off (see [Staying alive without
  Wi-Fi](#staying-alive-without-wi-fi)).
- **Wireless debugging** is needed only to start the recorder. Written off with
  USB debugging on and no cable, the recorder kept its process from 20:51 to
  21:01 through Wi-Fi off and on, almost six minutes locked and a real call,
  recorded both sides (-32 and -30 dB). Nothing switched it back on, not
  Android when Wi-Fi returned and not JemRec. With the cable in, two heartbeats
  2.5 minutes apart said the same.
- **USB debugging** is what keeps `adbd` up, and the recorder lives in `adbd`'s
  cgroup. Off, both go - on the Honor even with Wireless debugging on - and
  starting the recorder again needs Wireless debugging, so Wi-Fi.

So the first two keep the recorder and are instant both ways; the third takes
the recorder with it, which is the one an off in the field used to cost before
the switch was made soft. On then took 6 seconds to have it recording again,
twice, on the Honor (2026-10-26), with Wireless debugging put back by On.
Since 1.5 the start switches it on itself, 4 seconds more: 10 seconds from On
to recording on the Honor (2026-11-22). The app's "about 15 s" is the slow end, a
revive that has to switch Wireless debugging off and on having taken 12 to 16
seconds. That is why the third says what it costs on its own line, and why,
away from Wi-Fi, turning off with it asks first - the only off that does
(`TurnOffAwayFromWifiDialog`, the same dialog in the app and, through a
see-through activity, from the tile). With a debugging port open - *Start
without Wi-Fi*'s, or one a computer or another app opened - it asks nothing, and its line says *anywhere*: On comes back over the port
(see [Starting without Wi-Fi](#starting-without-wi-fi)).

**What goes off, and what comes back.** The app writes Developer options off
itself (it holds `WRITE_SECURE_SETTINGS`). For the third choice the recorder
writes Wireless and then USB debugging off, after a new command
(`COMMAND_DEBUGGING_OFF`): the recorder is never frozen, so it is the one that
waits out a call or a fetch in progress, gives the microphone back if a message
left it muted, and stops its own shield from putting USB debugging back. The
second write stops `adbd`, and the recorder goes with it. JemRec writes down
what it switched off - only what was on, so Wireless debugging already off away
from Wi-Fi is not switched on for nothing later, and not one JemRec switched
on itself, still on in a start's seconds or after an off that could not be
made: the next start switches that on, and off again - and On puts back
exactly that, USB debugging before Wireless debugging, then starts the
recorder. A new
choice made while JemRec is off applies from the next off.

Where the app cannot tell whether Developer options were on (a 0 on Android 17,
or on a phone marked as hiding them), the recorder is asked, which reads them as
the shell (`COMMAND_DEVELOPER_OPTIONS`, 1.29.4). Until then they counted as on,
and On switched on Developer options the user had left off, on every Android 17
phone, one that hides nothing too (discussion #74, a Galaxy M34). They are
written down as on before the recorder is asked and struck out after its answer,
so an app killed in between loses no switch. At worst Developer options that were
on stay on until the next Off, and with *Hide Developer options* a Wireless
debugging of the user's with them; ones that were off come on with the next On.
With no answer in five seconds, from an older recorder or none, they still
count as on: Developer options back for nothing cost less than gone for good.
Not so where they were off when last known: an Off over an Off whose record is
there without them, as that one found them off and may have sent the recorder
away; or an On that could not start the recorder, away from Wi-Fi, and an Off
after it, by what the recorder said at the Off before. That word is kept apart
from the record, which the On clears, and a new pairing drops it, as a pairing
needs them on (1.30; 1.29.4 took them for on there, and the next On switched
them on). Then they
are switched off all the same, as the user may have switched them on since and
the bank would not open, and On leaves them off. An On tapped while the
recorder is asked stops the off before it takes the recorder; one tapped while
it is asked to go, which gives no answer in two seconds, stops the app from
writing debugging off itself (1.30).
An off made by 1.29.3 or
older keeps what it wrote down, so they can come on once more after the update.

**Nothing brings debugging back behind the user's back.** Every way the
recorder is revived - the keep-alive job, the Wi-Fi and cable watches, boot,
opening the app, and the USB-debugging watch - goes through one function, and
it stands down while the third choice is in force. It asks under the
recorder's lock, and Off writes the switches under the same lock: a revive
under way when Off comes finishes before Off writes, and one queued behind it
stands down. Off and On ask the switch again once they have the lock, and a
keep-alive or watch about to stand down asks again too: an Off taken back
while it waited writes nothing. Until 0.28 a revive asked before the lock and not again, and one
queued as Off came had USB debugging back on - reproduced in the unit tests,
two revives queued and an Off between them. While JemRec is off with
Developer options hidden, a revive (after a reboot, or a cable from a computer)
turns Wireless debugging on to start the recorder and off again once it is up -
since 1.5 by the recorder, as after any start, and no longer written down:
until then On switched it on again for nothing. One found on that JemRec did
not switch on goes off and is written down, as before.
A recorder that dies while it waits out a call - a computer's cable pulled -
leaves its off unfinished; the next revive or keep-alive run that finds no
recorder finishes it, once; one still up whose Off was cut short before it
answered - the app killed while it asked - is asked again by the next look,
and goes. USB debugging the user switches on themselves while JemRec is off
stays on.

Where USB debugging cannot be read (Android 17, or a phone marked as hiding:
[Reading the debugging switches](#reading-the-debugging-switches)), the look
cannot tell an off that landed from one left undone. It asks the recorder if
one answers, as above; one that goes now is waited for, and the app writes
the off too; one not seen to go within the wait keeps the note for the next
look. With none answering, the off is taken as done (1.18.4). Until then the
note was kept, and on a phone that tells the truth but is read as unknown -
the Honor, the 17 emulator - the user's own USB debugging, switched on
later, read on, was taken for the off left undone and switched off again, 3
s after it (reproduced on the 17 emulator, 2026-12-16). What that costs:
where the phone hides the switch, an off left undone by a recorder that died
waiting out a call stays undone. And on every phone where the user's on
reads on (the Honor, the 17 emulator, and phones before 17 that do not
hide), a USB debugging switched on before the first look after the off has
seen it land - that look held back by Doze, or on the Honor while the phone
is in use - is still switched off again. Only the recorder, saying when its
off lands, could tell those apart.

Switched off, JemRec takes down the recorder-down alert at once,
and again whenever it stands down: a recorder down is no problem then. Start fresh puts Developer options back,
since setup sends the user there - and, since 1.21, JemRec on: until then one
started fresh while off came out of the next setup off, recording nothing. The
Calls tab's history notes the setup undone until it is done again
(`CoverageHistory.State.SETUP`), so a call meanwhile reads *No recording*, not
*Not recorded* in red. Not as an Off, by which the saver drops a recording: a
recorder Start fresh could not stop goes on recording, and setup's end starts
one before setup is noted done.

**Left off, it says so once, an hour later** (1.21, discussion #137,
`OffReminder`): *JemRec is still off*, on *Recording problems*, with *Turn
on*. Off is the user's choice, so everything else goes quiet with it - the
alert above, and the missed recordings, which are never counted for a time
JemRec was off - and whoever switched it off for a bank's app and forgot was
told by nothing but the header, the tile and the Calls tab. An hour is a guess
at how long that takes, not a measurement. It is said once per off: an On ends
the hour or takes the notification down, an Off saved over an Off does not
begin it again, and *Remind me*, on the same screen, switches it off. An On and
an Off as the hour ends leave its job running, and WorkManager does not stop one
that has begun: it looks whether the hour is still its own, and says nothing of
the off a moment old (1.30). *Remind me* is
read as the hour ends, so switched on again before then, the reminder still
comes. Someone already off when 1.21 is installed hears nothing until their
next off: some leave it off on purpose.

- *A WorkManager job with a delay, not an alarm.* WorkManager puts its jobs
  back after a restart of the phone, where an alarm has to be set again: on
  the Android 12 and 16 emulators, 2026-12-20, it came 0 to 30 s after its
  time across a restart. It asks for no network, unlike the keep-alive's run.
  It can come later than the hour: a sleeping phone puts jobs and plain
  alarms off alike, to its next maintenance window or until its screen is on,
  it is moved or it is plugged in (Doze: developer.android.com, "Optimize for
  Doze and App Standby", read 2026-12-20); an app unused for days may have
  its jobs run once a day ([Stopped in the
  background](#stopped-in-the-background)); and with battery use *Restricted*
  it waits until JemRec is opened. On the Honor Magic 8 Pro (MagicOS 11,
  Android 17), locked and lying still off the cable, it came 1 h 2 min 35 s
  after the off, in a maintenance window and 86 s before the screen was
  turned on (2026-12-21).
- *The button opens JemRec and turns it on there*, rather than in the
  background as the tile does. After *Turn all debugging off* a start takes 10
  to 16 s, with no service of JemRec's up to keep its process for it; and the
  header then says how it went. The link carries the secret every other does
  (`DeepLink`), so another app cannot turn JemRec on with it, and does nothing
  where JemRec is on already or setup is to be done again. Nor does it, or
  any link, when JemRec is opened from Recents: from Android 14 Back ends a
  window the launcher did not open, and Recents starts its task again with
  the same link. Until that was refused, a JemRec turned on so, left with Back
  and turned off again for the bank, came on by itself (the 16 emulator,
  2026-12-20); on the Honor, handed the same link by MagicOS's Recents, it
  now stays off (2026-12-21). On a locked phone Android asks for the unlock
  first (AOSP, `StatusBarRemoteInputCallback.handleRemoteViewClick`,
  android16-release).
- *JemRec never turns itself on.* AdGuard 4.15 ends a pause so; here it could
  bring debugging back with the bank still open.
- *In a call it is posted silent*, and stays so: Android mutes notifications
  in a phone call, and in an app's call outside Telecom would play it as a
  tone in the ear. The recorder-down alert comes again with its sound once the
  call is over; this one does not, as no call is at risk that was not before.

The emulator check `off_reminder` cuts the hour to seconds: the reminder comes
and its *Turn on*, tapped in the shade, has a call recorded; nothing comes
after an On or with *Remind me* off; and it outlives JemRec's process, Doze, a
force stop and a restart of the phone.

Not measured: a banking app that refuses. Ours open with debugging on, so what
any one bank looks at is not known here; the order to try is the order above.
The emulator checks `hide_developer_options` and `debugging_off` run both
choices end to end on Android 12, 13, 16 and 17, and `start_without_wifi` the
third with Wi-Fi off, back on over the port.

## Errors and cancellation

**At the edges - the recorder, ADB, Android's settings - null or false
means "could not ask".** The recorder's questions answer null when the
recorder could not be reached (`DaemonClient`: the pending files, a test's
result, the listener's grant), and a write of a setting false when it did
not go through (`GlobalSettings.set`). A caller never takes "could not ask"
for "no": `VoipApps.supported` counts a failure to ask as yes, and asks
again, rather than switch messenger calls off on a phone that records them.

**A `Result` where the failure itself is wanted:** its words, for setup's
card or the log (`Setup.finish` and `reset`; ADB's `pair`, `connect`,
`autoConnect`, `exec` and `restartAdbd`; the recorder's start,
`ensureRunning`), or to tell a file that could not be read from one that has
no tags (`RecordingTags.read`, read again later).

**A cancellation is thrown on, never caught as a failure.** A coroutine
cancelled - its screen closed, its service stopped, a time limit run out -
is being stopped, and is not "could not". Where a failure is caught around a
suspend call it is let go (`rethrowingCancellation`, or a
`catch (e: CancellationException)` first), and work that must finish once
begun runs under `NonCancellable` (the notification-access grant, Start
fresh, the recorder's start in a revive, the watchdog on an ADB command).
Since 1.0 the places that broke the rule in a way a user could meet keep it:
the pairing notification's "timed out" was replaced - by "Something went
wrong: Job was cancelled", or, in setup's last step (`Setup.finish`), by
"Paired, but the recorder did not start" - when Android stopped its service
at the three-minute cap, and its own words now say how far the pairing had
got - still pairing, the connect, or setup's last step - where one "Paired!
... could not connect" was false in the first and the last; the self-test,
on the IO dispatcher already, caught its own 6 s limit and said "Timed out
waiting for 6000 ms" instead of its words for a slow recorder; and a socket
the recorder's client opened as its caller went was left open.

Left as they are, read from the code on 2026-11-14, as none changes what a
user sees:
- The filter row's scroll to its first lit chip (`Narrowing`) catches the
  cancellation of the effect it is the last line of.
- Four catch one and could not be cancelled today: `RecorderSwitch.turnLater`
  and `AnswerController`'s stop of a take run in process scopes never
  cancelled, and the recorder's start (`DaemonLauncher.ensureRunningLocked`)
  and Start fresh's stop of the recorder only under `NonCancellable`.
- ADB's `autoConnect` and `exec` catch one inside a `withContext`, which
  throws it again as it ends.

**An ADB command still running at its time limit is let go** (`watched`).
It blocks on a socket, which a cancel does not interrupt, so the limit
closes its stream or the connection, and the read ends. Since 1.14 the close
ends every wait the ADB client has: a stream's read and write, and its open,
which it did not always end before: upstream's
`AdbConnection.open` sent its OPEN and then waited on the new stream with no
condition, until JemRec patched it ([the ADB client, built
here](#the-adb-client-built-here)). Where the connection ended between the
two - adbd restarting for `tcpip:` - the library's own thread closed the
stream and woke its waiter before there was one, and the close later found
that thread gone. On the Android 16 AVD (2026-12-04) a port change's restart
of adbd waited so for good, holding the lock every ADB command takes: the
commands after it waited too, Android said JemRec was not responding, and
the recorder was not started again. A command still running a second after
the close is interrupted all the same, for a wait a later client might add
that the close would not end, and it fails saying it had no answer after the
close; an interrupt sent as it ended is taken off the thread - a pool
thread, whose next wait it would end (`WatchdogTest`). What neither bounds is
the close itself: closing a stream sends adbd a CLSE behind any write in
progress, and a socket write waits only on a full send buffer, which JemRec's
writes - one command line at a time, each after adbd's OKAY to the one
before - cannot fill on loopback.

## Where coroutines run

Besides the coroutines Compose runs for a screen's own drawing
(`LaunchedEffect`, `produceState`), WorkManager's workers
(`RecorderKeepAlive`, `UsbDebuggingWatch`, and the debug build's
`TurnOnLater` and `ReviveLater`), and the watchdog on an ADB command, a
coroutine of its own under `NonCancellable` (`watched`), every coroutine
the app starts runs in one of four kinds of scope, chosen by who is still
there to take its answer:

- **The screen's.** `viewModelScope`, handed to the view model's parts
  (`Actions`, `Playback`, `Sharing`, `WaveformFill`, `Reading`,
  `RecordingsList`, `RecorderAndSetup`, `AnswerController`), and the view
  model's own watch of which screen shows, ended with it. They end when the
  view model is cleared - JemRec closed from Recents, or left with Back from
  Android 14 on where the launcher did not open it - and with them
  anything only the screen would have shown.
- **A component's own.** `CallMonitorService`, `PairingService` and the
  Quick Settings tile (`RecorderTile`) each make a scope as they start and
  cancel it in `onDestroy`.
- **The process's, never cancelled.** For what has to finish whoever asked:
  `RecorderSwitch`'s, where the record switch's turn runs - a tile is
  unbound and a question's activity finishes as soon as they close;
  `CallTracker`'s, with its two ordered channels, as Telecom unbinds the
  tracker the moment the last call goes and the collection after it must
  still run; `Actions.OUTLIVING`, on the main thread, where an answer
  already given waits its turn and runs once the screen has gone (a
  dialog's yes, Hide the debugging notification's grant); and
  `AnswerController`'s, for what must reach the recorder after the
  answering machine's screen has gone, a take stopped.
- **A broadcast's.** `goAsync()` and a scope of its own on the IO
  dispatcher, finished in `finally`: the after-call notification's Delete
  and Undo (`AfterCallReceiver`), and the debug build's receiver.

Plain threads are left for three things: the check of the phone's own
records of JemRec stopped in the background, at the process's start
(`JemRecApp`) and at each open (`MainActivity`) - binder calls the first
frame should not wait for; the waveform's decoder's workers; and the debug
build's messenger-answering spike (`VoipAnswerSpike`).

What runs in a scope that is never cancelled is waited for by its tests,
which share the process: a screen test that left an outliving answer
running had it run on into the tests after it (2026-11-14).

## A decoder taken away

On Android 12 and 13, Android can take a codec away from the app in the middle
of its work and free the buffers the app is holding. JemRec decodes recordings
with Android's own decoder - for the waveforms, the silence check after a call
and Share's .m4a - and until 1.9.1 a thread writing into a decoder's buffer at
that moment wrote into memory that was gone: the process died of SIGSEGV.
1.9.1 held a codec's buffer for one copy only; 1.13.5 gives the codec memory
the app holds itself (MediaCodec's block model), which a release cannot take
away.

**What takes it away.** A watchdog in the app's own process (`CCodecWatchdog`)
looks at each codec 3.3 s after its last message, and on 12 and 13 releases
one whose queued work has waited 3 s (AOSP `CCodec.cpp`,
`initiateReleaseIfStuck`). MediaCodec then frees every buffer the app holds
(`returnBuffersToCodec`, 12 to 17); the `ByteBuffer` from `getInputBuffer` is
a bare pointer into one, and nothing tells the thread writing to it. Work
counts as done when the codec's word for it reaches the app, so the app's
process stopped 3 s or more mid-decode sets it off: stopped 4 s on the 12
emulator, it fired in 6 of 10 (2026-11-25). Android 14 took the test out
(Gerrit 2587766); 12 and 13 keep it, in a library no module update replaces
(`/system/lib64/libsfplugin_ccodec.so`, the tombstone's map: inferred from
where it lives). Its clock stops while the phone sleeps, so sleep is no
trigger; a stopped or frozen process is. Stock Android freezes a cached app
after 10 minutes on 12 and 13, and JemRec decodes with its screen up, in the
call's foreground service or in a job, none of them cached - only the player's
waveform or a Share's conversion can run on after the screen goes. So on a
phone it takes one of those and a vendor's freezer that acts sooner than
Android's, or a debugger. JemRec's issues hold no report of it.

**Where it was met.** Twice on the 12 emulator, in full runs of the release
checks (2026-11-25), and once on 13 (2026-11-21), found in its tombstones only
on 2026-11-26 - each in the list's waveforms, right after the watchdog's line.
On 12 an emulator snapshot stood in for the stop (a frame of 13.9 s in the
tombstone). The waveform's input read the file - by the code, up to six
packets to join and a seventh that did not fit - between taking the decoder's
buffer and handing it back, and the first byte written after the release
crashed the process. The runs passed: the checks counted crashes and "isn't
responding"s, not native crashes.

**1.9.1.** Whatever reads the file or works on the sound does it in the app's
own memory. A free buffer's index is taken and its size read, the next chunk
read and joined in the app's own array up to that size - as 1.9 joined - and
only then the buffer taken again, the chunk put in with one copy and the
buffer queued (`Feeder`, in `CodecBuffers.kt`): MediaCodec hands an index's
buffer out anew, the one before no longer to be used (`getInputBuffer`'s
documentation), and with an index alone in hand nothing of the codec's is
written - a codec released meanwhile throws when the buffer is asked for. Each
chunk of output is copied out at once, and the buffer given back before
anything reads it (`PcmCopy`). Share's conversion mixes both sides on its own
copy, and copies each encoded frame out before the muxer, which keeps a buffer
until its writer's thread has taken it (`MediaAdapter::pushBuffer`). A release
now gives an exception, handled as a file that could not be decoded: the
waveform comes at its row's next turn, the silence check says nothing for that call,
or Share says it could not prepare the recording. The samples, the levels, the
silence check's numbers and Share's AAC frames are the same as 1.9's, byte for
byte (40 recordings, and five shared both ways, on the 12 and 17 emulators,
2026-11-26).

**What 1.9.1 left, and 1.13.5.** A release landing inside one copy of a few
KB: from the watchdog's line to MediaCodec's error, which frees the buffers,
took 9 and 22 ms in the two crashes; a copy takes microseconds. Media3, which
plays the recordings, fills its codec's buffers from memory the same way and
narrows the rest with a lock (androidx/media c57f96c). It came: in 1.13.4's
last full run the 13 emulator's app died of it in `decoder_pause`'s seventh
stop, in that one `put` (2026-12-01). So since 1.13.5 every decoder and
Share's encoder run in MediaCodec's block model
(`CONFIGURE_FLAG_USE_BLOCK_MODEL`, `BlockCodec`): the input is written into
memory the app obtains and holds (`MediaCodec.LinearBlock`), each output read
from its frame's own block, both held by references of their own in native
code, so a release cannot unmap them under a copy. The order is AOSP's own
test's (CTS `MediaCodecBlockModelHelper`): inputs follow one another in one
block, a new one obtained once the next would not fit; each output's block
recycled before its frame is released. The block model wants async
callbacks: they wait in a queue on a thread of the codec's own, which the
loops take from. Android refuses to be handed an input of no bytes there,
which the buffers before took, so a recording's empty packets (above) are
passed over before the codec. Measured on the 17 emulator (2026-12-01): six
recordings decoded plain and joined and shared both ways, by main's build
and this one - the samples and Share's AAC frames the same, 24 of 24, CRC
for CRC; again after the first review's changes to Share's encoder (its
end's time, its arrays kept for reuse), 2026-12-02, five of them, 20 of 20,
both debug builds; `decoder_pause` passed on 12 and 13 on the shrunk build (the
watchdog fired 5 times on each, the app lived).

**Checked.** The release check `decoder_pause` stops the app for 4 s while the
list works out its rows' waveforms, and holds its decoders' reads, and each chunk
before it goes on, from then (the debug build's hold), until on 12 and 13 the
watchdog has fired five times, 40 stops at most (three stops on 14 to 17,
which have no such test): a thread of 1.9's parks there with a buffer out,
where the release lands, and the new code's holds none. Whether a stop fires
it is the codec's timing - 4 of 20 stops to 7 of 10 on the 12 emulator - so
the check counts firings, not stops. With 1.9's decoder planted, 6 firings of
13 killed the app, the check's at the first; with the new code none of its 10
did, on 12 and 13. Stopping the codec's own process as well, or alone, fired
the watchdog once in 16 stops (inferred: handing a codec its input is a call
into that process, which waits); killing it, with 1.9's thread parked in a
buffer, crashed nothing in 10 - by those 10, the codec's death leaves what the
app holds mapped, where the watchdog's release unmaps it. The checks count
native crashes too: the app's from DropBox's `data_app_native_crash`; the
recorder's, which is no app to Android, from its tombstones, by their command
line - DropBox's `SYSTEM_TOMBSTONE` has them on 12 but not on 17, where the
emulator's UWB HAL crashes every few seconds and that tag's entries are left
"contents lost" (2026-11-26). Planted, a SIGSEGV of the app or of the recorder
passed 1.9's checks on 12 and 17 and fails them now.

The recorder's own encoder still holds its buffers in the old way, and is left
so: it runs as the shell user, and Android's freezer acts on apps only; no
trigger is known for it on a phone.

## The ADB client, built here

The ADB client inside the app is libadb-android by Muntashir Al-Islam
(tag 3.1.1). Until 1.14 JemRec took it as JitPack's AAR; since then it is
built in `libadb/` from that tag's sources, with one fix of JemRec's to its
open, which upstream does not have: the fix's main part, the wait, still
waits there as a pull request (#36, read 2026-12-21); the rest is JemRec's.

**What it fixes.** `AdbConnection.open` sent its OPEN and then waited once on
the new stream, with no condition. adbd answers an OPEN at once, in the
handler that takes it (AOSP `adb.cpp`), so on loopback the answer can be handled
before the opener reaches its wait. That notify woke nobody, and on JemRec's
one stream, an `exec:sh` waiting for input, nothing else comes: the open
waited until the connection was closed. A new session's first command is
JemRec's proof that it reached the phone's shell, so the connect failed after
the proof's 10 s. Met on the Android 16 AVD (2026-12-04), where the
watchdog's line named the wait; on the JVM against a fake adbd, a probe's
2000 opens with nothing held back missed one answer, and its open with the
opener held 200 ms after its OPEN waited on. Upstream's PR #36 reports it on a Honor
on Android 17. Now the open waits until the stream is answered, opened or
closed, so an answer that came first is seen; and a stream is listed only
while the connection is up, under the lock the connection thread's cleanup
takes, so a connection that ends ends the open too, which then says the
connection ended rather than that adbd refused the stream. No time limit of its own:
JemRec's commands run under the watchdog (`watched`).

**Kept honest.** Every other file is the tag's, byte for byte: a test holds
them to the tag's hashes (`VerbatimTest`, `UPSTREAM.sha256`), each change is
marked in place and listed in `libadb/PATCHES.md`, and `OpenTest` hands the
patched open each answer before its wait. What upstream's pull requests
list besides - waits with no limit (#33, #31), a close racing the reader
(#35) - and its trust manager that accepts any certificate, its RSA padded by
hand, and pairing's cleanup after a failed start were checked against
JemRec's use and kept as upstream has them; `PATCHES.md` says why for each,
and why nothing was taken from what its master has gained since the tag.
The module's own lint reads its sources, where upstream's suppression of that
trust manager holds and any other is reported; CodeQL's results leave the
folder out, as they had none of it before - JemRec's patch there included,
which its tests hold instead. Dependabot never sees a library
copied in as source, so a weekly workflow fails when upstream has a new tag or a merge
(`tools/libadb_upstream.py`).

---

Everything else that would have gone in a document is in the code, beside the
thing it explains: why the timestamps are counted rather than read, why an idle
call state is not believed the first time, why the daemon polls a setting
instead of observing it. Each of those comments records the measurement it came
from, because the reason is the part that stops someone undoing it.
