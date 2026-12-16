package com.jemcik.jemrec.system

import android.provider.Settings
import com.jemcik.jemrec.setup.Setup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * GlobalSettings.read as wired, below Android 17 (#208's phone is on 14;
 * Robolectric here has the 13 and 16 jars): the user's word from
 * the preferences, and Developer options' own value, reaching mayHide - which
 * GlobalSettingsTest tests alone - and the mark setup's end leaves
 * (noteAtSetupEnd). Review round 1 of 1.18.3: nothing tested the wiring
 * below Android 17.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [33])
class GlobalSettingsReadTest {

    private val context = RuntimeEnvironment.getApplication()

    private fun put(name: String, value: Int) = Settings.Global.putInt(context.contentResolver, name, value)

    private fun usb() = GlobalSettings.read(context, GlobalSettings.ADB_ENABLED)

    @After fun nothingLeft() {
        GlobalSettings.actAsHidden = false
    }

    @Test fun theWordCountsWhileDeveloperOptionsReadZero() {
        put(GlobalSettings.ADB_ENABLED, 0)
        put(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, 0)
        assertEquals(GlobalSettings.Reading.OFF, usb())
        Setup.confirmDeveloperOptions(context)
        assertEquals(GlobalSettings.Reading.UNKNOWN, usb())
        assertEquals(
            GlobalSettings.Reading.UNKNOWN,
            GlobalSettings.read(context, GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED),
        )
        // Read anything else, and the phone is not hiding them.
        put(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, 1)
        assertEquals(GlobalSettings.Reading.OFF, usb())
    }

    /** Row 3 of the plan: a word given before the seven taps, on a phone that
     *  tells the truth. Setup's end drops it, so JemRec's own 0 after setup
     *  (Hide Developer options, Turn all debugging off) reads off again. */
    @Test fun setupsEndDropsAWordThePhoneDisproves() {
        Setup.confirmDeveloperOptions(context)
        put(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, 1)
        GlobalSettings.noteAtSetupEnd(context)
        assertFalse(GlobalSettings.userSaysOn(context))
        put(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, 0)
        put(GlobalSettings.ADB_ENABLED, 0)
        assertEquals(GlobalSettings.Reading.OFF, usb())
    }

    /** Row 7: a hiding phone set up by turning Wireless debugging on first,
     *  the Developer options card never seen. Read 0 with debugging up, it is
     *  marked, and after setup a 0 cannot be told from a hidden on. */
    @Test fun setupsEndMarksAPhoneThatHidesThem() {
        GlobalSettings.actAsHidden = true
        assertFalse(GlobalSettings.userSaysOn(context))
        GlobalSettings.noteAtSetupEnd(context)
        assertTrue(GlobalSettings.userSaysOn(context))
        assertEquals(GlobalSettings.Reading.UNKNOWN, usb())
    }
}
