package com.jemcik.jemrec.ui

import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.jemcik.jemrec.adb.AdbTransport
import com.jemcik.jemrec.adb.LoopbackProbe
import com.jemcik.jemrec.setup.PairingNotification
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.system.GlobalSettings
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pairs, then WAITS for the phone to become reachable, then finishes setup -
 * as a foreground service, under the pairing notification.
 *
 * WHY A SERVICE, AND WHY IT WAITS
 *
 * This used to be a BroadcastReceiver that paired and then took one shot at
 * connecting. On this phone that is a coin toss, because the two switches the
 * connect depends on - USB debugging and Wireless debugging - do not reliably
 * hold after being flipped in Settings. USB debugging in particular switches
 * ITSELF off shortly after being turned on with no cable attached, in whatever
 * order the two are flipped (measured across several fresh-install runs), and
 * with it gone Wireless debugging drops. The cause, found later: the phone's
 * Settings app switches it off each time the Developer options screen is
 * shown, which a user coming back from Wireless debugging always does (see
 * UsbDebuggingWatch). Pairing itself always succeeds; only
 * the connect finds nothing to reach. Every miss then cost the user a whole
 * re-pair: the dialog, a fresh code, the notification again.
 *
 * So this does not take a shot. Having paired - a one-way door, adbd keeps the
 * key - it sits and watches both settings, tells the user in this same
 * notification exactly which switch is off RIGHT NOW, and connects the moment
 * both are on. The user fixes a switch once; nothing is re-typed.
 *
 * A foreground service because the user is over in Settings while this runs,
 * and a backgrounded process here is frozen by iAware within seconds. The
 * shortService type on Android 14+ is built for exactly this - a bounded job
 * that must not be killed part-way - and needs no extra permission. It is the
 * same shape as Shizuku's AdbPairingService, which is why the notification's
 * action points straight at this service rather than through a receiver: the
 * system starts it as the result of the tap, so a background start is never
 * in question.
 */
class PairingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The run's last words on the card, read by a second start too. */
    @Volatile
    private var lastText: String? = null

    @Volatile
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = pairingCodeFrom(
            intent?.let { RemoteInput.getResultsFromIntent(it) }
                ?.getCharSequence(PairingNotification.KEY_CODE),
        )
        // A second tap on Enter code while the first is in flight would pair
        // twice. The first run's card already says what is happening.
        val second = running

        // Foreground FIRST, inside the window the system allows for it, under
        // the pairing notification itself - one card for the whole of pairing.
        //
        // In the words the card is to keep. Android shows a foreground
        // service's notification from a queue, and a notify() does not wait
        // for that queue: until 1.8.1 a code that is not six digits was
        // answered with "Pairing…" here and its own words by notify() at once,
        // and "Pairing…" came out of the queue last, and stayed, with no field
        // to type in - 27 of 100 codes on the Android 17 AVD and 3 of 100 on
        // 13 beside it, 71 of 150 on 13 under load (shrunk 1.8, 2026-11-25).
        promote(
            when {
                second -> PairingNotification.build(this, lastText ?: PAIRING, withReply = false)
                code == null -> PairingNotification.build(this, NOT_SIX_DIGITS, withReply = true)
                else -> PairingNotification.build(this, PAIRING, withReply = false)
            },
        )
        if (second) return START_NOT_STICKY
        if (code == null) {
            // Again, by notify(): Android drops the foreground's post without
            // a word under Battery Restricted (ActiveServices, "not allowed
            // due to bg restriction"). The same words, whichever is last.
            finishWith(NOT_SIX_DIGITS, withReply = true)
            return START_NOT_STICKY
        }

        running = true
        // The run's start, just after the service went to the foreground,
        // whose cap counts from there: the connect's deadline is set from it
        // ([waitAndConnect]).
        val started = SystemClock.elapsedRealtime()
        run = scope.launch {
            try {
                run(code, started)
            } finally {
                running = false
            }
        }
        return START_NOT_STICKY
    }

    private fun promote(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    PairingNotification.NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE,
                )
            } else {
                startForeground(PairingNotification.NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            // Shizuku's fallback, for the same reason: if the platform refuses
            // the foreground start (a background-start restriction, or a policy
            // on the type), the pairing must still proceed and the user must
            // still see the card. Post it plainly and carry on; the work runs at
            // background priority, which is worse than foreground but far better
            // than a crash with the code already typed.
            Log.e(TAG, "pairing service: startForeground refused, continuing plain", t)
            getSystemService(NotificationManager::class.java)
                .notify(PairingNotification.NOTIFICATION_ID, notification)
        }
    }

    private suspend fun run(code: String, started: Long) {
        val app = applicationContext
        try {
            // Discovered, not typed. The port changes every time the dialog is
            // opened and means nothing to anyone.
            val port = steps.discover(app)
            if (port == null) {
                finishWith(
                    "No pairing dialog found. Open it in Settings and tap Enter code again.",
                    withReply = true,
                )
                return
            }

            if (!steps.pair(app, port, code)) {
                finishWith(
                    "Pairing failed. Reopen the dialog for a fresh code and try again.",
                    withReply = true,
                )
                return
            }
            stage = Stage.CONNECTING

            // One-way door: adbd keeps the key. From here a connect that does not
            // land is "come back and finish", never "pair again" - the app reads
            // this to show the short reconnect card instead of the pairing flow.
            Setup.markPaired(app)

            if (!steps.connect(this, app, started)) {
                finishWith(timedOut(Stage.CONNECTING), withReply = false)
                return
            }

            stage = Stage.FINISHING
            say("Paired. Starting the recorder…")
            if (steps.finish(app)) {
                Log.i(TAG, "pairing service: done")
                stopForeground(STOP_FOREGROUND_REMOVE)
                PairingNotification.dismiss(app)
                stopSelf()
            } else {
                finishWith(
                    "Paired, but the recorder did not start. Reopen JemRec - it will " +
                        "finish on its own.",
                    withReply = false,
                )
            }
        } catch (t: Throwable) {
            val said = failureText(t) ?: throw t
            Log.e(TAG, "pairing service: failed", t)
            finishWith(said, withReply = false)
        }
    }

    /**
     * Watch both switches, say which is off, and try a connect whenever
     * Wireless debugging is on - USB debugging is asked for but not waited
     * on (see the loop).
     *
     * Returns false at the deadline, [WAIT_MS] after the run began, or where
     * no whole try fits before it - so the user has 114 s of the 150, less
     * what finding the pairing dialog and pairing took. A connect attempt that fails just goes
     * round again, because the usual reason is that a switch dropped during it -
     * and the next reading says which one, in the card, where the user is
     * looking. The deadline sits under shortService's cap so the normal ending
     * is this method's, not the system's - and no try starts that could run
     * past it ([timeForATry]): since 1.9 a try can probe for adbd's port too,
     * and one begun just before the deadline could end past the cap (review
     * round 1, #140). Since 1.14 a try can also wait for another caller's
     * connect, and pass over other apps' ports: each is cut at the deadline
     * ([tryBefore]); and the deadline counts from the run's start, as the
     * cap does - set at this method's start, after the dialog's look (up to
     * 15 s) and the pairing, it left less than its 30 s for a cut try's end
     * and the recorder's start (1.14's review of round 2's fixes). [now],
     * [runStart] and [connect] are the clock since boot, the run's start on
     * it and adbd's look, except in a test, which runs on its own clock -
     * the start read on the same clock as the deadline is (1.14's second
     * review of fixes, n6), handed down by the run, with no default to fall
     * back on (1.14's third review of fixes, A n3).
     */
    internal suspend fun waitAndConnect(
        app: Context,
        runStart: Long,
        now: () -> Long = SystemClock::elapsedRealtime,
        connect: suspend () -> Boolean = { AdbTransport.autoConnect(app, timeoutMs = LOOK_MS).isSuccess },
    ): Boolean {
        val deadline = runStart + WAIT_MS
        while (now() < deadline) {
            // UNKNOWN where the phone may hide USB debugging (Android 17, or
            // the user's word, GlobalSettings.mayHide): only mentioned.
            val usb = Setup.usbDebugging(app)
            val usbOff = usb == GlobalSettings.Reading.OFF
            val wd = Setup.wirelessDebuggingOn(app)
            when {
                usbOff && !wd -> say(
                    "Paired! In Developer options turn on USB debugging and " +
                        "Wireless debugging - any order. I connect the moment both are on."
                )
                // Tried meanwhile (below), so not "the moment it is on".
                usbOff -> say(
                    "Paired! USB debugging switched itself off - turn it on again " +
                        "(a couple of rows above Wireless debugging). Connecting meanwhile…"
                )
                !wd && usb == GlobalSettings.Reading.UNKNOWN -> say(
                    "Paired! Wireless debugging is off - turn it on again, and USB " +
                        "debugging too if it is not on. I connect the moment it is on."
                )
                !wd -> say(
                    "Paired! Wireless debugging switched itself off - turn it on " +
                        "again. I connect the moment it is on."
                )
                else -> say(
                    if (usb == GlobalSettings.Reading.UNKNOWN) {
                        "Paired. Connecting… If this takes long, check that USB " +
                            "debugging is on too."
                    } else {
                        "Paired. Connecting…"
                    }
                )
            }
            // A try whenever Wireless debugging reads on, whatever USB
            // debugging reads - as Setup.step does when JemRec is opened.
            // USB debugging read off is still said, as on the Honor Wireless
            // debugging holds only with it on (Setup.usbDebugging), but no
            // longer waited on: a phone that hides it before Android 17,
            // whose user never saw the Developer options card, would read
            // off here for the whole wait and never connect (#208's plan,
            // worked out from the code). The words still ask for it there,
            // during a try that lands where Wireless debugging holds
            // (inferred, not measured). Where it
            // really is off, a try fails and the loop goes round as before,
            // or lands while Wireless debugging is up - and finish() then
            // turns USB debugging on itself (the shield).
            if (wd) {
                if (!timeForATry(now(), deadline)) return false
                if (tryBefore(deadline, now(), connect)) {
                    return true
                }
            }
            delay(POLL_MS)
        }
        return false
    }

    /**
     * Update the card only when the words change. Every notify() re-renders,
     * and a shade that flickers once a second is worse than none.
     */
    private fun say(text: String) {
        if (text == lastText) return
        lastText = text
        getSystemService(NotificationManager::class.java).notify(
            PairingNotification.NOTIFICATION_ID,
            PairingNotification.build(this, text, withReply = false),
        )
    }

    /**
     * Leave a final message on the card and stop - DETACHED, so the message
     * outlives the service instead of vanishing with it. Posted first:
     * leaving the foreground may make Android queue the card it holds once
     * more (ActiveServices, "if it's been deferred, force to visibility" -
     * any card it has not marked as shown, which it does only for one it held
     * back), and the message must be that one. Media3's order too, after a
     * play button that kept the wrong state (androidx/media #192).
     */
    private fun finishWith(text: String, withReply: Boolean) {
        PairingNotification.show(this, text, withReply)
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf()
    }

    /**
     * shortService's backstop: the system calls this just before its cap and
     * then kills the service. Leaving a message beats an ANR. WAIT_MS is set
     * under the cap, so this should never be the normal ending.
     */
    override fun onTimeout(startId: Int) {
        // Nothing paired yet: the code field again, as for a failed pairing.
        finishWith(timedOut(stage), withReply = stage == Stage.PAIRING)
    }

    /** How far a pairing has gone: what the cap cuts short is said by it. */
    internal enum class Stage { PAIRING, CONNECTING, FINISHING }

    @Volatile private var stage = Stage.PAIRING

    /** The pairing under way, for a test to wait for its end. */
    @Volatile internal var run: kotlinx.coroutines.Job? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /**
     * The pairing's steps that reach outside JemRec - adbd's pairing service
     * found and paired with, the connect, setup's last step - each as run did
     * them; a test puts its own in their place to hold the service at one.
     */
    internal interface Steps {
        suspend fun discover(app: Context): Int?
        suspend fun pair(app: Context, port: Int, code: String): Boolean
        /** [runStart]: the run's start on the clock since boot. */
        suspend fun connect(service: PairingService, app: Context, runStart: Long): Boolean
        suspend fun finish(app: Context): Boolean
    }

    internal object RealSteps : Steps {
        override suspend fun discover(app: Context): Int? =
            AdbTransport.discoverPort(app, AdbMdns.SERVICE_TYPE_TLS_PAIRING, timeoutMs = 15_000)

        override suspend fun pair(app: Context, port: Int, code: String): Boolean =
            AdbTransport.pair(app, AdbTransport.LOOPBACK, port, code).isSuccess

        override suspend fun connect(service: PairingService, app: Context, runStart: Long): Boolean =
            service.waitAndConnect(app, runStart = runStart)

        override suspend fun finish(app: Context): Boolean = Setup.finish(app).isSuccess
    }

    internal companion object {
        private const val TAG = "JemRec"

        /** The card's words while the code is tried. */
        internal const val PAIRING = "Pairing…"

        /** The card's words for a code there is no use in trying. */
        internal const val NOT_SIX_DIGITS = "That was not six digits. Try again."

        /** The steps run takes: the real ones, except in a test. */
        @Volatile internal var steps: Steps = RealSteps

        /** Under shortService's three-minute cap, from the run's start, with
         *  30 s for a cut try's end and the recorder's start. */
        internal const val WAIT_MS = 150_000L
        internal const val POLL_MS = 1_000L

        /** A try's look for adbd (AdbTransport.autoConnect). */
        private const val LOOK_MS = 5_000L

        /** One try of one port at its longest: its look, a probe begun at the
         *  look's end (LoopbackProbe.BUDGET_MS), libadb's connect
         *  (AdbTransport.CONNECT_TIMEOUT_S, 10 s), the
         *  session's proof that it is the phone's shell (AdbTransport.PROOF_MS,
         *  since 1.11), and a second for the check that straddles the look's
         *  end and a classic port's refusal (review round 2; since 1.11 a
         *  classic port is tried only where adbd's properties name one:
         *  PortChange.classicPorts). What a try needs to have its chance: one
         *  is not begun with less. A longer one - waiting for another
         *  caller's connect (AdbTransport's connects), or passing over other
         *  apps' ports (WirelessConnect, 1.14) - is cut at the deadline
         *  ([tryBefore]). */
        internal const val TRY_MS =
            LOOK_MS + LoopbackProbe.BUDGET_MS + AdbTransport.CONNECT_TIMEOUT_S * 1_000L + AdbTransport.PROOF_MS + 1_000L

        /** Whether a whole try fits before [deadline]. */
        internal fun timeForATry(now: Long, deadline: Long): Boolean = deadline - now >= TRY_MS

        /** [connect], cut at [deadline], so the service ends inside
         *  shortService's cap whatever the try waits for (1.14's review round
         *  2). A blocking connect or proof under way ends within its own 10 s
         *  after the cut, inside the cap's 30 s past the deadline. */
        internal suspend fun tryBefore(deadline: Long, now: Long, connect: suspend () -> Boolean): Boolean =
            withTimeoutOrNull((deadline - now).coerceAtLeast(1L)) { connect() } ?: false
    }
}

