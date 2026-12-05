package com.jemcik.jemrec.recorder

import android.app.ActivityManager
import com.jemcik.jemrec.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import java.io.File

/**
 * The open check's read of JemRec's own update time (PackageInfo
 * .lastUpdateTime), on Android's records as Robolectric keeps them: an exit
 * filed as reason 13 at the update - 1.4's Honor reinstall - is noted as the
 * update's and not warned of; one two minutes after it is.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class BackgroundKillUpdateTest {

    private val context = RuntimeEnvironment.getApplication()
    private val updated = 1_800_000_000_000L
    private fun log() = File(context.filesDir, "revive.log").takeIf { it.exists() }?.readText().orEmpty()
    private fun countFrom() = Prefs.of(context).getLong(BackgroundKill.KEY_LAST, 0L)

    @Before fun watchingSinceLongBefore() {
        RecorderSwitch.set(context, true)
        Prefs.of(context).edit().putBoolean("setup_complete", true).putLong(BackgroundKill.KEY_LAST, 1_000L).apply()
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).lastUpdateTime = updated
    }

    private fun exitAt(timestampMs: Long) = shadowOf(context.getSystemService(ActivityManager::class.java))
        .addApplicationExitInfo(
            ApplicationExitInfoBuilder.newBuilder()
                .setProcessName(context.packageName)
                .setReason(BackgroundKill.REASON_OTHER)
                .setImportance(125)
                .setTimestamp(timestampMs)
                .build(),
        )

    @Test fun anExitAtTheUpdateIsNotedAsItsAndNotWarnedOf() {
        exitAt(updated + 4_000)
        BackgroundKill.checkOwnRecords(context, "on open")
        assertTrue(log(), log().contains("newest exit reason 13 importance 125 at ${updated + 4_000} (JemRec's update); "))
        assertTrue(log(), log().trimEnd().endsWith("nothing new"))
        assertEquals("counted past it", updated + 4_000, countFrom())
    }

    /** The next update, days later: the first's exit, still among Android's
     *  records, is a minute from no update now - and not told, for the look
     *  after the first counted past it (1.14's review round 1). */
    @Test fun theUpdatesExitIsNotToldAtTheNextUpdate() {
        exitAt(updated + 4_000)
        BackgroundKill.checkOwnRecords(context, "on open")
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).lastUpdateTime =
            updated + 3 * 24 * 60 * 60_000L
        BackgroundKill.checkOwnRecords(context, "on open")
        assertTrue(log(), log().contains("newest exit reason 13 importance 125 at ${updated + 4_000}; "))
        assertTrue(log(), log().trimEnd().endsWith("nothing new"))
        assertEquals(updated + 4_000, countFrom())
    }

    @Test fun anExitTwoMinutesAfterIsWarnedOf() {
        exitAt(updated + 120_000)
        BackgroundKill.checkOwnRecords(context, "on open")
        assertTrue(log(), log().contains("newest exit reason 13 importance 125 at ${updated + 120_000}; "))
        assertEquals(updated + 120_000, countFrom())
    }
}
