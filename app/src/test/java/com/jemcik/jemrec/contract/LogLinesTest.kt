package com.jemcik.jemrec.contract

import com.jemcik.jemrec.text.TextFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The log lines tools/emulator_checks.py waits for, still written by the code.
 *
 * The checks follow a call, a revive or a cable through the app's and the
 * recorder's own lines (`wait_log(...)`, `"..." in log()`, the revive log, the
 * Copy a report text). A line reworded, or its log call lost in a move, fails
 * them only at the end of a release's emulator run, as a timeout an hour in.
 * The 1.0 restructuring moves much of the code that writes them, so this asks
 * the same question on every build, in a second.
 *
 * Every literal run of six characters or more in what the checks match - a
 * `wait_log`, `count`, `wait_more` or `re.search` (`findall`, `match`,
 * `finditer`) pattern on our text, a `"..." in` it, or a `find()` or its
 * kin on it - must be in the sources as it is, or be listed in [BUILT] with
 * the pieces the code builds it from, each of which must be in the sources.
 * A check that matches a new line that is neither fails here until the line
 * is listed.
 */
class LogLinesTest {

    /** The code, and the English text it shows (res/values): the checks read
     *  a few of Settings' lines too. */
    private val written: String by lazy {
        (listOf(Repo.sources) + TextFiles.english.shown).joinToString("\n")
    }

    @Test
    fun everyLineTheChecksMatchIsStillWritten() {
        val missing = matched().filter { it !in written && it !in BUILT && it !in ANDROIDS }
        assertTrue(
            "The emulator checks match text no source writes as it is, and BUILT does not say how it is built:\n" +
                missing.joinToString("\n"),
            missing.isEmpty(),
        )
    }

    /**
     * A number with a decimal point, or a date, is written in a language
     * named: with none, "%.1f" takes the phone's or JemRec's own, and "7.7s"
     * was "7,7s" in Ukrainian, which the checks looking for the line missed
     * (Android 12 emulator, 2026-12-23).
     */
    @Test
    fun aNumberIsWrittenTheSameInEveryLanguage() {
        val written = Regex("""%(?:\d+\\?\$)?[-+0-9.,]*[feEgGt][^"\n]*"[^"\n]*?\)?\s*\.format\(\s*([\w.]+)""")
        assertEquals("7,7s", "%.1fs".format(java.util.Locale.forLanguageTag("uk"), 7.7))
        assertEquals(listOf("seconds"), written.findAll("\"%d packets, %.1fs from %s\".format(seconds, 1)").map { it.groupValues[1] }.toList())
        assertEquals(listOf("n"), written.findAll("(\"%.1fs of a call\").format(n)").map { it.groupValues[1] }.toList())
        // A line written in two pieces is one.
        val code = (Repo.app + "\n" + Repo.recorder).replace(Regex("\"\\s*\\+\\s*\""), "")
        val found = written.findAll(code).toList()
        assertTrue("Nothing found: the pattern is broken", found.size >= 5)
        assertEquals(emptyList<String>(), found.filter { !it.groupValues[1].contains(Regex("Locale|locale")) }.map { it.value })
        val java = Regex("""String\.format\(\s*"[^"\n]*%[-+0-9.,]*[feEgGt]""").findAll(code)
        assertEquals("String.format with no Locale", emptyList<String>(), java.map { it.value }.toList())
    }

    @Test
    fun everyPieceABuiltLineIsMadeOfIsStillInTheSources() {
        val missing = BUILT.flatMap { (line, pieces) -> pieces.filter { it !in written }.map { "$line <- $it" } }
        assertTrue("A built line lost a piece:\n" + missing.joinToString("\n"), missing.isEmpty())
    }

    @Test
    fun adjacentLiteralsAreOneString() {
        val twoLines = "r\"monitor: (out\"\n        r\"|back)\""
        assertEquals("monitor: (out|back)", joined(twoLines))
    }

