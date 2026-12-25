package com.jemcik.jemrec.calls

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.R
import com.jemcik.jemrec.recordings.DaemonFile
import com.jemcik.jemrec.text.listed
import com.jemcik.jemrec.text.words

/**
 * Messenger calls: which apps' calls are recorded. None until the user turns
 * one on, app by app.
 *
 * The recording itself is the daemon's (shellserver Voip.java): one audio
 * policy that copies any app's voice-call audio, so nothing here is specific to
 * an app except its name. The list below is only what Settings offers - the
 * apps people asked for - and a package not on it is never recorded.
 *
 * Each app has a short TAG for file names - 20261020_203501_viber.ogg - so a
 * recording says which app it came from in any file manager, and the list can
 * say so too (FileNames.parse).
 *
 * Tested on an Honor (MagicOS 11 / Android 17) with Viber, Telegram and
 * WhatsApp: both sides, and the other person heard the user throughout.
 * Signal uses the same path; an app can still mark its audio as not to be
 * captured, which Android honours - the recording then has the user's side
 * only.
 *
 * Google Meet is here too, calls and meetings alike, though it is no
 * messenger: its calls go through Android's call service, which reported them
 * to the recorder as phone calls - and 0.21 recorded every one, meetings
 * included, with no switch for it (the Honor, 2026-10-26: two calls and a
 * meeting, both sides, Meet's own microphone never silenced). Now the
 * recorder leaves an app's calls to this list, and Meet is off until turned
 * on, like the rest - and recorded this way on the same Honor with 0.22:
 * calls both ways and a meeting, both sides, each named and the right way.
 */
object VoipApps {

    private const val KEY = "voip_apps"

    /**
     * A messenger: its package, what it is called - in the ask-first
     * prompt, and as VoipCallNotes reads its call notifications, which drop
     * a text naming the app - its tag in file names, and its name in
     * Settings, where two builds of one app can be installed side by side
     * and have to be told apart.
     */
    data class App(
        val pkg: String,
        val label: String,
        val tag: String,
        val settingsName: String = label,
        @param:StringRes private val noteText: Int? = null,
        /** Where its call notification says who the call is with. */
        val callerIn: CallerIn = CallerIn.TITLE_OR_TEXT,
    ) {
        /** Why a recording may fail, under the app's switch in Settings -
         *  only where the app's own code shows a reason (1.12). */
        val note: String? get() = noteText?.let { words(it) }
    }

    /** Where a messenger's call notification names the caller
     *  (VoipCallNotes.callerIn). */
    enum class CallerIn {
        /** The person Android's call style names, else the title, or the
         *  text where the title names the app. */
        TITLE_OR_TEXT,

        /** That person, else the title, also where it has the app's name
         *  in it, but not that name alone. Never the text. */
        TITLE,

        /** Nowhere: it says only that there is a call. */
        NOWHERE,
    }

