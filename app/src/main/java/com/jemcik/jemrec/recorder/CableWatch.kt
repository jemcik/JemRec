package com.jemcik.jemrec.recorder

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.system.AdbdState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/**
 * Brings the recorder back after a USB cable, or a USB mode chosen with one
 * in, takes adbd down with it.
 *
 * WHAT A CABLE DOES ON THIS PHONE
 *
 * Measured on the Honor (MagicOS 11, Android 17), 2026-10-24 18:44:
 * unplugged from a computer, the phone took "adb" out of its USB functions
 * three seconds later, init stopped adbd, and the recorder - in adbd's cgroup,
 * which shell cannot leave - died with it. Then nothing: adbd stayed stopped
 * with USB debugging and Wireless debugging both still on, so every revive
 * found Wireless debugging switched on and nothing listening, and took it
 * for a Wi-Fi Android had not allowed. Switching Wireless debugging off and
 * on is what started adbd again (18:47:13), and the recorder was back four
 * seconds later. Earlier that day nothing did, and the phone recorded nothing
 * for 74 minutes. A wall charger, plugged or pulled, left everything alone.
 *
 * A Galaxy S20 (One UI 5.1, Android 13), 2026-11-04, did it the other way
 * round: pulled out, nothing; plugged into a computer, adbd restarted by itself
 * a few seconds later and took the recorder with it. This brought it back 15.5
 * and 19.7 s after the plug-in, the same way, adbd running or not.
 *
 * HOW THIS IS WOKEN
 *
 * The daemon watches the cable (its own CableWatch.watchCable) and wakes CallMonitorService
 * with CABLE while it still can: there are three seconds between the cable
 * and the kill, and the app, started by zygote, is in a cgroup of its own and
 * lives through it. This then watches the recorder for [WATCH_MS]. Still up:
 * nothing happened, and the service stops before Android would show its
 * notification. Gone: adbd is taken for stopped, Wireless debugging is
 * switched off and on to start it, and the recorder is started again.
 *
 * The note that a cable stopped adbd outlives this watch, for a revive that
 * cannot be done now - off Wi-Fi, say: the next revive on Wi-Fi, from
 * wherever it comes, starts adbd the same way, and the note goes once it has.
 *
 * AND BY ANDROID, FOR A USB MODE CHANGED WITH THE CABLE IN
 *
 * The daemon's port poll sees a cable, not a mode: choosing file transfer
 * with the cable in leaves the port as it is, and where a change kills, the
 * kill is its first step (AOSP's legacy UsbDeviceManager sets the
 * configuration to none, and init stops adbd), before anything of the
 * daemon's could look. Measured on a Galaxy S23 (One UI 9, Android 17),
 * 2026-11-21: file transfer chosen 22 s after the plug-in, after this watch
 * had ended, killed the recorder, and nothing noticed it in the 109 s before
 * the test's next step started it again. On the
 * Honor, 2026-11-22, a change between file transfer, PTP and MTP kept adbd,
 * and charging only - whose functions leave adb out - stopped it for good,
 * as an unplug does. So Android's own USB_STATE broadcast, sent at each
 * change, wakes this too (UsbStateReceiver), and the same watch runs as a
 * job (UsbStateWatch), with the trigger its hand-over names - noting adbd
 * stopped only where it reads so ([notesStoppedAdbd]).
 */
internal object CableWatch {

    private const val TAG = "JemRec"
    private const val KEY_STOPPED_ADBD = "cable_stopped_adbd"

    /** Long enough for the kill, three seconds after the cable on the Honor
     *  and about five on the S20, to land; short enough that a cable that
     *  changed nothing ends the service inside the ten seconds Android waits
     *  before showing its notification. */
    internal const val WATCH_MS = 8_000L

    /**
     * A USB state's run's window ([windowFor]): three seconds, not eight.
     * Where a mode change kills, the kill comes with the broadcast or before
     * it - JemRec's receiver ran 86 to 143 ms after the kill on the four
     * emulators, whose old configuration set again about 1.1 s later killed
     * a second time, and 61 ms after the Honor's charging only was set
     * (2026-11-22) - and an unplug's kill, three seconds after its
     * broadcast, is the cable's own watch's, woken by the recorder. Each run
     * is an expedited job, and its time comes out of the expedited quota
     * JemRec's kicks share - five minutes in a day in the restricted standby
     * bucket (developer.android.com, Power management resource limits); a
     * real gadget's three broadcasts to a change make two runs: six seconds
     * where nothing died, not sixteen (review round 1, L5).
     */
    internal const val STATE_WATCH_MS = 3_000L

