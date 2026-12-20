package com.jemcik.jemrec.calls

import android.Manifest
import android.app.AppOpsManager
import android.provider.CallLog
import com.jemcik.jemrec.capture.FakeCallLog
import com.jemcik.jemrec.recordings.FakeContacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** Who the user knows (KnownCallers): a stranger is answered before the phone
 *  has rung, so only one there is no doubt about is one. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class KnownCallersTest {

    private val context = RuntimeEnvironment.getApplication()
    private val number = "+380501234567"
    private val t = 1_795_000_000_000L
    private lateinit var log: FakeCallLog
    private lateinit var contacts: FakeContacts

    @Before fun aPhoneThatAnswers() {
        log = FakeCallLog.install()
        contacts = FakeContacts.install()
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
    }

    private fun known(number: String? = this.number, telecomName: String? = null, hidden: Boolean = false) =
        KnownCallers.known(context, number, hidden, telecomName)

    private fun called(dialled: String) = log.add(t, CallLog.Calls.OUTGOING_TYPE, seconds = 30, number = dialled)

    @Test fun aNumberInNeitherIsAStranger() {
        assertEquals(false, known())
    }

    @Test fun aHiddenNumberIsAStranger() {
        assertEquals(false, known(number = null, hidden = true))
        assertEquals(false, known(number = "", hidden = true))
        // Nothing to look up, and all the same: without them the screen says
        // that nobody is answered at once.
        shadowOf(context).denyPermissions(Manifest.permission.READ_CALL_LOG)
        assertNull(known(number = null, hidden = true))
    }

    /** Lost on the way, not withheld: it may be a contact's. */
    @Test fun aNumberTheNetworkDidNotPassOnCannotBeTold() {
        assertNull(known(number = null))
        assertNull(known(number = " "))
    }

    /** A short number, and the ways one person's number is dialled and calls
     *  back that the call log's own filter misses from Android 13 on. */
    @Test fun aNumberCalledIsKnownHoweverItIsWritten() {
        called("3700")
        assertEquals(true, known("3700"))
        assertEquals(false, known("370"))
        called("8 916 222-33-44")
        assertEquals(true, known("+79162223344"))
        called("80 29 765-43-21")
        assertEquals(true, known("+375297654321"))
        called("044 555 66 77,123")
        assertEquals(true, known("+380445556677"))
        called("#31#0671112233")
        assertEquals(true, known("+380671112233"))
        // North America's code for the same, which is no name's number
        // (PhoneNumbers.dialled).
        called("*67 555 987 6543")
        assertEquals(true, known("+15559876543"))
        assertEquals(false, known("+380501234567"))
    }

    /** Where a whole number has fewer than the seven digits Android compares:
     *  a switchboard or a clinic, as it was dialled there. */
    @Test fun aNumberCalledIsKnownWhereNumbersAreShort() {
        for ((country, dialled, calling) in listOf(
            Triple("FO", "312345", "+298312345"),
            Triple("AD", "812345", "+376812345"),
            Triple("AT", "0140400", "+43140400"),
        )) {
            assertEquals("$calling before", false, known(calling))
            log.add(t, CallLog.Calls.OUTGOING_TYPE, seconds = 30, number = dialled, country = country)
            assertEquals(calling, true, known(calling))
        }
        assertEquals(false, known("+298312346"))
    }

    /** Telecom names none, and no call to one is logged. */
    @Test fun anEmergencyNumberIsNoStranger() {
        assertEquals(true, known("112"))
    }

    @Test fun aContactIsKnown() {
        contacts.known[number] = 7L to "Mum"
        assertEquals(true, known())
    }

    /** A work profile's contact, which the lookup here does not see. */
    @Test fun aContactTelecomFoundIsKnown() {
        assertEquals(true, known(telecomName = "Mum"))
        assertEquals(false, known(telecomName = " "))
    }

    @Test fun aNumberTheUserCalledIsKnown() {
        // As it was dialled, however long ago, answered or not.
        log.add(t, CallLog.Calls.OUTGOING_TYPE, seconds = 0, number = "0501234567")
        assertEquals(true, known())
    }

    /** Ringing the user makes nobody known, whatever came of the call. */
    @Test fun aNumberThatOnlyCalledIsAStranger() {
        log.add(t, CallLog.Calls.INCOMING_TYPE, seconds = 60, number = number)
        log.add(t + 1, CallLog.Calls.MISSED_TYPE, number = number)
        log.add(t + 2, CallLog.Calls.MISSED_TYPE, seconds = 30, number = number)
        log.add(t + 3, CallLog.Calls.REJECTED_TYPE, number = number)
        log.add(t + 4, CallLog.Calls.OUTGOING_TYPE, seconds = 30, number = "+380507654321")
        assertEquals(false, known())
    }

    @Test fun aNumberCalledInAnAppIsKnown() {
        log.add(t, CallLog.Calls.OUTGOING_TYPE, seconds = 30, number = number, account = FakeCallLog.MEET)
        assertEquals(true, known())
    }

    @Test fun withoutEitherPermissionItCannotBeTold() {
        shadowOf(context).denyPermissions(Manifest.permission.READ_CALL_LOG)
        assertNull(known())
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG)
        shadowOf(context).denyPermissions(Manifest.permission.READ_CONTACTS)
        assertNull(known())
    }

    /** An app-ops tool's "ignore": granted still, and every lookup empty. */
    @Test fun aPermissionTakenBackInAppOpsCannotTell() {
        val ops = shadowOf(context.getSystemService(AppOpsManager::class.java))
        fun set(op: String, mode: Int) = ops.setMode(op, android.os.Process.myUid(), context.packageName, mode)
        for (op in listOf(AppOpsManager.OPSTR_READ_CALL_LOG, AppOpsManager.OPSTR_READ_CONTACTS)) {
            set(op, AppOpsManager.MODE_IGNORED)
            assertNull(op, known())
            set(op, AppOpsManager.MODE_ALLOWED)
            assertEquals(op, false, known())
        }
    }

    @Test fun aCallLogThatDoesNotAnswerCannotTell() {
        log.unanswering = true
        assertNull(known())
        // A contact can be told without it.
        contacts.known[number] = 7L to "Mum"
        assertEquals(true, known())
    }

    /** The rules on whose calls to record have looked the caller up already:
     *  the contacts are asked once a call. */
    @Test fun theContactsAreAskedOnceForTheRulesAndThis() {
        CallRules.setOtherNumbers(context, false)
        val cache = mutableMapOf<String, CallLogLookup.Contact>()
        assertEquals(false, CallRules.verdict(context, number, cache))
        assertEquals(false, KnownCallers.known(context, number, false, null, cache))
        assertEquals(1, contacts.asked)
    }
}

/** With no contacts provider at all, as in CallRulesVerdictTest: a lookup that
 *  failed is not "in no contact". */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class KnownCallersNoContactsTest {

    @Test fun contactsThatDoNotAnswerCannotTell() {
        val context = RuntimeEnvironment.getApplication()
        FakeCallLog.install()
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
        assertNull(KnownCallers.known(context, "+380501234567", false, null))
    }
}
