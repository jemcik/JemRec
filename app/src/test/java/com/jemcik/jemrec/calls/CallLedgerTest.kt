package com.jemcik.jemrec.calls

import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** The call ledger as kept in the preferences: what a read gives back. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class CallLedgerTest {

    private val app = RuntimeEnvironment.getApplication()

    /** An entry past the ledger's week is not read, though nothing was
     *  written since to drop it: the Calls tab said "Recording deleted" of
     *  a call older than its week (1.19.1). */
    @Test fun anEntryPastItsWeekIsNotRead() {
        val now = System.currentTimeMillis()
        val old = now - CallLedger.KEEP_MS - 60_000
        val recent = now - 60_000
        Prefs.of(app).edit { putStringSet("call_ledger", setOf("r:$old:in:30", "r:$recent:out:20", "c:$old")) }
        val ledger = CallLedger.read(app)
        assertEquals(listOf(CallLedger.Recorded(recent, false, 20)), ledger.recordings)
        assertEquals(emptySet<Long>(), ledger.reported)
    }

    /** A recording's entry is read while a call it accounts for is in the
     *  week - a call begun while it ran, call waiting's - not by its own
     *  start alone; a short one past the week is not (1.19.1's review,
     *  round 3). */
    @Test fun aRecordingIsReadWhileACallItHeldIsInTheWeek() {
        val now = System.currentTimeMillis()
        val long = now - CallLedger.KEEP_MS - 2 * 60_000
        val short = long + 1
        Prefs.of(app).edit { putStringSet("call_ledger", setOf("r:$long:in:600", "r:$short:out:30")) }
        assertEquals(listOf(CallLedger.Recorded(long, true, 600)), CallLedger.read(app).recordings)
    }

    /** Marking one gone drops what is past the week too, as a write does,
     *  and leaves every other kept entry as it was. */
    @Test fun markingOneGoneKeepsTheRest() {
        val now = System.currentTimeMillis()
        val old = now - CallLedger.KEEP_MS - 60_000
        val a = now - 60_000
        val b = now - 30_000
        Prefs.of(app).edit { putStringSet("call_ledger", setOf("r:$old:in:30", "r:$a:in:30:-1:media", "s:$b:out:20", "c:$b")) }
        CallLedger.noteGone(app, listOf(a, b))
        assertEquals(
            setOf("r:$a:in:30:-1:gone", "s:$b:out:20", "c:$b"),
            Prefs.of(app).getStringSet("call_ledger", emptySet()),
        )
    }
}
