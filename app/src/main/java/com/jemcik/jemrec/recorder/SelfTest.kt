package com.jemcik.jemrec.recorder

import android.content.Context
import android.util.Log
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.answering.EmergencyPause
import com.jemcik.jemrec.audio.AudioStream
import com.jemcik.jemrec.calls.CallLogLookup
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.calls.KnownCallers
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.calls.VoipCallNotes
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.capture.DebugNotificationCleaner
import com.jemcik.jemrec.recordings.MonoCallsSetting
import com.jemcik.jemrec.system.ShellGrant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import com.jemcik.jemrec.rethrowingCancellation
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Does this phone record calls, right now?
 *
 * WHAT IT REPLACED, AND WHY THAT HAD TO GO
 *
 * The old self-test was the transport's acceptance check: it ran `id` over an
 * ADB shell session and passed only on uid=2000(shell). That was the right
 * question while the transport was the thing being proven, and it stopped being
 * the right question the moment ADB became a bootstrap that closes itself. The
 * app now shuts the ADB session as soon as the recorder is up, so the healthy
 * steady state has no session at all - and the check reported FAIL, "not
 * connected - pair and connect first", directly beneath a panel saying
 * "Recorder running. No ADB session. Normal."
 *
 * A diagnostic that reads FAIL when everything is fine is worse than none. It
 * teaches you to ignore it, and then it is there for the day it matters.
 *
 * WHAT IT CHECKS NOW
 *
 * The chain a call actually travels: the recorder answers, it can open a
 * capture, and audio comes out of it. Over loopback, so it needs no ADB, no
 * Wi-Fi and no permission - the same conditions a real call is recorded under.
 *
 * AND THE LINK THAT CHAIN LEFT OUT: NOTICING THE CALL
 *
 * A diagnostic that reads PASS when calls are being lost is worse still, and
 * this one did. A call is recorded only if the daemon's call watch hears it
 * start, and nothing above asks whether it does. A user's phone showed the gap:
 * "PASS - a call would be recorded" while every call after the first went
 * unrecorded, because the daemon's watch had been garbage-collected (see
 * CallWatch.callWatch). So the daemon is now asked what its watch has heard, and
 * that is held against the phone's own call log - a call the log has and the
 * watch never heard is a FAIL, whatever the capture says. The log needs
 * READ_CALL_LOG, which is optional; without it everything else still runs and
 * the report says what it could not check.
 *
 * It writes no file. The stream is read and dropped, so there is nothing to
 * clean up afterwards and no stray recording to explain.
 */
object SelfTest {

    private const val TAG = "JemRec"

    /** Enough to prove audio is flowing, short enough not to feel like a wait. */
    internal const val PACKETS_WANTED = 5

    /** No capture, or one cut short: the recorder refused it, or ended it,
     *  for a call (Commands, 'R'; its SideCapture). */
    private const val DURING_A_CALL = "the capture did not start, or was stopped for a call. " +
        "During a call this is expected: the call keeps the capture"
    private const val TIMEOUT_MS = 6_000L

    /** A recording with no call up may be one whose call ended a moment ago:
     *  the daemon takes about two seconds to confirm an end. Asked again after
     *  this long before it counts as stuck. */
    private const val STUCK_RECHECK_MS = 4_000L

    /**
     * Jitter only. The log dates a call when telecom creates it, and the watch
     * can only hear of it after that - it rings or dials once it exists - so a
     * heard call always has an event at or after its log date. This was ten
     * seconds, and that was a blind spot, not a margin: a call placed nine
     * seconds after the last one ended passed as heard on a deaf watch
     * (measured on the emulator, the two calls back to back).
     */
    internal const val HEARD_SLACK_MS = 2_000L

    private const val RESTART = "Restart the phone, then open JemRec on Wi-Fi."

    data class Result(val passed: Boolean, val report: String)

