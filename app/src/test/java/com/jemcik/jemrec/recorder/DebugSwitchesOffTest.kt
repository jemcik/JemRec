package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.recorder.DaemonClient.OffReply
import com.jemcik.jemrec.system.GlobalSettings.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each When JemRec is off choice switches off, and what that costs. */
class DebugSwitchesOffTest {

    @Test fun keepingDebuggingSwitchesNothing() {
        assertEquals(emptySet<DebugSwitch>(), OffMode.KEEP_DEBUGGING.switchesOff())
    }

    @Test fun hidingDeveloperOptionsKeepsUsbDebuggingAndSoTheRecorder() {
        val off = OffMode.HIDE_DEVELOPER_OPTIONS.switchesOff()
        assertEquals(setOf(DebugSwitch.DEVELOPER_OPTIONS, DebugSwitch.WIRELESS_DEBUGGING), off)
        // Measured on the Honor: with USB debugging on, the recorder lived
        // through both of these going off, off the cable, and a call.
        assertFalse(off.takesTheRecorder())
    }

    @Test fun allDebuggingOffTakesTheRecorderWithIt() {
        val off = OffMode.ALL_DEBUGGING_OFF.switchesOff()
        assertEquals(DebugSwitch.entries.toSet(), off)
        assertTrue(off.takesTheRecorder())
    }

    @Test fun onlyAllDebuggingOffAwayFromWifiAsksFirst() {
        // On needs Wi-Fi only once the recorder is gone, so that is the one
        // off worth a question - and only where there is no Wi-Fi.
        assertTrue(OffMode.ALL_DEBUGGING_OFF.asksFirst(onWifi = false) { false })
        assertFalse(OffMode.ALL_DEBUGGING_OFF.asksFirst(onWifi = true) { false })
        OffMode.entries.filter { it != OffMode.ALL_DEBUGGING_OFF }.forEach {
            assertFalse(it.asksFirst(onWifi = false) { false })
            assertFalse(it.asksFirst(onWifi = true) { false })
        }
    }

    @Test fun startWithoutWifisPortAsksNothing() {
        // adbd on its classic port comes back with no Wi-Fi (the Honor,
        // 2026-10-27), so there is nothing to warn of.
        assertFalse(OffMode.ALL_DEBUGGING_OFF.asksFirst(onWifi = false) { true })
    }

    @Test fun thePortIsAskedOnlyWhereItCanChangeTheAnswer() {
        // It starts getprop, from the tile's tap on the main thread.
        var asked = false
        OffMode.ALL_DEBUGGING_OFF.asksFirst(onWifi = true) { asked = true; true }
        OffMode.HIDE_DEVELOPER_OPTIONS.asksFirst(onWifi = false) { asked = true; true }
        assertFalse(asked)
    }

    @Test fun usbDebuggingComesBackBeforeWirelessDebugging() {
        // On the Honor, Wireless debugging only sticks while USB debugging is on.
        assertEquals(
            listOf(DebugSwitch.USB_DEBUGGING, DebugSwitch.WIRELESS_DEBUGGING, DebugSwitch.DEVELOPER_OPTIONS),
            DebugSwitch.entries.toSet().inOrderBackOn(),
        )
        assertEquals(
            listOf(DebugSwitch.WIRELESS_DEBUGGING, DebugSwitch.DEVELOPER_OPTIONS),
            OffMode.HIDE_DEVELOPER_OPTIONS.switchesOff().inOrderBackOn(),
        )
    }

    /** [offLeftUndone] for [usb], a recorder up or not, and what it says
     *  when asked again; with how many times each was asked. */
    private fun look(usb: Reading, up: Boolean, says: OffReply.Kind? = null): Triple<OffLeftUndone, Int, Int> {
        var looked = 0
        var asked = 0
        val step = offLeftUndone(usb, recorderUp = { looked++; up }) { asked++; says }
        return Triple(step, looked, asked)
    }

    @Test fun anOffSeenLandedIsDoneWithoutLookingForTheRecorder() {
        // USB debugging reads off: the recorder finished, and is not probed
        // (2.4 s where it is gone).
        assertEquals(Triple(OffLeftUndone.DROP, 0, 0), look(Reading.OFF, up = true, says = OffReply.Kind.NOW))
    }

    @Test fun readOnTheAppFinishesItOnlyWithNoRecorder() {
        // As before 1.18.4: no recorder, the app writes the off; one that
        // answers is asked again, whatever it says, and has it.
        assertEquals(Triple(OffLeftUndone.FINISH, 1, 0), look(Reading.ON, up = false))
        OffReply.Kind.entries.plus(null).forEach {
            assertEquals("$it", Triple(OffLeftUndone.KEEP, 1, 1), look(Reading.ON, up = true, says = it))
        }
    }

    @Test fun unreadWithNoRecorderTheOffIsTakenAsDone() {
        // The 0 is the off landed where the phone tells the truth, and
        // nothing could act on the note where it hides. Kept, the user's own
        // USB debugging, switched on later, was switched off again
        // (reproduced on the 37.2 emulator, 2026-12-16).
        assertEquals(Triple(OffLeftUndone.DROP, 1, 0), look(Reading.UNKNOWN, up = false))
    }

    @Test fun unreadARecorderThatAnswersIsAskedAgain() {
        // Waiting out a call: it has it. Never told (Off cut short), or
        // found still up after its writes: it goes now, and the app waits
        // for it, then writes the off too.
        assertEquals(Triple(OffLeftUndone.WAIT_THEN_FINISH, 1, 1), look(Reading.UNKNOWN, up = true, says = OffReply.Kind.NOW))
        OffReply.Kind.entries.minus(OffReply.Kind.NOW).plus(null).forEach {
            assertEquals("$it", Triple(OffLeftUndone.KEEP, 1, 1), look(Reading.UNKNOWN, up = true, says = it))
        }
    }

    @Test fun eachSwitchIsTheSettingAndroidKeepsIt() {
        assertEquals("development_settings_enabled", DebugSwitch.DEVELOPER_OPTIONS.setting)
        assertEquals("adb_wifi_enabled", DebugSwitch.WIRELESS_DEBUGGING.setting)
        assertEquals("adb_enabled", DebugSwitch.USB_DEBUGGING.setting)
    }
}
