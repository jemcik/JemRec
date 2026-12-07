package com.jemcik.jemrec.capture

import android.app.Notification
import android.app.Service
import android.os.Build
import com.jemcik.jemrec.startCommand
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowService

/**
 * The call service told to stop by a plain start, as the app tells it
 * (CallMonitorService.stop), with Android refusing it the foreground. The
 * refusal is an exception on the main thread: on the Android 12, 13, 16 and 17
 * AVDs, 2026-11-05, with the app 20 s off the screen, where 2 s off it was
 * allowed. The emulator check off_just_left has it on the real thing.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], shadows = [ForegroundRefusedTest.RefusingTheForeground::class])
class ForegroundRefusedTest {

    @Implements(Service::class)
    class RefusingTheForeground : ShadowService() {
        @Implementation(minSdk = Build.VERSION_CODES.Q)
        override fun startForeground(id: Int, notification: Notification, foregroundServiceType: Int) {
            throw IllegalStateException("Service.startForeground() not allowed")
        }
    }

    private val context = RuntimeEnvironment.getApplication()

    @Test fun aStopRefusedTheForegroundStopsWithoutTakingTheProcess() {
        val work = ServiceWork.install()
        var controller: ServiceController<CallMonitorService>? = null
        try {
            val made = Robolectric.buildService(CallMonitorService::class.java).create().also { controller = it }
            CallMonitorService.stop(context)
            made.startCommand(shadowOf(context).nextStartedService, 0, 1)
            assertTrue(shadowOf(made.get()).isStoppedBySelf)
        } finally {
            work.end { controller?.destroy() }
        }
    }
}
