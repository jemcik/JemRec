package com.jemcik.jemrec.ui

import android.app.Application
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.StringRes
import com.jemcik.jemrec.R
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.recorder.RecorderSwitch
import com.jemcik.jemrec.recorder.SettingsSync
import com.jemcik.jemrec.recordings.Retention
import com.jemcik.jemrec.text.words
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/** The Export or import settings screen, as it stands. */
data class SettingsFileUi(
    /** A file being saved, read or imported: its rows wait. */
    val working: Boolean = false,
    /** Why the last one came to nothing, on its row. */
    val exportProblem: String? = null,
    val importProblem: String? = null,
    /** A file read, and what it would change: Import or Cancel. */
    val asking: Boolean = false,
    val changes: List<SettingsChange> = emptyList(),
    val people: List<FilePerson> = emptyList(),
    val peopleLine: String? = null,
    val notUsed: List<String> = emptyList(),
    val needsContacts: Boolean = false,
    /** Something changed here between the look and the Import. */
    val lookedAgain: Boolean = false,
    /** An import done: how many settings it changed. */
    val imported: Int? = null,
    val left: LeftByHand = LeftByHand(),
)

/** The name offered for the file: the day in it, to tell two apart. */
internal fun settingsFileName(day: LocalDate = LocalDate.now()): String = "JemRec-settings-$day.json"

/**
 * Settings to a file and back (SettingsFile). Each imported setting is saved
 * by the function its switch calls ([SettingsFile.Switches]) - but the rules
 * on whose calls to record, which go in with their people at once
 * ([SettingsFile.saveRules]) - and the recorder is then told once, of
 * whatever it holds otherwise (SettingsSync.keepInStep). CallVault wrote its
 * preferences alone at first, and app calls switched on by a file read On and
 * were not recorded until the app started again (its ee295d48, 2026-11-21).
 */
