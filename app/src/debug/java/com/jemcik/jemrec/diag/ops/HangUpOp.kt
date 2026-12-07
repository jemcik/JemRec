package com.jemcik.jemrec.diag.ops

import android.content.Context
import android.content.Intent

// Hang up, as the "Taking a message" notification's button does, for
// tools/emulator_checks.py:
//   --es op hangup
internal object HangUpOp : DiagOp {
    override suspend fun run(appContext: Context, intent: Intent) {
        val ok = com.jemcik.jemrec.capture.CaptureDaemon.handOver(appContext, false)
        report(appContext, "hangup", "hang up -> $ok")
    }
}
