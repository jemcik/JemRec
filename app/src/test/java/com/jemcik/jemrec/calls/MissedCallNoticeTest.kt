package com.jemcik.jemrec.calls

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioAttributes
import android.provider.CallLog
import android.telecom.TelecomManager
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.R
import com.jemcik.jemrec.capture.FakeCallLog
import com.jemcik.jemrec.audio.AudioStream
import com.jemcik.jemrec.recordings.AfterSave
import com.jemcik.jemrec.recordings.RecordingSaver
import com.jemcik.jemrec.recordings.react
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * "Missed call" for a caller who hung up during the greeting
 * (MissedCallNotice): what it says and does, who it names from the call log
 * - as the recorder leaves the call there, marked missed, or before the mark
 * - and which saves post it (AfterSave). And the Messages channel moved to
 * one with the light on, the user's settings and the messages up kept.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class MissedCallNoticeTest {

    private val context = RuntimeEnvironment.getApplication()
    private val DIALER = "com.example.dialer"
    private val manager = context.getSystemService(NotificationManager::class.java)
    private lateinit var log: FakeCallLog

    /** Rang at [rang]; the recorder's file begins as the machine answers. */
    private val rang = 1_795_000_000_000L
    private val recfile = "jemrec_rec_${rang + 2_000}_msgnone_in.dat"

    /** What the recorder holds besides: other calls' files, still waiting. */
    private var waiting = emptyList<String>()
    private val before = RecordingSaver.daemon

    @Before fun aLog() {
        log = FakeCallLog.install()
        shadowOf(context.getSystemService(TelecomManager::class.java)).setDefaultDialerPackage(DIALER)
        RecordingSaver.daemon = object : RecordingSaver.DaemonFiles {
            override suspend fun fetch(context: android.content.Context, name: String): AudioStream.Fetched =
                throw AssertionError("not fetched")
            override suspend fun delete(context: android.content.Context, name: String) = false
            override suspend fun listing(context: android.content.Context) =
                com.jemcik.jemrec.recorder.DaemonClient.Listing(waiting, whole = true)
        }
    }

    @After fun theRecorder() {
        RecordingSaver.daemon = before
    }

    private fun grant() = shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG)
    private fun posted(file: String = recfile): Notification? = shadowOf(manager).getNotification(MissedCallNotice.idFor(file))
    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
    private fun Notification.buttons() = actions.orEmpty().map { it.title.toString() }
    private fun Notification.callBack(): Intent = shadowOf(actions.single { it.title.toString() == "Call back" }.actionIntent).savedIntent

    @Test fun aCallerWhoHungUpGetsAMissedCall() {
        grant()
        // As the recorder leaves it: MISSED, its 9 s kept.
        log.add(rang, CallLog.Calls.MISSED_TYPE, seconds = 9, number = "+380441111111", name = "Anna")
        runBlocking { MissedCallNotice.post(context, recfile, tries = 1) }
        val n = posted()!!
        assertEquals(AfterCall.MISSED_CHANNEL_ID, n.channelId)
        assertEquals(Notification.CATEGORY_MISSED_CALL, n.category)
        assertEquals("Missed call from Anna", n.title())
        assertEquals(MissedCallNotice.TEXT, n.text())
        assertEquals("the call's own time, as the log has it", rang, n.`when`)
        assertTrue(n.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals("kept until dismissed", 0L, n.timeoutAfter)
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals("Missed call", n.publicVersion.title())
        assertEquals(R.drawable.ic_notify_missed_call, n.smallIcon.resId)
        assertEquals(R.drawable.ic_notify_missed_call, n.publicVersion.smallIcon.resId)
        assertEquals(listOf("Call back"), n.buttons())
        // Its icon, for Wear OS, which draws actions' icons (AfterCall.actionIcon).
        assertEquals(R.drawable.ic_notify_call, n.actions.single().getIcon().resId)
        assertEquals("", n.actions.single().getIcon().resPackage)
        assertEquals(Intent.ACTION_DIAL, n.callBack().action)
        assertEquals("tel:%2B380441111111", n.callBack().data.toString())
        // The default phone app, named: CodeQL counts an intent with its
        // package set as explicit (PR #188).
        assertEquals(DIALER, n.callBack().`package`)
        // The tap: the Calls tab, through the guarded link - its own, which
        // leaves "A call was not recorded" up (MainViewModel), and a
        // PendingIntent no other notification's is (1.16's review).
        val tap = shadowOf(n.contentIntent).savedIntent
        assertEquals(DeepLink.ACTION, tap.action)
        assertEquals(DeepLink.Kind.CALLS.name, tap.getStringExtra("link"))
        assertEquals(MissedCallNotice.LINK, tap.getStringExtra("name"))
        assertEquals(MissedCallNotice.LINK, tap.identifier)
    }

    @Test fun aCallTheUserHungUpGetsNone() {
        grant()
        log.add(rang, CallLog.Calls.INCOMING_TYPE, seconds = 9, number = "+380441111111", name = "Anna")
        // Hung up from "Taking a message" during the greeting: seen. The
        // recorder says so in the file's name, as only it knows whether its
        // Hang up acted (1.16's review round 2).
        val byUser = "jemrec_rec_${rang + 2_000}_byuser_msgnone_in.dat"
        runBlocking { MissedCallNotice.post(context, byUser, tries = 1) }
        assertNull(posted(byUser))
        // The same call, its caller gone first: one.
        runBlocking { MissedCallNotice.post(context, recfile, tries = 1) }
        assertEquals("Missed call from Anna", posted()?.title())
    }

    @Test fun theCallBeforeIsNeverTakenForIt() {
        grant()
        // Anna's answered call two minutes before, its recording in the
        // ledger; this call's own entry not written yet. The closest entry in
        // the window is hers: never this call's (1.16's review). Times from
        // now: the ledger keeps a week.
        val rung = System.currentTimeMillis() - 60_000
        val file = "jemrec_rec_${rung + 2_000}_msgnone_in.dat"
        log.add(rung - 120_000, CallLog.Calls.INCOMING_TYPE, seconds = 60, number = "+380441111111", name = "Anna")
        CallLedger.noteRecording(context, rung - 118_000, true, 60)
        CallLedger.noteGreetingHangUp(context, rung + 2_000, true)
        runBlocking { MissedCallNotice.post(context, file, tries = 1) }
        val n = posted(file)!!
        assertEquals("Missed call", n.title())
        assertEquals(emptyList<String>(), n.buttons())
        // Once this call's is there, it is the one.
        log.add(rung, CallLog.Calls.MISSED_TYPE, seconds = 9, number = "+380442222222", name = "Bob")
        runBlocking { MissedCallNotice.post(context, file, tries = 1) }
        assertEquals("Missed call from Bob", posted(file)!!.title())
    }

    @Test fun aCallStillWaitingOnTheRecorderIsNeverTakenForIt() {
        grant()
        // Anna's answered call two minutes before, its recording not saved
        // yet - still on the recorder, so not in the ledger - and this call's
        // own entry not written yet: hers is never this call's, as a save's
        // lookup has it (1.16's review round 2).
        val rung = System.currentTimeMillis() - 60_000
        val file = "jemrec_rec_${rung + 2_000}_msgnone_in.dat"
        log.add(rung - 120_000, CallLog.Calls.INCOMING_TYPE, seconds = 60, number = "+380441111111", name = "Anna")
        waiting = listOf("jemrec_rec_${rung - 118_000}_in.dat", file)
        CallLedger.noteGreetingHangUp(context, rung + 2_000, true)
        runBlocking { MissedCallNotice.post(context, file, tries = 1) }
        assertEquals("Missed call", posted(file)!!.title())
        // Without it there, the closest entry is hers.
        waiting = emptyList()
        runBlocking { MissedCallNotice.post(context, file, tries = 1) }
        assertEquals("Missed call from Anna", posted(file)!!.title())
    }

    @Test fun aCallUnderASecondIsFoundAsTheRecorderLeftIt() {
        grant()
        // 0 s: left answered by the recorder (MissedMark), found as such.
        log.add(rang, CallLog.Calls.INCOMING_TYPE, seconds = 0, number = "+380441111111", name = "Anna")
        runBlocking { MissedCallNotice.post(context, recfile, tries = 1) }
        assertEquals("Missed call from Anna", posted()!!.title())
    }

    @Test fun theChannelSoundsAndLights() {
        AfterCall.ensureChannels(context)
        val channel = manager.getNotificationChannel(AfterCall.MISSED_CHANNEL_ID)!!
        assertEquals("Missed calls", channel.name)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertTrue(channel.shouldShowLights())
        assertNotNull("the default sound", channel.sound)
    }

    @Test fun beforeTheMarkTheCallIsFoundAsAnswered() {
        grant()
        log.add(rang, CallLog.Calls.INCOMING_TYPE, seconds = 9, number = "+380441111111", name = "Anna")
        runBlocking { MissedCallNotice.post(context, recfile, tries = 1) }
        assertEquals("Missed call from Anna", posted()!!.title())
    }

    @Test fun aNumberWithNoNameIsTheNumber() {
        grant()
        log.add(rang, CallLog.Calls.MISSED_TYPE, seconds = 9, number = "+380441111111")
        runBlocking { MissedCallNotice.post(context, recfile, tries = 1) }
        assertEquals("Missed call from +380441111111", posted()!!.title())
    }

    @Test fun aWithheldNumberHasNoCallBack() {
        grant()
        log.add(rang, CallLog.Calls.MISSED_TYPE, seconds = 9, number = null)
        runBlocking { MissedCallNotice.post(context, recfile, tries = 1) }
        val n = posted()!!
        assertEquals("Missed call", n.title())
        assertEquals(emptyList<String>(), n.buttons())
        assertEquals(rang, n.`when`)
    }

    @Test fun withNoDefaultPhoneAppThereIsNoCallBack() {
        grant()
        shadowOf(context.getSystemService(TelecomManager::class.java)).setDefaultDialerPackage(null)
        log.add(rang, CallLog.Calls.MISSED_TYPE, seconds = 9, number = "+380441111111", name = "Anna")
        runBlocking { MissedCallNotice.post(context, recfile, tries = 1) }
        val n = posted()!!
        assertEquals("Missed call from Anna", n.title())
        assertEquals(emptyList<String>(), n.buttons())
    }

    @Test fun withoutTheCallLogItSaysOnlyMissedCall() {
        log.add(rang, CallLog.Calls.MISSED_TYPE, seconds = 9, number = "+380441111111", name = "Anna")
        runBlocking { MissedCallNotice.post(context, recfile, tries = 1) }
        val n = posted()!!
        assertEquals("Missed call", n.title())
        assertEquals(emptyList<String>(), n.buttons())
        assertEquals("the recorder's time", rang + 2_000, n.`when`)
    }

    @Test fun twoCallsAreTwoNoticesEachCallingBackItsOwn() {
        grant()
        val later = rang + 600_000
        val second = "jemrec_rec_${later + 2_000}_msgnone_in.dat"
        log.add(rang, CallLog.Calls.MISSED_TYPE, seconds = 9, number = "+380441111111", name = "Anna")
        log.add(later, CallLog.Calls.MISSED_TYPE, seconds = 6, number = "+380442222222", name = "Bob")
        runBlocking {
            MissedCallNotice.post(context, recfile, tries = 1)
            MissedCallNotice.post(context, second, tries = 1)
        }
        assertEquals("Missed call from Anna", posted()!!.title())
        assertEquals("Missed call from Bob", posted(second)!!.title())
        assertEquals("tel:%2B380441111111", posted()!!.callBack().data.toString())
        assertEquals("tel:%2B380442222222", posted(second)!!.callBack().data.toString())
    }

    @Test fun anEntryWrittenAfterTheHangUpIsWaitedFor() = runTest {
        grant()
        // Telecom writes the log as the call ends, on a thread of its own:
        // here two and a half seconds after the collection asked.
        launch {
            delay(2_500)
            log.add(rang, CallLog.Calls.INCOMING_TYPE, seconds = 9, number = "+380441111111", name = "Anna")
        }
        MissedCallNotice.post(context, recfile, tries = RecordingSaver.IDENTIFY_TRIES)
        assertEquals("Missed call from Anna", posted()!!.title())
    }

    @Test fun theHangUpAndTheReconcilePostItAPartDoesNot() {
        grant()
        log.add(rang, CallLog.Calls.MISSED_TYPE, seconds = 9, number = "+380441111111", name = "Anna")
        for (by in listOf(AfterSave.Collector.PART, AfterSave.Collector.PART_LATER)) {
            runBlocking { AfterSave.react(context, RecordingSaver.Outcome.GreetingHangUp, recfile, true, by) {} }
            assertNull(by.name, posted())
        }
        for (by in listOf(AfterSave.Collector.HANG_UP, AfterSave.Collector.RECONCILE)) {
            manager.cancelAll()
            runBlocking { AfterSave.react(context, RecordingSaver.Outcome.GreetingHangUp, recfile, true, by) {} }
            assertEquals(by.name, "Missed call from Anna", posted()?.title())
        }
    }

    @Test fun messagesGetALitChannelKeepingWhatTheUserChose() {
        // The old channel as a user may have left it: urgent, silent, buzzing.
        val old = NotificationChannel("jemrec.messages.v1", "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 200, 300)
            setShowBadge(false)
        }
        manager.createNotificationChannel(old)
        val message = Notification.Builder(context, "jemrec.messages.v1")
            .setSmallIcon(R.drawable.ic_notify_mic)
            .setContentTitle("Message from Anna")
            .build()
        manager.notify(3_456, message)
        AfterCall.ensureChannels(context)
        val now = manager.getNotificationChannel("jemrec.messages.v2")!!
        assertTrue(now.shouldShowLights())
        assertEquals(NotificationManager.IMPORTANCE_HIGH, now.importance)
        assertNull(now.sound)
        assertTrue(now.shouldVibrate())
        assertTrue(now.vibrationPattern.contentEquals(longArrayOf(0, 300, 200, 300)))
        assertFalse(now.canShowBadge())
        // The message still up stays where it is, as it is: not posted again,
        // which could lose it (1.16's review) - and so does its channel.
        val still = shadowOf(manager).getNotification(3_456)!!
        assertEquals("jemrec.messages.v1", still.channelId)
        assertEquals("Message from Anna", still.title())
        val waits = manager.getNotificationChannel("jemrec.messages.v1")
        assertNotNull("kept while a message is on it", waits)
        // Named apart from the new one meanwhile, its importance as it was.
        assertEquals(AfterCall.OLD_MESSAGE_NAME, waits!!.name)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, waits.importance)
        // Dismissed, it still waits while anything of JemRec's is up or
        // snoozed - a delete cancels every snoozed one of the app's, and the
        // active list holds those (AOSP getAppActiveNotifications) - but not
        // for the recorder's own, ongoing one (1.16's post-round-2 review).
        manager.cancel(3_456)
        manager.notify(3_457, Notification.Builder(context, "jemrec.messages.v2")
            .setSmallIcon(R.drawable.ic_notify_mic).setContentTitle("Message from Bob").build())
        manager.notify(33_000, Notification.Builder(context, "jemrec.messages.v2")
            .setSmallIcon(R.drawable.ic_notify_mic).setOngoing(true).build())
        AfterCall.ensureChannels(context)
        assertNotNull("kept while another is up", manager.getNotificationChannel("jemrec.messages.v1"))
        manager.cancel(3_457)
        AfterCall.ensureChannels(context)
        assertNull("the old one gone", manager.getNotificationChannel("jemrec.messages.v1"))
        // And made once: asked again, the default's importance never takes
        // the place of the one the user chose, as Android would lower it -
        // here end to end, and the decision asked directly.
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel("jemrec.messages.v2")!!.importance)
        assertNull(AfterCall.messageChannelToMake(now, null))
        assertEquals(NotificationManager.IMPORTANCE_HIGH, AfterCall.messageChannelToMake(null, old)!!.importance)
    }

    @Test fun aNewInstallsMessagesChannelHasTheDefaultsAndTheLight() {
        AfterCall.ensureChannels(context)
        val messages = manager.getNotificationChannel("jemrec.messages.v2")!!
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, messages.importance)
        assertTrue(messages.shouldShowLights())
        assertNotNull(messages.sound)
        assertEquals(AudioAttributes.USAGE_NOTIFICATION, messages.audioAttributes.usage)
    }
}
