package horizon.observatory.acquisition.service

import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A monotonic time budget shared by every phase of one shutdown operation.
 * Tests may supply a fake monotonic clock; production uses System.nanoTime().
 */
internal class ShutdownDeadline private constructor(
    private val timeoutNanos: Long,
    private val startedAtNanos: Long,
    private val nowNanos: () -> Long
) {
    fun remainingMillis(): Long {
        val elapsedNanos = (nowNanos() - startedAtNanos).coerceAtLeast(0L)
        val remainingNanos = timeoutNanos - elapsedNanos
        if (remainingNanos <= 0L) return 0L
        val wholeMillis = remainingNanos / NANOS_PER_MILLI
        return wholeMillis + if (remainingNanos % NANOS_PER_MILLI == 0L) 0L else 1L
    }

    val isExpired: Boolean
        get() = remainingMillis() == 0L

    companion object {
        private const val NANOS_PER_MILLI = 1_000_000L

        fun after(timeoutMs: Long, nowNanos: () -> Long = System::nanoTime): ShutdownDeadline {
            require(timeoutMs > 0L) { "timeoutMs must be positive" }
            require(timeoutMs <= Long.MAX_VALUE / NANOS_PER_MILLI) { "timeoutMs is too large" }
            return ShutdownDeadline(timeoutMs * NANOS_PER_MILLI, nowNanos(), nowNanos)
        }
    }
}

/**
 * Waits for a stopped source collector to finish draining its closed flow.
 *
 * A successful callbackFlow.trySend only means the channel accepted an element. A
 * timed-out collector is cancelled without joining: it may still be executing a
 * NonCancellable persistence section. The caller must keep the session recoverable
 * and must not finalize until its session writer gate reports quiescence.
 */
internal suspend fun joinSourceJobGracefully(job: Job, deadline: ShutdownDeadline): Boolean {
    if (job.isCompleted) return !job.isCancelled
    val remainingMs = deadline.remainingMillis()
    if (remainingMs <= 0L) {
        job.cancel()
        return false
    }
    val completed = withTimeoutOrNull(remainingMs) {
        job.join()
        !job.isCancelled
    } ?: false
    if (!completed) job.cancel()
    return completed
}

/** Compatibility overload for independent source-stop operations. Session STOP uses one shared deadline. */
internal suspend fun joinSourceJobGracefully(job: Job, timeoutMs: Long): Boolean =
    joinSourceJobGracefully(job, ShutdownDeadline.after(timeoutMs))

/** Retains an incompletely drained collector so session STOP can account for it. */
internal suspend fun MutableCollection<Job>.drainAndRemoveSourceJob(job: Job, timeoutMs: Long): Boolean {
    if (!joinSourceJobGracefully(job, timeoutMs)) return false
    remove(job)
    return true
}
