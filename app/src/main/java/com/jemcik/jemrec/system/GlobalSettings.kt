package com.jemcik.jemrec.system

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs

/**
 * The Settings.Global switches this app lives by, read and written in one
 * place.
 *
 * Reading needs no permission. Writing needs WRITE_SECURE_SETTINGS, which setup
 * takes once with `pm grant` and which is not live in the process that asked
 * for it until that process restarts - so a write can fail on a phone that is
 * set up perfectly well. Every caller has a next step that does not depend on
 * the write, which is why a failure is logged and reported, never thrown.
 *
 * THE DEBUGGING SWITCHES CANNOT ALL BE READ FROM ANDROID 17. AOSP marked
 * adb_enabled and development_settings_enabled `@Readable(redactedValue =
 * "0")`, and the docs now say both "will always return 0 for all third-party
 * apps". It is behind a flag: on Pixels from the September 2026 update both read 0 whatever the
 * switches say, while MagicOS 11 on the Honor, and the shell (so the daemon),
 * still read the truth. A 0 from either, on SDK 37 or later, is therefore not
 * "off" but "cannot tell" - see [read]. A 1 is still the truth.
 *
 * AND WIRELESS DEBUGGING FROM ANDROID 17 QPR2 (37.2): adb_wifi_enabled has the
 * same mark there (android17-qpr2-release, read 2026-12-29), and not before.
 * Until 1.29.2 its 0 was taken for off, and a Wireless debugging the user had
 * switched on went off after the next start as JemRec's own (#244; the same
 * after any restart of the phone, the 37.2 AVD, CE4A.260930.018, 2026-12-29).
 * Where a 0 cannot tell, a revive looks for the server that Wireless
 * debugging runs (Revive.wirelessNow), and Off asks the recorder
 * (DebugSwitchesOff).
 *
 * THE HIDING HAS A HOLE, not to be leaned on: SettingsProvider hides the
 * value only from a read that asks to track its changes, a process's first
 * one (packageValueForCallResult). Once it counts a change - another value,
 * or the same one from another writer - that process's next read is the
 * truth. So a process that has seen the switch change reads a true 1 where a
 * new one reads 0 (the same AVD: the checks passed there with 1.29.1, whose
 * process had seen them switch it), and "it read 1 once" proves nothing about
 * the next.
 *
 * NOT ONLY ON ANDROID 17, maybe. CallVault's notes say Android 16 custom
 * ROMs backport the hiding and that it is not CTS-enforced, naming none
 * (LineageOS 23.2's own framework does not); a Shizuku fork's user on
 * LineageOS (Android 16 QPR2) had the app read USB debugging off while adb
 * read it on, and suspects the ROM (thedjchi/Shizuku #204); Xposed modules
 * hide all three from the apps they are given (IAmNotADeveloper,
 * ImNotADeveloper). And #208's OnePlus 9R on Android 14 stayed on setup's
 * Developer options card while its user says they were on, cause not known.
 * The SDK cannot tell such a phone, but two things can: the user's word on
 * that card, during setup, and setup's end, where Developer options read 0
 * with debugging up can only be hidden (or a tool's write) - see
 * [KEY_USER_SAYS_ON] and [mayHide].
 *
 * ON IS WHAT ANDROID CALLS ON. AOSP's Settings counts Developer options on for
 * any value but 0 (DevelopmentSettingsEnabler, `!= 0`), AdbService the two
 * debugging switches for any above 0 (`> 0`), android14 and android17
 * sources read 2026-12-16; both write only 0 and 1. Unset is 0 here, as on a
 * user build (an eng build defaults Developer options to 1).
 */
object GlobalSettings {

    private const val TAG = "JemRec"

    /** USB debugging. On this phone also the daemon's off-Wi-Fi shield: see
     *  Revive.armShield. Hidden from apps on some phones: see [mayHide]. */
    const val ADB_ENABLED = "adb_enabled"

    /** Wireless debugging: the bootstrap door, needed only to start the daemon.
     *  Hidden from apps from Android 17 QPR2: see [wirelessMayHide]. */
    const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

