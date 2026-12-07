package com.jemcik.jemrec.capture

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * The call service's work in a test: on the dispatcher it had (Dispatchers.IO,
 * as in the app), with every coroutine the service runs noted, so that the
 * test can wait for them all once it has destroyed the service. A coroutine
 * still running past its test, the one after a Record that did not take,
 * which posts the call's notification again after the test saw the Record
 * button it waited for, called startForeground after Robolectric had let the
 * test's application go. Its NullPointerException failed whichever runTest
 * came next in that JVM (PairingServiceTest, CI on PR #188, 2026-12-07).
 *
 * A coroutine's own Job is in the context it is dispatched with
 * (AbstractCoroutine: parentContext + this), a lazy one's at its start, and a
 * cancelled one completes only once the code it runs to its next suspension
 * is done (Job's docs), so joining them all waits for that code too.
 */
internal class ServiceWork private constructor(private val before: CoroutineDispatcher) : CoroutineDispatcher() {

    private val jobs: MutableSet<Job> = ConcurrentHashMap.newKeySet()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        context[Job]?.let { jobs += it }
        before.dispatch(context, block)
    }

    /**
     * [destroy] run, then every coroutine the services ran waited for, and
     * the dispatcher there before put back: each even when the one before it
     * threw, so a failing test leaves the next one the real dispatcher.
     */
    fun end(destroy: () -> Unit) {
        try {
            destroy()
        } finally {
            try {
                runBlocking { withTimeout(10_000) { jobs.toList().joinAll() } }
            } catch (e: TimeoutCancellationException) {
                throw AssertionError("still running 10 s after the service's end: ${jobs.filter { it.isActive }}", e)
            } finally {
                CallMonitorService.dispatcher = before
            }
        }
    }

    companion object {
        /** The dispatcher of every call service made from now on. */
        fun install(): ServiceWork =
            ServiceWork(CallMonitorService.dispatcher).also { CallMonitorService.dispatcher = it }
    }
}
