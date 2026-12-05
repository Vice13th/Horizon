package horizon.observatory.acquisition.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide ownership gate for writes belonging to one recording session.
 *
 * A Service instance may be recreated while a previous writer is still inside a
 * NonCancellable persistence section. Keeping this gate outside the Service instance
 * lets recovery observe that writer and wait before draining or crash-closing its session.
 */
internal class SessionWriterGate {
    private val monitor = Any()
    private var activeSessionId: String? = null
    private var acceptingWrites = false
    private var activeWriters = 0
    private var quiescence = CompletableDeferred(Unit)

    fun openSession(sessionId: String) {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        synchronized(monitor) {
            check(activeSessionId == null) {
                "Previous session writer gate has not been released: $activeSessionId"
            }
            check(activeWriters == 0) { "Cannot open a session while writers are active" }
            activeSessionId = sessionId
            acceptingWrites = true
            quiescence = CompletableDeferred(Unit)
        }
    }

    fun tryAcquireWriter(sessionId: String): WriterLease? = synchronized(monitor) {
        if (activeSessionId != sessionId || !acceptingWrites) return@synchronized null
        if (activeWriters == 0) quiescence = CompletableDeferred()
        activeWriters += 1
        WriterLease(this, sessionId)
    }

    suspend fun withWriter(sessionId: String, block: suspend () -> Unit): Boolean {
        val lease = tryAcquireWriter(sessionId) ?: return false
        try {
            block()
            return true
        } finally {
            lease.close()
        }
    }

    /**
     * Closes admission synchronously. Existing leases remain counted until their
     * persistence blocks return; repeated close calls are harmless.
     *
     * A missing or different active session means this process has no in-flight
     * owner for the requested stale session (the expected state after process death,
     * or when recovery is walking older sessions while one newer session is active).
     */
    fun closeIngress(sessionId: String): Boolean {
        val completion = synchronized(monitor) {
            when {
                activeSessionId == null -> return true
                // A different session is not owned by this process-local gate. The
                // gate can own only one session at a time, so this stale session has
                // no in-process writer leases to wait for.
                activeSessionId != sessionId -> return true
                else -> {
                    acceptingWrites = false
                    quiescence.takeIf { activeWriters == 0 }
                }
            }
        }
        completion?.complete(Unit)
        return true
    }

    suspend fun awaitQuiescence(sessionId: String, timeoutMs: Long): Boolean {
        require(timeoutMs >= 0L) { "timeoutMs must not be negative" }
        val signal = synchronized(monitor) {
            when {
                activeSessionId == null || activeSessionId != sessionId -> return true
                activeWriters == 0 -> return true
                else -> quiescence
            }
        }
        return withTimeoutOrNull(timeoutMs) {
            signal.await()
            true
        } ?: false
    }

    fun isAccepting(sessionId: String): Boolean = synchronized(monitor) {
        activeSessionId == sessionId && acceptingWrites
    }

    fun activeWriterCount(sessionId: String): Int = synchronized(monitor) {
        if (activeSessionId == sessionId) activeWriters else 0
    }

    /**
     * Releases the process-local session identity only after admission is closed
     * and every lease has returned. Recovery and clean finalization both use this.
     */
    fun forgetClosedSession(sessionId: String): Boolean = synchronized(monitor) {
        when {
            activeSessionId == null || activeSessionId != sessionId -> true
            acceptingWrites || activeWriters != 0 -> false
            else -> {
                activeSessionId = null
                quiescence = CompletableDeferred(Unit)
                true
            }
        }
    }

    private fun release(sessionId: String) {
        val completion = synchronized(monitor) {
            check(activeSessionId == sessionId) {
                "Writer lease belongs to a session that is no longer active: $sessionId"
            }
            check(activeWriters > 0) { "Writer lease released more than once" }
            activeWriters -= 1
            quiescence.takeIf { activeWriters == 0 }
        }
        completion?.complete(Unit)
    }

    class WriterLease internal constructor(
        private val owner: SessionWriterGate,
        private val sessionId: String
    ) : AutoCloseable {
        private val released = AtomicBoolean(false)

        override fun close() {
            if (released.compareAndSet(false, true)) owner.release(sessionId)
        }
    }
}

internal object ProcessSessionWriterGate {
    val instance = SessionWriterGate()
}

/**
 * Finalization is permitted only when every independent safety barrier has passed.
 * A false result leaves the session recoverable; it must never be treated as a warning.
 */
internal fun canFinalizeSession(
    sourceShutdownComplete: Boolean,
    writersQuiescent: Boolean,
    queueEmpty: Boolean,
    auditClean: Boolean,
    deadlineRemainingMs: Long,
    pipelineAccountingClean: Boolean = true
): Boolean =
    sourceShutdownComplete &&
        writersQuiescent &&
        queueEmpty &&
        auditClean &&
        pipelineAccountingClean &&
        deadlineRemainingMs > 0L