    /** How long [trigger]'s watch looks at a recorder that stays up. */
    internal fun windowFor(trigger: Trigger): Long = if (trigger == Trigger.USB_STATE) STATE_WATCH_MS else WATCH_MS
    internal const val CHECK_MS = 500L

    /** Revives right after the kill, before handing over to the keep-alive's
     *  backoff: adbd takes a few seconds to advertise once started. */
    internal const val ATTEMPTS = 3
    internal const val RETRY_MS = 3_000L

    /** How long the watch keeps the phone awake at most (CallMonitorService),
     *  which lets go as soon as the watch ends - the recorder back, or left
     *  to the keep-alive. A backstop: the watch, a confirmed death, a revive
     *  ahead of this one holding Revive's lock, and every attempt at its
     *  slowest (CableWatchTest sums them - just under 75 minutes, most of it ports
     *  passed over, probes and connects to their budgets, the steps run once
     *  more and a port change). An upper bound, not each step once: the port
     *  change, which runs once a watch at most, and the switch cycle, at
     *  most twice, are counted in every attempt - a margin of about half an
     *  hour over what the sum leaves out (a start past its 30 s, each pass's
     *  opening look, the recorder's commands after a start, a second
     *  watch's revives; 1.14's third review of fixes, A n1). 90 s
     *  until 1.14, then 160 s, sized for one path, which doubled as the line
     *  past which a restart was called held back; the paths it left out
     *  could warn of a hold-back no phone made (1.14's review of round 2's
     *  fixes, L3). That is [ticking]'s now, which tells no gap read past
     *  this ([keptAwake]): the restart runs on, slower if the phone sleeps,
     *  and a sum that missed a path costs no false warning (1.14's second
     *  review of fixes, L1). */
    internal const val AWAKE_MS = 75 * 60_000L

    /** How often [ticking] reads the clock while the recorder is brought
     *  back. */
    internal const val TICK_MS = 1_000L

    /**
     * A gap this long between two reads of the clock ([ticking]) means
     * JemRec did not run between them: the phone froze it, or took its wake
     * lock and slept. Reads are a second apart, the first after the watch's
     * last look - half a second and a confirmed check of a few seconds - and
     * nothing of JemRec's holds a tick back but the tick's own look at the
     * recorder after a gap, a few seconds at most: it runs on
     * Dispatchers.Default, the revive on IO's threads. A minute is the warning's own smallest unit
     * (BackgroundKill.heldBackMinutes). Measured on the Honor, 2026-10-25:
     * restarts by themselves 12-16 s on App launch "Manage manually"; on
     * "Manage automatically" its power manager froze JemRec mid-restart and
     * the recorder came back 8.5 minutes later, when the screen was touched.
     * Until 1.14 the line was a restart's whole time against its slowest -
     * a sum of timeouts that every new path had to join; a gap needs none.
     * As jHiccup measures a platform's stalls: by a fixed interval's
     * overshoot, whatever caused it (giltene/jHiccup). A restart that never
     * comes back (off Wi-Fi, handed to the keep-alive) is not warned of for
     * its length, so a missing network never reads as this.
     */
    internal const val FROZEN_MS = 60_000L

    enum class Step { WAIT, REVIVE, DONE }

    /** Whether a [gapMs] between two reads of the clock means JemRec was
     *  held back ([FROZEN_MS]). */
    internal fun frozen(gapMs: Long): Boolean = gapMs >= FROZEN_MS

