# Developing JemRec

Building it, testing it, and releasing it. For what the app does and how it is
put together, see the [README](../README.md) and [How JemRec works](ARCHITECTURE.md).

**Contents:** [Build](#build) · [Tests](#tests) · [Releases](#releases)

## Build

Needs **JDK 21** - that major, not "or newer" - and an Android SDK with:

    platforms;android-37.1     the app's compileSdk (37.1)
    platforms;android-36       what the shell daemon links against
    build-tools;36.0.0         d8, for dexing the daemon

Then:

    ./gradlew assembleDebug

The daemon is not a Gradle module. `shellserver/build.sh` compiles it against
android-36's `android.jar` - pinned because the jar's bytes depend on it; one
jar runs on Android 12 and later - and Gradle runs that script as part of every
build and packages the jar as an app asset.

The ADB client is one: `libadb/`, libadb-android 3.1.1 built from its tag's
sources since 1.14, with JemRec's fix of its open
([libadb/PATCHES.md](../libadb/PATCHES.md) lists it, and how to move to a new
tag). Its tests run with the rest; `VerbatimTest` fails if any file but the
patched ones differs from the tag's. Dependabot never sees it: a weekly
workflow, `libadb-upstream.yml`, fails when upstream has moved past the copy
(`tools/libadb_upstream.py`). It is the one Java that Gradle compiles
into the APK, so its compiler is pinned to JDK 21 (a toolchain), whichever
JDK runs Gradle: javac 25 wrote one of its classes differently (2026-12-05).
Gradle finds an installed 21 and downloads none.

The release build is shrunk with R8 and the debug build is not. Measured on
0.4, the unshrunk APK was 38 MB of which this app's own code was 0.2 MB; the
rest was libraries shipped whole, and a third of it was nothing but their
class, method and field names. Shrunk, it is under 7 MB. Names are kept -
[app/proguard-rules.pro](../app/proguard-rules.pro) says why, and lists what
R8 must not remove and the two references it must not warn about, which is
the whole file.

A third build, `shrunk`, is the debug build through R8 with the same rules,
and it is what the emulator checks install. The script builds it first
(`./gradlew :app:assembleShrunk`, which redoes only what changed), so a run
never checks an APK older than the sources; CI builds it on each push to main
and each pull request.
Until 0.25.3 they installed debug, so nothing ever ran what R8 makes, and a
library rule that let R8 remove a constructor WorkManager finds by reflection
failed every one-time work in every release from 0.5 to 0.25.2 - each kick of
the keep-alive, every USB debugging watch - without a check seeing it
([#69](https://github.com/jemcik/JemRec/issues/69). The constructor is missing
from the published 0.8 APK and from a local build of 0.25.2's code, measured
here, and from the published 0.25.2 APK, as its reporter measured; 0.5 to 0.7
were built with the same AGP, WorkManager and rules). Measured 2026-10-31 on
the Android 12 and 17 emulators: with WorkManager 2.9.1 the shrunk build (then
still debuggable, see below - R8's debug mode removed the constructor too)
fails `usb_debugging` ("the app never switched USB debugging back on", the log
saying `NoSuchMethodException: androidx.work.OverwritingInputMerger.<init>`);
with 2.12.0 the same work ends `Worker result SUCCESS`. It is not debuggable,
because AGP gives a debuggable build R8's debug mode, which optimises far less
(measured: 49,827 items removed against the release's 70,575; not debuggable,
70,635 against 70,578 - the few more presumably the diagnostic code's, not
checked). So the checks read the app's files as root through the image's
`su`, not `run-as`, and the revive log is kept by a resource the debug sources
set rather than by the debuggable flag. It has no unit tests of its own: AGP 9
makes them for debug only, and its sources are debug's.

The JDK major is exact because the daemon's bytes depend on it: measured, JDK 17
and JDK 21 turn the same sources into dex files 264 bytes apart, and an APK that
differs by machine is one F-Droid cannot reproduce. 21 is what F-Droid's build
server runs, so 21 is what CI installs, what `build.sh` insists on and what
`libadb/` pins its compiler to - `JEMREC_JAVA_HOME` points both at one if the
default is something else (`gradle.properties` names it to Gradle's
toolchains).

**Dependency verification.** Every artifact the build downloads - libraries,
plugins, their metadata - must match the SHA-256 in
`gradle/verification-metadata.xml`, or the build stops (Gradle's "Verifying
dependencies"; from 1.2). A dependency changed, its checksums are written
again with the tasks that resolve everything, and the diff read before it is
committed:

    ./gradlew --refresh-dependencies --write-verification-metadata sha256 assembleRelease assembleShrunk assembleDebug test :daemon-tests:errorProne lint
    ./gradlew --refresh-dependencies --write-verification-metadata sha256 -Pcoverage createDebugUnitTestCoverageReport :daemon-tests:test :daemon-tests:pitest :pure-tests:pitest

(the second for the coverage reports' JaCoCo and the mutation tests' PIT,
which only those tasks fetch). `--refresh-dependencies` makes Gradle fetch
everything as CI does from nothing: written from the local cache, the file
missed metadata a fresh fetch reads - BouncyCastle's BOM `.module` among
five - and CI failed on it before building anything (PR #105, 2026-11-19).

Gradle adds what is new and keeps what the file holds, including what was
written by hand: aapt2's jar for Linux and for Windows, which a Mac build never
downloads - taken from dl.google.com and checked against the `.sha256` files
published beside them - so CI and F-Droid's builder, on Linux, find theirs. A
new AGP brings a new aapt2: its three jars are added the same way. Javadoc
and source jars are trusted as they are, as Gradle advises, for the IDEs that
fetch them. Dependabot does not write the file (dependabot-core issue 1996),
so its Gradle pull requests cannot pass, and CI runs nothing on them
(`build.yml`, `codeql.yml`): their versions come to main in a release of our
own, with the file written as above, and Dependabot closes them once main
has them. Skipped, their checks count as passed: one is never merged as it
is.

**When Maven Central refuses.** Central limits how much one address may ask
for and answers the rest with HTTP 429, and GitHub's machines share their
addresses with everyone else's jobs. Between 2026-11-14 and 2026-12-23, 11
of CI's runs stopped at Central, 9 of them on commits that changed no
dependency; three logs say 429, and most of the others say what a refused
first file gives (below). Those 9 had no need to ask: `setup-gradle`'s cleanup
deleted from the cache the `.pom` and `.module` files, which verification
needs and Gradle does not record as used
([gradle/gradle#40278](https://github.com/gradle/gradle/issues/40278)), and
the next run fetched them again. Hence `cache-cleanup: never` on every
`setup-gradle` step, until the wrapper is at the Gradle that fixes it (9.10
is planned to). Replaced library versions stay in the cache till then.

Measured with `assembleRelease` on a Mac, against a local server that gives
the same files and can answer 429 as Central (2026-12-23): 146 requests to
Central after that cleanup, and the build failed when refused; none without
it, and the build passed with Central refusing throughout.

A commit that brings a new library version still downloads it in every job,
and so does any job whose cache is gone, so either can still be refused. Two
things to know then:

- The log may not say 429. Refused the first file it asks for, Gradle says
  only `Plugin [id: 'org.jetbrains.kotlin.plugin.compose', ...] was not found`.
- Rerun the failed jobs once the run has ended (`gh run rerun <run>
  --failed`): each gets another machine, and so most likely another address.
  When it was main's run for a release, start that rerun first and then the
  release run's the same way: its `checked` job waits for the build.

Gradle itself tries a refused file three times over 3 s. Its settings for
more, `org.gradle.internal.repository.max.tentatives` and
`org.gradle.internal.repository.initial.backoff`, are left alone: refusals of
6 to 15 minutes on one machine have been reported, and Sonatype, which runs
Central, says that retrying harder makes it worse. The similar
`org.gradle.internal.network.retry.*` are for publishing and change nothing
here.

The actions in `.github/workflows`, and in `.github/actions/android-sdk`, the
JDK and SDK setup the build, CodeQL and release workflows share, are pinned to
a commit, each with its tag beside it, as GitHub's hardening guide advises: a
tag can be moved, a commit cannot. Dependabot proposes their updates, keeping
both.

## Tests

4809 JVM tests, no device needed - 3831 for the app, 966 for the daemon and
12 for the ADB client:

    ./gradlew test

They cover the parts where a mistake is silent: the list's filtering (shared by
select-all, so a wrong answer is a wrong bulk delete), the daemon's wire format,
the setup state machine and every regression its comments describe, the Opus
header, the call-log match, the home screen's selection logic, the lists' day
headings (just after midnight, "an hour ago" is yesterday), what each Settings
row says a setting is set to, and every file name read back in every format (a
misread name is a recording dated wrong).

**The screens are tested too**, on the JVM, under Robolectric: the real
composables drawn from a state the test sets up - recording, switched off,
unable to record, playing, selecting, empty, a permission missing, a rule
that records nothing, a phone too old for messenger calls, the dialogs - in
light and dark, and at twice the text size. Each is compared with a PNG in
`app/src/test/screenshots`; a screen that comes out different fails the
build, and `app/build/outputs/roborazzi` then holds the reference, what was
drawn, and the difference side by side. At the default text size each
screen test first holds every Settings row's supporting text to three lines,
as Material 3 asks of a list item ("Limit supporting text to one to three
lines", m3.material.io/components/lists/guidelines); one that runs longer
fails with the line, which then needs fewer words (1.14). The screen tests
see only the states they draw, so `SettingsLinesTest` draws every way each
longer line can read. How the lists move is read frame by frame on a clock
the test holds (`RowMotionTest`, 1.31): where each row's words stand after
every frame of a player opening or a call deleted, and that nothing moves
where nothing should. A few more tests check what the screens do rather
than how they look: Back from each screen of Settings,
Settings keeping its place, what a screen reader is told about the choices
and switches, a disabled row ignoring taps. The people on the screens do not
exist, the clock is fixed, and so are the language and time zone, so the same
state draws the same pixels on any machine on any day.

After a change to a screen that was meant, draw the references again, look at
every PNG that changed before committing it, and commit them with the change:

    ./gradlew :app:testDebugUnitTest --tests '*.ui.screens.*' -PrecordScreens=true

Two of the logic tests hold the parts where 0.14 went wrong:
- **What becomes of a recording** (`SavePlan`): which calls it holds, who
  each was with, what each file is called, which the rules leave out. A call
  can be known two ways - from Telecom (exact call tracking) or from the call
  log - and the tests hold both to the same file name for the same call. In
  0.14 they disagreed, and a number in no contact lost its caller-ID name
  ([#30](https://github.com/jemcik/JemRec/issues/30)).
- **The daemon's call states** (`CallStates`, in `shellserver/tests`): which
  way a call went and when it ended, from telephony's events. A call that
  rang within two seconds of the call before was recorded as outgoing.

And one holds the answering machine, whose mistakes would be heard by
callers: **its states** (`AnswerMachine`, in `shellserver/tests`) - nothing
answered without a go-ahead for the ring in progress, never during another
call, the microphone always given back, and the phone's own unmute at the
end of a call not taken for *Talk to them*.

**What the code does today, pinned.** Before the 1.0 restructuring moves any
code, tests hold what it does now where no test reached before:
`CallMonitorService` driven by the recorder's wakes, the after-call notices
and the ask-first prompt's ticket, the call-log queries against a fake call
log (`FakeCallLog`), the recordings list, Recently deleted and auto-delete
over fake MediaStore and folder providers (`FakeStorage`), the keep-alive's
and the USB watch's runs and what each trigger arms (WorkManager's test
driver), the record switch, a revive while JemRec stays off, and the main
screen's reading and busy rules. Where one pins something that looks wrong,
its comment says so ("Pins today's behaviour, which looks like a bug") and
what: the fix, when it comes, turns the test round.

**Every branch of a save** (`RecordingSaverTest`, from 0.27): the saver takes
the recorder's files, the Ogg writer, where a file goes, the clock and its
thread as seams with today's objects by default, and the tests put fakes in
(`SaverFakes`): what is saved and under what name, what stays on the
recorder for later, what the ledger is told and when, what is announced, the
log lines the emulator checks read, and the week a failing file is retried.
The call service's tests drive it with the same fakes, and with its own
thread and the saver's made the test's, so a save that ends before its launch
returns does so every time; its rule for standing down (`StandDown`) is
tested apart, with jobs whose ends the test decides, so two jobs ending
together do too.

**The recorder's lifecycle** (from 0.28): a recorder for the tests on the
loopback port (`FakeRecorder`), which proves itself with this install's
token and answers each command as the test says, so a revive, a start, the
keep-alive, the USB and cable watches, Turn all debugging off and Diagnostics'
Start recorder run against a recorder that is up, out of date, or
answering anything the protocol allows. Behind the revive's seam
(`ReviveWorld`), a phone of the tests' own (`FakePhone`) runs a revive's
whole sequence - the switches, adbd, the connect, the port, the start - in
virtual time (`ReviveSequenceTest`). What each trigger arms, whether it goes
on, and what follows its revive are tables (`Triggers.kt`, tested in the pure
module below); `SwitchWritersTest` holds that only `RecorderLifecycle`
writes the debugging switches.

**Under the plain Application** (from 2026-11-20,
`app/src/test/resources/robolectric.properties`): Robolectric starts the app
afresh for each test, and the thread `JemRecApp` starts, which nothing waits
for, could outlive its test and hand the next test the ended one's files
folder - main's build failed twice so. A test of what the app does at its
start calls that work itself.

**Robolectric's Android jars** (from 2026-11-20, `app/build.gradle.kts`): the
Android the tests run in - 16's and 13's jars, 383 MB - comes as Gradle
dependencies, checked against `gradle/verification-metadata.xml` and kept on
CI with the rest; Robolectric runs offline and reads them from
`app/build/robolectric-jars`. Left to fetch them itself, it did so on every
CI run, and a 404 failed five test classes (PR #123, 2026-11-19). The first
local run fetches them once into Gradle's cache; copies Robolectric kept in
`~/.m2` before are no longer read. A new Robolectric may ask for other
versions: its tests then fail with `IllegalArgumentException` at
`LocalDependencyResolver`, and the test report names the jar ("Path is not a
file: …") - change the version in `app/build.gradle.kts` and write the
checksums again (Dependency verification, above).

**Each of the three places** (from 0.29): Robolectric has no MediaStore and no
folder provider, so `FakeMediaStore` and `FakeFolder` stand in for them, far
enough to take what JemRec writes as well as what it reads. Over them, what a
save asks of each place and how it falls back (`RecordingStoreTest`); what
each is asked to trash, restore and delete for good, and what comes of each
answer, Android's own yes included (`TrashPlacesTest`); and marks through the
providers, and a place that cannot be asked (`PlacesTest`). These hold what
JemRec asks for. What Android makes of it is the emulator checks' to show.

**The screens' view model** (from 0.30): its parts are tested through it, as
the screens call them. Its busy table, action by action: each action whose
control is greyed while the app is busy is let go when tapped then, and runs
when tapped once the app is free; each answer already given waits its turn,
a picker's answer is taken at once
(`BusyPolicyTest`); what asks for a fresh reading and what does not
(`ReadingTest`); a notification's buttons (`DeepLinksTest`); the player before
its session answers, Share, and the log (`PlaybackAndShareTest`); the four
Allow buttons for the call log, the narrowing line, the search's focus and
the list's next page and its place when the phone is turned
(`ListScreensTest`). A reading's two halves, each on screen without the
other - a recorder that keeps its answer, a list that takes its time
(`ReadingTest`); the rows on screen asking for their waveforms, newest
first (`WaveformFillTest`); and which files a reading opens for their
lengths, by its own log line (`RecordingLengthsTest`). One moment no
reading reaches: the view model's own end, through a `ViewModelStore` as an
activity ends it (`GreetingPreviewClosedTest`).

**The recorder's decisions and its protocol** (from 0.31, in
`shellserver/tests`): when a call is recorded, asked about or left out, the
skip window, a wake for a call already over, a message taken over and a
recording's four endings, as tables checked against every combination
(`CallDecisionsTest`); every reply line in `protocol.txt` built by the
recorder's own `Wire`, and the handshake against the same worked one as the
app's (`WireTest`, `HandshakeTest`); the hop to the main looper given up on
before the app's wait and never run late, but for the custodian's, which no
app waits on (`HopTest`); and the messenger
copy's policy held by the captures reading through it (`PolicyUseTest`).

**Names and words something else depends on** (`app/src/test/.../contract`):
the component and worker class names the phone and the tools remember,
the recorder's own class name, and the actions and extras of its wakes
(`FrozenNamesTest`); the preference keys, the enums stored by name and a fresh
install's defaults (`PreferencesInventoryTest`); every log line
`tools/emulator_checks.py` waits for, as it is written or from the parts it is
built of (`LogLinesTest`); and every reply of the loopback protocol, listed in
`shellserver/tests/fixtures/protocol.txt`, as the app reads it and the
recorder writes it (`ProtocolTest`). A rename in any of these compiles and
passes every other test. They search the code whole and without its
comments, so a file moved between packages changes nothing for them, and a
comment that quotes a line does not stand in for the line. Beside them,
`HandshakeTest` runs the app's side of the handshake against the one worked
by hand in `shellserver/tests/fixtures/handshake.txt`, which the recorder's
tests hold their side to too.

The same calls go through the real app and daemon on an emulator, for every
Android version JemRec supports: 12, 13, 14, 15, 16 and 17 (16 is what the
Galaxy phones of the issues run; 14 and 15 since 2026-11-30). The script
boots each AVD itself, from nothing, two at a time, and shuts it down when
its checks are done. Which checks, and on which AVDs, follows what changed:

    python3 tools/emulator_checks.py --changed

That is the ten core checks (`CORE`) and every check tagged for a file the
branch changed against main (`TAGS`, by `FILE_TAGS`) - or nothing, where no
file reaches the APK or a check. It prints each file, its tags, and what
each AVD runs.

- **Nothing:** for a file that reaches neither the APK nor a check - the
  docs and the site, README and the other notes, the store's texts, GitHub's
  forms and workflows, the tools no check reads, the unit tests and their
  lint rules. A branch of only those runs nothing: `--changed` says so and
  stops before it builds. On 2026-12-12 an Ideas form and an FAQ entry
  booted the Android 12 AVD for four core checks of an APK they had not
  changed. The licence texts in the app's assets are in the APK, and take
  the core.

- **A change with no platform tag** (save, screens, language): its checks on the
  Android 12 and 17 AVDs, the oldest and the newest.
- **A change with a platform tag** (call, answer, messenger, play, revive,
  debugging, ask, where the platform differs under the code):
  - on 16, every check it picks: 16 has every path that starts at 14 or 15,
    and a quarter of 17's emulator faults;
  - on 12 and 17, the core checks and those of its checks that take another
    path by Android version (`VERSIONED`, with the versions each changes at;
    the tests hold that table to the checks' own reads of the version). 17
    keeps them all, as Android still changes under it: #244 came with its own
    quarterly update;
  - on 13, 14 and 15, the core checks and those whose path changes there;
  - on 12, also any check whose own code the change changed, or that is new;
  - and on 12 and 13 the checks that found a bug of JemRec's there alone
    (`KEPT_ON`): on 12 `answer_during_voip` (0.24) and
    `framework_restart_message` (a call that ran on and stayed muted,
    1.16.1), with the two others that restart Android's framework; on 13
    `decoder_pause` (a crash as Android took a decoder away, 1.13.5).

  Until 1.29.2, 12 ran every check a change picked, and 13, 14, 15 and 17
  every version-specific one. A release that reached everything took 184
  minutes so, and takes 125 now (both worked out from each check's median
  time, 2026-12-29). What that can miss until the weekly run: a check with
  one path on every version failing on 12 alone, and a version-specific one
  failing on 13, 14 or 15 where its path does not change. The history has 38
  such failures (2026-11-17 to 2026-12-29, 27,513 results). Two bugs of
  JemRec's are among them, and the checks that found them are kept, with
  0.24's from before the history. Of the rest, those traced were the
  emulator's or the checks' own; about fifteen were never traced, and passed
  at the next run or soon after.
- **Every check, that way:** for a build file (Gradle's, R8's rules, a
  manifest) or a file no pattern maps. **Every check on all six:** for an SDK
  change (compileSdk, targetSdk or minSdk in the app's or the root build
  file, or the recorder's platform or `--min-api` in `shellserver/build.sh`;
  the test-only builds no phone runs are not read). Read from where the
  branch left main. A release's version bump alone takes nothing beyond the
  core.
- **The script itself:** the checks whose code key changed (`code_keys`,
  on the code without its docstrings and comments), and the new ones. A
  check's code is its own and every helper it reaches by name, and through
  a global set at run time to what it names (`KEEPER`, a `LogKeeper`); not
  an attribute of the same name, and not another check it only compares
  with. With it goes what every check runs inside (`ENV_ROOTS`: set-up and
  its retry, the runner and its tries, the boot and its flags, the faults'
  readers and repairs, the log keeper, the verdict) and every top-level
  line no name holds, so a change to either takes every check. A change to
  `main`, the tags, the quarantine or the summary takes none, and not the
  core either (`NOT_ENV`
  says why for each name; the tests hold every name `main` and the runners
  use to one side or the other). Until 2026-12-09 an attribute counted as
  a use: `adb`'s `subprocess.run` reached the runner's `run`, every one of
  the 85 checks reached the same 170 of the script's 507 names, and any
  helper's change took them all. One of the checks that takes another path
  by version (`VERSIONED`) makes it a platform change, on every version it
  is run on: the 14 and 15 job line was such a change (2026-11-30). Most
  of what a check's `finally` puts back, and `set_up` puts back again for a
  run cut short, is in a table (`RESETS`), each line with the checks that
  change it (held to their code by the tests), and is part of those checks'
  code alone: in 1.29.2 a word more in one such line of `set_up`, for one
  new check, sent every check round again. A version
  bump's comments beside it in `gradle.properties` are no build change:
  1.16.1's two took every check at every run of its branch.
- **A file narrowed by hand** (`--narrow FILE=tags:reason`), for a change
  smaller than its file's tags: in 1.29.2 a parameter's new type in
  `CaptureDaemon.kt` and one line of `Reading.kt` took every call, save and
  answer check; narrowed, and with the table above, its run would have been
  76 minutes instead of 125. It only takes tags away from the file's own,
  down to `core`, and the run says the reason again in its last lines - or
  that it took nothing away, where the rest of the change takes the same
  checks. Refused for a file that takes every
  check (the build, R8, a manifest, the script itself) or none, one no
  pattern maps, one the change does not have, a tag the file has not, and
  no reason. It is a judgement: each one is shown to the user with its
  reason and both run times, and a review checks it against the diff.
- **The core checks:** an outgoing call and one nobody answered, an incoming
  one, the self-test, the answering machine, the file format, the three
  looks, the app back after its process was killed, the revive, the trash.
  About 4 minutes an AVD; a `--core` run on 12 and 17 took 6 minutes from
  boot to shut-down (2026-11-29). A core check whose every assertion the
  run's other checks make is left out of that run (`COVERED_BY`): answering
  where reinstall runs, which begins with it; recently_deleted where
  recently_deleted_folder runs; incoming where side_capture and succession
  run; ringing where number_names runs. Not when a change to the script
  reaches it or one of those (`uncovered`): then it runs in its own right.
  The tests hold each coverer to reaching what its check calls.

Each AVD runs its own list, the longest first, so the two at a time end about
together.

`--core` runs the core checks alone, `--full` every check on all six - the
weekly run, started by the session whose summary says it is due (7 days, or
5 releases, since the last on every version), once that session's own checks
are done; it does not hold a release back, and what it finds is traced
before the next release - and `--files LIST` the pick for the files listed.
Big suites elsewhere run in full on one or two versions and a short named
set on the others, with the whole matrix on a schedule (Firefox, DuckDuckGo,
AndroidX; the oldest plus a recent version per change in Now in Android,
NewPipe and AntennaPod; read 2026-11-29). JemRec is three modules - the
app, the recorder and the ADB client - so the pick is per check, by path. `--avds` names the AVDs to run, each with its own
part of the pick, or alone every check; `--serial emulator-5554` checks an
emulator that is already up.

**What passed already is not run again.** Every verdict on an AVD the
script booted is kept in `~/.cache/jemrec/emulator-passes.tsv`, beside the
history and outside the repository, which a `gradle clean` or a deleted
worktree would take with it: a row per check, AVD and run, with the run's
folder and tree, PASS or FAIL, and three keys -

- **the APK** (`apk_key`): every entry's name, how it is packed (deflated,
  or stored and whether it starts where zipalign puts it: a native library at 16 KiB,
  "suitable for mmap(2) in both 16KiB and 4KiB devices" - the 17 AVD's
  image has 16 KB pages - and every other file at 4 bytes; Android 11
  refuses an app for it whose `resources.arsc` is compressed or off 4
  bytes, `INSTALL_PARSE_FAILED_RESOURCES_ARSC_COMPRESSED`) and its bytes,
  sorted, without `META-INF/version-control-info.textproto`, where AGP
  writes the commit it was built from. Two builds of one tree, the second
  with `--rerun-tasks`, were byte for byte the same; the same code built in
  the main checkout, whose HEAD was the commit before, had all 202 entries
  the same but that one, and the same key (2026-12-09, JDK 21.0.13, AGP
  9.5.3). The commit's entry comes before every stored one and its size
  moves them, so where a file lands beyond its alignment is not in the
  key. The signature
  is outside the entries. emulator.wtf reuses a
  result only where "the app and test apks are byte-for-byte the same"
  (changelog, 2023-01-20): this is that, less the commit.
- **the check's code** (`code_keys`, above): its own, every helper it
  reaches, what every check runs inside, and the files outside the script
  a name it reaches stands for (`INPUT_FILES`): the stand-in call and apps
  are built from `shellserver/probe` and the recorder's sources as the
  checks run, and no APK holds them. Ekstazi keys each test on every file
  it reads the same way (ISSTA 2015).
- **the AVD's image** (`image_key`): its `config.ini`, its system image's
  `source.properties` and `build.prop`, and the emulator's
  `source.properties`. Not `hardware-qemu.ini`, which the emulator writes
  at every boot (the six AVDs' `config.ini` were last written between
  2026-10-20 and 2026-11-30). Bazel's `android_device` names its system
  image as one of its inputs.

A check that passed on an AVD on the same three keys, and never failed on
them, is not run there again: `--changed`, `--core`, `--files` and
`--avds` leave it out before booting. Each AVD says so in a line -
`passed already on this build and code, not run: 57 (run
20261209-145020: ringing, ...)` - and an AVD left with nothing, or with
quarantined checks alone, is not booted: `nothing to run` in the last
lines. A check that failed on these keys runs every time, even after a
pass on them: Develocity always runs a test that failed or was flaky
lately, and Bazel runs a failed test again "as otherwise we can get stuck
forever in the event of a flaky failure" (`TestRunnerAction`). A pass after
an emulator fault's repair is a pass, as Bazel keeps a FLAKY pass; an
emulator fault left as it is (`--no-retry`), and a check a failed boot left
unrun, keep no row, but where it crashed JemRec or left a call up, which
are its own; nor does a quarantined check `--with-quarantined` runs apart.
`--full` never skips, and `--no-skip` runs every check picked; both keep
their verdicts. An emulator already up (`--serial`
alone) neither skips nor keeps: it may have been booted any way, and the
boot's flags are in every key.

What no key holds: the AVD's data. Each boot is cold, but it keeps the data
of the runs before (but with `--wipe`), and `set_up` installs over JemRec's
own (`install -r`), and puts right each thing a run cut short was seen to
leave - a full `/data`, a PIN, switches left on. A pass a leftover made
(on the 16 AVD, 2026-11-29, a run's first six checks passed with every
wake of the app refused) is kept until a key changes or the weekly `--full`.
Nor do the Mac's own tools: its adb, the build-tools and JDK the stand-ins
are built with. Gradle's own `connectedAndroidTest` reuses no result for
that reason, "as we don't model the device state as input yet" (AGP's
`DeviceProviderInstrumentTestTask`); Bazel reuses them because it boots
each test's emulator from a clean state. The other risk is a static
graph's: in STARTS (FSE 2016), a static method-level graph missed a test
in 10.6% of a project's revisions on average, from reflection and code left
out. The tests hold the script to no lookup by a name made at run time.
And a check that fails on keys it passed on is named, in its AVD's lines
and again under the last table - `failed where it passed on this build and
code (run <folder>): the keys miss an input of the check's, or it is
flaky` - as Azure's test impact analysis is checked by running all and
comparing. The weekly `--full` runs everything, so a missed input that
breaks a check shows there.

**New and changed checks first.** Where more than two AVDs have checks
left to run, the checks whose code passed on no AVD yet - the new ones, and
those whose code changed - run first, on the two AVDs that hold the most of
them; a check quarantined on an AVD counts for none there. A FAIL among them ends the run there, with how many checks each AVD
did not run, rather than two hours later; an AVD of the two that gave them
no verdict (not booted, or its run cut short) leaves them to run with the
rest. Then the rest, which now skips what the first part passed, and boots
no AVD left with quarantined checks alone. The first
part keeps a folder of logs of its own (two of the five kept), costs its two
AVDs a cold boot and a setup more, the two at once, and its lines head the
last table. Split so, its two AVDs' runs no longer count as a full run's,
which errs toward a full run being due.

The script's own decisions are tested off any emulator, in CI too:

    python3 -m unittest discover -s tools/tests

Those 406 tests cover the picks it would have made for releases on main (1.10
on two AVDs, 1.13.1 on all six, 1.3 and 1.12 everything), nothing
for a change that reaches neither the APK nor a check, 1.16.1's
change to the runner taking every check, each check's code key moved by its
own helpers, a top-level line or the stand-ins' files it reaches and by no
other change, the APK's key by its entries and how they are packed alone,
the image's by its four files, which checks a kept pass or a failure leaves
out or runs, which AVDs boot, and the first part's stop, what
each Android version runs, a changed check on 12 and 16 whatever its path,
the version-specific checks against the checks' own code, each reset of
`set_up`'s against the checks that change what it puts back, what `--narrow`
takes away and refuses, each covered check's coverers reaching what it calls, every
tracked file held to a pattern (the vendored ADB client's code to every
check), the diffs read from where the branch left main, the readers of the emulator's faults on real lines kept from the 17
and 16 AVDs (`tools/tests/fixtures`) and the 12 AVD's refused data call -
named from the keeper's last answer with adb gone or hung on the door, and
only for a failure a lost data call explains - a repair that fails booting
afresh, a pass the audio server's crash may
have reached run again, one at a call's end left standing, and the pause
before each try - Android 14's refusal of the question's
window on its own lines, every version's job line for wifi_back's retry,
which of JemRec's jobs the held-back check runs before its stop, and when
(each version's line, the USB debugging watch left, one past the window
left, each run waited out, one still due named), a diag broadcast Android
never took, Start without Wi-Fi switched off in JemRec's own file and its
backup after set up's install and before its open, and a port left open
closed before that open, the history's rows - a check that left a call up failed in its
own - the Ogg reader naming an empty packet and a code 3 one without its
frame count (RFC 6716 3.4) where it once failed on its own reading, the
silence a move of a playing recording left read from the audio service's
own log of players
(Android 12's words and 15's, and the 16 and 17 AVDs' own lines, 17's
under a heading of its own), and
the kept logcat joined again after adbd restarts: what it prints again
dropped once, two lines alike in one millisecond both kept, and a stream
adb leaves hanging ended and joined again, on the emulator's own transport
when it answers; each call's notice counted as told, posted or kept off for
a newer call's; a full disk filled again as room comes back; the Wi-Fi's
allowance taken back and given back, each step in its order, Android,
storage and Wi-Fi waited for after each restart that answers, and a fresh
boot asked where the give-back fails or the take-back's own answer is lost;
the crash report named only the ending boot's, and the rules put back after
the checks never in place of the count; and, both with the runner itself
driven with the device faked, a fresh boot a check asks for coming before
the emulator is used again, and an emulator that ended during or between
the checks said once, whichever path finds it (1.14); what was saved last
flushed to the disk before an emulator is ended, but not before
`power_cut`'s cut (1.29.1); a tap that landed
looked after again until its screen comes, also past the tap's own wait or
through a look that failed after it, its tap made first even where that
screen is there already, and Android's folder picker or permission question
a failure left open closed wherever it is (1.14); and nothing imported once
the script runs, its own or what Python's modules import at first use: a
Homebrew upgrade of Python in the middle of a run failed it there (1.17.2).
`tools/shoot.py`'s guards are among them: a picture is taken only with JemRec's
own window on top, the phone's notifications are held back while it shoots, and
a settings file read half written is read again (1.32).

The same command runs `test_store_text.py`: the store's texts within
F-Droid's limits - the title 50 characters, the short description 80, the
full one 4000, each changelog 500 - which F-Droid cuts without a word
(fdroidserver's `update.py` keeps the first `char_limits` characters of
each file, read 2026-12-02). And `test_sarif_without.py`: what CodeQL's
upload leaves out (below, under CodeQL); `test_libadb_upstream.py`: what
counts as upstream libadb having moved past the copy.

Each one is started with `-no-snapshot -memory 4096 -no-boot-anim -camera-back
none -camera-front none -no-window -crash-report-mode never` (`EMULATOR_FLAGS`, with
why: an emulator that crashed before asks at its next start whether to send
the report, in a dialog that holds the boot until answered) - with `--wipe`, its
data wiped too (`-wipe-data`), so a run is not shaped by the runs before it: by
2026-11-17 the Android 12 AVD held 11 empty recordings and hundreds of an old
install's - and is given until its load settles after the boot, up to three
minutes. Then it is set up with
animations off, as Android's testing guide sets a device up for UI tests.
Every line of each run is printed after its AVD's name, with each check's
seconds, and the run ends with one line for each AVD.

Each run keeps a folder of its own, `app/build/emulator-checks/<time>/`, the
last five kept: each AVD's output; its logcat - main, system, crash and
events at Info, JemRec and the recorder in full - and its radio log at every
level, kept from the start of the run to its end across every adbd restart
and gzipped then (`LogKeeper`) - a stream with no line for 30 s ended and
joined again from its last line, and said in the AVD's output, as is one
with nothing from the run's last 30 s: a stream begun on a port adb had
just dropped printed nothing and never ended, and in the fifth full run of
2026-11-30 the kept logs of three AVDs stopped in a port check, without the
four or five checks after it; and for each failed try, a file of its own:
where it failed (the traceback), its lines, Telecom's state and the
tombstones there are (`keep_evidence`). Before,
each run wrote over the last one's log and kept no logcat: what a failure
left was gone by the next run. One FATAL there is the checks' own:
`allow_this_wifi` restarts Android (`stop`, then `start`) to take back a
Wi-Fi allow, and on the Android 16 AVD, in both full runs of 2026-11-30, the
first system server after the start died 50 to 60 ms in, as zygote's restart
of the native services was under way; init started it again about 5 s later,
and the check passed. `start_without_wifi` takes one back the same way on
Android 12, and since 1.14 a step after a take-back that fails restarts
Android once more to give it back; `framework_restart_reads`,
`framework_restart_message` and `framework_restart_own_call` stop it for 25 s
under a recorded call and a message (1.16.1, 1.17), and `unlocking_start`
for a few seconds under a call (1.17.2): any of these may leave that FATAL.
After each restart that answers, the checks wait for shared storage and Wi-Fi
too: JemRec proves a session through its external files folder, and on the
Android 15 AVD (2026-12-04) the volume's first mount after it failed and
`allow_this_wifi`'s connect, made then, could not be proved. And on Android
12 the Wi-Fi is allowed again by Android's own question: Android 12 forgets
every allowed network as its framework starts - its read of its own list
steps one tag past the root ("Expected keyStore, but got tag=adbKey" in the
log, `tag=null` where the checks rewrote the file themselves,
`_forget_wifi_allowed`; AOSP android12-release `AdbDebuggingManager.AdbKeyStore`, rewritten in
13) - and the three checks after `framework_restart_message` failed so on
the 12 AVD (2026-12-08). Android's own answer decides, not its file, which
it writes again without the networks only once it has added its computers'
keys back. On the others the same step finds the port open and asks
nothing.

Cold, not `-no-snapshot-save` alone, which still loads the AVD's quick-boot
snapshot at every start and throws away whatever happened since it was taken:
the 17 AVD showed JemRec 0.9 for eight days that way, until 2026-10-28 (every
run installed the current build first, so the results were for it).

Any crash of the app during a check fails that check, whatever else it found,
and so does an "isn't responding" of its own (Android's DropBox keeps both), a
native crash of the app (DropBox's `data_app_native_crash`), and a native crash
of the recorder, read from the emulator's tombstones by its command line:
DropBox keeps the recorder's on Android 12 but not on 17, whose UWB HAL crashes
every few seconds and leaves that tag's entries "contents lost". Native crashes
were not counted until 1.9.1: the app died of SIGSEGV in two full runs on the
12 AVD that passed, found afterwards in DropBox (2026-11-25), and in a run on
the 13 AVD on 2026-11-21, found in its tombstones five days later.

A check that fails is not run again on a fresh boot: a failure is a FAIL,
the run goes on, and it exits 1, the failure's evidence named - unless it
carries the signature of one of the emulator's own faults (below). Then the
script puts the emulator right, checks that it did, and runs the check once
more on that boot - or on a fresh boot, where the failed try asked for one
(`boot_after_check`): `EMU` in the output, the fault named. Twice; the third
time on a fresh boot; and a fourth fault fails it, naming the fault. A call a
check left up, found before the next, is ended and fails the check that left
it (`LEFT_UP`, 1.13.5): a passing check's cleanup that leaves one is a bug. Android's
guide to big tests retries at the device level - a lost connection, an
emulator that stops answering - and says to fix flaky tests. The blanket
rerun before (to 1.13.1) failed runs on a repeating emulator fault as
"chronic" (a check passing only on its retry in 2 of its last 3 runs) and
could hide a flaky check of JemRec's behind a retry that passed. A crash or
"isn't responding" of JemRec's own during any try fails the check whatever a
try after it does (the 12 AVD's "isn't responding" in `usb_debugging`,
2026-11-18, passed on its retry and was found only so). An emulator is
flushed (`sync`) before a run ends it, and by a check that asks for a fresh
boot seconds after it saved a call, as `emu kill` writes nothing out: ended
1.3 s after a call was saved, the 16 and 17 AVDs lost the call's row in
Android's media index, not the file, and `decoder_pause`, next, read the list
without the call until Android's own scan put the row back, 52 and 45 s after
the cut (2026-12-28). `power_cut`'s cut is not flushed. A setup that fails before
any check is tried once more on a fresh boot. `--no-retry` turns off that and
the reruns, for working on a check: a fault is then named and not put right.

Every check's tries are kept across runs (`~/.cache/jemrec/emulator-checks.tsv`,
with the tree, the first try's seconds, its fault and its message's first
line, the run's tier, and the last try's fault after a rerun; a try that
passed but for one fault and had the radio's put right too names both,
joined by "+" (1.19.1); a
`--no-retry` run is not kept) - Android's guide:
"keep track of and fix flaky tests". Three past "flakes" here were bugs
(answer_during_voip on Android 12 failed 4 runs of 5, 0.24).

**The emulator's own faults** (`FAULTS`), each known by a signature, with a
repair that is checked; a repair that fails - a read of the phone that
hangs, a wait whose time is up - boots the AVD afresh, and a boot that fails
ends the run, every check reported:

- **The radio race** (`radio_race`, the 16 and 17 images). Their radio HAL
  answers a call, and hangs one up, without waiting for the modem's OK; a
  late OK is read as an empty list of calls, and Android drops a call the
  modem keeps (traced 2026-11-29: AOSP's `RadioVoice::acceptCall`). That call
  then failed the next two to five checks. The signature, in the radio log:
  the first list of calls read after an answer is empty, within 100 ms of
  it - 4 ms on 2026-11-29 - or after a hang-up with two calls up. The repair:
  the end key, and `gsm cancel` of the two numbers the checks ring in from,
  until the radio's next list is empty. The 16 and 17 images' console knows
  none of the modem's calls - `gsm list` answers only OK with two calls up,
  `gsm accept` "no current call" - and its cancel ends a call ringing in or
  answered, not one dialled out (the Android 16 AVD, 2026-11-29). So a race
  as another call is hung up, which may leave one dialled out, boots the AVD
  afresh. The two numbers are cancelled before every check too, and a race in
  a check that passed is put right before the next - in one that passed but
  for the audio server's crash too, before its rerun, where its call was
  laid at the check's door (1.16.1's review round 2). A dial dropped in the
  same try (below) is named before the race and put right as it is, by a
  boot, which ends both: the race's repair neither ends a call dialled out
  nor reads a list after one (1.19.1).
- **The audio server's crash** (`audioserver_patchtrack`, the 17 image):
  SIGSEGV in `PatchTrack::getNextBuffer` as a call ends, Telecom giving up
  its audio focus - 25 times in 66 minutes of 1.13.1's run - or under it a
  CFI check failing, 4 of 23 in a run of 2026-11-30, or a pure virtual
  call, 1 of 26 in the next. It is the
  emulator's: with JemRec's recorder stopped and the app force-stopped, it
  came 8 times in 3.7 minutes of plain calls, against 14 in 4.4 minutes of
  calls JemRec recorded, on two cold boots (2026-11-29). The signature: its
  backtrace's frame there, in the crash buffer, within 30 s before the
  failure - it comes at about every other call's end there, so one anywhere
  in a long check would name almost any failure. The repair: the server
  back, and started afresh. A check that passed with one where it may have
  reached what it read is `EMU` too, and run again (1.16.1): one with no
  call ended in the 2 s before it - mid-call, or mid-playback - or whose
  new server did not start within 1 s, or with another call of the try
  still up with call audio at it: call waiting, one call's end leaving the
  other's audio for the crash to reach (a call only ringing does not
  count: `succession` rings its next call a moment after a drop, at every
  try, and its recording starts at the answer). Judged on the lines read up
  to the check's end, each crash with the restart lines up to 1 s past it.
  One within 2 s after Telecom ended a call, the new server up at once,
  stands: in a run of 2026-12-07, 15
  of 16 came 0.97 to 1.38 s after a call ended, the new server starting
  0.09 to 0.21 s after; the 16th, a SIGTRAP mid-call, left a 5.56 s gap in
  that call's recording, its server back after 5.09 s, and the check
  passed. Before every try the script waits, at most 17 s, until 2 s have
  passed since the try before and then the audio server has run for 2 s
  (at most 15 s for that): on
  2026-12-06 a check began while a crash's server was coming back, and
  its stand-in call had no player.
- **adb lost** (`adb_lost`): an adb command hung its full timeout, and the
  emulator's shell does not answer for 15 s after, its process still up. On
  the Android 16 AVD in 1.13.1's run, every command after `port_other_used`
  hung its 120 s, and the four checks after it failed so. The repair: adb
  reconnected, or the AVD booted afresh; adb's server is never killed, as the
  phone and other sessions' emulators use it. An adb that says at once that
  the emulator is gone - as when debugging is switched off, which is JemRec's
  to put back - is no fault: its check fails. adb waits 60 s for a command
  now, 120 s for an install, a push or a snapshot.
- **A data call refused** (`data_call_refused`, the 12 image). The phone
  process ends with each of the checks' framework restarts (`stop`, `start`)
  without ending its data call - the run's radio log has no
  `DEACTIVATE_DATA_CALL` at all - and each setup after a restart got a new
  cid: 1 at the boot, 2 and 3 after the first two restarts; at the third the
  radio refused it (`GENERIC_FAILURE`), and every setup after it, until a
  boot. The runs of 2026-12-15 and 2026-12-16 lost mobile data alike; in
  the last of them the other five images answered every setup across the
  same restarts. With no mobile data the emulator's console forwards
  nothing into the guest: the door to adbd's port did not answer with
  Android's own data switch off (a probe, 2026-12-16). So on 2026-12-16,
  after `framework_restart_message`, `wifi_back`'s kick waited for a
  network it never got, and `start_without_wifi` lost adb as JemRec moved
  adbd to its port. The signature, read before anything asks the phone -
  adb may be gone or hung with the door: the RIL's last answer to a setup,
  as the keeper last heard it, is a refusal - not the try's own window:
  Telephony's retries were up to 2 min 7 s apart in that boot. Only for a
  failure a lost data call explains: adb through the door gone or hung, a
  wait for adbd on a port only the door reaches that ends with no way to the
  emulator left (`wait_on_door`; not named until 2026-12-28, when
  `start_without_wifi` failed so), or `wifi_back`'s kick waiting for a
  network; a framework restart check's own cleanup is refused after a
  failure of its own. The repair: the AVD booted
  afresh, and mobile data connected within 60 s, or the run ends there.
  Airplane mode off and on, and the modem's data off and on, brought none
  back in that probe.
- **A dial dropped** (`dial_lost`, the 16 image). A call dialled 7 s after
  the phone process came back with the framework, in
  `framework_restart_own_call` (2026-12-17): the DIAL answered at once,
  and the list of calls read 2 s later - when 39 of the other 40 dials of
  that run read their call ACTIVE - came back empty, with no hang-up asked
  by anyone, and Android dropped the call. The recorder said it left the
  call alone. The modem kept it: 3 minutes on, in the next check, it was
  listed ACTIVE again ("Phantom call appeared"), and `unlocking_start`
  failed with it - its call's part saved with no caller in the name, and
  three more parts saved. Why the list was empty is not known: the HAL
  waits for the modem's OK to a dial, unlike the race's answer, and the AT
  channel was busy with the SIM's reads then (a SIM_IO took 1.7 s). 1 of
  16 runs of that check on 16 in the history. The signature, in the radio
  log: the first list of calls the same phone process asked for after a
  DIAL answered without error is empty, with no hang-up and no call state
  change from the modem before it. Ending a call the checks' way never
  leaves that: the end key or Telecom's end on a call not listed yet sends
  nothing to the radio, and the list then holds the call, a HANGUP after
  it. The repair: the AVD booted afresh, as the console ends no call
  dialled out - after a check that passed with one too, before the next,
  as for the race. Found in a try with a race too, it is the one named in
  the try's row - beside the fault, where the try passed but for one - and
  put right, the boot ending the race's call as well (1.19.1).
- **A save line lost** (`save_line_lost`): logcat never kept the app's line
  saying it wrote a recording, the line the checks read a save by. On the
  Android 16 AVD, 2026-11-30, in `battery_restricted`: the same thread's
  lines on either side of it were there, the file was written and
  published, and the app's log library counted no drop (liblog's own
  event); one of some 45,000 of the app's lines in that run. The signature,
  only for a check that waited for a save: the app saying a recording is
  saved (`monitor:`, `reconcile:` or `part: saved`), after its fetch or its
  packet count, with no line of the saver's saying it wrote it. Nothing to
  put right: the check runs again. A check that nothing was saved looks for
  both lines.
- **Start without Wi-Fi left on**: after its install, set up switches it
  off in JemRec's own preferences file (and its backup, which Android reads
  in its place), the app stopped, and closes a port left open, before it
  first opens JemRec. A check that loses adb before its cleanup leaves it
  on, and set up's open then had the revive open JemRec's port 12 s in, in
  the middle of the diag token's broadcast: both fresh boots of the 12 AVD's
  run on 2026-12-16 failed so, and the checks after them were not run. A
  port the boot's own revive opens after `follow_left_open`'s look, before
  the install, is still not covered: set up fails, and its retry boots and
  looks again.
- **Bluetooth**, prevented: set up turns it off, as no check uses it. On the
  Android 13 AVD, 2026-11-27, its virtual controller stopped answering and
  Bluetooth crashed in a loop, its "Application Error" window taking every
  tap of the checks after it. Android keeps the off for the boots after, and
  set up turns it off only while it is on: on the Android 12 AVD, `svc`
  turned it off and then died reading the reply, a FATAL in every run's log.
- **The emulator ending** (GONE, LOST): booted afresh, the check under way
  run on it, and the Mac's crash report named.
- **A radio that never comes up**, caught at set up: on the Android 15 AVD,
  2026-12-02, a boot afresh came up with the emulator's radio daemon
  dropping every answer ("radioService[0]->mRadioResponse == NULL", rild
  answering "sState: 0"), the radio unavailable and out of service for the
  whole boot. Every call after it was "Mobile network not available", and
  the five checks with a phone call after it failed. Set up now waits up to
  60 s for Telephony's voice service to be in service (`dumpsys
  telephony.registry`), and a boot whose radio never comes is booted again,
  as a failed setup is. No check turns the radio or airplane mode off.

**Quarantined** (`QUARANTINE`): a check not run on one image for a defect of
its emulator, by the user's decision, each listed in every run's summary;
`--with-quarantined` runs them, reported apart. `greeting_moves` on 17, since
2026-11-29: it moves a test call's greeting across the call's audio paths, and
the 17 image's audio server crashes as they close. It failed 14 first tries
of 23 there from 2026-11-19, both tries in 9; its Android 14 and later path
runs on 16, where it passed 22 of 22.

And for the whole run, every few
seconds, an Android "isn't responding" dialog - System UI's, on a loaded
emulator, or JemRec's own, which fails its check as above - is answered Wait, as it would otherwise hold the screen from the
check under way. Android's own `hide_error_dialogs` is left off: with it on,
Android kills the app that stopped answering instead of asking
(`AppErrors.handleShowAnrUi`), and System UI would restart in the middle of a
check. The emulator's own
call network, Wi-Fi and timing give way now and then under load: in a full
run on 2026-11-17 the Android 17 AVD failed `caller_id`, `app_call`,
`mode_switch` and `allow_this_wifi`, and the Android 12 one `ringing_gap` and
`start_without_wifi`, with no crash and nothing changed in what they check;
such failures used to be rerun by hand, on a fresh boot. An emulator that
ends mid-run - ten crash reports between 2026-11-12 and 2026-11-18, all
the emulator's own: four its hang detector ending it with its sound output
on the Mac deadlocked in CoreAudio, three its GPU renderer freeing what a
process that ended had drawn with (gfxstream), three its window on the Mac,
which the AVDs are now booted without (`-no-window`) - is booted afresh, the
check under way run on it, and kept in the history as LOST rather than as its
failure; the line where the emulator ended - LOST, for the check it ended
during, or else GONE, said as it is booted afresh or as the run ends - names
the Mac's crash report from the boot that ended and what it says, once for
each ending during or between the checks (one while a boot is set up is
said by that setup's failure).
Since 1.3 the AVDs boot without sound (`-no-audio`), which avoids that, and
a run is no longer heard on the Mac: a call's own sound - a tone the
emulator's audio HAL makes - played in full whatever the volumes, Android's
master mute, or `QEMU_AUDIO_OUT_DRV=none`, which this emulator ignores
(2026-11-20). Without sound the Android 17 AVD once played too slowly for
`answering`, `background_playback` and `both_ears` (2026-11-18); measured
again, with the audio server started afresh before the playback checks, the
three playback checks passed, 5030 ms played in 5 s (2026-11-20).
The sound has a cost of its own: an emulator's speaker builds a backlog of
audio written and not yet played, which nothing drains until the audio
server restarts - AudioFlinger's "Threadloop write latency" of the speaker's
thread (`dumpsys media.audio_flinger`). On the Android 13 AVD alone it was
1510 ms after the 24 checks before the playback ones, about 0.35 ms a second
from ringing alone; it grows in jumps when the Mac's audio stalls under load
(inferred - the stutter heard from the emulators). A player started behind
it is heard that late, and `background_playback`, `both_ears` and
`raise_to_listen` read that as JemRec's playhead running ahead: they failed
first and passed on their retry in two runs of three on 12 and 13 (2026-11-19,
"chronic"). Restarted, the same checks passed on the same boot, so each of the
three now starts the audio server afresh and says the backlog it cleared. A
phone's audio hardware keeps its own clock: this is the emulator's.
Two more "chronic" ones that day were the emulator's too. `succession` on 17:
the contact's call answered, Telecom put the phone in call mode 2.5 s later
and told the recorder its off-hook as late, and JemRec recorded the moment it
was told (on the Honor the same day, 24 ms after the answer); a call's late
start is now counted from the call's audio, Telecom's own "Mode MODE_IN_CALL"
(`dumpsys telecom`), and Android's part is said beside it. `wifi_back`: in
1.2 it waited five minutes for a retry that did not come, and the job list read
after that said "Ready: true". That was put down to JobScheduler's connectivity
batching, whose flag (`batch_connectivity_jobs_per_network`) is off on these
AVDs and the Honor - with JemRec in the ACTIVE bucket there (EXEMPTED on the
Honor), which JobScheduler's other batching leaves alone. Measured again
(1.3): a retry's delay ends with an alarm that is inexact (up to 75% of the
wait late) and does not wake the device; one retry in six, nothing reading it
and the screen on, ran 299 s into a 60 s wait, which that does not explain -
nor what 1.2 waited for. And a read of JobScheduler's state once a job's delay
is over, before that alarm, marks the job ready without telling the scheduler
and, from Android 14, stops tracking it, so the alarm reports nothing. The "Ready: true"
was that read's own, and 1.2.1's version of the check, reading every 2 s, lost
its retry the same way before it forced it. The check now reads the retry
once, while its delay still runs, waits the delay out by the clock, and runs it
with `cmd jobscheduler run -f`, Android's own tool for testing jobs.

It installs the shrunk build (see above), sets JemRec up from nothing and
places simulated calls: the ringing cut, the same cut with nothing captured
until the answer (as over Wi-Fi Calling on a Pixel, issue #40: the recorder
is stopped while the call rings), an unanswered call not kept, an incoming
call kept to the second, a recorded call read as the Calls tab reads it,
150 ms after each reading, from just before its hang-up to its save - Recorded, not saved yet,
then the recording, never Not recorded or Recording deleted
(`after_call_status`, 1.16.1), a call back within five seconds of another's
hang-up read the same way, and a waiting call picked up as the first ends, never
taken for the call before (`quick_redial`, 1.30), a stranger skipped before
recording, two calls in quick succession (in both, a file the rules had the recorder delete is not
fetched after), a caller-ID name, a contact dialled without the
country code named by the number with it (the number format, issue #71)
and a call that the call log says was made in Ukraine named with
Ukraine's code, the self-test, and the answering machine: a message
taken and marked with the microphone given back, its call missed in the
call log with its length kept (1.16), a caller who hangs up during the
greeting - missed in the call log too, and where nothing is kept, JemRec's
own missed-call notification posted - its Call back, tapped in the shade,
opening the phone app with the number, nothing dialled (`call_back`, the
notice posted by the debug build: on 13 and later no emulator call posts
one) - one you hang up during the greeting
yourself, left answered with no missed-call notification
(`greeting_hangup_by_user`), the recorder killed mid-message and the message's
call hung up by the call's own service, its file saved as a message and the
mute given back by the recorder started again (`message_recorder_lost`), a caller
the rules leave out left to ring, a stranger answered at once where that is
chosen, once more with JemRec's process ended first, while a contact, a
number the user has called, and a stranger with the call log taken back are
given the usual five seconds - the app's decision and the recorder's timer
read, the call then ended (`answer_strangers`, 1.20: it prints how long the
phone rang), a call that rings as the user's own ends, and one as a message
ends, each answered, and one that rings as a message ends picked up by hand,
the microphone open in it, each call recorded on its own (`answer_after_call`,
1.20; not a call that rings while another is up, which the emulator's modem
never rings), a phone call ringing over a messenger call left to ring (a stand-in call from
`shellserver/probe`, built by the script if need be), a caller left to ring
in the day after an emergency call (the pause set as the call tracker sets it;
no emergency number is dialled), in Ask first a call taken over: the
message kept, the rest asked about and the call left answered in the call
log, and a test call, left answered there too, with the machine
itself off, answered with its greeting on the call's voice path - not the
mixer's, whose route is the call-screening one - and its call read in
Telecom's list as not on Wi-Fi (the mark that names a test over Wi-Fi
Calling), its call read as the Calls tab reads it from just before its
hang-up - Recorded, not saved yet, then Answering machine test, never Not
recorded (1.16.1) - and a test call's greeting moved under it - the stand-in call
taking communication mode over it, on Android 14 and later - stopped and
played again on the call-screening route, and again on the call's voice path
once the mode is back. Its greeting from an audio file (`greeting_file`, 1.22;
its files are made by `ffmpeg`, which the Mac needs): an
MP3 chosen in Android's own picker, JemRec's process ended under it, is the
greeting whole - each of its two notes as long and as high as in the file - and
is played whole into a call; a text file named .mp3 is refused, and the picker
left with Back changes nothing; with the beep switched off on the screen, a
call's greeting is shorter by the beep alone and its message is kept; a
greeting exactly as long as the recorder's is sent to it by JemRec's next look
if it was missed, and not again by the one after, and reaches a recorder that was
stopped as it was chosen; and nine
kinds of file (MP3, WAV in 16, 24 bits and floats, Opus, Vorbis, AAC, FLAC, 8 to
96 kHz) are read whole. Then another app's call through
Telecom, as Google Meet's are (a stand-in call of the debug build's own): left
alone, a contact's phone call rung in over it recorded on its own and ended
where it was hung up, and the stand-in's row in the call log not counted as a
call gone unrecorded. Then a phone call whose audio mode turns "communication"
in the middle (the stand-in call from `shellserver/probe` takes the mode and
plays a tone): recorded through the mixer from then, the tone in its copy, and
through the call capture again once the mode is back, saved exactly, and
Diagnostics' *Copy a report* saying each way (before Android 14, kept on the
call capture); the same call moved to the mixer three times with a voice at
-40 dBFS fed to the recorder's microphone - the emulators run with
`-no-audio`, so an audio policy's injector matched to the MIC source feeds it
(`shellserver/probe`'s `MicFeedProbe`) - your side raised with the stand-in
silent and left as fed while its tone plays, Copy a report saying by how much
and the voice's level as it came in; the second time the stand-in's tone, at
-15 dBFS, starting after a few seconds of the voice alone, their side brought
down to meet yours by the gap, and the third time, the tone from the start,
the file's right channel still brought down by that cut (`quiet_side`,
Android 14 and later; 1.18, 1.18.1); a phone call of its own moved to the
mixer twice, the stand-in playing a voice's spectrum, swaying 1.5 dB ten
times a second and 6 dB softer every other two seconds, and `MicFeedProbe`
playing the same voice, without the sway, into the recorder's microphone 6 dB
under it, softer by the same clock, as their voice on the speaker, the call's volume turned up and back
down in the second stretch: Copy a report saying it was learnt near that,
taken for their voice, and brought down by 14 dB and their side's cut less
how far under their copy it came, and that the volume moved, and the file's
left channel well under its right in the second stretch; then a second call, your voice loud through all of theirs with
none of theirs in the microphone, Copy a report saying nothing was brought
down and the file holding your side as fed (`speaker_leak`, Android 14 and
later; 1.18.2); a phone call moved to the mixer with the stand-in playing a
talker - syllables at pitches of their own, pauses between - and
`MicFeedProbe` playing the same talker into the recorder's microphone 14 dB
under it and 250 ms after it, as their voice back late at the earpiece: Copy
a report saying it was lined up - their side later where the talker came
after their copy, yours where before - 20 to 250 ms (200 for your side), the
last search within 2 ms of that and the move in the recorder's own log (or
settled on, its move waiting for a quiet moment at the end), or nothing
found where it can be (within 20 ms of their copy, or its best within 25
ms), or nothing standing out, or only now and then at an edge of its range,
beyond it (the Android 14 AVD put it 300 ms after their copy once, the
Android 16 AVD 201.6 ms before it, 1.6 ms out of reach), then a
second call aimed at the other side of their copy by the first's delay - or,
where the first moved nothing, at your side, 40 ms, and where it went beyond,
at their side, 85 ms - one call at least lined up (`ear_echo`, Android 14 and
later; 1.18.2); a phone call moved to the mixer for 24 s with a
voice at -40 dBFS fed to the microphone and the stand-in's talker from 8 s: Copy
a report saying, read during the call, that its last stretch went into the
file at -18 LUFS within 2, raised by 3 dB or more, and after the move back to
the call capture's -8 dBFS that the raise came down to +0.0 dB (`loud_enough`,
Android 14 and later; 1.18.2); and the stand-in app call
placed over a phone call being
recorded, as a Meet call taken with the phone call on hold, keeping that phone
call on the call capture; the stand-in app's call ringing over a phone call put
on the mixer mid-call leaving it there, Telecom's yes for the ringing app
answered by its list (`app_call_ringing`, Android 14 and later); an app's
incoming call that failed to connect, Telecom saying yes for it from then on
with nothing listed, not keeping a phone call turned "communication" off the
mixer - the yes answered by the call tracker with exact call tracking on, by
the list with the stand-in's account kept from trackers and with tracking off,
the emulator booted afresh after (`app_call_not_listed`, Android 15 and later;
issue #159, 1.13.5); and a messenger call - a stand-in app named as
Telegram's telegram.org build (`shellserver/probe/standin`, built by the script
with javac and d8), holding a call as a messenger does - whose recorder is
ended mid-call and brought back by the call's own watch, both parts saved as
one call and told once, and a call ended while its recorder is down ended
from the audio mode (1.5 s out), what the recorder left saved as a part
(`messenger_recorder_lost`, Android 14 and later). Then a call's waveform, kept as it is
saved; the list working out its rows' waveforms with the app stopped 4 s mid-decode,
its decoders' reads and output held from then - on Android 12 and 13 until Android's codec
watchdog has taken a decoder away five times, 40 stops at most - the app living
through each and, opened afresh, working its first waveforms out again
(`decoder_pause`: with 1.9's decoder planted, the app died at the first firing
on the 12 AVD, 2026-11-26); three Quality choices made in Settings, each the rate the recorder
starts the next call at, the file's first audio page holding one packet and
no other page longer than a second, every checksum good and its last
position its length, the file's own rate within a fifth over the choice and
the three in its order, Highest well over the rest, and a recorder started afterwards taking the choice from its
environment; Phone calls in mono switched on in Settings, the recorder told,
the next call recorded by the call capture in mono, as long as the call, with
sound, and Copy a report saying so and the format Android opened, the
self-test passing in mono, a recorder started afterwards taking mono from its
environment, and switched off, the next call in stereo again (`mono_capture`,
issue #145); a setting the recorder missed - JemRec switched off and the
quality changed in the app's own settings alone - sent by the next keep-alive
run, the recorder's own lines saying it took both, and nothing sent by the run
after (`settings_drift`, 1.14); a greeting take on the recorder ended by a
call rung in and answered during it, its microphone let go before the call's
capture opens and the take kept as far as it got, no take during the call, and
the call saved whole (`side_capture`, 1.13.1); a recording played from its row
going on with the screen off, named only "Call recording" while locked and by
its caller again once unlocked, held back by a ringing call and playing on
after it; a recording playing switched by its setting - the key Settings'
switch writes, which a screen test taps - from both sides in both ears to each
in its own ear and back, opening again each time from where it was, and its
sound stalled 0.8 s by stopping the app, the playhead falling behind the
device's clock by the stall rather than running on ahead of the sound; a
recording raised to
the ear - the proximity sensor set through the emulator's console, the debug
build acting as if the emulator had an earpiece - moving to the earpiece as
voice-call audio with the screen's lock held and the audio mode left normal,
back on the loudspeaker and playing on when lowered, moved to the earpiece
while a call holds it back with JemRec off the screen and the phone raised,
and playing on there after the call, the player's earpiece
button moving it too, and with Earpiece in Settings a recording opening there -
and each move opening the recording again where the sound was, raised,
lowered, or paused, moved and played on: where it aimed, from its own log
line, within 50 ms of the session's place at that moment, and its place
across the move, against the device's clock, no more than 100 ms ahead - a
move done right reads 117 to 160 ms behind, for its gap, so a skip of about
a quarter second is the most this lets through (on the 1.2 branch, before
its release, a move dropped what Android's audio track held, 390 ms on the
Android 17 AVD); a seek's sound beginning where the seek was sent - 20 s of
noise encoded by Android's own Opus encoder and written by the app's Ogg
writer, played through the app's own player (`RecordingPlayer`) with a tee
taking what its sink is given: six seeks while it plays, three while it is
paused and then played, four files opened at a place as a reopen opens
them, seeks to 0 and 40 ms, and six seeks sent 0 to 200 ms after the file
opens, 40 ms apart, each in a player of its own, each one's
sound matched against a straight decode from 20 ms in, between 45 ms before
its place and the place itself, a seek to 0 at most 15 ms after it (before
1.4 the sound began up to 93 ms after the place on the Android 12 and 17
AVDs, 2026-11-20, Android's decoder dropping its 80 ms pre-roll from the
place; before 1.14 a replay from the start lost 87 ms; `seek_preroll`); a
recording with pauses of 30 s, 0.7 s and five minutes played through by the
app's own player with the long ones skipped, each of those heard for a second
of it and no more than 0.4 s over, at 1x, 1.5x and 2x, and six seconds of it
lasting as long as 0.75x and 2x say, the place shown with the sound
throughout, and played from inside a pause it goes on at the next word; then
the player's speed button and its sheet used on a recording:
the session going at 2x, and the recording opened again with its long pauses
skipped (`speed_and_pauses`, 1.32);
JemRec
as one window -
begun by its own way in, as from a notification, the same way in again and
the tile's long press leave one window, and a folder picker opened over it
stays when the launcher's intent comes, with the flags of an icon's tap, and
is finished by JemRec's own way in; the list's search opened with the
keyboard up, the call's own number keeping its row, a word no recording has
leaving *No matches*, Clear bringing the row back with the keyboard still
up, and six turns of the phone keeping the words and the keyboard, the next
word typed at their end (`search_field`, 1.14); a recording's
details from the player on both tabs, its length held against Android's media
index, its size and sound against the file itself, then with the file spoilt
under the open player, its sound not read and the rest still there
(`recording_details`, 1.29); from there all calls with one person, their
number in the call log with its country's code and without it, never someone
else's with the same last seven digits, on both tabs, Back bringing everyone
back, and the number found by the search with spaces in it (`all_calls_with`,
1.30); a
deleted recording
brought back by Restore all in Recently deleted, its notification gone with it
as it went there, then deleted again and gone
for good by Delete all for good, from Android's own trash and the disk; the
same in a folder picked through Android's own picker, where it waits renamed
in its folder (Android 17 reports that file under its old name, issue #51),
and one there whose 30 days are up removed by the daily pass; one name saved
twice in each, the second under the name Android made, then trashed in both, a
row each on the real screen, Restore all and Delete all for good; Delete
tapped in the shade on a call's notification, its recording moved to
Recently deleted in one tap and the notification turned into *Moved to
Recently deleted*, then Undo tapped there, the recording and the call's
notification back - with whether Android closed the shade after each
(`aftercall_delete_undo`, 1.19);
the app started again in Deck (dark), Multitrack and Memo, opening in each;
and a message, kept from its row, a kept message again after the app is
uninstalled and installed again - its marks read back from the file.
Then a USB cable on the emulator's simulated port: pulled out, the daemon
wakes the app and the app leaves a recorder that lived alone; plugged in with
the recorder killed during the watch, as unplugging an Honor from a computer
does, the app switches Wireless debugging off and on and starts it again, and
tells no hold-back. Then the same unplug with JemRec stopped (SIGSTOP, as root)
for 65 s inside that restart, as an Honor's power manager froze it - any of
JemRec's jobs due in that time run first, so that none starts into the stop
(the USB debugging watch waits for its setting, which nothing changes then,
and WorkManager's one alarm is ten years out): the app's once-a-second tick
tells the phone held it back the moment it runs again - or, where a start
sent just before the stop had the recorder up through it, says the recorder
answers and tells nothing; where the stop fell while that start's command
was returning, read from the revive log, either - and the recorder comes
back (1.14).
Then USB debugging switched off by the shell with the app in the background,
as an Honor's own Settings app does whenever Developer options is shown: the
app is woken by the change, switches it back on and has the recorder
answering again. Then adbd stopped with Wireless debugging on, as an Honor
on MagicOS 11 leaves it after a restart (stopped here as root, the recorder
killed): the app's revive reads adbd stopped, switches Wireless debugging off
and on, and has the recorder back, running as shell. Then Android's
framework stopped for 25 s under a recorded call (`stop`, then `start`, as
root): the recorder's reads of Android's settings fail and are told apart
from a value - no USB debugging put back, the failed read logged, not acted
on - and once Android is back the recorder has closed the call's recording,
which is saved, and started a fresh recorder in its place, at the quality
the app sent after the launch, which records the next call
(`framework_restart_reads`, 1.16.1). And stopped the same way while the
answering machine takes a message: its looks at the microphone's mute from
the recorder's main thread throw with the framework gone, and the recorder
runs on through them to start its successor; the message's part is saved
as a message, the fresh recorder mutes the microphone again and hangs the
call up itself - the check never ends it - and gives the mute back at its
end (`framework_restart_message`): as the audio mode leaves the call, since
the end the call states confirm can come while Telecom's disconnect tone
still holds the call's mode (2 s on the Android 12 AVD, 2026-12-08). And the
same with the caller gone while the framework is down and a call placed as
Android comes back, before the fresh recorder's 15 s for the message's call
are up: the recorder leaves it alone, its microphone on, and it stays up
until the check hangs it up - as it does where the call goes off-hook only
after those 15 s, and is never taken for the message's
(`framework_restart_own_call`, 1.17). And JemRec started in the moment
Android is still unlocking as its framework comes back, which is held by
pausing `storaged`, a service the unlock waits for: started there by the
recorder, Telecom or its Quick Settings tile, whichever is first, JemRec
stays up, through a call that ends then, and has its jobs back after
(`unlocking_start`, 1.17.2; until then it crashed). A mute
kept through another app's call is given back as that call ends, with no
phone call to end (`mute_after_app_call`). Then When JemRec is
off: set to Hide Developer options, off
takes Developer options and a Wireless debugging switched on by hand off and
the recorder keeps its process, and on puts them back - and with Wireless
debugging off, as JemRec leaves it, on does not switch it on; set to Turn all
debugging off, the recorder switches Wireless and USB debugging off and goes,
adbd with it, and on - sent by the debug build after a delay, since adb is
gone - puts it all back and starts the recorder, switching Wireless debugging
on for the start and the recorder off after it. The same once more with the
debug build acting as a phone that keeps USB debugging and Developer options
from apps, and the user's word given that they are on, so the app reads both
as unknown, as on Android 17's Pixels: Off waits for the recorder to go
(`debugging_off_hidden`, 1.18.3). And setup's reading of them (#208): hidden
with no word, Developer options read off before 17 and unknown from 17; with
the word they read on and USB debugging unknown; with the hide off the
readings are exact again, and a 2 reads on (`developer_options_read`; that the
word stops counting once they read anything but 0 is a unit test's). Turn all
debugging off during a call: the recorder waits out the call, then switches
debugging off and goes; the user then switches USB debugging on, from a
script on the emulator run as root outside adbd's process group, since there
is no adb while adbd is down. It stays on, plain and with the hide and the
word. Then the recorder killed while it waits: once the call ends, the app
finishes the off where USB debugging reads on, and leaves it undone where it
cannot be read (`off_after_call`, 1.18.4; up to 1.18.3 the 17 AVD switched
the user's USB debugging off again 3 s after it). Then an
Off from the background, JemRec 20 s off the
screen: the app's process lives, where the call service asking for the
foreground, which Android refuses there, took it on all four AVDs
(2026-11-05). Then *JemRec is still off*, its hour cut to seconds by the debug
build: it comes, and its Turn on, tapped in the shade, has JemRec on, the
notification gone and a call recorded; JemRec switched off and opened again
from Recents stays off, after a Back that ended its window from Android 14 (no
record of it left in the tasks) and kept it on 12 and 13 (no finish in
Android's events log); on before its time, or with Remind me
switched off on its screen, nothing comes; with JemRec's process ended and
the phone put in Doze it is held, and comes once Doze ends; force-stopped, it
comes as JemRec is opened; and the phone restarted, it comes after the restart
(`off_reminder`, 1.21). Then the header's *Tap to allow this Wi-Fi*: on a Wi-Fi
Android has not allowed (its allowance taken back first, and given back by
the check's cleanup whatever its start did: one that failed left it taken,
and the three checks after it failed so on the Android 15 AVD, 2026-12-04;
where Android, its storage or Wi-Fi does not come back after the take-back's
restart, put back from a copy of Android's list, restarted the same way, and
the emulator booted afresh before it is used again where that does not
bring it all back either - or where adb's answer to the take-back itself is
lost, nothing put back), with the recorder
down and port 5555 shut to the app, the header asks; the tap puts Android's
question up, and after Allow the tap's own revive has the recorder back, and
the recorder switches Wireless debugging off after it. Then Wireless
debugging only to start (1.5), with port 5555 shut to the app and the AVD's
Wi-Fi allowed - set up allows it for the whole run, as at each switch-on an
unallowed Wi-Fi asks again: the recorder killed with Wireless debugging off,
the revive switches it on, the recorder is back and switches it off within
15 s, and keeps its process 10 s after; on Android 12 and 13 after 15 s with
nobody browsing mDNS, past NsdService's stop of `mdnsd`. Then switched on
from the shell, as a user's for a computer: a revive uses it and leaves it
on. Then the same user's switch where the phone hides it from JemRec
(`users_wireless_hidden`, 1.29.2, #244) - Android 17 QPR2 itself on the 17
AVD, the debug build before it - with JemRec's process ended first: on the
17 image only a process's first read is hidden, and the check before passed
there with the fault in. Off, the start switches it on, and the recorder off
again; on, the start finds `adbd`'s server and leaves it on. Then mDNS silent
(1.9, #140): a look over Wireless debugging, then mDNS dropped on the AVD
(UDP 5353 going out, IPv4 and IPv6) and Wireless debugging switched off and
on, with port 5555 shut to the app: the connect setup and Try again make lands
on `adbd`'s new port, found by the loopback probe, and a start - Wireless
debugging switched on by the revive, another new port - brings the recorder
back. What phones met by chance, an old port
from Android's cache or no announcement at all, made certain: on the Android
16 AVD the cache gave the old port in one run and the live one in the next
(2026-11-26), and checks that waited for it passed on 1.8.1.
Then a USB mode changed (1.6): JemRec's process ended, `svc usb
setFunctions` to a function the last USB_STATE did not name - Android's own
kill, adbd and the recorder with it - and the recorder back within 40 s by
JemRec's run of the cable's watch, woken by the broadcast, and Wireless
debugging off again after: over Wireless debugging with port 5555 shut on
Android 16 and 17, over port 5555 on 12 and 13, where the emulator's adbd
leaves NsdService unable to find anything after its restart. Then a screen
lock with *File transfer* as the Default USB configuration (1.7, #131): a PIN
set, the default set with `svc usb setScreenUnlockedFunctions`, the lock seen
to end the recorder first; home's card, and its *Set to No data transfer*
setting none and the recorder brought back by the USB-state watch the tap
queues; then two locks and unlocks that keep it, a call while locked and one
locked 3 s in, each saved whole (`exact`); the PIN, the lock screen's switch
and the default put back after, each in an adb call of its own, as a USB
change can end the shell that runs it. Then Ask first's button over the call
(1.8, `ask_button`): its permission allowed by the recorder; over a call's
screen, dragged and kept where it was left, its *Record* recording the call; its
cross a *Not now*, after which *Record* on the call's own notification still
records (the debug op pressaction sends that button's own PendingIntent:
uiautomator does not see the shade's silent part); over a call answered on a
PIN-locked phone, and not while it rings or on the lock screen itself; the
question in the shade and no banner while it is up, unlocked and locked; its
permission taken back, the question a banner again, which the power key makes a
window over the call's screen, and a tap outside its dialog gives the call's
back, unanswered - on Android 14's first release, whose SystemUI is refused that
window (fixed in 14 QPR1; the 14 AVD's image is that release), the refusal read
from Android's log and the question still posted; and switched off, the
permission taken back by the recorder.
Then setup's last step on a phone that refuses its grant, as an OPPO, OnePlus
or realme does until *Disable system optimization* is on (issues #61, #64;
the debug build answers with #64's refusal, as an emulator grants): told that
switch, and not set up; with the ADB session dropped, told so rather than
sent to a switch; Try again, without the fake, grants for real, read back
from the package's own record, and setup's end drops a "They are on already"
given before it, as the AVD reads Developer options on (1.18.3). Then
notification access for the app's
listener, taken away, and granted again by the recorder with the app's ADB
session closed, as Settings' Show who called and Hide the debugging
notification ask for it (the debug op grantlistener), and in Android's list;
then again with the recorder killed first, the grant starting it and the new
recorder granting it.
Then Keep JemRec paired (the debug op keeppaired): Android's pairing timeout
turned off by the recorder, with its old value in the recorder's own file,
and put back from it; then a timeout off by hand, neither recorded nor put
back. That the off keeps a pairing was measured by hand on the Android 17
AVD (2026-11-15): with the timeout at two minutes JemRec's key left `dumpsys
adb` a second after JemRec had connected, and at 0 it stayed. The AVDs let
any key in, so there the loss shows only in that list.
Then a pairing code that is not six digits, twenty times (`pairing_card`): the
card ends on what was wrong each time, with the field for the next code, and
its service ends; the service started by root with no code, and no pairing
tried.
Then Telegram's other builds (issue #93): stand-ins named
`org.telegram.messenger.web` and `.beta` - apps with no code, built by the
script with the SDK's aapt2 and signed with the debug key - visible to JemRec
in Android's own list (`dumpsys package queries`) and, from Android 14,
listed in Messenger calls as *Telegram (telegram.org)* and *Telegram Beta*;
removed after. Then the messengers of 1.12 and 1.17 (`new_messengers`):
stand-ins named as imo, imo HD, imo Lite, Messenger, Google Voice, Zoom,
WeChat, Jitsi Meet and Microsoft Teams, visible to JemRec and, from Android 14,
listed by name, Zoom with its line under its switch; then, as imo, as Jitsi
Meet and as Teams, the stand-in call from `shellserver/probe/standin`
recorded, each with its tag, and, as imo, two it plays the rule's wrong way - its call as
media (`--es usage media`) and the audio mode never set (`--ez mode false`) -
not recorded, with Copy a report saying which part of the rule each missed;
removed after. Then phone calls switched off in Settings (`phone_calls_off`,
1.24), the row tapped as a person taps it: in Automatic and in Ask first a
call each way leaves no recording, no question and no wake of the app, and the
Calls tab reads it as switched off; from Android 14 a stand-in's call as imo is
recorded, or asked about, and before it the header's *Cannot record* opens the
row at a tap; a caller is answered and taken over, the message kept and
nothing recorded after it, which the call's notification says; switched on
again, a call is recorded, and one it is switched off during is recorded to its
end - or, its recorder ended then, to that moment, the one brought back leaving
the rest and the notification saying so until the hang-up; and a question up as
it is switched off goes with the call. Then Settings' About: the installed version shown as the
package has it, and *Newest version* handing GitHub's newest release to the
browser (Android's record of the start). Then Wi-Fi coming back: with a kick of the keep-alive failed twice off Wi-Fi
and a minute or more from its next try, and no screen up, Wi-Fi's own run has
the recorder back within 45 s, before that try - 10 s on the Android 17 AVD,
where the build before had none, the kick's wait taking Wi-Fi's place
(2026-10-31).
Then Start without Wi-Fi: on Wi-Fi a revive has adbd
open its classic port on JemRec's own number (since 1.11; the property is what
is checked, and the number is set by the check, as nothing on the Mac can ask
the emulator once adbd has left 5555); with Wi-Fi off, Turn all debugging off
and back on has the recorder started over that port; switched off, the port is
closed again on Wi-Fi over Wireless debugging - or, where the revive came over
the port itself, left open, as it must be, and closed by the check for the
checks after. On a number other than 5555 adbd listens on that number alone,
and the Mac's adb loses the emulator, whose own transport is its 5555: the
check follows adbd through a port of the Mac's that the emulator's console
forwards to the number (`follow_port`; measured on the Android 16 AVD,
2026-11-27). While it follows, every adb command goes by whichever way
answers at that moment: once the switch is on, a revive may move adbd at any
time (one did just after the Allow tap on the Android 12 AVD, 2026-11-28).
And first, where the AVD's Wi-Fi has not
been allowed for Wireless debugging - on Android 12 always, the check taking
its allowance back first, as root with system_server stopped - that once the
question is cancelled no revive for the port asks again or opens it; then
the check allows that Wi-Fi for the rest, in its cleanup too where it ended
before that. These checks, the USB-debugging one,
the adbd one and `debugging_off` take a snapshot through the emulator's console
first, and load it if adb never comes back - taken before any change of window,
as saving one stops the emulator for seconds (`usb_debugging` pressed Home and
then saved: JemRec's window took its focus event late, an "isn't responding" on
the Android 12 AVD, 2026-11-18).
After start_without_wifi, a port 5555 someone else opened (1.10): with the switch off,
the host's `adb tcpip 5555`; JemRec's revive leaves it open, the switch's line
says a computer or another app opened it - on the screen left open across
the change, which is reported, and reopened, which is required - and When
JemRec is off says Back on: anywhere; after `adb usb` the plain line is back.
Then whose port it is, told by its number (1.11): JemRec's own opened, then,
away from Wi-Fi with the switch off, the host's `adb usb` and `adb tcpip 5555`
back to back - back on Wi-Fi JemRec leaves 5555 and Settings names it as a
computer's or another app's (1.10 took it for its own and closed it); and a
port someone else opened on a number of its own, set before the switch goes
on - JemRec leaves it, Settings names it, and with Wi-Fi off the recorder
comes back over it. And a note of JemRec's ask that never took - the note
written, no port set, as an app killed mid-ask leaves it - read as no port of
JemRec's at once and forgotten by the next revive, which says why
(`port_note_stale`, 1.14). An emulator has no cable to have the recorder
looked at after adbd's restarts, as a phone's cable watch does, so these ask
for revives themselves. And every adb session shown to be the phone's shell
before use (1.11): with the debug build's stand-in on, a revive starts nothing
and its log says the session did not show itself as the phone's shell, and a
connect on the classic port is let go, one answering wrong at once and one
silent once the proof's 10 s are up; with it off, the next revive starts the
recorder. Since 1.14 that revive passes the port over and says UNPROVED: the
attempt names the port, Wireless debugging is not switched off and on, and
the header's cause is CANNOT_START (an AVD has one adbd, so a look past
another app's port to adbd is the unit tests'). A run cut short inside one of
these can leave the switch on with JemRec's number set: the next cold boot
opens that port before the checks begin, and the emulator's own adb transport
is gone. The number is the AVD's own, the same at every run, so the run
follows adbd to it and set_up closes it once the switch is off; an AVD reached
neither way is booted with `--wipe`. One cut short in a lock check
(ask_button, usb_default_lock) leaves its PIN, and the user locked after every
cold boot: set_up clears it and fails, and its retry boots unlocked. Whatever
else a check changes and its `finally` puts back, set_up puts back too: a
reinstall keeps it. On the Android 16 AVD, 2026-11-29, a run stopped in
number_names left the app's call service off, and the next run's first six
checks passed with every wake of the app refused, saved by the backup
collector.
And, run before those Wi-Fi checks (they come late - stopped_early, wifi_back,
start_without_wifi: they turn the emulator's Wi-Fi off and on, and only
port_opened_elsewhere, port_number_own, port_other_used, session_proof, battery_restricted,
audio_server_restart and
stall_told, which start the recorder themselves, run after them), the daemon's watch for the phone
stopping JemRec in the background:
that it runs and reads the device's own exit records; and on Android 15 and
later, that the app reads its own start record - a Force stop, then an open,
read as "started stopped" and, being the user's own stop, not warned of. And
JemRec updated while a recording plays - a foreground service - not told as a
stop in the background - where the emulator files the update's exit as
reason 13, taken for the update's; where it files it by the update's own
reason, the result says the reason-13 rule was not reached; and where the
newest exit is outside the update's minute, that the update's exit was not
read (`update_not_a_kill`, 1.14). The
phone's stop itself cannot be made on an emulator, which never kills apps the
way a vendor power manager does. And, from 1.2, what Android itself can do to
JemRec, made on the emulator rather than waited for: on battery and with
JemRec's uid idle, a call recorded and saved at once with the Battery set to
Restricted and in the restricted standby bucket, each with exact call tracking
on and off - but for Restricted with tracking off, where Android refuses the
recorder's wake, and the call is saved once JemRec opens, home and a
notification saying why; in Ask first there, no call asked about or recorded
and the header saying so; under Restricted the keep-alive's jobs held, as
JobScheduler says; and in the restricted bucket a kick bringing an ended
recorder back (`battery_restricted`); the audio server ended in the middle of a call and
the recording going on, its sound after the kill as before it - Android's own
AudioRecord restores itself (a gap of 1.1 to 1.5 s - 4.7 s once beside
another AVD under load - the Android 12 and 17 AVDs, 2026-11-18; held down 2
and 5 s on the 12 AVD, and 20 s on the 12 and 17, it restored itself too, no
read failing). The gap is held under 5 s past the server's own return, which
the check times: Android started it again within 0.2 s on the 15 AVD most
times, and after 4.8 to 5.5 s now and then (2026-11-30)
(`audio_server_restart`); held
down mid-call, the call's notification saying the recording stopped within
seconds and that it goes on once the server does - the stall watch, no read
failing, the same recorder throughout saying the stop itself, and the saved
call not said to have stopped early (`stall_told`). A read that does fail - the
recorder's to make anew (`Restarting`, `CallPath`) - has not been produced on
an emulator: its decisions are held by the daemon's tests (`RestartLoopTest`,
`RestartPolicyTest`, `CallPathTest`), the captures' use of them only read in
review; notifications taken back after setup, leaving home and
the recordings there with a notice and, in Ask first, the header saying no call
can be recorded, and from Android 14 full-screen notifications taken away (an
app op) said in Ask first - and not while they are allowed - its Turn on on
their own page (`notifications_off`,
Android 13 and later); a picked folder
deleted, the next call saved in the standard folder with a notification and
home's notice saying so (`folder_lost`); a picked folder moved away
after a call, the notification's Play keeping the notice - the app's log
saying it kept it for a place that did not answer - the Calls tab reading
the call out of reach and its waveform's file untouched, then the folder
moved back - and on Android 17, which takes the access away with the
folder, chosen again: the recording listed and not in Recently deleted, the
call read as recorded, its waveform the same file (`folder_out_of_reach`,
1.19.1); a picked folder of 300 recordings, the first opening of the list
reading each file's length, the next none, one more after a file was
written, and waveforms worked out for the rows on screen only
(`folder_of_many`, 1.19.2); a picked folder with a sound of another program's
beside a call made, named by a time two seconds later, and an incoming call's
recording renamed there: the sound nobody's and its time its title as it
plays, the Calls tab playing JemRec's file for the call made, the renamed one
still its own call's (`other_apps_files`, 1.29.1); and the recorder ended
mid-call, brought back while the call is up by the call's own watch, said in the call's
notification, both parts saved and neither said to have stopped early, the
call's one notification saying it is in two parts -
brought back during an incoming call, the new recorder joining it, both parts
saved incoming and none said to have stopped early, their rows in the list
numbered Part 1 of 2 and Part 2 of 2 (1.14) - lost unnoticed just before a
hang-up and a redial, two calls, the first's file a part, three times:
redialled at once with exact call tracking on, a second after the call's mode
went normal with it off, and after a recorder started between the calls, each
call told - by a notice of its own, or the first's kept off while the redial's
is up, as since 1.14 an earlier call's never takes a newer one's place - and,
Wi-Fi off, not brought back, the call's end read from the audio mode at once,
its notification gone after the call and its recording collected and said to
have stopped early, the call's notice in the early one's place and no other
beside it - and, the recorder ended with Wi-Fi off and its try failed, the
call's own watch trying again at the first look once Wi-Fi is on again, not
30 s later, and that try not failing, the recorder back, the call in two parts
(1.16.1; a second call when the Wi-Fi watch brought it back with no try of
the watch's, and a failure the second time) (`stopped_early`); the app's process killed (SIGKILL as root, as the
low-memory killer sends) while it saves a call - a second into the transfer,
written but not published, and published with the recorder's copy not yet
deleted, the debug build holding the save there (`SaveHold`), and the process
ending itself straight after the save journal's writes (before the first
publish, and after the recorder's copy went) - in the standard folder and a
picked one, the call saved whole and once by the app's next process - its
next open, or Android's own start for a job due, which on the 16 AVD came
11 ms after the end and saved it 0.16 s later (2026-12-17) - nothing left
pending (`killed_mid_save`); the emulator killed 16 to 21 s into a recorded
call and booted cold, as a battery that dies does - the file's synced part
saved once at the next start, within 8 s of where the cut came (the sync's
5 s, its look's second, 2 s for the capture's start and the clock), the zeros
the 17 image keeps passed over, no empty packet written and nothing left
pending (`power_cut`, 1.13.5); the recorder's encoder ended mid-call by a full
phone - filled as far as an app or the shell can write, Android's own reserve
left: filled to what root's `df` says, which takes the reserve too, Android
16's system server died of it (2026-12-02) - and filled again while the check
waits, as room comes back (installd cleared 17 MB of caches within a second of
the fill on the Android 14 AVD, 2026-12-04, and the recorder wrote on into
it) - with exact call tracking off, the call's notification saying so during the
call, its file named with what it missed and the app saying it stopped early
from that alone, in one notification for the call, and a message's recording
ended the same way hung up on at once, what was kept saved (`early_end`); the
phone put in Doze by Android's own test command, a call recorded and saved at
once and an ended recorder brought back by a kick (`doze`); and the app's
process ended in the background - `am kill`, which ends an app's process only
once it is safe to, in the background, as Android does for the memory - and
JemRec back on the screen and the home tab it was left on (`process_death`).
And its settings through a file (`settings_file`, 1.23): saved and opened in
Android's own screens, JemRec's process ended under each, every setting but the
messenger apps back as it was, those the recorder keeps in it too, the people
of *Whose calls to record* found by their numbers among contacts made anew, and
what no file may touch left alone.
And its language changed under it (`language`, 1.25): to Ukrainian in the middle
of a recorded call, and back to English with JemRec not running. The call is
saved whole; its notifications, the channels' names in Android's settings and
the screens are in the language of now. In between, from 1.26, home's header is
read on a phone in each other language: Mexico's Spanish, Portugal's
Portuguese, Italian, Japanese, Singapore's Chinese, from 1.27 Turkish, Austria's
German, Canada's French, Hindi, Indonesian, from 1.28 Hebrew - and Taiwan's Chinese,
which gets English. From Android 13 it is JemRec's own
language that changes, on 12 the phone's, which a small probe run as the shell
sets (`LanguageProbe`).
And JemRec in Hebrew, read from right to left (`right_to_left`, 1.28): Settings'
button is on the left, a caller's number has the mark that keeps it whole in the
notification after a call, and a tap three quarters along the waveform goes to
three quarters of the call, not to one.
And that a call's recording is a valid Ogg Opus stream by RFC 7845 - each
page's position where its last packet ends, the last page marked - read from
its bytes without the app's code, and every recording this install owns so
after the pass over ones saved before 1.2 (`opus_valid`). It sets the
emulator's sounds to their lowest before it starts - the call's, the ringtone,
notifications, system and alarms at 1, media muted (`QUIET`) - though the AVDs
it boots have no sound at all (`-no-audio`); and it refuses to run on anything
but an emulator, and needs a `google_apis` image.

A pre-push hook runs the tests and lint before anything leaves the machine:

    git config core.hooksPath tools/hooks

## Adding a language

The text is in `app/src/main/res/values/strings*.xml`, each with a comment where
the English alone does not say where it stands, what goes into its places or how
much room it has. A language is one more folder:

1. `res/values-<language>/`, with the same files. `language` in `strings.xml` is
   the folder's own code and `language_name` the language's name for itself.
   Three languages have a folder by the code of before 1989, the one Android looks
   for: Indonesian `in`, Hebrew `iw`, Yiddish `ji`; `language` has today's (`id`), and
   `TextFiles.languageOf` knows which goes with which.
2. The code in `localeFilters` in `app/build.gradle.kts`. Android's language page
   lists it by itself.
3. The names of Android's menus (`strings_menus.xml`) from AOSP's own translation
   ([SettingsLib](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/packages/SettingsLib/res/),
   and Settings), not one of ours: they are what the user looks for.
4. In `TranslationsTest` (`rules`): the plural forms the language counts by, the
   marks it puts round the name of a screen or a setting, what it puts between
   them that is on no screen, and whether its letters are Latin - an English word
   left in is looked for only where they are not.
5. In `TranslatedScreenshots`, a class for its four pictures; in the emulator
   checks, a phone that gets it (`PHONES_IN`).

Then the tests say what is wrong with it:

- `TranslationsTest`: a text missing or left over, a plural form the language
  needs and has not, a place (`%1$s`) or a menu's token lost or added, a text left
  in English, a screen or setting named in a sentence otherwise than on the
  screen itself. And what is one language's own: no Turkish ending on a place,
  French's space before : ; ? ! that no line breaks at, no one-letter Hebrew word
  on a place, and no two Latin words side by side over a comma in Hebrew, where
  the second is read first.
- The screen tests draw each screen a second and a third time, before they are
  done with it: with every text in marks, where one with none is text left in the
  code, and in each translation, where a row's supporting text keeps to three
  lines, no word is broken in the middle and nothing is cut off that is not in
  English. To look at them all, `mkdir app/build/screens-<language>` and run
  them: each screen is drawn into that folder in the language.
- `SettingsLinesTest`: every line a setting can say under its name, in each look
  and each language, in three lines. `OneLineTest`: every screen's title, and all
  home's header can say, on one (its marks may take a second with phone calls
  off, when each says "only"). `CallStatusLinesTest`: every way a call's status
  can read, to its end. `OneLineTest` came with 1.26 and found a title cut off and
  six of the header's lines too long in 1.25's Ukrainian, which was out by then.
  1.27 measures Memo in a wider font as well, as Memo draws in the phone's own:
  on the Honor four of its lines took two (2026-12-27). It also tries every text
  size from 100 to 220%, where a tab lost its last letter at a few of them.
- A language written from right to left (Hebrew, 1.28) mirrors the screens by itself:
  the letters of its `language_name` say so, to the app and to the tests. Every screen
  read in it is measured as it is drawn (`DrawnOrder`): the letters of each
  phone number, time, size, file and Latin name run from left to right, and the
  parts of a line follow each other from the right. A value put into a text is
  kept whole by the code ([Right to left](ARCHITECTURE.md#the-language)); one
  drawn with no text round it takes `whole()`, a path `leftToRight()`. No
  invisible mark is written into a translation.
- `TextInCodeTest` looks for text given straight to a screen, a notification or a
  message, and for two texts joined in the code by a space or a comma;
  `TextCallsTest`, that each call gives its text the values it has places for,
  that none is read once and kept, and that no text is unused.
- Android's lint: a text with no translation, a plural with a form missing.

None of them can say whether the words are right. For that the words for things are
decided first, in a list (Android's own word where it has one), and the
translation is read three times by readers who did not write it. One compares each
text with the English and the place it is shown. One sees the translation alone and
puts it back into English: where that differs, the meaning was lost. One, from
1.26, sees it alone too and says what nobody would say. On Ukrainian (2026-12-23)
the first two found 111 and 34 of 1,212 texts to change. A Ukrainian then read the
app and its store page and found eight phrases more, four of them in the app -
understood, and said by nobody. The third reader, tried on the text as it was
then, found six of the eight, and 20 phrases more, all of which the same person
agreed to (2026-12-26). Of the 1,169 texts of 1.26's five languages that are no
Android menu's name, the readers, the rows' width and the look at every screen
changed 198 in Spanish, 192 in Chinese, 183 in Japanese, 194 in Italian and 208 in
Portuguese. What is changed after the readers is read once more, by one who has
seen neither wording, and every screen is looked at in the language: a word right
by itself can be wrong under its title.
A fault worth knowing before starting: a name or a word put into a sentence
stays as it is, so the sentence must not ask for another ending («Повідомлення від
Олена» - it became «Повідомлення: Олена»).

A new text needs every translation in the same change: the build fails without.

## Checks beyond the tests

CI runs each of these on each push to main and each pull request - R8 run
again only while the version has no release - and each runs locally too.
They exist because reviews kept finding bugs by chance that a tool finds every
time. CI also makes the site again (`python3 tools/build_site.py`) and fails
if `docs/` comes out other than committed, and the tests hold the F-Droid
listing to its lengths (`ListingLimitsTest`).

- **Lint is a gate.** `./gradlew lint`: every warning is an error, and there
  is no baseline - the 121 found when the gate went in were fixed (80 of them
  `UseKtx`, most by lint's own fixes, read through one by one) or are allowed
  with the reason beside them. `app/lint.xml` says what is off by design: the
  view model handed down to the screens, the checks that compare with the
  newest versions online or with Google Play's SDK index of the day (a known
  vulnerability still fails), trust-all managers inside two libraries, the
  app's own `CompositionLocal`s, each named, and the `@ReadOnlyComposable`
  hint, which would put that mark on functions whose cached lambdas need a
  group. A single place allowed says so where it stands (`tools:ignore`,
  `@SuppressLint`). The vendored ADB client has a gate of its own, on its
  sources (`:libadb:lintDebug`): `libadb/lint.xml` says what is off for
  upstream's code, which is kept as at its tag, and why.
- **Compose rules.** Slack's [compose-lints](https://slackhq.github.io/compose-lints/)
  run inside lint (`lintChecks` in `app/build.gradle.kts`): modifiers passed
  on and placed right, parameter order, new `CompositionLocal`s.
- **Error Prone on the daemon.** `./gradlew :daemon-tests:errorProne` compiles
  all of `shellserver/src` with [Error Prone](https://errorprone.info) into
  `shellserver/tests/build/errorprone` and throws the classes away. Warnings
  fail too: the checks off by design (style the daemon does not use) are
  listed in `shellserver/tests/build.gradle.kts`, and each other finding was
  fixed or suppressed where the code says why. It does not know Android's API
  levels - a replacement it suggests can be newer than Android 12, which the
  daemon runs on (`Scanner(InputStream, Charset)` is Android 14) - and the
  next check is what catches that. The jar in the APK is still built by
  `shellserver/build.sh` alone.
- **NullAway, in the same run.** What may be null in the daemon's package is
  marked `@Nullable` - the daemon's own (`shellserver/src/.../Nullable.java`),
  source only, so the jar gains that one type and nothing else - and
  [NullAway](https://github.com/uber/NullAway) fails the run on a marked value
  used before it is checked, and on null given where nothing is marked. Two
  planted dereferences both failed it (2026-10-25). What it cannot see: what
  scrcpy's files and Android's methods return is taken as never null -
  `android.jar` carries none of the platform's nullness marks (the SDK keeps
  them apart, in `annotations.zip`, for lint and the IDE) - and it trusts a
  field from its check to its use, so another thread clearing it in between
  goes unseen. The daemon runs several (the call watch, the cable watch, the
  kill watch, the acceptor): a nullable field another thread writes is read
  into a local first, or under the lock its writers hold. The four fields
  read twice in a row were each found safe (2026-10-26): `activeRecording` is
  written only under the call lock, which its reader holds (`Main.class` then,
  `Calls.LOCK` since 0.31); `Voip.policy` only under `Voip.class` (since 0.31
  `PolicyUse` holds it, read and written under its own lock); a capture's
  pumps are set once and never cleared.
- **Android API levels in the daemon.** The daemon runs from Android 12 but
  compiles against 16's `android.jar`, so a call from a newer Android builds
  fine and then crashes an older phone. `shellserver/lint` is an Android module
  that exists only so lint's `NewApi` and `InlinedApi` checks read
  `shellserver/src` at the daemon's floor (minSdk 31); nothing is built from
  it. It runs inside `./gradlew lint`, or alone with
  `./gradlew :daemon-lint:lint`. Proven on two planted calls (Android 13's
  `ByteArrayOutputStream.toString(Charset)`, 14's `Scanner(InputStream,
  Charset)`); the daemon itself had none.
- **R8's constructors.** `tools/check_r8_constructors.py`, on the release APK
  after every CI build: each class Android or a library makes by name - the
  manifest's components, androidx.startup initializers, ServiceLoader
  providers, workers, input mergers, Room databases - must be in the APK with
  the constructor it is made with. A keep rule that keeps a class but not its
  constructor fails only when the class is made, and silently in #69. It
  fails 0.25.2's code and the published 0.8 APK on WorkManager's two input
  mergers, and passes 0.25.3 (2026-10-31). One exception is listed with its
  reason: coroutines' `AndroidDispatcherFactory`, which R8 makes with a direct
  `new`.
- **R8 run again.** While the version in `gradle.properties` has no release
  with its APK - a version bump's pull request, its merge, a fix merged after
  its release failed (`tools/released.sh`, release.yml's own test) - and in a
  run started by hand, CI builds the release and runs R8 four times more on the
  same input (`:app:minifyReleaseWithR8 --rerun`), the last with
  `-Pandroid.r8.threadPoolSize=1`, since F-Droid's machine has its own number
  of cores, and fails if the APK's digest moves: it lists the entries that
  differ and uploads both APKs with their mappings (`r8-again`) to trace it
  from. One pair of builds matching proves little when R8 picks one of two
  outputs at random: R8 9.5.29 and 9.5.34 did with 1.14's code, and a pair
  built by hand had matched. If each run of such a fault is a coin toss, four
  reruns let it past one run in sixteen; at the 1-in-5 split R8 9.5.34 showed
  over five builds, one in three; and each push to the release's pull request,
  and its merge, tries again. Not once the version is released: the reruns
  took 10 of the 38 minutes #179's run took, and a fault that other code
  brings in is met at the next release's pull request, before F-Droid builds
  the tag. Shown on 9.5.29: three clean builds of 1.14's tree each failed
  within two reruns; with the kotlinx.coroutines rule, 28 R8 runs on 9.5.34
  gave one APK (2026-12-05). That rule keeps R8's fault away from one library
  and does not fix it, so the check stays.
  Locally, after `./gradlew assembleRelease`, run
  `./gradlew :app:minifyReleaseWithR8 --rerun :app:assembleRelease` and
  compare the release APK's `shasum -a 256` with the first.
- **Licence notices.** `checkLicenceNotices`, before every build: each
  library in the release runtime classpath must be named on a `Built from:`
  line of `app/src/main/assets/licenses/NOTICES.txt`, and each such line must
  name one of them. The classpath is more than R8 keeps in the APK, so the
  file may name a library the APK lacks - the safe side. That file travels in
  the APK with what each licence asks to travel with it: the NOTICE files of
  Conscrypt and of Kotlin's libraries, the BSD and MIT notices in libadb, Bouncy
  Castle's MIT notice, Kotlin's BSD notice (`kotlin.time`), the ISC, MIT and
  LGPL notices of spake2-android, and the Apache, LGPL and GPL texts beside
  it. Android's packaging drops each jar's own `META-INF/LICENSE` and
  `NOTICE`, and until 1.14 the APK held none of this. A library with no entry,
  an entry with no library, and spake2-android at another version than its
  entry names each failed it (planted, 2026-12-05). It checks names, not
  words: a new version whose NOTICE changes, or a new library inside a group
  an entry already covers (`androidx.*`), passes unread.
- **CodeQL.** `.github/workflows/codeql.yml`: GitHub's code scanning with the
  security-and-quality queries, on pushes to `main`, pull requests and weekly.
  Findings go to the Security tab. One query is off, field-masks-super-field:
  it took the static `$stable` field the Compose compiler adds to the app's
  classes for a field hidden by hand. Kotlin refuses a real one, and Error
  Prone's `HidingField` fails `:daemon-tests:errorProne` on one (both planted,
  2026-12-03). And one folder's results are left out: `libadb/`, upstream's
  code, which the build compiles since 1.14 and CodeQL so reads. Its trust
  manager and its hand-padded RSA are there on purpose (weighed in
  `libadb/lint.xml` and `libadb/PATCHES.md`), so `tools/sarif_without.py`
  takes `libadb/` out of the SARIF between the analysis and its upload, the
  folder's other results unread: the Security tab shows the app's and the
  recorder's code, as before. JemRec's patch there is held by its tests
  instead. A configuration's `paths-ignore` cannot do it where code is built
  (GitHub's docs, in the tool). The same step takes out one query's results
  about one variable: local-variable-is-never-read on `tmp0_other_with_cast`,
  which the Kotlin compiler makes for a data object's `equals()` and no source
  declares. All 13 of its alerts were that (39 to 153, the 12 before 153
  dismissed by hand), and GitHub does not mean to fix it soon
  (github/codeql#22987). The query stays on for the variables the code
  declares: in Kotlin nothing else reports one never read - Kotlin 2.4.21
  warned on neither of two planted, and lint has no such check - while Error
  Prone's `UnusedVariable` fails the daemon's check on one (both planted,
  2026-12-05). And it takes out two queries' results in the code they cannot
  judge: whitespace-contradicts-precedence in Kotlin, where the query takes the
  letters of `and`, or the `A.` of `A.B`, for spaces, and useless-null-check in
  the daemon, where NullAway asks for the checks it calls useless. All 25 and
  all 3 on main were that (2026-12-28), and until then such alerts were
  dismissed by hand, again whenever a line changed. Elsewhere both stay on;
  what goes unseen with them is in the tool.
- **The app's pure code, alone.** `./gradlew :pure-tests:test`, part of
  `./gradlew test` and so of CI, compiles the app's files listed in
  `app/pure-tests/build.gradle.kts` - those that use nothing of Android -
  with no `android.jar`, and runs their tests there. A listed file that
  reaches Android, or an app class that does, fails to compile: in the app's
  own tests `android.jar`'s stubs return defaults, so there it would pass.

Reports, not gates - run them when wanted:

- **App coverage:** `./gradlew createDebugUnitTestCoverageReport -Pcoverage`,
  then `app/build/reports/coverage/test/debug/index.html`. 67% of lines on
  2026-11-01: 80% of `ui`, 99% of the themes, 58% of `capture` (55%, 73%
  and 36% at 0.21).
- **Daemon coverage:** `./gradlew :daemon-tests:test -Pcoverage`, then
  `shellserver/tests/build/reports/jacoco/test/html`. 97% of instructions,
  89% of branches (2026-11-14).
- **Mutation testing:** `./gradlew :daemon-tests:pitest`, then
  `shellserver/tests/build/reports/pitest`. [PIT](https://pitest.org) changes
  the daemon's decision classes one small way at a time and runs the tests on
  each. 978 of the 1045 changes its tests reach fail one (94%, 2026-11-14):
  all 3 in `Closing`, which 1.0 added, all 177 in the classes 0.31 added,
  798 of 865 in the five before. At 470
  of 524 (2026-10-26) each change left was read: 41 change only what is
  logged, and 13 change nothing a call can meet or a listener hear: a bound
  the chime's loop never reaches, an equality that cannot occur, a go-ahead
  counted from 0 (which needs a ring in the first three seconds after boot),
  the whole chime's sign or its octave's phase. Some tests read records the
  Honor itself printed (`shellserver/tests/fixtures`,
  `app/src/test/resources/honor`).
- **The app's mutation testing:** `./gradlew :pure-tests:pitest`, then
  `app/pure-tests/build/reports/pitest`: PIT over the pure module's files
  (the gate above). 272 of the 277 changes its tests reach fail one
  (2026-11-14; the one in `Formats`, which 1.0 added, among them; 271 of 276
  on 2026-11-06; 254 of 259 before 0.29 added the trashed names, all 17 of whose
  changes fail one; 218 of 223 before 0.28 added the lifecycle's tables, all 36
  of whose changes fail one; 119 of 123 before 0.27 added the saver's and
  the call service's decisions). The five left change nothing: frame lengths at Opus
  config 12, which SILK and hybrid give alike; two `setTimeZone` calls on
  formatters built in that zone already; and two shortcuts inside the
  standard library, inlined: a bound in `trim` (`AudioStream`) and `none`'s
  "is it a collection" (`StandDown`), which a list always is. 17 more are not
  reached, nearly all in `SystemProperty`, which runs `getprop`. The Kotlin
  compiler's own null checks, `hashCode`, and data classes' `copy` and
  `componentN` are left out (`--avoidCallsTo`, `--excludedMethods`): they
  were 9 of the first run's 26 survivors - six null checks removed, three
  hashes changed that still agreed with `equals` - and no test could tell
  any of them.

None of these checks changes what ships but NullAway, whose `Nullable` - a
type the daemon's sources now use - is one more class in the daemon jar.
Built with the rest in place, the release APK and the daemon jar were
byte-for-byte those of `main` (2026-10-25).

## Releases

To release, bump the version in a pull request and merge it. Nobody types a
tag:

    # gradle.properties: jemrecVersionName=0.9, jemrecVersionCode=900
    # fastlane/metadata/android/en-US/changelogs/900.txt: what changed, 500 characters at most
    # ...merged to main as a PR, like everything else; main takes no direct push

The version lives in `gradle.properties` and nowhere else, because that is
where F-Droid's update checker reads it at each tag. When a merge to main
changes that file to a version not yet released, the release workflow:

- refuses a `versionCode` that is not `MAJOR*10000 + MINOR*100 + PATCH`;
- refuses a release with no changelog;
- waits, up to an hour, for the build workflow's run on that same commit, and
  refuses unless it passed - every test, Error Prone and lint (`checked`);
  main's runs are never cancelled by a later merge, so that run is there to
  wait for;
- builds a release APK signed with the project key held in repository secrets;
- refuses to publish anything `apksigner` cannot verify, or signed by any
  other key than the one whose SHA-256 the README and the site publish;
- tags that same merge commit and attaches `jemrec-0.9.apk` to the release.

F-Droid takes it from there without being asked: its update checker reads
`gradle.properties` at each new tag, adds a build entry, and publishes once its
own build of that commit matches the APK attached here. Which means a release's
APK has to stay on the releases page until F-Droid has built that version —
delete it sooner and the check has nothing to compare against.

The tag has to point at a commit **on main**, because that commit is what
F-Droid builds and what the APK's own version-control stamp names. Tags used to
be pushed by hand, and that went wrong twice:

- One went up with a push of main that was refused, so it pointed at a commit
  nothing else could see.
- One was pushed before the bump's pull request had merged, so it pointed at
  the previous version.

A tag made from main's own merge can be neither.

A tag pushed by hand still builds, for a re-run or an emergency. It is refused
unless it is on main and `gradle.properties` at its commit says the same
version. A tag pushed too early, whose commit says an older version, does not
block the release: the merge that brings that version moves the tag onto
itself and says so in a warning. A tag of a version already released with its
APK builds and uploads nothing, and says so (1.16.1): a fix needs a version of
its own. The APK on the page is the one F-Droid's build was matched against,
and nothing should replace it; and CI does not run R8 again for a version
already released, so one built over it would have had R8 run once. Before, a
tag pushed by hand was built and uploaded over it. GitHub's web UI starts two
runs for one release, and the second finds the first's APK: that run ends
green, its notice saying why. The upload makes no second release for one
version (1.16.1): a draft made by hand under the tag, or a release under the
other spelling (v1.16 for 1.16), stops it with an error naming which, as
does any answer from `gh` but "release not found". A merge whose
`gradle.properties` has no version stops in `decide`, saying so.
`tools/tests/test_release_steps.py` runs these steps' own shell against a
stand-in `gh`.

Whether a version is released is `tools/released.sh`: 0, a published
release under its tag, spelled either way (1.16 or v1.16), with its APK; 1,
none, a draft, or one without its APK; 3, GitHub could not tell -
not reached, a token refused, a server error - with what `gh` said (1.16.1;
before, any of those read as not released). The release's `decide` fails on
3, as it cannot know whether it would build over a release; build.yml's R8
reruns run on it, with a warning, as more checking is the safe side.

The signing key is the thing that makes an upgrade possible: an APK signed with
a different certificate cannot install over an earlier one, whatever its version
number. It lives outside this repository and always has — see `.gitignore`,
which has refused signing material since before any existed.

**The build is reproducible**, and that is what lets F-Droid carry the same
key: F-Droid builds each tag on its own machine, checks the result against the
APK on the release page byte for byte, and publishes the release APK, signed
here, when they match. Four things used to differ, the first three found by
building a tag on a second machine and diffing against the release: the daemon
jar's `zip` step stamped in the build's wall-clock time (`d8` now writes the
jar, with the epoch); AGP stripped the native libraries only where an NDK
happened to be installed (they are now packaged as shipped); and `javac` 17
and 21 do not agree on the daemon's bytecode (the major is now pinned and
checked). The fourth was R8 itself, found in 1.14 when a copy of the tree,
built from nothing, did not match the tree's own build: its argument
propagation typed a kotlinx.coroutines parameter one of two ways at random (R8
9.5.29, and 9.5.34 too). That library's members are now kept as written - not
inlined, no argument types propagated into them - which keeps R8's fault away
from them without fixing it (`app/proguard-rules.pro` says why), and CI runs
R8 four times more while a version has no release yet, and fails if the APK
changes.
