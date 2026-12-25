package com.jemcik.jemrec.calls

import com.jemcik.jemrec.calls.VoipCallNotes.Note
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.recordings.RecordingSaver
import com.jemcik.jemrec.text.EnglishText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Messenger calls: which app a daemon file is, and who and which way from
 *  the app's own call notifications. */
class VoipTest {
    @get:Rule val english = EnglishText()

    private val viber = "com.viber.voip"
    private val start = 1_795_000_000_000L
    private val second = 1_000L

    @Test fun aDaemonFileSaysWhichMessengerItIs() {
        assertEquals("Viber", VoipApps.forRecfile("jemrec_rec_1795000000000_voip-com.viber.voip.dat")?.label)
        assertEquals("viber", VoipApps.forRecfile("jemrec_rec_1_voip-com.viber.voip.dat")?.tag)
        assertNull(VoipApps.forRecfile("jemrec_rec_1795000000000_in.dat"))
        // Not on the list, and still saved as a messenger call.
        assertEquals("Other app", VoipApps.forRecfile("jemrec_rec_1_voip-org.example.chat.dat")?.label)
        // Google Meet: its package is its old name, from Duo.
        val meet = VoipApps.forRecfile("jemrec_rec_1_voip-com.google.android.apps.tachyon.dat")
        assertEquals("Google Meet", meet?.label)
        assertEquals("meet", meet?.tag)
        assertEquals("meet", FileNames.parse("20261026_132924_out_meet_Priya Raman.ogg")?.app)
        // Which way, where the recorder knew (Meet's calls, through Telecom).
        assertEquals(true, VoipApps.directionOf("jemrec_rec_1_in_voip-com.google.android.apps.tachyon.dat"))
        assertEquals(false, VoipApps.directionOf("jemrec_rec_1_out_voip-com.google.android.apps.tachyon.dat"))
        assertEquals("Google Meet", VoipApps.forRecfile("jemrec_rec_1_in_voip-com.google.android.apps.tachyon.dat")?.label)
        assertEquals(1L, RecordingSaver.startMillis("jemrec_rec_1_in_voip-com.google.android.apps.tachyon.dat"))
        assertNull(VoipApps.directionOf("jemrec_rec_1_voip-com.whatsapp.dat"))
    }

    @Test fun anIncomingMeetCallIsIncomingThoughItsNotesNameTwoPeople() {
        // As the Honor stored them, 2026-10-26: the ring 7 s before the
        // recording named the caller, the in-call notification their account.
        val meet = "com.google.android.apps.tachyon"
        val notes = listOf(
            Note(meet, start - 7 * second, "Priya Raman", true),
            Note(meet, start - 1 * second, "priyar", null),
        )
        assertEquals("the notes alone read it as outgoing", false, VoipCallNotes.pick(notes, meet, start)?.incoming)
        val call = VoipCallNotes.pick(notes, meet, start, incoming = true)!!
        assertEquals(true, call.incoming)
        assertEquals("the name the phone showed as it rang", "Priya Raman", call.name)
        // Placed by the user: the ring before it was another call's.
        assertEquals("priyar", VoipCallNotes.pick(notes, meet, start, incoming = false)?.name)
        // No notes - Show who called off - and still the way the recorder knew.
        assertEquals(true, VoipCallNotes.pick(emptyList(), meet, start, incoming = true)?.incoming)
        assertNull(VoipCallNotes.pick(emptyList(), meet, start))
    }

    @Test fun aCallThatRangFirstWasIncoming() {
        val notes = listOf(
            Note(viber, start - 12 * second, "Priya Raman", true),
            Note(viber, start + 3 * second, "Priya Raman", null),
        )
        val call = VoipCallNotes.pick(notes, viber, start)!!
        assertEquals(true, call.incoming)
        assertEquals("Priya Raman", call.name)
    }

    @Test fun anEarlierCallsRingDoesNotMakeThisOneIncoming() {
        // Answered a call two minutes ago, then placed this one.
        val notes = listOf(
            Note(viber, start - 120 * second, "Someone Else", true),
            Note(viber, start - 2 * second, "Priya Raman", null),
        )
        assertEquals(false, VoipCallNotes.pick(notes, viber, start)?.incoming)
    }