    suspend fun run(context: Context): Result = withContext(Dispatchers.IO) {
        val lines = mutableListOf<String>()

        val answer = CaptureDaemon.answer(context)
            ?: return@withContext Result(
                passed = false,
                report = buildString {
                    appendLine("FAIL - the recorder is not answering")
                    appendLine()
                    appendLine("Nothing is listening on 127.0.0.1:${CaptureDaemon.PORT}.")
                    appendLine("Connect to any Wi-Fi - it restarts on its own.")
                },
            )
        lines += "recorder:  answering on 127.0.0.1:${CaptureDaemon.PORT}"
        val current = CaptureDaemon.isCurrent(context, answer)
        if (!current) lines += "build:     ${answer.build}, older than this app"

        val outcome = timed(TIMEOUT_MS) {
            // A recorder with a call up or being recorded hangs up at once
            // rather than open a second call capture beside the call's (its
            // Commands, 'R'): nothing at all arrives, and the stream says
            // "nothing to read" as it opens. Its watch says whether that was
            // the call; anything else is said as it was before.
            val opened = try {
                AudioStream(CaptureDaemon.connect(context))
            } catch (e: java.io.EOFException) {
                if (duringACall(CaptureDaemon.watch(context))) throw CallTookTheCapture()
                error(e.message.orEmpty())
            }
            opened.use { stream ->
                // The first packet carries the OpusHead. Without it there
                // is no container to write, so a capture that cannot
                // produce one cannot record a call either.
                val config = stream.readPacket()
                if (config == null && duringACall(CaptureDaemon.watch(context))) {
                    // Cut before its first packet by a call that began.
                    throw CallTookTheCapture()
                }
                require(config != null && config.isConfig) {
                    "no config packet; the capture did not start"
                }
                lines += "codec:     ${stream.codecId}"
                // The form the recorder was asked for (MonoCallsSetting): a
                // recorder that refuses mono records in stereo and says so
                // in its own log, which this cannot see.
                lines += "capture:   asked for in " + if (MonoCallsSetting.of(context)) "mono (Phone calls in mono)" else "stereo"
                lines += "config:    ${config.data.size} bytes"

                var packets = 0
                var bytes = 0
                while (packets < PACKETS_WANTED) {
                    val packet = stream.readPacket() ?: break
                    if (packet.isConfig) continue
                    packets++
                    bytes += packet.data.size
                }
                // Cut short: a call that began during the test ends its
                // capture before the call's own opens (the recorder's
                // Calls.beginRecording, 1.13.1). Said as the call's, as a
                // test refused at a call's start is, never as a pass.
                if (cutByACall(packets, if (packets < PACKETS_WANTED) CaptureDaemon.watch(context) else null)) {
                    throw CallTookTheCapture()
                }
                require(packets > 0) { "the capture opened but produced no audio" }
                // Short with no call: the capture stopped by itself, and a
                // call recorded on it would stop the same way. Until 1.13.1
                // this passed on whatever got through (its review).
                require(packets == PACKETS_WANTED) { "the capture stopped after $packets of $PACKETS_WANTED packets" }
                lines += "audio:     $packets packets, $bytes bytes"
            }
        }

        when {
            // Null means the timeout won: the capture opened but audio did
            // not come, or did not come fast enough. During a real call that is
            // expected - the recording has the voice-call source, and a
            // diagnostic must not be allowed to disturb it.
            outcome == null -> return@withContext Result(
                passed = false,
                report = buildString {
                    appendLine("FAIL - the recorder did not answer in time")
                    appendLine()
                    lines.forEach { appendLine(it) }
                    appendLine()
                    appendLine("If a call is in progress this is expected: the")
                    appendLine("recording has the audio source, and the call keeps it.")
                },
            )

            outcome.exceptionOrNull() is CallTookTheCapture -> return@withContext Result(
                passed = false,
                report = buildString {
                    appendLine("FAIL - ${whyTheCallTookIt(context)}")
                    appendLine()
                    lines.forEach { appendLine(it) }
                },
            )
            outcome.isFailure -> {
                Log.w(TAG, "self-test failed", outcome.exceptionOrNull())
                return@withContext Result(
                    passed = false,
                    report = buildString {
                        appendLine("FAIL - ${outcome.exceptionOrNull()?.message}")
                        appendLine()
                        lines.forEach { appendLine(it) }
                    },
                )
            }
        }

        // The capture works. Whether anything will ever start it is the
        // daemon's call watch, asked about next.
        val problem = watchProblem(context, current, lines)
        Result(
            passed = problem == null,
            report = buildString {
                appendLine(
                    if (problem != null) "FAIL - $problem"
                    else "PASS - ${verdict(CaptureDaemon.currentMode(context), VoipApps.anyRecorded(context))}",
                )
                appendLine()
                lines.forEach { appendLine(it) }
            },
        )
    }

