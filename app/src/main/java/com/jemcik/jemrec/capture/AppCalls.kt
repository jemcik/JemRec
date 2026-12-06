package com.jemcik.jemrec.capture

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.telecom.Call
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.rethrowingCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Apps' own calls - self-managed ones: WhatsApp, Meet - as CallTracker sees
 * them, told to the recorder (1.13.5, tmp/torn-tail/PLAN.md, option C).
 *
 * WHY. Where Telecom says an app is in a call while a phone call has turned
 * "communication", the recorder must know whether that app's call is in
 * front. Telecom's yes can be stale (issue #159), so 1.13.4 read its list
 * with `dumpsys telecom` each time: 57-253 ms, and about 40-50 ms of CPU a
 * second while a call sat on the mixer with a stale yes (a Galaxy S23,
 * 2026-12-01). CallTracker is given every app's call too
 * (android.telecom.INCLUDE_SELF_MANAGED_CALLS, as ShizuCallRecorder and BCR
 * declare it) - the calls in that same list: Telecom adds and removes them for
 * in-call services where it adds them to the list and takes them out
 * (CallsManager.addCall and removeCall, android17-release).
 *
 * WHAT IS TOLD. While Telecom keeps the tracker bound - any call up - and
 * exact call tracking is on, from Android 14 (before it the recorder never
 * asks: Checks.phoneCallInMixer), to a recorder whose pong says it takes
 * them: a picture each second, at each change of an app's call, and at each
 * change of the audio mode - how many apps' calls are in front of a phone
 * call, how many ring, how many there are, and when it was made. It is made
 * on the main thread, behind the call states Telecom has sent there, and
 * stamped with SystemClock.elapsedRealtime, the recorder's clock too. The
 * recorder takes one only if made at or after its mode change, and only
 * while they keep coming (AppCallPicture), so one each second keeps it
 * fresh; the one at the mode's change saves the capture's first look most of
 * that second. A ringing one alone it does not take: Telecom shows an in-call
 * service an ANSWERED call as RINGING (ParcelableCallUtils.getParcelableState),
 * and its list counted ANSWERED in front - there the recorder reads the list.
 * Nor where an app's calls are kept from the tracker - another user's or
 * profile's account, or one that says so (Platform.hiddenFromTrackers).
 *
 * Nothing else of these calls is touched here: they are never counted,
 * logged, ruled or answered as phone calls (CallTracker sends them here
 * first, and nowhere else).
 */
internal object AppCalls {

    private const val TAG = "JemRec"

    /** Each second while bound: the recorder's picture is live for 2.5 s
     *  (AppCallPicture.LIVE_MS). */
    @VisibleForTesting
    internal var tickMs = 1_000L

    /**
     * The states of a call that is not in front of an active or dialing one
     * - the recorder's NOT_IN_FRONT (Checks.appCallInFront: RINGING,
     * SIMULATED_RINGING, ON_HOLD, DISCONNECTING, DISCONNECTED, ABORTED) as an
     * in-call service is shown them: ON_HOLD as HOLDING, ABORTED as
     * DISCONNECTED, ANSWERED as RINGING (ParcelableCallUtils.getParcelableState,
     * android17-release, read 2026-12-01).
     */
    private val NOT_IN_FRONT = setOf(
        Call.STATE_RINGING,
        Call.STATE_SIMULATED_RINGING,
        Call.STATE_HOLDING,
        Call.STATE_DISCONNECTING,
        Call.STATE_DISCONNECTED,
    )

    /** What the recorder is told. */
    data class Picture(val inFront: Int, val ringing: Int, val total: Int) {
        val words: String get() = "$total, $inFront in front, $ringing ringing"
    }

    /**
     * The picture of calls in [states]. A call DISCONNECTED is gone: Samsung
     * once failed to report a call's removal (BCR b86fa50), and Telecom's
     * list holds such a call only until it removes it.
     */
    fun picture(states: Collection<Int>): Picture {
        val up = states.filter { it != Call.STATE_DISCONNECTED }
        return Picture(
            inFront = up.count { it !in NOT_IN_FRONT },
            ringing = up.count { it == Call.STATE_RINGING },
            total = up.size,
        )
    }

    /** An app's own call, not a phone call. */
    fun isAppCall(call: Call): Boolean = call.details.hasProperty(Call.Details.PROPERTY_SELF_MANAGED)

