package com.jemcik.jemrec.calls

import com.jemcik.jemrec.calls.CallRules.Contacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whose calls to record, for a number that can belong to several contacts, or
 *  to none, and when the chosen contacts could not be read. */
class CallRulesContactsTest {

    private val x = 1L
    private val y = 2L

    @Test fun aSharedNumberIsKeptIfAnyOfItsContactsIs() {
        // "Only these people": Y is chosen; the number is X's and Y's.
        assertTrue(CallRules.keeps(Contacts.ONLY, false, listOf(x, y), setOf(y)))
        // "All but these": X is left out; Y, with the same number, is not.
        assertTrue(CallRules.keeps(Contacts.ALL_BUT, false, listOf(x, y), setOf(x)))
        // Both left out: left out.
        assertFalse(CallRules.keeps(Contacts.ALL_BUT, true, listOf(x, y), setOf(x, y)))
    }

    @Test fun chosenContactsThatCouldNotBeReadLeaveNothingOut() {
        assertTrue(CallRules.keeps(Contacts.ONLY, false, listOf(x), null))
        assertTrue(CallRules.keeps(Contacts.ALL_BUT, false, listOf(x), null))
    }

    @Test fun aNumberInNoContactIsOtherNumbers() {
        assertTrue(CallRules.keeps(Contacts.ONLY, true, emptyList(), setOf(x)))
        assertFalse(CallRules.keeps(Contacts.ONLY, false, emptyList(), setOf(x)))
    }

    /** What Settings and Copy a report say the rules come to is what the rules
     *  do: asked of a number in no contact, of each chosen contact and of
     *  one not chosen. "None" read as "every call" would be issue #186 again. */
    @Test fun whatTheyComeToIsWhatTheyDo() {
        for (contacts in Contacts.entries) for (others in listOf(true, false)) for (n in 0..2) {
            val chosen = (1L..n).toSet()
            val kept = (listOf(emptyList<Long>(), listOf(99L)) + chosen.map { listOf(it) })
                .map { CallRules.keeps(contacts, others, it, chosen) }
            val lets = when {
                kept.all { it } -> CallRules.Lets.ALL
                kept.none { it } -> CallRules.Lets.NONE
                else -> CallRules.Lets.SOME
            }
            assertEquals("$contacts, others $others, $n chosen", lets, CallRules.lets(contacts, others, n))
        }
    }

    @Test fun allAndNoneNeedNoChosenContacts() {
        assertTrue(CallRules.keeps(Contacts.ALL, false, listOf(x), null))
        assertFalse(CallRules.keeps(Contacts.NONE, true, listOf(x), null))
    }
}
