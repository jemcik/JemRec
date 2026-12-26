package com.jemcik.jemrec.ui

import android.content.Context
import androidx.annotation.StringRes
import com.jemcik.jemrec.R
import com.jemcik.jemrec.calls.CallLogLookup
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.capture.PhoneCallsSetting
import com.jemcik.jemrec.capture.RecordingMode
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.text.counted
import com.jemcik.jemrec.text.listed
import com.jemcik.jemrec.text.strung
import com.jemcik.jemrec.text.words
import com.jemcik.jemrec.ui.SettingsFile.Outcome

/** One line of what an import would change; [alarm] in red. */
data class SettingsChange(
    val title: String,
    val from: String,
    val to: String,
    val note: String? = null,
    val alarm: Boolean = false,
)

/** Someone in the file, by the name in this phone's contacts - or, not among
 *  them, a number - with what else there is to say; or someone chosen here
 *  whom the file does not have. */
data class FilePerson(val name: String, val note: String? = null)

/** What a phone had that does not travel, by its [word] in the file: the
 *  user of the next one has it to do by hand. */
enum class ByHand(val word: String) {
    FOLDER("folder"),
    MACHINE("answering_machine"),
    RECORD_BUTTON("record_button"),
    CALLER_NAMES("caller_names"),
    START_WITHOUT_WIFI("start_without_wifi"),
    MONO("mono"),
}

/** What an import leaves to the user, as the file has it: which of it is
 *  still to do is [leftToDo]'s to say. */
data class LeftByHand(
    val had: Set<ByHand> = emptySet(),
    /** The rules ask for people, and none could be put in. */
    val nobodyChosen: Boolean = false,
    /** How many people the file has, and the numbers of those not among
     *  this phone's contacts. */
    val people: Int = 0,
    val missing: List<String> = emptyList(),
    /** The links to those chosen here once the import was done: the missing
     *  are in once as many others are. */
    val chosen: Set<String> = emptySet(),
)

/**
 * What a settings file comes to on this phone, worked out before anything is
 * changed: the lines the user is shown and the saves an import makes, from
 * one look, so that what is done is what was said.
 */
internal class SettingsPlan(
    val changes: List<SettingsChange>,
    /** What of the file cannot be used here, and why. */
    val notUsed: List<String>,
    /** The file's people wait for the contacts to be allowed. */
    val needsContacts: Boolean,
    /** And imported without them, what is said of it. */
    val withoutContacts: String?,
    val left: LeftByHand,
    val saves: List<(SettingsFile.Switches) -> Unit>,
    /** The rules to put in, and the people for them, if they change. */
    val rules: SettingsFile.Rules?,
    val people: List<ChosenPeople.Person>,
    /** Them, those not found and those no longer chosen, as shown, under
     *  what the list is for. */
    val peopleShown: List<FilePerson>,
    val peopleLine: String?,
) {
    companion object {
        /** Blocking: the contacts are asked about each number. */
        fun of(context: Context, file: SettingsFile.Contents): SettingsPlan {
            val changes = mutableListOf<SettingsChange>()
            val notUsed = mutableListOf<String>()
            val saves = mutableListOf<(SettingsFile.Switches) -> Unit>()
            var unusable = file.unknown
            for (setting in SettingsFile.SETTINGS) {
                val value = file.values[setting.name] ?: continue
                unusable += setting.leftOut(value)
                when (val outcome = setting.outcome(context, value)) {
                    Outcome.Unusable -> unusable++
                    Outcome.Same -> Unit
                    is Outcome.NotHere -> notUsed += outcome.why
                    is Outcome.Changes -> {
                        changes += outcome.change
                        saves += outcome.save
                    }
                }
            }
            val rules = file.rules?.let { rules(context, it, notForRecording(context, file)) } ?: RulesPlan()
            rules.change?.let { changes.add(0, it) }
            if (!rules.needsContacts) rules.held?.let { notUsed += it }
            if (unusable > 0) {
                notUsed += counted(R.plurals.plan_not_used, unusable)
            }
            return SettingsPlan(
                changes, notUsed, rules.needsContacts,
                withoutContacts = rules.held.takeIf { rules.needsContacts },
                left = LeftByHand(file.byHand, rules.held != null, file.rules?.people.orEmpty().size, rules.missing),
                saves = saves,
                rules = file.rules.takeIf { rules.change != null },
                people = rules.people,
                peopleShown = rules.shown,
                peopleLine = rules.line,
            )
        }
    }
}

