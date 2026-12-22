package com.jemcik.jemrec.recorder

import android.content.Context
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.answering.Greeting
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.recordings.MonoCallsSetting
import com.jemcik.jemrec.recordings.QualitySetting

/**
 * The recorder's settings kept in step with the app's. Each is sent once at
 * a push (DaemonClient.pushMode) or a change, and a send can fail - the
 * recorder's eight sessions all taken, a handshake read past its 3 s. Until
 * 1.14 nothing sent it again: an Off lost so left the recorder recording
 * calls with JemRec off until a setting changed or a recorder started afresh
 * (1.13.5's review, low 3; read from the code, not seen on a phone). The
 * recorder now says each setting it holds in its watch reply, in the form
 * the app sends it, and every revive that finds the current recorder up -
 * the keep-alive's runs, JemRec on or off - and every self-test sends again
 * what differs: one round trip when nothing does.
 *
 * Each is sent by the same call the app's own change makes, which reads the
 * setting when it sends, one send at a time (DaemonClient's modeSends and
 * settingSends): a change the user makes meanwhile is never undone by an
 * older reading.
 */
internal object SettingsSync {

    /** When a setting the recorder missed reaches it, as the screens say:
     *  the keep-alive's run (RecorderKeepAlive, every 15 minutes, which
     *  Android may put off in Doze) sends it again, or a recorder's start
     *  sends every one (DaemonClient.pushMode). */
    const val NEXT_CHECK = "at JemRec's next check, usually within 15 minutes"

    /** In the order a push sends them (DaemonClient.pushMode): the greeting
     *  before the answering machine that plays it. */
    enum class Setting(val word: String) {
        MODE("mode"),
        MESSENGERS("messenger apps"),
        TRACKING("call tracking"),
        QUALITY("quality"),
        FORM("call form"),
        GREETING("greeting"),
        ANSWERING("answering machine"),
    }

    /** The app's side of each, in the recorder's forms. */
    data class Wanted(
        val mode: Int,
        val messengers: String,
        val tracking: Boolean,
        val quality: String,
        val form: String,
        val greeting: Greeting.Id,
        val answering: String,
    ) {
        val answeringOn: Boolean get() = switchedOn(answering)
    }

    /** The answering machine switched on: the first field of its wire form
     *  (AnsweringMachine.wire), as the recorder reads it. */
    private fun switchedOn(answering: String): Boolean = answering.substringBefore(',') == "1"

    fun answeringOn(context: Context): Boolean = switchedOn(AnsweringMachine.wire(context))

    /** Reads the greeting whole (Greeting.id): not on the main thread. */
    fun wanted(context: Context): Wanted = Wanted(
        mode = DaemonClient.currentMode(context),
        messengers = VoipApps.wire(context),
        tracking = CallTracking.enabled(context),
        quality = QualitySetting.wire(context),
        form = MonoCallsSetting.wire(context),
        greeting = Greeting.id(context),
        answering = AnsweringMachine.wire(context),
    )

    /**
     * The settings [watch] shows the recorder holding otherwise than
     * [wanted], in [Setting]'s order. One the reply does not carry - a
     * recorder before 1.14 - counts as differing: sending it is what every
     * start does anyway. The greeting, with the answering machine off, only
     * to drop one the app no longer has: one the recorder could not take
     * (a full phone) was read and sent again, up to 2.9 MB, at every revive
     * for a machine that plays it to no one (1.14's review round 1, A n3);
     * the machine switched on brings it (AnswerController.push).
     */
    fun stale(watch: DaemonClient.Watch, wanted: Wanted): List<Setting> = buildList {
        if (watch.mode != wanted.mode) add(Setting.MODE)
        if (watch.voipList != wanted.messengers) add(Setting.MESSENGERS)
        if (watch.tracking != wanted.tracking) add(Setting.TRACKING)
        if (watch.quality != wanted.quality) add(Setting.QUALITY)
        if (watch.form != wanted.form) add(Setting.FORM)
        if (watch.greetingId?.same(wanted.greeting) != true && (wanted.answeringOn || wanted.greeting.bytes == 0L)) {
            add(Setting.GREETING)
        }
        if (watch.answering != wanted.answering) add(Setting.ANSWERING)
    }

    /** What a look found: the settings that differed, and those of them
     *  the recorder would not take. */
    data class Outcome(val stale: List<Setting>, val failed: List<Setting>) {
        /** For a log line: null when nothing differed. */
        fun words(): String? = when {
            stale.isEmpty() -> null
            failed.isEmpty() -> "sent again: " + stale.joinToString { it.word }
            else -> "sent again: " + stale.joinToString { it.word } +
                "; not taken: " + failed.joinToString { it.word }
        }
    }

    /** Sends [setting] as the app's own change would. */
    private suspend fun send(context: Context, setting: Setting): Boolean = when (setting) {
        Setting.MODE -> DaemonClient.sendMode(context)
        Setting.MESSENGERS -> DaemonClient.setVoipApps(context)
        Setting.TRACKING -> DaemonClient.setTracking(context)
        Setting.QUALITY -> DaemonClient.setQuality(context)
        Setting.FORM -> DaemonClient.setCallForm(context)
        Setting.GREETING -> DaemonClient.syncGreeting(context)
        Setting.ANSWERING -> DaemonClient.setAnswering(context)
    }

    /**
     * Read the recorder's settings ([watch], else asked now) and send again
     * each that differs, but [skip]; null when there is no reply to judge by
     * - a recorder busy, or one too old for the watch: the next look tries
     * again.
     */
    suspend fun keepInStep(
        context: Context,
        watch: DaemonClient.Watch? = null,
        skip: Set<Setting> = emptySet(),
    ): Outcome? {
        val seen = watch ?: DaemonClient.watch(context) ?: return null
        val stale = stale(seen, wanted(context)).filterNot { it in skip }
        val failed = stale.filterNot { send(context, it) }
        return Outcome(stale, failed)
    }
}
