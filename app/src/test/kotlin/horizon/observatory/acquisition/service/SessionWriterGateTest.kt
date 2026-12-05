package horizon.observatory.acquisition.service

import horizon.observatory.acquisition.gnss.GnssDeliveryDiagnostics
import horizon.observatory.acquisition.gnss.GnssPipelineStageAccounting
import horizon.observatory.acquisition.gnss.recordGnssTrySend
import horizon.observatory.acquisition.gnss.reconcileGnssPipelineWithPersistedRows
import horizon.observatory.domain.model.ObservationType
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionWriterGateTest {
    @Test
    fun closedIngressRejectsNewWritersButTracksExistingNonCancellableWriter() = runBlocking {
        val gate = SessionWriterGate()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        gate.openSession("session-a")

        val writer = launch {
            assertTrue(
                gate.withWriter("session-a") {
                    entered.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                }
            )
        }
        entered.await()

        assertEquals(1, gate.activeWriterCount("session-a"))
        assertTrue(gate.closeIngress("session-a"))
        assertFalse(gate.isAccepting("session-a"))
        assertFalse(gate.withWriter("session-a") { error("closed gate admitted a late writer") })
        assertFalse(gate.awaitQuiescence("session-a", timeoutMs = 10))
        assertEquals(1, gate.activeWriterCount("session-a"))

        release.complete(Unit)
        writer.join()

        assertEquals(0, gate.activeWriterCount("session-a"))
        assertTrue(gate.awaitQuiescence("session-a", timeoutMs = 100))
    }

    @Test
    fun recoveryCannotForgetOrDrainSessionUntilExistingWriterQuiesces() = runBlocking {
        val gate = SessionWriterGate()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        gate.openSession("session-recovery")

        val writer = launch {
            gate.withWriter("session-recovery") {
                entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
            }
        }
        entered.await()

        assertTrue(gate.closeIngress("session-recovery"))
        assertFalse(gate.forgetClosedSession("session-recovery"))
        val recovery = launch {
            assertTrue(gate.awaitQuiescence("session-recovery", timeoutMs = 1_000))
            assertTrue(gate.forgetClosedSession("session-recovery"))
        }
        assertFalse(recovery.isCompleted)

        release.complete(Unit)
        writer.join()
        recovery.join()

        gate.openSession("session-next")
        assertTrue(gate.isAccepting("session-next"))
    }

    @Test
    fun recoveryOfDifferentStaleSessionDoesNotConflictWithCurrentSessionWriter() = runBlocking {
        val gate = SessionWriterGate()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        gate.openSession("current-session")

        val writer = launch {
            gate.withWriter("current-session") {
                entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
            }
        }
        entered.await()

        assertTrue(gate.closeIngress("stale-session"))
        assertTrue(gate.awaitQuiescence("stale-session", timeoutMs = 1))
        assertTrue(gate.forgetClosedSession("stale-session"))
        assertEquals(1, gate.activeWriterCount("current-session"))
        assertTrue(gate.isAccepting("current-session"))

        release.complete(Unit)
        writer.join()
        assertTrue(gate.closeIngress("current-session"))
        assertTrue(gate.awaitQuiescence("current-session", timeoutMs = 100))
        assertTrue(gate.forgetClosedSession("current-session"))
    }

    @Test
    fun collectorBlockedAtWriterGateIsNotCountedAsEnqueuedOrPersisted() = runBlocking<Unit> {
        val type = ObservationType.GNSS_STATUS
        val diagnostics = GnssDeliveryDiagnostics()
        val accounting = GnssPipelineStageAccounting(
            enabled = true,
            onCollectorReceipt = diagnostics::recordCollected,
            onDurableEnqueue = diagnostics::recordEnqueued
        )
        val channel = Channel<Int>(capacity = 1)
        val gate = SessionWriterGate()
        val writerEntered = CompletableDeferred<Unit>()
        val releaseWriter = CompletableDeferred<Unit>()
        gate.openSession("session-gnss")

        recordGnssTrySend(diagnostics, type) { channel.trySend(1) }
        val collector = launch {
            assertEquals(1, channel.receive())
            // Mirrors launchSource: collection is accounted before writer-gate admission.
            accounting.recordCollectorReceipt(type)
            assertTrue(gate.withWriter("session-gnss") {
                writerEntered.complete(Unit)
                accounting.enqueueDurably(type) {
                    withContext(NonCancellable) { releaseWriter.await() }
                }
            })
        }

        writerEntered.await()
        assertEquals(1, gate.activeWriterCount("session-gnss"))
        assertTrue(gate.closeIngress("session-gnss"))

        val blockedMismatches = reconcileGnssPipelineWithPersistedRows(
            diagnostics.snapshot(), emptyMap()
        )
        assertTrue(blockedMismatches.any { it.contains("GNSS_STATUS collected=1 enqueued=0") })
        assertEquals(0L, diagnostics.snapshot()
            .getJSONObject("deliveryByObservationType")
            .getJSONObject("GNSS_STATUS")
            .getLong("enqueued"))

        releaseWriter.complete(Unit)
        collector.join()
        assertTrue(gate.awaitQuiescence("session-gnss", timeoutMs = 100))
        assertTrue(reconcileGnssPipelineWithPersistedRows(
            diagnostics.snapshot(), mapOf(type.name to 1)
        ).isEmpty())
        assertTrue(gate.forgetClosedSession("session-gnss"))
        channel.close()
        Unit
    }

    @Test
    fun finalizationRequiresEverySafetyBarrier() {
        assertTrue(
            canFinalizeSession(
                sourceShutdownComplete = true,
                writersQuiescent = true,
                queueEmpty = true,
                auditClean = true,
                deadlineRemainingMs = 1
            )
        )
        assertFalse(canFinalizeSession(false, true, true, true, 1))
        assertFalse(canFinalizeSession(true, false, true, true, 1))
        assertFalse(canFinalizeSession(true, true, false, true, 1))
        assertFalse(canFinalizeSession(true, true, true, false, 1))
        assertFalse(canFinalizeSession(true, true, true, true, 1, pipelineAccountingClean = false))
        assertFalse(canFinalizeSession(true, true, true, true, 0))
    }

    @Test
    fun repeatedCloseIsIdempotentAndNextSessionRequiresExplicitRelease() = runBlocking {
        val gate = SessionWriterGate()
        gate.openSession("session-one")

        assertTrue(gate.closeIngress("session-one"))
        assertTrue(gate.closeIngress("session-one"))
        assertFalse(gate.withWriter("session-one") { })
        assertTrue(gate.forgetClosedSession("session-one"))

        gate.openSession("session-two")
        assertTrue(gate.isAccepting("session-two"))
    }
}
