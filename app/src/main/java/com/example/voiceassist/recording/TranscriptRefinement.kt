package com.example.voiceassist.recording

import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Optional text work must never hold up ASR, accumulate a queue, or deliver twice. */
class TranscriptRefinement : AutoCloseable {
    enum class Outcome { REFINED, UNAVAILABLE, TIMED_OUT, SKIPPED }
    data class Result(val text: String, val outcome: Outcome)

    private val worker = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, SynchronousQueue(),
        { task -> Thread(task, "transcript-refinement").apply { isDaemon = true } }).apply {
        allowCoreThreadTimeOut(true)
    }
    private val timer = ScheduledThreadPoolExecutor(1,
        { task -> Thread(task, "transcript-deadline").apply { isDaemon = true } }).apply {
        removeOnCancelPolicy = true
    }

    class Pending internal constructor(private val original: String, private val completed: (Result) -> Unit) {
        private val ended = AtomicBoolean(false)
        private val work = AtomicReference<Future<*>?>()
        private val deadline = AtomicReference<Future<*>?>()
        val isCancelled: Boolean get() = ended.get()

        internal fun attachWork(value: Future<*>) { work.set(value); if (ended.get()) value.cancel(true) }
        internal fun attachDeadline(value: Future<*>) { deadline.set(value); if (ended.get()) value.cancel(false) }
        internal fun finish(result: Result) {
            if (!ended.compareAndSet(false, true)) return
            deadline.get()?.cancel(false)
            work.get()?.cancel(true)
            completed(result)
        }
        internal fun fallback(outcome: Outcome) = finish(Result(original, outcome))
        fun useOriginal() = fallback(Outcome.SKIPPED)
        fun cancel() {
            if (!ended.compareAndSet(false, true)) return
            deadline.get()?.cancel(false)
            work.get()?.cancel(true)
        }
    }

    /** Completion can run on any worker; consumers must dispatch and check their recording generation. */
    fun start(original: String, timeoutMs: Long = 4000,
              refine: (cancelled: () -> Boolean) -> String,
              completed: (Result) -> Unit): Pending {
        require(timeoutMs > 0)
        val pending = Pending(original, completed)
        val work = FutureTask<Unit> {
            if (!pending.isCancelled) {
                try {
                    val text = refine { pending.isCancelled || Thread.currentThread().isInterrupted }
                    pending.finish(Result(text.ifBlank { original },
                        if (text.isBlank()) Outcome.UNAVAILABLE else Outcome.REFINED))
                } catch (_: Exception) {
                    pending.fallback(Outcome.UNAVAILABLE)
                }
            }
        }
        pending.attachWork(work)
        try {
            pending.attachDeadline(timer.schedule({ pending.fallback(Outcome.TIMED_OUT) }, timeoutMs, TimeUnit.MILLISECONDS))
            worker.execute(work)
        } catch (_: RejectedExecutionException) {
            // A previous native inference may still be unwinding after cancellation. Do not queue behind it.
            pending.fallback(Outcome.UNAVAILABLE)
        }
        return pending
    }

    override fun close() { worker.shutdownNow(); timer.shutdownNow() }
}
