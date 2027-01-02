package com.jemcik.jemrec.ui

import android.app.Application
import android.app.StatusBarManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import com.jemcik.jemrec.R
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.calls.CallButton
import com.jemcik.jemrec.calls.CallLogLookup
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.calls.VoipCallNotes
import com.jemcik.jemrec.capture.AudioAccess
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.capture.DebugNotificationCleaner
import com.jemcik.jemrec.capture.PhoneCallsSetting
import com.jemcik.jemrec.capture.RecordingMode
import com.jemcik.jemrec.playback.BothEarsSetting
import com.jemcik.jemrec.playback.PlaySpeed
import com.jemcik.jemrec.playback.PlaySpeedSetting
import com.jemcik.jemrec.playback.PlayThrough
import com.jemcik.jemrec.playback.PlayThroughSetting
import com.jemcik.jemrec.playback.SkipSilenceSetting
import com.jemcik.jemrec.recorder.DaemonClient
import com.jemcik.jemrec.recorder.SettingsSync
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.recordings.MonoCallsSetting
import com.jemcik.jemrec.recordings.QualitySetting
import com.jemcik.jemrec.recordings.RecordingQuality
import com.jemcik.jemrec.recordings.RecordingStore
import com.jemcik.jemrec.recordings.Retention
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.text.words
import com.jemcik.jemrec.ui.theme.LightDark
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.Looks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What Settings and the screens under it change, and the permission answers
 * that change what the lists may read. Each setting is written at once; the
 * recorder is told where it needs to be, and the screen reads again where a
 * setting changes what it shows.
 */
