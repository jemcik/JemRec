package com.jemcik.jemrec.calls

import android.net.Uri
import com.jemcik.jemrec.calls.CallHistory.Kind
import com.jemcik.jemrec.calls.CallHistory.Logged
import com.jemcik.jemrec.calls.CallHistory.Status
import com.jemcik.jemrec.calls.CallLedger.Ledger
import com.jemcik.jemrec.calls.CallLedger.Recorded
import com.jemcik.jemrec.calls.CoverageHistory.State
import com.jemcik.jemrec.recordings.PlacesAnswered
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.RecordingStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.util.Date

/**
 * A call soon after another's recording: calling back, or a waiting call
 * picked up once the first is over. It is in the first one's file only if it
 * was up while the file ran - the recorder never closes a file with a call
 * up. By its beginning alone, and up to five seconds past the file's end, it
 * read "recorded" and played the call before (the Android 16 AVD,
 * 2026-12-30), and one that was not recorded at all was never told of.
 */
class QuickRedialTest {

    private val uri: Uri = Mockito.mock(Uri::class.java)
    private val t = 1_795_000_000_000L

    /** The first call's recording: outgoing, a minute long. */
    private val seconds = 60
    private val end = t + seconds * 1000L
    private val now = end + 60 * 60 * 1000L

    private val first = Logged(t - 4_000, seconds, Kind.OUTGOING, "Olivia Bennett", "+100", logged = end)

    /** Incoming, begun [after] the file's end, [ring] long before its answer,
     *  its row written as it ended; [stamp] where the row says something else. */
    private fun second(after: Long, talk: Int, ring: Long = 6_000, stamp: Long? = null) = Logged(
        end + after, talk, Kind.INCOMING, "Olivia Bennett", "+100",
        logged = stamp ?: (end + after + ring + talk * 1000L),
    )

    private val recording = Recording(
        name = RecordingStore.nameFor(Date(t), false), uri = uri, whenLabel = "", incoming = false,
        durationLabel = "", sizeLabel = "", durationMillis = seconds * 1000L,
    )

    private fun onTheTab(call: Logged, listed: Boolean = true, pending: List<Recorded> = emptyList()): Status =
        CallHistory.classify(
            listOf(first, call), if (listed) listOf(recording) else emptyList(), emptyList(),
            Ledger(listOf(Recorded(t, false, seconds)), emptySet()), listOf(0L to State.AUTOMATIC), now, pending,
        ).single { it.at == call.at }.status

    private fun toldOf(call: Logged): Boolean = MissedCalls.unrecorded(
        listOf(first, call).map { CallLogLookup.LoggedCall(it.at, it.seconds, it.incoming, "Olivia Bennett", logged = it.logged) },
        Ledger(listOf(Recorded(t, false, seconds)), emptySet()), emptyList(), coveredSince = 0L, now = now,
    ).any { it.at == call.at }

    /** They call back a second after the hang-up, and nothing recorded it. */
    @Test fun aCallBackThatWasNotRecordedSaysSo() {
        for (after in listOf(1L, 800L, 4_999L, 5_000L)) {
            val call = second(after, talk = 30)
            assertEquals("$after ms after", Status.NOT_RECORDED, onTheTab(call))
            assertEquals("$after ms after, the first deleted", Status.NOT_RECORDED, onTheTab(call, listed = false))
            assertTrue("$after ms after", toldOf(call))
        }
    }

    /** Its own file waiting to be saved: not recorded as the call before. */
    @Test fun aCallBackNotSavedYetIsNotTheCallBefore() {
        val call = second(800, talk = 30)
        assertEquals(Status.PENDING, onTheTab(call, pending = listOf(Recorded(call.at + 6_000, true, -1))))
    }

    /** Rang while the first was up, and picked up once it was over: a file of
     *  its own, or none. */
    @Test fun aWaitingCallPickedUpAfterTheFirstIsNotInItsFile() {
        val call = second(after = -3_000, talk = 30)
        assertEquals(Status.NOT_RECORDED, onTheTab(call))
        assertTrue(toldOf(call))
        assertEquals(Status.PENDING, onTheTab(call, pending = listOf(Recorded(call.at + 6_000, true, -1))))
    }

