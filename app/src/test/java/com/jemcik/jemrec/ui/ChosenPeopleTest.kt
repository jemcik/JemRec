package com.jemcik.jemrec.ui

import android.Manifest
import android.content.ContentUris
import android.provider.ContactsContract
import com.jemcik.jemrec.calls.CallRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import kotlin.random.Random

/** The people of Whose calls to record on their way to another phone: their
 *  numbers out, and who has them there. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class ChosenPeopleTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var book: FakeAddressBook

    @Before fun aPhone() {
        SettingsPhone.fresh(context)
        shadowOf(context).grantPermissions(Manifest.permission.READ_CONTACTS)
        book = FakeAddressBook.install()
    }

    private fun choose(vararg ids: Long) =
        ids.forEach { assertTrue(CallRules.add(context, ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, it))) }

    @Test fun eachPersonsNumbersWithTheCountryCodeWhereKnown() {
        book.add(1, "Mum", "050 123-45-67" to "+380501234567", "(044) 111 22 33" to "+380441112233", "0501234567" to "+380501234567")
        book.add(2, "Taxi", "579" to null)
        book.add(3, "Office", "044 222 33 44,12" to null)
        book.add(4, "No number")
        choose(1, 2, 3, 4)
        assertEquals(
            setOf(listOf("+380501234567", "+380441112233"), listOf("579"), listOf("0442223344")),
            ChosenPeople.numbers(context)!!.toSet(),
        )
    }

    /** Not read is not "nobody", whichever question goes unanswered: a file
     *  short of one of them would leave their calls out without a word. */
    @Test fun contactsThatStopAnsweringGiveNoList() {
        book.add(1, "Ann", "0501234567" to "+380501234567")
        book.add(2, "Bob", "0671234567" to "+380671234567")
        choose(1, 2)
        var answers = 0
        while (true) {
            book.answers = answers
            val numbers = ChosenPeople.numbers(context)
            if (numbers?.size == 2) break
            assertNull("after $answers answers: $numbers", numbers)
            check(++answers < 50)
        }
        assertEquals("a lookup and the numbers of each", 4, answers)
        book.answers = Int.MAX_VALUE
        shadowOf(context).denyPermissions(Manifest.permission.READ_CONTACTS)
        assertNull(ChosenPeople.numbers(context))
        assertNull(ChosenPeople.find(context, listOf(listOf("+380501234567"))))
    }

    @Test fun eachIsFoundByAnyOfTheirNumbers() {
        book.add(11, "Mum", "0441112233" to "+380441112233")
        book.add(12, null, "0671234567" to "+380671234567")
        val looked = ChosenPeople.find(
            context, listOf(listOf("+380501234567", "+380441112233"), listOf("+380671234567"), listOf("+380931234567", "+380931234568")),
        )!!
        assertEquals(listOf(ChosenPeople.Person(11, "Mum"), ChosenPeople.Person(12, "Unnamed contact")), looked.found)
        assertEquals(listOf("+380931234567"), looked.missing)
    }

    /** A landline two people share brings in the one it is asked about: who
     *  has the most of the numbers. */
    @Test fun aSharedNumberDoesNotBringInTheOther() {
        book.add(1, "Dad", "0441112233" to "+380441112233", "0509999999" to "+380509999999")
        book.add(2, "Mum", "0441112233" to "+380441112233", "0501234567" to "+380501234567")
        val looked = ChosenPeople.find(context, listOf(listOf("+380441112233", "+380501234567")))!!
        assertEquals(listOf("Mum"), looked.found.map { it.name })
        // Two in the file who are one contact here: that one, once.
        val one = ChosenPeople.find(context, listOf(listOf("+380509999999"), listOf("+380441112233", "+380509999999")))!!
        assertEquals(listOf("Dad"), one.found.map { it.name })
        assertEquals(emptyList<String>(), one.missing)
    }

    /** One number, two contacts, and nothing else to go by: one of them,
     *  and the same one each time. */
    @Test fun ofTwoWhoTieTheFirstIsTaken() {
        book.add(5, "Office", "0441112233" to "+380441112233")
        book.add(6, "Office again", "0441112233" to "+380441112233")
        val looked = ChosenPeople.find(context, listOf(listOf("+380441112233")))!!
        assertEquals(listOf(5L), looked.found.map { it.id })
    }

    /** Whoever could be another moves over for one who could not: Dad, by
     *  the landline Mum has too, before Mum by her mobile. */
    @Test fun noOneTakesTheOnlyContactAnotherHas() {
        book.add(1, "Mum", "0441112233" to "+380441112233", "0501234567" to "+380501234567")
        book.add(2, "Dad", "0441112233" to "+380441112233")
        val looked = ChosenPeople.find(context, listOf(listOf("+380441112233"), listOf("+380501234567")))!!
        assertEquals(listOf("Dad", "Mum"), looked.found.map { it.name })
        // In a ring, each with two they could be.
        val ring = ChosenPeople.match(listOf(listOf("a"), listOf("b"), listOf("c")), mapOf("a" to listOf(1, 2), "b" to listOf(2, 3), "c" to listOf(1, 2)))
        assertEquals(setOf(1L, 2L, 3L), ring.contacts.toSet())
    }

    /** Mum and Dad of one landline, and only Mum in the contacts here: Dad
     *  is missing, by the number nobody has, whichever the file has first.
     *  He was neither found nor missing, and nothing said so. */
    @Test fun whoSharesANumberWithSomeoneFoundIsStillMissing() {
        book.add(1, "Mum", "0441112233" to "+380441112233", "0501234567" to "+380501234567")
        val mum = listOf("+380441112233", "+380501234567")
        val dad = listOf("+380441112233", "+380671234567")
        for (people in listOf(listOf(mum, dad), listOf(dad, mum))) {
            val looked = ChosenPeople.find(context, people)!!
            assertEquals(listOf("Mum"), looked.found.map { it.name })
            assertEquals(listOf("+380671234567"), looked.missing)
        }
    }

    /** Dad has more numbers in Mum's contact here than in his own: his own is
     *  still him, and he is not called missing. */
    @Test fun whoHasAContactOfTheirOwnIsNotMissing() {
        book.add(1, "Mum", "0441112233" to "+380441112233", "0442223344" to "+380442223344", "0501234567" to "+380501234567")
        book.add(2, "Dad", "0671234567" to "+380671234567")
        val mum = listOf("+380441112233", "+380442223344", "+380501234567")
        val dad = listOf("+380441112233", "+380442223344", "+380931234567", "+380671234567")
        for (people in listOf(listOf(mum, dad), listOf(dad, mum))) {
            val looked = ChosenPeople.find(context, people)!!
            assertEquals(setOf("Mum", "Dad"), looked.found.map { it.name }.toSet())
            assertEquals(emptyList<String>(), looked.missing)
            assertEquals(mapOf(2L to listOf("+380931234567")), looked.apart)
        }
    }

    /** Found by a shared landline alone, the contact is somebody else: the
     *  number that is in no contact found is given with the name. One that is
     *  in another found contact goes by the rule, and is not. */
    @Test fun theNumbersOfSomeoneFoundThatNoContactFoundHas() {
        book.add(1, "Mum", "0441112233" to "+380441112233", "0501234567" to "+380501234567")
        val dad = listOf("+380441112233", "+380671234567")
        val looked = ChosenPeople.find(context, listOf(dad))!!
        assertEquals(listOf("Mum"), looked.found.map { it.name })
        assertEquals(mapOf(1L to listOf("+380671234567")), looked.apart)
        book.add(2, "Work", "0671234567" to "+380671234567", "0672223344" to "+380672223344", "0673334455" to "+380673334455")
        val both = ChosenPeople.find(context, listOf(dad + "+380501234567", listOf("+380671234567", "+380672223344", "+380673334455")))!!
        assertEquals(setOf("Mum", "Work"), both.found.map { it.name }.toSet())
        assertEquals(emptyMap<Long, List<String>>(), both.apart)
    }

    /** Of any people and any contacts: nobody's contact twice, and everyone
     *  either has one of their own, or is missing by a number no contact has,
     *  or has every number in a contact found. By chance and by the same one
     *  each time; small, so that numbers are shared a lot. */
    @Test fun nobodyIsDroppedWithoutAWord() {
        val chance = Random(164)
        val ways = IntArray(3)
        repeat(20_000) {
            val numbers = List(chance.nextInt(1, 7)) { "$it" }
            fun some(most: Int) = numbers.shuffled(chance).take(chance.nextInt(1, most + 1))
            val people = List(chance.nextInt(1, 6)) { some(4) }
            val contacts = (1L..chance.nextLong(1, 6)).associateWith { some(4) }
            val having = numbers.associateWith { n -> contacts.filterValues { n in it }.keys.toList() }
            val match = ChosenPeople.match(people, having)
            val case = "$people among $contacts: ${match.contacts}, missing ${match.missing}"
            val found = match.contacts.filterNotNull()
            assertEquals(case, found.distinct(), found)
            val missing = match.missing.toMutableList()
            for ((person, contact) in people.zip(match.contacts)) {
                // No contact of theirs is passed over for "missing".
                if (contact == null) for (ids in person.map(having::getValue)) assertTrue(case, ids.isEmpty() || ids.any { it in found })
            }
            people.zip(match.contacts).forEach { (person, contact) ->
                when {
                    contact != null -> ways[0] += 1.also { assertTrue(case, person.any { contact in having.getValue(it) }) }
                    person.any { having.getValue(it).isEmpty() } ->
                        ways[1] += 1.also { assertTrue(case, missing.remove(person.first { having.getValue(it).isEmpty() })) }
                    else -> ways[2] += 1.also { assertTrue(case, person.all { n -> having.getValue(n).any { it in found } }) }
                }
            }
            assertEquals(case, emptyList<String>(), missing)
        }
        assertTrue("each way met: ${ways.toList()}", ways.all { it > 100 })
    }

    @Test fun contactsThatStopAnsweringFindNobody() {
        book.add(1, "Ann", "0501234567" to "+380501234567")
        book.add(2, "Bob", "0671234567" to "+380671234567")
        val people = listOf(listOf("+380501234567"), listOf("+380671234567"))
        for (answers in 0..3) {
            book.answers = answers
            assertNull("after $answers", ChosenPeople.find(context, people))
        }
        book.answers = 4
        assertEquals(2, ChosenPeople.find(context, people)!!.found.size)
    }

    /** Two chosen contacts joined since are one person, with two links. */
    @Test fun twoContactsJoinedAreOnePerson() {
        book.add(1, "Ann", "0501234567" to "+380501234567")
        book.add(2, "Ann (work)", "0671234567" to "+380671234567")
        book.add(3, "Cid", "0931234567" to "+380931234567")
        choose(1, 2, 3)
        book.join(1, 2)
        assertEquals("one person, once", 2, ChosenPeople.numbers(context)!!.size)
        assertEquals(2, ChosenPeople.count(context))
    }

    /** Caller ID hidden for one call is dialled in front of the number, and
     *  is none of it: whose only number is kept so was left out. */
    @Test fun aNumberSavedWithItsCallerIdHiddenIsTheNumber() {
        book.add(1, "Ann", "*31#+380501234567" to null)
        book.add(2, "Bob", "#31#0671234567" to null)
        choose(1, 2)
        assertEquals(setOf(listOf("+380501234567"), listOf("0671234567")), ChosenPeople.numbers(context)!!.toSet())
    }

    /** Nobody chosen needs no contacts to say so. */
    @Test fun nobodyChosenIsNobodyLeftOut() {
        shadowOf(context).denyPermissions(Manifest.permission.READ_CONTACTS)
        assertEquals(emptyList<List<String>>(), ChosenPeople.numbers(context))
    }

    /** Two chosen who share a number are two here as well, whichever the
     *  contacts name first: as one, "all but" let the other's calls in. */
    @Test fun twoWhoShareANumberAreBothFound() {
        val landline = "0441112233" to "+380441112233"
        book.add(1, "Office", landline)
        book.add(2, "Office again", landline)
        assertEquals(listOf(1L, 2L), ChosenPeople.find(context, listOf(listOf("+380441112233"), listOf("+380441112233")))!!.found.map { it.id })
        // Grandma is not taken for Mum, who alone has both numbers; the
        // file's order is kept.
        book.contacts.clear()
        book.add(3, "Mum", landline, "0501234567" to "+380501234567")
        book.add(4, "Grandma", landline)
        val looked = ChosenPeople.find(context, listOf(listOf("+380441112233"), listOf("+380441112233", "+380501234567")))!!
        assertEquals(listOf("Grandma", "Mum"), looked.found.map { it.name })
        assertEquals(emptyList<String>(), looked.missing)
    }

    /** The links CallRules would make of them, or none at all: one short
     *  would be rules without that person. */
    @Test fun linksToAllOfThemOrNone() {
        book.add(2, "Bob", "0671234567" to "+380671234567")
        book.add(3, "Cid", "0931234567" to "+380931234567")
        choose(2, 3)
        val people = listOf(ChosenPeople.Person(2, "Bob"), ChosenPeople.Person(3, "Cid"))
        assertEquals(ChosenPeople.links(context), ChosenPeople.linksTo(context, people))
        for (answers in 0..1) {
            book.answers = answers
            assertNull("after $answers", ChosenPeople.linksTo(context, people))
        }
        book.answers = Int.MAX_VALUE
        assertNull(ChosenPeople.linksTo(context, people + ChosenPeople.Person(9, "Gone")))
    }
}
