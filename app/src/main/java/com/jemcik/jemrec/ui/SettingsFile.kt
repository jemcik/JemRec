package com.jemcik.jemrec.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.R
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.calls.CallButton
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.calls.VoipCallNotes
import com.jemcik.jemrec.capture.PhoneCallsSetting
import com.jemcik.jemrec.capture.RecordingMode
import com.jemcik.jemrec.playback.BothEarsSetting
import com.jemcik.jemrec.playback.PlaySpeed
import com.jemcik.jemrec.playback.PlaySpeedSetting
import com.jemcik.jemrec.playback.PlayThrough
import com.jemcik.jemrec.playback.PlayThroughSetting
import com.jemcik.jemrec.playback.SkipSilenceSetting
import com.jemcik.jemrec.recorder.DebugSwitchesOff
import com.jemcik.jemrec.recorder.OffMode
import com.jemcik.jemrec.recorder.OffReminder
import com.jemcik.jemrec.recorder.StartWithoutWifi
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.recordings.MonoCallsSetting
import com.jemcik.jemrec.recordings.QualitySetting
import com.jemcik.jemrec.recordings.RecordingQuality
import com.jemcik.jemrec.recordings.RecordingStore
import com.jemcik.jemrec.recordings.Retention
import com.jemcik.jemrec.recordings.Trash
import com.jemcik.jemrec.text.capitalFirst
import com.jemcik.jemrec.text.counted
import com.jemcik.jemrec.text.strung
import com.jemcik.jemrec.text.words
import com.jemcik.jemrec.ui.theme.LightDark
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.Looks
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The user's settings as a file they save and open themselves, for a new
 * phone or after a reinstall (discussion #164).
 *
 * WHAT TRAVELS IS A LIST, [SETTINGS] and the rules on whose calls to record,
 * and nothing else is ever written or taken: the preferences also hold the
 * recorder's token, the debugging port and setup's own state, and a file is
 * something people pass on and edit. SettingsFileTest holds every preference
 * JemRec has to one side or the other, so a new one is sorted as it is made -
 * CallVault gave one no import rule (its c47b442b, 2026-12-03).
 *
 * Not carried: what Android has to be asked for on each phone (the folder,
 * Show who called, the button over calls), what is this phone's own (the
 * greeting, the SIM, Phone calls in mono, Keep JemRec paired), and Start
 * without Wi-Fi, which opens a port to every network: never by a file. Which
 * of [ByHand]'s six the other phone had is in the file, for the screen to say
 * what is left to do.
 *
 * EVERY VALUE IS CHECKED, each by its own rule, before any is used: one of a
 * newer version's, or typed in by hand, is left out and the rest go in.
 * CallVault's files could stop its recording or crash its settings until its
 * 0ad60a4a (2026-11-29).
 */
internal object SettingsFile {

    /** Raised only for a file an older JemRec would misread. A new setting
     *  does not: one it does not know is left out. */
    const val FORMAT = 1

    /** A file with as many people as [MOST_PEOPLE] is some 25 KB. */
    const val MAX_BYTES = 1_000_000

    const val TYPE = "application/json"

    private const val APP_NAME = "JemRec"
    private const val CONTACTS = "rules_contacts"
    private const val OTHERS = "rules_other_numbers"

    /** How many people were chosen, where their numbers could not be read. */
    private const val LEFT_OUT = "people_left_out"

    /** The chosen people, and CallRules' preference with their links here. */
    const val PEOPLE = "rules_chosen"

    /** The names the rules have in the file: one choice, taken together. */
    val RULES = listOf(CONTACTS, OTHERS, PEOPLE)

    /**
     * [rules] saved with [links], CallRules' to its people - null to leave
     * those here - in one step. Saved one by one, there was a time, as long
     * as the contacts took to answer, for a list of the old people and the
     * new, when "all but" left out calls that neither rule does (1.23's
     * review). Under CallRules' own lock, or a contact added there at that
     * moment would bring the old list back. Blocking.
     */
    fun saveRules(context: Context, rules: Rules, links: Set<String>?) = synchronized(CallRules) {
        Prefs.of(context).edit {
            putString(CONTACTS, rules.contacts.name)
            putBoolean(OTHERS, rules.others)
            if (links != null) putStringSet(PEOPLE, links)
        }
    }

