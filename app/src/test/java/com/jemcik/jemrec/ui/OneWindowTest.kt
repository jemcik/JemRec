package com.jemcik.jemrec.ui

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.MainActivity
import com.jemcik.jemrec.contract.Repo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAppTask

/**
 * One window, by JemRec's own ways in: the Quick Settings tile, the media
 * notification and every notification start JemRec with MainActivity.open,
 * so the window there is comes forward rather than a second one over it.
 * Until 0.30 the tile, the media notification and a notification's tap each
 * could open a second (read from the code: their intents had neither
 * CLEAR_TOP nor, but the media notification's, SINGLE_TOP), and two
 * answering machine screens could then arm a test, or play the greeting
 * into a take, unseen by each other.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class OneWindowTest {

    private val app = RuntimeEnvironment.getApplication()

    /** Its own ways in bring the one window forward, finishing what is on
     *  top of it in its task, as deep links did already. */
    @Test fun jemRecOpensTheWindowThereIs() {
        val flags = MainActivity.open(app).flags
        val wanted = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        assertEquals(wanted, flags and wanted)
    }

    /** singleTop, not singleTask: the tile's long press, which Android
     *  starts, reaches the window on top; and the launcher only brings the
     *  task forward, a picker left open still there (singleTask finished it,
     *  and a permission's question, and "delete this recording?"). */
    @Test fun theScreenIsSingleTop() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TOP, info.launchMode)
    }

    /** A plain tap's link: MainActivity.open's, with its own identity, so
     *  its PendingIntent is never another link's. */
    @Test fun aPlainTapIsTheWindowThereIsOnTheList() {
        val home = DeepLink.home(app)
        val wanted = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        assertEquals(wanted, home.flags and wanted)
        assertEquals(DeepLink.ACTION, home.action)
        assertEquals("home", home.identifier)
        assertFalse(DeepLink.leadsElsewhere(home))
        assertTrue(DeepLink.leadsElsewhere(DeepLink.intent(app, DeepLink.Kind.PLAY, "a.ogg")))
        assertTrue(DeepLink.leadsElsewhere(DeepLink.intent(app, DeepLink.Kind.TRASH, "a.ogg")))
        // The taps that open JemRec where a problem is shown are openings,
        // as home's were until 1.2 (review round 10) - and Choose again, a
        // button that opens home under the folder picker, and Set to No data
        // transfer, which opens home with its card as it sets it; and Turn on.
        for (kind in listOf(DeepLink.Kind.CALLS, DeepLink.Kind.SETTINGS, DeepLink.Kind.CHOOSE_FOLDER, DeepLink.Kind.USB_DEFAULT_NONE, DeepLink.Kind.TURN_ON)) {
            assertFalse("$kind", DeepLink.leadsElsewhere(DeepLink.intent(app, kind)))
        }
    }

    /** The launcher over JemRec's task begun another way - a notification,
     *  the tile - with a picker on top makes a new window (measured on the
     *  Android 12 and 17 AVDs): it goes at once, and the task is left as it
     *  was. As the task's first, or started into another app's task, it
     *  opens as any window. */
    @Test fun theLauncherMakesNoSecondWindow() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(app, MainActivity::class.java))
        val over = Robolectric.buildActivity(MainActivity::class.java, launcher)
        shadowOf(over.get()).setIsTaskRoot(false)
        val jemRecs = ShadowAppTask.newInstance()
        Shadow.extract<ShadowAppTask>(jemRecs).setTaskInfo(
            ActivityManager.RecentTaskInfo().apply {
                taskId = over.get().taskId
                baseActivity = ComponentName(app, MainActivity::class.java)
            },
        )
        shadowOf(app.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(jemRecs))
        over.create()
        assertTrue(over.get().isFinishing)
        // Opening as any window arms what an opening arms: WorkManager's.
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val first = Robolectric.buildActivity(MainActivity::class.java, launcher)
        shadowOf(first.get()).setIsTaskRoot(true)
        first.create()
        assertFalse(first.get().isFinishing)
        first.destroy()
        // In another app's task, JemRec's own task elsewhere in Recents: not
        // this window's task.
        val elsewhere = Robolectric.buildActivity(MainActivity::class.java, launcher)
        val own = ShadowAppTask.newInstance()
        Shadow.extract<ShadowAppTask>(own).setTaskInfo(
            ActivityManager.RecentTaskInfo().apply {
                taskId = elsewhere.get().taskId + 1
                baseActivity = ComponentName(app, MainActivity::class.java)
            },
        )
        shadowOf(app.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(own))
        shadowOf(elsewhere.get()).setIsTaskRoot(false)
        elsewhere.create()
        assertFalse(elsewhere.get().isFinishing)
        elsewhere.destroy()
    }

    /** A window with the launcher's intent, remade - the phone turned -
     *  stays: the guard is for a fresh start, not for a window remade. */
    @Test fun aWindowRemadeWithTheLaunchersIntentStays() {
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(app, MainActivity::class.java))
        val remade = Robolectric.buildActivity(MainActivity::class.java, launcher)
        shadowOf(remade.get()).setIsTaskRoot(false)
        val jemRecs = ShadowAppTask.newInstance()
        Shadow.extract<ShadowAppTask>(jemRecs).setTaskInfo(
            ActivityManager.RecentTaskInfo().apply {
                taskId = remade.get().taskId
                baseActivity = ComponentName(app, MainActivity::class.java)
            },
        )
        shadowOf(app.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(jemRecs))
        remade.create(android.os.Bundle())
        assertFalse(remade.get().isFinishing)
        remade.destroy()
    }

    /** The record prompt has a task of its own: started with NEW_TASK and
     *  CLEAR_TASK, it cleared JemRec's own task, whose affinity it had, and
     *  the window there went with it. */
    @Test fun theRecordPromptHasATaskOfItsOwn() {
        val pm = app.packageManager
        val prompt = pm.getActivityInfo(ComponentName(app, com.jemcik.jemrec.RecordPromptActivity::class.java), 0)
        val main = pm.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        assertNotEquals(main.taskAffinity, prompt.taskAffinity)
    }

    /** Nothing else in the app starts the screen: a way in made without
     *  MainActivity.open would bring the second window back. */
    @Test fun onlyMainActivityOpenMakesTheIntent() {
        val makers = Repo.file("app/src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" && "MainActivity::class.java" in it.readText() }
            .map { it.name }
            .toList()
        assertEquals(listOf("MainActivity.kt"), makers)
    }

    /** ...and its flags only make the links: a plain tap is DeepLink.home,
     *  the recordings list, not the screen left open. */
    @Test fun aPlainOpenIsAlwaysALink() {
        val users = Repo.file("app/src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" && "MainActivity.open(" in it.readText() }
            .map { it.name }
            .sorted()
            .toList()
        assertEquals(listOf("DeepLink.kt"), users)
    }
}
