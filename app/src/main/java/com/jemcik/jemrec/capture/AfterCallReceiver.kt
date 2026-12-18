package com.jemcik.jemrec.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.calls.MissedCalls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The after-call notice's Delete, and the Undo it leaves. Not exported: it is
 * reached only through this app's own immutable PendingIntents, so the
 * recording it is told to delete or bring back is one this app put in the
 * notification.
 */
class AfterCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == MissedCalls.ACTION_SEEN) {
            MissedCalls.markSeen(context)
            return
        }
        if (intent.action == com.jemcik.jemrec.recorder.RecorderHealth.ACTION_DISMISSED) {
            com.jemcik.jemrec.recorder.RecorderHealth.dismissed(context)
            return
        }
        val call = AfterCall.Call.from(intent) ?: return
        when (intent.action) {
            AfterCall.ACTION_DELETE, AfterCall.ACTION_UNDO -> {
                // Moving a recording is a ContentResolver call: off the main
                // thread, and kept alive past onReceive's return until it is
                // done.
                val app = context.applicationContext
                val moved = AfterCall.movedOn(intent)
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        if (intent.action == AfterCall.ACTION_DELETE) AfterCall.delete(app, call) else AfterCall.undo(app, call, moved)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
