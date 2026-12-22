package com.jemcik.jemrec.answering

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs

/**
 * The answering machine, from the app's side: the user's settings, and the
 * decision, while a call rings, whether to answer it and when.
 *
 * THE APP DECIDES WHO; THE RECORDER DECIDES WHEN. The recorder (the daemon's
 * AnswerMachine) answers a ringing call only on a go-ahead from here, and runs
 * the timer itself, because this app can be frozen while the dialer is in
 * front. Every doubt here means no go-ahead: recording keeps a call when
 * unsure, because a recording can be deleted later - an answered call cannot
 * be unanswered, so here the default flips.
 *
 * Proven on an Honor (Snapdragon, Android 17), 2026-10-22: answered from the
 * shell, the greeting heard in full by a caller on another phone, the room
 * kept out by the mute, the message recorded. Other chips are what the
 * diagnostics (AnswerDiagnostics) find out, phone by phone.
 */
object AnsweringMachine {

    private const val KEY_ON = "answer_on"
    private const val KEY_DELAY = "answer_delay_s"
    private const val KEY_DND_SHORT = "answer_dnd_short"
    private const val KEY_STRANGERS_AT_ONCE = "answer_strangers_at_once"
    private const val KEY_LONGEST = "answer_longest_s"
    private const val KEY_BEEP = "answer_beep"
    private const val KEY_SIM = "answer_sim"
    private const val KEY_ROUTE = "answer_route"
    private const val KEY_ROUTES_BY_PATH = "answer_routes_by_path"
    private const val KEY_VOLTE_CLEARED = "answer_volte_cleared"

    /** Seconds of ringing before it answers. 5 suits taking every call as a
     *  message; below the carrier's own voicemail timer, always. */
    val DELAYS = listOf(5, 10, 15, 20, 25, 30)
    const val DEFAULT_DELAY = 20

    /** About two rings: Do Not Disturb would silence the call anyway. */
    const val DND_DELAY = 5

    /** The longest message, in seconds; [NO_LIMIT] runs until the caller
     *  hangs up, or has been silent half a minute (the recorder's
     *  AnswerMachine.SILENCE_HANGUP_MS). */
    const val NO_LIMIT = 0
    const val SILENCE_HANGUP_SECONDS = 30
    val LONGEST = listOf(30, 60, 120, NO_LIMIT)
    const val DEFAULT_LONGEST = 60

    /** Which SIM's calls it answers, with two: the default SIM for calls
     *  until the user picks; "both"; or one SIM's phone-account id. */
    const val SIM_DEFAULT = "default"
    const val SIM_BOTH = "both"

    fun enabled(context: Context): Boolean = Prefs.of(context).getBoolean(KEY_ON, false)