/** Why the rules on whose calls to record decide only whom the answering
 *  machine answers once [file] is imported - phone calls switched off, or
 *  JemRec asking about each - or null where they decide the recording too. */
private fun notForRecording(context: Context, file: SettingsFile.Contents): NotRecording? {
    val mode = RecordingMode.entries.firstOrNull { it.name == file.values["recording_mode"] } ?: RecordingMode.of(context)
    val phoneCalls = file.values[PhoneCallsSetting.KEY] as? Boolean ?: PhoneCallsSetting.of(context)
    return when {
        !phoneCalls -> NotRecording.PHONE_CALLS_OFF
        mode == RecordingMode.ON_DEMAND -> NotRecording.ASKS_EACH
        else -> null
    }
}

/** [text]: what the rules decide then. */
private enum class NotRecording(@param:StringRes val text: Int) {
    PHONE_CALLS_OFF(R.string.plan_rules_note_calls_off),
    ASKS_EACH(R.string.plan_rules_note_asks),
}

/** What the file's rules on whose calls to record come to here. */
private class RulesPlan(
    val change: SettingsChange? = null,
    val people: List<ChosenPeople.Person> = emptyList(),
    val shown: List<FilePerson> = emptyList(),
    val line: String? = null,
    val missing: List<String> = emptyList(),
    val needsContacts: Boolean = false,
    /** Why the file's rules do not go in, in words: this phone's stay. Said
     *  wherever they are not used: with nothing said, an import that left
     *  them out read as one that had nothing to change (1.23's review). */
    val held: String? = null,
)

/**
 * "Only these people" with nobody chosen records no contact at all, so rules
 * that ask for people go in with at least one of them, or not at all: the
 * file's choice, its other-numbers switch and its people together.
 */
private fun rules(context: Context, wanted: SettingsFile.Rules, notRecording: NotRecording?): RulesPlan {
    val now = SettingsFile.Rules(CallRules.contacts(context), CallRules.otherNumbers(context), null)
    if (!wanted.needsPeople) {
        val change = ruleChange(now, wanted, ChosenPeople.count(context), people = 0, notRecording)
        // All but nobody and all are one rule in two settings, in their words too.
        return RulesPlan(change.takeUnless { it.from == it.to })
    }
    if (wanted.people.isNullOrEmpty()) {
        val leftOut = wanted.leftOut
        return RulesPlan(held = if (leftOut == 0) words(R.string.plan_held_nobody) else counted(R.plurals.plan_held_left_out, leftOut))
    }
    if (!CallLogLookup.photosGranted(context)) {
        return RulesPlan(needsContacts = true, held = words(R.string.plan_held_contacts_not_read))
    }
    val looked = ChosenPeople.find(context, wanted.people)
    val here = ChosenPeople.here(context)
    if (looked == null || here == null) return RulesPlan(held = words(R.string.plan_held_contacts_no_answer))
    if (looked.found.isEmpty()) {
        val nobody = if (looked.missing.size == 1) R.string.plan_held_person_not_here else R.string.plan_held_people_not_here
        return RulesPlan(held = words(nobody), missing = looked.missing)
    }
    val ids = looked.found.map { it.id }.toSet()
    if (wanted.contacts == now.contacts && wanted.others == now.others && here.map { it.id }.toSet() == ids) {
        return RulesPlan(missing = looked.missing)
    }
    // A number in no contact is one of the other numbers to the rules
    // (CallRules.keeps), whoever it is.
    val stranger = words(
        when {
            notRecording != null -> if (wanted.others) R.string.plan_person_not_here_answered else R.string.plan_person_not_here_not_answered
            else -> if (wanted.others) R.string.plan_person_not_here_recorded else R.string.plan_person_not_here_not_recorded
        },
    )
    val shown = looked.found.map { FilePerson(it.name, looked.apart[it.id]?.let(::apart)) } +
        looked.missing.map { FilePerson(it, stranger) } +
        here.filterNot { it.id in ids }.map { FilePerson(it.name, words(R.string.plan_person_taken_off)) }
    return RulesPlan(
        ruleChange(now, wanted, here.size, looked.found.size, notRecording), looked.found, shown,
        line = rulesListLine(rulesState(wanted, looked.found.size, recording = notRecording == null)),
        missing = looked.missing,
    )
}