    /** What the tab says of [call], [own] what became of a file of its own,
     *  the first call's recording listed, in the bin or deleted. */
    private fun reads(
        call: Logged,
        ledger: Ledger = Ledger(emptyList(), emptySet()),
        pending: List<Recorded> = emptyList(),
        listed: List<Recording> = listOf(recording),
        binned: List<Recording> = emptyList(),
        answered: PlacesAnswered = PlacesAnswered(),
    ): Status = CallHistory.classify(
        listOf(first, call), listed, binned,
        ledger.copy(recordings = ledger.recordings + Recorded(t, false, seconds, place = "app")),
        listOf(0L to State.AUTOMATIC), now, pending, answered,
    ).single { it.at == call.at }.status

    private fun recordingOf(own: Recorded) = Recording(
        name = RecordingStore.nameFor(Date(own.startMillis), true), uri = uri, whenLabel = "", incoming = true,
        durationLabel = "", sizeLabel = "", durationMillis = own.seconds * 1000L, startUtc = own.startMillis,
    )

    /**
     * A call with a file of its own reads by that alone, whatever became of
     * it: recorded and since deleted, left out by the rules, dropped, with no
     * sound. A waiting call that could have been in the first one's by its
     * talk alone, which only its row's stamp says was answered after; and one
     * answered while the first was up, and cut out of its file. Read by the
     * first one's file, each said "Recorded" and played it - or, with that
     * deleted, "Recording deleted" of a call that never had one.
     */
    @Test fun aCallWithAFileOfItsOwnReadsByThatAlone() {
        val calls = mapOf(
            "picked up as the first ended" to second(after = -4_000, talk = 7),
            "answered while the first was up" to second(after = -40_000, talk = 20),
        )
        val nothing = Ledger(emptyList(), emptySet())
        for ((what, call) in calls) {
            val own = Recorded(call.at + 6_000, true, call.seconds)
            val first = mapOf(
                "listed" to Pair(listOf(recording), emptyList<Recording>()),
                "in the bin" to Pair(emptyList(), listOf(recording)),
                "deleted" to Pair(emptyList(), emptyList()),
            )
            for ((where, places) in first) {
                val (listed, binned) = places
                fun check(status: Status, ledger: Ledger, pending: List<Recorded> = emptyList(), alsoBinned: List<Recording> = emptyList()) =
                    assertEquals("$what, the first $where", status, reads(call, ledger, pending, listed, binned + alsoBinned))
                check(Status.PENDING, nothing, listOf(own.copy(seconds = -1)))
                check(Status.DELETED, nothing.copy(recordings = listOf(own)))
                check(Status.IN_TRASH, nothing.copy(recordings = listOf(own)), alsoBinned = listOf(recordingOf(own)))
                // In the bin past the ledger's week.
                check(Status.IN_TRASH, nothing, alsoBinned = listOf(recordingOf(own)))
                check(Status.SKIPPED, nothing.copy(skipped = listOf(own)))
                check(Status.HUNG_UP_BY_YOU, nothing.copy(hungUpByYou = listOf(own)))
                check(Status.GREETING_HANGUP, nothing.copy(greetingHangUps = listOf(own)))
                check(Status.GREETING_FAILED, nothing.copy(greetingFailures = listOf(own)))
                check(Status.TEST_CALL, nothing.copy(testCalls = listOf(own)))
                check(Status.RECORDING_OFF, nothing.copy(switchedOff = listOf(own)))
                check(Status.NOT_RECORDED, nothing.copy(noAudio = listOf(own.copy(seconds = 0))))
                // Nothing of its own: in the first one's, wherever that is.
                check(
                    when (where) { "listed" -> Status.RECORDED; "in the bin" -> Status.IN_TRASH; else -> Status.DELETED },
                    nothing,
                )
            }
            // Its own out of reach, the first one's there; and left out while
            // the first one's file still waits for its save.
            assertEquals(
                what, Status.OUT_OF_REACH,
                reads(call, nothing.copy(recordings = listOf(own.copy(place = "media"))), answered = PlacesAnswered(standard = false)),
            )
            assertEquals(what, Status.SKIPPED, CallHistory.classify(
                listOf(this.first, call), emptyList(), emptyList(), nothing.copy(skipped = listOf(own)),
                listOf(0L to State.AUTOMATIC), now, listOf(Recorded(t, false, -1)),
            ).single { it.at == call.at }.status)
        }
    }