    /** Whether the recorder's watch says a call is up or being recorded:
     *  what a capture refused, or cut short, is put down to. */
    internal fun duringACall(watch: CaptureDaemon.Watch?): Boolean =
        watch != null && (watch.inCall || watch.recordingSince > 0)

    /** Whether a test that read [packets] of the five it wants was cut
     *  short by a call - [watch] read after the stream ended. */
    internal fun cutByACall(packets: Int, watch: CaptureDaemon.Watch?): Boolean =
        packets < PACKETS_WANTED && duringACall(watch)

    /** The capture refused, or cut short, with the recorder's watch saying a
     *  call is up (CallTookTheCapture). */
    private class CallTookTheCapture : Exception("a call took the capture")

    /**
     * Why the recorder said a call took the capture: the call, if the phone
     * has one. If it has none, the recorder may have lost a call's end -
     * asked again after STUCK_RECHECK_MS, as watchProblem asks, so a call
     * that ended a moment ago is not taken for one; still up, said in
     * watchProblem's words (stuckWords). Until 1.13.1 every refusal read as
     * "During a call", and a stuck call flag - which the recorder refuses on -
     * could never reach watchProblem's own check (1.13.1's review).
     */
    private suspend fun whyTheCallTookIt(context: Context): String {
        if (CaptureDaemon.callInProgress(context)) return DURING_A_CALL
        delay(STUCK_RECHECK_MS)
        val again = CaptureDaemon.watch(context)
        if (again != null && duringACall(again) && !CaptureDaemon.callInProgress(context)) return stuckWords(again)
        return "the capture did not start: a call had just ended. Run the self-test again"
    }

    /** A recorder that believes a call is up when the phone has none. */
    private fun stuckWords(watch: CaptureDaemon.Watch): String = if (watch.recordingSince > 0) {
        "a recording has run since ${at(watch.recordingSince)} with no call in progress. $RESTART"
    } else {
        "the recorder thinks a call is still going on, and none is. $RESTART"
    }