    fun setEnabled(context: Context, on: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY_ON, on) }
    }

    fun delay(context: Context): Int =
        Prefs.of(context).getInt(KEY_DELAY, DEFAULT_DELAY).takeIf { it in DELAYS } ?: DEFAULT_DELAY

    fun setDelay(context: Context, seconds: Int) {
        require(seconds in DELAYS)
        Prefs.of(context).edit { putInt(KEY_DELAY, seconds) }
    }

    /** With Do Not Disturb silencing the call: after about two rings (true,
     *  the default), or the same delay as always. */
    fun dndShort(context: Context): Boolean = Prefs.of(context).getBoolean(KEY_DND_SHORT, true)

    fun setDndShort(context: Context, short: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY_DND_SHORT, short) }
    }

    /** A caller in neither the contacts nor the calls the user has made
     *  (KnownCallers) is answered as soon as the phone rings, or after the
     *  same delay as everyone (false, the default). Not one of [DELAYS]:
     *  those are for everyone, and a phone that answers everyone at once
     *  never rings. Discussion #104. */
    fun strangersAtOnce(context: Context): Boolean = Prefs.of(context).getBoolean(KEY_STRANGERS_AT_ONCE, false)

    fun setStrangersAtOnce(context: Context, atOnce: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY_STRANGERS_AT_ONCE, atOnce) }
    }

    fun longest(context: Context): Int =
        Prefs.of(context).getInt(KEY_LONGEST, DEFAULT_LONGEST).takeIf { it in LONGEST } ?: DEFAULT_LONGEST

    fun setLongest(context: Context, seconds: Int) {
        require(seconds in LONGEST)
        Prefs.of(context).edit { putInt(KEY_LONGEST, seconds) }
    }

    /** A beep after the greeting tells the caller when to speak; off, they
     *  hear the greeting alone. A greeting made elsewhere can end in a tone
     *  of its own (discussion #146). */
    fun beep(context: Context): Boolean = Prefs.of(context).getBoolean(KEY_BEEP, true)

    fun setBeep(context: Context, on: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY_BEEP, on) }
    }

    fun sim(context: Context): String = Prefs.of(context).getString(KEY_SIM, SIM_DEFAULT) ?: SIM_DEFAULT

    fun setSim(context: Context, sim: String) {
        Prefs.of(context).edit { putString(KEY_SIM, sim) }
    }

    /** How the greeting reaches the caller on this phone, for a call on its
     *  voice path - one through the mixer gets the call-screening route
     *  whatever this (the recorder's CallDecisions.greetingRoute): "music"
     *  (Qualcomm's in-call music, proven on the Honor) unless a test call
     *  found that only the call-screening route works here. */
    fun route(context: Context): String {
        settleUpdates(context)
        return Prefs.of(context).getString(KEY_ROUTE, ROUTE_MUSIC) ?: ROUTE_MUSIC
    }

    /**
     * Once, at the first read after the update to 0.31, where the route
     * followed the call (AnswerDiagnostics.resetsForRoutesByPath): a phone a
     * failed test moved to the call-screening route, though it has in-call
     * music, goes back to in-call music, and its test results go, so its
     * settings say it is not tested, and why, and a test call tells again. Before 0.31
     * one route served every call, and a test over Wi-Fi Calling - through
     * the mixer on a Galaxy S23, and filed as VoLTE there - failed on in-call
     * music and moved it, leaving its VoLTE callers on a route that reached
     * nobody (2026-11-13). In one write with its mark, so it is done once.
     */
    @Synchronized
    fun settleRoutesByPath(context: Context) {
        val prefs = Prefs.of(context)
        if (prefs.getBoolean(KEY_ROUTES_BY_PATH, false)) return
        val route = prefs.getString(KEY_ROUTE, ROUTE_MUSIC) ?: ROUTE_MUSIC
        val reset = AnswerDiagnostics.resetsForRoutesByPath(route, AnswerDiagnostics.stageOne(context))
        val results = if (reset) AnswerDiagnostics.resultKeys(context) else emptyList()
        prefs.edit {
            if (reset) {
                putString(KEY_ROUTE, ROUTE_MUSIC)
                results.forEach { remove(it) }
                AnswerDiagnostics.noteCleared(this, AnswerDiagnostics.Cleared.ROUTES)
            }
            putBoolean(KEY_ROUTES_BY_PATH, true)
        }
        if (reset) {
            Log.i("JemRec", "answer: back on in-call music for a call's voice path since 0.31; the tests before it cleared")
        }
    }

    /**
     * What an update does once to the answering machine's settings, at the
     * first read after it, before anything reads them: 0.31's route by the
     * call's path ([settleRoutesByPath]), then 1.0's: a test result filed
     * under VoLTE goes (AnswerDiagnostics.volteKeys), as a test over Wi-Fi
     * Calling was filed there until 0.31. Under one lock, so a reader in
     * between cannot see the one step without the other, and in one write
     * with its mark each. Where anything went, the screens say why
     * (AnswerDiagnostics.Cleared) until a test is filed again.
     */
    @Synchronized
    fun settleUpdates(context: Context) {
        settleRoutesByPath(context)
        val prefs = Prefs.of(context)
        if (prefs.getBoolean(KEY_VOLTE_CLEARED, false)) return
        val clear = AnswerDiagnostics.volteKeys(prefs.all)
        prefs.edit {
            clear.forEach { remove(it) }
            if (clear.isNotEmpty()) AnswerDiagnostics.noteCleared(this, AnswerDiagnostics.Cleared.VOLTE)
            putBoolean(KEY_VOLTE_CLEARED, true)
        }
        if (clear.isNotEmpty()) {
            Log.i("JemRec", "answer: the VoLTE test cleared, as a Wi-Fi Calling test could be filed there before 0.31")
        }
    }

    fun setRoute(context: Context, route: String) {
        require(route == ROUTE_MUSIC || route == ROUTE_SCREENING)
        Prefs.of(context).edit { putString(KEY_ROUTE, route) }
    }

    const val ROUTE_MUSIC = "music"
    const val ROUTE_SCREENING = "screening"

    /** "on,seconds,route", as the recorder reads it (its AnswerSettings).
     *  On only with a greeting to play: otherwise there is nothing to say. */
    fun wire(context: Context): String = wire(
        on = enabled(context) && Greeting.present(context),
        longest = longest(context),
        route = route(context),
    )

    internal fun wire(on: Boolean, longest: Int, route: String): String = "${if (on) 1 else 0},$longest,$route"

    /** What is known about a ringing call and the phone, for [decide]. */
    data class Ringing(
        val enabled: Boolean,
        val greeting: Boolean,
        val recorderOn: Boolean,
        val trackingOn: Boolean,
        /** Other calls Telecom has besides this one: call waiting. */
        val otherCalls: Int,
        val roaming: Boolean,
        /** The rules on whose calls to record would keep this caller: true,
         *  false, or null when the caller could not be identified. */
        val rulesKeep: Boolean?,
        /** Do Not Disturb would silence this call. */
        val dndSilences: Boolean,
        val delay: Int,
        val dndShort: Boolean,
        /** The call is on a SIM this answers on. */
        val simAllowed: Boolean,
        /** Another app is in a call - a messenger, VoIP, a meeting - which
         *  answering would take the user out of, and the mute silence. The
         *  recorder asks again, seeing more than this app can. */
        val otherAppCall: Boolean = false,
        /** The call is marked as an emergency service calling back. */
        val emergencyCallback: Boolean = false,
        /** The user called an emergency number within a day (EmergencyPause). */
        val emergencyPaused: Boolean = false,
        val strangersAtOnce: Boolean = false,
        /** The user knows this caller (KnownCallers): true, false for a
         *  stranger, or null when it cannot be told - and when nobody
         *  asked, with [strangersAtOnce] off. */
        val known: Boolean? = null,
    )

    /** The go-ahead to send, or why there is none. */
    sealed interface Decision {
        data class Answer(val delaySeconds: Int) : Decision
        data class No(val why: String) : Decision
    }

    /**
     * Answer a ringing call, and after how long? Pure, for the tests. Every
     * "no" is the safe side: the call rings on, as if JemRec were not there.
     */
    fun decide(r: Ringing): Decision = when {
        !r.enabled -> Decision.No("switched off")
        !r.greeting -> Decision.No("no greeting recorded")
        !r.recorderOn -> Decision.No("recording is switched off")
        !r.trackingOn -> Decision.No("exact call tracking is off")
        r.otherCalls > 0 -> Decision.No("another call is up")
        r.otherAppCall -> Decision.No("a messenger or meeting call is up")
        r.emergencyCallback -> Decision.No("an emergency service may be calling back")
        r.emergencyPaused -> Decision.No("paused after an emergency call")
        r.roaming -> Decision.No("roaming")
        !r.simAllowed -> Decision.No("not a SIM it answers on")
        r.rulesKeep == null -> Decision.No("the caller could not be identified")
        !r.rulesKeep -> Decision.No("whose calls to record leaves this caller out")
        // Only one known to be a stranger: a caller who cannot be told from a
        // contact rings as long as a contact does. Before Do Not Disturb,
        // whose delay is the longer of the two.
        r.strangersAtOnce && r.known == false -> Decision.Answer(0)
        r.dndSilences && r.dndShort -> Decision.Answer(minOf(DND_DELAY, r.delay))
        else -> Decision.Answer(r.delay)
    }
}
