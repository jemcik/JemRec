package com.jemcik.jemrec.recorder

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.R
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.calls.AfterCall.silenced
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.text.sentences
import com.jemcik.jemrec.text.words
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * "JemRec is still off": one notification, an hour after JemRec is switched
 * off and left so, for whoever switched it off for a moment - for a banking
 * app - and forgot (discussion #137).
 *
 * Off is the user's choice, so everything else goes quiet with it: the
 * recorder-down alert is taken down (RecorderHealth.standingDown) and calls
 * missed while off are never reported (MissedCalls). Only the header, the
 * tile and the Calls tab said it, to whoever looked.
 *
 * ONCE PER OFF. Swiped away or tapped it is not said again until the next
 * off, so a JemRec left off on purpose costs one notification, and none with
 * Settings' Remind me off. It never switches JemRec on by itself: that could
 * bring debugging back with the bank still open (AdGuard 4.15 ends a pause
 * so; DebugSwitchesOff's rule is that nothing does it behind the user's back).
 *
 * A WorkManager job with a delay, asking for no network - not the
 * keep-alive's run, which waits for one. WorkManager puts it back after a
 * restart of the phone (the Android 12 and 16 emulators, 2026-12-20: said 0
 * to 30 s after its time), where an alarm would be ours to set again. A
 * sleeping phone puts jobs and plain alarms off alike, to the next of its
 * maintenance windows or until it wakes (developer.android.com, Optimize for
 * Doze and App Standby), so it can come later than the hour. With Battery use
 * Restricted it waits until JemRec is opened (BatteryHealth).
 */
object OffReminder {

    private const val TAG = "JemRec"
    private const val KEY_ENABLED = "off_reminder"

    /** Among the problems' ids (UsbDefault's 39, AfterCall's silent 40). */
    internal const val NOTIFICATION_ID = 41

    /** The Turn on button's PendingIntent. */
    internal const val TURN_ON_REQUEST = 4101

    /** The job's unique name, as WorkManager's database keeps it. */
    internal const val WORK = "jemrec.off.reminder"

    /** Long enough for what JemRec is switched off for, a bank's app: a guess
     *  at how long that takes, not a measurement. */
    internal const val AFTER_MS = 60L * 60 * 1000

    internal val TITLE: String get() = words(R.string.phone_off_title)
    internal val ACTION: String get() = words(R.string.phone_off_turn_on)

    /** The group a reminder posted in a call is put in (AfterCall.silenced). */
    private const val SILENT_GROUP = "jemrec.off.silent"

    /** The job whose hour runs now, [NO_HOUR] once an On ended it: an On and
     *  an Off as the hour ends leave its job running - WorkManager's cancel
     *  does not stop one that has begun - and JemRec off, so it said "still
     *  off" of an off a moment old. Null in a process that has seen no switch:
     *  the job Android started it for is the only one. */
    @Volatile private var current: UUID? = null
    private val NO_HOUR = UUID(0, 0)

    /** Settings, When JemRec is off, Remind me. On by default: whoever
     *  forgets JemRec is off will not look for a switch that says so. */
    fun enabled(context: Context): Boolean = Prefs.of(context).getBoolean(KEY_ENABLED, true)

    /** Read as the hour ends ([tell]), so the job is left as it is either
     *  way: switched on again before then, the reminder still comes. */
    fun setEnabled(context: Context, on: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY_ENABLED, on) }
        if (!on) takeDown(context)
    }

    /** Start fresh: on again, as When JemRec is off goes back to its default
     *  too. What waits or is up goes with the On that follows. */
    internal fun forget(context: Context) = Prefs.of(context).edit { remove(KEY_ENABLED) }

    /** The recorder switch was saved (RecorderSwitch.set, its one writer):
     *  the hour begins at an off, and an on ends it. An off saved over an
     *  off does not begin it again. */
    internal fun switched(context: Context, wasOn: Boolean, on: Boolean) {
        if (on) current = NO_HOUR
        runCatching {
            if (on) WorkManager.getInstance(context).cancelUniqueWork(WORK)
            else if (wasOn) schedule(context)
        }.onFailure { Log.w(TAG, "offreminder: the job could not be ${if (on) "cancelled" else "queued"}", it) }
        if (on) takeDown(context)
    }

    /** The reminder due in [afterMs], in place of one waiting. */
    internal fun schedule(context: Context, afterMs: Long = AFTER_MS) {
        val job = OneTimeWorkRequestBuilder<OffReminderWork>().setInitialDelay(afterMs, TimeUnit.MILLISECONDS).build()
        current = job.id
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, job)
    }

    /** [job]'s hour is over: said, if JemRec is still off. Android is asked,
     *  and the notification built, before the lock (TellOnceLockTest). */
    internal fun tell(context: Context, job: UUID) {
        if (!due(context, job)) {
            Log.i(TAG, "offreminder: nothing to say")
            return
        }
        val text = words(
            answeringMachine = AnsweringMachine.enabled(context),
            needsWifi = DebugSwitchesOff.recorderGone(context) && !StartWithoutWifi.readyForUser(context),
        )
        post(context, job, build(context, text, inCall = CaptureDaemon.callInProgress(context)))
    }

    /** Off since [job]'s hour began, set up, and wanted. Preferences only. */
    private fun due(context: Context, job: UUID): Boolean =
        !RecorderSwitch.isOn(context) && (current ?: job) == job && Setup.isComplete(context) && enabled(context)

    /** Posted, under the lock [takeDown] holds, and only if it is still
     *  [due]: an On saved while it was being built takes nothing down, as
     *  nothing is up yet. */
    @VisibleForTesting
    @Synchronized
    internal fun post(context: Context, job: UUID, notification: Notification) {
        if (!due(context, job)) return
        Log.i(TAG, "offreminder: JemRec is still off, telling the user")
        AfterCall.notifyProblem(context, NOTIFICATION_ID, notification, "offreminder")
    }

    @Synchronized
    private fun takeDown(context: Context) = AfterCall.cancelProblem(context, NOTIFICATION_ID)

    /** What being off costs, and what turning on needs. [needsWifi]: Turn all
     *  debugging off took the recorder, and adbd is on no port to come back
     *  over. With the other choices the recorder is kept, and On is instant;
     *  one lost meanwhile - the phone restarted away from Wi-Fi - is left for
     *  the header to say after the tap. Asked from here it could seem lost
     *  when it is not: Android cuts a background app off from the recorder's
     *  loopback in Doze and the restricted bucket. */
    internal fun words(answeringMachine: Boolean, needsWifi: Boolean): String = sentences(
        words(R.string.phone_off_calls),
        if (answeringMachine) words(R.string.phone_off_answering) else null,
        if (needsWifi) words(R.string.phone_off_needs_wifi) else null,
    )

    /**
     * The tap opens JemRec; the button opens it and turns it on there
     * (MainViewModel.open), not in the background as the tile does: after
     * Turn all debugging off a start takes 10 to 16 s, with no service to
     * keep JemRec's process for it - CallVault's button of this kind leans on
     * its own, always running (WirelessDebuggingActionReceiver, bcfab70) -
     * and the header says how it went. On a locked phone Android asks for the unlock before it opens an
     * activity (StatusBarRemoteInputCallback.handleRemoteViewClick, AOSP
     * android16-release).
     *
     * Posted in a call it is silent, and stays so: Android mutes it in a
     * phone call, and in an app's outside Telecom would play it as a tone in
     * the ear (RecorderHealth.silentNow).
     */
    private fun build(context: Context, text: String, inCall: Boolean): Notification {
        val home = PendingIntent.getActivity(context, 0, DeepLink.home(context), PendingIntent.FLAG_IMMUTABLE)

        val turnOn = PendingIntent.getActivity(
            context, TURN_ON_REQUEST, DeepLink.intent(context, DeepLink.Kind.TURN_ON),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return AfterCall.problem(context, TITLE, text, home, ACTION to turnOn)
            // Not an error: a state the user chose.
            .setCategory(Notification.CATEGORY_STATUS)
            // One sound: a job cut short before WorkManager noted its end is
            // run again, and posts over the one that is up.
            .setOnlyAlertOnce(true)
            .apply { if (inCall) silenced(SILENT_GROUP) }
            .build()
    }
}

/** [OffReminder]'s job. Never failed or tried again: a reminder that could
 *  not be posted once is not worth a second look. */
class OffReminderWork(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        withContext(Dispatchers.IO) {
            runCatching { OffReminder.tell(applicationContext, id) }
                .onFailure { Log.w("JemRec", "offreminder: could not be said", it) }
        }
        return Result.success()
    }
}
