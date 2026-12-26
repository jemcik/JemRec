package com.jemcik.jemrec.system

import com.jemcik.jemrec.R
import com.jemcik.jemrec.text.phoneName
import com.jemcik.jemrec.text.sentences
import com.jemcik.jemrec.text.words

/**
 * Whether setup's `pm grant` gave JemRec WRITE_SECURE_SETTINGS, and when it
 * did not, what the user can do about it.
 *
 * OPPO, OnePlus AND REALME PHONES REFUSE IT OUT OF THE BOX. Their system
 * (ColorOS, OxygenOS, realme UI) takes a list of permissions away from the
 * shell - the user an ADB session runs as - while the property
 * persist.sys.permission.enable is "true", which is how they ship. With it,
 * `pm grant` answers "Neither user 2000 nor current process has
 * android.permission.GRANT_RUNTIME_PERMISSIONS": issue #64 (Nord CE5,
 * OxygenOS 16, 2026-10-29) quoted it, and issue #61 (OnePlus 10R, Android 15,
 * 2026-10-28) got the Xiaomi advice this used to give everyone. No OnePlus
 * here; the rest is CallVault's, measured on a OnePlus 9 (OxygenOS 14) and a
 * OnePlus 12 (OxygenOS 16) on 2026-09-16: the property is "false" once the
 * Developer options switch is on, `pm grant`, `appops set` and `settings put`
 * from the shell all fail while it is "true", and a grant made earlier
 * outlives the switch going off again, and a restart.
 *
 * The switch is the last one in Developer options' Apps section: "Disable
 * system optimization" on ColorOS and OxygenOS 15 and 16, "Disable permission
 * monitoring" before. Some builds show it only in English (Shizuku issues
 * #374 and #2149, reported 2026-06 and 2026-07); CallVault saw it in Hebrew
 * on OxygenOS 16.1. Nothing an app or the shell can do gets past it while it
 * is off: the shell's own writes are refused too.
 *
 * WHETHER IT WAS GRANTED IS READ BACK, not taken from `pm grant` saying
 * nothing: a Xiaomi on HyperOS 3 was reported to CallVault as printing
 * nothing and granting nothing. This process cannot ask for itself - a
 * granted permission reaches it only once it restarts (Setup.isComplete) -
 * so the shell reads the package's record with dumpsys.
 */
internal object ShellGrant {

    /** "true" while an OPPO-family phone refuses the shell its grants,
     *  "false" once the switch is on; not set on other phones. */
    const val MONITORING_PROPERTY = "persist.sys.permission.enable"

    /** Debug builds only: act as an OnePlus with the switch off does, on a
     *  phone or emulator that grants. Nothing in the release build sets it. */
    @Volatile
    internal var actAsRefused = false

    /** What #64's phone printed, for [actAsRefused]. */
    internal const val REFUSAL =
        "Exception occurred while executing 'grant':\n" +
            "java.lang.SecurityException: grantRuntimePermission: Neither user 2000 nor current " +
            "process has android.permission.GRANT_RUNTIME_PERMISSIONS.\npm-exit=255"

    enum class Outcome {
        GRANTED,

        /** Android said no, with its SecurityException. */
        REFUSED,

        /** Nothing refused, and nothing granted either. */
        NOT_GRANTED,
    }

    /** The grant: its output and exit status, both on one stream. */
    fun grantCommand(packageName: String, permission: String): String =
        "pm grant $packageName $permission 2>&1; echo pm-exit=\$?"

    /** The read-back: the package's header line, so a dumpsys that ran can
     *  be told from one that did not, and every line naming the permission.
     *  Fixed strings (-F), as a package name is all regex dots. */
    fun readBackCommand(packageName: String, permission: String): String =
        "dumpsys package $packageName | grep -F -e 'Package [$packageName]' -e '${permission.substringAfterLast('.')}'"

