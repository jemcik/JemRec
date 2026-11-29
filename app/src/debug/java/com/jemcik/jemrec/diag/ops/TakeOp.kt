package com.jemcik.jemrec.diag.ops

import android.content.Context
import android.content.Intent
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.recorder.DaemonClient

// A greeting take on the recorder, started or stopped as the answering
// machine's screen does (AnswerController): "--es step start" or "stop".
// For the release check side_capture (emulator_checks.py, 1.13.1): a call
// that begins during a take ends it before the call's capture opens.
internal object TakeOp : DiagOp {
    override suspend fun run(appContext: Context, intent: Intent) {
        when (intent.getStringExtra("step")) {
            "start" -> {
                // One fixed text per outcome: the check matches them as written.
                val said = when (CaptureDaemon.startTake(appContext)) {
                    DaemonClient.TakeStart.RECORDING -> "started true"
                    DaemonClient.TakeStart.CALL -> "started false: call"
                    DaemonClient.TakeStart.REFUSED -> "started false: refused"
                }
                report(appContext, "take", said)
            }
            "stop" -> report(appContext, "take", "stopped ${CaptureDaemon.stopTake(appContext)}")
            else -> report(appContext, "take", "no step: --es step start or stop")
        }
    }
}