/** Of someone found, whose contact here has not every number the file has for
 *  them - or is someone else, of the same landline. Calls with those numbers
 *  go by whoever has them here, a contact not chosen or the switch for other
 *  numbers, and the name alone would not say so. */
private fun apart(numbers: List<String>): String {
    val more = numbers.size - 1
    return if (more == 0) words(R.string.plan_person_other_number, numbers.first())
    else counted(R.plurals.plan_person_other_numbers, more, numbers.first(), more)
}

/** [rules] with [chosen] people in their list, for Settings' own words of
 *  them: as if JemRec could tell who calls - what they are without that is in
 *  what is left to do. */
private fun rulesState(rules: SettingsFile.Rules, chosen: Int, recording: Boolean) = UiState(
    automatic = recording, canReadCallLog = true, canReadContacts = true,
    ruleContacts = rules.contacts, ruleOtherNumbers = rules.others,
    ruleChosen = List(chosen) { CallRules.Chosen("$it", "", null) },
)

private fun ruleChange(now: SettingsFile.Rules, wanted: SettingsFile.Rules, here: Int, people: Int, notRecording: NotRecording?): SettingsChange {
    // Settings says no more of the rules in Ask first, or with phone calls
    // off, than that they are not used for recording; what they are changed to is said all the same.
    fun summary(rules: SettingsFile.Rules, chosen: Int) =
        rulesSummary(rulesState(rules, chosen, recording = true)).let { if (it.nothing && notRecording != null) RulesSummary(words(R.string.plan_rules_nobody)) else it }
    val to = summary(wanted, people)
    val from = summary(now, here)
    return SettingsChange(
        words(R.string.plan_rules_title), from.text,
        // As many people, and not the same ones.
        if (wanted.needsPeople && to.text == from.text) words(R.string.plan_rules_other_people, to.text) else to.text,
        note = notRecording?.let { words(it.text) },
        alarm = to.nothing,
    )
}

/** As many numbers as a row's three lines have room for, and how many more. */
private const val NUMBERS_SHOWN = 2

private fun missingSummary(all: List<String>): String {
    val shown = strung(all.take(NUMBERS_SHOWN))
    return if (all.size > NUMBERS_SHOWN) words(R.string.plan_left_missing_text_more, shown, all.size - NUMBERS_SHOWN)
    else words(R.string.plan_left_missing_text, shown)
}

/** One thing still to do by hand after an import, and where it is done. */
internal data class LeftToDo(val place: Place, val title: String, val summary: String) {
    enum class Place { FOLDER, HONOR_FOLDER, WHOSE_CALLS, MACHINE, RECORD_BUTTON, CALLER_NAMES, START_WITHOUT_WIFI, MONO, PERMISSIONS }
}

/** What waits for the call log and the contacts: [alone], a sentence of its
 *  own, and [named] among others. */
private enum class Waits(@param:StringRes val alone: Int, @param:StringRes val named: Int) {
    RULES(R.string.plan_left_allow_rules, R.string.plan_waits_rules),
    FILE_NAMES(R.string.plan_left_allow_file_names, R.string.plan_waits_file_names),
    MACHINE(R.string.plan_left_allow_machine, R.string.plan_waits_machine),
}