    /** Not its own: a later call's file, that call's row gone from the log or
     *  not there yet; and a part joined mid-call, as the start of the call is
     *  in the first one's file, cut short with the recorder. */
    @Test fun anotherCallsFileOrALaterPartIsNoFileOfItsOwn() {
        val held = second(after = -40_000, talk = 20)
        val later = Recorded(end + 20_000, true, 30)
        assertEquals(Status.RECORDED, reads(held, Ledger(emptyList(), emptySet(), skipped = listOf(later))))
        assertEquals(Status.RECORDED, reads(held, pending = listOf(later.copy(seconds = -1))))
        // No stamp: its ring is not known, so by the log's end and 30 s on.
        assertEquals(Status.RECORDED, reads(held.copy(logged = 0), Ledger(emptyList(), emptySet(), skipped = listOf(later))))
        // And its own all the same where it rang longer than it talked.
        val brief = second(after = -20_000, talk = 5, stamp = 0)
        val left = Ledger(emptyList(), emptySet(), skipped = listOf(Recorded(brief.at + 6_000, true, 5)))
        assertEquals(Status.SKIPPED, reads(brief, left))
        val cutShort = second(after = -20_000, talk = 120)
        val part = Recorded(end + 30_000, true, 60, callAt = cutShort.at)
        assertEquals(Status.RECORDED, reads(cutShort, Ledger(listOf(part), emptySet())))
        // But read by its part where that is all there is of it.
        assertEquals(Status.DELETED, reads(cutShort, Ledger(listOf(part), emptySet()), listed = emptyList()))
    }

    /** The same of the bin: a later call's recording in it, that call's row
     *  gone from the log, says nothing of the call before. */
    @Test fun aLaterCallsRecordingInTheBinIsNoFileOfItsOwn() {
        val held = second(after = -40_000, talk = 20)
        assertEquals(Status.RECORDED, reads(held, binned = listOf(recordingOf(Recorded(end + 20_000, true, 30)))))
    }

    /** The recorder started again in the first call, with call waiting: a
     *  part of each. A call whose own part was left out, or is gone, is not in
     *  the other's - up at the revive, or rung since - and one that is there
     *  plays its own. */
    @Test fun aCallWithAPartOfItsOwnIsNotInTheOthersPart() {
        val revived = end + 30_000
        // The first call goes on for two minutes past the revive.
        val longer = first.copy(seconds = 210, logged = t + 210_000)
        val others = Recorded(revived, false, 120, callAt = first.at, place = "app")
        val othersPart = recording.copy(name = RecordingStore.nameFor(Date(revived), false), startUtc = revived, callAt = first.at, durationMillis = 120_000)
        for ((what, call) in mapOf(
            "up at the revive" to second(after = -20_000, talk = 120),
            "rung since" to second(after = 60_000, talk = 20),
        )) {
            val own = Recorded(maxOf(revived, call.at + 6_000), true, 20, callAt = call.at, place = "app")
            val ownPart = recordingOf(own).copy(callAt = call.at)
            // With nothing of the calls' start: that file was lost.
            fun read(ledger: Ledger, listed: List<Recording>, binned: List<Recording> = emptyList()) = CallHistory.classify(
                listOf(longer, call), listed, binned, ledger, listOf(0L to State.AUTOMATIC), now,
            ).single { it.at == call.at }
            for (listed in listOf(listOf(othersPart), emptyList())) {
                fun check(status: Status, ledger: Ledger, binned: List<Recording> = emptyList()) =
                    assertEquals("$what, the other's ${if (listed.isEmpty()) "deleted" else "listed"}", status, read(ledger, listed, binned).status)
                check(Status.SKIPPED, Ledger(listOf(others), emptySet(), skipped = listOf(own)))
                check(Status.DELETED, Ledger(listOf(others, own), emptySet()))
                check(Status.NOT_RECORDED, Ledger(listOf(others), emptySet(), noAudio = listOf(own.copy(seconds = 0))))
                check(Status.IN_TRASH, Ledger(listOf(others), emptySet()), listOf(ownPart))
            }
            // Its own left out, the other's in the bin.
            assertEquals(what, Status.SKIPPED, read(Ledger(listOf(others), emptySet(), skipped = listOf(own)), emptyList(), listOf(othersPart)).status)
            // Both there: its own, whichever comes first in the list, and
            // past the ledger's week, or after a reinstall, too.
            for (listed in listOf(listOf(othersPart, ownPart), listOf(ownPart, othersPart))) {
                assertEquals(what, ownPart, read(Ledger(listOf(others, own), emptySet()), listed).recording)
                assertEquals(what, ownPart, read(Ledger(emptyList(), emptySet()), listed).recording)
            }
            // With no part of its own, in the other's.
            assertEquals(what, Status.RECORDED, read(Ledger(listOf(others), emptySet()), listOf(othersPart)).status)
            assertEquals(what, Status.IN_TRASH, read(Ledger(listOf(others), emptySet()), emptyList(), listOf(othersPart)).status)
            assertEquals(what, Status.DELETED, read(Ledger(listOf(others), emptySet()), emptyList()).status)
        }
    }

