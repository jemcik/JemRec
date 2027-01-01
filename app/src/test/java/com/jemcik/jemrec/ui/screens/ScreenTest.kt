package com.jemcik.jemrec.ui.screens

import android.app.Application
import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.MultiParagraph
import androidx.compose.ui.text.MultiParagraphIntrinsics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.resolveDefaults
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.viewModelScope
import androidx.media3.session.MediaController
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.jemcik.jemrec.text.SwitchedText
import com.jemcik.jemrec.text.TextFiles
import com.jemcik.jemrec.text.Words
import com.jemcik.jemrec.text.isWide
import com.jemcik.jemrec.text.spacedAsEnglish
import com.jemcik.jemrec.ui.AnswerUi
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.LocalNow
import com.jemcik.jemrec.ui.MainViewModel
import com.jemcik.jemrec.ui.STEADY_LINE
import com.jemcik.jemrec.ui.STEADY_SHOWN
import com.jemcik.jemrec.ui.SUMMARY_TAG
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.forgetAppIcons
import com.jemcik.jemrec.ui.iconsLoadOn
import com.jemcik.jemrec.ui.theme.JemRecTheme
import com.jemcik.jemrec.ui.theme.LookChoice
import com.jemcik.jemrec.ui.theme.Looks
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.ceil

/**
 * What the screen tests share: the real composables drawn under Robolectric,
 * at a fixed time, in a fixed language and time zone, so the same state draws
 * the same pixels on any machine on any day.
 *
 * Each test class runs with Robolectric's own Conscrypt off (@ConscryptMode):
 * the app ships Android's Conscrypt, whose classes would shadow Robolectric's
 * desktop copy and fail to find their native library - and nothing drawn here
 * needs TLS.
 *
 * The screens are given a UiState of the test's own and a real MainViewModel
 * that only the taps reach - nothing here starts the recorder, reads the call
 * log or touches the disk. AppScaffold is what MainScreen draws, without
 * MainScreen's reaching out to the device.
 */