    @Test
    fun aPatternsRunsAreTheTextItMatchesAsItIs() {
        assertEquals(
            listOf("save: wrote ", " packets, ", "s from "),
            literalRuns("""save: wrote \d+ packets, ([\d.]+)s from \S+""").filter { it.isNotEmpty() },
        )
        // A group's alternatives apart; an escaped bracket is a bracket.
        assertEquals(
            listOf("revive: recorder ", "up", "down", " (connect ", ")"),
            literalRuns("""revive: recorder (?:up|down) \(connect \w+\)""").filter { it.isNotEmpty() },
        )
        // What need not be there is not asked for: a quantified letter, a
        // lookahead's contents, a counted repeat; an f-string field is text
        // the check fills in.
        assertEquals(listOf("call", " ended"), literalRuns("""calls? ended""").filter { it.isNotEmpty() })
        assertEquals(listOf("save: wrote"), literalRuns("""save: wrote(?! 0 packets)""").filter { it.isNotEmpty() })
        assertEquals(listOf("track", " on"), literalRuns("""tracks{0,1} on""").filter { it.isNotEmpty() })
        assertEquals(listOf("diag[", "] <<<"), literalRuns("""diag\[{op}\] <<<""").filter { it.isNotEmpty() })
        // A group's name, an inline flag, a back-reference: none is text.
        assertEquals(
            listOf("save: wrote ", " packets", " again"),
            literalRuns("""save: wrote (?P<n>\d+) packets(?i)(?P=n)(?i: again)""").filter { it.isNotEmpty() },
        )
        // A name that never closes ends the pattern rather than the scan's progress.
        assertEquals(listOf("save: wrote "), literalRuns("""save: wrote (?P<n""").filter { it.isNotEmpty() })
    }

    @Test
    fun everyBuiltLineIsStillOneTheChecksMatch() {
        val stale = BUILT.keys - matched().toSet()
        assertTrue("Listed in BUILT, matched by no check any more: $stale", stale.isEmpty())
    }

