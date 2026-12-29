package com.jemcik.jemrec.recordings

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.Mockito

/** Which recordings are one call's parts, and their numbers (PartNumbers). */
class PartNumbersTest {

    private val uri: Uri = Mockito.mock(Uri::class.java)
    private val call = 1_795_000_000_000L
    private val s = 1_000L

    /** A recording begun [at] - a part when [part], joined to the call
     *  begun [callAt] when that is given - told by [name] here, under a name
     *  JemRec gives a phone call. */
    private fun rec(name: String, at: Long, part: Boolean = true, callAt: Long? = null, incoming: Boolean = true, ms: Long = 0) =
        Recording(
            name = "20261118_120000_${if (incoming) "in" else "out"}_$name.ogg", uri = uri, whenLabel = "", incoming = incoming, durationLabel = "", sizeLabel = "",
            durationMillis = ms, startUtc = at, callAt = callAt, part = part,
        )

    private fun places(list: List<Recording>) =
        PartNumbers.numbered(list).associate { it.parsedName?.caller to it.partOf?.let { p -> "${p.index} of ${p.of}" } }

    @Test fun aCallInTwoPartsIsNumberedByStart() {
        val first = rec("first", call + 5 * s)
        val second = rec("second", call + 300 * s, callAt = call)
        assertEquals(mapOf("first" to "1 of 2", "second" to "2 of 2"), places(listOf(second, first)))
    }

    /** Newest first, as the list has them (RecordingLibrary). */
    @Test fun aCallInThreePartsCountsEach() {
        val list = listOf(
            rec("c", call + 600 * s, callAt = call),
            rec("b", call + 200 * s, callAt = call),
            rec("a", call + 5 * s),
        )
        assertEquals(mapOf("a" to "1 of 3", "b" to "2 of 3", "c" to "3 of 3"), places(list))
    }

    /** Stopped early with the rest unrecorded, or joined with nothing
     *  before it: no other to count it against. */
    @Test fun aPartAloneIsNotNumbered() {
        val list = listOf(rec("early", call + 5 * s), rec("joined", call + 3_600 * s, callAt = call + 3_500 * s))
        assertEquals(mapOf("early" to null, "joined" to null), places(list))
    }

    /** Joined parts with nothing before them are still one call's. */
    @Test fun joinedPartsAloneAreOneCall() {
        val list = listOf(rec("b", call + 200 * s, callAt = call), rec("c", call + 600 * s, callAt = call))
        assertEquals(mapOf("b" to "1 of 2", "c" to "2 of 2"), places(list))
    }

    /** A later call's recording stopped early - a part too, and inside the
     *  window the list's labels go by - began after this call's joined part:
     *  not one of this call's. */
    @Test fun aLaterCallStoppedEarlyIsNotCountedIn() {
        val list = listOf(
            rec("first", call + 5 * s),
            rec("joined", call + 60 * s, callAt = call),
            rec("later", call + 120 * s),
        )
        assertEquals(mapOf("first" to "1 of 2", "joined" to "2 of 2", "later" to null), places(list))
    }

    /** Its first part not in the list - in the trash - and a later call's
     *  stopped early the only one in the window: still not this call's,
     *  for it began after this call's joined part. */
    @Test fun aLaterCallStoppedEarlyIsNotTakenForAMissingFirst() {
        val list = listOf(rec("later", call + 120 * s), rec("joined", call + 60 * s, callAt = call))
        assertEquals(mapOf("later" to null, "joined" to null), places(list))
    }

    /** Of two that could be the call's first part, the one closest to its
     *  start: an earlier call's that stopped early just before it is not. */
    @Test fun theFirstPartIsTheOneClosestToTheCallsStart() {
        val list = listOf(
            rec("earlier", call - 20 * s),
            rec("first", call + 5 * s),
            rec("joined", call + 300 * s, callAt = call),
        )
        assertEquals(mapOf("earlier" to null, "first" to "1 of 2", "joined" to "2 of 2"), places(list))
    }

    @Test fun aPartTheOtherWayIsAnotherCalls() {
        val list = listOf(rec("first", call + 5 * s, incoming = false), rec("joined", call + 300 * s, callAt = call))
        assertEquals(mapOf("first" to null, "joined" to null), places(list))
    }

    /** One begun before the window - more than 30 s before the call - is
     *  not its part (CallMatch.sameCall). */
    @Test fun aPartBeforeTheCallsWindowIsNotItsFirst() {
        val list = listOf(rec("before", call - 40 * s), rec("joined", call + 300 * s, callAt = call))
        assertEquals(mapOf("before" to null, "joined" to null), places(list))
    }

    @Test fun aWholeRecordingIsNeverAPart() {
        val list = listOf(rec("whole", call + 5 * s, part = false), rec("joined", call + 300 * s, callAt = call))
        assertEquals(mapOf("whole" to null, "joined" to null), places(list))
    }

    /** Two calls, each in parts, each counted on its own. */
    @Test fun twoCallsInPartsAreCountedApart() {
        val other = call + 3_600 * s
        val list = listOf(
            rec("a1", call + 5 * s),
            rec("a2", call + 300 * s, callAt = call),
            rec("b1", other + 5 * s),
            rec("b2", other + 300 * s, callAt = other),
        )
        assertEquals(mapOf("a1" to "1 of 2", "a2" to "2 of 2", "b1" to "1 of 2", "b2" to "2 of 2"), places(list))
    }

    /** A first part one call's and the other's by the window: counted once,
     *  for the call that began first, in whatever order the list has them
     *  (a call waiting lands in the first's recording, so two such calls each
     *  in parts are rare, not impossible). */
    @Test fun aFirstPartIsCountedForOneCallOnly() {
        val later = call + 20 * s
        val list = listOf(
            rec("b2", call + 400 * s, callAt = later),
            rec("a2", call + 300 * s, callAt = call),
            rec("first", call + 5 * s),
        )
        assertEquals(mapOf("b2" to null, "a2" to "2 of 2", "first" to "1 of 2"), places(list))
    }

    /** An earlier call's stopped early, 20 s before a call whose own first
     *  part is not in the list: it ended before that call began, so it is
     *  not its first. Its length unknown, it still could be (1.14's review
     *  round 1). */
    @Test fun aPartThatEndedBeforeTheCallIsNotItsFirst() {
        val ended = listOf(rec("earlier", call - 20 * s, ms = 15 * s), rec("joined", call + 300 * s, callAt = call))
        assertEquals(mapOf("earlier" to null, "joined" to null), places(ended))
        val through = listOf(rec("first", call - 20 * s, ms = 25 * s), rec("joined", call + 300 * s, callAt = call))
        assertEquals(mapOf("first" to "1 of 2", "joined" to "2 of 2"), places(through))
        val unknown = listOf(rec("first", call - 20 * s), rec("joined", call + 300 * s, callAt = call))
        assertEquals(mapOf("first" to "1 of 2", "joined" to "2 of 2"), places(unknown))
    }

    /** Nothing to number: the same list back, untouched and in its order. */
    @Test fun noPartsLeaveTheListAsItWas() {
        val list = listOf(rec("x", call, part = false), rec("y", call + 60 * s, part = false))
        assertSame(list, PartNumbers.numbered(list))
        assertNull(PartNumbers.numbered(listOf(rec("x", call))).single().partOf)
    }
}
