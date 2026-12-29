package com.jemcik.jemrec.ui

import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import com.jemcik.jemrec.R
import com.jemcik.jemrec.setup.PairingNotification
import com.jemcik.jemrec.startCommand
import com.jemcik.jemrec.system.GlobalSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowService
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The pairing notification's service stopped by Android at its cap
 * (onTimeout) while a pairing runs: the card says what was cut short there,
 * and offers the code field again only where nothing is paired yet. One
 * text, "Paired! I could not connect in time ... it will say which switch to
 * turn on", was false while still pairing and in setup's last step.
 *
 * And which of the card's words Android is given, in what order: what the
 * foreground posts comes out of a queue, so a notify() right after it may be
 * shown first (PairingService.onStartCommand).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], shadows = [PairingServiceTest.Told::class])
// The test scheduler's clock (`currentTime`) is kotlinx-coroutines-test's
// experimental API.
@OptIn(ExperimentalCoroutinesApi::class)
class PairingServiceTest {

    /** What the service gives Android, in order: the words it goes in front
     *  with, and those on the card as it leaves. */
    @Implements(Service::class)
    class Told : ShadowService() {
        @Implementation(minSdk = Build.VERSION_CODES.Q)
        override fun startForeground(id: Int, notification: Notification, foregroundServiceType: Int) {
            if (refused) throw IllegalStateException("Service.startForeground() not allowed")
            if (dropped) return
            told += "front: ${described(notification)}"
            super.startForeground(id, notification, foregroundServiceType)
        }

        @Implementation(minSdk = Build.VERSION_CODES.N)
        override fun stopForeground(notificationBehavior: Int) {
            told += "leave: ${card()?.let(::described)}"
            super.stopForeground(notificationBehavior)
        }
    }

    private val app = RuntimeEnvironment.getApplication()

    @Before fun nothingTold() {
        told.clear()
        refused = false
        dropped = false
    }

    /** Steps that go through to [holdAt] and wait there for good. */
    private class Held(val holdAt: String) : PairingService.Steps {
        val reached = CountDownLatch(1)
        private val never = CompletableDeferred<Unit>()

        private suspend fun step(name: String) {
            if (name == holdAt) {
                reached.countDown()
                never.await()
            }
        }

        override suspend fun discover(app: Context): Int? = 37_000.also { step("discover") }
        override suspend fun pair(app: Context, port: Int, code: String): Boolean = true.also { step("pair") }
        override suspend fun connect(service: PairingService, app: Context, runStart: Long): Boolean = true.also { step("connect") }
        override suspend fun finish(app: Context): Boolean = true.also { step("finish") }
    }

    @After fun realSteps() {
        PairingService.steps = PairingService.RealSteps
    }

