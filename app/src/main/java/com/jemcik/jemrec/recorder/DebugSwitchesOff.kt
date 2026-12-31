package com.jemcik.jemrec.recorder

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.recorder.DaemonClient.OffReply
import com.jemcik.jemrec.system.GlobalSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What turning JemRec off does besides stopping the recording - Settings,
 * "When JemRec is off". For the apps, banking ones mostly, that refuse to open
 * while Developer options or debugging is on (issue #37).
 *
 * Three choices, because what each switch costs is different, measured on the
 * Honor (MagicOS 11, Android 17), 2026-10-26:
 *
 * - Developer options' own switch (development_settings_enabled) is only the
 *   menu: written off, adbd and the recorder went on as before, and the menu
 *   was gone from Settings.
 * - Wireless debugging is needed only to START the recorder. Written off with
 *   USB debugging on, no cable, the recorder kept its process through Wi-Fi
 *   off and on, six minutes locked and a real call, recorded both sides - and
 *   nothing switched it back on.
 * - USB debugging is what keeps adbd up. Off, adbd stops and the recorder with
 *   it (on the Honor even with Wireless debugging on), and starting it again
 *   needs Wireless debugging, so Wi-Fi.
 *
 * So the first two can go off with the recorder kept, and On is instant; the
 * third takes the recorder with it, and On needs Wi-Fi - or adbd on Start
 * without Wi-Fi's port, measured on the Honor 2026-10-27 (StartWithoutWifi).
 */
enum class OffMode {
    /** Recording stops; the recorder stays up and debugging stays on. */
    KEEP_DEBUGGING,

    /** Developer options go off, and Wireless debugging if it is on: the
     *  user's, recorded so On puts it back, or JemRec's still on after an
     *  off that was missed, not recorded - JemRec's is off between starts
     *  since 1.5 (toRecord). USB debugging keeps the recorder up. */
    HIDE_DEVELOPER_OPTIONS,

    /** All three go off, and the recorder with them. */
    ALL_DEBUGGING_OFF,
}

/** The switches a choice can turn off, by the Settings.Global name each is. */
enum class DebugSwitch(val setting: String) {
    DEVELOPER_OPTIONS(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED),
    WIRELESS_DEBUGGING(GlobalSettings.ADB_WIFI_ENABLED),
    USB_DEBUGGING(GlobalSettings.ADB_ENABLED),
}

/**
 * What a look does with an off the recorder has still to finish
 * (DebugSwitchesOff.finishOffLeftUndone), by what USB debugging reads and
 * what the recorder says. The recorder is looked for only where USB
 * debugging does not read off, and asked again only where it answers.
 */
internal enum class OffLeftUndone {
    /** Kept: the recorder has it, waiting out a call or told again. */
    KEEP,

    /** Dropped: the off landed, or nothing the app can read could finish it. */
    DROP,

    /** The app writes the off, and the note goes. */
    FINISH,

    /** The recorder goes now, where USB debugging cannot be read: the app
     *  waits for it to be gone, then writes the off too (afterOffNow). */
    WAIT_THEN_FINISH,
}

/**
 * [OffLeftUndone] from USB debugging's reading [usb], [recorderUp] (asked
 * only where it reads ON or UNKNOWN) and [askAgain] (only where a recorder
 * answers; its reply).
 *
 * UNKNOWN with no recorder drops the note. On a phone that tells the truth
 * and is read UNKNOWN (the Honor; the 37.2 emulator's first image), that 0
 * is the off landed - and kept, the note took the user's own USB debugging,
 * switched on later, for the off left undone, and switched it off again
 * (reproduced on that image, 2026-12-16). On one that hides it, nothing could ever
 * act on the note while it hides: every read is 0. What that costs is an
 * off left undone by a recorder that died waiting out a call, on a phone
 * that hides: it stays undone. CallVault, for the same blindness: "after a
 * reboot nothing proves who set it, and 'not ours' is the safe side"
 * (UsbTurnOff).
 */
internal inline fun offLeftUndone(
    usb: GlobalSettings.Reading,
    recorderUp: () -> Boolean,
    askAgain: () -> OffReply.Kind?,
): OffLeftUndone = when {
    usb == GlobalSettings.Reading.OFF -> OffLeftUndone.DROP
    recorderUp() -> {
        val reply = askAgain()
        if (usb == GlobalSettings.Reading.UNKNOWN && reply == OffReply.Kind.NOW) OffLeftUndone.WAIT_THEN_FINISH
        else OffLeftUndone.KEEP
    }
    usb == GlobalSettings.Reading.ON -> OffLeftUndone.FINISH
    else -> OffLeftUndone.DROP
}

/** What turning JemRec off with this choice switches off. */
internal fun OffMode.switchesOff(): Set<DebugSwitch> = when (this) {
    OffMode.KEEP_DEBUGGING -> emptySet()
    OffMode.HIDE_DEVELOPER_OPTIONS -> setOf(DebugSwitch.DEVELOPER_OPTIONS, DebugSwitch.WIRELESS_DEBUGGING)
    OffMode.ALL_DEBUGGING_OFF -> DebugSwitch.entries.toSet()
}

/** Whether turning off asks first: only where On will need Wi-Fi and there
 *  is none, the one case where off costs more than it says - unless adbd is
 *  on Start without Wi-Fi's port, which On comes back over anywhere.
 *  [portSet] is asked last, and only then: it starts a process (getprop). */
internal inline fun OffMode.asksFirst(onWifi: Boolean, portSet: () -> Boolean): Boolean =
    this == OffMode.ALL_DEBUGGING_OFF && !onWifi && !portSet()

/** Whether the recorder goes with the switches. */
internal fun Set<DebugSwitch>.takesTheRecorder(): Boolean = DebugSwitch.USB_DEBUGGING in this

/**
 * Of the switches an Off finds on, what it records for On to put back: all
 * but a Wireless debugging JemRec switched on ([jemRecsWireless],
 * NetworkRevive.noteJemRecs). On would switch that one on for nothing: the
 * next start switches it on, and off again once the recorder is up
 * (Revive.askWirelessOff).
 */
internal fun Set<DebugSwitch>.toRecord(jemRecsWireless: Boolean): Set<DebugSwitch> =
    if (jemRecsWireless) this - DebugSwitch.WIRELESS_DEBUGGING else this

/**
 * The order to put switches back on in: USB debugging before Wireless
 * debugging, which on the Honor only sticks while USB debugging is on (see
 * Revive.armShield), and Developer options last.
 */
internal fun Set<DebugSwitch>.inOrderBackOn(): List<DebugSwitch> =
    listOf(DebugSwitch.USB_DEBUGGING, DebugSwitch.WIRELESS_DEBUGGING, DebugSwitch.DEVELOPER_OPTIONS).filter { it in this }

/**
 * The choice, and what the last Off really switched off.
 *
 * On puts back exactly what was switched off, read from the record and not
 * from the choice: the choice may change while JemRec is off, and applies
 * from the next Off.
 */
object DebugSwitchesOff {

    private const val TAG = "JemRec"
    private const val KEY_MODE = "off_mode"
    private const val KEY_SWITCHED_OFF = "debug_switched_off"

    /** The recorder said "OFF AFTER CALL" or "OFF NOW": an off it has still
     *  to finish, or that the app finishes where its writes did not land. */
    private const val KEY_OFF_PENDING = "debug_off_pending"

    /** Developer options this app cannot read are not On's to put back, by
     *  the last Off: off already, or off when last known
     *  (wereDeveloperOptionsOn). Outlives the On, which clears the record: an
     *  On that could not start the recorder - no Wi-Fi - leaves nobody to ask
     *  at the next Off. A new pairing drops it ([notePaired]). */
    private const val KEY_DEVELOPER_LEFT_OFF = "developer_options_left_off"

    /** How long On waits for a recorder already writing the switches off to
     *  be gone, and Off - or a look that asked it again - for one whose
     *  writes may have been refused or cannot be read (afterOffNow): two
     *  `settings put`s, each read back since 0.25.2, the 3 s it allows adbd
     *  after them, and the confirmed probe's own 2.4 s to say no
     *  (DaemonLauncher). Over by then, Off leaves the rest to the next
     *  stand-down (RecorderLifecycle.admit) - minutes, for a bank waiting
     *  to open. */
    private const val RECORDER_GOING_MS = 10_000L

    fun mode(context: Context): OffMode =
        Prefs.of(context).getString(KEY_MODE, null)
            ?.let { name -> OffMode.entries.firstOrNull { it.name == name } }
            ?: OffMode.KEEP_DEBUGGING

    fun setMode(context: Context, mode: OffMode) {
        Prefs.of(context).edit { putString(KEY_MODE, mode.name) }
    }

    /**
     * Installs from before 1.5 (NetworkRevive.takeOverOnce): a Wireless
     * debugging in the record was 1.4's, kept on between starts, and is
     * JemRec's to switch on for each start now, not On's to put back. Under
     * the recorder's lock, as the revive that calls it holds it.
     */
    internal fun takeOverWireless(context: Context) {
        val off = switchedOff(context)
        if (DebugSwitch.WIRELESS_DEBUGGING in off) record(context, off - DebugSwitch.WIRELESS_DEBUGGING)
    }

    /** What the last Off switched off and On has not yet put back. */
    fun switchedOff(context: Context): Set<DebugSwitch> =
        Prefs.of(context).getStringSet(KEY_SWITCHED_OFF, emptySet()).orEmpty()
            .mapNotNull { name -> DebugSwitch.entries.firstOrNull { it.name == name } }
            .toSet()

    private fun record(context: Context, switches: Set<DebugSwitch>) {
        Prefs.of(context).edit { putStringSet(KEY_SWITCHED_OFF, switches.map { it.name }.toSet()) }
    }

    /**
     * Calls [onChange] with [recorderGone] whenever the record changes, from
     * anywhere. For the home screen, as RecorderSwitch.observe is: the tile
     * turns JemRec off over the screen without pausing it, and the header
     * said a plain "Off" while debugging had gone too (the Honor,
     * 2026-10-26). Returns the way to stop (Prefs.watch).
     */
    fun observe(context: Context, onChange: (Boolean) -> Unit): () -> Unit =
        Prefs.watch(context, KEY_SWITCHED_OFF) { onChange(recorderGone(context)) }

    /**
     * JemRec is off with the recorder gone by choice: nothing may start it
     * again until On. Every revive asks this first (CaptureDaemon.revive) -
     * the keep-alive, the Wi-Fi and cable watches (a cable's, and a USB
     * state's run of it), boot, opening the app, and UsbDebuggingWatch, which
     * would otherwise have USB debugging back on within seconds.
     */
    fun recorderGone(context: Context): Boolean = switchedOff(context).takesTheRecorder()

    /**
     * Gone and meant to stay gone: [recorderGone] with JemRec still off. With
     * JemRec on, a record left behind is an On cut short - the switch saved,
     * the process gone before [switchBackOn] - and standing down then would
     * leave a JemRec that says it is on unable ever to record; the revive
     * finishes the On instead (CaptureDaemon.revive), as it does for any
     * record left under a JemRec that is on.
     */
    fun standingDown(context: Context): Boolean = standingDown(recorderGone(context), RecorderSwitch.isOn(context))

    /**
     * Whether turning off asks first, here and now (OffMode.asksFirst): the
     * record control and the tile ask the same question in the same case.
     * [portReady]: whether Start without Wi-Fi's port would bring JemRec
     * back - asked only where it matters, and a process (getprop) unless
     * given: the record control gives the reading its screen shows, the
     * tile asks off the main thread.
     */
    fun asksBeforeOff(context: Context, portReady: () -> Boolean = { StartWithoutWifi.readyForUser(context) }): Boolean =
        mode(context).asksFirst(NetworkRevive.onWifi(context), portReady)

    /**
     * Switch off what the choice says. Under the recorder's lock
     * (RecorderLifecycle.switchOff), so a revive under way finishes first,
     * and one queued behind finds the record and stands down.
     *
     * With the recorder going too, the recorder switches Wireless and USB
     * debugging off itself (CaptureDaemon.debuggingOff): it is never frozen,
     * and it waits out a call in progress and gives the microphone back first.
     * Only if no recorder answers does the app write them. Usually that is no
     * recorder at all; it can also be one left by the build before this
     * command, in the minutes between an update and the revive that replaces
     * it, which then goes at once, mid-call or not.
     */
    suspend fun switchOff(context: Context) {
        // Only what is on now goes in the record, so On puts back no more
        // than was taken: Wireless debugging is already off away from Wi-Fi,
        // and switching it on for nothing has Android ask about the network.
        // Developer options the phone may hide from apps (UNKNOWN,
        // GlobalSettings.mayHide) count as on until the recorder has said
        // (wereDeveloperOptionsOn). USB debugging always goes in: it
        // is what says the recorder is gone.
        // A Wireless debugging JemRec switched on goes off and is not
        // recorded (toRecord): JemRec switches it on, and off, itself.
        // One the phone hides (Android 17 QPR2) is not taken for on: off
        // between starts as it mostly is, On would switch it on for good, not
        // JemRec's. The recorder is asked for it below (hiddenWirelessOff).
        val choice = mode(context).switchesOff()
        val wireless = GlobalSettings.read(context, GlobalSettings.ADB_WIFI_ENABLED)
        val developer = GlobalSettings.read(context, GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED)
        val before = switchedOff(context)
        val hidden = DebugSwitch.WIRELESS_DEBUGGING in choice && wireless == GlobalSettings.Reading.UNKNOWN
        val switching = choice.filter {
            when (it) {
                DebugSwitch.USB_DEBUGGING -> true
                DebugSwitch.WIRELESS_DEBUGGING -> wireless == GlobalSettings.Reading.ON
                DebugSwitch.DEVELOPER_OPTIONS -> developer != GlobalSettings.Reading.OFF
            }
        }.toSet()
        if (switching.isEmpty() && !hidden) return
        val off = switching.toRecord(jemRecsWireless = NetworkRevive.jemRecs(context))
        record(context, before + off)
        // Pending until the recorder's answer says how this off goes: gone
        // before it - the process killed while the recorder was asked - the
        // off is left to the next look (finishOffLeftUndone), which found
        // nothing pending and left debugging on for good.
        if (off.takesTheRecorder()) notePending(context, true)
        if (DebugSwitch.DEVELOPER_OPTIONS in off) {
            // Not asked where an earlier Off's record has them: they are off
            // by JemRec then, and its record of them stands.
            val ask = developer == GlobalSettings.Reading.UNKNOWN && DebugSwitch.DEVELOPER_OPTIONS !in before
            val were = if (ask) wereDeveloperOptionsOn(context, before) else DeveloperOptionsWere.ON
            if (were != DeveloperOptionsWere.ON) record(context, switchedOff(context) - DebugSwitch.DEVELOPER_OPTIONS)
            if (were != DeveloperOptionsWere.OFF) RecorderLifecycle.write(context, GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, false)
            Prefs.of(context).edit { putBoolean(KEY_DEVELOPER_LEFT_OFF, were != DeveloperOptionsWere.ON) }
        }
        // Once the rest is recorded, and pending where the recorder goes: it
        // can take seconds to answer, and a process gone meanwhile leaves that
        // off to be finished. Not this switch's own: only the answer says it
        // was on, so it may go off with nothing recorded, and stay off.
        if (hidden) hiddenWirelessOff(context)
        if (off.takesTheRecorder()) {
            // An On that came while the recorder was asked, which can take
            // seconds: the recorder stays up, and the On waiting behind this
            // off puts back what is recorded (switchBackOn). One that comes
            // while it is asked to go: writeDebuggingOff.
            if (RecorderSwitch.isOn(context)) return
            val reply = CaptureDaemon.debuggingOff(context, go = true)
            Log.i(TAG, "debugging off: the recorder says ${reply ?: "nothing"}")
            ReviveLog.note(context, "debugging off: the recorder says ${reply ?: "nothing"}")
            notePending(context, reply?.kind == OffReply.Kind.AFTER_CALL || reply?.kind == OffReply.Kind.NOW)
            if (reply?.kind == OffReply.Kind.NOW) afterOffNow(context)
            if (reply == null) writeDebuggingOff(context)
        } else if (DebugSwitch.WIRELESS_DEBUGGING in switching) {
            RecorderLifecycle.write(context, GlobalSettings.ADB_WIFI_ENABLED, false)
        }
    }

    /** What an Off finds of Developer options (wereDeveloperOptionsOn). */
    private enum class DeveloperOptionsWere {
        /** On, or not known and taken for on: switched off, and put back by On. */
        ON,

        /** Off already, by the recorder's word: not touched. */
        OFF,

        /** Not known now, and off when last known: switched off, which
         *  changes nothing where they still are, and not put back. */
        LEFT_OFF,
    }

    /**
     * Whether Developer options this app cannot read were on, by the
     * recorder's word. Until 1.29.4 they were taken for on, and On
     * switched on what the user had left off - on every Android 17 phone,
     * one that hides nothing too, as a 0 there may be a hidden 1 (discussion
     * #74, a Galaxy M34). Asked after they are recorded as on and any off of
     * all debugging is noted pending: the process killed meanwhile leaves
     * Developer options as they were until the next Off, and On writes them on
     * again; debugging's off is finished by the next look.
     *
     * With no answer - no recorder, an older one, one that could not read
     * them - they count as on: Developer options back for nothing cost less
     * than gone for good. Unless they were off when last known: [before], an
     * earlier Off's record without them, found them off, and may have sent the
     * recorder away that would say so again; or the recorder said so at the
     * last Off, and the On since could not start it ([KEY_DEVELOPER_LEFT_OFF];
     * 1.29.4 switched them on at the On after that). Those are switched off
     * all the same: the user may have switched them on since, and an Off that
     * leaves them showing keeps the bank from opening. On does not bring them
     * back then - known off once, and not known to be on since.
     */
    private suspend fun wereDeveloperOptionsOn(context: Context, before: Set<DebugSwitch>): DeveloperOptionsWere {
        val leftOff = before.isNotEmpty() || Prefs.of(context).getBoolean(KEY_DEVELOPER_LEFT_OFF, false)
        val were = when (DaemonClient.developerOptionsOn(context)) {
            true -> DeveloperOptionsWere.ON
            false -> DeveloperOptionsWere.OFF
            null -> if (leftOff) DeveloperOptionsWere.LEFT_OFF else null
        }
        val said = when (were) {
            DeveloperOptionsWere.ON -> "on"
            DeveloperOptionsWere.OFF -> "off already, and not JemRec's to put back"
            DeveloperOptionsWere.LEFT_OFF -> "nothing; off when last known, so off and not put back"
            null -> "nothing; taken for on"
        }
        ReviveLog.note(context, "debugging off: Developer options cannot be read; the recorder says $said")
        return were ?: DeveloperOptionsWere.ON
    }

    /**
     * Wireless debugging off where the phone hides its switch from apps
     * (Android 17 QPR2), and recorded for On where it was on. The
     * recorder reads it as the shell, true there, and switches it off while
     * USB debugging is on (DaemonClient.wirelessOff). Where it does not - no
     * recorder, USB debugging off, its write refused or not read back - the
     * app writes the off, which changes nothing if it was off; was it on is
     * then known only of a refusal, which the recorder answers of a switch
     * still on. What is not known is not recorded: the user's then stays off
     * after On, rather than one that was off coming on for good. Recorded
     * after the off, not before it as elsewhere: only the answer says it.
     *
     * In a call too, as the app's own write for Hide Developer options is;
     * for all debugging off, elsewhere the recorder's after the call, it is
     * earlier than that. USB debugging stays on until then, and the recorder
     * with it.
     */
    private suspend fun hiddenWirelessOff(context: Context) {
        val reply = DaemonClient.wirelessOff(context)
        ReviveLog.note(context, "debugging off: Wireless debugging cannot be read; the recorder says ${reply ?: "nothing"}")
        if (reply == DaemonClient.WirelessOff.SWITCHED_OFF || reply == DaemonClient.WirelessOff.REFUSED) {
            val wasOn = setOf(DebugSwitch.WIRELESS_DEBUGGING).toRecord(jemRecsWireless = NetworkRevive.jemRecs(context))
            record(context, switchedOff(context) + wasOn)
        }
        if (reply != DaemonClient.WirelessOff.SWITCHED_OFF && reply != DaemonClient.WirelessOff.ALREADY_OFF) {
            RecorderLifecycle.write(context, GlobalSettings.ADB_WIFI_ENABLED, false)
        }
    }

    /**
     * Put back what the last Off switched off, before the recorder is looked
     * at. A recorder still waiting on a call to switch debugging off is told
     * not to.
     */
    suspend fun switchBackOn(context: Context) {
        val off = switchedOff(context)
        if (off.isEmpty()) return
        val reply = if (off.takesTheRecorder()) CaptureDaemon.debuggingOff(context, go = false) else null
        if (reply?.kind == OffReply.Kind.TOO_LATE) {
            // Too late to call off: the recorder is writing the switches off,
            // and its writes would land on ours - an off and a quick on, say,
            // since the off is done at "OFF NOW", before them. Gone means they
            // have landed: its second write is what stops adbd and it, and if
            // adbd lives on it exits 3 s later. Asked the confirmed way: one
            // missed ping is not a recorder gone, and ending the wait on one
            // would let its write land on ours after all.
            withTimeoutOrNull(RECORDER_GOING_MS) {
                while (CaptureDaemon.isRunningConfirmed(context)) delay(250)
            }
        }
        // The switches first, the record after: killed in between, the record
        // is still there to finish from (standingDown); cleared first, what
        // was switched off would be lost - Developer options hidden for good.
        off.inOrderBackOn().forEach { RecorderLifecycle.write(context, it.setting, true) }
        record(context, emptySet())
        Prefs.of(context).edit { remove(KEY_OFF_PENDING) }
        ReviveLog.note(
            context,
            "debugging back on: ${off.inOrderBackOn().joinToString { it.name }}" +
                (reply?.let { " (the recorder said $it)" } ?: ""),
        )
    }

    /**
     * What the recorder writes, by the app, where it did not: Wireless
     * debugging, then USB debugging, which stops adbd. True where written.
     *
     * Not with JemRec on again: each caller has waited for the recorder first,
     * 2 s for a reply and up to [RECORDER_GOING_MS] for it to go, and an On
     * tapped meanwhile waits behind this off. Written then, USB debugging
     * would go off and on again at once, and take a recorder that had only
     * been slow to answer; the On would need Wi-Fi to start it (1.30, read
     * from the code). That On, or the revive after it, puts back what is
     * recorded.
     */
    private fun writeDebuggingOff(context: Context): Boolean {
        if (RecorderSwitch.isOn(context)) {
            ReviveLog.note(context, "debugging off: JemRec is on again, so the app does not write it")
            return false
        }
        RecorderLifecycle.write(context, GlobalSettings.ADB_WIFI_ENABLED, false)
        RecorderLifecycle.write(context, GlobalSettings.ADB_ENABLED, false)
        return true
    }

    /** Whether the recorder has an off still to finish (finishOffLeftUndone). */
    internal fun notePending(context: Context, pending: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY_OFF_PENDING, pending) }
    }

    /**
     * An off with all debugging the recorder never finished: it was waiting
     * out a call ("OFF AFTER CALL") and died first - a computer's cable, say -
     * or its writes were refused (switchOff), so debugging is still on under
     * a record and a header that say it is off; or Off itself was cut short
     * before the recorder answered (switchOff). Only that off: USB debugging
     * the user switched on themselves while JemRec is off is theirs, and the
     * note is dropped the first time USB debugging is seen off - the
     * recorder finished - or cannot be read with no recorder to ask
     * (offLeftUndone, where the phone may hide it: GlobalSettings.mayHide). A
     * recorder that answers, asked the confirmed way (one missed ping is not
     * a dead recorder), may be waiting on a call, or may never have been
     * told: it is asked again, and goes as it answers - now, or after its
     * call. A second go changes nothing for one already waiting (the
     * daemon's DebuggingOff.goOffWhenFree).
     */
    suspend fun finishOffLeftUndone(context: Context) {
        if (!Prefs.of(context).getBoolean(KEY_OFF_PENDING, false)) return
        finishOffLeftUndone(context, GlobalSettings.read(context, GlobalSettings.ADB_ENABLED))
    }

    /** [finishOffLeftUndone] with the note set, by USB debugging's reading
     *  [usb]. Called again only by afterOffNow, and with a [usb] that is not
     *  UNKNOWN, so never round again: only UNKNOWN waits. */
    private suspend fun finishOffLeftUndone(context: Context, usb: GlobalSettings.Reading) {
        val step = offLeftUndone(usb, recorderUp = { CaptureDaemon.isRunningConfirmed(context) }) {
            // Not with JemRec on again, as switchOff: an On tapped during
            // the ping, which takes seconds, would lose the recorder.
            if (RecorderSwitch.isOn(context)) return
            val reply = CaptureDaemon.debuggingOff(context, go = true)
            ReviveLog.note(context, "debugging off: asked the recorder again, it says ${reply ?: "nothing"}")
            reply?.kind
        }
        when (step) {
            OffLeftUndone.KEEP -> Unit
            OffLeftUndone.DROP -> {
                Prefs.of(context).edit { remove(KEY_OFF_PENDING) }
                if (usb == GlobalSettings.Reading.UNKNOWN) {
                    ReviveLog.note(context, "debugging off: USB debugging cannot be read and no recorder answers; the off is taken as done")
                }
            }
            OffLeftUndone.FINISH -> {
                val written = writeDebuggingOff(context)
                Prefs.of(context).edit { remove(KEY_OFF_PENDING) }
                if (written) ReviveLog.note(context, "debugging off: finished what the recorder left undone")
            }
            OffLeftUndone.WAIT_THEN_FINISH -> afterOffNow(context)
        }
    }

    /**
     * After the recorder's "OFF NOW", to Off (switchOff) or to a look that
     * asked it again (finishOffLeftUndone): wait, up to [RECORDER_GOING_MS],
     * for USB debugging to read off or the recorder to be gone. Landed, USB
     * debugging reads off at once where it can be read, and nothing is left
     * to wait for. Refused - an OPPO, OnePlus or realme phone with its
     * Developer options switch off refuses the shell those writes
     * (ShellGrant) - the recorder goes 3 s after them, and the app, holding
     * the permission, then finishes the off. Not measured: no such phone
     * here.
     *
     * Where USB debugging cannot be read (GlobalSettings.mayHide), whether
     * the writes landed cannot be told. This off is a moment old and the
     * recorder's own: once the recorder is gone the app writes them too,
     * which changes nothing where they landed. Not seen to go within the
     * wait, the note stays for the next look.
     */
    private suspend fun afterOffNow(context: Context) {
        val gone = withTimeoutOrNull(RECORDER_GOING_MS) {
            while (GlobalSettings.read(context, GlobalSettings.ADB_ENABLED) != GlobalSettings.Reading.OFF &&
                CaptureDaemon.isRunningConfirmed(context)
            ) delay(250)
            true
        } == true
        val usb = GlobalSettings.read(context, GlobalSettings.ADB_ENABLED)
        if (usb != GlobalSettings.Reading.UNKNOWN) {
            finishOffLeftUndone(context, usb)
        } else if (gone) {
            val written = writeDebuggingOff(context)
            notePending(context, false)
            if (written) ReviveLog.note(context, "debugging off: the recorder is gone, and USB debugging cannot be read; the app wrote the off too")
        } else {
            ReviveLog.note(context, "debugging off: the recorder was not seen to go within the wait, and USB debugging cannot be read; the note stays")
        }
    }

    /** Paired just now (Setup.markPaired): Android gives a pairing code only
     *  in Developer options, so they are on, and an older word that they were
     *  off no longer counts - an Off with nobody to ask left them off for
     *  good (1.30's review). Not at setup's end: *Pair again* gets there with
     *  no pairing where the old one still works, Developer options off. */
    fun notePaired(context: Context) = Prefs.of(context).edit { remove(KEY_DEVELOPER_LEFT_OFF) }

    /**
     * Start fresh: the choice back to its default, and Developer options
     * back if JemRec hid it - setup's second step sends the user there, and a
     * menu that is not there is a dead end. Debugging itself setup asks for.
     */
    fun forget(context: Context) {
        if (DebugSwitch.DEVELOPER_OPTIONS in switchedOff(context)) {
            RecorderLifecycle.write(context, GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, true)
        }
        Prefs.of(context).edit {
            remove(KEY_MODE)
            remove(KEY_SWITCHED_OFF)
            remove(KEY_OFF_PENDING)
            remove(KEY_DEVELOPER_LEFT_OFF)
        }
    }

    /**
     * A revive while JemRec is off with Developer options hidden - after a
     * reboot, or a cable from a computer - that finds Wireless debugging on
     * and not JemRec's: the user's, switched on since the Off. Once the
     * recorder is up, it goes off, and into the record if it was not there,
     * so On puts it back. One JemRec switched on to start the recorder is
     * not this one's: the recorder has switched it off already
     * (Revive.askWirelessOff), or is asked again at the next look - and it
     * is not recorded, or On would switch it on for nothing (toRecord). Only
     * that off is recorded without USB debugging; an empty record (both
     * already off then) cannot be told from no off at all, and is left
     * alone. With JemRec on, a record is an On cut short, which the revive
     * has just put back (CaptureDaemon.revive).
     */
    suspend fun afterRecorderStarted(context: Context) {
        if (RecorderSwitch.isOn(context)) return
        val off = switchedOff(context)
        if (off.isEmpty() || off.takesTheRecorder()) return
        if (NetworkRevive.jemRecs(context)) return
        when (GlobalSettings.read(context, GlobalSettings.ADB_WIFI_ENABLED)) {
            GlobalSettings.Reading.OFF -> Unit
            GlobalSettings.Reading.ON -> {
                record(context, off + DebugSwitch.WIRELESS_DEBUGGING)
                RecorderLifecycle.write(context, GlobalSettings.ADB_WIFI_ENABLED, false)
            }
            GlobalSettings.Reading.UNKNOWN -> hiddenWirelessOff(context)
        }
    }
}
