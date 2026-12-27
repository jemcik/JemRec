package com.jemcik.jemrec.ui

import androidx.annotation.StringRes
import com.jemcik.jemrec.R
import com.jemcik.jemrec.setup.SetupStep
import com.jemcik.jemrec.text.capitalFirst
import com.jemcik.jemrec.text.counted
import com.jemcik.jemrec.text.listed
import com.jemcik.jemrec.text.sentences
import com.jemcik.jemrec.text.words

/**
 * What the home screen's header says, worked out once for all three looks so
 * they cannot disagree: Deck's LCD, Memo's words and pills and Multitrack's
 * LEDs are three drawings of these facts.
 */
internal enum class RecorderStatus {
    /** Switched off: no call is recorded. */
    OFF,
    /** Switched on and not yet finished starting: the recorder being
     *  rebuilt, a few seconds. */
    STARTING,
    /** Switched on, and not everything read yet: the window just opened, its
     *  first look at the recorder out (UiState.recorderUnread) or at the
     *  settings that say whether it can ask (listUnread). Said as
     *  that and drawn still, no mark lit, since nothing is starting and no
     *  setting it marks has been read: the defaults said "Cannot record"
     *  until the first reading landed, seconds on a phone with the recorder
     *  down or a folder chosen, and then "Starting" with its animation, the
     *  answering machine's and messengers' marks growing as the reading
     *  landed (reviews, 2026-11-18). */
    CHECKING,
    READY,
    /** Switched on, and no call can be recorded - the recorder down, Ask
     *  first unable to ask, or every kind of call switched off: Instruction
     *  says what brings it back. */
    CANNOT,
}

/** [marks]: what is on, for the headers - with neither phone calls nor a
 *  messenger's recorded and no message taken, JemRec up records nothing. Null
 *  where only the recorder matters. */
internal fun recorderStatus(state: UiState, marks: Marks? = null): RecorderStatus = when {
    !state.enabled -> RecorderStatus.OFF
    // Before Starting: the recorder is started again as it is found down,
    // the lists in or not, and the answering machine's and messengers' marks
    // would come up beside the animation as they land.
    state.listUnread -> RecorderStatus.CHECKING
    state.starting -> RecorderStatus.STARTING
    state.recorderUnread -> RecorderStatus.CHECKING
    state.daemonRunning -> if (marks?.nothingOn == true || marks?.recordsCalls != false && cannotAsk(state)) RecorderStatus.CANNOT else RecorderStatus.READY
    else -> RecorderStatus.CANNOT
}

/** The status a setting's own row draws its mark by, in Settings: what is set
 *  is known once the screen is drawn, whatever the recorder says - the
 *  header's Checking would have each mark dark beside a switch that is on,
 *  until it is in. */
internal fun rowStatus(state: UiState): RecorderStatus = recorderStatus(state.copy(recorderUnread = false))

/** In Ask first, its question cannot show, so no call is recorded, the
 *  recorder up or not: JemRec's notifications off, or the question's own
 *  (NotificationHealth) - or the Battery setting Restricted with exact call
 *  tracking off, where Android refuses the wake that would put the question
 *  up (BatteryHealth; with tracking on, Telecom's bind lets a phone call's
 *  through - no help with phone calls off, where only a messenger's is asked
 *  about, and one outside Telecom is refused; one through it, as Meet's,
 *  binds JemRec too, and whether its question then shows is not measured: a
 *  warning too many rather than a call lost). Said as "cannot record", not
 *  "ready": the header said ready over a notice saying no call was being
 *  recorded. */
internal fun cannotAsk(state: UiState): Boolean =
    !state.automatic && (askFirstsNotificationsOff(state) || (state.batteryRestricted == true && !(state.callTracking && state.phoneCalls)))

/** Ask first's notifications off: all of JemRec's, or the question's - and
 *  no button over calls to ask with in their place. */
internal fun askFirstsNotificationsOff(state: UiState): Boolean =
    !callButtonWorks(state) && (
        state.notificationsOff == com.jemcik.jemrec.calls.NotificationHealth.Off.ALL ||
            state.notificationsOff == com.jemcik.jemrec.calls.NotificationHealth.Off.ASK_FIRST
        )

/** Ask first's button over calls (CallButton), switched on and let show. */
internal fun callButtonWorks(state: UiState): Boolean = state.callButton && state.overlayAllowed == true

