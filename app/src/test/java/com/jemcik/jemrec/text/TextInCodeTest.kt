package com.jemcik.jemrec.text

import com.jemcik.jemrec.contract.Repo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No text for the user is written in the code, where no translation reaches
 * it: each place that shows or speaks one is given words(), not a literal.
 * The screen tests look for the same on the screens drawn (ScreenTest); this
 * reads the notifications, the snackbars and what is only spoken too.
 *
 * Android's lint has a rule of the kind (HardcodedText) for XML layouts alone.
 */
class TextInCodeTest {
    /** Where a text goes: a call's first value, or one given by its name. */
    private val shown = listOf(
        """\bText\(\s*(?:text = )?""",
        """\b(?:text|title|summary|subtitle|label|contentDescription|stateDescription|paneTitle|onClickLabel|supporting|headline|message|hint|placeholder|detail|note|action) = """,
        """\.(?:setContentTitle|setContentText|bigText|setSubText|setTicker|setLabel|setTitle|setBigContentTitle|setSummaryText|addLine)\(\s*""",
        """\b(?:tell|showSnackbar)\(\s*""",
        """\bmakeText\([^,()]*,\s*""",
        """\bNotificationChannel\([^,()]*,\s*""",
        """\.Action\.Builder\([^,]*,\s*""",
    ).map { Regex("$it(if \\([^\\n]*\\) )?\"((?:[^\"\\\\]|\\\\.)*)\"") }

    /** Literals in such a place that are not text for the user. */
    private val notText = setOf(
        "JemRec",
        // Animations, named for Android Studio's inspector.
        "avatarFlip", "start", "end", "chase", "chase-at", "scan", "scan-at", "player", "open", "playing",
    )

    private fun literals(code: String): List<String> = shown.flatMap { sink ->
        sink.findAll(code).map { it.groupValues[2] }
    }.filter { literal -> Regex("""\p{L}{2,}""").containsMatchIn(literal.replace(Regex("""\$\{[^}]*\}|\$\w+"""), " ")) }

    @Test fun noTextForTheUserIsInTheCode() {
        assertTrue("the app's files read", Repo.appFiles().size > 100)
        val left = Repo.appFiles().flatMap { (file, code) -> literals(code).filter { it !in notText }.map { "$file: $it" } }
        assertEquals("Text in the code, which no translation reaches: move it to res/values", emptyList<String>(), left)
    }

    /** What is put in capitals or small letters as English does it, and is no
     *  text for the user: a country's code, a menu's token, a tag's name, a
     *  phone's maker, what the log or a report says, a name's colour, two
     *  names compared. */
    private val casedAsEnglish = setOf(
        "PhoneNumbers.kt", "Menu.kt", "RecordingTags.kt", "DeviceSkin.kt", "DebugNotificationCleaner.kt",
        "SaveHold.kt", "AdbdFinder.kt", "SetupReport.kt", "CallerColours.kt", "OnePerson.kt",
        // capitals() and capitalFirst() themselves.
        "Words.kt",
    )

    /** A text's capitals are its language's: Turkish "i" is "İ", and
     *  uppercase() makes it "I" everywhere. */
    @Test fun capitalsAreTheLanguagesOwn() {
        val cased = Regex("""(?:\.|::)(?:uppercase|lowercase|titlecase|capitalize|toUpperCase|toLowerCase)(?:Char)?\b""")
        val here = Repo.appFiles().filter { (_, code) -> cased.containsMatchIn(code) }.map { it.first }.toSet()
        assertEquals("Not capitals() or capitalFirst()", casedAsEnglish.sorted(), here.sorted())
    }

    /** Two texts put side by side in the code: with a space, a comma. */
    private val glued = listOf(
        """[\w)}]\s*\+\s*"[ ,;:.]+"\s*\+\s*\w""",
        // Whatever stands before it: `if (more) " " + words(...)`.
        """"[ ,;:]+"\s*\+\s*(?:words|counted|listed|strung|phoneName)\(""",
        """append\("[ ,;:.]+"\)""",
        """joinToString\(\s*(?:separator = )?"[,;.]? "\s*[,)]""",
        // With no separator named it is ", ".
        """joinToString(?:\(\s*\)|\s*\{)""",
        // "$a $b", "${a.b(c)}, ${d}".
        """"(?:\$\w+|\$\{(?:[^{}"]|"[^"]*"|\{[^{}]*\})*\})[ ,;.]+\$""",
    ).map(::Regex)

