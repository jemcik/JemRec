package com.jemcik.jemrec.recorder

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowActivityManager

/**
 * Both of BackgroundKill's reads of Android's records go through
 * BackgroundKill.readRetried: Android's ActivityManager here throws a
 * NullPointerException for its first reads, as the 16 emulator's read did
 * (2026-12-11), then answers. The pauses between are the real 200 ms ones.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [BackgroundKillReadsTest.GarbledRecords::class])
@ConscryptMode(ConscryptMode.Mode.OFF)
class BackgroundKillReadsTest {

    /** ActivityManager whose record reads throw [garbled] times first. */
    @Implements(ActivityManager::class)
    class GarbledRecords : ShadowActivityManager() {

        @Implementation(minSdk = 35)
        override fun getHistoricalProcessStartReasons(maxNum: Int): List<*> {
            startReads++
            if (garbled-- > 0) throw NullPointerException("garbled reply")
            return super.getHistoricalProcessStartReasons(maxNum)
        }

        @Implementation
        override fun getHistoricalProcessExitReasons(packageName: String?, pid: Int, maxNum: Int): List<*> {
            exitReads++
            if (garbled-- > 0) throw NullPointerException("garbled reply")
            return super.getHistoricalProcessExitReasons(packageName, pid, maxNum)
        }

        companion object {
            var garbled = 0
            var startReads = 0
            var exitReads = 0
        }
    }

    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() {
        GarbledRecords.garbled = 0
        GarbledRecords.startReads = 0
        GarbledRecords.exitReads = 0
    }

    @Test fun startRecordsAreReadAgainAfterAGarbledRead() {
        GarbledRecords.garbled = 2
        BackgroundKill.startedStopped(context)
        assertEquals(3, GarbledRecords.startReads)
    }

    @Test fun exitRecordsAreReadAgainAfterAGarbledRead() {
        val am = context.getSystemService(ActivityManager::class.java)
        shadowOf(am).addApplicationExitInfo(
            ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setProcessName(context.packageName)
                .setReason(ApplicationExitInfo.REASON_OTHER)
                .setTimestamp(1_000L)
                .setImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE)
                .build(),
        )
        GarbledRecords.garbled = 2
        assertEquals(
            listOf(BackgroundKill.Exit(ApplicationExitInfo.REASON_OTHER, 1_000L,
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE)),
            BackgroundKill.recentExits(context),
        )
        assertEquals(3, GarbledRecords.exitReads)
    }
}