    /** A code typed into the card, as Android delivers it. */
    private fun typed(code: String) = Intent().also {
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(PairingNotification.KEY_CODE).build()),
            it,
            Bundle().apply { putCharSequence(PairingNotification.KEY_CODE, code) },
        )
    }

    /** The card's words after the cap at [step], and whether it takes a code. */
    private fun cappedAt(step: String): Pair<String, Boolean> {
        val held = Held(step)
        PairingService.steps = held
        val controller = Robolectric.buildService(PairingService::class.java, typed("123456")).create().startCommand(0, 1)
        assertTrue("the pairing reached $step", held.reached.await(5, TimeUnit.SECONDS))

        controller.get().onTimeout(1)
        // As Android ends the service after the cap: the run held in its
        // step is cancelled, and what its catch makes of that is on the card
        // too - "Something went wrong: Job was cancelled", before 1.0.
        val run = controller.get().run!!
        controller.destroy()
        runBlocking { withTimeout(5_000) { run.join() } }

        return words(card()!!) to takesACode(card()!!)
    }

    /** Anything but six digits, the code field left empty too: what was
     *  wrong, and the field again, are all the card is ever given - by the
     *  foreground itself, as it goes in front and as it leaves. */
    @Test fun aCodeThatIsNotSixDigitsIsAnsweredByTheForegroundsOwnPost() {
        for (code in listOf("12345", "1234567", "", "pin")) {
            told.clear()
            val controller = Robolectric.buildService(PairingService::class.java, typed(code)).create().startCommand(0, 1)
            assertEquals(code, listOf("front: $WRONG", "leave: $WRONG"), told)
            assertEquals(code, WRONG, described(card()!!))
            assertNull("nothing is paired", controller.get().run)
            assertTrue(shadowOf(controller.get()).isStoppedBySelf)
            controller.destroy()
        }
    }

    /** No code at all in the start: the same. */
    @Test fun aStartWithNoCodeIsAnsweredTheSame() {
        val controller = Robolectric.buildService(PairingService::class.java, Intent()).create().startCommand(0, 1)
        assertEquals(listOf("front: $WRONG", "leave: $WRONG"), told)
        controller.destroy()
    }

    /** The code field's button keeps the icon the deprecated int form made
     *  (AOSP), which 1.14 replaced. */
    @Test fun theCodeFieldKeepsItsIcon() {
        PairingNotification.show(app)
        val field = card()!!.actions.single { it.remoteInputs.orEmpty().isNotEmpty() }
        assertEquals(R.drawable.ic_notify_send, field.getIcon().resId)
        assertEquals("", field.getIcon().resPackage)
    }

    /** ...and with the foreground refused, or its post dropped without a
     *  word as under Battery Restricted, by the plain card. */
    @Test fun aWrongCodeIsAnsweredWithoutTheForeground() {
        for (silently in listOf(false, true)) {
            refused = !silently
            dropped = silently
            PairingNotification.dismiss(app)
            val controller = Robolectric.buildService(PairingService::class.java, typed("12345")).create().startCommand(0, 1)
            assertEquals(WRONG, described(card()!!))
            assertTrue(shadowOf(controller.get()).isStoppedBySelf)
            controller.destroy()
        }
    }

    /** A second code while the first is tried changes nothing on the card:
     *  not the words of the pairing under way, not a wrong code's either. */
    @Test fun aSecondCodeLeavesTheCardToThePairingUnderWay() {
        val held = Held("finish")
        PairingService.steps = held
        val controller = Robolectric.buildService(PairingService::class.java, typed("123456")).create().startCommand(0, 1)
        assertTrue(held.reached.await(5, TimeUnit.SECONDS))
        val first = controller.get().run
        val says = words(card()!!)
        assertEquals("Paired. Starting the recorder…", says)
        for (code in listOf("654321", "12")) {
            controller.startCommand(typed(code), 0, 2)
            assertEquals(code, says, described(card()!!))
            assertSame("one pairing", first, controller.get().run)
            assertFalse(shadowOf(controller.get()).isStoppedBySelf)
        }
        assertEquals(listOf("front: ${PairingService.PAIRING}", "front: $says", "front: $says"), told)
        controller.destroy()
        runBlocking { withTimeout(5_000) { first!!.join() } }
    }

    /** However a pairing fails, its words are on the card by the time the
     *  foreground is left, which may post the card once more. */
    @Test fun aFailedPairingsWordsAreOnTheCardBeforeTheForegroundIsLeft() {
        val failures = mapOf(
            "No pairing dialog found. Open it in Settings and tap Enter code again. [field]" to steps(port = null),
            "Pairing failed. Reopen the dialog for a fresh code and try again. [field]" to steps(pairs = false),
            timedOut(PairingService.Stage.CONNECTING) to steps(connects = false),
            "Paired, but the recorder did not start. Reopen JemRec - it will finish on its own." to steps(finishes = false),
        )
        for ((said, steps) in failures) {
            told.clear()
            PairingService.steps = steps
            val controller = Robolectric.buildService(PairingService::class.java, typed("123456")).create().startCommand(0, 1)
            runBlocking { withTimeout(5_000) { controller.get().run!!.join() } }
            assertEquals(listOf("front: ${PairingService.PAIRING}", "leave: $said"), told)
            assertEquals(said, described(card()!!))
            controller.destroy()
        }
    }

    private fun steps(port: Int? = 37_000, pairs: Boolean = true, connects: Boolean = true, finishes: Boolean = true) =
        object : PairingService.Steps {
            override suspend fun discover(app: Context): Int? = port
            override suspend fun pair(app: Context, port: Int, code: String): Boolean = pairs
            override suspend fun connect(service: PairingService, app: Context, runStart: Long): Boolean = connects
            override suspend fun finish(app: Context): Boolean = finishes
        }

    @Test fun cutShortPairingItSaysPairingDidNotFinish() {
        assertEquals(timedOut(PairingService.Stage.PAIRING) to true, cappedAt("pair"))
    }

    @Test fun cutShortConnectingItSaysItCouldNotConnect() {
        assertEquals(timedOut(PairingService.Stage.CONNECTING) to false, cappedAt("connect"))
    }

    @Test fun cutShortInSetupsLastStepItSaysSetupDidNotFinish() {
        assertEquals(timedOut(PairingService.Stage.FINISHING) to false, cappedAt("finish"))
    }

    /** A connect that never ends - waiting on another caller's, or passing
     *  over ports - is cut at the deadline by the wait itself, not only by
     *  [PairingService.tryBefore] in its own test: one wired around it
     *  passed every test (1.14's review of round 2's fixes, nit 2). On the
     *  test's clock, so the 150 s take none. */
    @Test fun aConnectThatNeverEndsIsCutAtTheDeadline() = runTest {
        Settings.Global.putInt(app.contentResolver, GlobalSettings.ADB_ENABLED, 1)
        Settings.Global.putInt(app.contentResolver, GlobalSettings.ADB_WIFI_ENABLED, 1)
        val service = Robolectric.buildService(PairingService::class.java).create().get()
        var tries = 0
        val connected = withTimeout(PairingService.WAIT_MS + 10_000) {
            service.waitAndConnect(app, runStart = 0, now = { testScheduler.currentTime }) {
                tries++
                awaitCancellation()
            }
        }
        assertFalse(connected)
        assertEquals(1, tries)
        assertTrue("ended at ${testScheduler.currentTime} ms", testScheduler.currentTime <= PairingService.WAIT_MS + PairingService.POLL_MS)
    }

    /** Wireless debugging on is enough for a try, with USB debugging read
     *  off: a phone that hides it before Android 17 reads it off for the
     *  whole wait, and its user was told to turn on a switch that was on
     *  (#208's plan). Still asked for, in the card's words. */
    @Test fun wirelessDebuggingOnIsTriedWithUsbDebuggingReadOff() = runTest {
        Settings.Global.putInt(app.contentResolver, GlobalSettings.ADB_ENABLED, 0)
        Settings.Global.putInt(app.contentResolver, GlobalSettings.ADB_WIFI_ENABLED, 1)
        val service = Robolectric.buildService(PairingService::class.java).create().get()
        var tries = 0
        val connected = withTimeout(PairingService.WAIT_MS + 10_000) {
            service.waitAndConnect(app, runStart = 0, now = { testScheduler.currentTime }) {
                tries++
                true
            }
        }
        assertTrue(connected)
        assertEquals(1, tries)
        val card = app.getSystemService(NotificationManager::class.java).activeNotifications
            .single { it.id == PairingNotification.NOTIFICATION_ID }.notification
        val words = card.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(words, words.startsWith("Paired! USB debugging") && words.endsWith("Connecting meanwhile…"))
    }

    /** #244's plan, row 10: Wireless debugging hidden (Android 17 QPR2) is
     *  tried, and the card does not say it is off. 1.29.1 waited its whole
     *  time for a switch that was on, saying it had switched itself off. */
    @Test fun aHiddenWirelessDebuggingIsTriedAndNotCalledOff() = runTest {
        Settings.Global.putInt(app.contentResolver, GlobalSettings.ADB_ENABLED, 1)
        Settings.Global.putInt(app.contentResolver, GlobalSettings.ADB_WIFI_ENABLED, 1)
        GlobalSettings.actAsWirelessHidden = true
        try {
            val service = Robolectric.buildService(PairingService::class.java).create().get()
            var tries = 0
            val connected = withTimeout(PairingService.WAIT_MS + 10_000) {
                service.waitAndConnect(app, runStart = 0, now = { testScheduler.currentTime }) { ++tries == 3 }
            }
            assertTrue(connected)
            assertEquals(3, tries)
            val card = app.getSystemService(NotificationManager::class.java).activeNotifications
                .single { it.id == PairingNotification.NOTIFICATION_ID }.notification
            assertEquals(
                "Paired. Connecting… If this takes long, check that Wireless debugging and USB debugging are on.",
                card.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
            )
        } finally {
            GlobalSettings.actAsWirelessHidden = false
        }
    }

    /** Nor without Wireless debugging: nothing to reach, no try. */
    @Test fun noTryWhileWirelessDebuggingIsOff() = runTest {
        Settings.Global.putInt(app.contentResolver, GlobalSettings.ADB_ENABLED, 1)
        Settings.Global.putInt(app.contentResolver, GlobalSettings.ADB_WIFI_ENABLED, 0)
        val service = Robolectric.buildService(PairingService::class.java).create().get()
        var tries = 0
        val connected = withTimeout(PairingService.WAIT_MS + 10_000) {
            service.waitAndConnect(app, runStart = 0, now = { testScheduler.currentTime }) {
                tries++
                true
            }
        }
        assertFalse(connected)
        assertEquals(0, tries)
    }

    /** The deadline counts from the run's start, not from the wait's: a run
     *  begun 100 s before the wait - the dialog's look and the pairing - has
     *  50 s of it left (1.14's review of round 2's fixes, nit 2; 1.14's
     *  second review of fixes, n6). */
    @Test fun theDeadlineCountsFromTheRunsStart() = runTest {
        Settings.Global.putInt(app.contentResolver, GlobalSettings.ADB_ENABLED, 1)
        Settings.Global.putInt(app.contentResolver, GlobalSettings.ADB_WIFI_ENABLED, 1)
        val service = Robolectric.buildService(PairingService::class.java).create().get()
        val connected = withTimeout(PairingService.WAIT_MS + 10_000) {
            service.waitAndConnect(app, runStart = -100_000, now = { testScheduler.currentTime }) {
                awaitCancellation()
            }
        }
        assertFalse(connected)
        val left = PairingService.WAIT_MS - 100_000
        assertTrue(
            "ended at ${testScheduler.currentTime} ms",
            testScheduler.currentTime in left..left + PairingService.POLL_MS,
        )
    }

    /** The run hands the connect its own start, read as the service went to
     *  the foreground - before the dialog's look and the pairing, here 100 s
     *  of it - not a time read after them (1.14's third review of fixes,
     *  A n3). */
    @Test fun theRunHandsTheConnectItsStart() {
        val handed = CompletableDeferred<Long>()
        PairingService.steps = object : PairingService.Steps {
            override suspend fun discover(app: Context): Int? = 37_000
            override suspend fun pair(app: Context, port: Int, code: String): Boolean =
                true.also { ShadowSystemClock.advanceBy(Duration.ofSeconds(100)) }
            override suspend fun connect(service: PairingService, app: Context, runStart: Long): Boolean =
                false.also { handed.complete(runStart) }
            override suspend fun finish(app: Context): Boolean = true
        }
        val begun = SystemClock.elapsedRealtime()
        val controller = Robolectric.buildService(PairingService::class.java, typed("123456")).create().startCommand(0, 1)
        try {
            assertEquals(begun, runBlocking { withTimeout(5_000) { handed.await() } })
            // The run's end - its card, its foreground let go - before the
            // next test clears what was told (1.14's fourth review of fixes,
            // A n2).
            runBlocking { withTimeout(5_000) { controller.get().run!!.join() } }
        } finally {
            controller.destroy()
        }
    }

    /** The real connect step hands the run's start on to the wait: a start
     *  the whole wait ago leaves no time, and it returns at once - read
     *  there instead, it would poll on Robolectric's still clock, the
     *  switches off, past the test's cap (1.14's fourth review of fixes,
     *  A n3). */
    @Test fun theRealConnectWaitsFromTheRunsStart() {
        val service = Robolectric.buildService(PairingService::class.java).create().get()
        val connected = runBlocking {
            withTimeout(5_000) {
                PairingService.RealSteps.connect(service, app, SystemClock.elapsedRealtime() - PairingService.WAIT_MS)
            }
        }
        assertFalse(connected)
    }

    private companion object {
        /** In order, by Robolectric's threads. */
        val told: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()

        /** Whether Android refuses the foreground, with an exception. */
        @Volatile var refused = false

        /** Whether it drops the foreground's post and says nothing. */
        @Volatile var dropped = false

        fun card(): Notification? =
            shadowOf(RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java))
                .getNotification(PairingNotification.NOTIFICATION_ID)

        fun words(n: Notification) = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()

        fun takesACode(n: Notification) =
            n.actions.orEmpty().any { action -> action.remoteInputs.orEmpty().isNotEmpty() }

        fun described(n: Notification) = words(n) + if (takesACode(n)) " [field]" else ""

        val WRONG get() = "${PairingService.NOT_SIX_DIGITS} [field]"
    }
}
