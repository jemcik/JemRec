package com.jemcik.jemrec.setup

import com.jemcik.jemrec.adb.AdbTransport.ConnectOutcome
import com.jemcik.jemrec.system.GlobalSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The setup decision, against a fake world. Each test is one of the
 * regressions the function's own comments describe, in the order the code
 * checks them; the fake records what was asked so the tests can also say
 * what must NOT happen (a connect attempt with Wireless debugging off, a
 * daemon retired that was ours).
 */
class SetupStepTest {

    private class World(
        var permissionsMissing: Boolean = false,
        var debuggingChoice: Boolean = true,
        var keepPairedChoice: Boolean = false,
        var backgroundChoice: Boolean = false,
        var recorderOn: Boolean = true,
        var complete: Boolean = false,
        var identity: Boolean = false,
        var daemon: Boolean = false,
        var connected: Boolean = false,
        var connectSucceeds: Boolean = false,
        var wirelessDebugging: Boolean = false,
        /** Android 17 QPR2: neither it nor Developer options can be read. */
        var hidden: Boolean = false,
        /** A connect that does not succeed is turned away, not unanswered. */
        var refuses: Boolean = false,
        var wifi: Boolean = true,
        var developerOptions: Boolean = true,
        var paired: Boolean = false,
        /** The app's last connect, anyone's. */
        var last: ConnectOutcome = ConnectOutcome.NONE,
        /** What it is a moment later: another connect's, or a revive
         *  starting - after this look's own, and as the step is decided. */
        var thenLast: ConnectOutcome? = null,
    ) : Setup.Probe {
        var connectAttempts = 0
        var recorderAsked = 0
        var retired = 0
        var markedComplete = 0

        override fun missingPermissions() = permissionsMissing
        override fun debuggingChoiceMade() = debuggingChoice
        override fun keepPairedChoiceNeeded() = keepPairedChoice
        override fun needsBackgroundChoice() = backgroundChoice
        override fun recorderOn() = recorderOn
        override fun isComplete() = complete
        override fun markComplete() { markedComplete++; complete = true }
        override fun hasIdentity() = identity
        override suspend fun daemonRunning(): Boolean { recorderAsked++; return daemon }
        override suspend fun retireDaemon() { retired++; daemon = false }
        override fun adbConnected() = connected
        override suspend fun connect(): ConnectOutcome {
            connectAttempts++
            if (connectSucceeds) connected = true
            val own = when {
                connectSucceeds -> ConnectOutcome.CONNECTED
                refuses -> ConnectOutcome.REFUSED
                else -> ConnectOutcome.NOT_FOUND
            }
            last = thenLast ?: own
            return own
        }
        override fun lastConnect() = last.also { last = thenLast ?: last }
        private fun read(on: Boolean) = when {
            hidden -> GlobalSettings.Reading.UNKNOWN
            on -> GlobalSettings.Reading.ON
            else -> GlobalSettings.Reading.OFF
        }
        override fun wirelessDebugging() = read(wirelessDebugging)
        override fun onWifi() = wifi

        /** By Setup's own rules, but for what the user said: on where a test
         *  says the phone shows them on. */
        override fun developerOptionsOn(connect: ConnectOutcome) = developerOptions || Setup.developerOptions(
            Setup.wirelessDebuggingOn(wirelessDebugging(), connect), read(false), userSaysOn = false,
        ) == GlobalSettings.Reading.ON
        override fun hasPaired() = paired
    }

    private fun lookOf(world: World): Setup.Look = runBlocking { Setup.look(world) }
    private fun stepOf(world: World): SetupStep = lookOf(world).step

    /** Whether the step's card takes a hidden Wireless debugging for on
     *  (UiState.wirelessDebuggingOn). */
    private fun cardSaysOn(look: Setup.Look) =
        Setup.wirelessDebuggingOn(GlobalSettings.Reading.UNKNOWN, look.connect)

