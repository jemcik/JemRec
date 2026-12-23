package com.jemcik.jemrec.capture

import android.content.Context
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.calls.MissedCalls
import com.jemcik.jemrec.calls.VoipApps

/**
 * Settings' "Phone calls": whether the phone's own calls are recorded, or
 * asked about, at all. On unless switched off. Off is for a phone that
 * records them itself (discussion #147): every one was kept twice. Messenger
 * calls, Google Meet's among them, go by [RecordingMode] either way, and the
 * answering machine by its own switch.
 *
 * The recorder is told, as the mode is (DaemonClient.currentMode), and never
 * opens a phone call's audio, but for one the answering machine takes, or a
 * question already up answered Record: with the phone's own recorder on the
 * same call, a second capture can cost either one a side, or its sound
 * (BCR's author, BCR #524). *Whose calls to record* set to nobody came near
 * it, and still recorded an outgoing call for a moment before the rules were
 * read.
 *
 * A change is for the calls after it, as the mode's is: a recording under way
 * is finished and kept.
 */
object PhoneCallsSetting {

    const val KEY = "record_phone_calls"

    fun of(context: Context): Boolean = Prefs.of(context).getBoolean(KEY, true)

    /** Whether any call is recorded or asked about: with phone calls off,
     *  only a messenger's - as the header has it (HeaderFacts.marks). */
    fun recordsCalls(context: Context): Boolean = of(context) || VoipApps.anyRecorded(context)

    /** Whether Ask first has some call to ask about: with none, what keeps
     *  its question down costs nothing (NotificationHealth, BatteryHealth). */
    fun asksAboutCalls(context: Context): Boolean =
        RecordingMode.of(context) == RecordingMode.ON_DEMAND && recordsCalls(context)

    fun set(context: Context, on: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY, on) }
        // Calls before this were made under the other rule.
        MissedCalls.coverageChanged(context)
    }
}