/**
 * What is still to do of [left], as the settings are now: a line goes once
 * its thing is done, wherever the user did it.
 */
internal fun leftToDo(left: LeftByHand, state: UiState, answer: AnswerUi): List<LeftToDo> = buildList {
    fun line(place: LeftToDo.Place, title: String, summary: String) = add(LeftToDo(place, title, summary))
    val honorNames = state.fileNames == FileNames.Format.HONOR
    if (!state.canReadCallLog || !state.canReadContacts) {
        val rulesSet = state.ruleContacts != CallRules.Contacts.ALL || !state.ruleOtherNumbers
        val waiting = listOfNotNull(
            Waits.RULES.takeIf { rulesSet || left.nobodyChosen },
            // A number is the call log's to give, a name too: the contacts
            // only add to it.
            Waits.FILE_NAMES.takeIf { state.fileNames != FileNames.Format.DATE && !state.canReadCallLog },
            Waits.MACHINE.takeIf { (answer.enabled || ByHand.MACHINE in left.had) && strangersSummary(answer, state).problem },
        )
        if (waiting.isNotEmpty()) {
            val summary = waiting.singleOrNull()?.let { words(it.alone) } ?: words(R.string.plan_left_allow_several, listed(waiting.map { words(it.named) }))
            line(LeftToDo.Place.PERMISSIONS, words(R.string.plan_allow_title), summary)
        }
    }
    if (honorNames && state.honorDialer && !state.inHonorFolder) {
        line(LeftToDo.Place.HONOR_FOLDER, words(R.string.plan_left_honor_folder, FileNames.HONOR_FOLDER), words(R.string.plan_left_honor_folder_text))
    } else if (ByHand.FOLDER in left.had && state.usingDefaultFolder) {
        line(LeftToDo.Place.FOLDER, words(R.string.plan_left_folder), words(R.string.plan_left_folder_text))
    }
    val peopleIn = SettingsFile.needsPeople(state.ruleContacts) && state.ruleChosen.isNotEmpty()
    if (left.nobodyChosen && left.missing.isEmpty() && !peopleIn) {
        line(LeftToDo.Place.WHOSE_CALLS, words(R.string.plan_left_people), words(R.string.plan_left_people_text))
    }
    if (left.missing.isNotEmpty() && state.ruleChosen.count { it.key !in left.chosen } < left.missing.size) {
        line(
            LeftToDo.Place.WHOSE_CALLS,
            counted(R.plurals.plan_left_missing, left.missing.size),
            missingSummary(left.missing),
        )
    }
    if (ByHand.MACHINE in left.had && !answer.enabled) {
        line(
            LeftToDo.Place.MACHINE, words(R.string.plan_left_machine),
            words(if (answer.greetingSeconds == null) R.string.plan_left_machine_no_greeting else R.string.plan_left_machine_greeting),
        )
    }
    if (ByHand.RECORD_BUTTON in left.had && !state.callButton && !state.automatic) {
        line(LeftToDo.Place.RECORD_BUTTON, words(R.string.plan_left_record_button), words(R.string.plan_left_record_button_text))
    }
    if (ByHand.CALLER_NAMES in left.had && !state.voipNames && state.voipSupported && state.voipEnabled.isNotEmpty() && state.voipInstalled.isNotEmpty()) {
        line(LeftToDo.Place.CALLER_NAMES, words(R.string.plan_left_caller_names), words(R.string.plan_left_caller_names_text))
    }
    if (ByHand.START_WITHOUT_WIFI in left.had && !state.startWithoutWifi) {
        line(LeftToDo.Place.START_WITHOUT_WIFI, words(R.string.plan_left_start_without_wifi), words(R.string.plan_left_start_without_wifi_text))
    }
    if (ByHand.MONO in left.had && !state.monoCalls) {
        line(LeftToDo.Place.MONO, words(R.string.plan_left_mono), words(R.string.plan_left_mono_text))
    }
}
