package com.jemcik.jemrec

import android.app.Service
import android.content.Intent
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

/**
 * [intent] to a service already started - what Android does with a second
 * startService - as Robolectric's startCommand does it (4.18.1, its
 * bytecode): onStartCommand with the main looper paused, then the looper
 * idled. It took the intent from ServiceController.withIntent, which
 * Robolectric deprecated for buildService(Class, Intent): that names one
 * intent, at the start.
 */
internal fun <T : Service> ServiceController<T>.startCommand(intent: Intent, flags: Int, startId: Int): ServiceController<T> {
    val looper = shadowOf(Looper.getMainLooper())
    looper.runPaused { get().onStartCommand(intent, flags, startId) }
    looper.idleIfPaused()
    return this
}