/**
 * The settings a header marks, one mark each, shown only while they are on.
 *
 * The four that change what happens to a call: whether it is recorded without
 * asking ([automatic] - one setting, so AUTO or ASK, never both), answered
 * ([answering]), recorded from a messenger app ([messengers]), and deleted
 * later ([autoDeleteDays], 0 for never). The rest stay in Settings - but
 * [phoneCalls] off, which is said in the mark of what is left, the messengers'
 * or the answering machine's ("only"), and in the mode's words: forgotten,
 * that switch loses calls.
 */
internal data class Marks(
    val automatic: Boolean,
    val answering: Boolean,
    val messengers: Boolean,
    val autoDeleteDays: Int,
    val phoneCalls: Boolean = true,
) {
    /** The mode applies to some call: a phone call, or a messenger's. */
    val recordsCalls: Boolean get() = phoneCalls || messengers

    /** Not a call recorded, nor a message taken. */
    val nothingOn: Boolean get() = !recordsCalls && !answering
}

internal fun marks(state: UiState, answering: Boolean) = Marks(
    automatic = state.automatic,
    // The machine is the recorder's, and off with all debugging there is no
    // recorder: set, but not answering, so not lit. Neither it nor the
    // messengers before anything is read: the machine's settings and the
    // apps installed come with the first reading's lists, and their marks
    // grew as they landed, in every state and in what a screen reader heard
    // (reviews, 2026-11-18). The recorder has no say in either. The mode and
    // auto-delete are the preferences', there from the first frame.
    answering = answering && !state.debuggingOff && !state.listUnread,
    messengers = !state.listUnread && state.voipSupported && state.voipInstalled.any { it.pkg in state.voipEnabled },
    autoDeleteDays = state.autoDeleteAfterDays,
    phoneCalls = state.phoneCalls,
)

/** [marks] for the settings' own rows: each says what it is set to, and
 *  "only", what is left with phone calls off, is the header's to say. */
internal fun rowMarks(state: UiState, answering: Boolean) = marks(state, answering).copy(phoneCalls = true)

/** Auto-delete's age, short: "90D", "6M", "1Y" - as Settings offers them. */
internal fun ageMark(days: Int): String = when (days) {
    180 -> words(R.string.header_mark_months)
    365 -> words(R.string.header_mark_year)
    else -> words(R.string.header_mark_days, days)
}

/** The same age, short, in words: "90 d", "6 mo", "1 yr" - Memo's line. */
internal fun ageShort(days: Int): String = when (days) {
    180 -> words(R.string.header_short_months)
    365 -> words(R.string.header_short_year)
    else -> words(R.string.header_short_days, days)
}

/** The same age in words: what a screen reader hears in the header, and
 *  what Settings offers. */
internal fun ageWords(days: Int): String = when (days) {
    180 -> words(R.string.header_months)
    365 -> words(R.string.header_year)
    else -> counted(R.plurals.header_days, days)
}

/** The settings that have a mark, in the order the headers show them. */
internal enum class Marked { MODE, ANSWERING, MESSENGERS, AUTO_DELETE }

/** One setting's mark: its label, and whether it is lit - shown, on Deck's
 *  LCD; a lit LED, on Multitrack's. [days] is auto-delete's age, which Memo
 *  writes out ("90 d") where the others print the label. */
internal data class HeaderMark(val setting: Marked, val label: String, val lit: Boolean, val days: Int = 0)

/** A mark as it is drawn, header or Settings, for the tests to measure: the
 *  two are one composable each look, and must come out one size. */
internal fun markFaceTag(mark: HeaderMark) = "markface-${mark.setting}-${if (mark.lit) "lit" else "dark"}"

/**
 * [setting]'s mark, as the header shows it - and as its row in Settings shows
 * it, design C of the canvas's "Settings, three ways" (the user's choice,
 * 2026-10-23: "it will definitely help users to understand what is in the
 * header"). One function for both; what phone calls off changes is the
 * header's alone (rowMarks): "only", and the mode dark with no call left to
 * it. With recording off the mode does not apply, so its mark goes out; the
 * others stay - they are still set.
 */