    /** The pairing lost with the switches hidden, and another connect, or a
     *  revive starting, right after this look's own: the card goes by the
     *  look's, like its step. Up to 1.29.2 it read the later one, and asked
     *  for debugging to be turned on under a step that said to pair again. */
    @Test fun theCardGoesByTheConnectItsStepWasDecidedBy() {
        for (later in listOf(ConnectOutcome.NONE, ConnectOutcome.NOT_FOUND, ConnectOutcome.CONNECTED)) {
            val look = lookOf(World(hidden = true, identity = true, developerOptions = false, refuses = true, thenLast = later))
            assertEquals("$later", Setup.Look(SetupStep.NEEDS_PAIRING, ConnectOutcome.REFUSED), look)
            assertTrue("$later", cardSaysOn(look))
        }
    }

    /** No connect of its own - off Wi-Fi - and it goes by the app's last one:
     *  read once, for the step and for its card. */
    @Test fun aLookWithNoConnectOfItsOwnReadsTheLastOneOnce() {
        val refused = World(
            hidden = true, identity = true, wifi = false, developerOptions = false,
            last = ConnectOutcome.REFUSED, thenLast = ConnectOutcome.NONE,
        )
        assertEquals(Setup.Look(SetupStep.NEEDS_PAIRING, ConnectOutcome.REFUSED), lookOf(refused))
        assertEquals(0, refused.connectAttempts)

        val nothing = World(
            hidden = true, identity = true, wifi = false, developerOptions = false,
            last = ConnectOutcome.NONE, thenLast = ConnectOutcome.REFUSED,
        )
        val look = lookOf(nothing)
        assertEquals(Setup.Look(SetupStep.NEEDS_DEVELOPER_OPTIONS, ConnectOutcome.NONE), look)
        assertFalse(cardSaysOn(look))
    }

    /** A step decided before adb is asked about has the last connect with it. */
    @Test fun aStepBeforeAdbSaysTheLastConnect() {
        val ready = World(identity = true, complete = true, last = ConnectOutcome.CONNECTED)
        assertEquals(Setup.Look(SetupStep.READY, ConnectOutcome.CONNECTED), lookOf(ready))
    }

    /** #244's plan, row 11: a switch the phone hides is found out by one
     *  connect, on Wi-Fi, once JemRec has a key. */
    @Test fun aHiddenSwitchIsTriedOnceThereIsAKeyAndNotBefore() {
        val on = World(hidden = true, identity = true, paired = true, connectSucceeds = true)
        assertEquals(SetupStep.FINISHING, stepOf(on))
        assertEquals(1, on.connectAttempts)

        val off = World(hidden = true, identity = true, paired = true)
        assertEquals(SetupStep.NEEDS_CONNECTION, stepOf(off))
        assertEquals(1, off.connectAttempts)

        // No key yet, or no Wi-Fi: it could only fail, so no wait on the way.
        val first = World(hidden = true)
        assertEquals(SetupStep.NEEDS_PAIRING, stepOf(first))
        assertEquals(0, first.connectAttempts)
        val before = World(hidden = true, developerOptions = false)
        assertEquals(SetupStep.NEEDS_DEVELOPER_OPTIONS, stepOf(before))
        assertEquals(0, before.connectAttempts)
        val away = World(hidden = true, identity = true, paired = true, wifi = false)
        assertEquals(SetupStep.NEEDS_CONNECTION, stepOf(away))
        assertEquals(0, away.connectAttempts)
    }

    /** Pair again with everything hidden (review round 1, M1 and M2). The
     *  pairing lost: turned away, so Wireless debugging is on, and Developer
     *  options with it - the pairing step, not the seven taps. Fine after
     *  all: the connect lands, with no code typed (Setup.forgetPairing). */
    @Test fun pairAgainWithTheSwitchesHiddenLeadsToPairingOrHeals() {
        val lost = World(hidden = true, identity = true, developerOptions = false, refuses = true)
        assertEquals(SetupStep.NEEDS_PAIRING, stepOf(lost))

        val fine = World(hidden = true, identity = true, developerOptions = false, connectSucceeds = true)
        assertEquals(SetupStep.FINISHING, stepOf(fine))
    }

    @Test fun permissionsComeBeforeEverythingElse() {
        val world = World(permissionsMissing = true, identity = true, daemon = true, connected = true)
        assertEquals(SetupStep.NEEDS_PERMISSIONS, stepOf(world))
        assertEquals(0, world.connectAttempts)
    }