    /**
     * What is wrong with the daemon's call watch, or null if nothing is.
     * Adds what it learns to the report on the way.
     */
    private suspend fun watchProblem(
        context: Context,
        current: Boolean,
        lines: MutableList<String>,
    ): String? {
        val watch = CaptureDaemon.watch(context)
        if (watch == null) {
            if (current) return "the recorder would not say whether it hears calls"
            // Every build too old to give this report is one whose watch could
            // be garbage-collected: it may be deaf right now, and nothing short
            // of a call can tell. A revive replaces it, so one is asked for now
            // rather than at the next keep-alive tick, up to fifteen minutes on.
            RecorderLifecycle.arm(context, Trigger.SELF_TEST)
            return "this recorder is an older build that can stop noticing calls. " +
                "JemRec replaces it as soon as the phone is on Wi-Fi."
        }
        lines += "watching:  since ${at(watch.since)}"
        if (!watch.watching) return "the recorder is not watching for calls. $RESTART"
        if (!watch.looperOk) return "the recorder has stopped handling calls. $RESTART"
        lines += "heard:     " + calls(watch.offHooks) +
            if (watch.lastOffHook > 0) ", last at ${at(watch.lastOffHook)}" else ""

        // A daemon that missed a push records by the wrong rule - or, since it
        // fails closed, not at all - and still passes everything above. One
        // round trip puts it right.
        val wanted = CaptureDaemon.currentMode(context)
        when {
            watch.mode == wanted -> lines += "mode:      ${modeName(wanted)}"
            CaptureDaemon.sendMode(context) ->
                lines += "mode:      ${modeName(wanted)} (was ${modeName(watch.mode)}, corrected)"
            else -> return "the recorder is set to \"${modeName(watch.mode)}\", " +
                "not \"${modeName(wanted)}\""
        }

        // The other settings, as the keep-alive keeps them (SettingsSync):
        // the quality and the call form, which nothing below looks at, and
        // a messenger list or an answering machine switched off here but
        // still on in the recorder - sent again. The checks below then read
        // the recorder as it is after, and do not put it right twice.
        val sync = keepSettings(context, watch, lines)
        notTaken(sync, SettingsSync.answeringOn(context)).takeIf { it.isNotEmpty() }?.let { failed ->
            return "the recorder would not take JemRec's ${failed.joinToString { it.word }}. $RESTART"
        }
        val now = if (sync == null || sync.stale.isEmpty()) watch else CaptureDaemon.watch(context) ?: watch

        // A daemon that believes a call is up when none is has lost the end of
        // one - unless it ended a moment ago and the daemon is still confirming
        // it, which takes about two seconds. So it is asked twice.
        if (duringACall(watch) && !CaptureDaemon.callInProgress(context)) {
            delay(STUCK_RECHECK_MS)
            val again = CaptureDaemon.watch(context)
            if (again != null && duringACall(again) &&
                !CaptureDaemon.callInProgress(context)
            ) {
                return stuckWords(again)
            }
        }

        messengerCalls(context, now, lines)?.let { return it }
        callTracking(context, now, lines)?.let { return it }
        answeringMachine(context, now, lines)?.let { return it }

        when {
            !CallLogLookup.granted(context) ->
                lines += "missed:    not checked (no call log access)"
            CaptureDaemon.callInProgress(context) ->
                lines += "missed:    not checked during a call"
            else -> {
                val starts = runCatching { CallLogLookup.callStartsSince(context, watch.since) }
                    .onFailure { Log.w(TAG, "self-test: could not read the call log", it) }
                    .getOrNull()
                if (starts == null) {
                    lines += "missed:    not checked (call log unreadable)"
                } else {
                    unheardCall(starts, watch.lastEvent)?.let {
                        return "the recorder did not notice the call at ${at(it)}. " +
                            "It is running, but not hearing calls. $RESTART"
                    }
                    lines += "missed:    none in the call log"
                }
            }
        }
        return null
    }

    /**
     * The settings but the mode sent again where the recorder holds them
     * otherwise (SettingsSync), said on a line; null where nothing was
     * compared. Not with a recorder before 1.14, which says none of them:
     * each would read as sent again with nothing out of step, and a revive
     * replaces it, settings and all (1.14's review round 1, A L7).
     */
    internal suspend fun keepSettings(
        context: Context,
        watch: CaptureDaemon.Watch,
        lines: MutableList<String>,
    ): SettingsSync.Outcome? {
        if (watch.quality == null) {
            lines += "settings:  not compared - the recorder is older than this app"
            return null
        }
        val sync = SettingsSync.keepInStep(context, watch, skip = setOf(SettingsSync.Setting.MODE))
        sync?.words()?.let { lines += "settings:  $it" }
        return sync
    }

    /** What the recorder would not take that fails the test: a greeting
     *  not taken with the answering machine off costs no call - said on the
     *  settings line, and the test passes, as before 1.14. Off as the
     *  keep-alive reads it ([SettingsSync.Wanted.answeringOn]: switched on
     *  with a greeting), so the two never judge one recorder apart. */
    internal fun notTaken(sync: SettingsSync.Outcome?, answeringOn: Boolean): List<SettingsSync.Setting> =
        sync?.failed.orEmpty().filterNot { it == SettingsSync.Setting.GREETING && !answeringOn }

