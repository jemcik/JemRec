package com.jemcik.jemrec.calls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.MainActivity
import com.jemcik.jemrec.R
import com.jemcik.jemrec.capture.AfterCallReceiver
import com.jemcik.jemrec.capture.AudioCheck
import com.jemcik.jemrec.recordings.AfterSave
import com.jemcik.jemrec.recordings.StoppedEarly
import com.jemcik.jemrec.recordings.Trash
import com.jemcik.jemrec.recordings.reactToCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * What AfterCall.show posts once a call is saved, branch by branch: the
 * everyday notice, the silent recording (a problem), and a message - which
 * channel, title, buttons, timeout and id each gets, and which of them the
 * after-call switch turns off. The decode (AudioCheck) is not run here: the
 * verdict is given, as saved() would have worked it out.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class AfterCallNotificationTest {

    private val context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val start = 1_795_000_000_000L
    private val twelveHours = 12L * 60 * 60 * 1000

    private fun call(
        name: String = "2026-11-01 10-00-00 in.ogg",
        seconds: Double = 65.4,
        incoming: Boolean = true,
        caller: String? = "Anna",
        verdict: AudioCheck.Verdict = AudioCheck.Verdict.FINE,
        message: Boolean = false,
    ) = AfterCall.Call(
        name, Uri.parse("content://media/external/audio/media/7"), null, seconds, incoming, start, caller, verdict, message,
    )

    private fun posted(id: Int): Notification? = shadowOf(manager).getNotification(id)

    /** [names] listed in the standard folder: Undo puts a call's notice back
     *  only where the recording its Play opens is listed (AfterCall.undo),
     *  and these tests are of what [AfterCall.show] does then. */
    private fun listed(vararg names: String) {
        com.jemcik.jemrec.recordings.FakeMediaStore.install()
        names.forEachIndexed { i, name ->
            com.jemcik.jemrec.recordings.FakeMediaStore.rows += com.jemcik.jemrec.recordings.FakeMediaStore.Row(i + 1L, name)
        }
    }
    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
    private fun Notification.buttons() = actions.map { it.title.toString() }

    /** Delete on [call]'s notice, as its button sends it: the recording
     *  ([listed]) moved to Recently deleted, the Moved notice up in its
     *  notice's place. What that notice's Undo carries. An Undo puts the
     *  call's notice back only over its own Moved notice - one the app's
     *  Restore took down stays away (1.19.1) - so each Undo here follows a
     *  real Delete: with none, those tests passed without reaching what
     *  they test. */
    private fun deleted(call: AfterCall.Call): List<AfterCall.Moved> {
        // Its row by the call's own uri, which the trash moves by.
        val id = call.uri.lastPathSegment!!.toLong()
        com.jemcik.jemrec.recordings.FakeMediaStore.rows.replaceAll {
            if (it.name == call.name) com.jemcik.jemrec.recordings.FakeMediaStore.Row(id, it.name) else it
        }
        AfterCall.delete(context, call)
        val moved = manager.activeNotifications.map { it.notification }
            .single { n -> n.actions.orEmpty().any { it.title.toString() == "Undo" } }
        return AfterCall.movedOn(shadowOf(moved.button("Undo")).savedIntent)
    }
    private fun Notification.button(label: String): PendingIntent = actions.single { it.title.toString() == label }.actionIntent
    private fun messageId(name: String) = 3400 + (name.hashCode() and 0xffff)

    /** The guarded link DeepLink makes for that kind and name, extra for extra. */
    @Suppress("DEPRECATION")
    private fun assertSameLink(expected: Intent, actual: Intent) {
        assertEquals(expected.action, actual.action)
        val keys = expected.extras!!.keySet()
        assertEquals(keys, actual.extras!!.keySet())
        keys.forEach { assertEquals(it, expected.extras!!.get(it), actual.extras!!.get(it)) }
    }

    @Test fun anOrdinaryCallIsAnnouncedOnItsQuietChannel() {
        assertTrue(AfterCall.show(context, call()))
        val n = posted(33)!!
        assertEquals("jemrec.aftercall.v2", n.channelId)
        assertEquals("Anna", n.title())
        assertEquals("Recorded, 1:05", n.text())
        assertEquals(listOf("Play", "Share", "Delete"), n.buttons())
        assertEquals(twelveHours, n.timeoutAfter)
        assertEquals(start, n.`when`)
        assertEquals(R.drawable.ic_notify_mic, n.smallIcon.resId)
        assertTrue(n.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertTrue(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        // The caller's name is not for the lock screen.
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals("Call recorded", n.publicVersion.title())
    }

    @Test fun eachButtonNamesItsOwnRecording() {
        val c = call()
        AfterCall.show(context, c)
        val n = posted(33)!!
        // The recording rides in the identifier: PendingIntents are told
        // apart without their extras, so one name in the extras alone made
        // every notification's Play the newest call's.
        fun opens(pending: PendingIntent, request: Int, kind: DeepLink.Kind) {
            val shadow = shadowOf(pending)
            assertTrue(pending.isActivity)
            assertEquals(request, shadow.requestCode)
            assertEquals(MainActivity::class.java.name, shadow.savedIntent.component?.className)
            assertEquals(c.name, shadow.savedIntent.identifier)
            // With the place it was saved in, which a link to a recording
            // in a place that did not answer is told by (1.19.1).
            assertSameLink(
                DeepLink.intent(context, kind, c.name, com.jemcik.jemrec.recordings.PlacesAnswered.placeOf(c.uri, c.filePath)),
                shadow.savedIntent,
            )
        }
        opens(n.contentIntent, 3300, DeepLink.Kind.PLAY)
        opens(n.button("Play"), 3301, DeepLink.Kind.PLAY)
        opens(n.button("Share"), 3302, DeepLink.Kind.SHARE)
        val delete = shadowOf(n.button("Delete"))
        assertTrue(n.button("Delete").isBroadcast)
        assertEquals(AfterCallReceiver::class.java.name, delete.savedIntent.component?.className)
        assertEquals(AfterCall.ACTION_DELETE, delete.savedIntent.action)
        assertEquals(3300 + AfterCall.ACTION_DELETE.hashCode(), delete.requestCode)
        // Sent only on a phone unlocked: a tap on a locked one, by whoever
        // holds it, would move the call.
        assertTrue(n.actions.single { it.title.toString() == "Delete" }.isAuthenticationRequired)
        assertFalse(n.actions.single { it.title.toString() == "Play" }.isAuthenticationRequired)
        assertEquals(c.name, delete.savedIntent.identifier)
        assertEquals(c, AfterCall.Call.from(delete.savedIntent))
    }

    /** Every kind's Delete is sent only on a phone unlocked, not the
     *  everyday notice's alone: a message's, a silent recording's and an
     *  early one's are each built apart (AfterCall.show). */
    @Test fun everyKindsDeleteNeedsTheUnlock() {
        val kinds = listOf(
            33 to call(),
            messageId("m.ogg") to call(name = "m.ogg", message = true),
            40 to call(name = "s.ogg", verdict = AudioCheck.Verdict.SILENT),
            StoppedEarly.NOTIFICATION_ID to call(name = "e.ogg").copy(missedMs = 40_000),
        )
        kinds.forEach { (id, c) ->
            manager.cancelAll()
            assertTrue(c.name, AfterCall.show(context, c))
            val delete = posted(id)!!.actions.single { it.title.toString() == "Delete" }
            assertTrue(c.name, delete.isAuthenticationRequired)
        }
    }

    @Test fun withNoCallerItSaysWhichWayAndHowLong() {
        AfterCall.show(context, call(caller = null, incoming = true, seconds = 42.9))
        assertEquals("Incoming call", posted(33)!!.title())
        assertEquals("Recorded, 42 s", posted(33)!!.text())
        AfterCall.show(context, call(caller = null, incoming = false, seconds = 3600.0))
        assertEquals("Outgoing call", posted(33)!!.title())
        assertEquals("Recorded, 60:00", posted(33)!!.text())
    }

    /** Newest by its start: since 1.14 an earlier call's notice leaves a
     *  newer one's up (AfterCall.show), so the two calls begin apart. */
    @Test fun theNewestCallReplacesTheLast() {
        AfterCall.show(context, call(name = "a.ogg", caller = "Anna"))
        AfterCall.show(context, call(name = "b.ogg", caller = "Bob").copy(startMillis = start + 120_000))
        assertEquals("Bob", posted(33)!!.title())
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    @Test fun theSwitchTurnsTheEverydayNoticeOff() {
        AfterCall.show(context, call())
        assertNotNull(posted(33))
        AfterCall.setEnabled(context, false)
        assertNull("switching it off takes the last one down", posted(33))
        assertFalse(AfterCall.show(context, call()))
        assertNull(posted(33))
        // Nor is a one-sided or undecided verdict a problem to tell anyway.
        assertFalse(AfterCall.show(context, call(verdict = AudioCheck.Verdict.ONE_SIDE)))
        assertFalse(AfterCall.show(context, call(verdict = AudioCheck.Verdict.UNKNOWN)))
        assertEquals(0, shadowOf(manager).allNotifications.size)
    }

    @Test fun oneSidedOrUndecidedIsAnOrdinaryCall() {
        AfterCall.show(context, call(verdict = AudioCheck.Verdict.ONE_SIDE))
        assertEquals("jemrec.aftercall.v2", posted(33)!!.channelId)
        AfterCall.show(context, call(verdict = AudioCheck.Verdict.UNKNOWN))
        assertEquals("jemrec.aftercall.v2", posted(33)!!.channelId)
        assertEquals("Anna", posted(33)!!.title())
    }

    @Test fun aSilentRecordingIsAProblemToldWhateverTheSwitch() {
        AfterCall.setEnabled(context, false)
        assertTrue(AfterCall.show(context, call(verdict = AudioCheck.Verdict.SILENT)))
        assertNull("on an id of its own", posted(33))
        val n = posted(40)!!
        assertEquals(AfterCall.PROBLEM_CHANNEL_ID, n.channelId)
        assertEquals("Call recorded, but silent", n.title())
        val text = "Anna, 1:05. No sound came through. This happens on calls over Wi-Fi calling, " +
            "and on some phones always; there, Phone calls in mono (Settings, Troubleshooting) may bring it back. " +
            "Run the self-test to check this phone."
        assertEquals(text, n.text())
        assertEquals(text, n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
        assertEquals(Notification.CATEGORY_ERROR, n.category)
        assertEquals(listOf("Play", "Self-test", "Delete"), n.buttons())
        val selfTest = shadowOf(n.button("Self-test"))
        assertEquals(3303, selfTest.requestCode)
        assertSameLink(DeepLink.intent(context, DeepLink.Kind.SELF_TEST, null), selfTest.savedIntent)
        assertEquals(R.drawable.ic_notify_warning, n.smallIcon.resId)
        assertEquals(twelveHours, n.timeoutAfter)
        assertEquals("A call recording needs a look", n.publicVersion.title())
    }

    @Test fun aMessageIsPostedWhateverTheSwitchAndKeptUntilDismissed() {
        AfterCall.setEnabled(context, false)
        val c = call(message = true, seconds = 42.0)
        assertTrue(AfterCall.show(context, c))
        assertNull("not as the everyday notice", posted(33))
        val n = posted(messageId(c.name))!!
        assertEquals("jemrec.messages.v2", n.channelId)
        assertEquals("Message from Anna", n.title())
        assertEquals("42 s message", n.text())
        assertEquals(listOf("Play", "Share", "Delete"), n.buttons())
        assertEquals("never times out", 0L, n.timeoutAfter)
        assertEquals("New message", n.publicVersion.title())
    }

    @Test fun aSilentMessageIsAMessageStill() {
        // The user's side is muted, and a caller who says nothing after the
        // beep left a silent message, not a recording gone wrong.
        val c = call(message = true, caller = null, verdict = AudioCheck.Verdict.SILENT)
        AfterCall.show(context, c)
        val n = posted(messageId(c.name))!!
        assertEquals("jemrec.messages.v2", n.channelId)
        assertEquals("New message", n.title())
        assertEquals("1:05 message", n.text())
        assertEquals(listOf("Play", "Share", "Delete"), n.buttons())
    }

    @Test fun twoMessagesAreTwoNotifications() {
        val first = call(name = "2026-11-01 10-00-00 in.ogg", message = true)
        val second = call(name = "2026-11-01 11-00-00 in.ogg", message = true, caller = "Bob")
        AfterCall.show(context, first)
        AfterCall.show(context, second)
        assertEquals("Message from Anna", posted(messageId(first.name))!!.title())
        assertEquals("Message from Bob", posted(messageId(second.name))!!.title())
        assertEquals(2, shadowOf(manager).allNotifications.size)
    }

    /** A call a lost recorder left in two parts (the Honor, 2026-11-19: 35.6 s
     *  and 73.8 s, about 13 s apart, told as "Recorded, 1:13"): one notice for
     *  the call - its length, its parts, the time between them - Play on the
     *  first part, as the Calls tab plays it, and no Share: one part shared
     *  is half the call. */
    private fun inParts(missedMs: Long? = null, verdict: AudioCheck.Verdict = AudioCheck.Verdict.FINE) = call(
        name = "20261119_134256_in.ogg", seconds = 35.6 + 73.8, verdict = verdict,
    ).copy(
        parts = listOf(
            AfterCall.Call.Part("20261119_134256_in.ogg", Uri.parse("content://media/external/audio/media/7"), null),
            AfterCall.Call.Part("20261119_134345_in.ogg", Uri.parse("content://media/external/audio/media/8"), null),
        ),
        between = 12.8,
        missedMs = missedMs,
    )

    @Test fun aCallInPartsIsOneNoticeForTheWholeCall() {
        assertTrue(AfterCall.show(context, inParts()))
        val n = posted(33)!!
        assertEquals("Anna", n.title())
        assertEquals("Recorded in 2 parts, 1:49; about 13 s between them not recorded", n.text())
        // Whole when expanded: one line cut off its last clause.
        assertEquals(n.text(), n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
        assertEquals(listOf("Play", "Delete"), n.buttons())
        assertEquals("20261119_134256_in.ogg", shadowOf(n.button("Play")).savedIntent.identifier)
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    /** It rides through its buttons whole, parts and all. */
    @Test fun aCallInPartsComesBackFromItsButtonsWhole() {
        val c = inParts(missedMs = 30_000)
        assertEquals(c, AfterCall.Call.from(c.into(Intent())))
    }

    /** A call whose recording stopped early is one notice, a problem's, in
     *  the place of the early one its save posted - not that and an
     *  after-call notice besides (the Honor, 2026-11-19, test 3c: "Recording
     *  stopped early" and "Last call recorded, but silent" at once). */
    @Test fun aCallThatStoppedEarlyIsOneNoticeInTheEarlyOnesPlace() {
        // As the save posted it (StoppedEarly).
        manager.notify(37, Notification.Builder(context, AfterCall.PROBLEM_CHANNEL_ID).also { AfterCall.ensureChannels(context) }
            .setSmallIcon(R.drawable.ic_notify_warning).setContentTitle("Recording stopped early").build())
        assertTrue(AfterCall.show(context, call(seconds = 4.9).copy(missedMs = 186_000)))
        val n = posted(37)!!
        assertEquals(AfterCall.PROBLEM_CHANNEL_ID, n.channelId)
        assertEquals("Recording stopped early", n.title())
        assertEquals(
            "Anna, 4 s recorded. It stopped about 186 s before the call ended: the recorder was ended, or the " +
                "call's sound could not be taken.",
            n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString(),
        )
        assertEquals(listOf("Play", "Share", "Delete"), n.buttons())
        // Replacing the early one in place: no second sound, kept until seen as it was.
        assertTrue(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        // ...and none once the early one was dismissed, when Android posts it
        // as new (1.4's review round 1, #6): silent as NotificationCompat's
        // setSilent makes one.
        assertEquals("jemrec.aftercall.early", n.group)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, n.groupAlertBehavior)
        // A problem, said as every problem is.
        assertEquals(Notification.CATEGORY_ERROR, n.category)
        assertEquals(0L, n.timeoutAfter)
        assertNull(posted(33))
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    /** Silent as well: said, only after what went wrong; and with the
     *  everyday notice switched off, still told - it is a problem. */
    @Test fun aCallThatStoppedEarlyAndCameOutSilentIsStillOneNotice() {
        AfterCall.setEnabled(context, false)
        assertTrue(AfterCall.show(context, inParts(missedMs = 30_000, verdict = AudioCheck.Verdict.SILENT)))
        val n = posted(37)!!
        assertEquals("Recording stopped early", n.title())
        val text = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(text, text.startsWith("Anna, 1:49 recorded in 2 parts. It stopped about 30 s before the call ended"))
        assertTrue(text, text.endsWith(" No sound came through in what was recorded."))
        assertEquals(listOf("Play", "Delete"), n.buttons())
        assertNull(posted(33))
    }

    /** The early notice a save posts, as StoppedEarly posts it: tagged with
     *  its recording, [name], since 1.14; untagged, as one posted before. */
    private fun earlyNoticeUp(name: String? = null) {
        AfterCall.ensureChannels(context)
        manager.notify(37, Notification.Builder(context, AfterCall.PROBLEM_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notify_warning).setContentTitle("Recording stopped early")
            .apply { if (name != null) addExtras(AfterCall.recordingTag(name)) }.build())
    }

    /** A saved recording, told as the save tells it (AfterCall.saved): its
     *  call begun [at], its audio judged [verdict] where one is given. */
    private fun told(
        name: String,
        seconds: Double,
        message: Boolean = false,
        missedMs: Long? = null,
        at: Long = System.currentTimeMillis() - 120_000,
        verdict: AudioCheck.Verdict? = null,
    ) {
        val saved = com.jemcik.jemrec.recordings.RecordingSaver.Outcome.Saved(
            name = name, seconds = seconds, uri = Uri.parse("content://media/external/audio/media/${name.hashCode()}"),
            filePath = null, incoming = true, startMillis = at,
            message = message, earlyMissedMs = missedMs,
        )
        com.jemcik.jemrec.recordings.Waveforms.override = { emptyList() }
        if (verdict != null) AudioCheck.override = { verdict }
        try {
            AfterCall.saved(context, saved, true, saved.startMillis)
        } finally {
            com.jemcik.jemrec.recordings.Waveforms.override = null
            AudioCheck.override = null
        }
    }

    /** The everyday notice of a call begun [at]. */
    private fun shownAt(at: Long, caller: String = "Bob") = AfterCall.show(context, call(name = "newer.ogg", caller = caller).copy(startMillis = at))

    /** A message cut short says so in its own notice, and the early one its
     *  save posted goes: one notice. */
    @Test fun aMessageCutShortIsOneNotice() {
        earlyNoticeUp()
        told("20261121_100000_in.ogg", 17.9, message = true, missedMs = 12_000)
        assertEquals(
            "17 s message, cut short: the recording stopped about 12 s before the caller hung up",
            posted(messageId("20261121_100000_in.ogg"))!!.text(),
        )
        assertNull(posted(37))
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    /** Undone after Delete, a message cut short is shown again - and a newer
     *  call's early notice, up by then, stays (review round 2 of 1.4, then
     *  for Keep). */
    @Test fun undoOnAMessageCutShortLeavesANewerEarlyNotice() {
        val c = call(message = true, seconds = 17.9).copy(missedMs = 12_000)
        listed(c.name)
        AfterCall.show(context, c)
        earlyNoticeUp()
        val moved = deleted(c)
        AfterCall.undo(context, c, moved)
        assertNotNull("the message shown again", posted(messageId(c.name)))
        assertEquals("Recording stopped early", posted(37)!!.title())
    }

    /** A call that stopped early is the newest call: the last call's
     *  everyday notice goes, as a newer call's always replaces it (review
     *  round 2 of 1.4: it stayed up, beside the early one). */
    @Test fun aCallThatStoppedEarlyReplacesTheLastCallsNotice() {
        AfterCall.show(context, call(name = "earlier.ogg", caller = "Bob"))
        assertEquals("Bob", posted(33)!!.title())
        earlyNoticeUp()
        told("20261121_100500_in.ogg", 30.0, missedMs = 40_000)
        assertNull("the last call's notice", posted(33))
        assertEquals("Recording stopped early", posted(37)!!.title())
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    /** ...but undone after Delete, shown again, it leaves a newer call's.
     *  Its recording listed ([listed]). */
    @Test fun undoOnAnEarlyNoticeLeavesANewerCallsNotice() {
        listed("early.ogg")
        val early = call(name = "early.ogg").copy(missedMs = 40_000)
        AfterCall.show(context, early)
        val moved = deleted(early)
        AfterCall.show(context, call(name = "newer.ogg", caller = "Bob").copy(startMillis = start + 120_000))
        AfterCall.undo(context, early, moved)
        assertEquals("Bob", posted(33)!!.title())
        assertEquals("Recording stopped early", posted(37)!!.title())
    }

    /** A message cut short leaves an early notice that is another call's:
     *  its own may not have been posted (1.4's review round 3, #2)... */
    @Test fun aMessageCutShortLeavesAnotherCallsEarlyNotice() {
        earlyNoticeUp("20261121_095000_in.ogg")
        told("20261121_100000_in.ogg", 17.9, message = true, missedMs = 12_000)
        assertEquals("Recording stopped early", posted(37)!!.title())
        assertNotNull(posted(messageId("20261121_100000_in.ogg")))
    }

    /** ...and takes its own down. */
    @Test fun aMessageCutShortTakesItsOwnEarlyNoticeDown() {
        earlyNoticeUp("20261121_100000_in.ogg")
        told("20261121_100000_in.ogg", 17.9, message = true, missedMs = 12_000)
        assertNull(posted(37))
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    /** An early call collected after a newer call's notice went up - the
     *  reconcile, within the half hour - is told at the early id, and the
     *  newer call's notice stays (1.4's review round 3, #1). */
    @Test fun anEarlyCallCollectedLateLeavesANewerCallsNotice() {
        val now = System.currentTimeMillis()
        shownAt(now - 60_000)
        told("20261121_100500_in.ogg", 30.0, missedMs = 40_000, at = now - 300_000)
        assertEquals("Bob", posted(33)!!.title())
        assertEquals("Recording stopped early", posted(37)!!.title())
    }

    /** An earlier call's everyday notice would take the last call's place:
     *  not posted, the newer one kept. */
    @Test fun anEarlierCallsEverydayNoticeLeavesTheNewerOne() {
        val now = System.currentTimeMillis()
        shownAt(now - 60_000)
        told("20261121_100500_in.ogg", 30.0, at = now - 300_000, verdict = AudioCheck.Verdict.FINE)
        assertEquals("Bob", posted(33)!!.title())
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    /** An earlier call's silent recording is told, on an id of its own: the
     *  last call's notice stays. */
    @Test fun anEarlierCallsSilentRecordingIsToldBesideTheLastCalls() {
        val now = System.currentTimeMillis()
        shownAt(now - 60_000)
        told("20261121_100500_in.ogg", 30.0, at = now - 300_000, verdict = AudioCheck.Verdict.SILENT)
        assertEquals("Bob", posted(33)!!.title())
        val n = posted(40)!!
        assertEquals("Call recorded, but silent", n.title())
        assertEquals(AfterCall.PROBLEM_CHANNEL_ID, n.channelId)
    }

    /** A silent call, then a fine one: the fine one's everyday notice does
     *  not take the warning's place - each on its own id, as
     *  ShizuCallRecorder and CallVault keep their failure notices (1.14's
     *  review round 1). */
    @Test fun aSilentCallThenAFineOneBothStand() {
        val now = System.currentTimeMillis()
        told("20261121_100500_in.ogg", 30.0, at = now - 300_000, verdict = AudioCheck.Verdict.SILENT)
        told("20261121_101000_in.ogg", 40.0, at = now - 60_000, verdict = AudioCheck.Verdict.FINE)
        assertEquals("Call recorded, but silent", posted(40)!!.title())
        assertEquals("Recorded, 40 s", posted(33)!!.text())
        assertEquals(2, shadowOf(manager).allNotifications.size)
    }

    /** A fine call, then a newer one that came out silent: the newer call's
     *  warning replaces the older call's everyday notice, as any newer
     *  call's notice does - one notice for the last call, as in 1.13, where
     *  the warning took its id (1.14's review round 2, B L2). */
    @Test fun aFineCallThenASilentOneLeavesTheWarningAlone() {
        val now = System.currentTimeMillis()
        told("20261121_100500_in.ogg", 30.0, at = now - 300_000, verdict = AudioCheck.Verdict.FINE)
        told("20261121_101000_in.ogg", 40.0, at = now - 60_000, verdict = AudioCheck.Verdict.SILENT)
        assertNull(posted(33))
        assertEquals("Call recorded, but silent", posted(40)!!.title())
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    /** An earlier call's silent warning does not take a newer call's place
     *  at its id; a newer call's does. */
    @Test fun anEarlierSilentCallLeavesTheNewerOnesWarning() {
        val now = System.currentTimeMillis()
        told("20261121_101000_in.ogg", 40.0, at = now - 60_000, verdict = AudioCheck.Verdict.SILENT)
        told("20261121_100500_in.ogg", 30.0, at = now - 300_000, verdict = AudioCheck.Verdict.SILENT)
        assertTrue(posted(40)!!.text()!!, posted(40)!!.text()!!.startsWith("Incoming call, 40 s."))
        told("20261121_101500_in.ogg", 50.0, at = now - 30_000, verdict = AudioCheck.Verdict.SILENT)
        assertTrue(posted(40)!!.text()!!, posted(40)!!.text()!!.startsWith("Incoming call, 50 s."))
    }

    /** Undo on an older call, a newer silent call's warning at the id
     *  since: the newer warning stays. The older call was the last at its
     *  save, so only a look at Undo's time tells (1.14's review of round 2's
     *  fixes; round 2, B n3: Keep, before Undo, cancelled by id). Since
     *  1.19.1 the newer warning has taken the Moved notice's place, and Undo
     *  puts back nothing where that is gone; both guards taken out, it was
     *  replaced (planted). */
    @Test fun undoOnAnOlderSilentCallLeavesTheNewerCallsWarning() {
        val now = System.currentTimeMillis()
        listed("20261121_100500_in.ogg")
        told("20261121_100500_in.ogg", 30.0, at = now - 300_000, verdict = AudioCheck.Verdict.SILENT)
        val older = AfterCall.Call.from(shadowOf(posted(40)!!.button("Delete")).savedIntent)!!
        val moved = deleted(older)
        told("20261121_101000_in.ogg", 40.0, at = now - 60_000, verdict = AudioCheck.Verdict.SILENT)
        AfterCall.undo(context, older, moved)
        assertTrue(posted(40)!!.text()!!, posted(40)!!.text()!!.startsWith("Incoming call, 40 s."))
    }

    /** The same for the everyday notice: Undo on an older call leaves the
     *  newer call's notice that took its place. */
    @Test fun undoOnAnOlderCallLeavesTheNewerCallsNotice() {
        val now = System.currentTimeMillis()
        listed("20261121_100500_in.ogg")
        told("20261121_100500_in.ogg", 30.0, at = now - 300_000, verdict = AudioCheck.Verdict.FINE)
        val older = AfterCall.Call.from(shadowOf(posted(33)!!.button("Delete")).savedIntent)!!
        val moved = deleted(older)
        told("20261121_101000_in.ogg", 40.0, at = now - 60_000, verdict = AudioCheck.Verdict.FINE)
        AfterCall.undo(context, older, moved)
        assertEquals("Recorded, 40 s", posted(33)!!.text())
    }

    /** Two calls that stopped early, the older collected after the newer
     *  was told: the newer call's notice stays at the early id - neither the
     *  older's early notice at its save nor its own notice takes it (1.14's
     *  review of round 2's fixes). */
    @Test fun anEarlierCallThatStoppedEarlyLeavesTheNewerOnesNotice() {
        val now = System.currentTimeMillis()
        StoppedEarly.tell(context, StoppedEarly.Early(now - 60_000, 12_000, now - 5_000), now, "20261121_101000_in.ogg")
        StoppedEarly.tell(context, StoppedEarly.Early(now - 600_000, 30_000, now - 500_000), now, "20261121_100500_in.ogg")
        told("20261121_100500_in.ogg", 30.0, at = now - 600_000, missedMs = 30_000)
        val n = posted(37)!!
        assertTrue(n.text()!!, n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString().contains("about 12 s"))
    }

    /** A newer call is read from every after-call notice: an early one at
     *  its id says one too. */
    @Test fun aNewerCallsEarlyNoticeCountsAsShown() {
        val now = System.currentTimeMillis()
        com.jemcik.jemrec.recordings.StoppedEarly.tell(
            context, com.jemcik.jemrec.recordings.StoppedEarly.Early(now - 60_000, 12_000, now - 5_000), now, "newer.ogg",
        )
        told("20261121_100500_in.ogg", 30.0, at = now - 300_000, verdict = AudioCheck.Verdict.FINE)
        assertNull(posted(33))
        assertNotNull(posted(37))
    }

    /** The date set back an hour between two calls - a phone booted with a
     *  wrong date, then set by the network: the newer call begins, on the
     *  wall clock, before the older did, and is still the newer (1.14's
     *  review round 1, B #5). The date set back is the clock since boot run
     *  on with the wall clock still, as AfterCall reads the two (Robolectric
     *  moves only the first): an hour on, the newer call began 90 s ago on
     *  the wall clock, before the older call's 60 s, and is saved now. */
    @Test fun aClockSetBackAnHourLeavesTheNewerCallNewer() {
        val now = System.currentTimeMillis()
        shownAt(now - 60_000)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofHours(1))
        told("20261121_100500_in.ogg", 30.0, at = now - 90_000, verdict = AudioCheck.Verdict.FINE)
        assertEquals("Recorded, 30 s", posted(33)!!.text())
    }

    /** The same for a set-back shorter than the time since the older call:
     *  "a notice dated after now", round 1's rule, missed it (round 2, B
     *  nit 4). */
    @Test fun aClockSetBackTwoMinutesLeavesTheNewerCallNewer() {
        val now = System.currentTimeMillis()
        shownAt(now - 60_000)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(2))
        // Begun 30 s after the older call's notice went up, 90 s ago on the
        // wall clock: before the older call's 60 s.
        told("20261121_100500_in.ogg", 30.0, at = now - 90_000, verdict = AudioCheck.Verdict.FINE)
        assertEquals("Recorded, 30 s", posted(33)!!.text())
    }

    /** A call whose joined second part stopped early: its own early notice,
     *  tagged with that part's later start, does not make it an earlier
     *  call - the older call's everyday notice goes, one notice for the last
     *  call (1.14's review round 2, B L3). */
    @Test fun aCallsOwnEarlyNoticeIsNotANewerCall() {
        val now = System.currentTimeMillis()
        shownAt(now - 600_000)
        fun part(name: String, at: Long, missed: Long? = null) = com.jemcik.jemrec.recordings.RecordingSaver.Outcome.Saved(
            name = name, seconds = 40.0, uri = Uri.parse("content://media/external/audio/media/${name.hashCode()}"),
            filePath = null, incoming = true, startMillis = at, earlyMissedMs = missed,
        )
        val first = part("20261121_100000_in.ogg", now - 300_000)
        val second = part("20261121_100140_in.ogg", now - 200_000, missed = 12_000)
        com.jemcik.jemrec.recordings.StoppedEarly.tell(
            context, com.jemcik.jemrec.recordings.StoppedEarly.Early(second.startMillis, 12_000, now - 140_000), now, second.name,
        )
        com.jemcik.jemrec.recordings.Waveforms.override = { emptyList() }
        AudioCheck.override = { AudioCheck.Verdict.FINE }
        try {
            AfterCall.saved(context, second, true, second.startMillis, call = listOf(first, second))
        } finally {
            com.jemcik.jemrec.recordings.Waveforms.override = null
            AudioCheck.override = null
        }
        assertNull("the older call's notice", posted(33))
        assertNotNull(posted(37))
    }

    /** A recording saved long after its call is history - the list has it -
     *  unless it is silent: until 1.14 it was not checked, and a silent one
     *  never said. */
    @Test fun aLateRecordingIsToldOnlyIfSilent() {
        val hoursAgo = System.currentTimeMillis() - 2 * 60 * 60_000L
        told("20261121_080000_in.ogg", 30.0, at = hoursAgo, verdict = AudioCheck.Verdict.FINE)
        assertEquals(0, shadowOf(manager).allNotifications.size)
        told("20261121_080000_in.ogg", 30.0, at = hoursAgo, verdict = AudioCheck.Verdict.SILENT)
        assertEquals("Call recorded, but silent", posted(40)!!.title())
        assertNull(posted(33))
    }

    /** The silent warning names Phone calls in mono only where it is off,
     *  and only for a phone call: the setting is the call capture's, which
     *  a messenger call is not recorded by. */
    @Test fun theSilentWarningNamesMonoOnlyWhereItIsOff() {
        val plain = "Anna, 1:05. No sound came through. This happens on calls over Wi-Fi calling, " +
            "and on some phones always. Run the self-test to check this phone."
        AfterCall.show(context, call(name = "20261020_203501_in_viber.ogg", verdict = AudioCheck.Verdict.SILENT))
        // Nor Wi-Fi calling, which a messenger call never goes over.
        assertEquals("a messenger call", "Anna, 1:05. No sound came through. Run the self-test to check this phone.", posted(40)!!.text())
        com.jemcik.jemrec.recordings.MonoCallsSetting.set(context, true)
        // A later call: an earlier one leaves a newer one's warning (1.14).
        AfterCall.show(context, call(verdict = AudioCheck.Verdict.SILENT).copy(startMillis = start + 120_000))
        assertEquals("mono on", plain, posted(40)!!.text())
    }

    /** The early notice a save posts says whose it is, and goes with its
     *  recording - trashed by the short-call rule, say (1.4's review round
     *  3, #3) - not with another's. */
    @Test fun theEarlyNoticeGoesWithItsRecording() {
        val now = System.currentTimeMillis()
        com.jemcik.jemrec.recordings.StoppedEarly.tell(
            context, com.jemcik.jemrec.recordings.StoppedEarly.Early(now - 60_000, 12_000, now - 5_000), now, "short.ogg",
        )
        assertNotNull(posted(37))
        Trash.left(context, "other.ogg")
        assertNotNull(posted(37))
        Trash.left(context, "short.ogg")
        assertNull(posted(37))
    }

    /** Two files saved together, call waiting under a revived recorder: each
     *  file's outcome its last call's (RecordingSaver.write). The notice
     *  tells the call it is about, not the other call's recording as a part
     *  of it (1.4's review round 1, #3); the other, an earlier call, is told
     *  only if silent. */
    private fun twoCallsSavedTogether(heldVerdict: AudioCheck.Verdict): Pair<Uri, String> {
        val now = System.currentTimeMillis()
        fun saved(name: String, seconds: Double, at: Long, call: Long) = com.jemcik.jemrec.recordings.RecordingSaver.Outcome.Saved(
            name = name, seconds = seconds, uri = Uri.parse("content://media/external/audio/media/${name.hashCode()}"),
            filePath = null, incoming = true, startMillis = at, part = true, call = call,
        )
        val held = saved("20261119_134256_in.ogg", 35.6, now - 150_000, call = now - 160_000)
        val answered = saved("20261119_134345_in.ogg", 73.8, now - 150_000 + 48_400, call = now - 100_000)
        com.jemcik.jemrec.recordings.Waveforms.override = { emptyList() }
        AudioCheck.override = { if (it == held.uri) heldVerdict else AudioCheck.Verdict.FINE }
        try {
            kotlinx.coroutines.runBlocking {
                AfterSave.reactToCall(
                    context,
                    listOf(Triple("jemrec_rec_1_in.dat", true, held), Triple("jemrec_rec_2_joined_in.dat", true, answered)),
                    own = "jemrec_rec_2_joined_in.dat", AfterSave.Collector.HANG_UP, {},
                )
            }
        } finally {
            com.jemcik.jemrec.recordings.Waveforms.override = null
            AudioCheck.override = null
        }
        return held.uri to answered.name
    }

    @Test fun anotherCallsRecordingIsNotAPartOfThisOnes() {
        val (_, answered) = twoCallsSavedTogether(AudioCheck.Verdict.FINE)
        val n = posted(33)!!
        assertEquals("Recorded, 1:13", n.text())
        assertEquals(answered, shadowOf(n.button("Play")).savedIntent.identifier)
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    @Test fun anotherCallsSilentRecordingIsToldAsAnEarlierCalls() {
        twoCallsSavedTogether(AudioCheck.Verdict.SILENT)
        assertEquals("Recorded, 1:13", posted(33)!!.text())
        val n = posted(40)!!
        assertEquals("Call recorded, but silent", n.title())
        assertTrue(n.text()!!, n.text()!!.startsWith("Incoming call, 35 s. No sound came through."))
    }

    /** The call's reaction hands every saved part to the one notice: told by
     *  the longest alone, the Honor said "Recorded, 1:13" of a 1:50 call in
     *  two (2026-11-19). */
    @Test fun aCallsPartsSavedTogetherAreToldInOneNotice() {
        val now = System.currentTimeMillis()
        fun saved(name: String, seconds: Double, at: Long) = com.jemcik.jemrec.recordings.RecordingSaver.Outcome.Saved(
            name = name, seconds = seconds, uri = Uri.parse("content://media/external/audio/media/${name.hashCode()}"),
            filePath = null, incoming = true, startMillis = at, part = true,
        )
        val first = saved("20261119_134256_in.ogg", 35.6, now - 150_000)
        val joined = saved("20261119_134345_in.ogg", 73.8, now - 150_000 + 48_400)
        com.jemcik.jemrec.recordings.Waveforms.override = { emptyList() }
        try {
            kotlinx.coroutines.runBlocking {
                AfterSave.reactToCall(
                    context,
                    listOf(Triple("jemrec_rec_1_in.dat", true, first), Triple("jemrec_rec_2_joined_in.dat", true, joined)),
                    own = "jemrec_rec_2_joined_in.dat", AfterSave.Collector.HANG_UP, {},
                )
            }
        } finally {
            com.jemcik.jemrec.recordings.Waveforms.override = null
        }
        val n = posted(33)!!
        assertEquals("Recorded in 2 parts, 1:49; about 13 s between them not recorded", n.text())
        assertEquals(first.name, shadowOf(n.button("Play")).savedIntent.identifier)
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    @Test fun theChannelsAreQuietLoudAndNews() {
        manager.createNotificationChannel(NotificationChannel("jemrec.aftercall.v1", "old", NotificationManager.IMPORTANCE_LOW))
        AfterCall.ensureChannels(context)
        val everyday = manager.getNotificationChannel("jemrec.aftercall.v2")!!
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, everyday.importance)
        assertNull(everyday.sound)
        assertFalse(everyday.shouldVibrate())
        assertFalse(everyday.canShowBadge())
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, manager.getNotificationChannel("jemrec.messages.v2")!!.importance)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, manager.getNotificationChannel(AfterCall.PROBLEM_CHANNEL_ID)!!.importance)
        assertNull("v1 was LOW, and is gone", manager.getNotificationChannel("jemrec.aftercall.v1"))
    }
}
