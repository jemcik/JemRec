package com.jemcik.jemrec.recordings

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * How many recordings' files are read at once. Four took 500 lengths from
 * 3.2 s to 0.33, eight to 0.24 (the OnePlus 13, 2026-12-18): most of it is
 * waiting for the folder's provider, another process. Four is what most of
 * the gain needs on a phone with fewer quick cores than that one.
 */
internal const val FILES_AT_ONCE = 4

/**
 * [work] done for each of 0 until [count], up to [FILES_AT_ONCE] side by side
 * on threads of their own and this one; back when all are done. One alone -
 * a call just saved - starts no thread. What [work] throws is thrown on, once
 * the rest have stopped.
 */
internal fun sideBySide(count: Int, work: (Int) -> Unit) {
    val next = AtomicInteger()
    val failed = AtomicReference<Throwable?>()
    val run = {
        while (failed.get() == null) {
            val i = next.getAndIncrement()
            if (i >= count) break
            try {
                work(i)
            } catch (t: Throwable) {
                failed.compareAndSet(null, t)
            }
        }
    }
    val helpers = List(maxOf(0, minOf(count, FILES_AT_ONCE) - 1)) { Thread(run, "jemrec-files-$it").apply { start() } }
    run()
    helpers.forEach { it.join() }
    failed.get()?.let { throw it }
}
