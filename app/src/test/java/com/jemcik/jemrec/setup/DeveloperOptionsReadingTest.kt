package com.jemcik.jemrec.setup

import com.jemcik.jemrec.system.GlobalSettings
import com.jemcik.jemrec.system.GlobalSettings.Reading
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Whether setup counts Developer options on, row by row from #208's plan
 * (tmp/issue-208/PLAN.md, the state table): from the setting's value, the
 * SDK, Wireless debugging and the user's word, the way Setup.developerOptions
 * puts them together.
 */
class DeveloperOptionsReadingTest {

    private fun devOptions(value: Int, sdk: Int, wireless: Boolean = false, word: Boolean = false): Reading {
        val read = GlobalSettings.classify(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, value) {
            GlobalSettings.mayHide(sdk, word, value)
        }
        return Setup.developerOptions(wireless, read, word)
    }

    @Test fun reallyOffAndNothingSaidIsTheCard() {
        // Row 1: off before 17 is off; on 17 a 0 cannot be told from hidden.
        assertEquals(Reading.OFF, devOptions(0, 34))
        assertEquals(Reading.UNKNOWN, devOptions(0, 37))
    }

    @Test fun theUsersWordCarriesOnOnAnyAndroid() {
        // Rows 2, 6 and 9: said on while they read 0, setup goes on to
        // pairing, right or wrong - the pairing card's first step is where a
        // wrong word is found out.
        for (sdk in listOf(31, 34, 36, 37)) assertEquals(Reading.ON, devOptions(0, sdk, word = true))
    }

    @Test fun aOneOrAnyValueButZeroIsOnWithoutAWord() {
        // Rows 3, 4, 8 and 10.
        for (sdk in listOf(31, 34, 37)) {
            assertEquals(Reading.ON, devOptions(1, sdk))
            assertEquals(Reading.ON, devOptions(2, sdk))
            assertEquals(Reading.ON, devOptions(1, sdk, word = true))
        }
    }

    @Test fun wirelessDebuggingOnIsOnWhateverTheSettingSays() {
        // Row 7, and the workaround in #208's reply.
        assertEquals(Reading.ON, devOptions(0, 34, wireless = true))
        assertEquals(Reading.ON, devOptions(0, 37, wireless = true))
    }
}