    @Test fun aMissedRingThenACallPlacedToSomeoneElseIsOutgoing() {
        // Alice rang a minute ago, unanswered; the user then called Bob.
        val notes = listOf(
            Note(viber, start - 60 * second, "Alice", true),
            Note(viber, start + 2 * second, "Bob", null),
        )
        val call = VoipCallNotes.pick(notes, viber, start)!!
        assertEquals(false, call.incoming)
        assertEquals("Bob", call.name)
    }

    @Test fun aCallThatNeverRangWasPlacedByTheUser() {
        val notes = listOf(Note(viber, start - 2 * second, "Priya Raman", null))
        assertEquals(false, VoipCallNotes.pick(notes, viber, start)?.incoming)
    }

    @Test fun anotherAppsOrAnOldCallsNotesDoNotCount() {
        val notes = listOf(
            Note("com.whatsapp", start, "Someone", true),
            Note(viber, start - 10 * 60 * second, "Earlier", true),
        )
        assertNull(VoipCallNotes.pick(notes, viber, start))
    }

    @Test fun theNameNearestTheCallWins() {
        val notes = listOf(
            Note(viber, start - 90 * second, "Old Name", null),
            Note(viber, start + 1 * second, "Priya Raman", null),
            Note(viber, start + 30 * second, null, null),
        )
        assertEquals("Priya Raman", VoipCallNotes.pick(notes, viber, start)?.name)
    }

    @Test fun aRepostIsARepeatButTheNextCallIsNot() {
        val first = Note(viber, start, "Priya Raman", null)
        assertEquals(true, VoipCallNotes.isRepeat(listOf(first), first.copy(at = start + 10 * second)))
        // The same person called again four minutes later: a call of its own.
        assertEquals(false, VoipCallNotes.isRepeat(listOf(first), first.copy(at = start + 4 * 60 * second)))
        // A ring is news even straight after the last note.
        assertEquals(false, VoipCallNotes.isRepeat(listOf(first), first.copy(at = start + 5 * second, incoming = true)))
    }

    @Test fun anAppsOwnNameIsNoCaller() {
        assertNull(VoipCallNotes.clean("Viber", "Viber"))
        // Telegram's title during an outgoing call; the caller is in the text.
        assertNull(VoipCallNotes.clean("Ongoing Telegram call", "Telegram"))
        assertNull(VoipCallNotes.clean("  ", "Viber"))
        assertEquals("Priya Raman", VoipCallNotes.clean(" Priya Raman ", "Viber"))
    }

    /** imo's label is three letters, inside many names: only the label as
     *  whole words is the app talking about itself. */
    @Test fun aLabelInsideANameIsStillTheName() {
        for (name in listOf("Simona", "Timofey", "Dimon", "Imogen", "Maximo", "Primo Levi")) {
            assertEquals(name, VoipCallNotes.clean(name, "imo"))
        }
        assertNull(VoipCallNotes.clean("imo", "imo"))
        assertNull(VoipCallNotes.clean("imo call", "imo"))
        assertNull(VoipCallNotes.clean("Ongoing IMO call", "imo"))
        assertNull(VoipCallNotes.clean("Calling via imo...", "imo"))
        // Two words, as Google Meet's and WhatsApp Business's labels are.
        assertNull(VoipCallNotes.clean("Google Meet call", "Google Meet"))
        assertEquals("Google Meetings Team", VoipCallNotes.clean("Google Meetings Team", "Google Meet"))
        // A later whole-word match counts after an earlier one inside a word.
        assertNull(VoipCallNotes.clean("Simona on imo", "imo"))
        // Messenger's label is a common word, and as a word it is the app.
        assertNull(VoipCallNotes.clean("Messenger call", "Messenger"))
        assertEquals("Messengers Guild", VoipCallNotes.clean("Messengers Guild", "Messenger"))
        // Punctuation, or another script, against the label leaves it the
        // app's, as the old rule had it; a letter or digit of its own script
        // makes it another word.
        assertNull(VoipCallNotes.clean("WhatsApp-call", "WhatsApp"))
        assertNull(VoipCallNotes.clean("Telegram's call", "Telegram"))
        assertNull(VoipCallNotes.clean("imo_call", "imo"))
        assertNull(VoipCallNotes.clean("WeChat语音通话", "WeChat"))
        assertEquals("ViberOut", VoipCallNotes.clean("ViberOut", "Viber"))
        assertEquals("imo2", VoipCallNotes.clean("imo2", "imo"))
        // An accent written as its own mark belongs to the word (review round 1).
        assertEquals("Imo\u0301", VoipCallNotes.clean("Imo\u0301", "imo"))
        assertEquals("Imo\u0301 call", VoipCallNotes.clean("Imo\u0301 call", "imo"))
    }

