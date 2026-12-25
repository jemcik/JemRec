package com.jemcik.jemrec

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.work.Configuration
import androidx.work.WorkManager
import com.jemcik.jemrec.recorder.BackgroundKill
import com.jemcik.jemrec.system.WorkAfterUnlock
import com.jemcik.jemrec.text.Words

/**
 * What runs at every start of JemRec's process, whatever started it: first,
 * on the main thread, Compose's switch for its text fields and WorkManager
 * (onCreate); then, on a thread of its own, the notification channels
 * NotificationHealth reads, the heartbeat from before 1.2 renewed
 * (RecorderKeepAlive.renewOldHeartbeat), Share's stale copies swept
 * (ShareCopies), the Battery setting Restricted said (BatteryHealth), the
 * Default USB configuration at risk said (UsbDefault) - and first the
 * background-stop check (BackgroundKill.checkOwnRecords), because a stopped
 * JemRec is often started again with no activity at all. Measured on the
 * Honor (2026-10-25): a Force stop, and within a second Android had
 * started JemRec again for its notification listener - the start record read
 * SERVICE, COLD, wasForceStopped=true - and the stopped flag was already
 * clear when read, before the daemon's once-a-minute look could see it. The
 * process that knows it began stopped is that one, so it looks at once,
 * rather than waiting for the user to open JemRec, which could be days.
 * MainActivity looks again on each open.
 */
class JemRecApp : Application(), Configuration.Provider {

    /** Asked for once, as WorkManager is first used (onCreate). */
    override val workManagerConfiguration: Configuration
        get() = WorkAfterUnlock.configuration(this)

    /** JemRec's text first: anything the process does may need a word, a
     *  receiver or a content provider before onCreate included (Words). */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Words.from(this)
    }

    /** The phone turned, went dark, or changed its language (LanguageChange). */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        LanguageChange.configured(this)
    }

    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreate() {
        // A text field connects to the keyboard as it takes focus, not when
        // its window does, as before Compose foundation 1.13. Android brings
        // the keyboard back to a window made anew only if a text field is
        // connected when that window's focus arrives
        // (ImeVisibilityStateComputer, SHOW_RESTORE_IME_VISIBILITY). With
        // 1.13's wait for the window the search connected after that, and
        // after a turn the keyboard was down: on the Honor after 2 turns of
        // 2, on the 17 AVD after 4 of 12 (the 12 AVD: none of 8); with
        // 1.13.5's field, none of 12 on the 17 AVD (2026-12-04). The wait
        // fixed a keyboard asked for before its window was focused. JemRec
        // asks that early as MainActivity is made anew for a turn - and,
        // inferred, for other changes that make its window anew, such as dark
        // mode or the font size: Android notes the keyboard whenever it does
        // not keep the window (ActivityRecord.relaunchActivityLocked) - where
        // Android's own restore brings back a keyboard that was up. Made anew
        // after Android ended the process, upright, it asks before the list
        // is read, while the search field is not drawn yet, and the ask is
        // lost: the search is open again (SavedPlace) but not focused, the
        // keyboard down, with 1.13.5's field as with this one (17 AVD,
        // 2026-12-04). On its side the side panel asks once the list is read,
        // the window focused by then, where the wait changes nothing
        // (TextFieldDecoratorModifier; not measured). Compose's switch back
        // (release notes 1.13.0-beta01, I4206b), set as early in the process
        // as its flags ask: in Application.onCreate, before super.onCreate()
        // (ComposeFoundationFlags). The R8 rule those flags also suggest is
        // not added: it would say the value a second time, read only by R8's
        // builds - the release and the shrunk checks, not the debug build the
        // phone runs. R8 keeps this write (the shrunk APK's dex, 2026-12-04).
        // Temporary (b/560119132): when Compose takes the switch away the
        // build fails here, and search_field's six turns, on every AVD for a
        // change here or to a library, catch, in about 15 runs of 16 on the
        // 17 AVD, a field that then connects late as this one did: every loss
        // there was a turn to the side, 3 of the 5 made with the keyboard up,
        // and search_field turns to the side three times. On 12, the probe's
        // 3 turns to the side made with the keyboard up all kept it. Should
        // it connect late, what is left is to ask for the keyboard again
        // after the window's focus, with "keyboard up" kept across the
        // relaunch.
        ComposeFoundationFlags.isTextFieldWaitWindowFocusForInputSessionEnabled = false
        super.onCreate()
        LanguageChange.started()
        // WorkManager, begun at every start as its own initializer did until
        // 1.17.2 (the manifest takes that out): its first step puts JemRec's
        // jobs back where Android has lost them. With the configuration
        // above, which that initializer would not ask for.
        WorkManager.getInstance(this)
        // Off the main thread: binder calls, and a call's wake may be what
        // started this process.
        val app = this
        Thread({
            runCatching { BackgroundKill.checkOwnRecords(app, "at process start") }
                .onFailure { Log.w("JemRec", "backgroundkill: start check failed", it) }
            // The channels NotificationHealth checks there from the start,
            // as Android's guide has it ("safe to call this code when
            // starting an app"): one made only when first used cannot be
            // found, or turned on, in Android's settings before then - nor
            // checked. The call's own, pairing's and playback's are still
            // made as they are first used.
            runCatching {
                com.jemcik.jemrec.calls.AfterCall.ensureChannels(app)
                com.jemcik.jemrec.calls.RecordPrompt.ensureChannel(app)
                // And those made before, named in the language of now: an
                // update that brings it, or one changed meanwhile.
                LanguageChange.renameChannels(app)
            }.onFailure { Log.w("JemRec", "notifications: channels not made at start", it) }
            // The heartbeat from before 1.2, put anew without waiting for
            // the app to be opened (RecorderKeepAlive.renewOldHeartbeat).
            runCatching { com.jemcik.jemrec.capture.RecorderKeepAlive.renewOldHeartbeat(app) }
                .onFailure { Log.w("JemRec", "keepalive: the old heartbeat not renewed at start", it) }
            // Share's stale copies of calls, also on a phone no longer set
            // up, where no keep-alive runs (ShareCopies).
            runCatching { com.jemcik.jemrec.recordings.ShareCopies.sweep(app) }
                .onFailure { Log.w("JemRec", "shares: stale copies not swept at start", it) }
            // The Battery setting Restricted, said once while it lasts: a
            // start of the process is then rare, and home is not seen
            // between calls (BatteryHealth).
            runCatching { com.jemcik.jemrec.system.BatteryHealth.tellIfRestricted(app) }
                .onFailure { Log.w("JemRec", "battery: Restricted not said at start", it) }
            // The Default USB configuration that stops the recorder at every
            // lock, the same way, from the recorder's last answer (UsbDefault).
            runCatching { com.jemcik.jemrec.system.UsbDefault.tellIfAtRisk(app) }
                .onFailure { Log.w("JemRec", "usb default: not said at start", it) }
        }, "jemrec-startcheck").start()
    }
}