    private companion object {
        /** A Python string literal, with any r/f prefix: its text in group 1 or
         *  2. Unrolled (`a*(?:\\.a*)*`), as `(?:a|\\.)*` recurses once per
         *  character in java.util.regex and overflows the stack on this file. */
        const val STR = """(?:rf|fr|r|f)?(?:"([^"\\]*(?:\\.[^"\\]*)*)"|'([^'\\]*(?:\\.[^'\\]*)*)')"""

        /** What the checks match against that the app or the recorder wrote:
         *  logcat, the revive log, the recorder's log, the call report, the
         *  debug receiver's answers, and the app's own notifications as
         *  `dumpsys notification` shows them (review rounds 25, 26), and any
         *  variable a `diag(...)` answer is kept in (matched(); round 27); a
         *  report by any name (`talk_report`, kept from a check's own call)
         *  and its lines (`lines[i + 1]`), which went unread (review,
         *  2026-12-14).
         *  Not read: the app's preferences file and a recording's tags as the
         *  checks read them (keys and tags in their own XML and Ogg framing),
         *  the app's own text in uiautomator dumps, mixed with Android's, nor
         *  `ls` listings of the recorder's file names (`"jemrec_rec_" not in
         *  sh("ls ...")`) - a rename there shows at the emulator run. The rest (other `sh(...)`
         *  of dumpsys, content queries) is Android's own text. */
        const val OURS = """(?:log\(\)|notes\b(?:\(\))?|sh\("dumpsys notification[^"]*"\)|""" +
            """revive_since\(|revive_log\(|sh\(daemon_log\)|capture_log\(\)|fresh\(\)|""" +
            """sh\("cat /data/local/tmp/jemrec-capture|""" +
            """(?:log_text|text|since|seen|said|(?:\w+_)?report|after|lines?|l)\b(?:\[[^\]\n]*\])?)"""

        /** The literal text of every match on our own lines: each literal run
         *  of a regex, and for `"..." in`, the text before any f-string field.
         *  Shorter than six characters is too little to say anything. */
        fun matched(): List<String> {
            val checks = Repo.text("tools/emulator_checks.py")
            // And whatever a check keeps a debug receiver's answer in: `held
            // = diag(...)` read as `"held at" in held` (review round 27).
            val answers = Regex("""(\w+)\s*=\s*diag\(""").findAll(checks).map { it.groupValues[1] }.toSet()
            val ours = """(?:$OURS|diag\(|(?:${answers.joinToString("|")})\b)"""
            val regexes = (
                Regex("""wait_log\(\s*($LITERALS)""").findAll(checks) +
                    // count() and wait_more() read log() (review round 25).
                    Regex("""(?<![\w.])(?:count|wait_more)\(\s*($LITERALS)""").findAll(checks) +
                    Regex("""re\.(?:search|findall|match|finditer)\(\s*($LITERALS)$GAP*,$GAP*$ours""").findAll(checks)
                ).flatMap { literalRuns(joined(it.groupValues[1])) }
            // Every piece of a line split over adjacent literals, joined: the
            // piece next to `in` alone let "...does not " "hold; joined..." through,
            // and a last piece under six characters went unchecked (1.16.1).
            val substrings = Regex("""($LITERALS)$GAP+(?:not$GAP+)?in$GAP+$ours""").findAll(checks)
                .map { joined(it.groupValues[1]).substringBefore('{') }
            // A line looked for with find() and its kin on our own text, read
            // as `in` is: wifi_return_pass's rfind and find went unread, and a
            // reworded line would have failed it only on the emulator, as the
            // rule failing (review r11c, L2).
            // The receiver may be a call with its arguments, on one line and
            // one level of brackets deep - `revive_since(x).count(...)` was
            // how review r11d's L1 got through (r11e, L1) - but only after a
            // call ours opens, never a bare name: `f(a, l, "x").find(...)`
            // is not `l`'s (r11f, N3).
            val args = """(?:(?<=\()(?:[^()\n]|\([^()\n]*\))*\)|(?<=jemrec-capture)[^()\n]*\))?"""
            val found = Regex("""(?<![\w.])$ours$args\.(?:r?find|r?index|count|startswith)\($GAP*($LITERALS)""")
                .findAll(checks)
                .map { joined(it.groupValues[1]).substringBefore('{') }
            return (regexes + substrings + found).map { it.trim() }.filter { it.length >= 6 }.distinct().toList()
        }

        fun MatchResult.text() = groupValues[1].ifEmpty { groupValues[2] }

        /** What Python reads as space between two tokens: spaces, new lines
         *  inside brackets, or a backslash's line continuation - which left
         *  `"..." \` then `in text` unread (review r10b, L3). */
        const val GAP = """(?:\s|\\\n)"""

        /** Python's adjacent literals, one string: a pattern split over two
         *  lines was checked by its first piece only (review round 24). */
        const val LITERALS = """$STR(?:$GAP*$STR)*"""

        /** Words in what [OURS] reads that are not the app's: Android's own
         *  (the notification dump frames the app's text in its own record
         *  format), and the checks' own stand-ins'. */
        val ANDROIDS = setOf(
            "NotificationRecord(",
            // The notification dump's word for a record's channel; the id
            // after it is ours, matched apart (greeting_hangup, 1.16).
            "channel=",
            // The check's own contact, made by the check (add_contact).
            "TestKept",
            // Telephony's registry dump, read by set_up's wait for the radio
            // (voice_in_service, 1.13.5): Android's, not ours.
            "mServiceState={mVoiceRegState=",
            // A crash report's and a tombstone's own headers, read with
            // startswith() by the crash watch (app_crashes): Android's, not
            // ours (review r11c, L2).
            "Process:",
            "Timestamp:",
            // The notification dump's heading of an app's own settings, read
            // by the language check for the channels' names (channel_names,
            // 1.25): Android's.
            "AppSettings:",
            // What the check's own probe says once it has set the phone's
            // language (LanguageProbe, 1.25).
            "the phone's language",
            // Android's refusal of a moved folder, in the exception the app
            // logs (folder_out_of_reach on 17, 1.19.2).
            "Permission Denial: opening provider com.android.externalstorage",
            // The check's own stand-in for the user, while adbd is down
            // (USER_ON, off_after_call): its lines, not the app's.
            "never off",
            "on, note",
        )

        /** The text of [LITERALS]' pieces, joined as Python joins them. */
        fun joined(literals: String): String = Regex(STR).findAll(literals).joinToString("") { it.text() }

        /**
         * The runs of text a regex matches literally, split wherever it
         * matches anything else: a class, a group's edge, an alternative, an
         * escape like `\d`, an f-string's field. A quantified character -
         * `*`, `+`, `?` or a count like `{0,1}` - is dropped from its run,
         * since the line need not have it; a lookaround is skipped whole, as
         * it says what is next to the line, not what is in it; an escaped
         * special character is the character.
         */
        fun literalRuns(regex: String): List<String> {
            val runs = mutableListOf<String>()
            val run = StringBuilder()
            fun cut() {
                runs += run.toString()
                run.clear()
            }
            /** Past the group opening at [open], nested groups and escapes included. */
            fun pastGroup(open: Int): Int {
                var depth = 0
                var j = open
                while (j < regex.length) {
                    when (regex[j]) {
                        '\\' -> j++
                        '(' -> depth++
                        ')' -> if (--depth == 0) return j + 1
                    }
                    j++
                }
                return regex.length
            }
            val count = Regex("""\{\d+(,\d*)?}""")
            var i = 0
            while (i < regex.length) {
                val c = regex[i]
                when {
                    c == '\\' && i + 1 < regex.length -> {
                        if (regex[i + 1] in "().[]{}*+?|^$\\ ") run.append(regex[i + 1]) else cut()
                        i += 2
                    }
                    c == '(' && listOf("?=", "?!", "?<=", "?<!", "?P=", "?#").any { regex.startsWith(it, i + 1) } -> {
                        // A lookaround, a back-reference or a comment: no text of its own.
                        cut()
                        i = pastGroup(i)
                    }
                    c == '(' && regex.startsWith("?", i + 1) -> {
                        // A group's opening that is not text: (?:, (?P<name>, and inline
                        // flags - (?i) alone, or (?i: opening a group.
                        cut()
                        val flags = Regex("""\?[aiLmsux-]*[):]""")
                        i = when {
                            regex.startsWith("?P<", i + 1) -> regex.indexOf('>', i).let { if (it < 0) regex.length else it + 1 }
                            flags.matchesAt(regex, i + 1) -> regex.indexOfAny(charArrayOf(')', ':'), i) + 1
                            else -> i + 1
                        }
                    }
                    c == '{' && count.matchesAt(regex, i) -> {
                        if (run.isNotEmpty()) run.setLength(run.length - 1)
                        cut()
                        i = regex.indexOf('}', i) + 1
                    }
                    c == '[' || c == '{' -> {
                        cut()
                        val end = regex.indexOf(if (c == '[') ']' else '}', i + 1)
                        i = if (end < 0) regex.length else end + 1
                    }
                    c in "*+?" -> {
                        if (run.isNotEmpty()) run.setLength(run.length - 1)
                        cut()
                        i++
                    }
                    c in "().|^$" -> {
                        cut()
                        i++
                    }
                    else -> {
                        run.append(c)
                        i++
                    }
                }
            }
            cut()
            return runs
        }

        /**
         * Lines the code builds from parts, each with the parts that make it -
         * enum constants by a use of them, since a log line prints their name.
         */
        val BUILT: Map<String, List<String>> = run {
            val machineSays = "\"calltrack: answering machine - not answering: \${decision.why}\""
            val cable = listOf("\"cable: \${what ?: \"changed\"}; watching the recorder\"", "\"plugged in\" : \"unplugged\"")
            val swapped = "Ln.i(\"recording: \" + why + \" (audio mode \" + mode + \"); \""
            val keepalive = listOf("\"keepalive: \${if (forWifi) \"Wi-Fi run\" else \"run\"} (attempt \${runAttemptCount + 1})\"")
            val grant = "\"setup: grant -> \$outcome ("
            val greetingOn = "Ln.i(\"answer: the greeting on route \" + route + \" (\""
            // The recorder's test result line, built field by field
            // (Wire.result): what the answering machine's test check reads.
            val result = { key: String -> listOf("\" $key=\" + $key") }
            // Who hung up during the greeting, from the file's name
            // (DaemonFile.hungUpBy): the save's line, and the two words it
            // is built from.
            val hungUpBy = listOf(
                "\"save: \$recfile - \${file.hungUpBy} hung up during the greeting; nothing to keep\"",
                "if (byUser) \"the user\" else \"the caller\"",
            )
            mapOf(
                "the caller hung up during the greeting" to hungUpBy,
                "the user hung up during the greeting" to hungUpBy,
                // The debug op's answers: what the recorder said, what Android
                // now says, and a button pressed.
                "recorder true, allowed true" to listOf(": recorder \$answer, allowed \${"),
                "recorder true, allowed false" to listOf(": recorder \$answer, allowed \${"),
                "pressed Record" to listOf("\"pressed \$label on \$title\""),
                // The player's line as it opens, with the speed it opens at.
                "2.0 times as fast" to listOf("\", \${playedAs.speed} times as fast\""),
                // A connect's one line (AdbTransport.Attempt.line): its
                // outcome's name, then the port (mdns_silent).
                "autoConnect: CONNECTED on" to listOf("\"autoConnect: \${attempt.line()}\"", "CONNECTED,", "append(\" on \")"),
                // The debug op connect's answer, as the receiver logs it.
                "diag[connect] connected" to listOf("\"diag[\$op] \$it\"", "{ \"connected\" }"),
                // A notification's Play while a place did not answer: the
                // link's kind, then the rest (folder_out_of_reach).
                "link: PLAY for a recording not listed while a place did not answer; its notice kept" to listOf(
                    "\"link: \${link.kind} for a recording not listed while a place did not answer; its notice kept\"",
                    "PLAY, SHARE",
                ),
                // The recorder's delete of a file, by its name, and whether
                // it went (Commands.java): what deleted_since_the_hold reads
                // after the name. " -> true" was in the sources only by
                // chance (1.19.1's review).
                "-> true" to listOf("Ln.i(\"session: delete \" + name + \" -> \" + ok);"),
                // Our wake lock's tag, as the power dump quotes it.
                "'jemrec:ear'" to listOf("LOCK_TAG = \"jemrec:ear\""),
                // The service says each audio mode it hears (modeChanged).
                "monitor: audio mode 0" to listOf("\"monitor: audio mode \$mode\""),
                // The after-call notice's Delete and Undo (AfterCall): how
                // many it moved, and each restore's result by its name.
                "moved to Recently deleted (1), Undo posted" to
                    listOf("} moved to Recently deleted (\${pinned.size}), Undo posted\""),
                "-> Deleted" to listOf(
                    "\"aftercall: undo \${FileNames.forLog(recording.name)} -> \${result.said}\"",
                    "Deleted -> \"Deleted\"",
                ),
                // The answer to a start's switch-off, after its fixed words
                // (Commands; Wire.WIRELESS_SWITCHED_OFF).
                "session: Wireless debugging off after a start - WIRELESS off" to listOf(
                    "\"session: Wireless debugging off after a start - \" + answer",
                    "WIRELESS_SWITCHED_OFF = \"WIRELESS off\"",
                ),
                // What the SIMs read, in words (CallStates.simWords):
                // framework_restart_message asks for a read with the call up.
                "callwatch: the SIMs' own call state: a call up" to
                    listOf("\"callwatch: the SIMs' own call state: \" + simWords(", "sim == SIM_OFF_HOOK ? \"a call up\""),
                "state=done" to listOf("\"RESULT 1 state=\" + state", "AnswerTest.testState = \"done\""),
                "wifi=0" to result("wifi"),
                "mixer=0" to result("mixer"),
                "lost=0" to result("lost"),
                "form=stereo" to listOf("\" form=\" + form", "return STEREO.wire;"),
                // The off-hook's way, the recorder's and the service's
                // alike (succession counts the incoming one).
                "off-hook (incoming)" to listOf(
                    "\"callwatch: off-hook (\" + (sawRinging ? \"incoming\"",
                    "\"monitor: off-hook (\${if (incoming) \"incoming\" else \"outgoing\"})",
                ),
                // The recorder's wakes to the app (Wakes): the action by its
                // constant, the try by its count - and Android's own answer
                // to `am start-foreground-service`, which the line carries
                // (battery_restricted reads that it refused).
                "wake: com.jemcik.jemrec.CALL_ENDED" to listOf(
                    "Ln.i(\"wake: \" + action + \" (\" + recfile + \") -> exit 0\"",
                    "ACTION_CALL_ENDED = \"com.jemcik.jemrec.CALL_ENDED\"",
                ),
                // port_opened_elsewhere: no close asked of adbd for a port JemRec
                // did not open (PortChange.changePort).
                "closing port" to listOf("\"revive: \${if (open) \"opening\" else \"closing\"} port \$port, adbd said \""),
                // port_other_used: no ask for JemRec's own number over a port
                // someone else opened (PortChange.changePort).
                "opening port" to listOf("\"revive: \${if (open) \"opening\" else \"closing\"} port \$port, adbd said \""),
                // port_number_own and port_other_used: Settings' line names the
                // port by its number (startWithoutWifiSummary).
                "Port 5555" to listOf("Port %1\$s is open to any network"),
                // session_proof: a connect on the classic door let go
                // (AdbTransport.connect's check, ConnectOp's report), and the
                // proof's own line with its time (AdbTransport.prove).
                "connect failed: the session on" to listOf(
                    "\"connect failed: \${it.message}\"",
                    "error(\"the session on \$port \$why\")",
                ),
                "connect: the session on" to listOf(
                    "\"connect: \$where \$NOT_SHELL (\$ms ms); let go\"",
                    "\"the session on \$port\"",
                ),
                "did not show itself as the phone's shell (" to listOf(
                    "NOT_SHELL = \"did not show itself as the phone's shell\"",
                    "\$NOT_SHELL (\$ms ms)",
                ),
                "on attempt 3" to listOf("\" on attempt \" + attempt", "WAKE_ATTEMPTS = 3"),
                // And with its file's name, which early_end reads the mark in.
                "wake: com.jemcik.jemrec.CALL_ENDED (jemrec_rec_" to listOf(
                    "Ln.i(\"wake: \" + action + \" (\" + recfile + \") -> exit 0\"",
                    "ACTION_CALL_ENDED = \"com.jemcik.jemrec.CALL_ENDED\"",
                    "REC_PREFIX = \"jemrec_rec_\"",
                ),
                "no service started" to listOf("\" on attempt \" + attempt + \": \" + Reads.joined(ran.both())"),
                // The quality (1.2): the app's line with the recorder's reply
                // in it, and the recorder's own at its start.
                "quality: daemon says QUALITY" to
                    listOf("\"quality: daemon says \$reply\"", "\"QUALITY \" + bps"),
                // The recorder's own word on exact call tracking, at its start
                // and at the app's 'T' (Tracking.applyTracking).
                "tracking: off" to listOf(
                    "Ln.i(\"tracking: \" + (trackingOn ?",
                    ": \"off\"));",
                ),
                "recording: quality 128 kbps" to listOf(
                    "Ln.i(\"recording: quality \" + Quality.words(Quality.bitRate))",
                    "(bps / 1000) + \" kbps\"",
                ),
                // The fresh recorder's start after a framework restart, at the
                // 64 kbps the app had sent (framework_restart_reads).
                "recording: quality 64 kbps" to listOf(
                    "Ln.i(\"recording: quality \" + Quality.words(Quality.bitRate))",
                    "(bps / 1000) + \" kbps\"",
                ),
                // settings_drift (1.14): a setting the recorder missed, sent
                // again by the keep-alive (SettingsSync), as the app notes it
                // and as the recorder takes each.
                "revive: settings sent again:" to listOf(
                    "w.keepInStep()?.let { w.note(\"revive: settings \$it\") }",
                    "failed.isEmpty() -> \"sent again: \" + stale.joinToString { it.word }",
                ),
                "session: recording mode = 0" to listOf(
                    "Ln.i(\"session: recording mode = \" + Calls.recordingMode);",
                    "static final int MODE_OFF = 0;",
                ),
                // settings_file (1.23): what an import told the recorder, and
                // Ask first from it.
                "changed, recorder: sent again:" to listOf(
                    "changed, recorder: \${told?.let { it.words() ?: \"in step\" } ?: \"not reached\"}",
                    "failed.isEmpty() -> \"sent again: \" + stale.joinToString { it.word }",
                ),
                "session: recording mode = 4" to listOf(
                    "Ln.i(\"session: recording mode = \" + Calls.recordingMode);",
                    "static final int MODE_ON_DEMAND_APPS = 4;",
                ),
                // phone_calls_off (1.24): the switch, as the recorder takes it.
                "session: recording mode = 3" to listOf(
                    "Ln.i(\"session: recording mode = \" + Calls.recordingMode);",
                    "static final int MODE_AUTOMATIC_APPS = 3;",
                ),
                "session: recording mode = 1" to listOf(
                    "Ln.i(\"session: recording mode = \" + Calls.recordingMode);",
                    "static final int MODE_AUTOMATIC = 1;",
                ),
                "recording: quality 64 kbps from the app" to listOf(
                    "Ln.i(\"recording: quality \" + Quality.words(Quality.bitRate) + \" from the app\");",
                    "(bps / 1000) + \" kbps\"",
                ),
                // The run's end, written after any settings line (1.14's
                // review round 1).
                "revive: recorder up" to listOf(
                    "\"revive: \${if (alive) \"recorder up\" else \"recorder down\"} (connect \${found.connect})\"",
                ),
                // session_proof (1.14): a revive with no session shown on any
                // port (WirelessConnect), its attempt and its note.
                "autoConnect: UNPROVED; not the phone's shell:" to listOf(
                    "Log.w(TAG, \"autoConnect: \${attempt.line()}\")",
                    "append(outcome.name)",
                    "append(\"; not the phone's shell: \")",
                    "        UNPROVED,\n",
                ),
                "revive: no ADB session (UNPROVED)" to listOf(
                    "w.note(\"revive: no ADB session (\${found.connect}): \${it.message}\")",
                    "        UNPROVED,\n",
                ),
                // port_note_stale (1.14): the debug op's port line, a note
                // written with no port set (PortOp).
                "armed=true" to listOf("\"ours=\${sw.isOurs(appContext)} armed=\${sw.armedThisBoot(appContext)} \" +"),
                "ours=false" to listOf("\"ours=\${sw.isOurs(appContext)} armed=\${sw.armedThisBoot(appContext)} \" +"),
                // Phone calls in mono (1.13): the app's line with the
                // recorder's reply in it, the recorder's at its spawn, a
                // call's start, the self-test's capture, and the report's
                // words for the call capture in each form.
                "call form: daemon says FORM mono" to
                    listOf("\"call form: daemon says \$reply\"", "\"FORM \" + form.wire", "MONO(\"mono\")"),
                "call form: daemon says FORM stereo" to
                    listOf("\"call form: daemon says \$reply\"", "\"FORM \" + form.wire", "STEREO(\"stereo\")"),
                "kbps, the call capture in" to
                    listOf("(bps / 1000) + \" kbps\"", "\", the call capture in \" + asked.wire"),
                "recording: phone calls in mono" to
                    listOf("Ln.i(\"recording: phone calls in \" + CallForm.current.wire)", "MONO(\"mono\")"),
                // side_capture (1.13.1): the slot's end, named by its owner.
                "recording: the greeting take ended - a call began" to listOf(
                    "Ln.i(\"recording: \" + side.what + \" ended - a call began\"",
                    "new SideCapture(\"the greeting take\")",
                ),
                "ms, ended for a call" to listOf("+ \" ms\"", "\", ended for a call\""),
                "session: live capture, source=VOICE_CALL in mono" to listOf(
                    "Ln.i(\"session: live capture, source=\" + RecordingSession.AUDIO_SOURCE + \" in \" + form.wire",
                    "AUDIO_SOURCE = AudioSource.VOICE_CALL", "MONO(\"mono\")",
                ),
                "voice call; not silenced; from telephony; opened" to listOf(
                    "case 4: return \"voice call\";", "\"not silenced\") + \"; from \" + device(device)",
                    "case 18: return \"telephony\";", "line += \"; opened \" + opened.words();",
                ),
                "Hz mono" to listOf("rate + \" Hz \"", "channels == 1 ? \"mono\""),
                // Copy a report's lines, each logged behind the debug op's
                // name, which mono_capture strips to read the report whole.
                "diag[callreport]" to listOf("\"diag[\$op] \$it\"", "\"callreport\" -> CallReportOp"),
                // The Calls tab's readings, after_call_status (1.16.1).
                "diag[callstatus]" to listOf("\"diag[\$op] \$it\"", "\"callstatus\" -> CallStatusOp"),
                "diag[callstatus] <<<" to listOf("\"diag[\$op] <<<\"", "\"callstatus\" -> CallStatusOp"),
                // A settings read that failed, logged once (Reads, 1.16.1).
                "cmd settings get global adb_enabled - exit" to listOf(
                    "log.warn(\"read: \" + what + \" - \" + failure)",
                    "Shell.read(Shell.CMD, \"settings\", \"get\", \"global\", name)",
                    "CMD = \"/system/bin/cmd\"", "readGlobal(\"adb_enabled\")", "failure = \"exit \" + ran.exit",
                ),
                "answering machine - not answering: whose calls to record" to
                    listOf(machineSays, "Decision.No(\"whose calls to record leaves this caller out\")"),
                "not answering: paused after an emergency call" to
                    listOf(machineSays, "Decision.No(\"paused after an emergency call\")"),
                "another app's call through Telecom is off-hook" to
                    listOf("\"callwatch: another app's call through Telecom is \" + event", "appsCall(\"off-hook\","),
                "recording: the call's voice path (audio mode 2" to
                    listOf("Ln.i(\"recording: the call's voice path (audio mode \" + mode"),
                "recording: the call plays through the mixer now (audio mode 3)" to
                    listOf("\"the call plays through the mixer now\"", swapped),
                "recording: the call is back on the modem's voice path (audio mode 2)" to
                    listOf("\"the call is back on the modem's voice path\"", swapped),
                "recording: audio mode 3 during the call" to
                    listOf("Ln.i(\"recording: audio mode \" + mode + \" during the call\")"),
                "(the call's voice path)" to
                    listOf(greetingOn, "\"the call's voice path\""),
                "(the call is through the mixer)" to
                    listOf(greetingOn, "\"the call is through the mixer\""),
                "answer: the greeting stopped (the call moved" to listOf(
                    "effects.log(\"answer: the greeting stopped (\" + why + \"); \"",
                    "cut(\"the call moved \" + (path == Checks.PATH_MIXER ? \"to the mixer\" : \"to its voice path\"))",
                ),
                "recording: audio mode 3, but another app's call is up; the call capture stays" to listOf(
                    "\"another app's call is up\"",
                    "Ln.i(\"recording: audio mode \" + mode + \", but \" + why + \"; the call capture stays\")",
                ),
                // Telecom's yes about an app's call, answered by its list
                // (Checks.appCallUp, PhoneCapture.telecomSaid): the stand-in
                // app's package named (app_call_ringing, app_call_not_listed).
                "recording: Telecom said com.jemcik.jemrec is in a call of its own; its list shows none in front" to
                    listOf(
                        "Ln.i(\"recording: \" + said)",
                        "\"Telecom said \" + String.join(\", \", saidYes)",
                        "\" is in a call of its own\"",
                        "asked + \"; \" + shows",
                        "\"its list shows none in front\"",
                    ),
                // An app whose account keeps its calls from call trackers
                // (Platform.hiddenFromTrackers, 1.13.5), the reason said in
                // the call's words (AppCallAnswer.because):
                // app_call_not_listed.
                "recording: Telecom said com.jemcik.jemrec is in a call of its own; its list shows none in front " +
                    "(com.jemcik.jemrec keeps its calls from call trackers)" to
                    listOf(
                        "Ln.i(\"recording: \" + said)",
                        "\" is in a call of its own\"",
                        "\"its list shows none in front\"",
                        "said + \" (\" + why + \")\"",
                        "pkg + \" keeps its calls from call trackers\"",
                    ),
                // The same answered by the app's call tracker (1.13.5,
                // AppCallPicture): app_call_not_listed, tracking on.
                "recording: Telecom said com.jemcik.jemrec is in a call of its own; the call tracker shows none in front" to
                    listOf(
                        "Ln.i(\"recording: \" + said)",
                        "\"Telecom said \" + String.join(\", \", saidYes)",
                        "\" is in a call of its own\"",
                        "asked + \"; \" + shows",
                        "\"the call tracker shows none in front\"",
                    ),
                // The call report's timeline (CallReport), as Copy a report gives it.
                "audio mode 3" to listOf("report.note(\"audio mode \" + mode)", ".append(\"  audio mode \").append(mode)"),
                // A USB state's run (1.6) of the cable's watch.
                "cable: USB state changed; watching" to listOf(
                    "ReviveLog.note(context, \"cable: \${what ?: \"changed\"}; watching\")",
                    "CableWatch.watch(applicationContext, \"USB state changed\", Trigger.USB_STATE)",
                ),
                // The Default USB configuration's set taken by the recorder
                // (1.7), logged before it writes.
                "usb: Default USB configuration asked (1) - USB setting" to listOf(
                    "Ln.i(\"usb: Default USB configuration asked (\" + value + \") - \" + answer)",
                    "static final String USB_SETTING = \"USB setting\"",
                ),
                "cable: unplugged; watching the recorder" to cable,
                "cable: plugged in; watching the recorder" to cable,
                // The recorder's list of port IDs, written by List.toString:
                // the emulator's port is called "cable".
                "cable: watching USB port(s) [cable" to listOf(
                    "Ln.i(\"cable: watching USB port(s) \" + ports + \" every \"",
                    "java.util.List<String> ports = new java.util.ArrayList<>();",
                ),
                "recorder took it: true" to listOf("recorder took it: \$set, "),
                "wire 1," to listOf("\"wire \${com.jemcik.jemrec.answering.AnsweringMachine.wire(appContext)}, recorder took it"),
                "recorder up (connect CONNECTED)" to listOf(
                    "\"revive: \${if (alive) \"recorder up\" else \"recorder down\"} (connect \${found.connect})\"",
                    "ConnectOutcome.CONNECTED",
                ),
                "revive: adbd STOPPED" to listOf("\"revive: adbd \$adbd\"", "AdbdState.State.STOPPED"),
                "revive: Wireless debugging CYCLE" to listOf("\"revive: Wireless debugging \$step\"", "WirelessStep.CYCLE"),
                // Wireless debugging only to start (1.5): the step, the
                // recorder's answer, and the grant that starts the recorder.
                "revive: Wireless debugging TURN_ON" to listOf("\"revive: Wireless debugging \$step\"", "WirelessStep.TURN_ON"),
                "revive: Wireless debugging LEAVE" to listOf("\"revive: Wireless debugging \$step\"", "WirelessStep.LEAVE"),
                "revive: recorder up (connect CONNECTED)" to listOf(
                    "\"revive: \${if (alive) \"recorder up\" else \"recorder down\"} (connect \${found.connect})\"",
                    "ConnectOutcome.CONNECTED",
                ),
                "revive: Wireless debugging off - the recorder says SWITCHED_OFF" to listOf(
                    "\"revive: Wireless debugging off - the recorder says \${answer ?: \"nothing\"}\"",
                    "WirelessOff.SWITCHED_OFF",
                ),
                "settings: notif listener -> no recorder answered; started: true" to
                    listOf("\"settings: notif listener -> no recorder answered; started: \$up\""),
                "setup: grant -> REFUSED" to listOf(grant, "Outcome.REFUSED"),
                "setup: grant -> GRANTED" to listOf(grant, "Outcome.GRANTED"),
                "keepalive: Wi-Fi run" to keepalive,
                "keepalive: run (attempt" to keepalive,
                "backgroundkill: on open" to listOf("\"backgroundkill: \$where; \"", "checkOwnRecords(app, \"on open\")"),
                "started stopped true" to
                    listOf("\"started stopped \${if (fromDaemon) \"not read (the recorder judged)\" else leftStopped}; \""),
                "newest exit reason 10" to listOf("\"newest exit \${newest?.let {", "\"reason \${it.reason} importance "),
                "debugging off: the recorder says OFF NOW" to
                    listOf("\"debugging off: the recorder says \${reply ?: \"nothing\"}\"", "OFF_NOW = \"OFF NOW\""),
                "debugging off: the recorder says OFF AFTER CALL" to listOf(
                    "\"debugging off: the recorder says \${reply ?: \"nothing\"}\"",
                    "OFF_AFTER_CALL = \"OFF AFTER CALL\"",
                ),
                "debugging back on: USB_DEBUGGING" to listOf(
                    "\"debugging back on: \${off.inOrderBackOn().joinToString { it.name }}\"",
                    "DebugSwitch.USB_DEBUGGING",
                ),
            )
        }
    }
}