abstract class ScreenTest(
    /** What the drawing runs in beside the test's clock: the phone's animator
     *  scale (MotionDurationScale), for a phone with its animations off. */
    effects: CoroutineContext = EmptyCoroutineContext,
) {

    // An empty activity to draw into. Declaring one in the app's manifest
    // would put it in the debug APK - the build that runs on phones - so it
    // is registered with Robolectric's package manager instead.
    private val emptyActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    val compose = createAndroidComposeRule<ComponentActivity>(effectContext = effects)

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(emptyActivity).around(compose)

    private val locale = Locale.getDefault()
    private val zone = TimeZone.getDefault()

    @Before fun fixLanguageAndZone() {
        Locale.setDefault(Locale.UK)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After fun restoreLanguageAndZone() {
        Locale.setDefault(locale)
        TimeZone.setDefault(zone)
    }

    /** show() reads the icons inline; the next test class, a screen test or
     *  not, gets the app's own way back. */
    @After fun restoreIconLoading() {
        iconsLoadOn = kotlinx.coroutines.Dispatchers.IO
    }

    /** A view model over [state] - and the answering machine's [answer] -
     *  that only the taps reach. Its playback session never connects, unless
     *  [connectSession] says otherwise: a tap that plays changes the screen as
     *  the app does before the session answers, and no further. */
    fun viewModel(
        state: UiState = UiState(),
        answer: AnswerUi? = null,
        connectSession: (Application) -> ListenableFuture<MediaController> = { SettableFuture.create() },
    ) = MainViewModel(RuntimeEnvironment.getApplication(), state, answer, connectSession = connectSession)
        .also { models += it }

    private val models = mutableListOf<MainViewModel>()

    /**
     * Each view model's work stopped, and waited for, before Robolectric
     * takes the app down. Left running, a refresh on the IO dispatcher
     * outlived its test and called into a context already gone - measured
     * under JaCoCo (-Pcoverage), whose slower run made BehaviourTest fail
     * with "activityThread is null" in CallLogLookup.granted.
     *
     * The waiting keeps the main looper turning: part of that work finishes
     * on the main thread, and blocking it to join (runBlocking) hung the
     * whole run. Capped, so a stuck job cannot hang it either.
     *
     * Then what the test started that outlives the screen - the recorder's
     * sends (Actions.OUTLIVING, AnswerController's), which the screen's end
     * does not cancel - is let end too, and a test that leaves one running
     * fails by its own name. Left over, a send's return to the main thread
     * was dropped when Robolectric made the next test's looper, and the
     * send never ended: every later settle() waited for it in vain, and it
     * kept the recorder's settings lock (DaemonClient.settingSends) - 23 of
     * BusyPolicyTest's tests failed after BehaviourTest's sends (1.14's
     * review of round 2's fixes).
     */
    @After fun stopViewModels() {
        models.forEach { it.viewModelScope.cancel() }
        val main = shadowOf(Looper.getMainLooper())
        val until = System.currentTimeMillis() + 5_000
        while (models.any { !it.viewModelScope.coroutineContext.job.isCompleted } &&
            System.currentTimeMillis() < until
        ) {
            main.idle()
            Thread.sleep(5)
        }
        outlivingEnds()
    }

    /**
     * Whether WhatsApp, Telegram, Viber and Google Meet are "installed", so their icons
     * mark messenger calls as they do on a phone. A test of the rarer case -
     * an app uninstalled since, its name in words instead - turns it off.
     */
    var messengersInstalled = true

    /** Draws [content] as the app would: its theme - [look], Memo unless
     *  said, or with null the saved choice as it changes, as the activity
     *  draws it - its background, the fixed clock, and the text at
     *  [fontScale] times the phone's size. */
    fun show(fontScale: Float = 1f, look: LookChoice? = LookChoice(), content: @Composable () -> Unit) {
        forgetAppIcons()
        // Read inline, so waitForIdle below waits for the icons too (iconsLoadOn).
        iconsLoadOn = kotlinx.coroutines.Dispatchers.Unconfined
        if (messengersInstalled) {
            val pm = shadowOf(RuntimeEnvironment.getApplication().packageManager)
            // A plain coloured circle each, standing in for the apps' icons -
            // not their logos, which are theirs.
            for ((pkg, colour) in listOf(
                "com.whatsapp" to 0xFF25D366.toInt(),
                "org.telegram.messenger" to 0xFF2AABEE.toInt(),
                // Telegram from telegram.org (issue #93): the same circle.
                "org.telegram.messenger.web" to 0xFF2AABEE.toInt(),
                "com.viber.voip" to 0xFF7360F2.toInt(),
                "com.google.android.apps.tachyon" to 0xFF00897B.toInt(),
            )) {
                pm.installPackage(PackageInfo().apply { packageName = pkg; applicationInfo = ApplicationInfo().apply { packageName = pkg } })
                pm.setApplicationIcon(pkg, ShapeDrawable(OvalShape()).apply { paint.color = colour })
            }
        }
        shownFontScale = fontScale
        // The phone's own too: a dialog or a sheet is a window of its own, and
        // takes its text size from the phone, not from the density given below.
        if (fontScale != 1f) {
            RuntimeEnvironment.setFontScale(fontScale)
            compose.activityRule.scenario.recreate()
        }
        switched = SwitchedText(RuntimeEnvironment.getApplication(), Words.here()).also { Words.source = it }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalNow provides { Fixtures.NOW },
                LocalDensity provides Density(density.density, fontScale),
            ) {
                JemRecTheme(look ?: Looks.changes(RuntimeEnvironment.getApplication()).collectAsState().value) {
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** What MainScreen draws (AppScaffold) over [vm]'s state as it changes,
     *  as [show] draws anything. */
    fun showApp(vm: MainViewModel, fontScale: Float = 1f, look: LookChoice? = LookChoice()) = show(fontScale, look) {
        val state by vm.state.collectAsState()
        AppScaffold(state, vm)
    }

    private var shownFontScale = 1f

    /** The text of the screen shown, which [snap] changes under it. */
    internal var switched: SwitchedText? = null

    /** Compares the screen with app/src/test/screenshots/[name].png - and at
     *  the default text size, first holds every row's supporting text to
     *  three lines (SUMMARY_TAG). */
    fun snap(name: String) {
        if (shownFontScale == 1f) {
            val long = summaryLines().filter { it.second > 3 }
            assertTrue("$name: supporting text past three lines: $long", long.isEmpty())
        }
        compose.onRoot().captureRoboImage(path(name), roborazziOptions = OPTIONS)
        readInOtherLanguages(name) { path, options -> compose.onRoot().captureRoboImage(path, roborazziOptions = options) }
    }

    /**
     * The same screen with its text changed under it, then back in English:
     * every text in marks, where one with none was left in the code; then
     * each translation, where a row's supporting text keeps to its three
     * lines and nothing is cut off that English is not.
     *
     * To look at them all: with a folder app/build/screens-uk there, each is
     * drawn into it in Ukrainian; and so for another language's.
     */
    private fun readInOtherLanguages(name: String, capture: (String, RoborazziOptions) -> Unit) {
        val text = switched ?: return
        // Drawn in a translation to begin with (UkrainianScreenshots).
        if (Words.language != "en") {
            if (Words.language in TextFiles.RIGHT_TO_LEFT) assertEquals(name, emptyList<String>(), outOfOrder())
            return
        }
        // Nor where a test holds the clock, for a cursor that never stops
        // blinking: the changed text would not come to rest either.
        if (!compose.mainClock.autoAdvance) return
        val wrong = mutableListOf<String>()
        val cutInEnglish = cutOff().map { it.first }.toSet()
        fun say(shown: SwitchedText.Shown) {
            text.shown = shown
            compose.waitForIdle()
        }
        say(SwitchedText.Shown.Marked)
        wrong += said().flatMap(SwitchedText::unmarked).flatMap(::notGiven).map { "left in the code: $it" }
        for (language in TextFiles.languages) {
            say(SwitchedText.Shown.Translated(language))
            assertEquals("$name: the language the screen is in", language, Words.language)
            if (shownFontScale == 1f) wrong += summaryLines().filter { it.second > 3 }.map { "${it.second} lines: ${it.first}" }
            wrong += cutOff().filter { it.first !in cutInEnglish }.map { "cut off: ${it.second}" }
            if (language in TextFiles.RIGHT_TO_LEFT) wrong += outOfOrder()
            // Joined in the code as English joins: a space after "。" (Words.kt).
            if (language in setOf("ja", "zh-CN")) wrong += said().filter(::spacedAsEnglish).map { "a space at a mark: $it" }
            val pictures = File("build/screens-$language")
            if (pictures.isDirectory) capture(File(pictures, "$name.png").path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        }
        say(SwitchedText.Shown.English)
        assertTrue("$name in other languages:\n" + wrong.distinct().joinToString("\n"), wrong.isEmpty())
    }

    /** The parts of an unmarked [text] that no fixture gave the screen: a
     *  line is often a person, an app and a time with dots between. */
    private fun notGiven(text: String): List<String> = text.split('\u00B7', '\u2192', '\n').map(String::trim)
        .filter { part -> part.any(Char::isLetter) && (GIVEN + given.map(::Regex)).none { it.matches(part) } }

    /** What this test's own state hands its screens ready made, in English:
     *  beside [GIVEN], and only here. */
    open val given: List<String> = emptyList()

    private fun nodes(): List<SemanticsNode> =
        compose.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes()

    /** Everything on screen, or in a dialog over it, that is read or heard. */
    private fun said(): List<String> = nodes().flatMap { node ->
        val c = node.config
        c.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            c.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(
                c.getOrNull(SemanticsProperties.StateDescription),
                c.getOrNull(SemanticsProperties.PaneTitle),
                c.getOrNull(SemanticsActions.OnClick)?.label,
                c.getOrNull(SemanticsActions.OnLongClick)?.label,
            )
    }

    /** Texts on screen now, by their place in it, that end in "..." for want of room or lose a line -
     *  or, at the normal text size, break a word in the middle: at twice it a
     *  long word alone is wider than its column, and Android breaks it. */
    fun cutOff(): List<Pair<Int, String>> = nodes().filter { it.layoutInfo.isPlaced && !onlySizes(it) }.mapNotNull { node ->
        val laid = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
        // Measured line by line: hasVisualOverflow compares the box with the
        // width the text might have taken, and says yes of a line that fits.
        laid.firstOrNull()?.takeIf {
            val lines = it.asDrawn()
            lines.didExceedMaxLines ||
                lines.lineCount > 0 && lines.getLineBottom(lines.lineCount - 1) >= it.size.height + spare(it.layoutInput.text.text, lines) ||
                (0 until lines.lineCount).any { n -> lines.isLineEllipsized(n) || lines.getLineRight(n) - lines.getLineLeft(n) >= it.size.width + 1 } ||
                shownFontScale == 1f && (1 until lines.lineCount).any { n -> brokenAt(it.layoutInput.text.text, lines.getLineStart(n)) }
        }?.let { node.id to it.layoutInput.text.text }
    }

    /** What stands on the screen in the wrong order where Hebrew meets Latin
     *  letters and numbers (DrawnOrder), with the text it is in. */
    fun outOfOrder(): List<String> = nodes().filter { it.layoutInfo.isPlaced && !onlySizes(it) }.flatMap { node ->
        val laid = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
        val text = laid.firstOrNull() ?: return@flatMap emptyList()
        val said = text.layoutInput.text.text
        // The whole screen goes the text's way; what runs with time has no words.
        val way = if (Words.language in TextFiles.RIGHT_TO_LEFT) LayoutDirection.Rtl else LayoutDirection.Ltr
        listOfNotNull("laid out ${text.layoutInput.layoutDirection}: $said".takeIf { text.layoutInput.layoutDirection != way && said.any(Char::isLetter) }) +
            DrawnOrder.wrong(said, text.withDefaults()).map { "out of order: $it, in: $said" }
    }

    /** How far below its box a text's last line may end: a pixel, and in
     *  Chinese and Japanese, whose letters a fallback font draws, four more a
     *  line, by which one layout of a text is taller than the next: 28 where
     *  24 were drawn, with nothing cut off (Deck's trash in Chinese). */
    private fun spare(text: String, lines: MultiParagraph): Float =
        if (text.any(::isWide)) 4f * lines.lineCount + 1 else 1f

    /**
     * The lines as they are on the screen. What a Text's semantics hand out is
     * laid out a second time, without Compose's own defaults for its style
     * (ParagraphLayoutCache.slowCreateTextLayoutResultOrNull), and Chinese and
     * Japanese break their lines otherwise in it: three lines handed out where
     * two were drawn (1.26). So one that comes out taller than its box is laid
     * out here once more, with them.
     */
    private fun TextLayoutResult.asDrawn(): MultiParagraph =
        if (!layoutInput.text.any(::isWide) || multiParagraph.height < size.height + spare(layoutInput.text.text, multiParagraph)) multiParagraph else withDefaults()

    private fun TextLayoutResult.withDefaults(): MultiParagraph = with(layoutInput) {
        val all = MultiParagraphIntrinsics(text, resolveDefaults(style, layoutDirection), placeholders, density, fontFamilyResolver)
        // A least width is the box's, not the lines'; and one that may not
        // wrap is as wide as it is, as is one in a row that scrolls, whose
        // width has no end: from the right, no place in it could be told.
        val within = constraints.copyMaxDimensions()
        MultiParagraph(
            all,
            if (within.hasBoundedWidth && (softWrap || overflow == TextOverflow.Ellipsis)) within else within.copy(maxWidth = ceil(all.maxIntrinsicWidth).toInt()),
            maxLines,
            overflow,
        )
    }

    /** Laid out unseen, to size a header's line (SteadyLine): its word at full
     *  size, where the one seen shrinks to fit. */
    private fun onlySizes(node: SemanticsNode): Boolean = generateSequence(node) { it.parent }
        .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
        .firstOrNull { it == STEADY_LINE || it == STEADY_SHOWN } == STEADY_LINE

    /** Whether a line that starts at [at] starts inside a word: in Chinese and
     *  Japanese, whose words have no spaces between, a line may. */
    private fun brokenAt(text: String, at: Int) = at in 1 until text.length &&
        inWord(text[at - 1]) && inWord(text[at]) && !(isWide(text[at - 1]) || isWide(text[at]))

    /** A letter, or one of Hindi's vowel signs, which are marks to Java. */
    private fun inWord(c: Char) = c.isLetter() || c.category in setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK)

    /** Each row's supporting text on screen now, with its line count. */
    fun summaryLines(): List<Pair<String, Int>> =
        compose.onAllNodesWithTag(SUMMARY_TAG, useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
            val laid = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
            laid.firstOrNull()?.let { it.layoutInput.text.text to it.asDrawn().lineCount }
        }

    /** The same, for a dialog - which is a window of its own, over the screen. */
    @OptIn(ExperimentalRoborazziApi::class)
    fun snapWithDialog(name: String) {
        captureScreenRoboImage(path(name), roborazziOptions = OPTIONS)
        readInOtherLanguages(name) { path, options -> captureScreenRoboImage(path, roborazziOptions = options) }
    }

    private fun path(name: String) = "src/test/screenshots/$name.png"

    companion object {
        val OPTIONS = RoborazziOptions()

        /** What the screens show that is no text of JemRec's: the fixtures'
         *  people, apps, networks and folders, a phone maker's own menu, and
         *  the sentences a test hands a screen's state ready made. */
        private val GIVEN = listOf(
            "Daniel Okafor|Dr\\. Lena Vogel|Hana Sato|Marcus Chen|Olena Koval|Olivia Bennett|Priya Raman|Sofia Marchetti|Taras Shevchuk",
            "\\p{Lu}{2}", // A person's initials.
            "Google Meet|Google Voice|imo|imo Lite|Jitsi Meet|Messenger|Microsoft Teams|Signal|Telegram|Telegram \\(telegram\\.org\\)|" +
                "Viber|WeChat|WhatsApp|WHATSAPP|WhatsApp, Telegram|Zoom",
            "2G|VoLTE",
            "Recordings/JemRec|Sounds/CallRecord",
            "App launch|Find JemRec, switch it to Manage manually, and leave its switches on\\.", // AutoStart's, made in the test.
            "\\d+ Oct, \\d+:\\d+|28 Sept, 09:16", // Fixtures' days, made in English.
            "LTR|RTL|in|out", // DirectionArrowTest's own labels.
            "Documents/Calls", // A folder the user chose.
            "[\\w\u200B+@ ]+\\.ogg", // File names, the same in any language.
            "Dialog|Bottom Sheet|Close sheet|Drag handle|show tooltip", // Compose's own, spoken: it brings its translations.
            "\\[17:46:08] PASS - a call would be recorded|(recorder|codec|mode|tracking): .*", // The self-test's lines: English for all.
        ).map(::Regex)

        /** The phone the screenshots are taken on: 360 dp wide, 1.5x. */
        const val PHONE = "w360dp-h800dp-hdpi"
    }
}