internal fun headerMark(setting: Marked, marks: Marks, status: RecorderStatus): HeaderMark {
    // Nothing read yet: no mark lit, as none has been read (CHECKING).
    val read = status != RecorderStatus.CHECKING
    return when (setting) {
        Marked.MODE -> HeaderMark(setting, if (marks.automatic) words(R.string.header_mark_auto) else words(R.string.header_mark_ask), read && status != RecorderStatus.OFF && marks.recordsCalls)
        Marked.ANSWERING -> HeaderMark(setting, if (marks.answering && !marks.recordsCalls) words(R.string.header_mark_answering_only) else words(R.string.header_mark_answering), read && marks.answering)
        Marked.MESSENGERS -> HeaderMark(setting, if (marks.messengers && !marks.phoneCalls) words(R.string.header_mark_messengers_only) else words(R.string.header_mark_messengers), read && marks.messengers)
        Marked.AUTO_DELETE -> HeaderMark(
            setting,
            if (marks.autoDeleteDays > 0) words(R.string.header_mark_delete_after, ageMark(marks.autoDeleteDays)) else words(R.string.header_mark_delete),
            read && marks.autoDeleteDays > 0,
            marks.autoDeleteDays,
        )
    }
}

/** Every setting's mark, lit or not, in order: Multitrack's LEDs. */
internal fun headerMarks(marks: Marks, status: RecorderStatus): List<HeaderMark> =
    Marked.entries.map { headerMark(it, marks, status) }

/** The lit marks, in order: what Deck's LCD prints - it leaves out what is
 *  off, where Multitrack's LEDs go dark. */
internal fun litMarks(marks: Marks, status: RecorderStatus): List<HeaderMark> =
    headerMarks(marks, status).filter { it.lit }

/** What the header asks of the user while nothing can be recorded; each
 *  look words it its own way. [tap], where the words are a tap: what
 *  TalkBack says the tap does (instructionTap). */
internal enum class Instruction(@param:StringRes private val tapText: Int? = null, val cannotAsk: Boolean = false) {
    /** Recording is off: the record control turns it on. */
    SWITCH_ON,
    /** Off with all debugging (When JemRec is off): the record control turns
     *  it on, over Wi-Fi only - unless adbd is on Start without Wi-Fi's port,
     *  and then it is a plain SWITCH_ON. */
    SWITCH_ON_OVER_WIFI,
    /** Android has not allowed this Wi-Fi: a tap asks. */
    ALLOW_WIFI(R.string.header_tap_allow_wifi),
    /** No Wi-Fi: the recorder comes back by itself once there is one. */
    JOIN_WIFI,
    /** On Wi-Fi, and Wireless debugging turns JemRec away - a deleted
     *  pairing, likeliest: a tap opens setup's pairing step. */
    PAIR_AGAIN(R.string.header_tap_pair),
    /** On Wi-Fi, and the recorder did not come back for a reason no revive
     *  has named yet: a tap tries again. */
    START_AGAIN(R.string.header_tap_start_again),
    /** Ask first cannot ask (cannotAsk): a tap turns the notifications on
     *  as home's notice does - Android's question first where the
     *  permission is what is missing, else its settings for JemRec or for
     *  the question (rememberTurnOnNotifications). */
    TURN_ON_NOTIFICATIONS(R.string.header_tap_notifications, cannotAsk = true),
    /** Ask first cannot ask with the Battery setting Restricted and exact
     *  call tracking or phone calls off (cannotAsk): a tap opens App info,
     *  where it is lifted (BatteryHealth). */
    ALLOW_BACKGROUND(R.string.header_tap_battery, cannotAsk = true),
    /** Phone calls switched off, no messenger on, and no answering machine: a
     *  tap opens Settings at Phone calls. */
    CHOOSE_CALLS(R.string.header_tap_choose_calls),
    ;

    /** Read as it is asked: an enum is made once, and a text kept in one
     *  would stay in the language of then. */
    val tap: String? get() = tapText?.let { words(it) }
}

/**
 * The recorder down: off Wi-Fi, Wi-Fi is what brings it back, whatever else
 * is wrong; on Wi-Fi, what the last failed revive found (RecorderHealth) -
 * this Wi-Fi not allowed, the pairing refused, or neither yet. Two refusals
 * in a row make the pairing the cause; after one it is a try again, whose
 * tap makes the second.
 */
internal fun instruction(state: UiState, marks: Marks? = null): Instruction? = when (recorderStatus(state, marks)) {
    RecorderStatus.OFF -> if (onNeedsWifi(state)) Instruction.SWITCH_ON_OVER_WIFI else Instruction.SWITCH_ON
    RecorderStatus.CANNOT -> when {
        // The recorder up, and still no call recorded: none is to be, or Ask
        // first cannot ask - its notifications off, or the Battery setting in
        // the way.
        state.daemonRunning && marks?.nothingOn == true -> Instruction.CHOOSE_CALLS
        state.daemonRunning -> if (askFirstsNotificationsOff(state)) Instruction.TURN_ON_NOTIFICATIONS else Instruction.ALLOW_BACKGROUND
        !state.onWifi -> Instruction.JOIN_WIFI
        state.networkNotAllowed -> Instruction.ALLOW_WIFI
        state.pairingRefused -> Instruction.PAIR_AGAIN
        else -> Instruction.START_AGAIN
    }
    else -> null
}

