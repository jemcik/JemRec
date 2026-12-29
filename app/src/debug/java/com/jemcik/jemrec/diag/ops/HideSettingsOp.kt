package com.jemcik.jemrec.diag.ops

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import com.jemcik.jemrec.diag.DiagPrefs
import com.jemcik.jemrec.diag.HIDE_SETTINGS_KEY
import com.jemcik.jemrec.diag.HIDE_WIRELESS_KEY
import com.jemcik.jemrec.system.GlobalSettings

// Act like a Pixel on Android 17 that hides USB debugging
// and Developer options from apps: --ez on true|false. And
// like one on 17 QPR2, which hides Wireless debugging too:
// --ez wireless true|false. Either is left as it is where only the
// other is given; with neither, the first is on.
// Kept across restarts; see DemoProvider.
internal object HideSettingsOp : DiagOp {
    override suspend fun run(appContext: Context, intent: Intent) {
        val wirelessGiven = intent.hasExtra("wireless")
        val on = intent.getBooleanExtra("on", if (wirelessGiven) GlobalSettings.actAsHidden else true)
        val wireless = intent.getBooleanExtra("wireless", GlobalSettings.actAsWirelessHidden)
        DiagPrefs.of(appContext).edit {
            putBoolean(HIDE_SETTINGS_KEY, on)
            putBoolean(HIDE_WIRELESS_KEY, wireless)
        }
        GlobalSettings.actAsHidden = on
        GlobalSettings.actAsWirelessHidden = wireless
        report(appContext, "hidesettings", "acting as if hidden: $on, Wireless debugging: $wireless")
    }
}
