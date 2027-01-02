package com.jemcik.jemrec.ui.screens

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.jemcik.jemrec.playback.PlaySpeed
import com.jemcik.jemrec.playback.PlaySpeedSetting
import com.jemcik.jemrec.playback.PlayedAs
import com.jemcik.jemrec.playback.SkipSilenceSetting
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.MainViewModel
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.speedLabel
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/** The player's speed button and its sheet: in each look, and what a choice
 *  there does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class SpeedTest : ScreenTest() {

    private val app = RuntimeEnvironment.getApplication()

    private fun drawn(state: UiState, look: Look = Look.MEMO, fontScale: Float = 1f) =
        show(fontScale, LookChoice(look)) { AppScaffold(state, viewModel(state)) }

    private fun live(state: UiState = Fixtures.playing()): MainViewModel {
        val vm = viewModel(state)
        show { AppScaffold(vm.state.collectAsState().value, vm) }
        return vm
    }

    private val faster = Fixtures.playing().copy(playSpeed = PlaySpeed.FASTER, skipSilence = true)

    // ---- as it looks

    @Test fun memo() {
        drawn(faster.copy(choosingSpeed = true))
        snapWithDialog("speed")
    }

    @Config(qualifiers = "+night")
    @Test fun memoDark() {
        drawn(faster.copy(choosingSpeed = true))
        snapWithDialog("speed-dark")
    }

    @Test fun deck() {
        drawn(faster.copy(choosingSpeed = true), Look.DECK)
        snapWithDialog("deck-speed")
    }

    @Config(qualifiers = "+night")
    @Test fun multitrackDark() {
        drawn(faster.copy(choosingSpeed = true), Look.MULTITRACK)
        snapWithDialog("multitrack-speed-dark")
    }

    /** At twice the text every speed is whole, and the sheet scrolls to its end. */
    @Test fun largeText() {
        drawn(faster.copy(choosingSpeed = true), fontScale = 2f)
        snapWithDialog("speed-large-text")
        compose.onNodeWithText("Skip silence").performScrollTo().assertIsDisplayed()
    }

    // ---- as it works

    /** As it comes: as recorded, nothing skipped. The sheet stays up as its
     *  choices are made, and each is kept and heard at once (PlayedAs is what
     *  PlaybackService plays by). */
    @Test fun aSpeedAndTheSwitchAreKept() {
        val vm = live()
        compose.onNodeWithContentDescription("Playback speed: 1x").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("1x").assertIsSelected()
        compose.onNodeWithText("Skip silence").assertIsOff()
        assertEquals(1f, PlayedAs.of(app).speed)
        assertFalse(PlayedAs.of(app).skipSilence)

        compose.onNodeWithText("1.5x").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("1.5x").assertIsSelected()
        assertEquals(PlaySpeed.FAST, PlaySpeedSetting.of(app))
        assertEquals(1.5f, PlayedAs.of(app).speed)

        compose.onNodeWithText("Skip silence").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Skip silence").assertIsOn()
        assertTrue(SkipSilenceSetting.of(app))
        assertTrue(PlayedAs.of(app).skipSilence)

        vm.dismissSpeed()
        compose.waitForIdle()
        compose.onAllNodesWithText("Skip silence").assertCountEquals(0)
        compose.onNodeWithContentDescription("Playback speed: 1.5x, skipping silence").assertIsDisplayed()
    }

    /** The button opens the sheet and does nothing else: the row's own tap,
     *  under it, would pause. In each look, a finger wide. */
    private fun theButtonOpensTheSheet(look: Look) {
        val vm = viewModel(Fixtures.playing())
        show(look = LookChoice(look)) { AppScaffold(vm.state.collectAsState().value, vm) }
        val button = compose.onNodeWithContentDescription("Playback speed: 1x")
        assertTrue(button.getUnclippedBoundsInRoot().width >= 40.dp)
        button.performClick()
        compose.waitForIdle()
        assertTrue(vm.state.value.choosingSpeed)
        assertTrue(vm.state.value.playing)
        assertEquals(Fixtures.recordings().first().name, vm.state.value.playingName)
    }

    @Test fun memosButtonOpensTheSheet() = theButtonOpensTheSheet(Look.MEMO)

    @Test fun decksButtonOpensTheSheet() = theButtonOpensTheSheet(Look.DECK)

    @Test fun multitracksButtonOpensTheSheet() = theButtonOpensTheSheet(Look.MULTITRACK)

    /** Said as the language writes a number. */
    @Test fun aSpeedIsWrittenAsTheLanguageDoes() {
        assertEquals(listOf("0.75x", "1x", "1.25x", "1.5x", "2x"), PlaySpeed.entries.map(::speedLabel))
        RuntimeEnvironment.setQualifiers("+de-rDE")
        assertEquals("1,25x", speedLabel(PlaySpeed.FASTER))
    }

    /** A name too long for its line goes up to the buttons, in every look:
     *  2dp from the earpiece, an icon with 10dp of its own round it, and 8dp
     *  from the speed, which has none. 12dp more than that cut names the row
     *  has room for (the Honor, 2027-01-02). */
    private fun aLongNameGoesUpToTheButtons(look: Look) {
        val name = "Christopher Montgomery-Fitzgerald of Aberdeen"
        val played = Fixtures.playing()
        val long = played.copy(
            recordings = played.recordings.map { if (it.name == played.playingName) it.copy(caller = name, callerFavorite = false) else it },
        )
        var state by mutableStateOf(long)
        show(look = LookChoice(look)) { AppScaffold(state, viewModel(long)) }
        fun apart(firstButton: String): Dp =
            compose.onNodeWithContentDescription(firstButton).getUnclippedBoundsInRoot().left -
                compose.onNodeWithText(name, useUnmergedTree = true).getUnclippedBoundsInRoot().right

        assertEquals(2f, apart("Playing through the loudspeaker - tap for the earpiece").value, 0.6f)
        state = long.copy(earpieceOffered = false)
        compose.waitForIdle()
        assertEquals(8f, apart("Playback speed: 1x").value, 0.6f)
    }

    @Test fun inMemoALongNameGoesUpToTheButtons() = aLongNameGoesUpToTheButtons(Look.MEMO)

    @Test fun inDeckALongNameGoesUpToTheButtons() = aLongNameGoesUpToTheButtons(Look.DECK)

    @Test fun inMultitrackALongNameGoesUpToTheButtons() = aLongNameGoesUpToTheButtons(Look.MULTITRACK)
}
