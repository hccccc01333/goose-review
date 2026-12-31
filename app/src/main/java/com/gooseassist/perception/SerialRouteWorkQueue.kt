package com.gooseassist.perception

import java.util.ArrayDeque
import java.util.concurrent.Executors

/** Owns accepted round inputs until their one serial worker finishes, including cancelled work. */
internal class SerialRouteWorkQueue(
    private val maxBytes: Long,
    private val maxJobs: Int,
    threadName: String = "goose-batch-route",
    onThreadStart: () -> Unit = {},
    private val onFailure: (Throwable) -> Unit = {},
    private val onClosed: () -> Unit = {}
) : AutoCloseable {
    data class State(val jobs: Int, val bytes: Long, val rejected: Long, val closed: Boolean)
    private data class Job(val bytes: Long, val generation: Long, val run: (() -> Boolean) -> Unit)
    private val lock = Any()
    private val waiting = ArrayDeque<Job>()
    private var jobs = 0
    private var bytes = 0L
    private var rejected = 0L
    private var generation = 0L
    private var closed = false
    private var workerScheduled = false
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread({ onThreadStart(); runnable.run() }, threadName)
    }

    init { require(maxBytes > 0 && maxJobs > 0) }

    fun state(): State = synchronized(lock) { State(jobs, bytes, rejected, closed) }

    fun offer(weight: Long, run: (() -> Boolean) -> Unit): Boolean = synchronized(lock) {
        require(weight >= 0)
        if (closed || jobs >= maxJobs || weight > maxBytes - bytes) {
            rejected++
            return false
        }
        waiting.addLast(Job(weight, generation, run))
        jobs++
        bytes += weight
        if (!workerScheduled) {
            workerScheduled = true
            executor.execute(::drain)
        }
        true
    }

    private fun drain() {
        while (true) {
            val job = synchronized(lock) {
                if (waiting.isEmpty()) {
                    workerScheduled = false
                    return
                }
                waiting.removeFirst()
            }
            try {
                val cancelled = { synchronized(lock) { closed || generation != job.generation } }
                if (!cancelled()) job.run(cancelled)
            } catch (error: Throwable) {
                // A failed round must not strand subsequent accepted rounds or their budget.
                runCatching { onFailure(error) }
            } finally {
                synchronized(lock) { jobs--; bytes -= job.bytes }
            }
        }
    }

    /** New submissions get a new generation; they cannot revive the running cancelled round. */
    fun cancel() = synchronized(lock) {
        generation++
        while (waiting.isNotEmpty()) {
            val job = waiting.removeFirst()
            jobs--
            bytes -= job.bytes
        }
    }

    override fun close() = synchronized(lock) {
        if (closed) return
        closed = true
        cancel()
        // Native resources are released after the running call returns, on that same worker.
        executor.execute(onClosed)
        executor.shutdown()
    }
}