    /** A number as a contact has it: digits, a leading +, and the * and # of
     *  a code. */
    private val NUMBER = Regex("""\+?[0-9*#]{1,32}""")

    /** More than anyone has: a person with more is no person's entry. */
    const val MOST_NUMBERS = 50

    /** More than anyone picks from the contacts one at a time. Each is looked
     *  for, and 1 MB of them would keep the import busy for minutes. */
    const val MOST_PEOPLE = 500

    /** Whether this phone has what another's user would do by hand. */
    private fun has(context: Context, what: ByHand): Boolean = when (what) {
        ByHand.FOLDER -> RecordingStore.treeUri(context) != null
        ByHand.MACHINE -> AnsweringMachine.enabled(context)
        ByHand.RECORD_BUTTON -> CallButton.enabled(context)
        ByHand.CALLER_NAMES -> VoipCallNotes.enabled(context)
        ByHand.START_WITHOUT_WIFI -> StartWithoutWifi.enabled(context)
        ByHand.MONO -> MonoCallsSetting.of(context)
    }

    /** Whose calls to record: [people] is each chosen person's numbers, null
     *  where the file has none - the contacts could not be read, and
     *  [leftOut] people were chosen. */
    data class Rules(val contacts: CallRules.Contacts, val others: Boolean, val people: List<List<String>>?, val leftOut: Int = 0) {
        val needsPeople: Boolean get() = needsPeople(contacts)
    }

    fun needsPeople(contacts: CallRules.Contacts): Boolean =
        contacts == CallRules.Contacts.ALL_BUT || contacts == CallRules.Contacts.ONLY

    /** A file read: [values] by name, each still to be checked by its own
     *  setting; [unknown] is how many entries this version has no use for. */
    data class Contents(
        val values: Map<String, Any>,
        val rules: Rules?,
        val byHand: Set<ByHand>,
        val unknown: Int,
    )

    sealed interface Read {
        data class Ours(val contents: Contents) : Read
        data object NotOurs : Read

        /** Of a format only a newer JemRec reads. */
        data object Newer : Read
    }

    /**
     * The file: [people] each chosen person's numbers, null when they cannot
     * be read. They are in it only while the rules ask for them.
     */
    fun write(context: Context, version: String, people: List<List<String>>?): String {
        val settings = JSONObject()
        SETTINGS.forEach { it.writeTo(context, settings) }
        val contacts = CallRules.contacts(context)
        settings.put(CONTACTS, contacts.name)
        settings.put(OTHERS, CallRules.otherNumbers(context))
        val file = JSONObject()
        if (needsPeople(contacts)) {
            if (people != null) settings.put(PEOPLE, JSONArray(people.map { JSONArray(it) })) else file.put(LEFT_OUT, ChosenPeople.count(context))
        }
        return file
            .put("app", APP_NAME)
            .put("format", FORMAT)
            .put("version", version)
            .put("settings", settings)
            .put("by_hand", JSONArray(ByHand.entries.filter { has(context, it) }.map { it.word }))
            .toString(2)
    }