    /**
     * Whether JemRec is still kept awake [sinceStartMs] into a watch run by
     * [owner] - the cable's service, or the USB state's job. The tick reads
     * the clock since boot, which runs on while the phone sleeps, so a gap
     * read once nothing keeps the phone awake for JemRec may be that sleep,
     * and no hold-back. Not past the wake lock's backstop ([AWAKE_MS]); nor
     * once the owner has let the watch go - the service stopped, the job
     * stopped by Android, whose wake lock went with it - for the restart
     * runs on, and a process with nothing of its own running may be denied
     * its wake locks: once cached and idle ("Cached inactive processes are
     * never allowed to hold wake locks"), and in Doze below a bound
     * foreground service unless on Doze's allowlist (AOSP
     * PowerManagerService.setWakeLockDisabledStateLocked; 1.14's second
     * review of fixes, L1). So a freeze that outlasts the USB state's job goes
     * untold: on Android 12 and 13 Android stops the job silently and JemRec
     * hears of it at the thaw - told only where the tick reads before the
     * job's cancel, as it did on the 12 AVD; the clock cannot tell the rest
     * of that gap from sleep (decided, 2026-12-03; 1.14's third review of
     * fixes, B L1). From 14 the unanswered stop is an ANR that kills JemRec,
     * the tick with it (the 16 AVD, 2026-12-04; 1.14's fourth review of
     * fixes, B L3).
     */
    internal fun keptAwake(owner: Job?, sinceStartMs: Long): Boolean = owner?.isActive != false && sinceStartMs < AWAKE_MS

    /**
     * Whether the recorder ran through a gap [fromMs] on (the clock since
     * boot): it [answers], and no launch command returned here after the
     * gap's first two ticks ([startedSince]) - the tick due a second on is
     * where a freeze began at the latest, the second its slack. Two gaps
     * begin seconds before their freeze can: one after a look that waited
     * out a ping's timeouts (two freezes back to back and a ping that hung),
     * and the first, counted from the watch's last look up across the look
     * that confirmed the recorder gone and, for a USB state, adbd's reads. A
     * recorder started in those seconds and then frozen through reads as
     * started inside: told, not hidden (1.14's fifth review of fixes, A n3).
     * Only JemRec starts the recorder (DaemonLauncher), so one that answers
     * and was not started since was started before the gap - up by then,
     * or seconds into it on its own (1.14's sixth review of fixes, A n2).
     * One started later
     * came up inside it - at the thaw, by a revive that ran on before the
     * tick did (the tick's wait counts uptime, which stops in deep sleep),
     * or in the short wakes of a gap the phone slept - and the restart was
     * held back until then; a ping cannot tell when the recorder came up.
     * The call path reads it so (CallMonitorService.cutSince), by the same
     * comparison. [answers] is asked only of a recorder not started since
     * (1.14's fourth review of fixes, A L3).
     */
    internal suspend fun ranThrough(fromMs: Long, startedSince: (Long) -> Boolean, answers: suspend () -> Boolean): Boolean =
        !startedSince(fromMs + 2 * TICK_MS) && answers()

    /**
     * [work], with the clock since boot ([now]) read beside it on [ticker]'s
     * threads: at once, then every [TICK_MS], then once more as the work
     * ends. Each gap of [FROZEN_MS] or more between two reads - the first
     * counted from [since], the watch's last look - is told to [onFrozen]
     * the moment it is read, while JemRec is kept [awake]: a freeze, however
     * long the work itself takes. From [since], so one between the look and
     * the work is read; once more at the end, so one the work's end cut
     * short is - the tick's own read, overdue at that moment, is cancelled
     * unread (1.14's second review of fixes, L2). The tick ends with the
     * work.
     * [onFrozen] may suspend - a look at the recorder - and holds the next
     * read back meanwhile; it runs to its end even as the work ends, which
     * waits for it: a gap read is always told, as before it could suspend
     * (1.14's fourth review of fixes, A L1).
     */
    internal suspend fun <T> ticking(
        since: Long,
        awake: () -> Boolean,
        onFrozen: suspend (gapMs: Long) -> Unit,
        now: () -> Long = SystemClock::elapsedRealtime,
        ticker: CoroutineContext = Dispatchers.Default,
        work: suspend () -> T,
    ): T = coroutineScope {
        val last = AtomicLong(since)
        suspend fun read() {
            val at = now()
            val gap = at - last.getAndSet(at)
            if (frozen(gap) && awake()) withContext(NonCancellable) { onFrozen(gap) }
        }
        val tick = launch(ticker) {
            while (true) {
                read()
                delay(TICK_MS)
            }
        }
        try {
            work()
        } finally {
            withContext(NonCancellable) {
                tick.cancelAndJoin()
                read()
            }
        }
    }

