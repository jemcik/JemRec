package com.jemcik.jemrec.capture

import android.content.Context
import android.telecom.Call
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.util.Log
import com.jemcik.jemrec.answering.AnswerConditions
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.answering.EmergencyPause
import com.jemcik.jemrec.answering.Greeting
import com.jemcik.jemrec.calls.CallLedger
import com.jemcik.jemrec.calls.CallLogLookup
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.calls.CoverageHistory
import com.jemcik.jemrec.calls.KnownCallers
import com.jemcik.jemrec.calls.PhoneNumbers
import com.jemcik.jemrec.calls.TelecomAccount
import com.jemcik.jemrec.recorder.RecorderSwitch
import com.jemcik.jemrec.recordings.RecordingSaver
import com.jemcik.jemrec.rethrowingCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Telecom's own account of each phone call, as it happens - see CallTracking.
 *
 * Bound by Telecom for the length of each call, and only while exact call
 * tracking is on: the daemon allows MANAGE_ONGOING_CALLS for this app's uid
 * then, and takes it back when it is turned off. Being bound also keeps this
 * process at the front while a call is up, which is what lets the end of a
 * call be acted on here rather than only through the daemon's wake.
 *
 * It reads; it never answers or holds a call - the answering machine is the
 * recorder's doing, on a go-ahead from here (decideAnswer) - and ends one
 * only for the machine whose recorder was lost mid-message, that call and no
 * other, by the call's own service (MessageHangUp, LiveCalls).
 *
 * Apps' own calls - self-managed: WhatsApp, Meet - come here too, since
 * 1.13.5 (android.telecom.INCLUDE_SELF_MANAGED_CALLS): each is handed to
 * AppCalls, which tells the recorder, before anything else sees it, and is
 * never counted, logged, ruled or answered as a phone call. [phoneCalls] is
 * Telecom's list without them.
 */
