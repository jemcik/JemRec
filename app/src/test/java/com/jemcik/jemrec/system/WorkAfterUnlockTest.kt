package com.jemcik.jemrec.system

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import androidx.work.Configuration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.jemcik.jemrec.JemRecApp
import com.jemcik.jemrec.capture.RecorderKeepAlive
import com.jemcik.jemrec.contract.Repo
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * JemRec started a moment before Android has unlocked the phone, as its
 * framework comes back after a restart (WorkAfterUnlock), with WorkManager
 * itself - its own look at the unlock, its database - under it.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class WorkAfterUnlockTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val thrown = CopyOnWriteArrayList<Throwable>()
    private val whoCatches = Thread.getDefaultUncaughtExceptionHandler()

    @Before fun setUp() {
        // What would end the process on a phone.
        Thread.setDefaultUncaughtExceptionHandler { _, e -> thrown += e }
    }

    @After fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(whoCatches)
        // Closing the database waits for what is still kept.
        androidUnlocks()
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    private fun unlocked(yes: Boolean) =
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(yes)

    /** As WorkManager starts itself: its step at the start goes to the
     *  configuration's own executor, as on a phone. */
    private fun start(configuration: Configuration): WorkManager {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            app, configuration, WorkManagerTestInitHelper.ExecutorsMode.PRESERVE_EXECUTORS,
        )
        return WorkManager.getInstance(app)
    }

    private fun WorkManager.ask() = enqueueUniquePeriodicWork(
        NAME, ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<RecorderKeepAlive>(1, TimeUnit.DAYS).setInitialDelay(1, TimeUnit.DAYS).build(),
    )

    private fun WorkManager.states(seconds: Long = 10) =
        getWorkInfosForUniqueWork(NAME).get(seconds, TimeUnit.SECONDS).map { it.state }

    private fun watched() = shadowOf(app).registeredReceivers
        .filter { it.intentFilter.hasAction(Intent.ACTION_USER_UNLOCKED) }

    private fun androidUnlocks() {
        unlocked(true)
        app.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The crash this is for: the configuration WorkManager makes itself. */
    @Test
    fun withItsOwnConfigurationWorkManagerCrashes() {
        unlocked(false)
        val work = start(Configuration.Builder().build())
        work.ask().result.get(10, TimeUnit.SECONDS)
        // WorkManager lets the next task go before the throw is caught.
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (thrown.isEmpty() && System.nanoTime() < until) Thread.sleep(10)
        assertEquals(listOf("IllegalStateException"), thrown.map { it.javaClass.simpleName })
        assertTrue(thrown.single().message!!, "direct boot" in thrown.single().message!!)
    }

    @Test
    fun startedBeforeTheUnlockNothingRunsAndNothingCrashes() {
        unlocked(false)
        val work = start(WorkAfterUnlock.configuration(app))
        val asked = work.ask()
        assertThrows(TimeoutException::class.java) { asked.result.get(500, TimeUnit.MILLISECONDS) }
        assertEquals(emptyList<Throwable>(), thrown)
    }

    @Test
    fun onTheUnlockItAllRuns() {
        unlocked(false)
        val work = start(WorkAfterUnlock.configuration(app))
        val asked = work.ask()
        androidUnlocks()
        asked.result.get(10, TimeUnit.SECONDS)
        assertEquals(listOf(WorkInfo.State.ENQUEUED), work.states())
        assertEquals(emptyList<Throwable>(), thrown)
        assertEquals("left watching for the unlock", 0, watched().size)
    }

    /** Unlocked between the look and the watch: the broadcast has gone by. */
    @Test
    fun anUnlockThatComesMeanwhileIsNotMissed() {
        unlocked(false)
        val locked = object : ContextWrapper(app) {
            override fun registerReceiver(
                receiver: BroadcastReceiver?,
                filter: IntentFilter?,
                permission: String?,
                scheduler: Handler?,
                flags: Int,
            ): Intent? {
                unlocked(true)
                return super.registerReceiver(receiver, filter, permission, scheduler, flags)
            }
        }
        val work = start(WorkAfterUnlock.configuration(locked))
        work.ask().result.get(10, TimeUnit.SECONDS)
        assertEquals(listOf(WorkInfo.State.ENQUEUED), work.states())
        assertEquals(emptyList<Throwable>(), thrown)
        assertEquals("left watching for the unlock", 0, watched().size)
    }

    @Test
    fun unlockedAlreadyNothingIsKept() {
        unlocked(true)
        val work = start(WorkAfterUnlock.configuration(app))
        assertEquals(0, watched().size)
        work.ask().result.get(10, TimeUnit.SECONDS)
        assertEquals(listOf(WorkInfo.State.ENQUEUED), work.states())
        assertEquals(emptyList<Throwable>(), thrown)
    }

    /** All of the above is for nothing where WorkManager starts itself, as
     *  the app is installed: before JemRecApp, with its own configuration. */
    @Test
    fun jemRecStartsWorkManagerNotItsOwnInitializer() {
        val startup = ComponentName(app, "androidx.startup.InitializationProvider")
        val started = app.packageManager.getProviderInfo(startup, PackageManager.GET_META_DATA).metaData.keySet()
        assertFalse(started.toString(), "androidx.work.WorkManagerInitializer" in started)
        // The others' stay.
        assertTrue(started.toString(), "androidx.lifecycle.ProcessLifecycleInitializer" in started)
    }

    /** And JemRecApp is what starts it, with this configuration. */
    @Test
    fun jemRecStartsItWithThisConfiguration() {
        unlocked(false)
        // Its onCreate is not run: the thread it starts outlives a test
        // (robolectric.properties).
        val jemRec = JemRecApp()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
            .apply { isAccessible = true }.invoke(jemRec, app)
        assertTrue((jemRec as Configuration.Provider).workManagerConfiguration.taskExecutor is HeldTasks)
        assertTrue("WorkManager.getInstance(this)" in Repo.appFiles().toMap().getValue("JemRecApp.kt"))
    }

    private companion object {
        const val NAME = "work-after-unlock-test"
    }
}
