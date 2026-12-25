package com.jemcik.jemrec.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import com.jemcik.jemrec.R
import com.jemcik.jemrec.text.phoneName
import com.jemcik.jemrec.text.words

/**
 * The vendor screen that decides whether this app may start after a reboot.
 *
 * WHY THIS EXISTS, MEASURED ON THE PHONE THIS WAS BUILT ON. A restart kills the
 * shell-side recorder, and rebuilding it needs a few seconds of ADB and so of
 * Wi-Fi. The app is built to do that unattended: at boot it arms a scheduled
 * job and asks the system to wake it when a network appears. Both of those are
 * armed BY the boot broadcast - so a phone that refuses to deliver it leaves
 * nothing armed, and nothing ever begins.
 *
 * That is not hypothetical. The same Honor, the same reboot, one setting apart:
 *
 *   auto-launch OFF  the system declined to start the app for the broadcast
 *                    ("HwMtmBroadcastResourceManager: BootProxy ... to start
 *                    process com.jemcik.jemrec : don't meet cpuload"), and
 *                    seven minutes after Wi-Fi returned nothing had come back.
 *   auto-launch ON   the app started at 21s of uptime, and the recorder was
 *                    listening ten seconds after Wi-Fi came on, untouched.
 *
 * The setting is real and it works. It is also four levels deep in a menu whose
 * name differs on every make, which is why the app offers to open it rather
 * than describing where to look.
 *
 * NONE OF THIS IS PUBLIC API. These component names are what the vendors ship,
 * found by looking, and they change between versions - so every one of them is
 * checked for existence before it is offered, launching is wrapped, and the
 * fallback is this app's own page in Settings, which every phone has. The
 * button simply does not appear on a phone where nothing here resolves, as on
 * a Pixel: no vendor screen there. Stock Android's own rules still apply -
 * the user's Battery "Restricted" and the standby buckets: what they do to a
 * call's recording is the release check battery_restricted's
 * (tools/emulator_checks.py), ARCHITECTURE's "Stopped in the background"
 * says what it found, and BatteryHealth tells the user of the Restricted
 * setting, under which no job runs in the background, a recorder that stops
 * may stay stopped until something starts JemRec, and some calls are saved
 * only then.
 */
internal object AutoStart {

    private const val TAG = "JemRec"

    /**
     * Candidates, best first, grouped by make. The packages are declared in the
     * manifest's <queries> block; without that, Android 11 and later hide them
     * from resolveActivity and every one of these would look absent.
     */
    internal val CANDIDATES = listOf(
        // HONOR FIRST, and it is its own package. Honor split from Huawei and
        // MagicOS renamed everything to com.hihonor.*, keeping the class names -
        // so a list with only the Huawei package finds nothing on an Honor,
        // which is exactly what happened on the phone this was written for: the
        // card did not appear on the one phone known to need it.
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity",
        // Huawei: "App launch" inside Phone Manager.
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
        // Xiaomi, Redmi, POCO: "Autostart" inside Security.
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        // OPPO, realme, and older OnePlus builds on ColorOS.
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
        // vivo and iQOO.
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
        // Samsung: the battery page, where "Allowed to run in background" lives.
        "com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity",
        // Letv, Asus, Meizu - rarer, and cheap to carry.
        "com.letv.android.letvsafe" to "com.letv.android.letvsafe.AutobootManageActivity",
        "com.asus.mobilemanager" to "com.asus.mobilemanager.entry.FunctionActivity",
        "com.meizu.safe" to "com.meizu.safe.security.SHOW_APPSEC",
    )

    /** The first candidate this phone actually has, or null. */
    private fun candidate(context: Context): Intent? {
        val manager = context.packageManager
        for ((pkg, activity) in CANDIDATES) {
            val intent = Intent().setComponent(ComponentName(pkg, activity))
            val resolved = runCatching {
                manager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }.getOrNull()
            if (resolved != null) return intent
        }
        return null
    }

    /**
     * Whether there is a screen worth offering. False on a phone with no such
     * restriction, and the button is then not shown at all - an offer to fix
     * something that is not broken is worse than silence.
     */
    fun available(context: Context): Boolean = candidate(context) != null

