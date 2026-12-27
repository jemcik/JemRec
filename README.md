<div align="center">

<img src="docs/icon.png" width="112" alt="JemRec">

# JemRec

**A call recorder for unrooted Android — phone and messenger calls.**

Both sides of the call. No root, no computer, no second app —<br>
the phone sets itself up.

<a href="https://f-droid.org/packages/com.jemcik.jemrec/"><img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" height="72"></a>

[**Website**](https://jemcik.github.io/JemRec/) · [Manual](https://jemcik.github.io/JemRec/setup.html) · [Releases](https://github.com/jemcik/JemRec/releases) · [Privacy policy](https://jemcik.github.io/JemRec/privacy-policy.html) · [Support](#support-jemrec)

[![F-Droid](https://img.shields.io/f-droid/v/com.jemcik.jemrec)](https://f-droid.org/packages/com.jemcik.jemrec/)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)
[![Android](https://img.shields.io/badge/Android-12%2B%20(API%2031)-3DDC84)](#phones-and-android-versions)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4)](https://developer.android.com/jetpack/compose)
[![Tests](https://img.shields.io/badge/tests-4497-success)](docs/DEVELOPMENT.md#tests)

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/memo/home-dark.png"><img src="docs/screenshots/memo/home.png" width="26%" alt="Memo: the recordings list"></picture>
<picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/deck/home-dark.png"><img src="docs/screenshots/deck/home.png" width="26%" alt="Deck: the recordings list"></picture>
<picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/multitrack/home-dark.png"><img src="docs/screenshots/multitrack/home.png" width="26%" alt="Multitrack: the recordings list"></picture>

<sub>Three looks - <b>Memo</b>, <b>Deck</b> and <b>Multitrack</b> - each light, dark or as the phone, in Settings → Theme.</sub>

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/memo/calls-dark.png"><img src="docs/screenshots/memo/calls.png" width="19%" alt="The calls tab"></picture>
<picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/memo/settings-dark.png"><img src="docs/screenshots/memo/settings.png" width="19%" alt="Settings"></picture>
<picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/memo/answering-dark.png"><img src="docs/screenshots/memo/answering.png" width="19%" alt="The answering machine"></picture>
<picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/memo/whenoff-dark.png"><img src="docs/screenshots/memo/whenoff.png" width="19%" alt="When JemRec is off: what else goes off with it, for banking apps"></picture>

<sub>The people in these screenshots do not exist: a screenshot of a call recorder is a screenshot of someone's calls, so the debug build invents them. Everything else is real.</sub>

</div>

## Why JemRec

- **Both sides of every call.** Phone calls, and WhatsApp, Telegram, Viber and
  Google Meet calls on Android 14 or newer.
- **No root, no computer, no second app.** The phone pairs with its own
  Wireless debugging and sets itself up in a few minutes - once, if you let
  JemRec keep the pairing.
- **Nothing leaves your phone.** No account, no cloud, no analytics. The only
  network JemRec uses is the phone talking to itself.
- **It tells you when something is wrong.** A recording that came out silent,
  a recorder that is down, a call that went by unrecorded - each gets a
  notification, so you do not find out on the day you need the call.
- **Your rules.** Record every call or be asked first, record only some people's
  calls, and let old or very short recordings clear themselves away.
- **Free, open and verifiable.** Apache-2.0, and F-Droid rebuilds every release
  from this source and checks it matches, byte for byte.

## Get started

1. **Install it** from [F-Droid](https://f-droid.org/packages/com.jemcik.jemrec/),
   or download the APK from [Releases](https://github.com/jemcik/JemRec/releases).
2. **Follow the setup.** JemRec walks you through it and watches for each step:
   two questions (whether to hide Android's debugging notification, and
   whether to keep JemRec paired), Developer options, USB and Wireless
   debugging (no cable needed), and pairing - the phone pairs with itself.
   Type the six-digit code into JemRec's *notification*, not the app: leaving
   Settings closes the code window. Kept paired, that is once: the pairing
   survives restarts; otherwise Android forgets it after 7 days, and JemRec
   asks you to pair again when the recorder next starts. OPPO, OnePlus and realme phones on their
   own systems (ColorOS, OxygenOS, realme UI) need one more switch in
   Developer options, *Disable system optimization* (*Disable permission
   monitoring* on older ones); setup names it.
3. **Let it keep running:** on phones that stop apps in the background
   (Honor, Huawei, Xiaomi, Samsung and others), setup asks you to allow JemRec
   in the phone's own screen for it, and tells you what to tap there. If the
   phone stops JemRec anyway, or holds it back while it restarts the recorder,
   a notification says so - though maybe not where it holds JemRec back
   longer than the few minutes Android gives that restart after a cable or
   USB change (three at least); from Android 14 Android may then close
   JemRec, untold.
   The same screen is in Settings → *Survive a restart*.

<a href="https://www.youtube.com/watch?v=rt25pZd8R9M"><img src="docs/video/setup.jpg" alt="The setup video: the pairing code, in step 4" width="560"></a>

**Prefer to watch?** The whole setup, start to finish, in 2:22
[on YouTube](https://www.youtube.com/watch?v=rt25pZd8R9M), filmed on an Honor
Magic 8 Pro.

Then run **Settings → Diagnostics → Self-test**. It answers, in about a second,
whether your phone hands over both sides of a call.

The full manual, with what to do when a step misbehaves:
[on the web](https://jemcik.github.io/JemRec/setup.html) or
[in this repository](docs/SETUP.md).

<details>
<summary><b>Trouble installing?</b> Play Protect, sideloading, and checking the APK</summary>

<br>

**F-Droid is the easy way:** install the F-Droid client, search for JemRec, and
updates arrive like any other app's. F-Droid is an installer the phone already
trusts once you have allowed it, so nothing below applies.

**The APK from Releases** asks whether to allow installing from your browser or
file manager; that is the sideload prompt. The two are the same file: F-Droid
builds each tag on their own machine, checks the result against the APK here
byte for byte, and publishes **this** project's signed APK rather than one of
their own - so whichever way you installed, the other can update it in place,
with no uninstall and no pairing again. Verified on 0.8: what F-Droid serves is
byte-identical to `jemrec-0.8.apk` on the releases page, down to the signature.

**Play Protect may get in the way, and what it takes differs by phone.** It
warns about apps it has not seen before, which is every app that is not on
Play, so this is not a judgement about JemRec. Three phones, three outcomes:

| Phone | What happened |
| --- | --- |
| Honor Magic 8 Pro | Installed with no complaint. |
| Galaxy S20 | Refused. Turning Play Protect off long enough to install, then back on, worked. It is in the Play Store under your profile picture → Play Protect → Settings. |
| LineageOS | Refused from the browser. Opening the same file from the **Files** app installed it. Each app that can install needs *Install unknown apps* granted to it separately, and not every one of them is allowed to. |

**To check what you downloaded** rather than trust it: every release is signed
with the same certificate, and the release workflow prints its digest on each
run:

    apksigner verify --print-certs jemrec-0.8.apk
    SHA-256: 50aeab3630f0198ea3845db51413b1ad29582f78240fa2df6fe55ba8537afdf8

</details>

<details>
<summary><b>Why "start by itself" matters</b> after a restart</summary>

<br>

A reboot kills the recorder, and building it again takes a few seconds of
Wi-Fi. With auto-start allowed (on an Honor: Settings → Battery → App launch →
JemRec → *Manage manually*, with *Auto-launch* on), the recorder was back
**ten seconds** after Wi-Fi came on, with the app never opened. Without it,
the phone declined to start the app at boot and nothing came back by itself -
**opening JemRec once** had it recording sixteen seconds later. That is the
fallback, and it always works.

On MagicOS 11 a restart can leave Wireless debugging switched on without
starting it. Since 0.25.1 JemRec sees that and switches it off and on itself:
recording again **eleven seconds** after its first try, which came as the
phone was unlocked, with the app never opened. Since 1.5 Wireless debugging is
off before a restart, unless you had it on, and switching it on starts it: on
the same phone, restarted with it off, the recorder was up 10.4 seconds after
JemRec's Wi-Fi try, about 13 after its first, nothing tapped.

Wi-Fi is needed to *rebuild* the recorder, never to use it. Once it is up,
recording carries on with Wi-Fi off, on mobile data, anywhere. The measurements
are in [How JemRec works](docs/ARCHITECTURE.md#after-a-restart).

Android's own Battery setting for an app can hold JemRec back on any phone.
Set to *Restricted*, Android lets nothing of JemRec's run in the background:
none of its jobs runs there, so a recorder that stops may stay stopped until
something starts JemRec - you opening it, or Android for a reason of its own.
With exact call tracking off, a call is saved only when you next open JemRec,
and in Ask first it is not recorded at all; a messenger's call most likely so
with it on too. Auto-delete and the trash's 30 days wait for it as well.
JemRec says so, on its home screen and once in a notification, with a button
to App info, where it is changed.

</details>

> [!IMPORTANT]
> **Recording calls is your responsibility.** Consent law differs by country and
> sometimes by state: one party, all parties, or a spoken notice. JemRec records
> what you tell it to and warns nobody on your behalf.

## What you can do

<a href="https://www.youtube.com/watch?v=v5JV6KUUj_I"><img src="docs/video/features.jpg" alt="The features video: JemRec's screens on a pocket recorder" width="560"></a>

**Prefer to watch?** What it does, in 1:51
[on YouTube](https://www.youtube.com/watch?v=v5JV6KUUj_I), on the app's own
screens.

| | |
| --- | --- |
| **Record every call, or be asked** | Automatic mode records every call you have not left out; ask-first records nothing until you tap Record - in a notification, or on a button over the call's screen that stays until you answer it or the call ends. About 12 MB an hour, or smaller or larger in Settings → Saving → Quality; a call that comes in quiet is saved louder. A Quick Settings tile turns recording on and off, and a long press on it opens JemRec. → [more](docs/ARCHITECTURE.md#recording-and-being-asked) |
| **Start at the answer** | Exact call tracking cuts the ringing, skips calls nobody answered, and splits call waiting into one recording per call. → [more](docs/ARCHITECTURE.md#exact-call-tracking) |
| **Record only the calls you want** | All your contacts, all but some, only some, or none - and other numbers on their own switch. → [more](docs/ARCHITECTURE.md#whose-calls-to-record) |
| **Messenger calls** | WhatsApp, Telegram, Viber, and Google Meet calls and meetings, both sides, each switched on separately, with the caller's name from the app's notification. Android 14+. Your phone records phone calls itself? Switch *Phone calls* off, and JemRec records only these. → [more](docs/ARCHITECTURE.md#messenger-calls) |
| **See every call** | The Calls tab is your call log, each call with its recording - or, if there is none, why. Search either list, or narrow it with a tap. Each part of a call recorded in parts says which it is: Part 1 of 2. → [more](docs/ARCHITECTURE.md#the-calls-tab) |
| **Name files your way** | By date and time, with the caller, with the phone number for a program that sorts them, or the way Honor's Phone app plays them from its call history. → [more](docs/ARCHITECTURE.md#file-names) |
| **Play, keep, clean up** | A call plays as its waveform, to see where people talk, with both sides in both ears - one earbud is enough - and plays on with the screen off, under the phone's media controls; held to your ear, it moves to the earpiece and the screen goes dark, as in a call. A keep mark, a 30-day Recently deleted, and auto-delete for old or very short ones. → [more](docs/ARCHITECTURE.md#playing-in-the-background) |
| **Hear about problems** | A notification after each call, which also says when its recording came out silent, stopped early or is in parts, and when one saved long after its call came out silent; and one when the recorder is down, a call went unrecorded or was saved away from your folder, the phone stopped JemRec or held it back in the background, or JemRec is still off an hour after you turned it off. The home screen says so while JemRec's notifications are off, its battery use is Restricted, its folder is out of reach, or a screen lock would stop the recorder - that one fixed with a tap. A call that came out wrong? *Copy a report* in Diagnostics says how it was recorded, for an issue on GitHub. → [more](docs/ARCHITECTURE.md#after-the-call-and-when-something-is-wrong) |
| **Answering machine** | Off until you switch it on. Answers a phone call you have not taken after 5 to 30 seconds - after two rings when Do Not Disturb would silence the caller, and at once, if you choose, for numbers that are neither in your contacts nor ones you have called - plays your greeting, recorded in JemRec or an audio file of yours, and keeps the message; a caller you left out of recording, it does not answer. Take the call or hang up from its notification while they speak. Unless you do, a call it took is a missed call in your phone's call log, and when a caller hangs up during the greeting without a word, you get a missed-call notification. It stands down for a day after you call an emergency number. A test call tells you whether it works on your phone. → [more](docs/ARCHITECTURE.md#the-answering-machine) |
| **Open your banking app** | Some banking apps won't open while Developer options or debugging is on. Turning JemRec off can hide Developer options too, or switch all debugging off; turning it on puts back what it switched off - away from Wi-Fi too, with *Start without Wi-Fi*. Still off an hour later, a notification says so, with a button to turn it on. Settings → When JemRec is off. → [more](docs/ARCHITECTURE.md#off-and-debugging-with-it) |
| **Take your settings along** | *Export settings* saves your choices to a small file, and *Import settings* takes them from one, on a new phone or after a reinstall, once you have seen what it would change. The people chosen in *Whose calls to record* go by phone number. Your recordings, the greeting, the answering machine's own switch and what Android asks you about on each phone stay behind: after an import JemRec lists what is left to do. → [more](docs/ARCHITECTURE.md#settings-to-a-file-and-back) |
| **Three looks** | Memo, calm and simple; Deck, a pocket recorder with an LCD and a REC key; Multitrack, a sound editor with a colour for each caller. Each light, dark or as the phone, in Settings → Theme. → [more](docs/ARCHITECTURE.md#three-looks) |
| **Twelve languages** | English, Spanish, Portuguese (Brazil), Italian, German, French, Turkish, Ukrainian, Hindi, Indonesian, Simplified Chinese and Japanese: your phone's language if JemRec has it, or one of its own on Android 13+ (Settings → *Language*), with Android's menus by the names your phone gives them (in English by Android's own). → [more](docs/ARCHITECTURE.md#the-language) |

Recordings are Opus files in the phone's standard `Recordings/JemRec` folder,
where any file manager or music app can open them - or in a folder you choose.

## How it works

Android's `voice-call` audio source carries both sides of a call, but only
system-level identities may read it - and the one an ADB session runs as, the
**shell**, is among them. Getting a shell normally takes a computer, root, or a
helper app like Shizuku. JemRec makes the phone its own computer:

```mermaid
flowchart LR
    subgraph phone["Your phone - nothing leaves it"]
        direction LR
        app["JemRec app"]
        adb["Wireless debugging<br/>(adbd)"]
        rec["Recorder<br/>runs as the shell"]
        file[("Recording<br/>Opus file")]
        app -- "① pairs over 127.0.0.1" --> adb
        adb -- "② starts it" --> rec
        rec -- "③ records both sides" --> file
        app -- "④ collects it,<br/>authenticated" --> rec
    end
```

1. **The app pairs with the phone's own Wireless debugging** - the same pairing
   a laptop does, with both ends on the same handset.
2. **For a few seconds, it uses that session to start a small recorder** that
   runs as the shell, then closes it, and the recorder switches Wireless
   debugging off again. The recorder outlives both.
3. **The recorder watches the calls and writes each one to a file** itself, so
   a phone that freezes background apps cannot cut a recording short.
4. **The app collects the finished file** over a socket on which the recorder
   and the app each prove who they are.

Wi-Fi is needed only to start the recorder - after a reboot, say - never to
record. **[The full design, and the measurements behind each decision →](docs/ARCHITECTURE.md)**

## Phones and Android versions

| | Phone calls | Messenger calls |
| --- | :---: | :---: |
| **Android 12 and 13** | ✓ | — Android does not allow it |
| **Android 14 and newer** | ✓ | ✓ WhatsApp, Telegram, Viber, Google Meet |

Signal, imo, Messenger, Google Voice, Zoom, WeChat, Jitsi Meet and Microsoft
Teams calls are recorded on Android 14 and newer too (see the FAQ).
Developer options and Wireless debugging are on every Android phone, though the
menu they live in differs by make; JemRec names the right path for yours.
OPPO, OnePlus and realme phones on their own systems (ColorOS, OxygenOS,
realme UI) need one more switch there, and setup names that too.

**Both sides of the call** have been recorded on six phones, across three very
different Android builds:

| Phone | Build |
| --- | --- |
| Honor Magic 8 Pro (BKQ-N49) | MagicOS 10 and 11, Android 16 and 17 — the phone it was developed on |
| Samsung Galaxy S20 | One UI |
| Samsung Galaxy S23 | One UI, Android 16 and 17 — over Wi-Fi Calling too, which it carries like a messenger call |
| Samsung Galaxy M34 | One UI 8.5, Android 16 — over Wi-Fi Calling too, since 0.24, as its owner reported |
| Samsung Galaxy A17 | One UI 8.5, Android 16 — as its owner reported |
| OnePlus | LineageOS 23 |

Six is not a compatibility list. The one thing nobody can promise for a phone
they have not held is its audio hardware: some hand over both sides of the call,
some one, some silence. The **Self-test** shows in about a second that the
recorder can open the call's audio over the same path a call takes; one short
call, played back, shows whether both sides came through. If only your voice
did, switch on Settings → Troubleshooting → *Phone calls in mono* and try
another: on some phones that brought the other person back.

**The answering machine** has been tried on two phones by us: the Honor, on 2G
calls (its carrier would not register it for VoLTE), and a Galaxy S23 over VoLTE
and Wi-Fi Calling; and by a user on a Redmi Note 10T, where it works with
*Phone calls in mono* on: callers heard the greeting, and the messages hold
their voice. In stereo the same phone recorded a call answered by hand with both
voices, but its answering machine did not work. Whether a phone carries a greeting to the caller is up to
its audio hardware too - Android's own answer was wrong on the
Honor - so the answering machine's settings hold its own checks and a test call.
A test call plays a short tone, your greeting and, unless you switched it off, a
beep: ask the caller to say a few words after that beep, not after the tone at
the start - or, with the beep off, once your greeting ends. If the
recording stops, or nothing of them reaches it, the test says so and names
*Phone calls in mono* to try.

## Privacy and permissions

- **No microphone permission.** The app never records; the recorder does the
  capturing - calls, and your answering-machine greeting.
- **Nothing leaves the phone**, and nothing is collected about you. *Copy a
  report* in Diagnostics puts how the last call was recorded on the clipboard,
  with no number, name or sound in it, only when you tap it; in setup it puts
  how JemRec's last connects to the phone went, ports and Android's own words
  only. *Export settings* saves your choices to a file where you choose, only
  when you tap it - with the phone numbers of the people chosen in *Whose calls
  to record*, if there are any. *Newest version* in Settings opens GitHub in
  your browser when you tap it; JemRec itself asks no server anything.
- **Calls and contacts only if you allow them** - to name callers, record or
  leave out calls by who they are with, answer strangers at once if you choose
  that, notice a call that went unrecorded, and take the people you chose to
  another phone in a settings file. Everything else works without them.
- **Your call log is changed in one way only**: a call the answering machine
  took, unless you took it over or hung up, is marked missed, as it would be
  had the phone rung out. The recorder does it, as the shell, whether or not
  you let JemRec read the call log: to find that call it reads the times,
  types and lengths of the calls around it, no names or numbers. JemRec does
  not ask for permission to write the call log. → [A call you did not take](docs/ARCHITECTURE.md#a-call-you-did-not-take-is-a-missed-call)
- **No caller on the lock screen.** While a recording plays, the phone's media
  controls name the caller only once it is unlocked; locked, they say *Call
  recording*.
- **USB debugging stays on while JemRec is on**, because the recorder needs
  it; **Wireless debugging only for the seconds JemRec takes to start the
  recorder**, unless you switch it on yourself. While JemRec is off, they can
  go too (Settings → When JemRec is off). While USB debugging is on, a computer
  you have authorised before can connect over a cable; while Wireless debugging
  is on, one you have paired with the phone can connect over the same Wi-Fi;
  an unpaired one cannot. Now and then, check *Wireless debugging →
  Paired devices* and remove anything you do not recognise. With *Keep JemRec
  paired*, which setup asks about, Android forgets no pairing - a computer's
  you allowed over a cable neither - until you turn it off in Settings; Start
  fresh and uninstalling put Android's timeout back - the recorder does it,
  so only while it runs. With *Start
  without Wi-Fi* on, its debugging port is open as well, to every network the
  phone joins, and announced there by the phone's serial number: a computer
  that reaches it, or an app on the phone, can ask to debug the phone, and the
  phone asks you - allow only one you expect.
  → [What stays switched on](docs/ARCHITECTURE.md#what-stays-switched-on)
- **Developer options' Default USB configuration** changes only when you tap
  *Set to No data transfer*, and JemRec never sets it back.

<details>
<summary><b>Every permission, and why</b></summary>

<br>

In the order F-Droid's listing page shows them, because a permission a call
recorder does not explain is one its user has to guess at:

| Permission | Why |
| --- | --- |
| `INTERNET` | Not about the internet: Android requires it for any TCP socket, including one to `127.0.0.1`. |
| `ACCESS_NETWORK_STATE` | To tell whether there is Wi-Fi to rebuild the recorder over, instead of trying and failing - and for the background checks to ask Android for a network to run with (from Android 14 a job that asks for one needs it). |
| `WRITE_SECURE_SETTINGS` | Granted by the app to itself over its own ADB session. Nothing but a shell can grant it, so no user can be talked into it. It lets JemRec switch Wireless debugging on for each start of the recorder, USB debugging back on when the phone turns it off, and debugging off with JemRec when you ask it to. |
| `POST_NOTIFICATIONS` | The recording notice, the notice after a call, of a message taken or of a caller who hung up at the greeting, the ask-first prompt, the pairing code box, and alerts such as a call not recorded or JemRec left off. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | To stay alive while a call is being recorded and while the finished file is collected; while the recorder is restarted after a computer's cable comes out; and for the seconds it takes to warn that the phone stopped JemRec in the background. `SPECIAL_USE` is the honest type: the microphone type would need a microphone permission this app does not hold. |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | To play a recording on with the screen off, under the phone's media controls. It plays; it never records. |
| `RECEIVE_BOOT_COMPLETED` | A reboot kills the recorder; this is what arms the job that rebuilds it. |
| `READ_MEDIA_AUDIO` | To list recordings made before a reinstall. Refusing it only hides those. |
| `READ_EXTERNAL_STORAGE` | Android 12 only, which has no `READ_MEDIA_AUDIO`: the same, to list recordings made before a reinstall. It covers photos and videos too; JemRec reads only its own folder. Refusing it only hides those. |
| `READ_CALL_LOG`, `READ_CONTACTS` | Optional. The only way to know who a call was with: to label a recording, to name a file after the caller or their number, to record or leave out a call by who it was with, to tell the answering machine a stranger from someone you know, to put the numbers of the people you chose in a settings file and find them from one, and, for the call log, to notice a call that went unrecorded. |
| `MANAGE_ONGOING_CALLS` | For exact call tracking. Not one an app can ask for: the daemon allows it, as the shell, while the switch is on. Android then tells JemRec when each call is answered and ends. Tracking acts on a call in one case only: it hangs up the answering machine's call if the recorder is lost mid-message. The machine's answering is the recorder's, as the shell. Android also shows it other apps' calls that go through its call service, as WhatsApp's and Meet's do; from Android 14 it counts them for the recorder, to know whether one holds the phone's audio, and keeps nothing of them. |
| `USE_FULL_SCREEN_INTENT` | Keeps Ask first's question on screen during a call until you answer it, on phones that show pop-ups as Android does; without it, a minute. Given at install; if you turn it off in Android's settings, the question still waits in the shade, and in Ask first home says what it costs. Not used while the button over calls asks. |
| `SYSTEM_ALERT_WINDOW` | For Ask first's *Record button over calls*, and nothing else is drawn with it. Not held until you switch the button on: the recorder then allows it, as the shell, or Android's own page does (*Display over other apps*); switched off, the recorder takes it back, and where none is running JemRec says it is still allowed. |
| `VIBRATE` | So Ask first's question can be felt in a phone call, where Android drops every notification's own vibration - only if its notification vibrates in Android's settings. Given at install. |
| `WAKE_LOCK` | So the keep-alive job can finish its few seconds of work, and so a phone with its screen off stays awake while it brings the recorder back after a USB cable, until it is back or left to the keep-alive, 75 minutes at most. WorkManager declares it too. And for the lock a phone app holds in a call, which darkens the screen while you hold the phone to your ear to listen to a recording; the proximity sensor it goes by needs no permission, and is read only while JemRec plays a recording on its screen, while a call holds one back, and, once the phone is at your ear, until you take it down. |

What is left out, and why, is in
[How JemRec works](docs/ARCHITECTURE.md#what-it-does-not-ask-for).

</details>

## FAQ

<details>
<summary><b>Does it really record both sides?</b></summary>

<br>

Yes, where the phone's audio hardware hands both sides over - which it did on
every phone above. One short call, played back, tells you for yours. In a
messenger call each side has a channel of its own, you on the left and the
other person on the right; a phone call has them so where the phone keeps the
two apart, as the Honor does, and on others - a Pixel, by one report - both
channels carry the same mix. On speakerphone, a messenger call's other person
is heard on your side too: your side is the microphone, without the call app's
echo cancellation. Where the phone gives your side quietly, as a POCO F1 did
([#198](https://github.com/jemcik/JemRec/issues/198)), JemRec raises it, by up
to 18 dB, also where you talk over the other person, wherever your voice can be
told from theirs. Where the other person is much louder than your voice, raised
or not, it brings them down toward it, by up to 18 dB, never more than 6 dB
under the level a quiet voice is raised to. On speakerphone, the other
person's voice coming back into your microphone within about a sixth of a
second of their side, as on the phones measured, is brought down well under
their own side once they have talked a few seconds; much later than that it is
left about as it came. Where it comes back late enough to be heard as an echo,
as at the earpiece of the phone measured, their side is moved to land on it
once they have talked for up to about 15 seconds, so they are heard once. In a
phone call the phone records with the two sides apart, as the Honor does, your
voice is raised and the other person brought toward it the same way; where both
channels carry one mix, nothing can be. And a recording that comes in quiet is
made louder, toward the loudness recommended for speech (-18 LUFS), by up to
15 dB, never so far that its peaks pass just under full scale, also with both
sides in both ears, and holding back where its noise would pass a faint hiss;
one that comes in loud enough throughout is left as it is.
*Copy a report* says by how much.

A phone call that comes out with only your voice may come out whole with
Settings → Troubleshooting → *Phone calls in mono* switched on: then JemRec
asks the phone for the call in mono, as BCR and ShizuCallRecorder do. On a
OnePlus and a Galaxy, ShizuCallRecorder's users got both sides that way where
stereo had lost the other person. Other phones are the other way round, so it is
off unless you turn it on, and the Honor's two sides apart become one channel
with it. A call that still comes out with one side - over Wi-Fi Calling, say -
is worth an issue on GitHub: tap *Copy a report* in Diagnostics right after it
and paste that in.

Played in JemRec, both sides are in both ears, so one earbud hears the whole
call; Settings → Playing → *Both sides in both ears* switched off plays each
side in its own ear, as recorded. The file keeps them apart either way.

</details>

<details>
<summary><b>Does it record Google Meet?</b></summary>

<br>

Yes, calls and meetings, both sides, on Android 14 or newer - once you switch
Google Meet on under *Messenger calls*. Like the messengers, it is off until
you do. Meet puts its calls through Android's own call service, and up to 0.21
JemRec took them for phone calls and recorded every one, meetings included.
Now a call is a phone call only when Android says the phone itself is in one.

</details>

<details>
<summary><b>Does it record imo, Messenger, Google Voice, Zoom, WeChat, Jitsi Meet or Microsoft Teams?</b></summary>

<br>

On Android 14 or newer each has a switch under *Messenger calls*, off until
you turn it on - imo with its HD and Lite builds too. Their users asked for
them: Jitsi Meet and Microsoft Teams came in 1.17, the others in 1.12. Both
sides are recorded, with the caller's name if you let JemRec read the app's
call notification. Jitsi Meet's recordings
carry no name: its notification says only that there is a meeting. An app that
is only in a work profile has no switch: Android does not show it to JemRec.

Where an app's code shows a way a recording can fail, Settings says so under
its switch: imo may play a call over Bluetooth headphones as media sound,
which is not recorded; Zoom may not be recorded with *Original sound for
musicians* on; and after WeChat shares the phone's sound, in a live stream or
a screen share, only your side is recorded until the phone restarts. If a call
in an app you switched on is not recorded, *Copy a report* in Diagnostics says
why - paste it into an issue on GitHub.

</details>

<details>
<summary><b>Does it record Molly, Forkgram or another fork of a messenger?</b></summary>

<br>

No. *Messenger calls* has only each app's own builds, from the people who make
it, and no forks or other unofficial builds. Telegram alone has many forks,
and each would need an entry of its own in JemRec. A fork can also change, in
any release, what JemRec relies on: the call notification it reads the
caller's name from, and whether the app lets its call audio be recorded. The
apps' own builds are recognised outside the Play Store too: Signal's APK from
signal.org, Telegram's from telegram.org. More in
[discussion #96](https://github.com/jemcik/JemRec/discussions/96).

</details>

<details>
<summary><b>My phone already records phone calls. Can JemRec record only messenger calls?</b></summary>

<br>

Yes, since 1.24, on Android 14 or later, where messenger calls can be recorded:
switch *Phone calls* off in Settings. JemRec then leaves phone calls alone - no
recording, no question, no notification - and still records the messengers you
switched on, or asks about them, as you set it. The Calls tab says *Phone calls
off* beside a phone call it left alone, and the header says that only messenger
calls are recorded. The answering machine has its own switch, and goes on
answering; a call you take from it is not recorded from there on.

It also keeps two recorders off one call, where either may lose a side or its
sound - but for a call the answering machine takes. JemRec has not been tried
beside a phone's own recorder.

</details>

<details>
<summary><b>Will callers hear my greeting?</b></summary>

<br>

On the two phones we have tried it on, yes, and on a user's Redmi Note 10T with
*Phone calls in mono* on. No app can play sound into a
call, so the recorder does it as the shell: on the Honor, and on a Galaxy S23
over VoLTE, through an output Android calls *in-call music*; on that S23 over
Wi-Fi Calling through Android's call-screening route, picked for each call by
the way it goes. Not every phone has either. Before you switch the answering machine on,
its *Checks* tell you in a second whether yours does, and a *Test call*
settles it for that kind of call: 2G, VoLTE and Wi-Fi Calling differ. If its
recording stops, or nothing of the caller reaches it after your greeting, the test
says so and names *Phone calls in mono* to try. Your
microphone is muted while the greeting plays and the message is left, so the
caller hears your greeting and nothing of your room.

</details>

<details>
<summary><b>Can the greeting be an audio file?</b></summary>

<br>

Yes, since 1.22: in *Answering machine*, tap *Use an audio file* and choose an MP3,
WAV, OGG or M4A from your phone, 30 seconds at most. JemRec makes a greeting of it,
at the level of a recorded one, and keeps that copy, so you can delete the file. Over a
phone call music sounds thin, because calls carry little above a voice. *Beep after your greeting* switches the beep off, if your
greeting already says when to speak.

</details>

<details>
<summary><b>Can unknown callers go straight to the answering machine?</b></summary>

<br>

Yes, since 1.20: in *Answering machine*, set *Numbers not in your contacts* to
*At once*. Your phone may still ring for a moment, because JemRec is told of a call
only as it starts to ring. Contacts ring as usual, and so do numbers you have called
from this phone, while your call log still shows the call; hidden numbers count as
unknown. JemRec needs your call log and contacts for this, and when it cannot tell who
is calling, the phone rings as it does for everyone. Spam callers get your greeting
too, and then know that the number is in use.

</details>

<details>
<summary><b>Will I know someone called if they hang up during the greeting?</b></summary>

<br>

Yes. Since 1.16 JemRec posts *Missed call*, with *Call back* when the
number is known, on its own *Missed calls* channel, with a sound and the
light on, if your phone has one. And every call the answering machine took
that you did not take over, message or not, is a missed call in your
phone's call log, as it would be had the phone rung out: your dialer lists
it with your other missed calls. A call you took over or hung up yourself,
a test call, and one that lasted under a second stay answered. JemRec's
Calls tab still says what came of each one: its message, **Hung up during
the greeting**, **You hung up at the greeting** or **Greeting could not
play**.

</details>

<details>
<summary><b>Ask first's question goes before I can tap it</b></summary>

<br>

How long a pop-up stays is the phone's: Android itself keeps this one until you
answer it, but some phones show pop-ups in a way of their own - a Galaxy on One
UI's *Brief* pop-up style may take it away in seconds. Switch on Settings →
Recording → *Record button over calls*: a button on the call's screen, locked
phone or not, that stays until you answer it or the call ends, in place of the
pop-up. Drag it up or down to where it is not in the way. And until the call
ends, JemRec's own notification in the shade has *Record* too - after *Not now*
as well.

</details>

<details>
<summary><b>Why does it need Wi-Fi?</b></summary>

<br>

Only to *start* the recorder: that is the one step that needs Wireless
debugging, which Android runs over Wi-Fi. Once started, the recorder carries on
with Wi-Fi off, on mobile data, anywhere. A reboot stops it, and the next few
seconds of Wi-Fi bring it back by themselves (see
[Get started](#get-started), step 3), once Android gets round to starting
JemRec: five minutes after the unlock on a Galaxy S20 locked again at once.
Unplugging the phone from a computer can stop it too, or on a Galaxy S20
plugging it in (a charger does not), and so can choosing a USB mode with the
cable in - file transfer on a Galaxy S23, charging only on an Honor; on Wi-Fi
it is back within seconds, by itself. With the screen off, step 3 matters
here as well: without it, an Honor's battery manager kept the recorder down for about four minutes in two
tests of three, and 8.5 minutes in another. Until then nothing is recorded -
the header says so, a notification says the phone held JemRec back the moment
it lets JemRec run again, and one says the recorder is down if it stays down
two minutes (silently during a call, and again with its sound after it).
Ended during a call, the recorder is
started again in the call where it can be, and records the rest of it as a
second recording. And if When JemRec is off is set to *Turn all debugging off*,
turning JemRec back on needs Wi-Fi too.

**Settings → Start without Wi-Fi** takes the Wi-Fi away from all of that
until the phone restarts: it opens a debugging port of its own, numbered once
for your phone, which the recorder can be started over with no network at all. After a restart, the first start
needs Wi-Fi once, as before. The cost is the open port, on every network the
phone joins whenever USB debugging is on - unless *Turn all debugging off*
goes with JemRec; see [Starting without
Wi-Fi](docs/ARCHITECTURE.md#starting-without-wi-fi).

</details>

<details>
<summary><b>Why aren't calls recorded while my phone is locked?</b></summary>

<br>

Most often, Developer options' **Default USB configuration**. With a PIN,
pattern or password, Android switches USB to charging at every lock and back
to that setting at every unlock; where it is a data mode, such as *File
transfer*, each switch stops the debugging service the recorder runs under,
and the recorder with it - on some phones until you open JemRec, or for 15
minutes or more, until its next check
([issue #131](https://github.com/jemcik/JemRec/issues/131)). Since 1.7 the
home screen says so, with **Set to No data transfer**: one tap, and a lock no
longer stops it. A phone plugged into a computer then only charges until you
choose *File transfer* in its USB notification. A swipe lock, or no lock,
does not do it: Android counts the phone as unlocked.

Set to *No data transfer* already? Then the phone may be stopping JemRec in
the background: see [Get started](#get-started), step 3.
→ [A screen lock and the USB
default](docs/ARCHITECTURE.md#a-screen-lock-and-the-usb-default)

</details>

<details>
<summary><b>Why isn't it on Google Play?</b></summary>

<br>

Play removed call recorders in 2022 by forbidding the Accessibility API for
recording, and no policy change since has re-opened the door. That is a
distribution decision, not a technical one - the app itself never needed Play,
and F-Droid asks only that a build be free software and reproducible from its
source, which this one is. It never will be on Play.

</details>

<details>
<summary><b>Will JemRec use Shizuku?</b></summary>

<br>

No, by design. JemRec gets the shell's rights the way Shizuku does without
root - from the phone's own Wireless debugging - but by itself, with no second
app to keep running. When the recorder goes down, JemRec starts it again with
its own pairing; it would need that pairing alongside Shizuku too, so Shizuku
would be a second way in, with its own ways to fail, not a replacement. And
JemRec switches Wireless debugging on only for the few seconds it takes to
start the recorder. For a recorder built on Shizuku, there is
[ShizuCallRecorder](https://f-droid.org/packages/com.kitsumed.shizucallrecorder/).
More in [discussion #155](https://github.com/jemcik/JemRec/discussions/155).

</details>

<details>
<summary><b>How do I get a new version before F-Droid has it?</b></summary>

<br>

From [Releases](https://github.com/jemcik/JemRec/releases), here. F-Droid builds
each release on its own machines and checks it against the APK there before
publishing it, which takes some days: 0.30 reached F-Droid four days after its
release. What it publishes is that same APK, signed by JemRec's own key, so the
one from Releases installs over F-Droid's as an update - nothing lost, no
pairing again - and the next one can come from either.

- **What you have, and what is newest:** Settings → About shows this
  version, and *Newest version* opens the newest release in your browser. Its
  page has the APK; open the download, and allow your browser to install apps
  if Android asks (see *Trouble installing?* above).
- **To be told of each release:** an app that watches GitHub releases, such
  as [Obtainium](https://github.com/ImranR98/Obtainium), installs updates from
  the releases page and notifies you of new ones; or, with a GitHub account,
  *Watch → Custom → Releases* on this repository.

JemRec does not check for updates itself: it would have to reach the internet
and be allowed to install apps, and it does neither.

</details>

<details>
<summary><b>Is recording calls legal?</b></summary>

<br>

It depends on where you and the other person are: some places need one party's
consent, some everyone's, some a spoken notice. That is your responsibility;
JemRec records what you tell it to and warns nobody on your behalf.

</details>

<details>
<summary><b>Where are my recordings, and what happens to them if I uninstall?</b></summary>

<br>

In the phone's standard `Recordings/JemRec` folder (or the folder you chose),
as Opus files any music app can play; Share can also convert one to `.m4a` for
iPhones and Macs. An hour of calls takes about 12 MB; Settings → Saving →
*Quality* has a smaller choice and two larger ones, for calls recorded from
then on. They are yours rather than the app's, so they stay when
JemRec is uninstalled - delete them first if you want them gone. Deleted ones
wait in Recently deleted for 30 days. Installed again, JemRec shows them as
they were, once you let it read them (it asks): each recording carries its own
marks - a message, kept, who a messenger call was with - inside the file.

</details>

<details>
<summary><b>Which languages is JemRec in?</b></summary>

<br>

Twelve: English, Ukrainian since 1.25, since 1.26 Spanish, Portuguese (Brazil), Italian,
Simplified Chinese and Japanese, and since 1.27 German, French, Turkish, Hindi and
Indonesian. It is in your phone's language if it has it, else in the next one of the
phone's that it has, else in English. On Android 13 and later you can give it a
language of its own: Settings → *Language*. On Android 12, which has no such setting,
it follows the phone. This page, the manual and the reports you copy for GitHub are
in English.
[More](docs/ARCHITECTURE.md#the-language).

A word is wrong, or nobody would say it like that? Tell us in an
[issue](https://github.com/jemcik/JemRec/issues): the language and a screenshot
are enough.

</details>

<details>
<summary><b>Can I move my settings to a new phone?</b></summary>

<br>

Yes, since 1.23: Settings → *Export or import settings*. **Export settings** saves
your choices to a small file, where you choose; **Import settings** opens it on the
other phone, or on this one after a reinstall, and shows what it would change before
anything does.

- **The people in Whose calls to record** go by phone number, and are looked for
  among the new phone's contacts, so have those there first. For anyone not found,
  the switch for numbers not in your contacts decides, and JemRec says which
  numbers those are. With none of them found, *Whose calls to record* stays as it
  was on that phone.
- **The file** is plain text: which messengers you record and those people's phone
  numbers are in it, no names and no recordings.
- **Not in it:** your recordings, the greeting, the answering machine being on,
  JemRec's pairing, and what Android asks you about on each phone, such as the
  recordings folder. After an import JemRec lists what the old phone had and this
  one does not.

Your recordings are ordinary files: copy their folder to the new phone, into
`Recordings/JemRec` or a folder you then choose in Settings → *Saving to*. In the
first, JemRec asks to show them while its list is empty, so copy them before the
first call.

</details>

<details>
<summary><b>Is a call kept if my phone dies in the middle of it?</b></summary>

<br>

Up to a few seconds before it went off, since 1.13.5: the recorder puts what
it has recorded on the phone's storage every 5 seconds, and JemRec saves it
once the phone is on again and the recorder is back. Before, a battery that
ran out or a crash mid-call could lose the whole call. On the emulator, cut
12 seconds into a call and started again, 9.5 to 9.9 seconds were saved.
More in [How JemRec works](docs/ARCHITECTURE.md#a-phone-that-dies-mid-call).

</details>

<details>
<summary><b>Setup stays on Finish connecting</b></summary>

<br>

JemRec is paired, and now has to find the port Wireless debugging listens on -
a new one each time it is switched on. Android announces it over mDNS, and
sometimes gives the port from before Wireless debugging was last switched off
and on, or none at all. Since 1.9 JemRec then looks for it among the phone's
own local ports, which takes a second or a few, and sends each one it finds
listening a short adb hello; nothing leaves the phone. Since 1.14 a port that
answers but is not the phone's own shell - another app listening there - is
passed over for the next. If the card says nothing answers for Wireless
debugging, or that JemRec could not confirm what answers is this phone's own,
turn it off and on again in Settings; JemRec connects while you are there. If it says Wireless debugging turns
JemRec away, tap *Pair again*. Still stuck? Tap *Copy a report* on the card and
paste it into [an issue](https://github.com/jemcik/JemRec/issues/new?template=bug.yml).

</details>

<details>
<summary><b>Setup says Android would not let JemRec change debugging settings</b></summary>

<br>

Your phone refuses JemRec the one setting setup grants it until a switch of
the phone's own is set, and the card names it. On an OPPO, OnePlus or realme
phone it is *Disable system optimization*, the last switch in Developer
options' Apps section (*Disable permission monitoring* on older ones; where it
says just *Permission monitoring*, turn that off instead); some show it only
in English, so if it is not there, set the phone's language to English, turn
it on and set the language back. On a Xiaomi it is *USB
debugging (Security settings)*. Then tap **Try again**. Setup does not finish
without that setting: it is what lets JemRec turn Wireless debugging on to
start its recorder, after a restart say. Leave it that way afterwards: the
recorder needs it too, to switch Wireless debugging off again after each
start, and to turn debugging off when JemRec is uninstalled. Reported from two OnePlus phones
(issues #61 and #64); we have none to try it on.

</details>

<details>
<summary><b>My banking app won't open while debugging is on</b></summary>

<br>

Choose in Settings → **When JemRec is off** what goes off with JemRec, then
turn JemRec off - with the record button or the Quick Settings tile - before
you open the bank:

- **Hide Developer options**: Developer options go off. USB debugging stays on,
  so JemRec keeps its recorder and turns back on instantly, anywhere.
- **Turn all debugging off**: USB debugging goes off too, and the recorder with
  it. Turning JemRec back on then needs Wi-Fi and takes about 15 seconds, and
  the answering machine is off until then. Away from Wi-Fi, JemRec asks first -
  unless **Start without Wi-Fi** is on (Settings → Debugging), or a computer
  or another app opened a debugging port: then it comes back anywhere, on
  mobile data or none, until the phone restarts.

Try the first; if your bank still refuses, the second. Wireless debugging is
off already while JemRec runs - JemRec switches it on only for the seconds it
takes to start the recorder - and if you switched it on yourself, either
choice switches it off too. With **Start without
Wi-Fi** on, the first leaves its debugging port open while JemRec is off, which
a bank may look for too; the second closes it. Turning JemRec back on puts back
what it switched off.

Forgot to turn it back on? An hour after you turned it off, a notification says
**JemRec is still off**; its **Turn on** opens JemRec and turns it on. It comes
once each time you turn JemRec off, and **Remind me**, on the same screen,
switches it off.

Measured on an Honor (Android 17): with
Developer options and Wireless debugging off, the recorder ran on through Wi-Fi
off and on, a locked screen and a call, recorded both sides. Our own banks open
with debugging on, so we could not test one that refuses - if yours needed the
second choice, or neither worked, say so in [issue #37](https://github.com/jemcik/JemRec/issues/37).

</details>

<details>
<summary><b>Why does JemRec ask me to pair again?</b></summary>

<br>

Android forgets a debugging pairing 7 days after it is made, however often
JemRec connects over Wireless debugging: those connections never renew it.
(Ones made in adb's older way do - over a cable, or to *Start without
Wi-Fi*'s port - by Android's source; not measured.) The recorder keeps
recording, but the next time it has to start - after a restart, say - the phone
turns JemRec away, and JemRec opens its pairing step and says why. Turn on
*Keep JemRec paired* in Settings (setup asks about it) and Android keeps the
pairing for good: it turns Android's pairing timeout off - *Disable adb
authorization timeout* in Developer options, on phones that show it (an Honor
does not) - which keeps a computer you allowed over a cable as well.
Removed under *Wireless debugging → Paired devices*, a pairing is gone at once
either way. → [Keeping the pairing](docs/ARCHITECTURE.md#keeping-the-pairing)

</details>

<details>
<summary><b>How do I turn debugging off for good?</b></summary>

<br>

Uninstall JemRec first. If the recorder is running, it notices the uninstall
within a few minutes, puts back Android's pairing timeout if *Keep JemRec
paired* turned it off, turns both debugging switches off and exits - on an
OPPO, OnePlus or realme phone only while its *Disable system optimization*
switch is set as setup asked, or they stay on for you to turn off. Either way, once JemRec is gone nothing
turns them back on. To have it off only while JemRec is off, see the question
above.

</details>

Something else? Ask in [Discussions](https://github.com/jemcik/JemRec/discussions),
where ideas go too. A call that came out wrong is worth
[an issue](https://github.com/jemcik/JemRec/issues/new?template=bug.yml),
with *Copy a report* from Diagnostics, tapped before the next call; stuck in
setup, with the *Copy a report* on its card.

## Support JemRec

JemRec is free: no ads, no account, and nothing collected about you. If it has
been useful to you, you can support its development on
**[Donatello](https://donatello.to/jemcik)**.

## For developers

Build with **JDK 21** (exactly - the daemon's bytes depend on it) and an Android
SDK with platforms 37.1 and 36 and build-tools 36.0.0:

    ./gradlew assembleDebug     # build
    ./gradlew test              # 4497 tests, screenshots of the screens included

| | |
| --- | --- |
| [How JemRec works](docs/ARCHITECTURE.md) | The design, the measurements behind it, every feature in depth, and every permission. |
| [Developing JemRec](docs/DEVELOPMENT.md) | Building, the tests (logic, screenshots, emulator checks), and how a release reaches F-Droid. |
| [SETUP.md](docs/SETUP.md) | The end-user manual: every step, and what to do when one misbehaves. Generated by `tools/build_site.py` along with [the same page on the site](https://jemcik.github.io/JemRec/setup.html) - edit it there, or the two drift. |
| [ADB-NOTES.md](docs/ADB-NOTES.md) | Five undocumented behaviours of the ADB library, each measured, each of which cost a day; one of them fixed in JemRec's copy of it. |
| [fastlane/metadata](fastlane/metadata/android) | The F-Droid listing: description and changelogs in each of JemRec's languages, icon and screenshots written by `tools/render_icon.py` and `tools/shoot.py` alongside the README's. |

Everything else that would have gone in a document is in the code, beside the
thing it explains, with the measurement it came from.

JemRec is written by one person and does not take pull requests. An idea is
welcome in [Ideas](https://github.com/jemcik/JemRec/discussions/categories/ideas).

## Licence

Apache-2.0. See [LICENSE](LICENSE), and [NOTICE.md](NOTICE.md) for what is
vendored and under what terms — chiefly an audio-only fork of
[scrcpy](https://github.com/Genymobile/scrcpy)'s server in `shellserver/`, whose
every modification is listed in [shellserver/PATCHES.md](shellserver/PATCHES.md),
and the ADB client, [libadb-android](https://github.com/MuntashirAkon/libadb-android),
in `libadb/`, whose fix is listed in [libadb/PATCHES.md](libadb/PATCHES.md).
The app uses the [spake2-android](https://github.com/MuntashirAkon/spake2-java)
library for pairing, under the LGPL-3.0. Every library's notices and licence
texts travel in the app, in `assets/licenses/`.