class CallTracker : InCallService() {

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = changed(call)
    }

    /** The calls the rules left out, so their end is noted as such. */
    private val leftOut = mutableSetOf<Long>()

    /** Emergency calls under way, so their end restarts the pause. */
    private val emergencyCalls = mutableSetOf<Long>()

    override fun onCreate() {
        super.onCreate()
        AppCalls.start(this)
    }

    override fun onDestroy() {
        AppCalls.stop(this)
        super.onDestroy()
    }

    /** Telecom's calls but apps' own (AppCalls). */
    private fun phoneCalls(): Int = calls.count { !AppCalls.isAppCall(it) }

    override fun onCallAdded(call: Call) {
        // An app's own call: AppCalls's alone.
        if (AppCalls.isAppCall(call)) {
            AppCalls.added(call)
            return
        }
        call.registerCallback(callback)
        LiveCalls.added(call)
        // Before anything else, tracking on or not: the answering machine
        // stands down for a day after it (EmergencyPause).
        if (EmergencyPause.isEmergency(this, call)) {
            emergencyCalls += call.details.creationTimeMillis
            EmergencyPause.noteCall(this)
        }
        // Switched off, and bound all the same - the daemon could not be told
        // to withdraw the permission yet: off means off, nothing is kept.
        if (!CallTracking.enabled(this)) return
        changed(call)
        // Whose calls to record, asked once for both: the contacts lookup is
        // the costly part of each, and the two must judge the caller alike.
        val number = PhoneNumbers.of(call.details.handle)
        val contacts = mutableMapOf<String, CallLogLookup.Contact>()
        val keeps = lazy { CallRules.verdict(applicationContext, number, contacts) }
        decideEarly(call, keeps)
        // After the rules' own, whose answer it takes from the cache; and
        // Telecom's name as it is by then, as its own lookup may still run
        // when the call comes (Call.Details.getContactDisplayName).
        decideAnswer(call, keeps) {
            val details = call.details
            val hidden = details.handlePresentation == TelecomManager.PRESENTATION_RESTRICTED
            KnownCallers.known(applicationContext, number, hidden, details.contactDisplayName, contacts)
        }
    }

    /**
     * The answering machine: should the recorder answer this ringing call,
     * and after how long? Decided here, where the caller is known while the
     * phone rings; the recorder runs the timer, and answers nothing without
     * this go-ahead. Off the main thread: the rules and Do Not Disturb both
     * read the contacts.
     */
    private fun decideAnswer(call: Call, keeps: Lazy<Boolean?>, known: () -> Boolean?) {
        val context = applicationContext
        if (!AnsweringMachine.enabled(context)) return
        if (call.details.callDirection != Call.Details.DIRECTION_INCOMING || call.details.state != Call.STATE_RINGING) return
        // Sent with the go-ahead, so one that comes too late for its own
        // ring is never taken for the next caller's. The recorder's clock:
        // since boot, the same in both processes, and a wall-clock step
        // before the go-ahead lands does not move it.
        val rangAt = android.os.SystemClock.elapsedRealtime()
        val others = phoneCalls() - 1
        val handle = call.details.handle
        val account = call.details.accountHandle?.id
        val emergencyCallback = EmergencyPause.isCallback(call.details)
        val telecomLast = EmergencyPause.telecomLast(call.details)
        // Kept, so the answering machine's screen and the self-test show the
        // pause that Telecom's record starts too.
        EmergencyPause.noteTelecom(context, telecomLast)
        scope.launch {
            // The SIMs as they are now, not as the settings screen last saw
            // them: the default can change, and a SIM come, in between.
            CaptureDaemon.sims(context)?.let { AnswerConditions.remember(context, it) }
            val decision = runCatching {
                AnsweringMachine.decide(
                    ringing(context, others, handle, account, keeps, known).copy(
                        emergencyCallback = emergencyCallback,
                        emergencyPaused = EmergencyPause.pausedUntil(context, telecomLast) != null,
                    ),
                )
            }.getOrElse { AnsweringMachine.Decision.No("could not decide: ${it.javaClass.simpleName}") }
            when (decision) {
                is AnsweringMachine.Decision.Answer -> {
                    Log.i(TAG, "calltrack: answering machine - answer after ${decision.delaySeconds} s")
                    goAheads.trySend(GoAhead(context, decision.delaySeconds * 1000, rangAt))
                }
                is AnsweringMachine.Decision.No -> Log.i(TAG, "calltrack: answering machine - not answering: ${decision.why}")
            }
        }
    }

    private fun ringing(
        context: Context,
        others: Int,
        handle: android.net.Uri?,
        account: String?,
        keeps: Lazy<Boolean?>,
        known: () -> Boolean?,
    ): AnsweringMachine.Ringing {
        val strangersAtOnce = AnsweringMachine.strangersAtOnce(context)
        return AnsweringMachine.Ringing(
            enabled = AnsweringMachine.enabled(context),
            greeting = Greeting.present(context),
            recorderOn = RecorderSwitch.isOn(context),
            trackingOn = CallTracking.enabled(context),
            otherCalls = others,
            // The default SIM's, not necessarily the ringing one's: the
            // app cannot read another SIM's without a phone permission.
            // Unknown counts as roaming: a call is never answered on a guess.
            roaming = runCatching {
                context.getSystemService(android.telephony.TelephonyManager::class.java).isNetworkRoaming
            }.getOrDefault(true),
            rulesKeep = keeps.value,
            dndSilences = AnswerConditions.dndSilences(context, handle),
            delay = AnsweringMachine.delay(context),
            dndShort = AnsweringMachine.dndShort(context),
            simAllowed = AnswerConditions.simAllowed(context, account),
            // Read from the audio mode, which is theirs while they run: since
            // 1.13.5 apps' calls through Telecom reach this service too, but
            // AppCalls alone, and messengers outside Telecom never do.
            otherAppCall = runCatching {
                context.getSystemService(android.media.AudioManager::class.java).mode ==
                    android.media.AudioManager.MODE_IN_COMMUNICATION
            }.getOrDefault(false),
            strangersAtOnce = strangersAtOnce,
            // Asked only where it decides anything: switched off, a call
            // costs no lookup it did not before.
            known = if (strangersAtOnce) known().also(::sayKnown) else null,
        )
    }

    /** What the caller was taken for, in the log: one answered late where
     *  *At once* is chosen, or at once where not expected, cannot be told
     *  from the delay alone. */
    private fun sayKnown(known: Boolean?) {
        // Each whole, as the emulator checks read them (LogLinesTest).
        Log.i(
            TAG,
            when (known) {
                true -> "calltrack: the caller is known - a contact, or called before"
                false -> "calltrack: the caller is a stranger"
                null -> "calltrack: the caller is not to be told from a stranger"
            },
        )
    }

    override fun onCallRemoved(call: Call) {
        if (AppCalls.removed(call)) return
        call.unregisterCallback(callback)
        LiveCalls.removed(call)
        // Telecom's last call gone: the call up is over, whatever the audio
        // mode says - a redial within the end-of-call tone never passes
        // normal (AOSP CallAudioModeStateMachine.OtherFocusState keeps the
        // call's mode through it; review round 29). Removed here at the
        // call's DISCONNECTED (AOSP main: android.telecom.Call.internalUpdate,
        // fireCallDestroyed, Phone.internalRemoveCall), the same state that
        // starts the tone (CallAudioManager.playToneForDisconnectedCall) -
        // read in AOSP. Only the last: a held call's other one hanging up
        // leaves a call up (CallTrackerTest, round 30).
        if (LiveCalls.none()) CallMonitorService.telecomOutAtMs = System.currentTimeMillis()
        val id = call.details.creationTimeMillis
        // The day is counted from the emergency call's end. The network can
        // mark one only once it is up: asked again here.
        if (emergencyCalls.remove(id) || EmergencyPause.isEmergency(this, call)) EmergencyPause.noteCall(this)
        wasActive -= id
        val wasLeftOut = leftOut.remove(id)
        if (wasLeftOut) {
            // A left-out call that rang and was never answered never went
            // off-hook, so the daemon's skip is still waiting for it - and
            // would take the next call, one the rules keep, instead. Taken
            // back whether or not tracking is still on.
            skips.trySend(applicationContext to false)
        }
        if (!CallTracking.enabled(this)) {
            // Switched off mid-call: nothing more is kept - but a call left
            // out on purpose is still noted as such, or the missed-call check
            // reports it, and the Calls tab marks it red.
            if (wasLeftOut) CallLedger.noteSkipped(this, id, call.details.callDirection == Call.Details.DIRECTION_INCOMING, 0)
            return
        }
        val ended = System.currentTimeMillis()
        CallTracking.update(this, id) { old -> TelecomAccount.ended(old ?: track(call), ended) }
        Log.i(TAG, "calltrack: call ended")
        if (wasLeftOut) {
            val tracked = CallTracking.calls(this).firstOrNull { it.id == id }
            CallLedger.noteSkipped(this, id, tracked?.incoming ?: true, tracked?.seconds ?: 0)
        }
        if (phoneCalls() == 0) collectSoon()
    }

    /** A state change: note an answer or a hang-up. */
    private fun changed(call: Call) {
        if (!CallTracking.enabled(this)) return
        val id = call.details.creationTimeMillis
        val now = System.currentTimeMillis()
        val change = when (call.details.state) {
            Call.STATE_ACTIVE -> TelecomAccount.Change.ACTIVE
            Call.STATE_DISCONNECTED -> TelecomAccount.Change.DISCONNECTED
            else -> TelecomAccount.Change.OTHER
        }
        CallTracking.update(this, id) { old ->
            TelecomAccount.changed(
                base = old ?: track(call),
                isNew = old == null,
                change = change,
                connectedAt = call.details.connectTimeMillis,
                wasActive = wasActive[id] == true,
                now = now,
            )
        }
        val becameActive = call.details.state == Call.STATE_ACTIVE && wasActive[id] != true
        wasActive[id] = call.details.state == Call.STATE_ACTIVE
        // A second call answered - a waiting one, or one the user placed -
        // while the answering machine may be taking a message on the first:
        // the user is back, and this call is theirs. Left to the machine, the
        // greeting would play into it, their microphone stay muted, and the
        // message's limit hang it up. Talking takes the message over, as
        // Talk to them does; with no message being taken the recorder
        // ignores it.
        if (becameActive && phoneCalls() > 1) {
            val context = applicationContext
            scope.launch {
                // Said as the notification's Talk says it (CallMonitorService):
                // unsaid, a Talk the recorder never took left no trace.
                val ok = CaptureDaemon.handOver(context, talk = true)
                Log.i(TAG, "calltrack: a second call answered: talk -> $ok")
            }
        }
    }

    /** Whether each call was active at its last change, so a repeat of
     *  ACTIVE is not counted as a second answer. */
    private val wasActive = mutableMapOf<Long, Boolean>()

    private fun track(call: Call): CallTracking.Tracked = CallTracking.Tracked(
        id = call.details.creationTimeMillis,
        incoming = call.details.callDirection == Call.Details.DIRECTION_INCOMING,
        // The number only with the call-log permission: the same consent the
        // call log needs, for the same information.
        number = if (CallLogLookup.granted(this)) PhoneNumbers.of(call.details.handle) else null,
        // Already answered, if Telecom says so: a call first seen here late -
        // tracking switched on mid-call, a service bound mid-call - is not
        // then taken for one nobody answered, and deleted as such.
        activations = listOfNotNull(call.details.connectTimeMillis.takeIf { it > 0 }),
        endedAt = 0L,
        // Both clocks read together, while the call is up and the phone
        // cannot sleep between them: nanoTime is the monotonic clock the
        // daemon stamps its packets with (AudioTimestamp.TIMEBASE_MONOTONIC
        // and System.nanoTime there). Issue #40: see PacketClock.
        clockOffset = System.currentTimeMillis() - System.nanoTime() / 1_000_000,
    )

    /**
     * Whose calls to record, before recording: a call the rules leave out is
     * known while it still rings (or as it is dialled), so the daemon is told
     * not to record it at all. Only for a call on its own - with another one
     * already up, the recording is shared and the saver splits it instead -
     * and only in automatic mode, where the rules apply. And only with the
     * call log and the contacts, as everywhere else that decides who a call
     * was with: without them a call is kept (TelecomAccount.skipEarly).
     */
    private fun decideEarly(call: Call, keeps: Lazy<Boolean?>) {
        val context = applicationContext
        val id = call.details.creationTimeMillis
        val skip = TelecomAccount.skipEarly(
            id = id,
            callsUp = phoneCalls(),
            now = System.currentTimeMillis(),
            tracked = { CallTracking.calls(context) },
            automatic = { CoverageHistory.automatic(context) },
            keeps = { keeps.value },
        )
        if (!skip) return
        leftOut += id
        Log.i(TAG, "calltrack: the rules leave this call out; telling the recorder")
        skips.trySend(context to true)
    }

    /**
     * The last call is over: collect what the daemon recorded, a few seconds
     * on, once it has finished the file. The daemon's own wake does the same
     * and usually first; this is for the times its wake does not land.
     */
    private fun collectSoon() {
        val context = applicationContext
        scope.launch {
            // Twice: the daemon ends its file only once the audio mode has
            // left the call, which can be seconds after Telecom says so - and
            // a file still being written is not fetched (the recorder lists
            // it as open since 1.16.1, Listing.open). Collecting twice is
            // harmless (RecordingSaver claims and checks).
            for (wait in COLLECT_AFTER_MS) {
                delay(wait)
                runCatching { RecordingSaver.reconcile(context) }.rethrowingCancellation()
                    .onFailure { Log.w(TAG, "calltrack: collecting after the call failed", it) }
            }
        }
    }

    private companion object {
        const val TAG = "JemRec"
        /** Five seconds after the last call, and fifteen after that. */
        val COLLECT_AFTER_MS = longArrayOf(5_000L, 15_000L)

        /** Not tied to the service: Telecom unbinds it the moment the last
         *  call goes, and the collection after it must still run. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** A go-ahead for the answering machine: the delay, and when the
         *  ring it is for was seen. */
        class GoAhead(val context: Context, val delayMs: Int, val rangAt: Long)

        /** Go-aheads, in order - like the skips, and on the same scope. */
        val goAheads = Channel<GoAhead>(Channel.UNLIMITED).also { channel ->
            scope.launch {
                for (go in channel) {
                    val state = CaptureDaemon.goAhead(go.context, go.delayMs, go.rangAt)
                    Log.i(TAG, "calltrack: answering machine go-ahead -> ${state ?: "the recorder did not take it"}")
                }
            }
        }

        /**
         * Skips (true) and their take-backs (false), to the daemon one at a
         * time and in the order they were decided. Launched separately, the
         * take-back of a call hung up at once could land first - and leave the
         * skip armed for the next call, one the rules keep.
         */
        val skips = Channel<Pair<Context, Boolean>>(Channel.UNLIMITED).also { channel ->
            scope.launch {
                for ((context, skip) in channel) {
                    if (!CaptureDaemon.skipCall(context, skip) && skip) {
                        Log.w(TAG, "calltrack: the recorder did not take the skip; the saver will delete it instead")
                    }
                }
            }
        }
    }
}