/** Off with all debugging, and nothing but Wi-Fi to come back on over: adbd
 *  is not on Start without Wi-Fi's port. Not said before anything is read:
 *  the port is a reading's, and its default said "turn on over Wi-Fi" for a
 *  port that was open, until the reading landed (review, 2026-11-18). */
internal fun onNeedsWifi(state: UiState): Boolean = state.debuggingOff && !state.portSet && !state.listUnread

/**
 * Whether home gives way to setup's pairing step (RecorderAndSetup.watchPairing watches for
 * it): set up, on home, the recorder down on Wi-Fi, and Wireless debugging
 * turning JemRec away twice in a row - its pairing deleted, likeliest. Only
 * pairing again brings the recorder back, and a line in the header was a
 * sentence to read and a tap to find (the user, 2026-10-24). Another screen
 * is left alone: it happens once home shows again.
 */
internal fun pairingLostOnHome(state: UiState): Boolean =
    state.step == SetupStep.READY && state.screen == Screen.HOME && !state.daemonRunning &&
        recorderStatus(state) == RecorderStatus.CANNOT && state.onWifi && state.pairingRefused

/**
 * All of it as one sentence, for TalkBack: a screen reader hears the state,
 * then what is on - the order a sighted glance takes. Not the last call: the
 * list under the header says it, first in line; nor how many there are: the
 * Recordings tab says that, in every look.
 */
internal fun headerSpeech(state: UiState, marks: Marks): String {
    val status = recorderStatus(state, marks)
    val first = when (status) {
        RecorderStatus.OFF -> when {
            onNeedsWifi(state) -> words(R.string.header_say_off_needs_wifi)
            state.debuggingOff -> words(R.string.header_say_off_debugging)
            else -> words(R.string.header_say_off)
        }
        RecorderStatus.STARTING -> words(R.string.header_say_starting)
        // Nothing read: nothing said of the settings either.
        RecorderStatus.CHECKING -> return words(R.string.header_say_checking)
        RecorderStatus.READY -> when {
            marks.phoneCalls -> if (marks.automatic) words(R.string.header_say_auto) else words(R.string.header_say_asks)
            !marks.messengers -> words(R.string.header_say_messages)
            marks.automatic -> words(R.string.header_say_messengers_auto)
            else -> words(R.string.header_say_messengers_ask)
        }
        RecorderStatus.CANNOT -> when (instruction(state, marks)) {
            Instruction.CHOOSE_CALLS -> words(R.string.header_say_choose_calls)
            Instruction.ALLOW_WIFI -> words(R.string.header_say_allow_wifi)
            Instruction.PAIR_AGAIN -> words(R.string.header_say_pair)
            Instruction.START_AGAIN -> words(R.string.header_say_start_again)
            Instruction.TURN_ON_NOTIFICATIONS -> words(R.string.header_say_notifications)
            Instruction.ALLOW_BACKGROUND -> words(R.string.header_say_battery)
            else -> words(R.string.header_say_join_wifi)
        }
    }
    // Each as its own sentence, and as a thing in a list of them.
    val on = buildList {
        if (marks.answering) add(words(R.string.header_say_answering_on) to words(R.string.header_say_answering))
        // With phone calls off, ready, they were just said. "Messenger
        // calls" is plural: "Messenger calls is on" was what TalkBack said on
        // the Honor (2026-11-20).
        if (marks.messengers && (marks.phoneCalls || status != RecorderStatus.READY)) {
            add(words(R.string.header_say_messengers_on) to words(R.string.header_say_messengers))
        }
        if (marks.autoDeleteDays > 0) {
            val age = ageWords(marks.autoDeleteDays)
            add(words(R.string.header_say_delete_on, age) to words(R.string.header_say_delete, age))
        }
    }
    return when (on.size) {
        0 -> first
        1 -> sentences(first, on.single().first)
        else -> sentences(first, capitalFirst(words(R.string.header_say_all_on, listed(on.map { it.second }))))
    }
}
