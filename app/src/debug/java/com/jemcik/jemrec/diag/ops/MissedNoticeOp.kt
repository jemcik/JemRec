package com.jemcik.jemrec.diag.ops

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import com.jemcik.jemrec.calls.MissedCallNotice

// JemRec's own "Missed call" for the file named, posted as a hang-up during
// the greeting posts it (MissedCallNotice.show), or taken down again; for
// tools/emulator_checks.py (call_back). On 13 and later an emulator call
// posts none: the emulator's caller always says something over the greeting
// (greeting_hangup).
//   --es op missednotice --es recfile F --es number N [--es name X]
//   --es op missednotice --es recfile F --ez cancel true
internal object MissedNoticeOp : DiagOp {
    override suspend fun run(appContext: Context, intent: Intent) {
        val recfile = intent.getStringExtra("recfile").orEmpty()
        if (intent.getBooleanExtra("cancel", false)) {
            appContext.getSystemService(NotificationManager::class.java).cancel(MissedCallNotice.idFor(recfile))
            report(appContext, "missednotice", "taken down: $recfile")
            return
        }
        val who = MissedCallNotice.Who(intent.getStringExtra("name"), intent.getStringExtra("number"), System.currentTimeMillis())
        MissedCallNotice.show(appContext, recfile, who)
        report(appContext, "missednotice", "posted: $recfile")
    }
}