    /**
     * Whether a recorder found gone is noted as a cable's stopped adbd
     * ([stoppedAdbd]), which has the next revive switch Wireless debugging
     * off and on whatever it has done on this Wi-Fi before. A cable's watch,
     * always. A USB state's run only where [adbd] reads stopped now - that is
     * what the note is for: the Honor's charging only leaves adbd stopped, as
     * an unplug does, also with Wireless debugging on (review round 2). Not
     * otherwise: USB_STATE also comes as a boot completes, where no cable
     * stopped anything, and a run alongside the cable's watch would set the
     * note again after that watch's revive had used it up (review round 1);
     * a running adbd needs no switching, and one off between starts is
     * started by the revive's switch-on. [adbd] is read only for a USB state.
     */
    internal fun notesStoppedAdbd(trigger: Trigger, adbd: () -> AdbdState.State): Boolean =
        trigger == Trigger.CABLE || adbd() == AdbdState.State.STOPPED

    /** One look at the recorder, [sinceMs] into a watch of [windowMs]. */
    internal fun next(sinceMs: Long, recorderUp: Boolean, windowMs: Long = WATCH_MS): Step = when {
        !recorderUp -> Step.REVIVE
        sinceMs >= windowMs -> Step.DONE
        else -> Step.WAIT
    }

    /** Whether a cable stopped adbd and nothing has started it since. */
    fun stoppedAdbd(context: Context): Boolean = Prefs.of(context).getBoolean(KEY_STOPPED_ADBD, false)

    /** What a cable did is over: a revive switched Wireless debugging off
     *  and on, which starts adbd, or found the recorder up. */
    fun forget(context: Context) {
        val prefs = Prefs.of(context)
        if (prefs.getBoolean(KEY_STOPPED_ADBD, false)) prefs.edit { remove(KEY_STOPPED_ADBD) }
    }

    /** The daemon said a cable went in or came out ([what]), or Android said
     *  the USB state changed ([trigger] USB_STATE). Returns when the recorder
     *  is known to be fine, or has been given every chance to be. */
    suspend fun watch(context: Context, what: String?, trigger: Trigger = Trigger.CABLE) {
        Log.i(TAG, "cable: ${what ?: "changed"}; watching the recorder")
        ReviveLog.note(context, "cable: ${what ?: "changed"}; watching")
        val start = SystemClock.elapsedRealtime()
        // The service's job or the USB state's: once it is let go, Android
        // may stop keeping the phone awake for this ([keptAwake]).
        val owner = currentCoroutineContext()[Job]
        // The last look that found the recorder up: a gap from it to the one
        // that found it gone is the restart's first ([bringBack]).
        var lastLook = start
        while (true) {
            val since = SystemClock.elapsedRealtime() - start
            // Confirmed, not one ping: a ping that fails against a live
            // recorder would end the watch before the kill lands, and leave
            // nothing watching when it does.
            val up = CaptureDaemon.isRunningConfirmed(context)
            ReviveLog.note(context, "cable: ${since} ms in, recorder ${if (up) "up" else "gone"}")
            when (next(since, up, windowFor(trigger))) {
                Step.WAIT -> {
                    lastLook = SystemClock.elapsedRealtime()
                    delay(CHECK_MS)
                }
                Step.DONE -> {
                    Log.i(TAG, "cable: the recorder is unaffected")
                    return
                }
                Step.REVIVE -> {
                    Log.w(TAG, "cable: the recorder went ${since / 1000.0} s into the watch; starting adbd and the recorder again")
                    if (notesStoppedAdbd(trigger) { AdbdState.read() }) {
                        Prefs.of(context).edit { putBoolean(KEY_STOPPED_ADBD, true) }
                    }
                    // Not to be cut off half way by a STOP to the service -
                    // the recorder switched off, say: between Wireless
                    // debugging's off and on, or between the old recorder's
                    // end and the new one's start.
                    withContext(NonCancellable) { bringBack(context, start, lastLook, trigger, owner) }
                    return
                }
            }
        }
    }