    /**
     * Messenger calls (VoipApps): switched on here, armed in the daemon? A
     * daemon that was never told, or whose audio policy Android refused,
     * records no messenger call and says nothing about it - the one failure
     * of messenger calls that would otherwise be silent. One push puts a
     * daemon that missed the list right, as for the mode.
     */
    private suspend fun messengerCalls(context: Context, watch: CaptureDaemon.Watch, lines: MutableList<String>): String? {
        if (!VoipApps.supported(context)) {
            lines += "messenger: not possible - Android here does not let the recorder copy call audio"
            return null
        }
        val enabled = VoipApps.enabled(context)
        if (enabled.isEmpty()) {
            lines += "messenger: none switched on"
            return null
        }
        val labels = messengerNames(enabled)
        if (watch.voipApps == null) {
            return "this recorder is too old to record messenger calls. $RESTART"
        }
        if (watch.voipApps != enabled.size || !watch.voipArmed) {
            val fixed = CaptureDaemon.setVoipApps(context) &&
                CaptureDaemon.watch(context)?.let { it.voipApps == enabled.size && it.voipArmed } == true
            if (!fixed) {
                return "messenger calls are switched on for $labels, but the recorder is not ready " +
                    "to record them. $RESTART"
            }
            lines += "messenger: armed for $labels (corrected)"
        } else {
            lines += "messenger: armed for $labels"
        }
        if (VoipCallNotes.enabled(context)) {
            if (!DebugNotificationCleaner.accessGranted(context)) {
                return "Show who called is on, but JemRec no longer has notification access, so " +
                    "messenger callers will not be named. Turn Show who called off and on again."
            }
            lines += "names:     from the apps' call notifications"
        }
        return null
    }

