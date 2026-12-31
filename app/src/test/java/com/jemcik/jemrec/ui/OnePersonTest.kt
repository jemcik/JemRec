package com.jemcik.jemrec.ui

import android.net.Uri
import com.jemcik.jemrec.calls.CallHistory
import com.jemcik.jemrec.calls.CallLogRows
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.appCall
import com.jemcik.jemrec.text.EnglishText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** Who is the same person ("All calls with ..."). On Robolectric for
 *  Android's own number library, which reads a number's country. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class OnePersonTest {
    @get:Rule val english = EnglishText()

    private var made = 0

    private fun row(caller: String?, number: String? = null, file: String = "r${made++}.ogg") = Recording(
        name = file, uri = Uri.parse("jemrec-test://$file"), whenLabel = "Today, 16:02", incoming = true,
        durationLabel = "4:12", sizeLabel = "0.7 MB", caller = caller, number = number,
    )

    /** The rows of [all] with the person [of] is with. */
    private fun with(of: Recording, all: List<Recording>, country: String? = "ua"): List<Recording> =
        recordingsWith(all, Person.of(of.caller, of.number, country)!!)

    /** Every two of [rows] are one person's, whichever is asked from. */
    private fun together(vararg rows: Recording, country: String? = "ua") = rows.forEach { of ->
        assertEquals("from ${of.caller} ${of.number}", rows.toList(), with(of, rows.toList() + row("Somebody Else", "+12025550147"), country))
    }

    private fun apart(a: Recording, b: Recording, country: String? = "ua") {
        assertEquals(listOf(a), with(a, listOf(a, b), country))
        assertEquals(listOf(b), with(b, listOf(a, b), country))
    }

    // ---- by name and by number

    @Test fun aContactsTwoNumbersAndMessengerCallsAreOnePersons() = together(
        row("Olivia Bennett", "+380501234567"),
        row("Olivia Bennett", "+380441112233"),
        row("Olivia Bennett", file = "20261021_160200_in_whatsapp.ogg"),
        row("olivia bennett"),
    )

    /** From a call with no name too: the list is the same whichever of their
     *  calls it is asked from. */
    @Test fun oneNumberWrittenManyWaysIsOnePersons() = together(
        row("Olivia Bennett", "+380501234567"),
        row("0501234567", "0501234567"),
        row("050 123 45 67"),
        row("+38 (050) 123-45-67", "+380501234567"),
        row("380501234567", "380501234567"),
        row("#31#0501234567", "#31#0501234567"),
        row("0501234567,123", "0501234567,123"),
        // And what another of their names leads to.
        row("Olivia Bennett", "+380441112233"),
        row("0441112233"),
    )

    /** By their last seven digits, 0501234567 was both of these, and by it
     *  they were one person (tried 2026-12-30). */
    @Test fun numbersWithTheSameEndAreTwoPersons() {
        val olivia = row("Olivia Bennett", "+380501234567")
        val local = row("0501234567", "0501234567")
        val marcus = row("Marcus Chen", "+380671234567")
        val all = listOf(olivia, local, marcus)
        assertEquals(listOf(olivia, local), with(olivia, all))
        assertEquals(listOf(olivia, local), with(local, all))
        assertEquals(listOf(marcus), with(marcus, all))
    }

    @Test fun aNumberIsReadByThePhonesCountry() {
        together(row("8 916 123-45-67"), row("+79161234567"), country = "ru")
        together(row("312345"), row("+298312345"), country = "fo")
        // Abroad, or with no SIM, only as it is written.
        apart(row("0501234567"), row("+380501234567"), country = "fo")
        apart(row("0501234567"), row("+380501234567"), country = null)
        together(row("0501234567"), row("050 123 45 67"), country = null)
    }

    @Test fun aShortNumberIsOnlyItself() {
        apart(row("477", "477"), row("0501234477", "0501234477"))
        apart(row("477", "477"), row("1477", "1477"))
        apart(row("*86", "*86"), row("86", "86"))
        together(row("477", "477"), row("477"))
    }

    /** An address, or a name in the number's place, is not its digits. */
    @Test fun whatIsNoNumberIsComparedAsItStands() {
        apart(row("alice2@example.org", "alice2@example.org"), row("2", "2"))
        together(row("alice2@example.org", "alice2@example.org"), row("Alice", "alice2@example.org"))
    }

    /** Known limits, each looked at in the plan: one name for two contacts,
     *  one number for two people, and a name only a messenger has. */
    @Test fun whatTheRowsCannotTellApart() {
        together(row("Olivia", "+380501234567"), row("Olivia", "+390612345678"))
        together(row("Home", "+380441112233"), row("Home", "+380441112233"))
        apart(row("Olivia Bennett", "+380501234567"), row("Liv"))
    }

    // ---- what became of the contact since

    @Test fun aContactRenamedSinceIsFoundByTheNumber() {
        val now = row("Olivia Hart", "+380501234567")
        val oldFile = row("Olivia Bennett", "0501234567")
        val oldMessenger = row("Olivia Bennett")
        // Nothing ties the messenger's to the new name...
        apart(now, oldMessenger)
        // ...but a file that has the old name and the number.
        together(now, oldFile, oldMessenger)
    }

    /** Named by number or by the caller: what is in the file's name is all
     *  there is of a call older than the call log. */
    @Test fun aFilesNameIsEnough() {
        val byNumber = "20261021_160200_in_+380501234567.ogg"
        assertEquals("+380501234567", FileNames.parse(byNumber)?.caller)
        together(row("+380501234567", file = byNumber), row("Olivia Bennett", "0501234567"))
        // A file cannot hold every name: this is what it has instead.
        val kept = FileNames.clean("A/B Plumbing: 24_7")!!
        assertEquals("A B Plumbing 24 7", kept)
        together(row("A/B Plumbing: 24_7", "+380501234567"), row(kept))
        val long = "A Contact With A Name Longer Than Any File Of Ours Would Ever Keep Whole"
        together(row(long, "+380501234567"), row(FileNames.clean(long)))
    }

    @Test fun aNameIsANameHoweverItIsWritten() {
        together(row("\uD83D\uDE42", "+380501234567"), row("\uD83D\uDE42"))
        // One letter and its accent, or the two apart, as some keyboards and
        // file systems have it.
        together(row("Zo\u00EB"), row("Zoe\u0308"))
        // The marks a Hebrew name may carry.
        together(row("\u05D3\u05E0\u05D4"), row("\u2067\u05D3\u05E0\u05D4\u2069"))
        // Capitals by no language's own rule: Turkish has two letters I.
        together(row("ISTANBUL OFFICE"), row("istanbul office"))
    }

    /** A contact saved as digits, beside a number that is not they. */
    @Test fun aContactNamedWithANumberIsThatContact() {
        val saved = row("477", "+380501234567")
        together(saved, row("0501234567", "0501234567"))
        apart(saved, row("477", "477"))
    }

    // ---- nobody

    @Test fun aHiddenNumberOrNobodyNamedIsNoPerson() {
        assertNull(Person.of(null, null, "ua"))
        assertNull(Person.of(CallLogRows.UNKNOWN, null, "ua"))
        assertNull(Person.of(appCall("Viber"), null, "ua"))
        assertNull(Person.of(appCall(com.jemcik.jemrec.calls.VoipApps.otherLabel), null, "ua"))
        assertEquals("Viber", Person.of("Viber", null, "ua")?.caller)
    }

    @Test fun nobodysRowsAreInNoPersonsList() {
        val olivia = row("Olivia Bennett", "+380501234567")
        val nobody = listOf(row(null), row(null), row(CallLogRows.UNKNOWN), row(CallLogRows.UNKNOWN), row(appCall("Viber")))
        assertEquals(listOf(olivia), with(olivia, nobody + olivia))
    }

    // ---- the two lists

    @Test fun theCallsTabsRowsAreMatchedTheSameWay() {
        fun call(label: String, number: String?) = CallHistory.Call(
            at = made++.toLong(), seconds = 10, kind = CallHistory.Kind.INCOMING, label = label, number = number,
            favorite = false, recording = null, status = CallHistory.Status.NO_RECORDING,
        )
        val calls = listOf(
            call("Olivia Bennett", "+380501234567"), call("0501234567", "0501234567"),
            call("Marcus Chen", "+380671234567"), call(CallLogRows.UNKNOWN, null),
        )
        assertEquals(calls.take(2), callsWith(calls, Person("0501234567", "0501234567", "ua")))
        assertEquals(calls.take(2), filterCalls(calls, CallsNarrowing(person = Person("Olivia Bennett", "+380501234567", "ua"))))
        // And the search looks among them only.
        assertEquals(listOf(calls[1]), filterCalls(calls, CallsNarrowing(person = Person("Olivia Bennett", null, "ua"), query = "0501")).takeLast(1))
        assertEquals(emptyList<CallHistory.Call>(), filterCalls(calls, CallsNarrowing(person = Person("Olivia Bennett", null, "ua"), query = "Marcus")))
    }

    /** The chips' own rule: not for the one call there is with them, nor where
     *  every call is. */
    @Test fun itIsOfferedOnlyWhereItWouldChangeTheList() {
        val olivia = Person("Olivia Bennett")
        fun worth(vararg callers: String) = worthNarrowing(callers.map { row(it) }, olivia) { it.party() }
        assertTrue(worth("Olivia Bennett", "Olivia Bennett", "Marcus Chen"))
        assertFalse(worth("Olivia Bennett", "Marcus Chen"))
        assertFalse(worth("Olivia Bennett", "Olivia Bennett"))
        assertFalse(worth("Marcus Chen", "Priya Raman"))
        assertFalse(worth())
    }

    /** Two thousand rows, as many as the lists' own speed was measured with
     *  (1.19.2): within what a tap may take, with room for a slow machine. */
    @Test fun twoThousandRowsAreNoWait() {
        val many = List(2_000) { i -> row("Person ${i % 300}", "+38050%07d".format(i % 300 * 7_919).takeIf { i % 3 != 0 }) }
        repeat(3) { with(many[it], many) }
        val from = System.nanoTime()
        assertEquals(many.filterIndexed { i, _ -> i % 300 == 7 }, with(many[7], many))
        val ms = (System.nanoTime() - from) / 1_000_000
        assertTrue("$ms ms", ms < 250)
    }

    // ---- the phone's country

    @Test fun theSimsCountryGoesBeforeTheNetworks() {
        val app = RuntimeEnvironment.getApplication()
        val telephony = shadowOf(app.getSystemService(android.telephony.TelephonyManager::class.java))
        telephony.setSimCountryIso("ua")
        telephony.setNetworkCountryIso("pl")
        assertEquals("ua", phoneCountry(app))
        telephony.setSimCountryIso("")
        assertEquals("pl", phoneCountry(app))
        telephony.setNetworkCountryIso("")
        assertNull(phoneCountry(app))
    }
}