    fun read(text: String): Read {
        val file = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return Read.NotOurs
        } catch (_: StackOverflowError) {
            // Android's reader calls itself for each bracket, and a file of
            // nothing but brackets ends it.
            return Read.NotOurs
        }
        val format = file.opt("format") as? Int
        if (file.opt("app") != APP_NAME || format == null || format < 1) return Read.NotOurs
        if (format > FORMAT) return Read.Newer
        val settings = file.optJSONObject("settings") ?: return Read.NotOurs
        val names = SETTINGS.map { it.name }.toSet()
        val values = settings.keys().asSequence().filter { it in names }.associateWith { settings.get(it) }
        var unknown = settings.keys().asSequence().count { it !in names && it !in RULES }
        val rules = rules(settings) { unknown++ }?.copy(leftOut = (file.opt(LEFT_OUT) as? Int)?.coerceAtLeast(0) ?: 0)
        val words = file.optJSONArray("by_hand")?.items().orEmpty()
        return Read.Ours(Contents(values, rules, ByHand.entries.filter { it.word in words }.toSet(), unknown))
    }

    /** The rules, or null if the file has them in part or in no way known:
     *  half of them can come to recording nobody. */
    private fun rules(settings: JSONObject, notUsed: () -> Unit): Rules? {
        if (RULES.none(settings::has)) return null
        val contacts = CallRules.Contacts.entries.firstOrNull { it.name == settings.opt(CONTACTS) }
        val others = settings.opt(OTHERS) as? Boolean
        if (contacts == null || others == null) {
            notUsed()
            return null
        }
        val people = settings.opt(PEOPLE) ?: return Rules(contacts, others, null)
        val entries = (people as? JSONArray)?.items()
        if (entries == null || entries.size > MOST_PEOPLE) {
            notUsed()
            return Rules(contacts, others, null)
        }
        return Rules(contacts, others, entries.mapNotNull { entry -> person(entry).also { if (it == null) notUsed() } })
    }

    /** Someone's numbers, or null if there is none among them: one that is
     *  no number does not lose the others. */
    private fun person(entry: Any): List<String>? =
        (entry as? JSONArray)?.items()
            ?.takeIf { it.size <= MOST_NUMBERS }
            ?.filterIsInstance<String>()?.filter(::isNumber)
            ?.ifEmpty { null }

    fun isNumber(text: String): Boolean = NUMBER.matches(text)

    /** With JSON's own null in the place of a Java one: Android's reader
     *  leaves that for a comma too many, and its get() throws on it. */
    private fun JSONArray.items(): List<Any> = (0 until length()).map { opt(it) ?: JSONObject.NULL }

    /** What one setting in the file comes to on this phone. */
    sealed interface Outcome {
        /** Not a value this version takes. */
        data object Unusable : Outcome
        data object Same : Outcome

        /** Cannot be used on this phone, and why. */
        data class NotHere(val why: String) : Outcome
        class Changes(val change: SettingsChange, val save: (Switches) -> Unit) : Outcome
    }

    /** What saves a setting as the user's own change does, but for telling
     *  the recorder, which an import does once for all of them. */
    class Switches(val app: Context, val settings: SettingsActions, val answer: AnswerController, val recorder: RecorderAndSetup)

    /**
     * A setting the file carries, under its preference's own [name].
     * [read]: as it is here, null where this phone has no such choice, which
     * is then not written. [parse]: the file's value if it is one, else null.
     */
    class Carried<T : Any>(
        val name: String,
        @param:StringRes private val title: Int,
        private val read: (Context) -> T?,
        private val parse: (Any) -> T?,
        private val json: (T) -> Any,
        private val words: (Context, T) -> String,
        private val save: Switches.(T) -> Unit,
        private val note: (Context, T, T) -> String? = { _, _, _ -> null },
        private val notHere: (Context, T) -> String? = { _, _ -> null },
        /** How many parts of a value are left out, the rest of it used. */
        val leftOut: (Any) -> Int = { 0 },
    ) {
        fun writeTo(context: Context, to: JSONObject) {
            read(context)?.let { to.put(name, json(it)) }
        }

        fun outcome(context: Context, value: Any): Outcome {
            val wanted = parse(value) ?: return Outcome.Unusable
            notHere(context, wanted)?.let { return Outcome.NotHere(it) }
            val now = read(context) ?: return Outcome.Same
            // By its words, which are what the user is shown: two values this
            // phone says and does alike - the earpiece at the ear, with no
            // sensor for it - are no change.
            val from = words(context, now)
            val to = words(context, wanted)
            if (from == to) return Outcome.Same
            return Outcome.Changes(SettingsChange(com.jemcik.jemrec.text.words(title), from, to, note(context, now, wanted))) { it.save(wanted) }
        }
    }

    private fun onOff(on: Boolean): String = words(if (on) R.string.file_on else R.string.file_off)

    private fun switch(
        name: String,
        @StringRes title: Int,
        read: (Context) -> Boolean,
        words: (Boolean) -> String = ::onOff,
        note: (Context, Boolean, Boolean) -> String? = { _, _, _ -> null },
        save: Switches.(Boolean) -> Unit,
    ) = Carried(name, title, read, { it as? Boolean }, { it }, { _, on -> words(on) }, save, note)

    private inline fun <reified E : Enum<E>> choice(
        name: String,
        @StringRes title: Int,
        noinline read: (Context) -> E?,
        noinline words: (Context, E) -> String,
        noinline notHere: (Context, E) -> String? = { _, _ -> null },
        noinline save: Switches.(E) -> Unit,
    ) = Carried(
        name, title, read, { value -> enumValues<E>().firstOrNull { it.name == value } }, { it.name }, words, save,
        notHere = notHere,
    )

    private fun number(
        name: String,
        @StringRes title: Int,
        choices: List<Int>,
        read: (Context) -> Int,
        words: (Int) -> String,
        note: (Context, Int, Int) -> String? = { _, _, _ -> null },
        save: Switches.(Int) -> Unit,
    ) = Carried(name, title, read, { value -> (value as? Int)?.takeIf { it in choices } }, { it }, { _, n -> words(n) }, save, note)

    /** In Settings' order. */
    val SETTINGS: List<Carried<*>> = listOf(
        choice<RecordingMode>("recording_mode", R.string.file_automatic, RecordingMode::of, { _, mode -> onOff(mode == RecordingMode.AUTOMATIC) }) {
            settings.saveAutomatic(it == RecordingMode.AUTOMATIC)
        },
        switch(PhoneCallsSetting.KEY, R.string.file_phone_calls, PhoneCallsSetting::of) { settings.savePhoneCalls(it) },
        number("answer_delay_s", R.string.file_answer_after, AnsweringMachine.DELAYS, AnsweringMachine::delay, { counted(R.plurals.file_seconds, it) }) {
            answer.setDelay(it)
        },
        switch("answer_dnd_short", R.string.file_answer_dnd, AnsweringMachine::dndShort, ::afterRings) {
            answer.setDndShort(it)
        },
        switch("answer_strangers_at_once", R.string.file_answer_strangers, AnsweringMachine::strangersAtOnce, ::strangersAnswered) {
            answer.setStrangersAtOnce(it)
        },
        number("answer_longest_s", R.string.file_answer_longest, AnsweringMachine.LONGEST, AnsweringMachine::longest, ::longestMessage) {
            // Not AnswerController's, which sends it to the recorder there and then.
            AnsweringMachine.setLongest(app, it)
        },
        switch("answer_beep", R.string.file_answer_beep, AnsweringMachine::beep) { answer.setBeep(it) },
        Carried(
            "voip_apps", R.string.file_messengers,
            read = { if (VoipApps.supported(it)) VoipApps.enabled(it) else null },
            parse = ::messengers,
            json = { JSONArray(it.sorted()) },
            words = ::messengerWords,
            save = { settings.saveVoipApps(it) },
            notHere = { context, apps -> if (apps.isEmpty() || VoipApps.supported(context)) null else words(R.string.file_not_here_messengers) },
            leftOut = { value -> (value as? JSONArray)?.items()?.count { it is String && VoipApps.byPackage(it) == null } ?: 0 },
        ),
        switch(
            "call_tracking", R.string.file_tracking, CallTracking::enabled,
            note = { context, _, on -> if (!on && AnsweringMachine.enabled(context)) words(R.string.file_tracking_note) else null },
        ) { settings.saveCallTracking(it) },
        choice<Look>("look", R.string.file_theme, { Looks.choice(it).look }, { _, look -> lookName(look) }) { settings.setLook(it) },
        choice<LightDark>("light_dark", R.string.file_light_dark, { Looks.choice(it).lightDark }, { _, choice -> capitalFirst(lightDarkSummary(choice)) }) {
            settings.setLightDark(it)
        },
        choice<PlayThrough>(
            "play_through", R.string.file_play,
            { if (EarWatch.hasEarpiece(it)) PlayThroughSetting.of(it) else null },
            { context, choice -> playThroughLabel(choice, EarWatch.canDarkenScreen(context)) },
            // Said only of a choice made on the other phone: the one JemRec
            // comes with takes nothing from this phone.
            notHere = { context, choice ->
                if (choice == PlayThrough.LOUDSPEAKER_AND_EAR || EarWatch.hasEarpiece(context)) null else words(R.string.file_not_here_earpiece)
            },
        ) { settings.setPlayThrough(it) },
        switch("both_ears", R.string.file_both_ears, BothEarsSetting::of) { settings.setBothEars(it) },
        choice<PlaySpeed>("play_speed", R.string.speed_title, PlaySpeedSetting::of, { _, speed -> speedLabel(speed) }) { settings.setPlaySpeed(it) },
        switch("skip_silence", R.string.speed_skip_title, SkipSilenceSetting::of) { settings.setSkipSilence(it) },
        choice<FileNames.Format>(
            "file_names", R.string.file_names, FileNames::format, { _, format -> fileNamesLabel(format) },
            notHere = { context, format ->
                if (format != FileNames.Format.HONOR || FileNames.honorDialer(context)) null else words(R.string.file_not_here_honor)
            },
        ) { settings.setFileNames(it) },
        choice<RecordingQuality>("recording_quality", R.string.file_quality, QualitySetting::of, { _, quality -> qualityLabel(quality) }) {
            settings.saveQuality(it)
        },
        number(
            "auto_delete_after_days", R.string.file_delete_old, Retention.AGE_CHOICES, Retention::maxAgeDays, ::oldSummary,
            note = { _, now, wanted -> if (wanted != 0 && (now == 0 || wanted < now)) words(R.string.file_delete_old_note, Trash.DAYS) else null },
        ) { settings.saveAutoDelete(afterDays = it) },
        number(
            "auto_delete_shorter_than", R.string.file_delete_short, Retention.SHORT_CHOICES, Retention::minSeconds, ::shortSummary,
            note = { _, now, wanted -> if (wanted > now) words(R.string.file_delete_short_note, Trash.DAYS) else null },
        ) { settings.saveAutoDelete(shorterThan = it) },
        switch("after_call_notice", R.string.file_after_call, AfterCall::enabled) { settings.setAfterCallNotice(it) },
        choice<OffMode>("off_mode", R.string.file_when_off, DebugSwitchesOff::mode, { _, mode -> offModeTitle(mode) }) { recorder.setOffMode(it) },
        switch("off_reminder", R.string.file_off_reminder, OffReminder::enabled) { recorder.setOffReminder(it) },
    )

    // The answering machine's choices in its own screen's words, which are
    // private to it: SettingsFileScreenTest holds the two together.
    private fun afterRings(short: Boolean): String =
        if (short) words(R.string.file_answer_two_rings, AnsweringMachine.DND_DELAY) else words(R.string.file_answer_same_delay)

    private fun strangersAnswered(atOnce: Boolean): String = words(if (atOnce) R.string.file_answer_at_once else R.string.file_answer_same_delay)

    private fun longestMessage(seconds: Int): String = when {
        seconds == AnsweringMachine.NO_LIMIT -> words(R.string.file_answer_no_limit)
        seconds % 60 == 0 -> counted(R.plurals.file_minutes, seconds / 60)
        else -> counted(R.plurals.file_seconds, seconds)
    }

    /** Known messengers only: one of a newer version's goes, the rest stay. */
    private fun messengers(value: Any): Set<String>? {
        val packages = (value as? JSONArray)?.items()?.map { it as? String ?: return null } ?: return null
        return packages.filter { VoipApps.byPackage(it) != null }.toSet()
    }

    private fun messengerWords(context: Context, apps: Set<String>): String {
        val installed = VoipApps.installed(context).map { it.pkg }
        return strung(
            VoipApps.KNOWN.filter { it.pkg in apps }
                .map { if (it.pkg in installed) it.settingsName else words(R.string.file_messenger_not_here, it.settingsName) },
        ).ifEmpty { words(R.string.file_off) }
    }
}