    /** The apps' calls Telecom has given the tracker, and each one's state. */
    private val states = ConcurrentHashMap<Call, Int>()

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (states.containsKey(call)) {
                states[call] = state
                wake.trySend(Unit)
            }
        }
    }

    fun added(call: Call) {
        states[call] = call.details.state
        call.registerCallback(callback)
        wake.trySend(Unit)
    }

    /** True if [call] was an app's call given here. */
    fun removed(call: Call): Boolean {
        if (states.remove(call) == null) return false
        call.unregisterCallback(callback)
        wake.trySend(Unit)
        return true
    }

    /** The picture now. */
    fun current(): Picture = picture(states.values)

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var modes: AudioManager.OnModeChangedListener? = null

    /** What sends a picture, made at the given SystemClock.elapsedRealtime:
     *  the recorder over loopback. True taken, false refused, null with no
     *  recorder answering (DaemonClient.appCalls). */
    @VisibleForTesting
    internal var send: suspend (Context, Picture, Long) -> Boolean? = { context, p, madeAt ->
        CaptureDaemon.appCalls(context, p.inFront, p.ringing, p.total, madeAt)
    }

    /** Whether the recorder running takes pictures (its pong); null with
     *  none answering. */
    @VisibleForTesting
    internal var takes: suspend (Context) -> Boolean? = { CaptureDaemon.takesAppCalls(it) }

    /** A recorder that takes none, or would not take one, is asked again
     *  this much later: one replaced mid-call by a newer one is then told.
     *  One not answering at all, or hanging up on a picture, is asked at
     *  the next tick, as before the first: down while it is started again,
     *  mid-call, and told as soon as it is back - not half a minute of
     *  Telecom's list after a revive. Six or seven times a run on each
     *  Android 14+ AVD, 2026-12-02, that was a refusal, and said so as a
     *  warning. */
    private const val ASK_AGAIN_MS = 30_000L

    /** Bound by Telecom (CallTracker.onCreate): tell until [stop]. */
    @Synchronized
    fun start(context: Context) {
        if (job != null) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val app = context.applicationContext
        // The mode's change, from the same dispatch as the recorder's: a
        // picture right after it, on the main thread behind the call
        // states Telecom sent before it changed the mode (CallsManager
        // tells InCallController before CallAudioManager).
        modes = runCatching {
            AudioManager.OnModeChangedListener { wake.trySend(Unit) }.also {
                app.getSystemService(AudioManager::class.java).addOnModeChangedListener(app.mainExecutor, it)
            }
        }.onFailure { Log.w(TAG, "calltrack: the audio mode's changes cannot be followed", it) }.getOrNull()
        job = scope.launch {
            var said = Picture(0, 0, 0)
            // Whether the recorder takes pictures: null until one answers.
            var taking: Boolean? = null
            var askedAt = 0L
            var warned = false
            while (isActive) {
                withTimeoutOrNull(tickMs) { wake.receive() }
                if (!CallTracking.enabled(app)) continue
                if (taking != true && (taking == null || SystemClock.elapsedRealtime() - askedAt >= ASK_AGAIN_MS)) {
                    taking = runCatching { takes(app) }.rethrowingCancellation().getOrNull()
                    askedAt = SystemClock.elapsedRealtime()
                }
                if (taking != true) continue
                val (now, madeAt) = withContext(Dispatchers.Main) { current() to SystemClock.elapsedRealtime() }
                if (now != said) {
                    Log.i(TAG, "calltrack: apps' calls: ${now.words}")
                    said = now
                }
                val took = runCatching { send(app, now, madeAt) }.rethrowingCancellation().getOrNull()
                if (took == null) {
                    // Down, or hung up on it: its pong asked again at the
                    // next tick (ASK_AGAIN_MS).
                    taking = null
                } else if (!took) {
                    // Replaced by one that takes none: asked again later.
                    taking = false
                    askedAt = SystemClock.elapsedRealtime()
                    if (!warned) {
                        Log.w(TAG, "calltrack: the recorder did not take the apps' calls; it reads Telecom's list instead")
                        warned = true
                    }
                }
            }
        }
    }

    /** Unbound (CallTracker.onDestroy): Telecom has no call left. */
    @Synchronized
    fun stop(context: Context) {
        job?.cancel()
        job = null
        val _ = modes?.let { listener ->
            runCatching {
                context.applicationContext.getSystemService(AudioManager::class.java).removeOnModeChangedListener(listener)
            }
        }
        modes = null
        states.keys.forEach { val _ = runCatching { it.unregisterCallback(callback) } }
        states.clear()
    }
}