/**
 * The six digits out of whatever was typed into the reply field. "123 456",
 * "123-456", a stray letter from the keyboard's autocorrect: all fine. Five
 * digits or seven are not a code, and null says so.
 */
internal fun pairingCodeFrom(text: CharSequence?): String? =
    text?.toString()?.filter(Char::isDigit)?.takeIf { it.length == 6 }

/**
 * What the pairing notification says when the pairing ran out of time, by
 * how far it had gone: still pairing - libadb's pair has no time limit of
 * its own, and nothing is paired yet - connecting, or in setup's last step,
 * after the connect. One text served all three: "Paired! I could not
 * connect in time ... it will say which switch to turn on", false in the
 * first and the last.
 */
internal fun timedOut(stage: PairingService.Stage): String = when (stage) {
    PairingService.Stage.PAIRING ->
        "Pairing did not finish in time. Reopen the dialog for a fresh code and try again."
    PairingService.Stage.CONNECTING ->
        "Paired! I could not connect in time. Reopen JemRec to finish - it " +
            "will say which switch to turn on. No need to pair again."
    PairingService.Stage.FINISHING ->
        "Paired, but setup did not finish in time. Reopen JemRec - it will finish " +
            "on its own. No need to pair again."
}

/**
 * What the pairing notification says after [t] ended a pairing; null for a
 * cancellation, which is the service being stopped and is thrown on. Android
 * stops a shortService at its cap with onTimeout, whose own words are put up
 * first: the cancellation that followed replaced them with "Something went
 * wrong: Job was cancelled" (read from the code, 2026-11-14).
 */
internal fun failureText(t: Throwable): String? =
    if (t is kotlin.coroutines.cancellation.CancellationException) {
        null
    } else {
        "Something went wrong: ${t.message}"
    }
