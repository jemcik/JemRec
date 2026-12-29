package com.jemcik.jemrec.ui.screens

import com.jemcik.jemrec.recordings.Waveforms
import com.jemcik.jemrec.setup.SetupStep
import com.jemcik.jemrec.system.GlobalSettings
import com.jemcik.jemrec.ui.AnswerUi
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.HomeTab
import com.jemcik.jemrec.ui.Screen
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/**
 * The app in each language 1.26 and 1.27 brought, four screens a language: home, the
 * header's short words with the recorder down, Settings, and the setup step a
 * wrong word stops. Ukrainian has more of its own (UkrainianScreenshots), and
 * every other screen is read in every language without a picture
 * (ScreenTest.readInOtherLanguages).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
abstract class TranslatedScreenshots(private val language: String) : ScreenTest() {
    @Before fun rowWaveforms() {
        Waveforms.override = { name -> Fixtures.waveform(name.hashCode().toLong()) }
    }

    @After fun noRowWaveforms() {
        Waveforms.override = null
    }

    private fun drawn(state: UiState, look: Look) =
        show(look = LookChoice(look)) { AppScaffold(state, viewModel(state, AnswerUi(enabled = true))) }

    @Test fun home() {
        drawn(Fixtures.playing(), Look.MEMO)
        snap("$language-home")
    }

    @Test fun recorderDown() {
        drawn(Fixtures.ready().copy(daemonRunning = false, homeTab = HomeTab.CALLS), Look.DECK)
        snap("$language-deck-calls")
    }

    @Config(qualifiers = "+h2900dp-night")
    @Test fun settings() {
        drawn(Fixtures.ready().copy(screen = Screen.SETTINGS), Look.MULTITRACK)
        snap("$language-settings-multitrack-dark")
    }

    @Config(qualifiers = "+h1100dp")
    @Test fun pairing() {
        drawn(
            Fixtures.ready().copy(
                step = SetupStep.NEEDS_PAIRING, usbDebugging = GlobalSettings.Reading.OFF, wirelessDebugging = GlobalSettings.Reading.OFF,
            ),
            Look.MEMO,
        )
        snap("$language-setup-pairing")
    }
}

@Config(sdk = [36], qualifiers = "es-rES-${ScreenTest.PHONE}")
class SpanishScreenshots : TranslatedScreenshots("es")

@Config(sdk = [36], qualifiers = "zh-rCN-${ScreenTest.PHONE}")
class ChineseScreenshots : TranslatedScreenshots("zh")

@Config(sdk = [36], qualifiers = "ja-rJP-${ScreenTest.PHONE}")
class JapaneseScreenshots : TranslatedScreenshots("ja")

@Config(sdk = [36], qualifiers = "pt-rBR-${ScreenTest.PHONE}")
class PortugueseScreenshots : TranslatedScreenshots("pt")

@Config(sdk = [36], qualifiers = "it-rIT-${ScreenTest.PHONE}")
class ItalianScreenshots : TranslatedScreenshots("it")

@Config(sdk = [36], qualifiers = "tr-rTR-${ScreenTest.PHONE}")
class TurkishScreenshots : TranslatedScreenshots("tr")

@Config(sdk = [36], qualifiers = "de-rDE-${ScreenTest.PHONE}")
class GermanScreenshots : TranslatedScreenshots("de")

@Config(sdk = [36], qualifiers = "fr-rFR-${ScreenTest.PHONE}")
class FrenchScreenshots : TranslatedScreenshots("fr")

@Config(sdk = [36], qualifiers = "hi-rIN-${ScreenTest.PHONE}")
class HindiScreenshots : TranslatedScreenshots("hi")

@Config(sdk = [36], qualifiers = "in-rID-${ScreenTest.PHONE}")
class IndonesianScreenshots : TranslatedScreenshots("id")