internal class SettingsFileActions(
    private val app: Application,
    private val state: MutableStateFlow<UiState>,
    private val log: ActionLog,
    private val actions: Actions,
    private val reading: Reading,
    private val switches: SettingsFile.Switches,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    /** The file being asked about: looked at again when it is imported, and
     *  when the contacts are allowed. Main thread. */
    private var picked: SettingsFile.Contents? = null

    private fun onScreen() = state.value.screen == Screen.SETTINGS_FILE

    private fun show(change: (SettingsFileUi) -> SettingsFileUi) = state.update { it.copy(settingsFile = change(it.settingsFile)) }

    /** The picker's answer: the settings as they are now, into [uri]. */
    fun export(uri: Uri) {
        if (state.value.settingsFile.working) return
        show { SettingsFileUi(working = true) }
        actions.run(Action.EXPORT_SETTINGS) {
            val saved = inTime { cancel ->
                val people = if (SettingsFile.needsPeople(CallRules.contacts(app))) ChosenPeople.numbers(app) else emptyList()
                val text = SettingsFile.write(app, appVersion(app), people)
                if (save(uri, text.toByteArray(), cancel)) people ?: NOT_READ else null
            }
            when {
                saved == null -> {
                    show { it.copy(working = false, exportProblem = words(R.string.file_export_not_saved)) }
                    // Its row is on a screen left meanwhile.
                    if (!onScreen()) log.tell(words(R.string.file_tell_not_saved))
                }
                saved === NOT_READ -> {
                    Log.i(TAG, "settings file: exported, without the chosen people")
                    show { it.copy(working = false) }
                    log.tell(words(R.string.file_tell_saved_without_people))
                }
                else -> {
                    Log.i(TAG, "settings file: exported, with ${saved.size} people")
                    show { it.copy(working = false) }
                    log.tell(words(R.string.file_tell_saved))
                }
            }
        }
    }

    /** Whether [bytes] are all in [uri]. A file begun and not finished is
     *  taken away, and so is the empty one the picker made; one that was
     *  there and would not open is left as it was. */
    private fun save(uri: Uri, bytes: ByteArray, cancel: CancellationSignal): Boolean {
        var begun = false
        return runCatching {
            // "wt": a longer file saved over keeps its old end without it.
            checkNotNull(app.contentResolver.openAssetFileDescriptor(uri, "wt", cancel)) { "not opened" }.use { file ->
                begun = true
                cancel.setOnCancelListener { runCatching { file.close() } }
                val tells = file.parcelFileDescriptor.canDetectErrors()
                file.createOutputStream().use { it.write(bytes) }
                // A cloud's app that has already said it could not take them.
                if (tells) file.parcelFileDescriptor.checkError()
            }
            !cancel.isCanceled
        }.onFailure {
            // Its kind alone: a provider's words may hold the file's name.
            Log.w(TAG, "settings file: not saved: ${it.javaClass.simpleName}")
        }.getOrDefault(false).also { saved ->
            if (!saved && (begun || isEmpty(uri))) runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) }
        }
    }

    private fun isEmpty(uri: Uri): Boolean = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { it.moveToFirst() && !it.isNull(0) && it.getLong(0) == 0L }
    }.getOrNull() == true

    /** The picker's answer: what is in [uri], and what it would change. */
    fun open(uri: Uri) {
        if (state.value.settingsFile.working) return
        picked = null
        show { SettingsFileUi(working = true) }
        actions.run(Action.READ_SETTINGS_FILE) {
            val text = inTime { cancel -> text(uri, cancel) }
            val file = text?.let { withContext(Dispatchers.Default) { SettingsFile.read(it) } }
            when (file) {
                null -> refused("That file could not be read. Copy it to the phone and try again", R.string.file_import_not_read)
                SettingsFile.Read.NotOurs -> refused("That is not a JemRec settings file", R.string.file_import_not_ours)
                SettingsFile.Read.Newer -> refused("A newer JemRec made that file. Update JemRec on this phone first", R.string.file_import_newer)
                is SettingsFile.Read.Ours -> {
                    picked = file.contents
                    ask(plan(file.contents))
                }
            }
            // Left while it was read: let go, as leaving an open question does.
            if (!onScreen()) cancel()
        }
    }

    /** [why] for the log, [said] for the user. */
    private fun refused(why: String, @StringRes said: Int) {
        Log.i(TAG, "settings file: refused - $why")
        show { SettingsFileUi(importProblem = words(said)) }
    }

    private suspend fun plan(file: SettingsFile.Contents): SettingsPlan = withContext(Dispatchers.IO) { SettingsPlan.of(app, file) }

    /** The plan on screen - or, with nothing to change, what is left to do. */
    private fun ask(plan: SettingsPlan, lookedAgain: Boolean = false) {
        if (plan.changes.isEmpty() && !plan.needsContacts) {
            picked = null
            show { SettingsFileUi(imported = 0, notUsed = plan.notUsed, left = plan.left.copy(chosen = ChosenPeople.links(app))) }
        } else {
            show { asked(plan).copy(lookedAgain = lookedAgain) }
        }
    }

    private fun asked(plan: SettingsPlan) = SettingsFileUi(
        asking = true, changes = plan.changes, people = plan.peopleShown, peopleLine = plan.peopleLine, notUsed = plan.notUsed, needsContacts = plan.needsContacts, left = plan.left,
    )

    /** The call log and contacts answered for, while a file waits: its
     *  people can be looked for now. */
    fun permissionsAnswered() {
        val file = picked ?: return
        if (!state.value.settingsFile.asking || state.value.settingsFile.working) return
        show { it.copy(working = true) }
        actions.run(Action.READ_SETTINGS_FILE) {
            ask(plan(file))
            if (!onScreen()) cancel()
        }
    }

    fun cancel() {
        if (state.value.settingsFile.working) return
        picked = null
        show { SettingsFileUi() }
    }

    /** What was said of a file is in the language of then: a question goes, to
     *  be asked again of the file, and so do the reasons under the rows. What
     *  an import done could not use stays as it was said: without it the
     *  screen would call a file that changed nothing here the same as this
     *  phone (1.25's review). */
    fun languageChanged() {
        if (state.value.settingsFile.asking) {
            cancel()
        } else {
            show { it.copy(exportProblem = null, importProblem = null) }
        }
    }

    /** The screen left: a question not answered is let go, and what is left
     *  to do stays for the next visit while there is any. */
    fun left() {
        val now = state.value
        if (now.settingsFile.working) return
        if (now.settingsFile.imported == null || leftToDo(now.settingsFile.left, now, switches.answer.state.value).isEmpty()) cancel()
    }

    /** Import, tapped: what was shown, or - something changed here since -
     *  what it comes to now, to be looked at first. */
    fun import() {
        val file = picked ?: return
        val shown = state.value.settingsFile
        if (!shown.asking || shown.working) return
        show { it.copy(working = true) }
        actions.run(Action.IMPORT_SETTINGS) {
            try {
                val plan = plan(file)
                if (asked(plan) != shown.copy(lookedAgain = false)) {
                    Log.i(TAG, "settings file: something changed since it was read, shown again")
                    ask(plan, lookedAgain = true)
                    if (!onScreen() && state.value.settingsFile.asking) log.tell(words(R.string.file_tell_not_imported_yet))
                } else {
                    carryOut(plan)
                    picked = null
                }
            } finally {
                show { it.copy(working = false) }
            }
        }
    }

    private suspend fun carryOut(plan: SettingsPlan) {
        val rulesBefore = Retention.maxAgeDays(app) to Retention.minSeconds(app)
        plan.saves.forEach { it(switches) }
        val rulesStayed = putRules(plan)
        // The recorder first: many old recordings take a while to move, and a
        // call may start meanwhile. Off the main thread: it reads the greeting
        // whole.
        val told = withContext(Dispatchers.IO) { SettingsSync.keepInStep(app) }
        if (rulesBefore != Retention.maxAgeDays(app) to Retention.minSeconds(app)) switches.settings.applyAutoDelete()
        if (told == null || told.failed.isNotEmpty()) {
            if (RecorderSwitch.isOn(app)) log.say("the recorder will pick up the imported settings ${SettingsSync.NEXT_CHECK}")
        }
        val changed = plan.changes.size - if (rulesStayed != null) 1 else 0
        Log.i(TAG, "settings file: imported, $changed changed, recorder: ${told?.let { it.words() ?: "in step" } ?: "not reached"}")
        switches.answer.reload()
        reading.lists()
        show {
            SettingsFileUi(
                imported = changed,
                notUsed = plan.notUsed + listOfNotNull(plan.withoutContacts, rulesStayed),
                left = plan.left.copy(nobodyChosen = plan.left.nobodyChosen || rulesStayed != null, chosen = ChosenPeople.links(app)),
            )
        }
    }

    /** The file's rules and its people, saved together, or not at all: why
     *  this phone's stayed, or null. */
    private suspend fun putRules(plan: SettingsPlan): String? {
        val rules = plan.rules ?: return null
        val saved = withContext(Dispatchers.IO) {
            val people = if (rules.needsPeople) ChosenPeople.linksTo(app, plan.people) ?: return@withContext false else null
            SettingsFile.saveRules(app, rules, people)
            true
        }
        if (!saved) return words(R.string.plan_held_people_not_read)
        switches.settings.rulesSaved(rules.contacts, rules.others)
        return null
    }

    /** [uri]'s text, or null if it is not to be had. One longer than any of
     *  ours comes back cut short, and so is read as none of ours. */
    private fun text(uri: Uri, cancel: CancellationSignal): String? = runCatching {
        checkNotNull(app.contentResolver.openAssetFileDescriptor(uri, "r", cancel)) { "not opened" }.use { file ->
            // Given up on: closed under a read that waits for a cloud.
            cancel.setOnCancelListener { runCatching { file.close() } }
            val bytes = file.createInputStream().use { it.readNBytesOf(SettingsFile.MAX_BYTES + 1) }
            if (bytes.size > SettingsFile.MAX_BYTES) "" else bytes.decodeToString()
        }
    }.onFailure { Log.w(TAG, "settings file: not read: ${it.javaClass.simpleName}") }.getOrNull()

    /** [work] on a thread it may keep: a provider that does not answer
     *  cannot be interrupted, only left (GreetingFile does the same). */
    private suspend fun <T : Any> inTime(work: (CancellationSignal) -> T?): T? {
        val cancel = CancellationSignal()
        val running = PATIENT.async { runCatching { work(cancel) }.onFailure { Log.w(TAG, "settings file: failed", it) }.getOrNull() }
        return withTimeoutOrNull(timeoutMs) { running.await() } ?: null.also { cancel.cancel() }
    }

    private companion object {
        const val TAG = "JemRec"

        /** A file on the phone takes no time; one in a cloud may never come. */
        const val TIMEOUT_MS = 30_000L

        val PATIENT = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Saved, the chosen people not read: told apart by which list it is. */
        val NOT_READ: List<List<String>> = listOf(emptyList())
    }
}

/** At most [limit] bytes: InputStream.readNBytes is Android 13's. */
private fun java.io.InputStream.readNBytesOf(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val block = ByteArray(16 * 1024)
    while (out.size() < limit) {
        val n = read(block, 0, minOf(block.size, limit - out.size()))
        if (n < 0) break
        out.write(block, 0, n)
    }
    return out.toByteArray()
}
