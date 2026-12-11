package com.jemcik.jemrec.system

import java.util.concurrent.Executor

/**
 * An executor that keeps what it is given until [letGo], then hands it on to
 * [to], in the order it came; after that it hands on at once. What it is for
 * is WorkAfterUnlock's to say.
 */
internal class HeldTasks(private val to: Executor) : Executor {

    private val kept = ArrayDeque<Runnable>()
    private var held = true

    override fun execute(task: Runnable) {
        synchronized(kept) {
            if (held) {
                kept += task
                return
            }
        }
        to.execute(task)
    }

    /** Once is enough: again, it does nothing. */
    fun letGo() = synchronized(kept) {
        // Under the lock, and held till the last is handed on: a task that
        // comes meanwhile goes behind them all.
        while (kept.isNotEmpty()) to.execute(kept.removeFirst())
        held = false
    }
}
