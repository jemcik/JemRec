package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.capture.FakeRecorder
import com.jemcik.jemrec.capture.TestPhone
import com.jemcik.jemrec.capture.TestPhone.DEV
import com.jemcik.jemrec.capture.TestPhone.USB
import com.jemcik.jemrec.capture.TestPhone.WIFI
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.system.GlobalSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Turn all debugging off, and On after it, with a recorder that answers
 * (FakeRecorder): what the app does with each of the recorder's replies to
 * its off (DebugSwitchesOff.switchOff, switchBackOn, finishOffLeftUndone).
 * DebugSwitchesOffStateTest has no recorder at all.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class DebugSwitchesOffRecorderTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var recorder: FakeRecorder

    @Before fun aRecorderUpWithJemRecGoingOffWithAllDebugging() {
        TestPhone.switchesOn(context)
        DebugSwitchesOff.forget(context)
        RecorderSwitch.set(context, true)
        TestPhone.clearReviveLog(context)
        recorder = FakeRecorder(context)
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
    }

    /** Threads that write as the recorder would, a moment after it replies:
     *  started before its line, and waited for before the test ends, so a
     *  write meant for this test never lands in the next one's settings. */
    private val helpers = CopyOnWriteArrayList<Thread>()

    @After fun gone() {
        helpers.forEach { it.join(12_000) }
        recorder.close()
        GlobalSettings.actAsHidden = false
        GlobalSettings.actAsWirelessHidden = false
        Prefs.of(context).edit().remove(GlobalSettings.KEY_USER_SAYS_ON).commit()
    }

    /** A phone that hides USB debugging and Developer options from apps
     *  before Android 17, whose user has said Developer options are on
     *  (#208): both read UNKNOWN, as on an Android 17 Pixel. */
    private fun hidesThem() {
        GlobalSettings.actAsHidden = true
        Setup.confirmDeveloperOptions(context)
        assertEquals(GlobalSettings.Reading.UNKNOWN, GlobalSettings.read(context, USB))
    }

    /** Android 17 QPR2, which hides Wireless debugging too (#244): the
     *  recorder, the shell, reads it, and answers [reply] to its off. */
    private fun hidesWireless(reply: String?) {
        GlobalSettings.actAsWirelessHidden = true
        if (reply != null) recorder.replies["I"] = reply
        recorder.replies["O"] = "OFF CANCELLED"
        recorder.stall = { key ->
            if (key == "I" && reply == "WIRELESS off") TestPhone.put(context, WIFI, 0)
        }
    }

    private fun wirelessRecorded() = DebugSwitch.WIRELESS_DEBUGGING in DebugSwitchesOff.switchedOff(context)

    /** On where it was on, and only there: the recorder says which. Taken
     *  for on whenever hidden, On would switch on for good a Wireless
     *  debugging that was off - and JemRec keeps it off between starts. */
    @Test fun aHiddenWirelessDebuggingIsRecordedOnlyWhereTheRecorderFoundItOn() = runBlocking {
        hidesWireless("WIRELESS off")
        DebugSwitchesOff.switchOff(context)
        assertEquals("I", heard().first().first)
        assertTrue(wirelessRecorded())
        assertEquals(0, get(WIFI))
    }

    @Test fun aHiddenWirelessDebuggingFoundOffIsNotPutBackOn() = runBlocking {
        TestPhone.put(context, WIFI, 0)
        hidesWireless("WIRELESS already-off")
        DebugSwitchesOff.switchOff(context)
        assertFalse(wirelessRecorded())

        DebugSwitchesOff.switchBackOn(context)
        assertEquals(0, get(WIFI))
        assertEquals(1, get(DEV))
    }

    /** The recorder could not write it, and says it is on: the app does. */
    @Test fun aHiddenWirelessDebuggingTheRecorderCouldNotSwitchOffIsWrittenByTheApp() = runBlocking {
        hidesWireless("WIRELESS refused")
        DebugSwitchesOff.switchOff(context)
        assertTrue(wirelessRecorded())
        assertEquals(0, get(WIFI))
    }

    /** No answer: off all the same, and not recorded - was it on is not
     *  known. */
    @Test fun aHiddenWirelessDebuggingNoOneCouldReadGoesOffAndIsNotRecorded() = runBlocking {
        for (reply in listOf(null, "WIRELESS usb-off", "WIRELESS unread")) {
            TestPhone.put(context, WIFI, 1)
            hidesWireless(reply)
            DebugSwitchesOff.switchOff(context)
            assertFalse("$reply", wirelessRecorded())
            assertEquals("$reply", 0, get(WIFI))
        }
    }

    /** JemRec's own is never recorded, hidden or not (toRecord). */
    @Test fun aHiddenWirelessDebuggingOfJemRecsIsNotRecorded() = runBlocking {
        NetworkRevive.noteJemRecs(context)
        hidesWireless("WIRELESS off")
        DebugSwitchesOff.switchOff(context)
        assertFalse(wirelessRecorded())
        assertEquals(0, get(WIFI))
    }

    /** Hide Developer options, and a start while off: the user's found on
     *  goes off and is recorded, one that is off is not. */
    @Test fun aHiddenWirelessDebuggingFoundOnAfterAStartWhileOffIsRecorded() = runBlocking {
        DebugSwitchesOff.setMode(context, OffMode.HIDE_DEVELOPER_OPTIONS)
        TestPhone.put(context, WIFI, 0)
        hidesWireless("WIRELESS already-off")
        DebugSwitchesOff.switchOff(context)
        DebugSwitchesOff.afterRecorderStarted(context)
        assertFalse(wirelessRecorded())

        TestPhone.put(context, WIFI, 1)
        hidesWireless("WIRELESS off")
        DebugSwitchesOff.afterRecorderStarted(context)
        assertTrue(wirelessRecorded())
        assertEquals(0, get(WIFI))
    }

    /** Developer options hidden from the app and set to [value]; the
     *  recorder answers [reply] when asked for them. */
    private fun hidesDeveloperOptions(value: Int, reply: String?) {
        hidesThem()
        TestPhone.put(context, DEV, value)
        recorder.replies.remove("d")
        if (reply != null) recorder.replies["d"] = reply
        recorder.replies["O"] = "OFF CANCELLED"
    }

    private fun developerRecorded() = DebugSwitch.DEVELOPER_OPTIONS in DebugSwitchesOff.switchedOff(context)
    private fun asked() = recorder.heard.count { it.key == "d" }

    /** Discussion #74: left off by the user, they came on with JemRec. With
     *  both choices that switch them off. */
    @Test fun hiddenDeveloperOptionsLeftOffStayOffAfterOn() = runBlocking {
        for (mode in listOf(OffMode.HIDE_DEVELOPER_OPTIONS, OffMode.ALL_DEBUGGING_OFF)) {
            DebugSwitchesOff.setMode(context, mode)
            hidesDeveloperOptions(0, "DEVOPTIONS off")
            DebugSwitchesOff.switchOff(context)
            assertFalse("$mode", developerRecorded())
            assertEquals("$mode", mode == OffMode.ALL_DEBUGGING_OFF, DebugSwitchesOff.recorderGone(context))
            DebugSwitchesOff.switchBackOn(context)
            assertEquals("$mode", 0, get(DEV))
        }
        // Start fresh too: they were not JemRec's to put back.
        DebugSwitchesOff.switchOff(context)
        DebugSwitchesOff.forget(context)
        assertEquals(0, get(DEV))
    }

    /** On, or not known - an older recorder hangs up, one cannot read them:
     *  switched off, and put back. */
    @Test fun hiddenDeveloperOptionsOnOrNotKnownComeBackWithOn() = runBlocking {
        for (reply in listOf("DEVOPTIONS on", "DEVOPTIONS unread", null)) {
            hidesDeveloperOptions(1, reply)
            DebugSwitchesOff.switchOff(context)
            assertTrue("$reply", developerRecorded())
            assertEquals("$reply", 0, get(DEV))
            DebugSwitchesOff.switchBackOn(context)
            assertEquals("$reply", 1, get(DEV))
        }
    }

    /** An Off over an Off: "off" now is the first one's doing. */
    @Test fun aSecondOffKeepsTheFirstsRecordOfDeveloperOptions() = runBlocking {
        hidesDeveloperOptions(1, "DEVOPTIONS on")
        DebugSwitchesOff.switchOff(context)
        recorder.replies["d"] = "DEVOPTIONS off"
        DebugSwitchesOff.switchOff(context)
        assertEquals(1, asked())
        DebugSwitchesOff.switchBackOn(context)
        assertEquals(1, get(DEV))
    }

    /** An Off over an Off that found them off and sent the recorder away -
     *  an On in between dropped, both tapped fast: nobody left to ask, and
     *  the first Off's word stands. */
    @Test fun aSecondOffWithTheRecorderGoneLeavesDeveloperOptionsLeftOff() = runBlocking {
        hidesDeveloperOptions(0, "DEVOPTIONS off")
        DebugSwitchesOff.switchOff(context)
        recorder.close()
        DebugSwitchesOff.switchOff(context)
        assertFalse(developerRecorded())
        DebugSwitchesOff.switchBackOn(context)
        assertEquals(0, get(DEV))
    }

    /** An On that could not start the recorder - no Wi-Fi - and an Off
     *  again, with nobody left to ask: what the recorder said at the first
     *  Off still holds. In 1.29.4 they were taken for on there, and came on
     *  with the next On. */
    @Test fun anOnThatCouldNotStartTheRecorderLeavesDeveloperOptionsLeftOff() = runBlocking {
        hidesDeveloperOptions(0, "DEVOPTIONS off")
        DebugSwitchesOff.switchOff(context)
        recorder.close()
        repeat(2) {
            DebugSwitchesOff.switchBackOn(context)
            assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
            DebugSwitchesOff.switchOff(context)
            assertFalse("off $it", developerRecorded())
        }
        DebugSwitchesOff.switchBackOn(context)
        assertEquals(0, get(DEV))
    }

    /** The same after an Off of 1.29.4's, which noted it in its record alone:
     *  an Off over that one, by the record, is the last word from then on. */
    @Test fun anOffOverOneOfAnOlderVersionsKeepsItsWord() = runBlocking {
        hidesDeveloperOptions(0, "DEVOPTIONS off")
        DebugSwitchesOff.switchOff(context)
        Prefs.of(context).edit().remove("developer_options_left_off").commit()
        recorder.close()
        DebugSwitchesOff.switchOff(context)
        DebugSwitchesOff.switchBackOn(context)
        DebugSwitchesOff.switchOff(context)
        assertFalse(developerRecorded())
        DebugSwitchesOff.switchBackOn(context)
        assertEquals(0, get(DEV))
    }

    /** Only while that is the last word: found on since, they are JemRec's
     *  to put back again, recorder or none - and Start fresh forgets it, as
     *  a new pairing does. */
    @Test fun developerOptionsFoundOnSinceComeBackWithNobodyToAsk() = runBlocking {
        for (known in listOf("the recorder", "the app", "Start fresh", "a new pairing")) {
            hidesDeveloperOptions(0, "DEVOPTIONS off")
            DebugSwitchesOff.switchOff(context)
            DebugSwitchesOff.switchBackOn(context)

            TestPhone.put(context, DEV, 1)
            when (known) {
                "the recorder" -> recorder.replies["d"] = "DEVOPTIONS on"
                "the app" -> GlobalSettings.actAsHidden = false
                // For which they had to be on.
                "a new pairing" -> Setup.markPaired(context)
                else -> {
                    DebugSwitchesOff.forget(context)
                    DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
                }
            }
            if (known == "the recorder" || known == "the app") {
                DebugSwitchesOff.switchOff(context)
                DebugSwitchesOff.switchBackOn(context)
                assertEquals(known, 1, get(DEV))
            }

            hidesDeveloperOptions(1, null)
            DebugSwitchesOff.switchOff(context)
            assertTrue(known, developerRecorded())
            DebugSwitchesOff.switchBackOn(context)
            assertEquals(known, 1, get(DEV))
        }
    }

    /** Switched on by hand while JemRec is off, then an Off over that Off,
     *  with nobody to ask: they go off, or the bank would not open. Not
     *  known to have been on, they are not put back. */
    @Test fun aSecondOffHidesDeveloperOptionsSwitchedOnMeanwhile() = runBlocking {
        hidesDeveloperOptions(0, "DEVOPTIONS off")
        DebugSwitchesOff.switchOff(context)
        recorder.close()
        TestPhone.put(context, DEV, 1)
        DebugSwitchesOff.switchOff(context)
        assertEquals(0, get(DEV))
        assertFalse(developerRecorded())
    }

    /** An On tapped while the recorder is asked: it is not told to go, and
     *  the On puts back what was switched off. */
    @Test fun anOnWhileTheRecorderIsAskedKeepsTheRecorder() = runBlocking {
        hidesDeveloperOptions(1, "DEVOPTIONS on")
        recorder.stall = { key -> if (key == "d") RecorderSwitch.set(context, true) }
        DebugSwitchesOff.switchOff(context)
        assertTrue(heard().toString(), recorder.heard.none { it.key == "O" })
        assertEquals(1, get(USB))
        DebugSwitchesOff.switchBackOn(context)
        assertEquals(1, get(DEV))
        assertFalse(pending())
        assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
    }

    /** Killed while it asks: recorded as on by then, and the off of all
     *  debugging pending, for the next look to finish. */
    @Test fun askedForDeveloperOptionsTheOffIsRecordedAndPendingAlready() = runBlocking {
        hidesDeveloperOptions(0, "DEVOPTIONS off")
        var seen: Pair<Boolean, Boolean>? = null
        recorder.stall = { key -> if (key == "d") seen = developerRecorded() to pending() }
        DebugSwitchesOff.switchOff(context)
        assertEquals(true to true, seen)
    }

    /** Read by the app itself, on or off: the recorder is not asked. */
    @Test fun developerOptionsTheAppCanReadAreNotAskedFor() = runBlocking {
        recorder.replies["O"] = "OFF CANCELLED"
        for (value in listOf(1, 0)) {
            TestPhone.put(context, DEV, value)
            DebugSwitchesOff.switchOff(context)
            DebugSwitchesOff.switchBackOn(context)
            assertEquals(value, get(DEV))
        }
        assertEquals(0, asked())
    }

    private fun pending() = Prefs.of(context).getBoolean("debug_off_pending", false)
    private fun heard() = recorder.heard.map { it.key to it.payload.toList() }
    private fun get(name: String) = TestPhone.get(context, name)

    /** The recorder writes both switches off, as it does at OFF NOW. They
     *  are written here as it replies, before its line, so they have landed
     *  when the app looks: the recorder writes them just after it, and
     *  written after the line, they could land before the app's look or
     *  after it. After it is offNowWaitsForTheSwitchesTheRecorderIsWriting.
     *  The recorder then goes, its write having stopped adbd; here it stays
     *  up until the test ends, so a ping the app had no need to send is
     *  heard - closed at once, it went to a port no one answered. */
    private fun goesOffAtOnce() {
        recorder.stall = { key ->
            if (key == "O") {
                TestPhone.put(context, WIFI, 0)
                TestPhone.put(context, USB, 0)
            }
        }
    }

    @Test fun offNowTheRecorderSwitchesThemOffAndGoes() = runBlocking {
        recorder.replies["O"] = "OFF NOW"
        goesOffAtOnce()
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.switchOff(context)

        // Asked to go (1), and nothing after: seen off at once, the app does
        // not ask whether it is still there. Developer options by the app,
        // the other two by the recorder; nothing is left pending.
        assertEquals(listOf("O" to listOf<Byte>(1)), heard())
        assertEquals(listOf(DEV, WIFI, USB), writes.seen())
        assertFalse(pending())
        assertEquals(listOf("debugging off: the recorder says OFF NOW"), TestPhone.reviveLog(context))
        assertEquals(DebugSwitch.entries.toSet(), DebugSwitchesOff.switchedOff(context))
        writes.close()
    }

    /** OFF NOW, and the switches still on when the app looks - the recorder
     *  writes them just after it replies: the app waits while the recorder
     *  answers, and once they have landed nothing is left pending, and the
     *  recorder is not asked again. */
    @Test fun offNowWaitsForTheSwitchesTheRecorderIsWriting() = runBlocking {
        recorder.replies["O"] = "OFF NOW"
        // Written once the app has looked, found them on, and asked whether
        // the recorder is still there; then it goes. Never asked, it writes
        // nothing and ends: the test has failed.
        recorder.stall = { key ->
            if (key == "O") {
                helpers += thread(isDaemon = true) {
                    val deadline = System.nanoTime() + 10_000_000_000L
                    while (recorder.heard.none { it.key == "P" }) {
                        if (System.nanoTime() > deadline) return@thread
                        Thread.sleep(10)
                    }
                    TestPhone.put(context, WIFI, 0)
                    TestPhone.put(context, USB, 0)
                    recorder.close()
                }
            }
        }
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.switchOff(context)

        assertEquals("O" to listOf<Byte>(1), heard().first())
        assertTrue(heard().toString(), heard().size > 1 && heard().drop(1).all { it.first == "P" })
        assertEquals(listOf(DEV, WIFI, USB), writes.seen())
        assertFalse(pending())
        assertEquals(listOf("debugging off: the recorder says OFF NOW"), TestPhone.reviveLog(context))
        assertEquals(DebugSwitch.entries.toSet(), DebugSwitchesOff.switchedOff(context))
        writes.close()
    }

    @Test fun offAfterCallLeavesTheSwitchesToTheRecorder() = runBlocking {
        recorder.replies["O"] = "OFF AFTER CALL"
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.switchOff(context)

        // Only Developer options now; the recorder writes the rest after the
        // call, and an off it never finishes is the app's (pending).
        assertEquals(listOf(DEV), writes.seen())
        assertEquals(listOf(1, 1), listOf(get(WIFI), get(USB)))
        assertTrue(pending())
        assertEquals(listOf("debugging off: the recorder says OFF AFTER CALL"), TestPhone.reviveLog(context))
        writes.close()
    }

    @Test fun anyOtherOffReplyIsAnAnswerThatLeavesThemAsTheyAre() = runBlocking {
        recorder.replies["O"] = "OFF CANCELLED"
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.switchOff(context)

        // An answer, so the app does not write them itself; not one that says
        // the recorder will, so nothing is pending either.
        assertEquals(listOf(DEV), writes.seen())
        assertFalse(pending())
        assertEquals(listOf("debugging off: the recorder says OFF CANCELLED"), TestPhone.reviveLog(context))
        writes.close()
    }

    @Test fun aReplyThatIsNotAnOffIsNoAnswer() = runBlocking {
        recorder.replies["O"] = "BUSY"
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.switchOff(context)

        // As with no recorder: the app writes Wireless, then USB debugging.
        assertEquals(listOf(DEV, WIFI, USB), writes.seen())
        assertFalse(pending())
        assertEquals(listOf("debugging off: the recorder says nothing"), TestPhone.reviveLog(context))
        writes.close()
    }

    @Test fun aRecorderThatHangsUpOnTheOffIsNoAnswer() = runBlocking {
        // One from before the command hangs up on it.
        val writes = TestPhone.Writes(context)
        DebugSwitchesOff.switchOff(context)
        assertEquals(listOf(DEV, WIFI, USB), writes.seen())
        assertEquals(listOf("debugging off: the recorder says nothing"), TestPhone.reviveLog(context))
        writes.close()
    }

    /** An On tapped while the recorder is asked to go, which gives no
     *  answer: the app writes nothing, so USB debugging never goes off and
     *  takes the recorder with it. */
    @Test fun anOnWhileTheRecorderIsAskedToGoLeavesDebuggingOn() = runBlocking {
        // Hangs up, as aRecorderThatHangsUpOnTheOffIsNoAnswer's.
        recorder.stall = { key -> if (key == "O") RecorderSwitch.set(context, true) }
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.switchOff(context)

        assertEquals(listOf(DEV), writes.seen())
        writes.close()
        assertEquals(1, get(USB))
        assertEquals(
            listOf("debugging off: the recorder says nothing", "debugging off: JemRec is on again, so the app does not write it"),
            TestPhone.reviveLog(context),
        )
        // The On waiting behind it puts back what is recorded.
        DebugSwitchesOff.switchBackOn(context)
        assertEquals(listOf(1, 1, 1), listOf(get(DEV), get(WIFI), get(USB)))
        assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
        assertFalse(pending())
    }

    @Test fun onCallsOffAnOffStillWaitingThenPutsThemBack() = runBlocking {
        recorder.replies["O"] = "OFF AFTER CALL"
        DebugSwitchesOff.switchOff(context)
        recorder.replies["O"] = "OFF CANCELLED"
        recorder.heard.clear()
        TestPhone.clearReviveLog(context)
        RecorderSwitch.set(context, true)
        // The recorder never wrote them: the call is still up.
        assertEquals(listOf(0, 1, 1), listOf(get(DEV), get(WIFI), get(USB)))
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.switchBackOn(context)

        assertEquals(listOf("O" to listOf<Byte>(0)), heard())
        // USB and Wireless debugging were never off: written, they change
        // nothing an observer sees; Developer options comes back.
        assertEquals(listOf(DEV), writes.seen())
        assertEquals(1, get(DEV))
        assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
        assertFalse(pending())
        assertEquals(
            listOf("debugging back on: USB_DEBUGGING, WIRELESS_DEBUGGING, DEVELOPER_OPTIONS (the recorder said OFF CANCELLED)"),
            TestPhone.reviveLog(context),
        )
        writes.close()
    }

    @Test fun onTooLateWaitsForTheRecorderToBeGone() = runBlocking {
        recorder.replies["O"] = "OFF AFTER CALL"
        DebugSwitchesOff.switchOff(context)
        RecorderSwitch.set(context, true)
        // The call ended and the recorder is writing them off as On comes:
        // it says so, and goes a second and a half later.
        recorder.replies["O"] = "OFF TOO LATE"
        recorder.stall = { key ->
            if (key == "O") {
                helpers += thread(isDaemon = true) {
                    Thread.sleep(1_500)
                    TestPhone.put(context, WIFI, 0)
                    TestPhone.put(context, USB, 0)
                    recorder.close()
                }
            }
        }
        val from = System.nanoTime()

        DebugSwitchesOff.switchBackOn(context)

        // Its writes landed first, and On's after them: the switches end on.
        assertTrue((System.nanoTime() - from) / 1_000_000 >= 1_500)
        assertFalse(recorder.isOpen)
        assertEquals(listOf(1, 1, 1), listOf(get(USB), get(WIFI), get(DEV)))
        assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
    }

    /** Where USB debugging may be hidden, whether the recorder's writes
     *  landed cannot be read: the app waits for the recorder to go, then
     *  writes them itself, and nothing is left pending. Before the user's
     *  word made it UNKNOWN on such a phone, its hidden 0 read as off at
     *  once, and the off was called done with the recorder still up. */
    @Test fun offNowWherePhoneHidesUsbDebuggingWaitsForTheRecorderToGo() = runBlocking {
        hidesThem()
        recorder.replies["O"] = "OFF NOW"
        // The recorder goes once the app has asked whether it is still
        // there; it writes nothing the app could see.
        recorder.stall = { key ->
            if (key == "O") {
                helpers += thread(isDaemon = true) {
                    val deadline = System.nanoTime() + 10_000_000_000L
                    while (recorder.heard.none { it.key == "P" }) {
                        if (System.nanoTime() > deadline) return@thread
                        Thread.sleep(10)
                    }
                    recorder.close()
                }
            }
        }

        DebugSwitchesOff.switchOff(context)

        // Asked for Developer options first, and hangs up: an older one.
        assertEquals(listOf("d" to emptyList(), "O" to listOf<Byte>(1)), heard().take(2))
        assertTrue(heard().toString(), heard().size > 2 && heard().drop(2).all { it.first == "P" })
        assertFalse(pending())
        assertEquals(listOf(0, 0, 0), listOf(get(DEV), get(WIFI), get(USB)))
    }

    /** The same, with the recorder never seen to go within the wait: nothing
     *  is written under it - its own writes may yet land - and the note stays
     *  for the next look, which asks it again. */
    @Test fun offNowWherePhoneHidesUsbDebuggingAndTheRecorderStaysKeepsTheNote() = runBlocking {
        hidesThem()
        recorder.replies["O"] = "OFF NOW"
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.switchOff(context)

        assertEquals(listOf("d" to emptyList(), "O" to listOf<Byte>(1)), heard().take(2))
        assertTrue(pending())
        assertEquals(listOf(DEV), writes.seen())
        assertEquals(listOf(1, 1), listOf(get(WIFI), get(USB)))
        assertEquals(
            listOf(
                "debugging off: Developer options cannot be read; the recorder says nothing; taken for on",
                "debugging off: the recorder says OFF NOW",
                "debugging off: the recorder was not seen to go within the wait, and USB debugging cannot be read; the note stays",
            ),
            TestPhone.reviveLog(context),
        )
        writes.close()
    }

    /** And an off the recorder is to finish after a call is asked again, as
     *  where USB debugging reads on: a recorder waiting out the call says so
     *  again, and keeps it. Before 1.18.4 it was left alone, not asked. */
    @Test fun anOffLeftUndoneWherePhoneHidesUsbDebuggingIsAskedAgain() = runBlocking {
        hidesThem()
        recorder.replies["O"] = "OFF AFTER CALL"
        DebugSwitchesOff.switchOff(context)
        assertTrue(pending())
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.finishOffLeftUndone(context)

        assertEquals(listOf(listOf<Byte>(1), listOf<Byte>(1)), recorder.heard.filter { it.key == "O" }.map { it.payload.toList() })
        assertTrue(pending())
        assertEquals(emptyList<String>(), writes.seen())
        assertEquals(listOf(1, 1), listOf(get(WIFI), get(USB)))
        writes.close()
    }

    /** A look that finds the recorder up where USB debugging cannot be read,
     *  and it goes now: Off was cut short before it heard, or the look came
     *  as it was writing (it answers OFF NOW even then). The look waits for
     *  it to be gone, as Off does, then writes the off too, and the note
     *  goes. */
    @Test fun anOffNowToALookWherePhoneHidesUsbDebuggingIsWaitedOutAndFinished() = runBlocking {
        hidesThem()
        recorder.replies["O"] = "OFF AFTER CALL"
        DebugSwitchesOff.switchOff(context)
        // The call is over: asked again, it goes, once the app has asked
        // whether it is still there - a second ping, the first being the
        // look's own; it writes nothing the app could see.
        recorder.replies["O"] = "OFF NOW"
        recorder.heard.clear()
        TestPhone.clearReviveLog(context)
        recorder.stall = { key ->
            if (key == "O") {
                helpers += thread(isDaemon = true) {
                    val deadline = System.nanoTime() + 10_000_000_000L
                    while (recorder.heard.count { it.key == "P" } < 2) {
                        if (System.nanoTime() > deadline) return@thread
                        Thread.sleep(10)
                    }
                    recorder.close()
                }
            }
        }
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.finishOffLeftUndone(context)

        assertEquals(listOf("P", "O"), heard().take(2).map { it.first })
        assertEquals(listOf<Byte>(1), heard()[1].second)
        assertTrue(heard().toString(), heard().drop(2).isNotEmpty() && heard().drop(2).all { it.first == "P" })
        assertFalse(pending())
        assertEquals(listOf(WIFI, USB), writes.seen())
        assertEquals(listOf(0, 0, 0), listOf(get(DEV), get(WIFI), get(USB)))
        assertEquals(
            listOf(
                "debugging off: asked the recorder again, it says OFF NOW",
                "debugging off: the recorder is gone, and USB debugging cannot be read; the app wrote the off too",
            ),
            TestPhone.reviveLog(context),
        )
        writes.close()
    }

    /** Still up when the wait is over: nothing is written under it - its own
     *  writes may yet land - and the note stays for the next look. */
    @Test fun aRecorderStillUpAfterItsOffNowKeepsTheNote() = runBlocking {
        hidesThem()
        recorder.replies["O"] = "OFF AFTER CALL"
        DebugSwitchesOff.switchOff(context)
        recorder.replies["O"] = "OFF NOW"
        TestPhone.clearReviveLog(context)
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.finishOffLeftUndone(context)

        assertTrue(pending())
        assertEquals(emptyList<String>(), writes.seen())
        assertEquals(listOf(1, 1), listOf(get(WIFI), get(USB)))
        assertEquals(
            listOf(
                "debugging off: asked the recorder again, it says OFF NOW",
                "debugging off: the recorder was not seen to go within the wait, and USB debugging cannot be read; the note stays",
            ),
            TestPhone.reviveLog(context),
        )
        writes.close()
    }

    /** No recorder where USB debugging cannot be read: the off is taken as
     *  done, and nothing is written. Here the phone hides a USB debugging
     *  that is on: the recorder died while it waited out the call (row 8 of
     *  1.18.4's plan) - left undone, the one cost - or the user switched it
     *  on themselves after the off landed (row 7) - theirs, and kept. */
    @Test fun noRecorderWherePhoneHidesUsbDebuggingTheNoteGoesAndNothingIsWritten() = runBlocking {
        hidesThem()
        recorder.replies["O"] = "OFF AFTER CALL"
        DebugSwitchesOff.switchOff(context)
        recorder.close()
        TestPhone.clearReviveLog(context)
        val writes = TestPhone.Writes(context)

        DebugSwitchesOff.finishOffLeftUndone(context)

        assertFalse(pending())
        assertEquals(emptyList<String>(), writes.seen())
        assertEquals(listOf(1, 1), listOf(get(WIFI), get(USB)))
        assertEquals(
            listOf("debugging off: USB debugging cannot be read and no recorder answers; the off is taken as done"),
            TestPhone.reviveLog(context),
        )
        writes.close()
    }

    /** An On tapped while a look asks whether the recorder is there: it is
     *  not told to go. */
    @Test fun anOnWhileALookFindsTheRecorderKeepsIt() = runBlocking {
        recorder.replies["O"] = "OFF AFTER CALL"
        DebugSwitchesOff.switchOff(context)
        val asked = recorder.heard.count { it.key == "O" }
        recorder.stall = { RecorderSwitch.set(context, true) }
        DebugSwitchesOff.finishOffLeftUndone(context)
        assertTrue("the look asked the recorder", RecorderSwitch.isOn(context))
        assertEquals(asked, recorder.heard.count { it.key == "O" })
    }

    @Test fun anOffLeftUndoneWaitsWhileTheRecorderAnswers() = runBlocking {
        recorder.replies["O"] = "OFF AFTER CALL"
        DebugSwitchesOff.switchOff(context)
        assertTrue(pending())
        val writes = TestPhone.Writes(context)

        // It may be waiting out the call still: left alone - asked again to
        // go (1), as it was first.
        DebugSwitchesOff.finishOffLeftUndone(context)
        assertEquals(listOf(listOf<Byte>(1), listOf<Byte>(1)), recorder.heard.filter { it.key == "O" }.map { it.payload.toList() })
        assertEquals(Admit.StandDown, RecorderLifecycle.admit(context, Trigger.REVIVE))

        assertEquals(emptyList<String>(), writes.seen())
        assertTrue(pending())
        assertEquals(listOf(1, 1), listOf(get(WIFI), get(USB)))
        writes.close()
    }
}