    /**
     * Open it, or fall back to this app's own page in Settings.
     *
     * The fallback matters more than it looks: a resolvable component can still
     * refuse to start (not exported, or guarded by a permission), and that
     * throws at the moment of the tap rather than when it was offered.
     */
    fun open(context: Context) {
        candidate(context)?.let { intent ->
            val launched = runCatching {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (launched) return
            Log.w(TAG, "autostart: ${intent.component?.className} would not open")
        }
        runCatching {
            context.startActivity(
                Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", context.packageName, null),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { Log.w(TAG, "autostart: could not open any settings screen", it) }
    }

    /**
     * What to call it on this phone, because the screens have different names
     * and telling someone to look for "App launch" on a Xiaomi sends them
     * hunting. [ANY_LABEL] where it is not known: the sentence it goes into
     * then has words of its own for it (surviveSummary).
     */
    fun label(context: Context): String = labelFor(candidate(context)?.component?.packageName) ?: ANY_LABEL

    /** [label] where the screen's own name is not known. */
    internal const val ANY_LABEL = ""

    /** The screen's own name, or null for one whose name is not known here. */
    internal fun labelFor(pkg: String?): String? = when (pkg) {
        "com.hihonor.systemmanager", "com.huawei.systemmanager" -> phoneName(R.string.phone_menu_app_launch)
        "com.miui.securitycenter" -> phoneName(R.string.phone_menu_autostart)
        "com.coloros.safecenter", "com.oppo.safe" -> phoneName(R.string.phone_menu_startup_manager)
        "com.vivo.permissionmanager", "com.iqoo.secure" -> phoneName(R.string.phone_menu_background_startup)
        "com.samsung.android.lool" -> phoneName(R.string.phone_menu_battery)
        else -> null
    }

    /**
     * What to do on the screen [open] takes the user to, in that screen's own
     * words - one line, for the setup card's steps and the background-kill
     * notification, both of which follow it with nothing else.
     *
     * Keyed on the screen actually opened, not the make: one maker's screens
     * differ (Huawei's App launch against its older Protected apps).
     *
     * WHERE THE WORDS COME FROM. Honor's is measured on the phone this was
     * built on (MagicOS 11, 2026-10-25): App launch, JemRec switched to
     * "Manage manually", which leaves its switches on. The rest are from
     * dontkillmyapp.com's pages for each maker, read 2026-10-25, and have not
     * been tried on a phone: Huawei "Manage manually ... make sure all toggles
     * are enabled"; Xiaomi's Security > Permissions > Auto-start, OPPO's
     * startup manager and vivo's Autostart are a switch per app; Samsung's
     * battery page has Background usage limits > Never sleeping apps, from One
     * UI 3 on - every Samsung this app runs on, Android 12 or newer.
     */
    data class Screen(val label: String, val instruction: String)

    /** The screen [open] goes to: its name and what to do on it, from one walk
     *  of the candidates (each resolve is a call into the package manager).
     *  Null on a phone with no such screen. */
    fun screen(context: Context): Screen? = candidate(context)?.component?.let { screenFor(it.packageName, it.className) }

    /**
     * [label] fits a button and the step that names it ("Tap App launch
     * below."); a screen whose name is not known here - an Asus's, a Meizu's -
     * gets a capitalised generic one, where Settings' sentence ("Allow JemRec
     * in the app's start-up settings") is a text of its own ([ANY_LABEL]).
     */
    internal fun screenFor(pkg: String?, activity: String?): Screen =
        Screen(labelFor(pkg) ?: words(R.string.phone_startup_screen), instructionFor(pkg, activity))

    internal fun instructionFor(pkg: String?, activity: String?): String = when {
        activity?.endsWith(".ProtectActivity") == true ->
            words(R.string.phone_startup_do_protected)
        pkg == "com.hihonor.systemmanager" || pkg == "com.huawei.systemmanager" ->
            words(R.string.phone_startup_do_manually, phoneName(R.string.phone_menu_manage_manually))
        pkg == "com.miui.securitycenter" || pkg == "com.coloros.safecenter" || pkg == "com.oppo.safe" ||
            pkg == "com.vivo.permissionmanager" || pkg == "com.letv.android.letvsafe" ->
            words(R.string.phone_startup_do_switch)
        pkg == "com.samsung.android.lool" ->
            words(
                R.string.phone_startup_do_never_sleeping,
                phoneName(R.string.phone_menu_background_limits), phoneName(R.string.phone_menu_never_sleeping),
            )
        else -> words(R.string.phone_startup_do_any)
    }
}