/**
 * The calls Telecom has given CallTracker, by id - their creation time -
 * held while each is up: what a message's call is ended by, that one call
 * and no other (MessageHangUp). Telecom binds the tracker only while exact
 * call tracking is on; off, this holds nothing. The tests' own through
 * [calls] and [end].
 */
internal object LiveCalls {
    private val live = java.util.concurrent.ConcurrentHashMap<Long, Call>()

    fun added(call: Call) {
        live[call.details.creationTimeMillis] = call
    }

    fun removed(call: Call) {
        live.remove(call.details.creationTimeMillis)
    }

    @androidx.annotation.VisibleForTesting
    internal var calls: () -> List<MessageHangUp.Up> = {
        live.map { (id, call) -> MessageHangUp.Up(id, call.details.state == Call.STATE_ACTIVE) }
    }

    /** A call on hold: then a ring's mode is a call ringing over it, which
     *  is still up (AOSP CallAudioModeStateMachine.OtherFocusState: a new
     *  ringing call goes to RingingFocusState unless the phone is at the
     *  ear; back to the held call's mode after; review round 25; read in
     *  AOSP, not produced). */
    @androidx.annotation.VisibleForTesting
    internal var held: () -> Boolean = { live.values.any { it.details.state == Call.STATE_HOLDING } }

    /** No call left in Telecom's list. */
    fun none(): Boolean = live.isEmpty()

    /** End the call [id]: true if it was there to end. */
    @androidx.annotation.VisibleForTesting
    internal var end: (Long) -> Boolean = { id -> live[id]?.let { it.disconnect(); true } ?: false }
}