    /** Whether Developer options - and so the Wireless debugging screen - exist.
     *  Hidden from apps on some phones: see [mayHide]. */
    const val DEVELOPMENT_SETTINGS_ENABLED = "development_settings_enabled"

    /** How long Android keeps a debugging pairing, in milliseconds; 0 for
     *  for good (what Developer options' Disable adb authorization timeout
     *  writes, where a phone shows it - not the Honor).
     *  Hidden from the SDK but readable (`@Readable` in AOSP's Settings,
     *  read 2026-11-15); written by the recorder (KeepPaired). */
    const val ADB_ALLOWED_CONNECTION_TIME = "adb_allowed_connection_time"

    /** Settings.Global.DEFAULT_ADB_ALLOWED_CONNECTION_TIME, which apps cannot
     *  see: what it is where nobody set it, a week. */
    const val DEFAULT_PAIRING_TIMEOUT_MS = 604_800_000L

    /** The settings a phone may report as 0 to this app whatever they are:
     *  Android 17's redaction, and the modules that copy it. */
    private val HIDEABLE = setOf(ADB_ENABLED, DEVELOPMENT_SETTINGS_ENABLED, ADB_WIFI_ENABLED)

    /** The first SDK whose builds may hide USB debugging and Developer
     *  options. */
    const val HIDDEN_FROM_SDK = 37

    /** The first whose builds may hide Wireless debugging too: Android 17
     *  QPR2, 37.2 as Build.VERSION.SDK_INT_FULL counts it (the SDK times
     *  100,000, and the minor version). 37.0 leaves it readable
     *  (android17-release); 37.1 has no public source, and Nightzuku's table
     *  of images has it marked from a QPR2 beta on. */
    const val WIRELESS_HIDDEN_FROM_SDK_FULL = 3_700_002

    /**
     * Whether this phone may hide USB debugging and Developer options from
     * the app. During setup, the user's word on the Developer options card
     * that they are on ("They are on already"); from setup's end, what the
     * phone showed then ([noteAtSetupEnd]), which overwrites the word. The
     * name is from when only Android 17 had the button, kept so an install
     * keeps its answer. Dropped by Start fresh (Setup.reset).
     */
    internal const val KEY_USER_SAYS_ON = "setup_dev_options_confirmed"

    /** What the app can learn about a switch. */
    enum class Reading { ON, OFF, UNKNOWN }

    /**
     * Debug builds only: report USB debugging and Developer options as 0, the
     * way a Pixel does, on a phone or emulator that does not. Nothing in the
     * release build sets it.
     */
    @Volatile
    internal var actAsHidden = false

    /** The same for Wireless debugging, taken for a phone that hides it on
     *  any Android version: at every read, with no hole. */
    @Volatile
    internal var actAsWirelessHidden = false

    internal fun isOn(context: Context, name: String): Boolean = read(context, name) == Reading.ON

    /** ON, OFF, or UNKNOWN where this phone may be hiding the answer. */
    internal fun read(context: Context, name: String): Reading = classify(name, value(context, name)) {
        if (name == ADB_WIFI_ENABLED) actAsWirelessHidden || wirelessMayHide(sdkFull())
        else mayHide(Build.VERSION.SDK_INT, userSaysOn(context), value(context, DEVELOPMENT_SETTINGS_ENABLED))
    }

    /** Build.VERSION.SDK_INT_FULL, which Android 16 brought; before it, the
     *  SDK counted the same way. */
    private fun sdkFull(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) Build.VERSION.SDK_INT_FULL
        else Build.VERSION.SDK_INT * 100_000

    private fun actsHidden(name: String): Boolean =
        name in HIDEABLE && if (name == ADB_WIFI_ENABLED) actAsWirelessHidden else actAsHidden

    /** The setting as this app is given it, null where unset or not read:
     *  for setup's report, which shows a value Settings never writes as
     *  itself. */
    internal fun raw(context: Context, name: String): String? =
        if (actsHidden(name)) "0"
        else runCatching { Settings.Global.getString(context.contentResolver, name) }.getOrNull()

    /** The setting as this app is given it, 0 where unset. */
    private fun value(context: Context, name: String): Int =
        if (actsHidden(name)) 0
        else Settings.Global.getInt(context.contentResolver, name, 0)

