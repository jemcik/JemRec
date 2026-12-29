package com.jemcik.jemrec.ui

import android.content.Context
import com.jemcik.jemrec.adb.AdbTransport
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.setup.SetupStep
import com.jemcik.jemrec.system.AdbdState
import com.jemcik.jemrec.system.GlobalSettings
import com.jemcik.jemrec.system.ThisPhone
import com.jemcik.jemrec.text.Words

/**
 * Copy a report, on setup's cards that can fail: this phone, where setup
 * stands, the two switches, and how the last connects went
 * (AdbTransport.attempts). Until 1.9 setup had none - Settings, where the
 * other reports are, opens only once setup is done - and #140 came with
 * an empty report, from a phone that paired and never connected. Like the
 * call report, nothing personal: no address, no network name, no service
 * name (adbd's carries the serial number), only ports and Android's words.
 *
 * Since #208 - a OnePlus 9R held on the Developer options card while its
 * user says they were on, and its report empty - also the three settings
 * as JemRec is given them, adbd's state and the mark (Read): what helps
 * tell the causes apart. Developer options turned off in Settings read 0
 * for all three (Developer options unset if never turned on), adbd
 * stopped; hidden from apps reads 0 with the user's
 * word or, once a debugging switch is on, adbd running (a module can
 * report adbd stopped too: IAmNotADeveloper, ImNotADeveloper); a value
 * Settings never writes (2) shows as itself.
 */
internal object SetupReport {

    /** The settings as this app reads them, null where unset; adbd's state;
     *  and whether this phone is marked as one that may hide Developer
     *  options (GlobalSettings.KEY_USER_SAYS_ON): by the user's word in
     *  this setup, or by an earlier setup's end, kept by Pair again - so
     *  said as the mark, not as the user's word (review round 2). */
    internal data class Read(
        val developerOptions: String?,
        val usbDebugging: String?,
        val wirelessDebugging: String?,
        val adbd: AdbdState.State,
        val markedHiding: Boolean,
    ) {
        fun line(): String =
            "Read: development_settings_enabled=${developerOptions ?: "unset"}, " +
                "adb_enabled=${usbDebugging ?: "unset"}, adb_wifi_enabled=${wirelessDebugging ?: "unset"}; " +
                "adbd ${adbd.name.lowercase()}; " +
                "marked as hiding Developer options: " + if (markedHiding) "yes" else "no"
    }

    fun text(context: Context, appVersion: String, state: UiState): String = text(
        appVersion = appVersion,
        phone = ThisPhone.phone,
        android = ThisPhone.android,
        step = state.step,
        paired = Setup.hasPaired(context),
        usb = state.usbDebugging,
        wireless = state.wirelessDebugging,
        onWifi = state.onWifi,
        finishFailed = state.finishFailed?.let(Words::inEnglish),
        attempts = AdbTransport.attempts(),
        nowMs = System.currentTimeMillis(),
        read = Read(
            developerOptions = GlobalSettings.raw(context, GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED),
            usbDebugging = GlobalSettings.raw(context, GlobalSettings.ADB_ENABLED),
            wirelessDebugging = GlobalSettings.raw(context, GlobalSettings.ADB_WIFI_ENABLED),
            adbd = AdbdState.read(),
            markedHiding = GlobalSettings.userSaysOn(context),
        ),
    )

    private fun said(switch: GlobalSettings.Reading): String = when (switch) {
        GlobalSettings.Reading.ON -> "on"
        GlobalSettings.Reading.OFF -> "off"
        GlobalSettings.Reading.UNKNOWN -> "cannot tell"
    }

    /** Pure: the report from what was read. */
    internal fun text(
        appVersion: String,
        phone: String,
        android: String,
        step: SetupStep,
        paired: Boolean,
        usb: GlobalSettings.Reading,
        wireless: GlobalSettings.Reading,
        onWifi: Boolean,
        finishFailed: String?,
        attempts: List<AdbTransport.Attempt>,
        nowMs: Long,
        read: Read,
    ): String = buildString {
        appendLine("JemRec $appVersion - setup report")
        appendLine(ThisPhone.line(phone, android))
        appendLine("Step: ${step.name}" + if (paired) ", paired" else ", not paired")
        appendLine(
            "Switches: USB debugging " + said(usb) + ", Wireless debugging " + said(wireless) +
                "; Wi-Fi " + (if (onWifi) "on" else "off"),
        )
        appendLine(read.line())
        finishFailed?.let { appendLine("Last step failed: $it") }
        if (attempts.isEmpty()) {
            append("Connects: none yet")
        } else {
            appendLine("Connects, newest first:")
            attempts.forEach { a ->
                val ago = ((nowMs - a.atMs) / 1000).coerceAtLeast(0)
                appendLine("- $ago s ago: ${a.line()}")
            }
        }
    }.trimEnd()
}
