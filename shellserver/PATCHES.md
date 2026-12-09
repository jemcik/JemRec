# Patches against scrcpy

Vendored from **scrcpy v4.1** (Apache-2.0), commit tagged `v4.1`, from
`server/src/main/java/`. Package names are deliberately unchanged, so that a
diff against upstream is a diff and not a translation.

**23 files, 2,347 lines kept. 67 files, 9,660 lines dropped.**

The brief estimated 32 files / ~3.9k lines. That estimate was right for a fork
that keeps `Options`; dropping it, and then the `ServiceManager` facade, takes
another 13 files out. Every change below existed to remove a dependency, to
stop logging an expected end as an error (`util/IO.java`, `AudioEncoder`'s
input thread), for the build's checks (#46), or to share the chunk stamping
with the daemon's mono call capture (1.13), not to change behaviour - but two:
since 1.13.2 the audio packets are stamped with the time their audio was
captured (`audio/AudioEncoder.java`, `audio/AudioRecordReader.java` below),
and since 1.13.5 an empty encoder buffer is not written as a packet
(`device/Streamer.java`).

## Files added

| File | Why |
|---|---|
| `com/jemcik/jemrec/shell/Main.java` | Ours. Replaces `Server.java`: the start - the looper, the environment, the threads in their order. |
| `com/jemcik/jemrec/shell/LoopbackServer.java` | Ours. The port on loopback, each connection on its own thread, who connects. |
| `com/jemcik/jemrec/shell/Handshake.java` | Ours. The proof every command is sent with. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/Commands.java` | Ours. What each command does, and its reply. |
| `com/jemcik/jemrec/shell/Wire.java` | Ours. The command bytes, the reply lines and the name frame. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/Calls.java` | Ours. The call and recording state, and what is done as a call starts and ends. |
| `com/jemcik/jemrec/shell/CallDecisions.java` | Ours. When a call is recorded, asked about or left out, and what becomes of its recording. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/CallWatch.java` | Ours. The phone's call state as this process hears it, and the start of the watches. |
| `com/jemcik/jemrec/shell/RecordingSession.java` | Ours. One call's recording, written to a file. |
| `com/jemcik/jemrec/shell/Closing.java` | Ours. What is made over a file just opened, the file closed again if the making fails. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/Wakes.java` | Ours. Waking the app's service with `am`, in order. |
| `com/jemcik/jemrec/shell/Reports.java` | Ours. The last call's report, kept for Copy a report. |
| `com/jemcik/jemrec/shell/Platform.java` | Ours. Every hidden API the core reaches by reflection, and the services rebound to the shell's context. |
| `com/jemcik/jemrec/shell/Hop.java` | Ours. A task handed to the main looper and waited for, and a call given a time limit. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/PolicyUse.java` | Ours. The messenger copy's audio policy and the captures reading through it. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/Answering.java` | Ours. The answering machine's place in the recorder: its settings, its player, the hop to the main looper. |
| `com/jemcik/jemrec/shell/AnswerEffects.java` | Ours. What the answering machine does to the phone. |
| `com/jemcik/jemrec/shell/AnswerTest.java` | Ours. The answering machine's test call. |
| `com/jemcik/jemrec/shell/Custodian.java` | Ours. The recorder letting itself out when the app is uninstalled. |
| `com/jemcik/jemrec/shell/Shield.java` | Ours. The off-Wi-Fi shield, USB debugging kept on, and the settings it writes. |
| `com/jemcik/jemrec/shell/CableWatch.java` | Ours. A USB cable going in or out, passed on to the app. |
| `com/jemcik/jemrec/shell/KillWatch.java` | Ours. The app killed in the background, told to it. |
| `com/jemcik/jemrec/shell/Tracking.java` | Ours. Exact call tracking's permission. |
| `com/jemcik/jemrec/shell/Listener.java` | Ours. Notification access for the app's listener, granted as the shell and read back. |
| `com/jemcik/jemrec/shell/DebuggingOff.java` | Ours. "Turn all debugging off": the wait, then both switches. |
| `com/jemcik/jemrec/shell/Shell.java` | Ours. Android's own tools run as children, and small helpers. |
| `com/jemcik/jemrec/shell/Paths.java` | Ours. The recorder's files in `/data/local/tmp`. |
| `com/jemcik/jemrec/shell/Voip.java` | Ours. Messenger calls: the audio policy that copies voice-call playback, spotting a call, and the microphone guard. |
| `com/jemcik/jemrec/shell/CallStates.java` | Ours. Telephony's call events made into calls - which way each went and when it ended. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/Checks.java` | Ours. The daemon's small decisions - the app-op output and the notification listeners read back, who may connect - in plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/PhoneCapture.java` | Ours. A phone call's capture: the modem's voice path, and the messenger capture instead while the call plays through the mixer. |
| `com/jemcik/jemrec/shell/LevelTap.java` | Ours. A call's capture passed on unchanged, with a look at each chunk: when the caller first made a sound, and whether the check tone came through. |
| `com/jemcik/jemrec/shell/CallReport.java` | Ours. What Copy a report says about the last call recorded. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/AudioScene.java` | Ours. What is playing and capturing on the phone, read into a call's report. |
| `com/jemcik/jemrec/shell/AnswerMachine.java` | Ours. The answering machine's decisions. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/AnswerSettings.java` | Ours. The answering machine's settings as the app sends them. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/Greeting.java` | Ours. The greeting, where it is kept, and recording a new one. |
| `com/jemcik/jemrec/shell/GreetingPlayer.java` | Ours. Plays the greeting into the call. |
| `com/jemcik/jemrec/shell/Forwarding.java` | Ours. The carrier's voicemail timer, read and lengthened for the answering machine. |
| `com/jemcik/jemrec/shell/Nullable.java` | Ours. The daemon's own `@Nullable`, for NullAway. |
| `com/jemcik/jemrec/shell/PairingTimeout.java` | Ours. Android's pairing timeout, turned off and put back for Keep JemRec paired. |
| `com/jemcik/jemrec/shell/Quality.java` | Ours. The recording's bit rate: the app's choice, from the environment and the app's word. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/RestartPolicy.java` | Ours. When a failing capture is made anew, how long first, and when it is given up on. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/Restarting.java` | Ours. A recording's capture, made anew when a read fails, as RestartPolicy says. |
| `com/jemcik/jemrec/shell/RestartLoop.java` | Ours. Restarting's read loop, over captures it knows through an interface. Plain Java, tested in `../tests`. |
| `com/jemcik/jemrec/shell/LogLimit.java` | Ours. A log line any process can cause in a loop, said at most once in a gap with its count, one per kind. Plain Java, tested in `../tests`. |
| `android/content/IContentProvider.java` | Copied verbatim from upstream's tree. A 5-line stub for a hidden interface, so `javac` can name the type. |
| `com/genymobile/scrcpy/BuildConfig.java` | Generated by `build.sh`, exactly as upstream's `build_without_gradle.sh` does. `util.IO` guards one assertion with `BuildConfig.DEBUG`. |

## Files modified

Nine files, and two new ones in `audio/`. Each modification is marked at
the site: `PATCHED`, and `TRIMMED FORK` atop `ServiceManager`. Two more carry
an annotation only, for the build's checks (the last entry).

### `audio/AudioRecordReader.java`, and `audio/ChunkStamps.java` (new)

The chunk stamping moved into `ChunkStamps` (1.13), so the daemon's mono call
capture stamps its chunks by the same tested function. Since 1.13.2 a chunk is
stamped with the time its first sample was captured: AudioRecord's
`getTimestamp` gives a frame's capture time and its place among the frames the
capture made, and the chunk begins as many frames before it as were made
beyond those read before it. Upstream stamps it with that time itself, the
newest frame's: after a stall, audio held in the capture's buffer came stamped
as late as it was read. With no frame held, the stamp is upstream's
(`ChunkStampsTest`). The reader counts the frames it has read.

### `audio/AudioEncoder.java`, and `audio/CaptureTimes.java` (new)

Constructor took an `Options`; now takes the three values it read out of it.

```java
- public AudioEncoder(AudioCapture capture, Streamer streamer, Options options)
+ public AudioEncoder(AudioCapture capture, Streamer streamer, int bitRate,
+                     List<CodecOption> codecOptions, String encoderName)
```

`Options` is 707 lines of command-line parsing that also references the video,
camera, display and orientation types. Keeping it to supply three fields would
have dragged roughly half of scrcpy back in, to parse a command line this fork
does not have.

Since 1.13.2, `fixTimestamp` stamps each packet with the time its first
sample was captured (`CaptureTimes`): the chunks queued are kept with their
capture times, and the sample count the C2 Opus and FLAC encoders stamp a
packet with leads back to its chunk. Upstream stamps it with the time it left
the encoder, which after a stall is when the held audio was read and encoded:
the app then saw a gap 0.08 to 0.18 s longer than the audio lost (the Android
13 AVD, 2026-11-29). Upstream's stamp stays for a capture that counts its
stamps rather than reading a clock (`AudioCapture.stampedWhenCaptured`, false
by default: the daemon's messenger capture).

Since 1.13.2 the input thread takes an interrupt as the end it is, as the
output thread does: only the encoder's own end interrupts it, and upstream
logged "Audio capture error" when one came while the thread waited for an
input buffer - at a recording's plain stop (the Android 17 AVD, 2026-11-30).
An error of the output thread's ends it the same way.

Three `LogUtils.buildAudioEncoderListMessage()` calls were dropped from error
messages. `LogUtils` is 299 lines reaching into `Device`, `DisplayInfo`,
`VideoCodec`, `DeviceApp` and `DisplayManager` to build a listing. Two of the
three sites are unreachable here anyway, since this fork always passes a null
`encoderName`.

### `audio/AudioCapture.java`, `audio/AudioDirectCapture.java`, `audio/AudioPlaybackCapture.java`

`stampedWhenCaptured()` (1.13.2): false by default, true for the two captures
that read an AudioRecord through `AudioRecordReader`.

### `wrappers/ServiceManager.java`

Reduced from nine service getters to one, `getActivityManager()`.

The audio path uses `ActivityManager` in exactly two places: the foreground
workaround in `AudioDirectCapture` (`startActivity`, `forceStopPackage`) and
`FakeContext.getContentProviderExternal`. Every other getter was reachable only
from video, control or display code that is not here. Keeping them would have
pulled in `WindowManager`, `DisplayManager`, `InputManager`, `PowerManager`,
`StatusBarManager`, `ClipboardManager`, `ContentProvider`, `SurfaceControl` and
`DisplayControl` - about 1,300 lines, none of it ever executed.

### `wrappers/ActivityManager.java`

`createSettingsProvider()` removed. It was the only reference to the
`ContentProvider` wrapper, and its only upstream caller was `util.Settings`.
This fork does not touch settings. `getContentProviderExternal()` is kept,
because `FakeContext` uses it.

`create()` throws a `LinkageError` where upstream throws an `AssertionError`,
for Error Prone's `RethrowReflectiveOperationExceptionAsLinkageError` (#46).
No catch in the daemon names either, so only the logged class name differs.

### `util/IO.java`

`toString` names its charset, UTF-8, through an `InputStreamReader` (0.21.1):
Error Prone fails the build on upstream's `new Scanner(inputStream)`, which
leaves it to the default (#46), and the `Scanner(InputStream, Charset)` it
suggests is Android 14 and later, where the daemon runs from 12. Android's
default charset is always UTF-8 (`Charset`, developer.android.com), so what
it reads is the same.

`isBrokenPipe` counts a reset as well as a broken pipe (1.14). A client that
closes with data still unread resets the connection, and Linux returns
ECONNRESET to the next write, EPIPE only to those after it
(`sk_stream_error`); upstream checks EPIPE alone (scrcpy c939183,
2026-11-19), so the self-test's live capture, closed that way as the test
passed, logged "Audio encoding error" with its stack trace (the Android 13
AVD, 2026-11-28). The recorder's handshake missed such a reset the same way
(the Android 13 AVD, 2026-12-04).

Upstream's `isBrokenPipe(Exception)` overload is gone (1.16.1): both callers
catch an `IOException`, so it was never called, and CodeQL named the pair a
confusing overload (`java/confusing-method-signature`, alerts 44 and 154,
dismissed until a release changed the recorder).

### `device/Streamer.java`

`writePacket` skips an encoder buffer of no bytes (1.13.5): an empty Opus
packet is not one (RFC 6716 3.4), and scrcpy's own reader refuses a length of
0 (`app/src/demuxer.c`). Its framing is otherwise upstream's.

### `FakeContext.java`, `util/Ln.java`: annotations only

`FakeContext.getDeviceId` has its `@Override`, which upstream left for an SDK
upgrade: this compiles against a newer `android.jar`, where the method exists.
`Ln.isEnabled` reads an enum's ordinal on purpose, and says so to Error Prone
(`@SuppressWarnings("EnumOrdinal")`). Both came with the build's checks
(#46); neither changes what runs. The same is true of `AudioEncoder`'s
`@SuppressWarnings("Finally")`, on upstream's cleanup as it was written.

## Things that were NOT changed, and are worth knowing

**`Streamer`'s framing is upstream's.** It wants a `FileDescriptor`, which
upstream gets from `DesktopConnection`'s `LocalSocket`. A recording passes its
file's (`RecordingSession`), and the self-test's live capture one made from
its TCP socket with `ParcelFileDescriptor.fromSocket()` (`Commands`): both
are written in scrcpy's framing, which the app reads.

**The whole `audio/` package is kept, including `AudioPlaybackCapture`,** which
this fork never instantiates. It is 138 lines, `AudioSource` refers to it, and
keeping the package whole makes future rebases against upstream simpler than
saving those lines would.

**`Server.prepareMainLooper()` had to be carried into `Main`.** This is the one
piece of `Server.java` that is not optional. `Workarounds`' *static initialiser*
constructs an `android.app.ActivityThread`, whose constructor builds a `Handler`
and therefore needs a prepared `Looper` on the calling thread. Dropping
`Server.java` drops that preparation, and the failure is opaque: the shell
prints only `Killed`, because the crash handler itself then fails trying to
reach the activity manager to report the crash. The real cause is only visible
in logcat:

```
java.lang.RuntimeException: Can't create handler inside thread Thread[main,5,main]
  that has not called Looper.prepare()
    at android.app.ActivityThread.<init>
    at com.genymobile.scrcpy.Workarounds.<clinit>
```

## Rebasing onto a newer scrcpy

1. Re-run the closure analysis rather than trusting this file's list.
2. Re-apply the patches above; each is marked in place, as they say.
3. Check `Streamer`'s wire format has not changed, or the app's parser breaks.
4. Check whether `Workarounds` still needs a prepared `Looper`.