    @Test fun notificationsRefusedAfterSetupDoNotUndoIt() {
        // Turned off in Android's settings, or taken back from an app left
        // unused: home says so (NotificationHealth), with the recordings,
        // Settings and Off still there.
        val world = World(permissionsMissing = true, complete = true, identity = true, daemon = true)
        assertEquals(SetupStep.READY, stepOf(world))
        val off = World(permissionsMissing = true, complete = true, recorderOn = false)
        assertEquals(SetupStep.READY, stepOf(off))
    }

    @Test fun theDebuggingQuestionComesBeforeAnythingIsSwitchedOn() {
        val fresh = World(debuggingChoice = false, wirelessDebugging = true)
        assertEquals(SetupStep.NEEDS_DEBUGGING_CHOICE, stepOf(fresh))
        assertEquals(0, fresh.connectAttempts)
        // Permissions still lead: the question is the step after them.
        assertEquals(
            SetupStep.NEEDS_PERMISSIONS,
            stepOf(World(debuggingChoice = false, permissionsMissing = true)),
        )
    }

    @Test fun anInstallSetUpBeforeTheQuestionExistedIsAskedToo() {
        // Recording, set up, identity and all - and never asked.
        val upgraded = World(debuggingChoice = false, daemon = true, identity = true, complete = true)
        assertEquals(SetupStep.NEEDS_DEBUGGING_CHOICE, stepOf(upgraded))
        assertEquals(SetupStep.NEEDS_DEBUGGING_CHOICE, stepOf(World(debuggingChoice = false, recorderOn = false, complete = true)))
        assertEquals(0, upgraded.retired)
    }

    @Test fun theKeepPairedQuestionComesRightAfterTheDebuggingOne() {
        val fresh = World(keepPairedChoice = true, backgroundChoice = true, wirelessDebugging = true)
        assertEquals(SetupStep.NEEDS_KEEP_PAIRED_CHOICE, stepOf(fresh))
        assertEquals(0, fresh.connectAttempts)
        // The debugging question still leads it; the background one follows.
        assertEquals(SetupStep.NEEDS_DEBUGGING_CHOICE, stepOf(World(debuggingChoice = false, keepPairedChoice = true)))
        // Recording, set up - and never asked: asked too, nothing retired.
        val upgraded = World(keepPairedChoice = true, daemon = true, identity = true, complete = true)
        assertEquals(SetupStep.NEEDS_KEEP_PAIRED_CHOICE, stepOf(upgraded))
        assertEquals(SetupStep.NEEDS_KEEP_PAIRED_CHOICE, stepOf(World(keepPairedChoice = true, recorderOn = false, complete = true)))
        assertEquals(0, upgraded.retired)
    }

    @Test fun theBackgroundQuestionComesRightAfterTheDebuggingOne() {
        // A phone with a vendor auto-start screen, never asked.
        val world = World(backgroundChoice = true, wirelessDebugging = true)
        assertEquals(SetupStep.NEEDS_BACKGROUND_CHOICE, stepOf(world))
        assertEquals(0, world.connectAttempts)
        // The debugging question still leads it.
        assertEquals(
            SetupStep.NEEDS_DEBUGGING_CHOICE,
            stepOf(World(debuggingChoice = false, backgroundChoice = true)),
        )
    }

    @Test fun anInstallSetUpBeforeTheBackgroundQuestionExistedIsAskedToo() {
        // Recording, set up - and a phone that restricts background start.
        val upgraded = World(backgroundChoice = true, daemon = true, identity = true, complete = true)
        assertEquals(SetupStep.NEEDS_BACKGROUND_CHOICE, stepOf(upgraded))
        assertEquals(0, upgraded.retired)
    }

    @Test fun aPhoneWithNoAutoStartScreenIsNeverAskedAboutBackground() {
        // backgroundChoice defaults false: needsBackgroundChoice folds in
        // AutoStart.available, so a Pixel or the emulator skips the step.
        assertEquals(SetupStep.READY, stepOf(World(recorderOn = false, complete = true)))
        assertEquals(SetupStep.READY, stepOf(World(daemon = true, identity = true, complete = true)))
    }

    @Test fun switchedOffIsReadyOnlyOnceSetupHasFinished() {
        assertEquals(SetupStep.READY, stepOf(World(recorderOn = false, complete = true)))
        // A keypair alone used to pass here; it is not proof of setup.
        val neverFinished = World(recorderOn = false, complete = false, identity = true)
        assertNotEquals(SetupStep.READY, stepOf(neverFinished))
    }

