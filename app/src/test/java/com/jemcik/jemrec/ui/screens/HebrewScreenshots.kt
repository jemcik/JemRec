package com.jemcik.jemrec.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jemcik.jemrec.R
import com.jemcik.jemrec.answering.AnswerDiagnostics
import com.jemcik.jemrec.calls.CallButton.Face
import com.jemcik.jemrec.recordings.SoundFacts
import com.jemcik.jemrec.text.Dates
import com.jemcik.jemrec.text.counted
import com.jemcik.jemrec.text.strung
import com.jemcik.jemrec.text.words
import com.jemcik.jemrec.ui.AnswerUi
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.CallButtonPill
import com.jemcik.jemrec.ui.FilePerson
import com.jemcik.jemrec.ui.Person
import com.jemcik.jemrec.ui.RecordingDetails
import com.jemcik.jemrec.ui.Screen
import com.jemcik.jemrec.ui.SettingsChange
import com.jemcik.jemrec.ui.SettingsFileUi
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The app in Hebrew, read from right to left: the four screens every language
 * has, and more than those, as it is the only one whose screens are mirrored -
 * the player in each look, the phone on its side, large text, a selection, the
 * trash, a dialog, a list of changes with its arrows, the button over a call.
 */
@Config(sdk = [36], qualifiers = "iw-rIL-${ScreenTest.PHONE}")
class HebrewScreenshots : TranslatedScreenshots("he") {
    private fun drawn(state: UiState, look: Look = Look.MEMO, fontScale: Float = 1f, answer: AnswerUi = AnswerUi(enabled = true)) =
        show(fontScale, LookChoice(look)) { AppScaffold(state, viewModel(state, answer)) }

    /** Callers with Hebrew names among the rest, one with letters of both. */
    private val playing = Fixtures.playing().let { s ->
        val names = mapOf(1 to "דנה לוי", 3 to "יוסי Cohen")
        s.copy(recordings = s.recordings.mapIndexed { i, r -> names[i]?.let { r.copy(caller = it) } ?: r })
    }

    @Test fun deck() {
        drawn(playing, Look.DECK)
        snap("he-deck")
    }

    @Config(qualifiers = "+night")
    @Test fun multitrackDark() {
        drawn(playing, Look.MULTITRACK)
        snap("he-multitrack-dark")
    }

    @Config(qualifiers = "iw-rIL-w800dp-h360dp-land-hdpi")
    @Test fun landscape() {
        drawn(playing)
        snap("he-landscape")
    }

    @Test fun largeText() {
        drawn(playing, fontScale = 2f)
        snap("he-large-text")
    }

    /** The number, the file and the folder each in their own order. */
    @Test fun details() {
        val dana = playing.recordings[1].copy(number = "+972501234567")
        drawn(playing.copy(details = RecordingDetails(dana, read = true, sound = SoundFacts(2, 48_000), person = Person(dana.caller!!))))
        snapWithDialog("he-details")
    }

    @Test fun selected() {
        drawn(Fixtures.ready().copy(selecting = true, selected = Fixtures.recordings().take(3).map { it.name }.toSet()))
        snap("he-selected")
    }

    @Test fun deleting() {
        val picked = Fixtures.recordings().take(2).map { it.name }.toSet()
        drawn(Fixtures.ready().copy(selecting = true, selected = picked, confirmingDeleteSelected = true))
        snapWithDialog("he-dialog-delete-selected")
    }

    @Test fun trash() {
        val trashed = Fixtures.trashed().map { it.copy(whenLabel = Dates.dayAndTime(it.startedAtMillis!!)) }
        drawn(Fixtures.ready().copy(screen = Screen.TRASH, trashed = trashed))
        snap("he-trash")
    }

    /** What a file would change, in the words the reading of one makes. */
    @Test fun settingsFile() {
        val file = SettingsFileUi(
            asking = true,
            changes = listOf(
                SettingsChange(words(R.string.title_messenger_calls), words(R.string.file_off), strung(listOf("WhatsApp", "Viber"))),
                SettingsChange(words(R.string.title_answering_machine), counted(R.plurals.file_minutes, 1), counted(R.plurals.file_minutes, 2)),
            ),
            people = listOf(FilePerson("דנה לוי"), FilePerson("+380931234567")),
        )
        drawn(Fixtures.ready().copy(screen = Screen.SETTINGS_FILE, settingsFile = file))
        snap("he-settings-file-import")
    }

    @Test fun callButton() {
        show {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Face.entries.forEach { CallButtonPill(it, onRecord = {}, onNotNow = {}) }
            }
        }
        snap("he-call-button")
    }

    @Config(qualifiers = "+h2050dp")
    @Test fun answering() {
        drawn(
            Fixtures.ready().copy(screen = Screen.ANSWERING_MACHINE),
            answer = AnswerUi(
                enabled = true,
                stageOne = AnswerDiagnostics.StageOne(
                    permissions = true, inCallMusic = true, screening = true, describe = "HONOR BKQ-N49 (SM8850) Android API 37",
                ),
                greetingSeconds = 6.4,
                results = mapOf("2G" to AnswerDiagnostics.Verdict.WORKS),
                carrier = "off 0",
            ),
        )
        snap("he-answering")
    }
}