    /**
     * Telegram comes three ways (issue #93): from the Play Store; from
     * telegram.org, built as org.telegram.messenger.web; and its beta, built
     * as org.telegram.messenger.beta (Telegram's source: applicationIdSuffix
     * ".web" in TMessagesProj_AppStandalone, ".beta" in
     * TMessagesProj_AppHockeyApp, read 2026-11-14). Each must be in the
     * manifest's <queries> too, or Android hides it from JemRec and Settings
     * calls it not installed.
     *
     * imo, Messenger, Google Voice, Zoom and WeChat came in 1.12 (#151,
     * #135, #95, #99, and WeChat asked outside GitHub), read from their APKs
     * on 2026-11-28 and not installed here (ARCHITECTURE, Messenger calls).
     * imo, Messenger, Google Voice and Zoom set communication mode for a call
     * and play it as voice-call audio, and none marks it uncapturable - the
     * rule the daemon records by. Google Voice is also a user's measurement
     * (#95: a Pixel, Android 17, incoming calls both sides). imo Lite and
     * WeChat leave the kind of audio to their native engines, unread: listed
     * as not tested, as Signal is. imo's builds share its label, so a
     * notification calling any of them "imo" is the app talking, and are told
     * apart in Settings, as Telegram's are. imo HD (com.imo.android.imoimhd),
     * on imo's own download page, is the same build as imo by its APK.
     *
     * Jitsi Meet (#172) and Microsoft Teams (#163) came in 1.17, read from
     * Jitsi's source and Teams' APK on 2026-12-10 and, as 1.12's, not
     * installed here: both fit the rule. Jitsi's notification is titled
     * "Ongoing meeting" or "Joining meeting", in English or Russian, and
     * names nobody. Teams' is titled with the person or the meeting, over
     * "Tap to return to the call"; a meeting's own name can have the app's
     * in it ("Microsoft Teams Meeting"), and is the one to keep.
     */
    val KNOWN = listOf(
        App("com.whatsapp", "WhatsApp", "whatsapp"),
        App("com.whatsapp.w4b", "WhatsApp Business", "whatsapp"),
        App("org.telegram.messenger", "Telegram", "telegram"),
        App("org.telegram.messenger.web", "Telegram", "telegram", settingsName = "Telegram (telegram.org)"),
        App("org.telegram.messenger.beta", "Telegram", "telegram", settingsName = "Telegram Beta"),
        App("org.thunderdog.challegram", "Telegram X", "telegram"),
        App("org.thoughtcrime.securesms", "Signal", "signal"),
        App("com.viber.voip", "Viber", "viber"),
        App("com.google.android.apps.tachyon", "Google Meet", "meet"),
        App("com.imo.android.imoim", "imo", "imo", noteText = IMO_BLUETOOTH),
        App("com.imo.android.imoimhd", "imo", "imo", settingsName = "imo HD", noteText = IMO_BLUETOOTH),
        App("com.imo.android.imoimlite", "imo", "imo", settingsName = "imo Lite", noteText = IMO_LITE_MEDIA),
        App("com.facebook.orca", "Messenger", "messenger"),
        // "gvoice": the tag #95's own builds wrote, so their files read back.
        App("com.google.android.apps.googlevoice", "Google Voice", "gvoice"),
        App("us.zoom.videomeetings", "Zoom", "zoom", noteText = ZOOM_ORIGINAL_SOUND),
        App("com.tencent.mm", "WeChat", "wechat", noteText = WECHAT_SHARED_SOUND),
        App("org.jitsi.meet", "Jitsi Meet", "jitsi", callerIn = CallerIn.NOWHERE),
        App("com.microsoft.teams", "Microsoft Teams", "teams", callerIn = CallerIn.TITLE),
    )

    /*
     * Why a recording may fail, from each app's code (ARCHITECTURE, Messenger
     * calls; read 2026-11-28). A call is copied only as voice-call audio, in
     * communication mode, from an app that lets it be copied. Read as they
     * are asked for: [KNOWN] is made before a value here would be.
     */

    /** imo 2026.10: with a Bluetooth media device connected and not on the
     *  headset's call channel, imo plays the call on the media stream. */
    private val IMO_BLUETOOTH: Int get() = R.string.calls_app_note_imo

    /** imo Lite 9.8: its native engine can ask for the music stream; when,
     *  its Java does not say. */
    private val IMO_LITE_MEDIA: Int get() = R.string.calls_app_note_imo_lite

    /** Zoom 7.2.5: Original sound keeps the phone out of communication mode,
     *  so the call is never seen - where Zoom sets the mode itself; with its
     *  own Telecom path on, which its settings decide, Android's call service
     *  sets it instead (isEnableConnectionServce). So "may". The setting's
     *  name as Zoom spells it. */
    private val ZOOM_ORIGINAL_SOUND: Int get() = R.string.calls_app_note_zoom

    /** WeChat 8.0.80: its capture of the phone's own sound marks the whole
     *  app uncapturable and never sets it back, and Android keeps that until
     *  a restart (PlaybackActivityMonitor). Which feature starts it is not in
     *  WeChat's Java - only Tencent's streaming SDK, from native code - so
     *  both likely ones are named. */
    private val WECHAT_SHARED_SOUND: Int get() = R.string.calls_app_note_wechat

    /** For a package not on the list, which should never be recording - but
     *  a file the daemon made is saved whatever it is. Called "Messenger"
     *  until 1.12, when Meta's Messenger came on the list under that name:
     *  the two would have shared a chip and a row label. Made as it is
     *  asked for: its name is a text, in the language of the moment. */
    private val OTHER: App get() = App("", otherLabel, OTHER_TAG)

    /** What an app not in [KNOWN] is called: a sentence about its call has
     *  words of its own, since these do not fit where a name goes in every
     *  language. */
    val otherLabel: String get() = words(R.string.calls_app_other)
    private const val OTHER_TAG = "voip"

    /** The tags a file name can carry, for reading names back. */
    internal val TAGS: Set<String> = KNOWN.map { it.tag }.toSet() + OTHER_TAG

    fun byPackage(pkg: String?): App? = KNOWN.firstOrNull { it.pkg == pkg }

    /** The app a daemon file came from, if it is a messenger call. */
    internal fun forRecfile(recfile: String): App? = DaemonFile.parse(recfile).messenger?.let(::forPackage)

