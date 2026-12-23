package com.jemcik.jemrec.diag.ops

import android.content.Intent
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.calls.CoverageHistory
import com.jemcik.jemrec.calls.CoverageHistory.State
import com.jemcik.jemrec.capture.PhoneCallsSetting
import com.jemcik.jemrec.capture.RecordingMode
import com.jemcik.jemrec.recordings.FakeFolder
import com.jemcik.jemrec.recordings.RecordingStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * The debug build's pref op, which tools/emulator_checks.py sets the app's
 * settings with: a setting whose own writer does more than write goes through
 * that writer, so the checks run the app as its own settings leave it. Written
 * raw, the checks' calls in Ask first were reported as not recorded once the
 * mode was back (the emulator checks, 2026-11-30).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class PrefOpTest {

    private val app = RuntimeEnvironment.getApplication()

    private fun pref(key: String, bool: Boolean? = null, value: String? = null) = runBlocking {
        val intent = Intent().putExtra("key", key)
        bool?.let { intent.putExtra("bool", it) }
        value?.let { intent.putExtra("value", it) }
        PrefOp.run(app, intent)
    }

    private fun lastNoted(): State = CoverageHistory.read(app).last().second

    @Test fun theModeIsNotedAsItsSettingNotesIt() {
        pref("recording_mode", value = "ON_DEMAND")
        assertEquals(RecordingMode.ON_DEMAND, RecordingMode.of(app))
        assertEquals(State.ASK_FIRST, lastNoted())
        val back = System.currentTimeMillis()
        pref("recording_mode", value = "AUTOMATIC")
        assertEquals(RecordingMode.AUTOMATIC, RecordingMode.of(app))
        assertEquals(State.AUTOMATIC, lastNoted())
        // The missed calls are counted from the change back, so none made in
        // Ask first is reported.
        assertTrue(Prefs.of(app).getLong("calls_covered_since", 0L) >= back)
    }

    @Test fun theSwitchIsNotedAsItsSettingNotesIt() {
        pref("recorder_enabled", bool = false)
        assertEquals(State.OFF, lastNoted())
        pref("recorder_enabled", bool = true)
        assertEquals(State.AUTOMATIC, lastNoted())
    }

    @Test fun phoneCallsAreNotedAsTheirSettingNotesThem() {
        pref("record_phone_calls", bool = false)
        assertEquals(State.PHONE_CALLS_OFF, lastNoted())
        assertFalse(PhoneCallsSetting.of(app))
        val back = System.currentTimeMillis()
        // Removed, as the checks put a setting back: on, and noted so.
        pref("record_phone_calls")
        assertEquals(State.AUTOMATIC, lastNoted())
        assertTrue(PhoneCallsSetting.of(app))
        assertTrue("none made while off is missed", Prefs.of(app).getLong("calls_covered_since", 0L) >= back)
    }

    @Test fun trackingSwitchedOffForgetsItsCalls() {
        CallTracking.update(app, 1L) { CallTracking.Tracked(1L, true, null, listOf(2L), 3L) }
        pref("call_tracking", bool = false)
        assertFalse(CallTracking.enabled(app))
        assertTrue(CallTracking.calls(app).isEmpty())
    }

    @Test fun theStandardFolderAgainLetsGoOfTheOneChosen() {
        FakeFolder.install(app)
        assertEquals(listOf(FakeFolder.tree), app.contentResolver.persistedUriPermissions.map { it.uri })
        pref("recordings_tree_uri")
        assertNull(RecordingStore.treeUri(app))
        assertTrue(app.contentResolver.persistedUriPermissions.isEmpty())
    }

    @Test fun anyOtherSettingIsWrittenAsBefore() {
        val noted = CoverageHistory.read(app).size
        pref("file_names", value = "DATE_AND_CALLER")
        pref("rules_other_numbers", bool = false)
        assertEquals("DATE_AND_CALLER", Prefs.of(app).getString("file_names", null))
        assertFalse(Prefs.of(app).getBoolean("rules_other_numbers", true))
        assertEquals(noted, CoverageHistory.read(app).size)
    }
}
