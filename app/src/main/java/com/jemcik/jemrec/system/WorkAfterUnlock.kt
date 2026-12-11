package com.jemcik.jemrec.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Configuration

/**
 * WorkManager's configuration, for a JemRec that Android may start a moment
 * before WorkManager can be used.
 *
 * As Android's framework comes back after a restart of its own, it unlocks
 * the user again, in steps. An app like JemRec, which is not
 * directBootAware, is started from RUNNING_UNLOCKING on, with its storage
 * open (PackageManager's isUserUnlockingOrUnlocked); WorkManager, since
 * 2.12.0, works only from the step after it, RUNNING_UNLOCKED, and ends the
 * process otherwise (ForceStopRunnable). WorkManager is begun at every start
 * of JemRec's process, so any start in between crashed: the recorder's wake,
 * Telecom's bind with a call up, the Quick Settings tile - each measured on
 * the Android 16 emulator (2026-12-11), the moment itself 62 to 1,079 ms
 * over some 70 unlocks on all six.
 *
 * So what WorkManager would do in that moment is kept, and done as soon as
 * Android says the user is unlocked: its own step at the start first, which
 * puts the jobs back that JobScheduler lost with the framework, then what
 * JemRec has asked of it since. At every other start, the configuration
 * WorkManager makes itself.
 *
 * Not an exception handler (Configuration's, or a task executor that catches),
 * the way others have gone (ShizukuPlus #176, AMARadio #177): it would hide
 * a job database that is really broken, and WorkManager skips the rest of
 * that step for it, so JemRec's jobs would stay gone till its next start.
 */
internal object WorkAfterUnlock {

    fun configuration(app: Context): Configuration {
        val plain = Configuration.Builder().build()
        if (unlocked(app)) return plain
        Log.i(TAG, "work: the phone is not unlocked yet; kept until it is")
        // Handed on to the executor WorkManager would have used itself.
        val tasks = HeldTasks(plain.taskExecutor)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                app.unregisterReceiver(this)
                letGo(tasks)
            }
        }
        // Sent only to receivers registered like this one, once
        // RUNNING_UNLOCKED is set (AOSP, UserController.finishUserUnlocked).
        ContextCompat.registerReceiver(
            app, receiver,
            IntentFilter(Intent.ACTION_USER_UNLOCKED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Unlocked since the look above: the broadcast may have gone by.
        if (unlocked(app)) {
            app.unregisterReceiver(receiver)
            letGo(tasks)
        }
        return Configuration.Builder().setTaskExecutor(tasks).build()
    }

    private fun letGo(tasks: HeldTasks) {
        Log.i(TAG, "work: the phone is unlocked; what was kept is done now")
        tasks.letGo()
    }

    /** What WorkManager itself asks (ForceStopRunnable). */
    private fun unlocked(app: Context) = app.getSystemService(UserManager::class.java).isUserUnlocked

    private const val TAG = "JemRec"
}
