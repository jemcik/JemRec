package com.jemcik.jemrec.system

import com.jemcik.jemrec.system.GlobalSettings.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a setting's value means, given that a phone may hide it. */
class GlobalSettingsTest {

    private val all = listOf(
        GlobalSettings.ADB_ENABLED, GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, GlobalSettings.ADB_WIFI_ENABLED,
    )
    private val hideable = listOf(GlobalSettings.ADB_ENABLED, GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED)

    /** As read() puts it together, from the SDK, the user's word and
     *  Developer options' own value. */
    private fun read(name: String, value: Int, sdk: Int, userSaysOn: Boolean = false, developerOptions: Int = value) =
        GlobalSettings.classify(name, value) { GlobalSettings.mayHide(sdk, userSaysOn, developerOptions) }

    @Test fun beforeAndroid17AZeroIsOff() {
        assertEquals(Reading.OFF, read(GlobalSettings.ADB_ENABLED, 0, 36))
        assertEquals(Reading.OFF, read(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, 0, 36))
    }

    @Test fun fromAndroid17AZeroFromTheHiddenTwoCannotBeTrusted() {
        // A Pixel on the September 2026 update reports 0 whatever the switch says.
        assertEquals(Reading.UNKNOWN, read(GlobalSettings.ADB_ENABLED, 0, 37))
        assertEquals(Reading.UNKNOWN, read(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, 0, 37))
    }

    @Test fun aOneIsAlwaysTheTruth() {
        for (name in all) {
            assertEquals(Reading.ON, read(name, 1, 36))
            assertEquals(Reading.ON, read(name, 1, 37))
            assertEquals(Reading.ON, read(name, 1, 31, userSaysOn = true))
        }
    }

    private fun wireless(value: Int, sdkFull: Int) =
        GlobalSettings.classify(GlobalSettings.ADB_WIFI_ENABLED, value) { GlobalSettings.wirelessMayHide(sdkFull) }

    @Test fun wirelessDebuggingsZeroMeansOffUpToAndroid17Qpr1() {
        // 31 to 36, 36.1, 37.0 (the Honor's) and 37.1.
        for (full in listOf(3_100_000, 3_400_000, 3_600_000, 3_600_001, 3_700_000, 3_700_001)) {
            assertEquals("$full", Reading.OFF, wireless(0, full))
            assertEquals("$full", Reading.ON, wireless(1, full))
        }
    }

    @Test fun fromAndroid17Qpr2ItCannotBeTrustedEither() {
        // #244: android17-qpr2-release marks it as the other two.
        for (full in listOf(3_700_002, 3_700_003, 3_800_000)) {
            assertEquals("$full", Reading.UNKNOWN, wireless(0, full))
            assertEquals("$full", Reading.ON, wireless(1, full))
        }
    }

    /** The version as Android counts it: the SDK times 100,000, and the
     *  minor one. A constant that drifted would hide nothing, or the Honor's. */
    @Test fun qpr2IsCountedAsAndroidCountsIt() {
        assertEquals(android.os.Build.VERSION_CODES_FULL.BAKLAVA + 100_000 + 2, GlobalSettings.WIRELESS_HIDDEN_FROM_SDK_FULL)
    }

    /** Read here alone: a reader of its own would take a hidden 0 for off
     *  again (#244). */
    @Test fun nothingElseReadsTheSwitches() {
        val read = Regex("""Settings\.Global\.get(?:Int|Long|Float|String)\([^)]*?(ADB_|adb_|DEVELOPMENT_SETTINGS|development_settings)""")
        val readers = com.jemcik.jemrec.contract.Repo.appFiles()
            .filter { (name, code) -> name != "GlobalSettings.kt" && read.containsMatchIn(code) }.map { it.first }
        assertEquals(emptyList<String>(), readers)
        // Nor by on or not alone, which makes "cannot tell" off.
        val onAlone = Regex("""GlobalSettings\.isOn\([^)]*ADB_WIFI""")
        assertEquals(
            emptyList<String>(),
            com.jemcik.jemrec.contract.Repo.appFiles().filter { (_, code) -> onAlone.containsMatchIn(code) }.map { it.first },
        )
    }

    // ---- On, as Android reads it ----

    @Test fun developerOptionsAreOnForAnyValueButZeroAsSettingsReadsThem() {
        // DevelopmentSettingsEnabler.isDevelopmentSettingsEnabled: getInt(...) != 0.
        for (sdk in listOf(31, 34, 37)) {
            assertEquals(Reading.ON, read(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, 2, sdk))
            assertEquals(Reading.ON, read(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, -1, sdk))
        }
    }

    @Test fun theDebuggingSwitchesAreOnAboveZeroAsAdbServiceReadsThem() {
        // AdbService's AdbSettingsObserver: getInt(...) > 0.
        for (name in listOf(GlobalSettings.ADB_ENABLED, GlobalSettings.ADB_WIFI_ENABLED)) {
            assertEquals(Reading.ON, read(name, 2, 34))
            assertEquals(Reading.OFF, read(name, -1, 34))
        }
        // Below zero is not on, but a hideable one may still be hiding it.
        assertEquals(Reading.UNKNOWN, read(GlobalSettings.ADB_ENABLED, -1, 37))
    }

    // ---- The user's word (#208) ----

    @Test fun theUsersWordMakesAZeroUnknownOnAnyAndroid() {
        // #208: a OnePlus 9R on Android 14 read Developer options off while its
        // user says they were on.
        for (sdk in listOf(31, 34, 36)) for (name in hideable) {
            assertEquals(Reading.UNKNOWN, read(name, 0, sdk, userSaysOn = true, developerOptions = 0))
        }
    }

    @Test fun theWordCountsOnlyWhileDeveloperOptionsReadZero() {
        // Said wrongly before the seven taps, then the taps: the phone tells
        // the truth after all, and USB debugging's 0 is an off again.
        assertEquals(Reading.OFF, read(GlobalSettings.ADB_ENABLED, 0, 34, userSaysOn = true, developerOptions = 1))
        assertEquals(Reading.OFF, read(GlobalSettings.ADB_ENABLED, 0, 34, userSaysOn = true, developerOptions = 2))
        assertTrue(GlobalSettings.mayHide(34, userSaysOn = true, developerOptions = 0))
        assertFalse(GlobalSettings.mayHide(34, userSaysOn = true, developerOptions = 1))
        assertFalse(GlobalSettings.mayHide(34, userSaysOn = false, developerOptions = 0))
        assertTrue(GlobalSettings.mayHide(37, userSaysOn = false, developerOptions = 1))
    }

    @Test fun whetherThePhoneMayHideIsAskedOnlyForAHideableSettingNotOn() {
        // The preferences are read only where the answer depends on them.
        var asked = 0
        val ask = { asked++; true }
        GlobalSettings.classify(GlobalSettings.ADB_ENABLED, 1, ask)
        GlobalSettings.classify(GlobalSettings.ADB_WIFI_ENABLED, 1, ask)
        GlobalSettings.classify(GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED, 2, ask)
        assertEquals(0, asked)
        GlobalSettings.classify(GlobalSettings.ADB_ENABLED, 0, ask)
        assertEquals(1, asked)
    }
}
