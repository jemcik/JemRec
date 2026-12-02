package com.jemcik.jemrec.diag.ops

import android.content.Context
import android.content.Intent
import com.jemcik.jemrec.diag.FakeAppCall

// A stand-in for a Google Meet call, for tools/emulator_checks.py:
//   --es op appcall --es do start|ring|end|hide [--ez fail true] [--ez on false]
internal object AppCallOp : DiagOp {
    override suspend fun run(appContext: Context, intent: Intent) {
        val text = runCatching {
            when (intent.getStringExtra("do")) {
                "end" -> FakeAppCall.end()
                "ring" -> FakeAppCall.ring(appContext, intent.getBooleanExtra("fail", false))
                "hide" -> FakeAppCall.hide(appContext, intent.getBooleanExtra("on", true))
                else -> FakeAppCall.start(appContext)
            }
        }.getOrElse { "failed: $it" }
        report(appContext, "appcall", text)
    }
}