    /** Issue #93: Telegram from telegram.org, and its beta, are known; only
     *  Settings tells them apart from the Play Store's. */
    @Test fun telegramsOtherBuildsAreTelegramButInSettings() {
        val play = VoipApps.byPackage("org.telegram.messenger")!!
        val web = VoipApps.byPackage("org.telegram.messenger.web")!!
        val beta = VoipApps.byPackage("org.telegram.messenger.beta")!!
        assertEquals(listOf("Telegram", "Telegram (telegram.org)", "Telegram Beta"), listOf(play, web, beta).map { it.settingsName })
        for (app in listOf(play, web, beta)) {
            assertEquals("Telegram", app.label)
            assertEquals("telegram", app.tag)
            // The prompt, and a notification naming the app, as for Play's.
            assertEquals("Telegram call in progress.", RecordPrompt.callText(true, app.pkg))
            assertNull(VoipCallNotes.clean("Ongoing Telegram call", app.label))
            assertEquals("telegram", VoipApps.forRecfile("jemrec_rec_1_voip-${app.pkg}.dat")?.tag)
        }
        // Diagnostics' self-test names them as Settings does.
        assertEquals(
            "Telegram, Telegram (telegram.org)",
            com.jemcik.jemrec.recorder.messengerNames(linkedSetOf("org.telegram.messenger", "org.telegram.messenger.web")),
        )
        // An app is named in Settings as anywhere, unless another build shares
        // its label: then Settings tells them apart, and no two rows match.
        for (app in VoipApps.KNOWN) {
            val sibling = VoipApps.KNOWN.any { it.pkg != app.pkg && it.label == app.label }
            if (!sibling) assertEquals(app.pkg, app.label, app.settingsName)
        }
        assertEquals(VoipApps.KNOWN.size, VoipApps.KNOWN.map { it.settingsName }.toSet().size)
    }

    /** imo's three builds (1.12): one app, three rows in Settings. */
    @Test fun imosBuildsAreImoButInSettings() {
        val builds = listOf("com.imo.android.imoim", "com.imo.android.imoimhd", "com.imo.android.imoimlite")
            .map { VoipApps.byPackage(it)!! }
        assertEquals(listOf("imo", "imo HD", "imo Lite"), builds.map { it.settingsName })
        for (app in builds) {
            assertEquals("imo", app.label)
            assertEquals("imo", app.tag)
            assertEquals("imo call in progress.", RecordPrompt.callText(true, app.pkg))
            assertNull(VoipCallNotes.clean("imo call", app.label))
        }
    }

    /** A tag is in file names on people's phones: one that leaves the list
     *  leaves its files without an app, and their caller misread
     *  (FileNames.parse). Every tag ever shipped stays; a new one is added
     *  here. */
    @Test fun noTagEverLeaves() {
        assertEquals(
            setOf(
                "whatsapp", "telegram", "signal", "viber", "meet", "voip",
                // 1.12
                "imo", "messenger", "gvoice", "zoom", "wechat",
                // 1.17
                "jitsi", "teams",
            ),
            VoipApps.TAGS,
        )
    }

    /** One name per tag: a chip, a row and a search say which app, so two
     *  apps of different tags never share a label - Meta's Messenger and the
     *  label for an app not on the list did, until 1.12. */
    @Test fun noTwoTagsShareALabel() {
        val labels = VoipApps.TAGS.map { VoipApps.labelForTag(it) }
        assertEquals(labels.size, labels.toSet().size)
        assertEquals("Messenger", VoipApps.labelForTag("messenger"))
        assertEquals("Other app", VoipApps.labelForTag("voip"))
    }