    /** [KEY_USER_SAYS_ON]: the user's word during setup, the phone's own
     *  showing after. False where there are no preferences, as in the JVM
     *  tests. */
    internal fun userSaysOn(context: Context): Boolean =
        runCatching { Prefs.of(context).getBoolean(KEY_USER_SAYS_ON, false) }.getOrDefault(false)

    /**
     * [mayHide] - the setting's own rule - is asked only for a hideable one
     * that is not on: every other answer needs no preferences read.
     */
    internal fun classify(name: String, value: Int, mayHide: () -> Boolean): Reading = when {
        onAsAndroidReads(name, value) -> Reading.ON
        name in HIDEABLE && mayHide() -> Reading.UNKNOWN
        else -> Reading.OFF
    }

    /** Settings' `!= 0` for Developer options, AdbService's `> 0` for the
     *  debugging switches. */
    internal fun onAsAndroidReads(name: String, value: Int): Boolean =
        if (name == DEVELOPMENT_SETTINGS_ENABLED) value != 0 else value > 0

    /**
     * Whether a 0 from USB debugging or Developer options may be a hidden
     * on: from Android 17, or where [KEY_USER_SAYS_ON] is set while Developer
     * options read 0. Only while they read 0: a word given wrongly - before the seven
     * taps - stops counting while they read anything else, and setup's end
     * drops it ([noteAtSetupEnd]). Kept, it counts again whenever they read 0
     * (Hide Developer options, Turn all debugging off, the user's own off),
     * and the readers take the Android 17 paths.
     */
    internal fun mayHide(sdk: Int, userSaysOn: Boolean, developerOptions: Int): Boolean =
        sdk >= HIDDEN_FROM_SDK || (userSaysOn && developerOptions == 0)

    /** Whether a 0 from Wireless debugging may be a hidden on: by the version
     *  alone. The user's word on the Developer options card is about those
     *  two. */
    internal fun wirelessMayHide(sdkFull: Int): Boolean = sdkFull >= WIRELESS_HIDDEN_FROM_SDK_FULL

    /**
     * At setup's end (Setup.finish), which follows setup's connect over ADB,
     * so adbd was up moments before, and comes before finish writes any
     * debugging switch: whether Developer options read 0 now. adbd
     * runs only with USB or Wireless debugging on,
     * and AOSP's Settings switches both off when Developer options go off
     * (DevelopmentSettingsDashboardFragment.disableDeveloperOptions, android14
     * and android17), so a 0 here is hidden - or a tool that wrote 0 and kept
     * debugging on (Shizuku-Next's Disable Developer options), taken the same.
     * It overwrites the user's word: a phone that showed them on loses a word
     * given wrongly, which JemRec's own 0 would otherwise bring back after
     * setup; one that hides them is marked though its user went to Wireless
     * debugging first and never saw the card (#208's plan, review round 1).
     * Only here: after setup JemRec switches debugging on itself (the revive,
     * the shield), so a 0 with debugging up no longer means hidden - and an
     * install set up before 1.18.3 is marked only at its next setup.
     */
    internal fun noteAtSetupEnd(context: Context) {
        val hides = value(context, DEVELOPMENT_SETTINGS_ENABLED) == 0
        Prefs.of(context).edit { putBoolean(KEY_USER_SAYS_ON, hides) }
    }

    /** This boot's number (Settings.Global.BOOT_COUNT), -1 where it cannot
     *  be read: what a note "in this boot" is kept against. */
    internal fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    /** [ADB_ALLOWED_CONNECTION_TIME] as it is now; its default where unset
     *  or not a number, as Android reads it. */
    internal fun pairingTimeoutMs(context: Context): Long =
        Settings.Global.getLong(context.contentResolver, ADB_ALLOWED_CONNECTION_TIME, DEFAULT_PAIRING_TIMEOUT_MS)

    /** True if the write went through. */
    internal fun set(context: Context, name: String, on: Boolean): Boolean = runCatching {
        Settings.Global.putInt(context.contentResolver, name, if (on) 1 else 0)
        true
    }.getOrElse {
        Log.w(TAG, "settings: cannot write $name - ${it.javaClass.simpleName}")
        false
    }
}
