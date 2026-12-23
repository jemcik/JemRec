package com.jemcik.jemrec.capture

import android.content.Context
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.calls.CallLogLookup
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.recordings.MonoCallsSetting
import com.jemcik.jemrec.system.ThisPhone

/**
 * Copy a report, on Diagnostics: this phone, the settings that decide how a
 * call is recorded - Phone calls in mono among them since 1.13
 * (issue #145) - and, since 1.17.1, whether any is left out: that calls were
 * missing by Whose calls to record took a question and four days to find
 * (issue #186). Then the recorder's own account of the last call it
 * recorded (the daemon's CallReport) - which way it was recorded, how loud
 * each side came out, what was playing - and, since 1.12, of the last call in
 * a switched-on messenger it did not take, and why (NotTaken). For a report
 * on GitHub about a call that came out wrong on a phone the developer does not have: a Galaxy M34's
 * Wi-Fi call came out with one side (issue #37), and nothing on the phone
 * could say why. Nothing about calls or people goes in: the recorder's part
 * names no number and no one, and this part only the phone and its settings:
 * whether any calls are left out, never whose, nor how many contacts are in
 * the list.
 */
object LastCallReport {

    /** Reads the chosen contacts: not on the main thread. */
    fun text(context: Context, appVersion: String, recorder: String?): String {
        val automatic = RecordingMode.of(context) == RecordingMode.AUTOMATIC
        return text(
            appVersion = appVersion,
            phone = ThisPhone.phone,
            android = ThisPhone.android,
            automatic = automatic,
            phoneCalls = PhoneCallsSetting.of(context),
            whoseCalls = whoseCalls(
                automatic = automatic,
                phoneCalls = PhoneCallsSetting.of(context),
                contacts = CallRules.contacts(context),
                otherNumbers = CallRules.otherNumbers(context),
                chosen = { CallRules.chosen(context).size },
                allowed = CallLogLookup.granted(context) && CallLogLookup.photosGranted(context),
            ),
            messengerApps = VoipApps.enabled(context).sorted(),
            tracking = CallTracking.enabled(context),
            answering = AnsweringMachine.enabled(context),
            monoCalls = MonoCallsSetting.of(context),
            recorder = recorder,
        )
    }

    /**
     * Whose calls to record, as the report says it: "every call" and "no
     * call" where Settings' row says so (rulesSummary), by the same rule
     * (CallRules.lets); "not used for recording" with phone calls off, as the
     * row: whom the answering machine answers they still say. [allowed]:
     * JemRec may read the call log and the contacts, which the rules wait
     * for. Pure.
     */
    internal fun whoseCalls(
        automatic: Boolean,
        phoneCalls: Boolean,
        contacts: CallRules.Contacts,
        otherNumbers: Boolean,
        chosen: () -> Int,
        allowed: Boolean,
    ): String = when {
        !phoneCalls -> "not used for recording"
        !automatic -> "asks about each"
        contacts == CallRules.Contacts.ALL && otherNumbers -> "every call"
        !allowed -> "every call (no call log or contacts access)"
        else -> when (CallRules.lets(contacts, otherNumbers, chosen())) {
            CallRules.Lets.ALL -> "every call"
            CallRules.Lets.SOME -> "some left out"
            CallRules.Lets.NONE -> "no call"
        }
    }

    /** Pure: the report from what was read. [recorder]: the recorder's
     *  part, null when it could not be had. */
    internal fun text(
        appVersion: String,
        phone: String,
        android: String,
        automatic: Boolean,
        phoneCalls: Boolean,
        whoseCalls: String,
        messengerApps: List<String>,
        tracking: Boolean,
        answering: Boolean,
        monoCalls: Boolean,
        recorder: String?,
    ): String = buildString {
        appendLine("JemRec $appVersion - call report")
        appendLine(ThisPhone.line(phone, android))
        appendLine(
            "Settings: automatic recording " + (if (automatic) "on" else "off") +
                "; phone calls " + (if (phoneCalls) "on" else "off") +
                "; whose calls to record: " + whoseCalls +
                "; messenger calls " + (messengerApps.joinToString(", ").ifEmpty { "off" }) +
                "; exact call tracking " + (if (tracking) "on" else "off") +
                "; answering machine " + (if (answering) "on" else "off") +
                // The setting, worded as its neighbours are: "phone calls in
                // mono" read as the call's own form, which a call that fell
                // back to stereo was not (1.13's review). The call's form is
                // in its own lines below.
                "; phone calls in mono " + (if (monoCalls) "on" else "off"),
        )
        append(
            recorder ?: "Recorder: could not be asked - it is not running, or it is older than this app.",
        )
    }.trimEnd()
}
