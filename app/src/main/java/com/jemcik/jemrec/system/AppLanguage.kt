package com.jemcik.jemrec.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.ChecksSdkIntAtLeast

/**
 * Android's own page for JemRec's language, from Android 13 (App languages,
 * developer.android.com/guide/topics/resources/app-languages): it lists the
 * languages JemRec is in (generateLocaleConfig in app/build.gradle.kts),
 * keeps the choice, and changes the app's language as it changes the phone's.
 *
 * On Android 12 there is none, and JemRec has no list of its own: it is in
 * the first of the phone's languages it has, else in English. A list of its
 * own is what made CallVault's notifications come out in the wrong language
 * (github.com/madkongo/CallVault, read 2026-12-23).
 */
object AppLanguage {
    @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    val hasPage: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** Opens the page; App info, which has a row for it, where a phone has
     *  no such page. */
    fun open(context: Context) {
        if (!hasPage) return
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { BatteryHealth.openSettings(context) }
    }
}
