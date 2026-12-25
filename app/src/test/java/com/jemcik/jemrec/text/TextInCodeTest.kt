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
        "avatarFlip", "start", "end", "chase", "chase-at", "scan", "scan-at",
    )

    private fun literals(code: String): List<String> = shown.flatMap { sink ->
        sink.findAll(code).map { it.groupValues[2] }
    }.filter { literal -> Regex("""\p{L}{2,}""").containsMatchIn(literal.replace(Regex("""\$\{[^}]*\}|\$\w+"""), " ")) }

    @Test fun noTextForTheUserIsInTheCode() {
        assertTrue("the app's files read", Repo.appFiles().size > 100)
        val left = Repo.appFiles().flatMap { (file, code) -> literals(code).filter { it !in notText }.map { "$file: $it" } }
        assertEquals("Text in the code, which no translation reaches: move it to res/values", emptyList<String>(), left)
    }

    @Test fun itFindsTextInEachPlace() {
        for (code in listOf(
            """Text("Hello there")""", """Text(text = "Hello ${'$'}name")""", """title = "Hello"""", """.setContentTitle("Hello")""",
            """log.tell("could not")""", """Toast.makeText(app, "Hello", 1)""", """NotificationChannel(ID, "Calls", 3)""",
            """contentDescription = if (on) "Turn off" else "Turn on"""", """Notification.Action.Builder(null, "Undo", it)""",
        )) assertTrue(code, literals(code).isNotEmpty())
        assertEquals(emptyList<String>(), literals("""Text("${'$'}{a.b} · ${'$'}c"); title = words(R.string.x); Text("%")"""))
    }
}