    /**
     * Exact call tracking (CallTracking): on here, allowed by the daemon, and
     * in force for this app? Off is simply said; a daemon that has not allowed
     * it is told again.
     */
    private suspend fun callTracking(context: Context, watch: CaptureDaemon.Watch, lines: MutableList<String>): String? {
        if (!CallTracking.enabled(context)) {
            lines += "tracking:  off"
            return null
        }
        if (watch.tracking == null) {
            lines += "tracking:  not yet - the recorder is older than this app"
            return null
        }
        val corrected = !watch.tracking && CaptureDaemon.setTracking(context)
        if (!watch.tracking && !corrected) {
            return "exact call tracking is on, but the recorder could not allow it. ${trackingFix()}"
        }
        // checkOpNoThrow: unsafeCheckOpNoThrow's name again from Android 16,
        // the same call underneath on 12 and since (AOSP AppOpsManager).
        val inForce = runCatching {
            context.getSystemService(android.app.AppOpsManager::class.java).checkOpNoThrow(
                "android:manage_ongoing_calls", android.os.Process.myUid(), context.packageName,
            ) == android.app.AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
        if (!inForce) {
            return "exact call tracking is on, but Android has not allowed it for JemRec. ${trackingFix()}"
        }
        lines += "tracking:  on" + if (corrected) " (corrected)" else ""
        return null
    }

    /**
     * What to do about tracking the recorder could not allow. On an OPPO,
     * OnePlus or realme phone with its switch off the shell may not change an
     * app-op (ShellGrant; CallVault measured `appops set` refused there), so a
     * restart alone would only be refused again.
     */
    private fun trackingFix(): String =
        if (ShellGrant.switchMayBeOff()) "In Developer options, turn on ${ShellGrant.SWITCH}. $RESTART" else RESTART

    /**
     * The answering machine: switched on here, and does the recorder know it,
     * and hold the greeting? A recorder that does not is given both again.
     */
    private suspend fun answeringMachine(context: Context, watch: CaptureDaemon.Watch, lines: MutableList<String>): String? {
        if (!AnsweringMachine.enabled(context)) {
            lines += "answering: off"
            return null
        }
        if (watch.answer == null) {
            lines += "answering: not yet - the recorder is older than this app"
            return null
        }
        var ok = watch.answer && watch.greeting == true
        if (!ok) {
            CaptureDaemon.syncGreeting(context)
            CaptureDaemon.setAnswering(context)
            ok = CaptureDaemon.watch(context)?.let { it.answer == true && it.greeting == true } == true
            if (!ok) return "the answering machine is on, but the recorder does not have it. $RESTART"
        }
        lines += "answering: on, after ${AnsweringMachine.delay(context)} s, " +
            when {
                // Left out of what is recorded, they are not answered at all.
                !AnsweringMachine.strangersAtOnce(context) || !CallRules.otherNumbers(context) -> ""
                KnownCallers.canTell(context) -> "strangers at once, "
                else -> "strangers the same (no call log or contacts to tell them by), "
            } + "greeting in the recorder" +
            (EmergencyPause.pausedUntil(context)?.let { ", paused after an emergency call until ${at(it)}" } ?: "")
        return null
    }

    /**
     * The latest call the log has that the watch did not hear, or null.
     *
     * Every call the log is asked for (see CallLogLookup.callStartsSince) went
     * off-hook here, which reaches the watch as an event at or after the moment
     * the log dates the call. So a watch whose last event is older than the
     * latest call's start, by more than a little slack, never heard it. Only the
     * latest needs asking about: the watch hears in order, so an event after it
     * covers every call before it.
     */
    internal fun unheardCall(callStarts: List<Long>, lastEvent: Long): Long? {
        val latest = callStarts.maxOrNull() ?: return null
        return latest.takeIf { lastEvent < it - HEARD_SLACK_MS }
    }

    /** What a pass means in [mode], with a messenger switched on or none. */
    internal fun verdict(mode: Int, messengers: Boolean): String = when (mode) {
        CaptureDaemon.MODE_AUTOMATIC -> "a call would be recorded"
        CaptureDaemon.MODE_ON_DEMAND -> "you would be asked to record a call"
        CaptureDaemon.MODE_AUTOMATIC_APPS, CaptureDaemon.MODE_ON_DEMAND_APPS -> when {
            !messengers -> "the recorder works; phone calls are off, and no messenger is switched on"
            mode == CaptureDaemon.MODE_AUTOMATIC_APPS -> "a messenger call would be recorded; phone calls are off"
            else -> "you would be asked to record a messenger call; phone calls are off"
        }
        else -> "the recorder works; recording is off"
    }

    /** In the app's own words for the modes - see MainScreen. */
    private fun modeName(mode: Int): String = when (mode) {
        CaptureDaemon.MODE_AUTOMATIC -> "automatic"
        CaptureDaemon.MODE_ON_DEMAND -> "asks first"
        CaptureDaemon.MODE_AUTOMATIC_APPS -> "automatic, phone calls off"
        CaptureDaemon.MODE_ON_DEMAND_APPS -> "asks first, phone calls off"
        else -> "off"
    }

    private fun calls(n: Int): String = if (n == 1) "1 call" else "$n calls"

    /** "14:05" today, "3 Oct 14:05" before that. */
    private fun at(millis: Long): String {
        val then = Calendar.getInstance().apply { timeInMillis = millis }
        val now = Calendar.getInstance()
        val today = then.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
            then.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
        return SimpleDateFormat(if (today) "HH:mm" else "d MMM HH:mm", Locale.US).format(Date(millis))
    }
}

/**
 * [block]'s outcome, or null if [timeoutMs] ran out first. The time running
 * out is a cancellation, and was caught with the block's own failures: the
 * self-test said "FAIL - Timed out waiting for 6000 ms" where its own words
 * for a slow recorder were meant (read from the code, 2026-11-14).
 */
internal suspend fun <T> timed(timeoutMs: Long, block: suspend () -> T): Result<T>? =
    withTimeoutOrNull(timeoutMs) { runCatching { block() }.rethrowingCancellation() }

/** The messengers [enabled] (packages), as Settings names them: two
 *  Telegrams are two (issue #93), where their label said "Telegram" twice. */
internal fun messengerNames(enabled: Set<String>): String =
    enabled.mapNotNull { VoipApps.byPackage(it)?.settingsName }.joinToString(", ")
