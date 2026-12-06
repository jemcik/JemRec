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
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.lifecycle.viewModelScope
import androidx.media3.session.MediaController
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.jemcik.jemrec.ui.AnswerUi
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.LocalNow
import com.jemcik.jemrec.ui.MainViewModel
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.util.Locale
import java.util.TimeZone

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
abstract class ScreenTest {

    // An empty activity to draw into. Declaring one in the app's manifest
    // would put it in the debug APK - the build that runs on phones - so it
    // is registered with Robolectric's package manager instead.
    private val emptyActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    val compose = createAndroidComposeRule<ComponentActivity>()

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
        val outliving = listOf(com.jemcik.jemrec.ui.OUTLIVING, com.jemcik.jemrec.ui.AnswerController.outliving)
        fun running() = outliving.flatMap { it.coroutineContext.job.children.filter { child -> !child.isCompleted } }
        val sendsUntil = System.currentTimeMillis() + 15_000
        while (running().isNotEmpty() && System.currentTimeMillis() < sendsUntil) {
            main.idle()
            Thread.sleep(5)
        }
        // One still running after the cap is cancelled before the test fails
        // by name: left, it would call into a context already gone during
        // the next test, M1's failure with the blame moved (1.14's second
        // review of fixes, n7).
        val left = running()
        if (left.isNotEmpty()) {
            left.forEach { it.cancel() }
            val cancelledUntil = System.currentTimeMillis() + 5_000
            while (running().isNotEmpty() && System.currentTimeMillis() < cancelledUntil) {
                main.idle()
                Thread.sleep(5)
            }
        }
        check(left.isEmpty()) { "a send this test started outlived it: $left" }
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

    /** Compares the screen with app/src/test/screenshots/[name].png - and at
     *  the default text size, first holds every row's supporting text to
     *  three lines (SUMMARY_TAG). */
    fun snap(name: String) {
        if (shownFontScale == 1f) {
            val long = summaryLines().filter { it.second > 3 }
            assertTrue("$name: supporting text past three lines: $long", long.isEmpty())
        }
        compose.onRoot().captureRoboImage(path(name), roborazziOptions = OPTIONS)
    }

    /** Each row's supporting text on screen now, with its line count. */
    fun summaryLines(): List<Pair<String, Int>> =
        compose.onAllNodesWithTag(SUMMARY_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
            val laid = mutableListOf<TextLayoutResult>()
            assertTrue("a row's supporting text laid out", node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid) == true)
            laid.first().let { it.layoutInput.text.text to it.lineCount }
        }

    /** The same, for a dialog - which is a window of its own, over the screen. */
    @OptIn(ExperimentalRoborazziApi::class)
    fun snapWithDialog(name: String) = captureScreenRoboImage(path(name), roborazziOptions = OPTIONS)

    private fun path(name: String) = "src/test/screenshots/$name.png"

    companion object {
        val OPTIONS = RoborazziOptions()

        /** The phone the screenshots are taken on: 360 dp wide, 1.5x. */
        const val PHONE = "w360dp-h800dp-hdpi"
    }
}
