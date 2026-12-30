package com.jemcik.jemrec.contract

import com.jemcik.jemrec.answering.AnswerDiagnostics
import com.jemcik.jemrec.answering.Greeting
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.recorder.DaemonClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The replies in shellserver/tests/fixtures/protocol.txt, still spoken by both
 * sides.
 *
 * The app and the recorder each write the protocol by hand, and the app never
 * compiles the recorder's sources: a reply reworded on one side compiles, and
 * every test of the side it was changed on passes. This checks the text each
 * side has for every reply, and reads every example with the app's own
 * parsers; the recorder's WireTest builds every example with its own Wire.
 */
class ProtocolTest {

    private data class Reply(val command: String, val app: String, val recorder: String, val example: String)

    private val replies: List<Reply> = Repo.text("shellserver/tests/fixtures/protocol.txt").lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line ->
            val columns = line.split('\t')
            check(columns.size == 4) { "not four tab-separated columns: $line" }
            Reply(columns[0], columns[1], columns[2], columns[3])
        }

    @Test
    fun theRecorderStillWritesEveryReply() {
        val gone = replies.filter { it.recorder !in Repo.recorder }.map { "${it.command}: ${it.recorder}" }
        assertTrue("No longer in shellserver/src:\n" + gone.joinToString("\n"), gone.isEmpty())
    }

    @Test
    fun theAppStillReadsEveryReply() {
        val gone = replies.filter { it.app != "-" && it.app !in Repo.app }.map { "${it.command}: ${it.app}" }
        assertTrue("No longer in app/src/main:\n" + gone.joinToString("\n"), gone.isEmpty())
    }

    @Test
    fun everyCommandTheAppSendsHasItsReplies() {
        // The app's command bytes (DaemonClient.COMMAND_*) against the
        // fixture's first column: a command added on one side shows up here.
        val sent = Regex("""const val COMMAND_\w+\s*=\s*'(.)'""").findAll(Repo.app).map { it.groupValues[1] }.toSet()
        assertTrue("no COMMAND_ constants found: is the pattern stale?", sent.isNotEmpty())
        val answered = replies.map { it.command.take(1) }.toSet()
        // A (the handshake) is answered in bytes - the recorder's nonce and its
        // MAC - not a line, and R streams audio: neither is in the fixture.
        assertEquals(emptySet<String>(), sent - answered - setOf("A", "R"))
    }

    @Test
    fun theAppsParsersReadEveryExample() {
        fun example(command: String, startingWith: String) =
            replies.first { it.command == command && it.example.startsWith(startingWith) }.example

        assertEquals(
            CaptureDaemon.Answer(2, "1a2b3c4d", fetchLength = true, listEnd = true, appCalls = true),
            CaptureDaemon.parsePong(example("P", "PONG")),
        )
        assertEquals(CaptureDaemon.QuitReply.BYE, CaptureDaemon.parseQuitReply(example("Q", "BYE")))
        assertEquals(CaptureDaemon.QuitReply.BUSY, CaptureDaemon.parseQuitReply(example("Q", "BUSY")))
        // A take's start, its refusal for a call said apart (1.13.1).
        assertEquals(DaemonClient.TakeStart.RECORDING, DaemonClient.parseTakeStart(example("GR", "TAKE recording")))
        assertEquals(DaemonClient.TakeStart.CALL, DaemonClient.parseTakeStart(example("GR", "TAKE call")))
        assertEquals(DaemonClient.TakeStart.REFUSED, DaemonClient.parseTakeStart(example("GR", "TAKE busy")))
        assertEquals(DaemonClient.TakeStart.REFUSED, DaemonClient.parseTakeStart(null))

        // The greeting's sum, worked out here as the recorder's WireTest works
        // it out there: 96000 bytes that count up.
        val greeting = DaemonClient.parseGreeting(example("GQ", "GREETING"))
        assertEquals(Greeting.idOf(ByteArray(96_000) { it.toByte() }), greeting)
        assertEquals(greeting, DaemonClient.parseGreeting(example("GP", "GREETING")))
        assertEquals(Greeting.idOf(ByteArray(0)), DaemonClient.parseGreeting(example("GD", "GREETING")))
        // From a recorder before 1.22: the length alone.
        assertEquals(Greeting.Id(96_000, null), DaemonClient.parseGreeting("GREETING 96000"))
        assertNull(DaemonClient.parseGreeting("GREETING"))
        assertNull(DaemonClient.parseGreeting("GREETING many"))
        assertNull(DaemonClient.parseGreeting(null))

        val watch = CaptureDaemon.parseWatch(example("W", "WATCH"))
        assertNotNull("the WATCH example does not parse", watch)
        assertEquals(1761990000000L, watch!!.since)
        assertTrue(watch.watching)
        assertEquals(Greeting.idOf(ByteArray(0)), watch.greetingId)

        val diag = CaptureDaemon.fields(example("XC", "DIAG"), "DIAG 1")
        assertEquals("HONOR", diag!!["maker"])
        val result = CaptureDaemon.fields(example("XR", "RESULT"), "RESULT 1")
        assertEquals("done", result!!["state"])
        // Named as the recorder sends them: the call type is read from these two.
        assertEquals("2G", AnswerDiagnostics.callType(result["voice"]!!.toInt(), result["wifi"]!!.toInt()))

        assertEquals(true, CaptureDaemon.parseListenerReply(example("B", "LISTENER ok")))
        assertEquals(false, CaptureDaemon.parseListenerReply(example("B", "LISTENER failed")))
        assertNull(CaptureDaemon.parseListenerReply("LISTENER maybe"))
        assertEquals(true, CaptureDaemon.parsePairingReply(example("J", "PAIRING ok")))
        assertEquals(false, CaptureDaemon.parsePairingReply(example("J", "PAIRING failed")))
        assertNull(CaptureDaemon.parsePairingReply("PAIRING maybe"))
        assertEquals(
            listOf(
                com.jemcik.jemrec.recorder.DaemonClient.WirelessOff.SWITCHED_OFF,
                com.jemcik.jemrec.recorder.DaemonClient.WirelessOff.ALREADY_OFF,
                com.jemcik.jemrec.recorder.DaemonClient.WirelessOff.USB_OFF,
                com.jemcik.jemrec.recorder.DaemonClient.WirelessOff.REFUSED,
                com.jemcik.jemrec.recorder.DaemonClient.WirelessOff.UNREAD,
            ),
            replies.filter { it.command == "I" }.map { CaptureDaemon.parseWirelessOffReply(it.example) },
        )
        assertNull(CaptureDaemon.parseWirelessOffReply("WIRELESS maybe"))
        assertEquals(
            listOf(true, false, null),
            replies.filter { it.command == "d" }.map { com.jemcik.jemrec.recorder.DaemonClient.parseDeveloperOptionsReply(it.example) },
        )
        assertEquals(
            listOf(
                com.jemcik.jemrec.recorder.DaemonClient.UsbDefaultReply.Default(4),
                com.jemcik.jemrec.recorder.DaemonClient.UsbDefaultReply.Setting,
                com.jemcik.jemrec.recorder.DaemonClient.UsbDefaultReply.Busy,
                com.jemcik.jemrec.recorder.DaemonClient.UsbDefaultReply.Unreadable,
            ),
            replies.filter { it.command == "U" }.map { CaptureDaemon.parseUsbDefaultReply(it.example) },
        )
        assertNull(CaptureDaemon.parseUsbDefaultReply("USB maybe"))
        assertNull(CaptureDaemon.parseUsbDefaultReply("USB default"))
        assertNull(CaptureDaemon.parseUsbDefaultReply("USB default -4"))
        assertNull(CaptureDaemon.parseUsbDefaultReply("USB default MTP"))
        assertNull(CaptureDaemon.parseUsbDefaultReply(null))
        assertEquals(true, CaptureDaemon.parseOverlayReply(example("M", "OVERLAY ok")))
        assertEquals(false, CaptureDaemon.parseOverlayReply(example("M", "OVERLAY failed")))
        assertNull(CaptureDaemon.parseOverlayReply("OVERLAY maybe"))
        assertNull(CaptureDaemon.parseOverlayReply(null))

        val sims = CaptureDaemon.parseSims(example("XP", "SIMS"))
        assertEquals("1", sims!!.defaultId)
        assertEquals(2, sims.all.size)

        // A listing: the names, then its end, which is no name.
        val listed = example("L", "jemrec_rec_")
        assertEquals(
            com.jemcik.jemrec.recorder.DaemonClient.Listing(listOf(listed), whole = true),
            com.jemcik.jemrec.recorder.DaemonClient.listingFrom(listOf(listed, example("L", "end "))),
        )
        // The file being written, in the recorder's words: held, not fetched.
        val open = example("L", "open ")
        assertEquals(
            com.jemcik.jemrec.recorder.DaemonClient.Listing(
                listOf(listed), whole = true, open = listOf(open.removePrefix("open ")),
            ),
            com.jemcik.jemrec.recorder.DaemonClient.listingFrom(listOf(listed, open, "end 2")),
        )

        // The rest are read by their head alone.
        replies.filter { it.app.startsWith("startsWith(\"") }.forEach {
            val head = it.app.removePrefix("startsWith(\"").removeSuffix("\")")
            assertTrue("${it.example} does not start with $head", it.example.startsWith(head))
        }
    }
}