    /** The line under a switch in Settings: only where the app's code shows
     *  why a recording may fail (1.12), and none for any other app. */
    @Test fun onlyAppsWithAKnownFailureHaveANote() {
        val bluetooth = "imo may play a call as media with Bluetooth headphones: not recorded"
        assertEquals(
            mapOf(
                "com.imo.android.imoim" to bluetooth,
                "com.imo.android.imoimhd" to bluetooth,
                "com.imo.android.imoimlite" to "imo Lite may play a call as media: not recorded",
                "us.zoom.videomeetings" to "May not be recorded with Original sound for musicians on",
                "com.tencent.mm" to "After a WeChat stream or screen share: only your side, until a restart",
            ),
            VoipApps.KNOWN.filter { it.note != null }.associate { it.pkg to it.note },
        )
    }

    /** The sentences that say which apps there are name every one, once. */
    @Test fun theAppsByName() {
        assertEquals(
            "WhatsApp, Telegram, Signal, Viber, Google Meet, imo, Messenger, Google Voice, Zoom, WeChat, " +
                "Jitsi Meet and Microsoft Teams",
            VoipApps.names(),
        )
        assertEquals(VoipApps.TAGS.size - 1, VoipApps.names(or = true).split(", ", " or ").size)
    }

    /** Jitsi Meet's call notification names nobody, in any language; Teams'
     *  title is the person or the meeting, whatever it names, and its text
     *  never (1.17). Any other app: the title, or the text where the title
     *  names the app. */
    @Test fun whereACallNotificationNamesTheCaller() {
        fun caller(pkg: String, title: String?, text: String?, person: String? = null) =
            VoipCallNotes.callerIn(VoipApps.byPackage(pkg), person, title, text)

        val jitsi = "org.jitsi.meet"
        assertNull(caller(jitsi, "Ongoing meeting", "You are currently in a meeting. Tap to return to it."))
        assertNull(caller(jitsi, "Текущая встреча", "Нажмите, чтобы вернуться к встрече."))
        val teams = "com.microsoft.teams"
        val back = "Tap to return to the call"
        assertEquals("Priya Raman", caller(teams, "Priya Raman", back))
        assertEquals("Microsoft Teams Meeting", caller(teams, "Microsoft Teams Meeting", "Tap to return to the meeting"))
        assertEquals("Priya Raman", caller(teams, null, back, person = "Priya Raman"))
        assertNull(caller(teams, " ", back))
        assertNull(caller(teams, null, back))
        // The app's own name alone is the app talking about itself.
        assertNull(caller(teams, "Teams", "Syncing"))
        assertNull(caller(teams, "Microsoft Teams", "Syncing"))
        // As before 1.17: Telegram's title names the app, its text the caller.
        val telegram = "org.telegram.messenger"
        assertEquals("Priya Raman", caller(telegram, "Ongoing Telegram call", "Priya Raman"))
        assertEquals("Priya Raman", caller(viber, "Priya Raman", "Ongoing call"))
        assertEquals("Priya Raman", caller("com.example.unknown", "Priya Raman", null))
        assertNull(caller(telegram, "Telegram", "Telegram"))
    }

    /** The apps of 1.12 and 1.17, each found by its package, named and tagged. */
    @Test fun theNewAppsAreKnown() {
        mapOf(
            "com.facebook.orca" to ("Messenger" to "messenger"),
            "com.google.android.apps.googlevoice" to ("Google Voice" to "gvoice"),
            "us.zoom.videomeetings" to ("Zoom" to "zoom"),
            "com.tencent.mm" to ("WeChat" to "wechat"),
            "org.jitsi.meet" to ("Jitsi Meet" to "jitsi"),
            "com.microsoft.teams" to ("Microsoft Teams" to "teams"),
        ).forEach { (pkg, named) ->
            val app = VoipApps.forRecfile("jemrec_rec_1_voip-$pkg.dat")!!
            assertEquals(pkg, named, app.label to app.tag)
        }
    }

    @Test fun notesRoundTrip() {
        listOf(
            Note(viber, start, "Priya Raman", true),
            Note(viber, start, null, null),
            Note(viber, start, "a\u0001b", false),
        ).forEach { assertEquals(it, VoipCallNotes.decode(VoipCallNotes.encode(it))) }
        assertNull(VoipCallNotes.decode("rubbish"))
    }
}