internal class SettingsActions(
    private val app: Application,
    private val state: MutableStateFlow<UiState>,
    private val log: ActionLog,
    private val actions: Actions,
    private val reading: Reading,
    private val answer: AnswerController,
    private val trash: TrashActions,
) {
    /**
     * Show who called as saved, wherever it is saved from. Its grant runs to
     * its end once begun (Setup.grantNotificationAccess), and saves the switch
     * on after it: JemRec closed from Recents and opened again within the
     * grant's seconds read it off, and showed it off until the screen was read
     * again.
     */
    private val stopWatchingNames = VoipCallNotes.watchEnabled(app) { on ->
        state.update { it.copy(voipNames = on) }
    }

    /** The screen is gone: the switch is no longer watched. */
    fun close() {
        stopWatchingNames()
    }

    /**
     * The newest release on GitHub, in the browser (discussion #91): what
     * there is to install, beside the version Settings shows. The browser
     * makes the request; JemRec makes none, and needs no permission for it.
     */
    fun openNewestVersion() {
        val opened = runCatching {
            app.startActivity(
                Intent(Intent.ACTION_VIEW, NEWEST_RELEASE.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        opened.onFailure {
            Log.w("JemRec", "settings: no app to open the newest release - ${it.javaClass.simpleName}")
            log.tell(words(R.string.plan_tell_no_browser))
        }
    }

    /** The notifications notice put away while that one stays off, the
     *  next one down shown at once (only where it may be:
     *  NotificationHealth.dismissable). */
    fun dismissNotificationsOff(off: com.jemcik.jemrec.calls.NotificationHealth.Off) {
        com.jemcik.jemrec.calls.NotificationHealth.dismiss(app, off)
        // The next one down at once, not at the next reading (review round
        // 11): preferences only, on what Android said last.
        state.update { it.copy(notificationsOff = notificationsNotice(it)) }
    }

    /** What home says of JemRec's notifications, on what Android said last
     *  and the preferences as they are now. */
    private fun notificationsNotice(state: UiState) =
        com.jemcik.jemrec.calls.NotificationHealth.notice(app, state.notificationSwitches, state.overlayAllowed == true)

    fun dismissBatteryNotice() {
        com.jemcik.jemrec.system.BatteryHealth.dismiss(app)
        state.update { it.copy(batteryNotice = false) }
    }

    /** The USB default card's Not now: put away for the functions it names. */
    fun dismissUsbDefaultNotice() {
        val functions = state.value.usbDefaultFunctions ?: return
        com.jemcik.jemrec.system.UsbDefault.dismiss(app, functions)
        state.update { it.copy(usbDefaultNotice = false) }
    }

    /** Never offered again once waved away. An optional feature that keeps
     *  asking is not optional. */
    fun dismissCallLogOffer() {
        CallLogLookup.dismissBanner(app)
        state.update { it.copy(offerCallLog = false) }
    }

    /**
     * The user has answered the audio-access request, either way.
     *
     * Granted, the recordings from before the reinstall appear on the next
     * refresh. Refused, the app carries on recording and seeing everything it
     * makes from now on - which is why nothing here treats "no" as a problem.
     */
    fun onAudioAccessResult() {
        state.update { it.copy(canReadAudio = AudioAccess.granted(app)) }
        reading.refresh()
    }

    /**
     * The permission dialog has closed, whichever way and whichever of the two
     * were granted.
     *
     * The verdict is read back from the system rather than taken from the
     * callback: the user can grant one and refuse the other, and the system is
     * the only thing that knows which.
     */
    fun onCallLogResult() {
        // Anything refused counts as an answer. Asking again next time the app
        // opens would be nagging, which is what the offer exists to avoid.
        if (CallLogLookup.anythingLeftToOffer(app)) CallLogLookup.dismissBanner(app)
        state.update {
            it.copy(
                canReadCallLog = CallLogLookup.granted(app),
                canReadContacts = CallLogLookup.photosGranted(app),
                offerCallLog = false,
            )
        }
        reading.refresh()
    }

    /**
     * Switch between recording automatically and being asked each time.
     *
     * Written straight through rather than deferred, because the very next call
     * could arrive seconds from now and it must use the setting the user just
     * chose, not the one this screen last read.
     */
    fun setAutomatic(automatic: Boolean) {
        saveAutomatic(automatic)
        // The daemon decides at off-hook whether to record or to ask first, so
        // it has to be told which the moment this changes.
        actions.run(Action.TELL_RECORDER) { CaptureDaemon.pushMode(app) }
    }

    /**
     * [setAutomatic] but for telling the recorder - as each save... below is
     * its setting's: what the user's own change does, so that an import
     * (SettingsFileActions), which tells the recorder once for all of them,
     * does the same and cannot fall behind it.
     */
    fun saveAutomatic(automatic: Boolean) {
        RecordingMode.set(
            app,
            if (automatic) RecordingMode.AUTOMATIC else RecordingMode.ON_DEMAND,
        )
        // And what home says of notifications with it: Ask first's question
        // off matters in Ask first alone, and a notice put away in Automatic
        // cannot be in Ask first (NotificationHealth.notice). Left to the
        // next reading, a switch to Ask first with its question off said
        // nothing - the calls this notice is for (review, 2026-11-18).
        state.update {
            it.copy(
                automatic = automatic,
                notificationsOff = notificationsNotice(it),
                batteryNotice = com.jemcik.jemrec.system.BatteryHealth.notice(app, it.batteryRestricted),
            )
        }
        // The Battery notification in the words that hold now (BatteryHealth.refresh).
        refreshBatteryNotification()
    }

    /** Whether the phone's own calls are recorded (PhoneCallsSetting), told to
     *  the recorder at once, as [setAutomatic]. */
    fun setPhoneCalls(on: Boolean) {
        savePhoneCalls(on)
        actions.run(Action.TELL_RECORDER) { CaptureDaemon.pushMode(app) }
    }

    /** Which calls are recorded changed: with none left to ask about, what
     *  keeps Ask first's question down costs nothing, and home's notices and
     *  the Battery notification say so (PhoneCallsSetting.asksAboutCalls). */
    private fun saidOfAskFirst() {
        state.update {
            it.copy(
                notificationsOff = notificationsNotice(it),
                batteryNotice = com.jemcik.jemrec.system.BatteryHealth.notice(app, it.batteryRestricted),
            )
        }
        refreshBatteryNotification()
    }

    /** [setPhoneCalls] but for telling the recorder, as [saveAutomatic]. */
    fun savePhoneCalls(on: Boolean) {
        PhoneCallsSetting.set(app, on)
        state.update { it.copy(phoneCalls = on) }
        saidOfAskFirst()
    }

    /**
     * Ask first's button over calls, on or off (CallButton). On, the recorder
     * allows JemRec to display over other apps, as the shell; where it does
     * not - no recorder up, an older one, a phone that refuses the shell -
     * Android's own page opens. Off takes it back the same way; with no
     * recorder to, it stays allowed, which is said, and unused.
     */
    fun setCallButton(on: Boolean) {
        CallButton.setEnabled(app, on)
        CallButton.changes.incrementAndGet()
        val flip = ++flips
        state.update {
            // Being asked for: not known till the recorder has answered, and
            // not said to be off meanwhile - ten seconds at most.
            val known = it.overlayAllowed.takeUnless { allowed -> on && allowed != true }
            it.copy(callButton = on, overlayAllowed = known, overlayAsked = true).let { now -> now.copy(notificationsOff = notificationsNotice(now)) }
        }
        actions.run(Action.CALL_BUTTON) {
            // One at a time, and what is wanted read once it is its turn: two
            // quick flips are two connections to the recorder, whose order is
            // anyone's, and the last word is the preference's.
            try {
                overlayTurns.withLock { matchOverlay(newest = { flip == flips }) }
            } finally {
                if (flip == flips) state.update { it.copy(overlayAsked = false) }
            }
        }
    }

    /** "Display over other apps" as Ask first's button wants it now; said, or
     *  Android's page opened, for the [newest] flip alone. */
    private suspend fun matchOverlay(newest: () -> Boolean) {
        val wanted = CallButton.enabled(app)
        val answer = DaemonClient.setOverlay(app, wanted)
        // What a reading found while the recorder was at it may be either.
        CallButton.changes.incrementAndGet()
        val allowed = withContext(Dispatchers.IO) { CallButton.allowed(app) }
        if (answer != true) Log.i("JemRec", "settings: display over other apps - the recorder said $answer, Android reads $allowed")
        if (!newest()) return
        state.update { it.copy(overlayAllowed = allowed).let { now -> now.copy(notificationsOff = notificationsNotice(now)) } }
        if (wanted && !allowed) {
            // Said over Android's list, which names every app, not just
            // JemRec: a snackbar would wait under it.
            if (CallButton.openSettings(app)) {
                Toast.makeText(app, words(R.string.plan_tell_overlay_choose), Toast.LENGTH_LONG).show()
            } else {
                log.tell(words(R.string.plan_tell_overlay_no_page))
            }
        }
        if (!wanted && allowed) {
            log.tell(words(R.string.plan_tell_overlay_still_allowed))
        }
    }

    /** The switch's flips, on the main thread: the newest is the one whose
     *  outcome is shown. */
    private var flips = 0
    private val overlayTurns = Mutex()

    /** Off the main thread: a question to Android's activity manager. */
    private fun refreshBatteryNotification() {
        Thread({
            runCatching { com.jemcik.jemrec.system.BatteryHealth.refresh(app) }
                .onFailure { android.util.Log.w("JemRec", "battery: notification not said anew", it) }
        }, "jemrec-battery").start()
    }

    /** The Settings switch for the notification that follows each call.
     *  Problems are still reported with it off - see AfterCall. */
    fun setAfterCallNotice(on: Boolean) {
        AfterCall.setEnabled(app, on)
        state.update { it.copy(afterCallNotice = on) }
    }

    /** Both sides of a call in both ears, or each in its own. The playing
     *  recording follows at once: PlaybackService watches the setting. */
    fun setBothEars(on: Boolean) {
        BothEarsSetting.set(app, on)
        state.update { it.copy(bothEars = on) }
    }

    /** The player's speed, for every recording from now on. What plays
     *  follows at once: PlaybackService watches the setting, and the next. */
    fun setPlaySpeed(speed: PlaySpeed) {
        PlaySpeedSetting.set(app, speed)
        state.update { it.copy(playSpeed = speed) }
    }

    /** The player's "Skip silence", likewise. */
    fun setSkipSilence(on: Boolean) {
        SkipSilenceSetting.set(app, on)
        state.update { it.copy(skipSilence = on) }
    }

    /** Settings' "Play recordings". */
    fun setPlayThrough(playThrough: PlayThrough) {
        PlayThroughSetting.set(app, playThrough)
        state.update { it.copy(playThrough = playThrough) }
    }

    /** The app repaints at once: both activities draw from Looks, and
     *  Settings reads the choice from the theme (LocalLookChoice). */
    fun setLook(look: Look) {
        Looks.set(app, Looks.choice(app).copy(look = look))
        // Multitrack's caller colours are given only while it is the look.
        if (look == Look.MULTITRACK) reading.refresh()
    }

    fun setLightDark(lightDark: LightDark) {
        Looks.set(app, Looks.choice(app).copy(lightDark = lightDark))
    }

    /** One of auto-delete's two rules changed: saved, and applied at once. */
    fun setAutoDelete(afterDays: Int? = null, shorterThan: Int? = null) = actions.run(Action.AUTO_DELETE) {
        saveAutoDelete(afterDays, shorterThan)
        applyAutoDelete()
        reading.now()
    }

    fun saveAutoDelete(afterDays: Int? = null, shorterThan: Int? = null) {
        afterDays?.let { Retention.setMaxAgeDays(app, it) }
        shorterThan?.let { Retention.setMinSeconds(app, it) }
    }

    /** What the rules remove as they are now, moved at once. */
    suspend fun applyAutoDelete() {
        val result = withContext(Dispatchers.IO) { Retention.run(app) }
        if (result.deleted > 0) log.say("auto-delete moved ${result.deleted} recording(s) to Recently deleted")
        // Recordings Android wants confirmed are asked about now, while the
        // user is here; the daily pass cannot ask.
        result.needsConsent?.let { trash.askAndroid(it, result.disputed) }
    }

    /** Whose calls to record. Applied to calls from now on; see CallRules. */
    fun setRuleContacts(contacts: CallRules.Contacts) {
        CallRules.setContacts(app, contacts)
        state.update { it.copy(ruleContacts = contacts) }
        // The chosen contacts are read only for the choices that list them.
        reading.refresh()
    }

    /** Both of the rules, saved by an import (SettingsFile.saveRules), on the
     *  screen; the reading of the lists is its own to ask for. */
    fun rulesSaved(contacts: CallRules.Contacts, others: Boolean) {
        state.update { it.copy(ruleContacts = contacts, ruleOtherNumbers = others) }
    }

    fun setRuleOtherNumbers(on: Boolean) {
        CallRules.setOtherNumbers(app, on)
        state.update { it.copy(ruleOtherNumbers = on) }
    }

    /**
     * The contact the picker returned, added to the rules' list - while
     * busy too (Action.RULE_CONTACT_ADDED): coming back from the picker
     * resumes the screen, and the resume's own setup check holds busy.
     */
    fun addRuleContact(contact: Uri) {
        actions.run(Action.RULE_CONTACT_ADDED) {
            val added = withContext(Dispatchers.IO) { CallRules.add(app, contact) }
            if (!added) log.tell(words(R.string.plan_tell_contact_not_added))
            reading.now()
        }
    }

    fun removeRuleContact(key: String) {
        actions.run(Action.RULE_CONTACT_REMOVED) {
            withContext(Dispatchers.IO) { CallRules.remove(app, key) }
            reading.now()
        }
    }

    /**
     * Whether exact call tracking off takes the answering machine with it:
     * on as the screen has it, or as the preferences have it - before the
     * first reading the screen's copy says off (AnswerUi's default). Settings'
     * question (SettingsDialog.TRACKING_OFF) and the switching off below ask
     * this one rule: the question asked only the screen's copy, and before
     * the first reading the machine went off unasked.
     */
    fun trackingOffTakesTheMachine(): Boolean = answer.state.value.enabled || AnsweringMachine.enabled(app)

    /** Exact call tracking on or off; the daemon allows or withdraws it at once. */
    fun setCallTracking(on: Boolean) {
        saveCallTracking(on)
        actions.run(Action.TELL_RECORDER) {
            if (!CaptureDaemon.setTracking(app)) {
                log.say("the recorder will pick up exact call tracking ${SettingsSync.NEXT_CHECK}")
            }
        }
    }

    fun saveCallTracking(on: Boolean) {
        CallTracking.setEnabled(app, on)
        // The Battery notice and notification say what tracking off costs:
        // home's put away for words that now say more comes back (review,
        // 2026-11-18).
        state.update {
            it.copy(callTracking = on, batteryNotice = com.jemcik.jemrec.system.BatteryHealth.notice(app, it.batteryRestricted))
        }
        refreshBatteryNotification()
        // The answering machine answers on tracking's word alone: left on
        // without it, it would say it answers and never would. Settings asks
        // before this (SettingsDialog.TRACKING_OFF).
        if (!on && trackingOffTakesTheMachine()) {
            answer.setEnabled(false)
            log.say("the answering machine is off too: it needs exact call tracking")
        }
        answer.reload()
    }

    /** Record [pkg]'s calls, or stop; the daemon is told at once. */
    fun setVoipApp(pkg: String, on: Boolean) {
        saveVoipApps(VoipApps.enabled(app).let { if (on) it + pkg else it - pkg })
        actions.run(Action.TELL_RECORDER) {
            if (!CaptureDaemon.setVoipApps(app)) {
                log.say("the recorder will pick up the messenger apps ${SettingsSync.NEXT_CHECK}")
            }
        }
    }

    /** The messengers recorded: these, and no other. */
    fun saveVoipApps(packages: Set<String>) {
        VoipApps.KNOWN.forEach { VoipApps.setEnabled(app, it.pkg, it.pkg in packages) }
        state.update { it.copy(voipEnabled = VoipApps.enabled(app)) }
        saidOfAskFirst()
        // The last one off stops the caller-name listener; the first one on
        // starts it again, if names were asked for.
        DebugNotificationCleaner.apply(app)
    }

    /** Caller names for messenger calls, from their call notifications. Needs
     *  notification access, granted as the debugging one's is
     *  (Setup.grantNotificationAccess). */
    fun setVoipNames(on: Boolean) = actions.run(Action.MESSENGER_NAMES) {
        if (on && !DebugNotificationCleaner.accessGranted(app)) {
            val problem = Setup.grantNotificationAccess(app)
            if (problem != null) {
                state.update { it.copy(voipNamesProblem = problem) }
                return@run
            }
        }
        VoipCallNotes.setEnabled(app, on)
        DebugNotificationCleaner.apply(app)
        state.update { it.copy(voipNames = on, voipNamesProblem = null) }
    }

    /** How many bits a second the next call is recorded at; recordings
     *  already made keep theirs. The recorder is told at once. */
    fun setQuality(quality: RecordingQuality) {
        saveQuality(quality)
        actions.run(Action.TELL_RECORDER) {
            if (!CaptureDaemon.setQuality(app)) {
                log.say("the recorder will pick up the quality ${SettingsSync.NEXT_CHECK}")
            }
        }
    }

    fun saveQuality(quality: RecordingQuality) {
        QualitySetting.set(app, quality)
        state.update { it.copy(quality = quality) }
    }

    /** How the next phone call's sound is asked for, stereo or mono;
     *  recordings already made keep theirs. The recorder is told at once. */
    fun setMonoCalls(on: Boolean) {
        MonoCallsSetting.set(app, on)
        state.update { it.copy(monoCalls = on) }
        actions.run(Action.TELL_RECORDER) {
            if (!CaptureDaemon.setCallForm(app)) {
                log.say("the recorder will pick up mono or stereo ${SettingsSync.NEXT_CHECK}")
            }
        }
    }

    /** How new recordings are named. Ones already saved keep their names. */
    fun setFileNames(format: FileNames.Format) {
        FileNames.setFormat(app, format)
        state.update { it.copy(fileNames = format) }
    }

    fun useDefaultFolder() = actions.run(Action.DEFAULT_FOLDER) {
        RecordingStore.clearTree(app)
        log.say("recordings will go to the standard Recordings folder")
        reading.refresh()
    }

    /** While busy too, as addRuleContact: the picker's answer arrives as the
     *  screen resumes, while its check runs (Action.FOLDER_CHOSEN). */
    fun onFolderChosen(uri: Uri) {
        actions.run(Action.FOLDER_CHOSEN) {
            if (withContext(Dispatchers.IO) { RecordingStore.setTree(app, uri) }) {
                log.say("recordings will be saved to the folder you chose")
            } else {
                // Android would not let JemRec keep it: the folder before
                // stays, and the user is told, not left to find out.
                log.tell(words(R.string.plan_tell_folder_not_kept))
            }
            reading.now()
        }
    }

    /**
     * Android's answer to "add the tile": added, already there, or declined.
     * The answer is what Android knows, so it settles what the Settings row
     * says - and "already there" is said back, so a tap is never met with
     * nothing, which is what an added tile's row did before.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun onTileAddAnswer(result: Int) {
        val added = when (result) {
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> true
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> false
            else -> return
        }
        RecorderTile.setAdded(app, added)
        state.update { it.copy(tileAdded = added) }
        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
            log.tell(words(R.string.plan_tell_tile_there))
        }
    }
}

/** GitHub's newest release of JemRec, not a pre-release: its page has the
 *  APK. */
internal const val NEWEST_RELEASE = "https://github.com/jemcik/JemRec/releases/latest"