    /** The app of a messenger's package, as a daemon file names it. */
    internal fun forPackage(pkg: String): App = byPackage(pkg) ?: OTHER.copy(pkg = pkg)

    /**
     * Which way a messenger call went, where the recorder could tell: an
     * app's call through Android's call service - Google Meet's, Jitsi
     * Meet's, Microsoft Teams' - rings there first or not, and the recorder puts it in the file's name,
     * jemrec_rec_<ms>_in_voip-<pkg>.dat. Null where only the app's
     * notification can say - every other messenger.
     */
    internal fun directionOf(recfile: String): Boolean? = DaemonFile.parse(recfile).messengerIncoming

    /** "Viber", for a name's tag. */
    fun labelForTag(tag: String?): String? =
        if (tag == OTHER_TAG) OTHER.label else KNOWN.firstOrNull { it.tag == tag }?.label

    /** Every app on the list, each once and in the list's order, as a
     *  sentence has them: "WhatsApp, Telegram, ... and Microsoft Teams" -
     *  with [or], "... or Microsoft Teams".
     *  For a sentence about which apps there are, so a new app cannot be
     *  left out of it - two were, until 1.12. */
    fun names(or: Boolean = false): String = listed(KNOWN.map { it.tag }.distinct().mapNotNull(::labelForTag), or)

    /**
     * Whether messenger calls can be recorded on this phone at all: whether
     * the shell - the daemon's user - holds CAPTURE_VOICE_COMMUNICATION_OUTPUT.
     * The daemon copies call audio through an audio policy, and Android's audio
     * service refuses one that captures voice communication without it
     * (AudioService); nor does its audio engine copy call audio into a policy
     * registered without it (AudioPolicyMix). Stock Android gives the shell
     * that permission from Android 14 on (AOSP frameworks/base,
     * packages/Shell/AndroidManifest.xml: not in 12, 12L or 13). Asked of
     * Android rather than read off the version, so a build that grants it
     * earlier gets messenger calls - and one that does not gets no switches
     * that would record nothing, which 0.13 offered on Android 12 and 13.
     * Measured on Android 12's emulator, 2026-10-20: the policy refused, for
     * want of this and MODIFY_AUDIO_ROUTING. Without it nothing is offered,
     * and nothing is switched on whatever is stored.
     *
     * A permission the shell has does not change while this process runs, so
     * an answer is kept. A failure to ask is not an answer: it counts as yes,
     * as before 0.14, and is asked again next time - a "no" would disarm a
     * daemon that records messenger calls perfectly well.
     */
    fun supported(context: Context): Boolean {
        supportedHere?.let { return it }
        val granted = runCatching {
            context.packageManager.checkPermission(CAPTURE_CALL_AUDIO, SHELL) == PackageManager.PERMISSION_GRANTED
        }.getOrNull() ?: return true
        supportedHere = granted
        return granted
    }

    @Volatile private var supportedHere: Boolean? = null
    private const val CAPTURE_CALL_AUDIO = "android.permission.CAPTURE_VOICE_COMMUNICATION_OUTPUT"
    private const val SHELL = "com.android.shell"

    /** The known apps installed on this phone, in the list's order. */
    fun installed(context: Context): List<App> = KNOWN.filter { isInstalled(context, it.pkg) }

    private fun isInstalled(context: Context, pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

    /** The packages switched on. Only known ones, whatever is stored, and
     *  none where messenger calls cannot work ([supported]). */
    fun enabled(context: Context): Set<String> {
        if (!supported(context)) return emptySet()
        return (Prefs.of(context).getStringSet(KEY, emptySet()) ?: emptySet())
            .filter { pkg -> KNOWN.any { it.pkg == pkg } }
            .toSet()
    }

    /** Whether a messenger's call would be recorded: one switched on and still
     *  installed, as the header counts them (HeaderFacts.marks). Android is
     *  asked of those switched on alone: a few, quick on the main thread. */
    fun anyRecorded(context: Context): Boolean = enabled(context).any { isInstalled(context, it) }

    fun setEnabled(context: Context, pkg: String, on: Boolean) {
        if (!supported(context) || KNOWN.none { it.pkg == pkg }) return
        val now = enabled(context).toMutableSet()
        if (on) now += pkg else now -= pkg
        Prefs.of(context).edit { putStringSet(KEY, now) }
    }

    /** For the daemon: "com.viber.voip,com.whatsapp", or "" for none.
     *  Package names only, so it is safe in a shell command line. */
    fun wire(context: Context): String = enabled(context).sorted().joinToString(",")
}
