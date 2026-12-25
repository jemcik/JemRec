package com.jemcik.jemrec.calls

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telecom.TelecomManager
import android.util.Log
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.R
import com.jemcik.jemrec.recordings.DaemonFile
import com.jemcik.jemrec.recordings.RecordingSaver
import com.jemcik.jemrec.text.words
import kotlinx.coroutines.delay

/**
 * "Missed call", JemRec's own, for a call the answering machine took where
 * the caller hung up during the greeting (#138, #174; 1.16).
 *
 * The recorder marks the call missed in the phone's call log (MissedMark),
 * but the dialer's own missed-call notification cannot be had: Telecom asks
 * the dialer for it as the call ends, for a call it logged missed, with a
 * broadcast only the system may send (AOSP MissedCallNotifierImpl,
 * BroadcastController, read 2026-12-06). So it is posted here, as a dialer
 * posts one: Notification.CATEGORY_MISSED_CALL, a sound, the light where the
 * phone has one, Call back, a tap to the Calls tab, and only "Missed call" on
 * the lock screen. One per call, kept until dismissed, as a message is. A
 * call that left a message has the message's notification, and not this;
 * one the user hung up from "Taking a message" they saw, and has none: the
 * recorder names its file so ("_byuser", Checks.messageRecfile), as it is
 * the one that knows whether its Hang up acted (1.16's review round 2: a
 * flag here, set by the app's request, was lost with the process, and set
 * for a Hang up that came after the call was over).
 */
internal object MissedCallNotice {

    private const val TAG = "JemRec"

    /** One per call, past the messages' ids (AfterCall: 3400 and 16 bits). */
    private const val ID_BASE = 70_000
    /** Codes no other notification of JemRec's uses (3601 was "Recording
     *  saved elsewhere"'s Choose again: the same PendingIntent, as Android
     *  tells them apart by code and intent, extras aside - 1.16's review). */
    private const val REQUEST_CALLS = 3701
    private const val REQUEST_CALL_BACK = 3702

    /** The Calls tab link's name: this notice's own, whose tap leaves "A call
     *  was not recorded" up, unread (MainViewModel). */
    const val LINK = "missed-call"

    val TEXT: String get() = words(R.string.calls_hung_up_text)

    /** Who called, as the phone knows them - the contact's name, else the
     *  log's, else the number; none for a withheld number or a call the log
     *  does not have - and when the log dates the call. */
    internal data class Who(val label: String?, val number: String?, val at: Long)

    internal fun title(who: Who) = who.label?.let { words(R.string.calls_hung_up_title_from, it) } ?: words(R.string.calls_hung_up_title)

    internal fun idFor(recfile: String) = ID_BASE + (recfile.hashCode() and 0xffff)

    /** Posts it for [recfile], the recorder's file of the call, its caller
     *  looked for in the call log [tries] times. */
    suspend fun post(context: Context, recfile: String, tries: Int) {
        if (DaemonFile.parse(recfile).byUser) {
            Log.i(TAG, "missed: none for $recfile, as the user hung up")
            return
        }
        val start = RecordingSaver.startMillis(recfile) ?: System.currentTimeMillis()
        val who = whoCalled(context, recfile, start, tries)
        runCatching { show(context, recfile, who) }
            .onFailure { Log.w(TAG, "missed: could not post for $recfile", it) }
    }

    /**
     * Found as a recording finds its call (CallLogLookup.callFor): leaving out
     * the entries other calls' recordings claim - saved, or still waiting on
     * the recorder (RecordingSaver.othersWaiting) - so the call before this
     * one, the closest entry before Telecom writes this call's, is never
     * taken for it (1.16's reviews). This call's own greeting hang-up, noted
     * in the ledger by now, starts where it does, and claims nothing from it.
     */
    private suspend fun whoCalled(context: Context, recfile: String, start: Long, tries: Int): Who {
        if (!CallLogLookup.granted(context)) return Who(null, null, start)
        // The recorder's list before the ledger: a file saved between the
        // two reads would otherwise be in neither (RecordingSaver.otherStarts).
        val waiting = RecordingSaver.othersWaiting(context, recfile)
        val others = CallLedger.read(context).accounted + waiting
        repeat(tries) { attempt ->
            CallLogLookup.callFor(context, start, true, others)?.let { entry ->
                val contact = CallLogLookup.contactFor(context, entry.number, mutableMapOf())
                return Who(contact.name ?: entry.name ?: entry.number, entry.number, entry.at)
            }
            if (attempt < tries - 1) delay(1_000)
        }
        Log.w(TAG, "missed: the call log has no entry for the call at $start")
        return Who(null, null, start)
    }

    /** Whether a notice posted can show: JemRec's notifications on, and its
     *  Missed calls channel not turned off. */
    private fun shown(manager: NotificationManager): Boolean =
        manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(AfterCall.MISSED_CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE

    /**
     * Call back: the phone app, the number in it. No permission to call is
     * needed, and nothing is dialled until the user says so. None without a
     * number, or with no default phone app.
     *
     * The intent names the default phone app, as Telecom gives it (no
     * permission needed). Android's "Pending intents" risk page asks for an
     * intent's action, component and package set, and FLAG_IMMUTABLE, which
     * keeps another app from filling in what is left unset. This one sets
     * the action and the package, and no component: it names the app, and
     * leaves the activity to it. CodeQL's
     * java/android/implicit-pendingintents (PR #188) counts an intent with
     * its package set as explicit. Each number is its own intent (its data),
     * so two notices call back their own caller.
     */
    private fun callBack(context: Context, number: String?): PendingIntent? {
        if (number == null) return null
        val dialer = context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage ?: return null
        val dial = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).setPackage(dialer)
        return PendingIntent.getActivity(
            context, REQUEST_CALL_BACK, dial, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    internal fun show(context: Context, recfile: String, who: Who) {
        AfterCall.ensureChannels(context)
        val calls = PendingIntent.getActivity(
            context, REQUEST_CALLS, DeepLink.intent(context, DeepLink.Kind.CALLS, LINK).setIdentifier(LINK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = Notification.Builder(context, AfterCall.MISSED_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notify_missed_call)
            .setCategory(Notification.CATEGORY_MISSED_CALL)
            .setContentTitle(title(who))
            .setContentText(TEXT)
            .setWhen(who.at)
            .setShowWhen(true)
            .setContentIntent(calls)
            .setAutoCancel(true)
            // A caller's name is not for the lock screen.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(
                Notification.Builder(context, AfterCall.MISSED_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notify_missed_call)
                    .setCategory(Notification.CATEGORY_MISSED_CALL)
                    .setContentTitle(words(R.string.calls_hung_up_title))
                    .build(),
            )
        val back = callBack(context, who.number)
        back?.let { builder.addAction(Notification.Action.Builder(AfterCall.actionIcon(R.drawable.ic_notify_call), words(R.string.calls_action_call_back), it).build()) }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.notify(idFor(recfile), builder.build())
        // Whole, as the emulator checks wait for it (LogLinesTest).
        Log.i(
            TAG,
            "missed: posted for $recfile (${if (who.label != null) "caller known" else "caller unknown"}" +
                (if (back != null) ", Call back" else "") +
                (if (shown(manager)) "" else ", notifications off: not shown") + ")",
        )
    }
}