    /**
     * The recorder brought back: [ATTEMPTS] revives, then the keep-alive.
     * [start] is when the watch began (elapsedRealtime), for the time the
     * warning says; [lastLook] when it last found the recorder up, or began;
     * [trigger] what woke the watch, for the hand-over; [owner] the watch's
     * owner ([keptAwake]).
     *
     * WARNS THE MOMENT THE PHONE LETS JEMREC RUN AGAIN
     *
     * The attempts run [ticking], from [lastLook]: the recorder is down from
     * then on until an attempt starts it, so a gap of [FROZEN_MS] or more
     * warns as it is read, unless the recorder ran through it (below). Measured
     * on the Honor, 2026-10-25 15:36-15:43: frozen three seconds after the
     * cable, thawed for half a minute at 15:38, frozen again mid-restart - so
     * waiting for the restart to finish before warning meant no warning
     * until the app was opened, seven minutes on. Warning at the first thaw
     * says so while it is happening; the finished restart then updates the
     * same notification with the whole time, without a second sound - while
     * JemRec is still kept awake ([keptAwake]): past it the time to the end
     * may be sleep, and the freeze's own warning stands with its time
     * (1.14's third review of fixes, A L2).
     *
     * Not where the recorder ran through the gap ([ranThrough]): it answers
     * when JemRec runs again, and was started before the gap - in the
     * restart's tail, or by a start whose launch command returned just
     * before it, or reached adbd before it and returned inside it (read
     * either way: DaemonLauncher.launchedAtBootMs) - so it recorded
     * through it, and "a call could go unrecorded" would be false (1.14's
     * third review of fixes, B n5). One ping: a ping that fails against a
     * live recorder tells the freeze, as before the look. That gap ends what
     * an earlier one began: the restart was done before it, so the earlier
     * warning stands with its own time, and the update at the end does not
     * count the gap as held back (1.14's fourth review of fixes, A L2) - a
     * later gap that finds the recorder down again warns anew, from the
     * cable.
     *
     * Not before the recorder went: a watch frozen after a cable that
     * changed nothing - a charger pulled with the screen off, on "Manage
     * automatically" - held nothing back that mattered, and saying a restart
     * was held up when the recorder ran all along would be false. Until 1.14
     * each look read its own gap, with that rule; the tick from the last look
     * up reads the same gap, so one rule has them both (1.14's second
     * review of fixes, L2).
     */
    private suspend fun bringBack(context: Context, start: Long, lastLook: Long, trigger: Trigger, owner: Job?) {
        val heldBack = AtomicBoolean(false)
        val back = ticking(
            since = lastLook,
            awake = { keptAwake(owner, SystemClock.elapsedRealtime() - start) },
            onFrozen = { gap ->
                val from = SystemClock.elapsedRealtime() - gap
                if (ranThrough(from, { DaemonLauncher.startedSince(it, sinceBoot = true) }) { CaptureDaemon.isRunning(context) }) {
                    heldBack.set(false)
                    Log.i(TAG, "cable: ${gap / 1000} s went by between two reads of the clock; the recorder answers, so it ran through them")
                    ReviveLog.note(context, "cable: $gap ms between two reads, the recorder up")
                } else {
                    heldBack.set(true)
                    Log.w(TAG, "cable: ${gap / 1000} s went by between two reads of the clock; the phone held JemRec back")
                    ReviveLog.note(context, "cable: held back $gap ms between two reads")
                    BackgroundKill.warnHeldBack(context, SystemClock.elapsedRealtime() - start)
                }
            },
        ) {
            for (attempt in 1..ATTEMPTS) {
                ReviveLog.note(context, "cable: attempt $attempt")
                if (CaptureDaemon.revive(context)) return@ticking attempt
                if (attempt < ATTEMPTS) delay(RETRY_MS)
            }
            null
        }
        if (back != null) {
            val took = SystemClock.elapsedRealtime() - start
            Log.i(TAG, "cable: the recorder is back (attempt $back, ${took / 1000} s after the cable)")
            ReviveLog.note(context, "cable: back (attempt $back, $took ms)")
            // The whole time, from the cable, in the warning a freeze put up -
            // after the tick's last read, which may have found one - while
            // that time is all JemRec's, kept awake.
            if (heldBack.get() && keptAwake(owner, took)) {
                ReviveLog.note(context, "cable: held back, $took ms in all")
                BackgroundKill.warnHeldBack(context, took)
            }
            return
        }
        // Off Wi-Fi, most likely. The keep-alive retries with backoff, the
        // Wi-Fi watch fires when there is some, and either starts adbd the
        // way this would have (see stoppedAdbd).
        Log.w(TAG, "cable: the recorder is not back yet; leaving it to the keep-alive")
        ReviveLog.note(context, "cable: not back after $ATTEMPTS attempts; keep-alive")
        RecorderLifecycle.followUp(context, trigger, alive = false)
    }
}
