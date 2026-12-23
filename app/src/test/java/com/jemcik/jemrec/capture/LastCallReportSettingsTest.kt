package com.jemcik.jemrec.capture

import android.Manifest
import com.jemcik.jemrec.calls.CallRules
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** Copy a report's Settings line, read from the settings themselves: what it
 *  says of them is LastCallReportTest's. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class LastCallReportSettingsTest {

    private val context = RuntimeEnvironment.getApplication()

    private fun says(words: String) {
        val text = LastCallReport.text(context, "1.17.1", null)
        assertTrue(text, text.contains("\nSettings: $words; messenger calls "))
    }

    @Test fun whichCallsAreRecorded() {
        says("automatic recording on; phone calls on; whose calls to record: every call")
        // Narrowed, it waits for both permissions.
        CallRules.setOtherNumbers(context, false)
        val waits = "automatic recording on; phone calls on; whose calls to record: every call (no call log or contacts access)"
        says(waits)
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG)
        says(waits)
        shadowOf(context).grantPermissions(Manifest.permission.READ_CONTACTS)
        says("automatic recording on; phone calls on; whose calls to record: some left out")
        shadowOf(context).denyPermissions(Manifest.permission.READ_CALL_LOG)
        says(waits)
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG)
        // Nobody chosen for "only", and no other numbers: none.
        CallRules.setContacts(context, CallRules.Contacts.ONLY)
        says("automatic recording on; phone calls on; whose calls to record: no call")
        RecordingMode.set(context, RecordingMode.ON_DEMAND)
        says("automatic recording off; phone calls on; whose calls to record: asks about each")
        PhoneCallsSetting.set(context, false)
        says("automatic recording off; phone calls off; whose calls to record: not used for recording")
        RecordingMode.set(context, RecordingMode.AUTOMATIC)
        says("automatic recording on; phone calls off; whose calls to record: not used for recording")
    }
}
