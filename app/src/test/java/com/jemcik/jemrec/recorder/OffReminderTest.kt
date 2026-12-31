package com.jemcik.jemrec.recorder

import android.app.Notification
import android.app.NotificationManager
import android.media.AudioManager
import androidx.work.Constraints
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.testing.TestListenableWorkerBuilder
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.capture.HeldWork
import com.jemcik.jemrec.capture.TestPhone
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * "JemRec is still off" (OffReminder, discussion #137): the hour an off
 * begins and an on ends, and what is said when it is over - each row of the
 * plan's table that JemRec decides. What Android does to the job - Doze, a
 * force stop, a restart of the phone - is the emulator check's, off_reminder.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class OffReminderTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var work: HeldWork

    @Before fun aPhoneSetUpWithJemRecOn() {
        work = HeldWork(context)
        TestPhone.switchesOn(context)
        TestPhone.setUp(context)
        DebugSwitchesOff.forget(context)
        RecorderSwitch.set(context, true)
    }

    @After fun closeWork() = work.close()

    private fun waiting(): List<WorkInfo> =
        work.unique(HeldWork.OFF_REMINDER).filter { it.state == WorkInfo.State.ENQUEUED }

    /** Every work WorkManager has yet to finish, under any name. */
    private fun everyWorkWaiting(): Set<java.util.UUID> =
        WorkManager.getInstance(context)
            .getWorkInfos(WorkQuery.fromStates(WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED, WorkInfo.State.RUNNING))
            .get().map { it.id }.toSet()

    private fun shown(): Notification? =
        shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(OffReminder.NOTIFICATION_ID)

    /** The last off's job, whatever became of it. */
    private fun job(): java.util.UUID = work.unique(HeldWork.OFF_REMINDER).last().id

    /** The hour over: the job itself, as WorkManager runs it. */
    private fun theHourIsOver(job: java.util.UUID = job()) {
        val result = runBlocking { TestListenableWorkerBuilder<OffReminderWork>(context).setId(job).build().doWork() }
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)
    }

    private fun text(n: Notification?): String? = n?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    @Test fun anOffBeginsTheHourAndAsksForNothingElse() {
        RecorderSwitch.set(context, false)
        val job = waiting().single()
        assertEquals(60 * 60 * 1000L, job.initialDelayMillis)
        // No network: the keep-alive's own runs wait for one.
        assertEquals(Constraints.NONE, job.constraints)
        assertNull("nothing said yet", shown())
    }

    @Test fun anOnEndsIt() {
        RecorderSwitch.set(context, false)
        RecorderSwitch.set(context, true)
        assertEquals(emptyList<WorkInfo>(), waiting())
    }

    @Test fun theHourCountsFromTheLastOff() {
        RecorderSwitch.set(context, false)
        val first = waiting().single().id
        RecorderSwitch.set(context, true)
        RecorderSwitch.set(context, false)
        assertNotEquals(first, waiting().single().id)
    }

    /** Off saved over off - nothing changed - keeps the hour it has. */
    @Test fun anOffOverAnOffDoesNotBeginItAgain() {
        RecorderSwitch.set(context, false)
        val first = waiting().single().id
        RecorderSwitch.set(context, false)
        assertEquals(first, waiting().single().id)
    }

    /** Off since before 1.21, which some leave on purpose: no hour begins
     *  until the next off. */
    @Test fun alreadyOffNothingBegins() {
        Prefs.of(context).edit().putBoolean("recorder_enabled", false).commit()
        RecorderSwitch.set(context, false)
        assertEquals(emptyList<WorkInfo>(), work.unique(HeldWork.OFF_REMINDER))
    }

    /** Swiped away, it is not said again: its one job is over. */
    @Test fun itIsSaidOncePerOff() {
        RecorderSwitch.set(context, false)
        val job = waiting().single()
        assertNull("run once, not again and again", job.periodicityInfo)
        val queued = everyWorkWaiting()
        theHourIsOver()
        assertEquals("nothing queued to say it again", queued, everyWorkWaiting())
        val n = shown()!!
        assertTrue("posted again over itself, it makes no second sound", n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
    }

    /** JemRec's notifications off in Android: not seen, and no other way is
     *  tried. */
    @Test fun withNotificationsOffTheJobStillEnds() {
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        RecorderSwitch.set(context, false)
        theHourIsOver()
    }

    @Test fun stillOffItIsSaidWithAButton() {
        RecorderSwitch.set(context, false)
        theHourIsOver()
        val n = shown()!!
        assertEquals("JemRec is still off", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Calls are not being recorded.", text(n))
        assertEquals(AfterCall.PROBLEM_CHANNEL_ID, n.channelId)
        assertNull("with the channel's sound", n.group)
        val button = n.actions.single()
        assertEquals("Turn on", button.title.toString())
        // Both JemRec's own window, its tap home, its button the switch; the
        // link's secret with it, which another app has not (DeepLink).
        val turnOn = shadowOf(button.actionIntent).savedIntent
        assertEquals(context.packageName, turnOn.component?.packageName)
        assertEquals("TURN_ON", turnOn.getStringExtra("link"))
        assertTrue(!turnOn.getStringExtra("link_token").isNullOrEmpty())
        assertEquals("HOME", shadowOf(n.contentIntent).savedIntent.getStringExtra("link"))
    }

    @Test fun onAgainNothingIsSaid() {
        RecorderSwitch.set(context, false)
        RecorderSwitch.set(context, true)
        // The job's run a moment before its cancel.
        theHourIsOver()
        assertNull(shown())
    }

    @Test fun anOnTakesItDown() {
        RecorderSwitch.set(context, false)
        theHourIsOver()
        RecorderSwitch.set(context, true)
        assertNull(shown())
    }

    /** On between the look and the post: the post looks again, under the
     *  lock the taking down holds. */
    @Test fun anOnAsItIsPostedLeavesNothingUp() {
        RecorderSwitch.set(context, false)
        theHourIsOver()
        val built = shown()!!
        val job = job()
        RecorderSwitch.set(context, true)
        OffReminder.post(context, job, built)
        assertNull(shown())
        // And off again by then: that off is a moment old.
        RecorderSwitch.set(context, false)
        OffReminder.post(context, job, built)
        assertNull(shown())
    }

    /** On and off again as the hour ends, its job begun already: the new
     *  off's own hour has just started, and is still said. */
    @Test fun onAndOffAgainAsTheHourEndsWaitsForTheNewHour() {
        RecorderSwitch.set(context, false)
        val first = job()
        RecorderSwitch.set(context, true)
        RecorderSwitch.set(context, false)
        theHourIsOver(first)
        assertNull(shown())
        theHourIsOver()
        assertTrue(shown() != null)
    }

    /** JemRec's process gone in the hour, as it mostly is, and started again
     *  for the job: that is the hour's own, the one WorkManager kept. */
    @Test fun inANewProcessTheHourIsItsOwn() {
        RecorderSwitch.set(context, false)
        OffReminder::class.java.getDeclaredField("current").apply { isAccessible = true }.set(OffReminder, null)
        theHourIsOver()
        assertTrue(shown() != null)
    }

    /** Switched off in Settings, before the off or after: read as the hour
     *  ends, so on again before then it comes after all. */
    @Test fun withRemindMeOffNothingIsSaid() {
        OffReminder.setEnabled(context, false)
        RecorderSwitch.set(context, false)
        theHourIsOver()
        assertNull(shown())
        OffReminder.setEnabled(context, true)
        theHourIsOver()
        assertTrue(shown() != null)
        OffReminder.setEnabled(context, false)
        assertNull("one up goes with it", shown())
    }

    @Test fun notSetUpNothingIsSaid() {
        RecorderSwitch.set(context, false)
        Prefs.of(context).edit().putBoolean("setup_complete", false).commit()
        theHourIsOver()
        assertNull(shown())
    }

    /** In a call Android would mute it, or play it as a tone in the ear:
     *  posted silent, the way RecorderHealth's is. */
    @Test fun inACallItIsSilent() {
        RecorderSwitch.set(context, false)
        context.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_CALL
        theHourIsOver()
        val n = shown()!!
        assertEquals("jemrec.off.silent", n.group)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, n.groupAlertBehavior)
    }

    /** What is added is true: the answering machine only where it is on,
     *  Wi-Fi only where all debugging went off and no port is open - with the
     *  other choices the recorder is up, and On is instant anywhere. */
    @Test fun itSaysWhatTurningOnNeeds() {
        assertEquals("Calls are not being recorded.", OffReminder.words(answeringMachine = false, needsWifi = false))
        assertEquals(
            "Calls are not being recorded. The answering machine is off too. Turning JemRec on needs Wi-Fi.",
            OffReminder.words(answeringMachine = true, needsWifi = true),
        )
        AnsweringMachine.setEnabled(context, true)
        RecorderSwitch.set(context, false)
        theHourIsOver()
        assertEquals("Calls are not being recorded. The answering machine is off too.", text(shown()))
    }

    @Test fun offWithAllDebuggingItSaysWifi() {
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        runBlocking { DebugSwitchesOff.switchOff(context) }
        assertTrue(DebugSwitchesOff.recorderGone(context))
        theHourIsOver()
        assertEquals("Calls are not being recorded. Turning JemRec on needs Wi-Fi.", text(shown()))
        // Not with adbd's port open, which On comes back over.
        StartWithoutWifi.readProperty = { if (it == "service.adb.tcp.port") "62817" else "" }
        try {
            theHourIsOver()
            assertEquals("Calls are not being recorded.", text(shown()))
        } finally {
            StartWithoutWifi.readProperty = com.jemcik.jemrec.system.SystemProperty::read
        }
    }
}
