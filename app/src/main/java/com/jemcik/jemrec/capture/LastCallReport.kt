package com.jemcik.jemrec.capture

import android.content.Context
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.recordings.MonoCallsSetting
import com.jemcik.jemrec.system.ThisPhone

/**
 * Copy a report, on Diagnostics: this phone, the settings that decide how a
 * call is recorded - Phone calls in mono among them since 1.13
 * (issue #145) - and the recorder's own account of the last call it
 * recorded (the daemon's CallReport) - which way it was recorded, how loud
 * each side came out, what was playing - and, since 1.12, of the last call in
 * a switched-on messenger it did not take, and why (NotTaken). For a report on GitHub about a call
 * that came out wrong on a phone the developer does not have: a Galaxy M34's
 * Wi-Fi call came out with one side (issue #37), and nothing on the phone
 * could say why. Nothing about calls or people goes in: the recorder's part
 * names no number and no one, and this part only the phone and its settings.
 */
object LastCallReport {

    fun text(context: Context, appVersion: String, recorder: String?): String = text(
        appVersion = appVersion,
        phone = ThisPhone.phone,
        android = ThisPhone.android,
        messengerApps = VoipApps.enabled(context).sorted(),
        tracking = CallTracking.enabled(context),
        answering = AnsweringMachine.enabled(context),
        monoCalls = MonoCallsSetting.of(context),
        recorder = recorder,
    )

    /** Pure: the report from what was read. [recorder]: the recorder's
     *  part, null when it could not be had. */
    internal fun text(
        appVersion: String,
        phone: String,
        android: String,
        messengerApps: List<String>,
        tracking: Boolean,
        answering: Boolean,
        monoCalls: Boolean,
        recorder: String?,
    ): String = buildString {
        appendLine("JemRec $appVersion - call report")
        appendLine(ThisPhone.line(phone, android))
        appendLine(
            "Settings: messenger calls " + (messengerApps.joinToString(", ").ifEmpty { "off" }) +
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