    /** Call waiting, as ever: up while the file ran, so in it. */
    @Test fun aCallUpWhileTheFileRanIsInIt() {
        val held = listOf(
            "over before the end" to second(after = -40_000, talk = 20),
            // The recorder stops as the last of them ends; the ledger's length
            // is cut to the second.
            "the last to end" to second(after = -26_000, talk = 20),
            "its end a little past the file's noted one" to second(after = -24_000, talk = 20, ring = 6_000),
            // The recorder lost under it: its first 14 s are there.
            "the file cut short" to second(after = -20_000, talk = 120),
            // Written again since, by the phone app: the talk still fits.
            "its row written again" to second(after = -40_000, talk = 20, stamp = end + 90_000),
            // Nothing says when it was answered.
            "no stamp" to second(after = -3_000, talk = 30, stamp = 0),
            "a stamp of long after" to second(after = -3_000, talk = 30, stamp = end + 20 * 60_000),
        )
        for ((what, call) in held) {
            assertEquals(what, Status.RECORDED, onTheTab(call))
            assertEquals("$what, the recording deleted", Status.DELETED, onTheTab(call, listed = false))
            assertFalse(what, toldOf(call))
        }
    }

    /** Its talk by the file's noted end, up to 5 s past it for the lengths'
     *  rounding - where its row says it was answered later still. */
    @Test fun aTalkThatFitsIsInTheFileUpToFiveSecondsPastItsEnd() {
        assertEquals(Status.RECORDED, onTheTab(second(after = -5_000, talk = 10, ring = 6_000)))
        assertEquals(Status.NOT_RECORDED, onTheTab(second(after = -4_999, talk = 10, ring = 6_000)))
    }

    /** Answered in the file's last millisecond, and just after it. */
    @Test fun theAnswerDecidesWhereItsTalkDoesNotFit() {
        assertEquals(Status.RECORDED, onTheTab(second(after = -6_000, talk = 30, ring = 6_000)))
        assertEquals(Status.NOT_RECORDED, onTheTab(second(after = -6_000, talk = 30, ring = 6_001)))
    }

    /** A short one, or one nobody answered, says that: not the call before. */
    @Test fun aShortRedialIsNotTheCallBefore() {
        assertEquals(Status.TOO_SHORT, onTheTab(second(1_000, talk = 3)))
        assertFalse(toldOf(second(1_000, talk = 3)))
        val unanswered = Logged(end + 1_000, 0, Kind.OUTGOING, "Olivia Bennett", "+100", logged = end + 9_000)
        assertEquals(Status.NOT_CONNECTED, onTheTab(unanswered))
    }

    /** In the bin, the first recording takes no later call there with it. */
    @Test fun aCallBackIsNotInTheBinWithTheCallBefore() {
        val call = second(800, talk = 30)
        val calls = CallHistory.classify(
            listOf(first, call), emptyList(), listOf(recording),
            Ledger(listOf(Recorded(t, false, seconds)), emptySet()), listOf(0L to State.AUTOMATIC), now,
        ).associate { it.at to it.status }
        assertEquals(mapOf(first.at to Status.IN_TRASH, call.at to Status.NOT_RECORDED), calls)
    }

    /** Left out by the rules: said so, not "recorded" by the call before. */
    @Test fun aCallBackLeftOutByTheRulesSaysSo() {
        val call = second(800, talk = 30)
        val calls = CallHistory.classify(
            listOf(first, call), listOf(recording), emptyList(),
            Ledger(listOf(Recorded(t, false, seconds)), emptySet(), skipped = listOf(Recorded(call.at + 6_000, true, 30))),
            listOf(0L to State.AUTOMATIC), now,
        ).associate { it.at to it.status }
        assertEquals(mapOf(first.at to Status.RECORDED, call.at to Status.SKIPPED), calls)
    }
}