    /**
     * [grant]: what [grantCommand] printed. [readBack]: what [readBackCommand]
     * printed for [permission], null if it could not be run.
     *
     * A read-back that names the package is the answer, either way. One that
     * does not - an Android whose dumpsys says it some other way - is no
     * answer, and then a grant that exited 0 counts, as it did before the
     * read-back: blocking setup on a phone that granted would be worse than
     * missing the one that only said it did.
     */
    fun outcome(packageName: String, permission: String, grant: String, readBack: String?): Outcome {
        val lines = readBack.orEmpty().lines().map { it.trim() }
        if (lines.any { it.contains("$permission: granted=true") }) return Outcome.GRANTED
        if (refused(grant)) return Outcome.REFUSED
        val listed = lines.any { it.startsWith("Package [$packageName]") }
        return when {
            listed -> Outcome.NOT_GRANTED
            exitStatus(grant) == 0 -> Outcome.GRANTED
            else -> Outcome.NOT_GRANTED
        }
    }

    /** The SecurityException every gate known so far throws for uid 2000. */
    fun refused(grant: String): Boolean =
        grant.contains("SecurityException") || grant.contains("GRANT_RUNTIME_PERMISSIONS")

    private fun exitStatus(grant: String): Int? =
        Regex("""pm-exit=(\d+)""").find(grant)?.groupValues?.get(1)?.toIntOrNull()

    /** [MONITORING_PROPERTY] as read: true while the switch is off, false
     *  once it is on, null where the phone does not have it or it could not
     *  be read. */
    fun monitoring(property: String?): Boolean? = when (property?.trim()) {
        "true" -> true
        "false" -> false
        else -> null
    }

    /**
     * Whether this phone may be refusing the shell, so a card should name the
     * switch: setup's pairing card, for it to be turned on while the user is
     * in Developer options anyway rather than after the grant fails, and the
     * self-test's, where the recorder could not allow exact call tracking.
     * Only an OPPO, OnePlus or realme phone has it, and only there is the
     * property read: it is a getprop, and these run on screen refreshes.
     */
    fun switchMayBeOff(): Boolean =
        DeviceSkin.current() == DeviceSkin.OPLUS && switchMayBeOff(SystemProperty.read(MONITORING_PROPERTY))

    /** [switchMayBeOff] on an OPPO-family phone, from [MONITORING_PROPERTY]
     *  as this app reads it, if it may (sepolicy's call; "" if not): only a
     *  "false" there says the switch is on. */
    internal fun switchMayBeOff(property: String?): Boolean = monitoring(property) != false

    /**
     * The switch, as every card that names it says it. Some builds label it
     * just Permission monitoring, on by default, to be turned off - Shizuku's
     * guide says 'Disable "Permission monitoring"', and Octoclip's notes give
     * ColorOS in Chinese that label - so that wording is named too.
     *
     * In English for the self-test's report. What the screens say is in
     * whole sentences of their own (setup_pairing_one_more_switch,
     * phone_grant_one_more_switch), which have the same words.
     */
    const val SWITCH = "Disable system optimization, at the end of the Apps section " +
        "(on older phones: Disable permission monitoring; where it says just Permission " +
        "monitoring, turn that off instead). Not there? Set the phone's language to " +
        "English, turn it on, then set the language back"

    /** Why setup did not finish, and what to do. [monitoring]: see [monitoring]. */
    fun advice(outcome: Outcome, skin: DeviceSkin, monitoring: Boolean?): String {
        val what = if (outcome == Outcome.REFUSED) {
            words(R.string.phone_grant_refused)
        } else {
            words(R.string.phone_grant_not_given)
        }
        val again = words(R.string.setup_try_again)
        val todo = when {
            monitoring == true || (monitoring == null && skin == DeviceSkin.OPLUS) ->
                words(
                    R.string.phone_grant_one_more_switch,
                    phoneName(R.string.phone_menu_system_optimization),
                    phoneName(R.string.phone_menu_disable_monitoring),
                    phoneName(R.string.phone_menu_monitoring),
                    again,
                )
            // The switch is on and the grant still did not take. A restart is
            // a guess, unmeasured: what else could hold the old answer.
            monitoring == false -> words(R.string.phone_grant_restart, again)
            skin == DeviceSkin.XIAOMI ->
                words(R.string.phone_grant_xiaomi, phoneName(R.string.phone_menu_usb_debugging_security), again)
            else ->
                words(
                    R.string.phone_grant_any_phone,
                    phoneName(R.string.phone_menu_system_optimization),
                    phoneName(R.string.phone_menu_disable_monitoring),
                    phoneName(R.string.phone_menu_usb_debugging_security),
                    again,
                )
        }
        return sentences(what, todo)
    }
}