    /** What joins no text for the user: reports, the log, a call's wire words,
     *  what a phone says of itself. */
    private val noText = setOf(
        "WirelessConnect.kt", "LastCallReport.kt", "SelfTest.kt", "DeviceSkin.kt", "AdbTransport.kt",
    )

    /**
     * Nor are two texts joined there: how is the language's own. Chinese and
     * Japanese put no space between sentences, and a comma of their own
     * between things in a list. sentences(), clauses(), listed() and strung()
     * do it.
     */
    @Test fun noTextsAreJoinedInTheCode() {
        val left = Repo.appFiles().filter { (file, _) -> file !in noText }.flatMap { (file, code) ->
            glued.flatMap { it.findAll(code) }.map { it.range.first to "$file: ${it.value.replace(Regex("\\s+"), " ")}" }.distinct().map { it.second }
        }
        assertEquals(
            "Texts joined in the code, as English joins them: sentences(), clauses(), listed() or strung()",
            joinsNoText.sorted().joinToString("\n"), left.sorted().joinToString("\n"),
        )
        for (code in listOf(
            """words(R.string.a) + " " + words(R.string.b)""", """found + " " + words(R.string.b)""", """a + if (b) " " + words(R.string.b) else """"", """found + " " +
                words(R.string.b)""", """listOfNotNull(a, b).joinToString(" ")""", """names.joinToString(", ")""", """names.joinToString { it.name }""",
            """"${'$'}found ${'$'}remedy"""", """"${'$'}first ${'$'}{on.single().first}"""", """"${'$'}{it.label}, ${'$'}{at(it.at)}"""", """what + " " + todo""",
            """append(" ")""",
        )) assertTrue(code, glued.any { it.containsMatchIn(code) })
    }

    /**
     * Those that are no text for the user, so that a new one is seen: lines
     * of the log, the phone's name for a report, what is stored, sent to the
     * recorder or a file's name, a list's key. And one that is: a missed
     * call's day and time, whose comma would part them in a line of its own
     * commas ([com.jemcik.jemrec.calls.MissedCalls.at]).
     */
    private val joinsNoText = """
        AdbdFinder.kt: append("; ")
        AdbdFinder.kt: joinToString {
        AnswerDiagnostics.kt: "${'$'}{keep.check.name} ${'$'}
        AnswerDiagnostics.kt: joinToString(" ")
        AnswerDiagnostics.kt: joinToString(" ")
        AnswerDiagnostics.kt: joinToString(" ")
        AnsweringMachine.kt: "${'$'}{if (on) 1 else 0},${'$'}
        AppCalls.kt: "${'$'}total, ${'$'}
        DebugSwitchesOff.kt: joinToString {
        FileNames.kt: "${'$'}{honorStem(party?.name, number, honorStamp().format(Date(startedAt)))}.${'$'}
        FileNames.kt: "${'$'}{stem.removeSuffix(taken)}.${'$'}
        MissedCalls.kt: "${'$'}{Dates.day(millis)} ${'$'}
        MissedCalls.kt: joinToString {
        PermissionRequest.kt: joinToString()
        ReviveLog.kt: "${'$'}{time.format(Date())} ${'$'}
        SettingsFileScreen.kt: "${'$'}i ${'$'}
        SettingsSync.kt: joinToString {
        SettingsSync.kt: joinToString {
        SettingsSync.kt: joinToString {
        ThisPhone.kt: "${'$'}{Build.MANUFACTURER} ${'$'}
    """.trimIndent().lines()

    @Test fun itFindsTextInEachPlace() {
        for (code in listOf(
            """Text("Hello there")""", """Text(text = "Hello ${'$'}name")""", """title = "Hello"""", """.setContentTitle("Hello")""",
            """log.tell("could not")""", """Toast.makeText(app, "Hello", 1)""", """NotificationChannel(ID, "Calls", 3)""",
            """contentDescription = if (on) "Turn off" else "Turn on"""", """Notification.Action.Builder(null, "Undo", it)""",
        )) assertTrue(code, literals(code).isNotEmpty())
        assertEquals(emptyList<String>(), literals("""Text("${'$'}{a.b} · ${'$'}c"); title = words(R.string.x); Text("%")"""))
    }
}