    @Test fun aRunningRecorderWithAnIdentityIsReadyAndMigratesTheFlag() {
        val world = World(daemon = true, identity = true, complete = false)
        assertEquals(SetupStep.READY, stepOf(world))
        assertEquals(1, world.markedComplete)
        assertEquals(0, world.connectAttempts)
    }

    @Test fun aRunningRecorderWithNoIdentityIsRetiredAndSetupGoesOn() {
        val world = World(daemon = true, identity = false, developerOptions = true)
        val step = stepOf(world)
        assertEquals(1, world.retired)
        assertNotEquals(SetupStep.READY, step)
        assertEquals(SetupStep.NEEDS_PAIRING, step)
    }

    @Test fun setUpWithTheRecorderDownIsReadyWithoutTouchingAdb() {
        val world = World(identity = true, complete = true, daemon = false, wirelessDebugging = true)
        assertEquals(SetupStep.READY, stepOf(world))
        assertEquals(0, world.connectAttempts)
    }

    /** Paired and set up is READY with the recorder up or down, so it is not
     *  asked: one that is down takes 2.4 s to be found so, and held the
     *  checking card over the recordings for it (issue #211). Where its word
     *  decides - no identity, or setup never finished - it is. */
    @Test fun aPhonePairedAndSetUpIsNotKeptWaitingForTheRecorder() {
        for (up in listOf(true, false)) {
            val world = World(identity = true, complete = true, daemon = up)
            assertEquals(SetupStep.READY, stepOf(world))
            assertEquals("recorder up: $up", 0, world.recorderAsked)
        }
        for (world in listOf(World(daemon = true, identity = true), World(daemon = true, complete = true), World(daemon = true))) {
            stepOf(world)
            assertEquals(1, world.recorderAsked)
        }
    }

    @Test fun noConnectIsAttemptedWhileWirelessDebuggingIsOff() {
        val world = World(wirelessDebugging = false, developerOptions = true)
        assertEquals(SetupStep.NEEDS_PAIRING, stepOf(world))
        assertEquals(0, world.connectAttempts)
    }

    @Test fun developerOptionsOffIsItsOwnStepWhateverElseIsTrue() {
        assertEquals(SetupStep.NEEDS_DEVELOPER_OPTIONS, stepOf(World(developerOptions = false)))
        assertEquals(SetupStep.NEEDS_DEVELOPER_OPTIONS, stepOf(World(developerOptions = false, paired = true)))
    }

    @Test fun pairedButUnreachableNeedsAConnectionNotAnotherPairing() {
        val world = World(wirelessDebugging = true, connectSucceeds = false, paired = true)
        assertEquals(SetupStep.NEEDS_CONNECTION, stepOf(world))
        assertEquals(1, world.connectAttempts)
        assertEquals(SetupStep.NEEDS_PAIRING, stepOf(World(wirelessDebugging = true, paired = false)))
    }

    @Test fun aConnectThatLandsFinishesSetup() {
        val world = World(wirelessDebugging = true, connectSucceeds = true)
        assertEquals(SetupStep.FINISHING, stepOf(world))
        assertEquals(1, world.connectAttempts)
        val already = World(connected = true)
        assertEquals(SetupStep.FINISHING, stepOf(already))
        assertEquals(0, already.connectAttempts)
    }

    /** Start fresh hands back every runtime permission JemRec asks for, not
     *  setup's list alone: it promised the permissions back and handed back
     *  the notifications. */
    @Test fun startFreshHandsBackEveryPermissionAskedFor() {
        val all = Setup.toHandBack { true }
        for (permission in listOf(
            android.Manifest.permission.READ_CALL_LOG,
            android.Manifest.permission.READ_CONTACTS,
        ) + com.jemcik.jemrec.capture.AudioAccess.PERMISSIONS + Setup.RUNTIME_PERMISSIONS) {
            assertTrue(permission, permission in all)
        }
        // Only what is held.
        assertEquals(listOf(android.Manifest.permission.READ_CONTACTS), Setup.toHandBack { it == android.Manifest.permission.READ_CONTACTS })
    }
}
