package horizon.observatory.acquisition.service

import android.util.Log
import horizon.observatory.acquisition.gnss.GnssObservationSource
import horizon.observatory.acquisition.gnss.reconcileGnssPipelineWithPersistedRows
import horizon.observatory.acquisition.sensor.SensorObservationSource
import horizon.observatory.acquisition.sensor.reconcileSensorPipelineWithPersistedRows
import horizon.observatory.domain.model.RawObservationView
import horizon.observatory.domain.model.TimestampDomain
import horizon.observatory.domain.model.auditOrderedObservationPages
import horizon.observatory.storage.queue.ObservationPersistenceQueue
import horizon.observatory.storage.repository.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** Owns the integrity barriers and durable close transition after producers have stopped. */
internal class SessionIntegrityFinalizer(
    private val repository: SessionRepository,
    private val observationQueue: ObservationPersistenceQueue,
    private val gnssRawSource: GnssObservationSource,
    private val sensorSource: SensorObservationSource,
    private val writerGate: SessionWriterGate = ProcessSessionWriterGate.instance,
    private val logTag: String = "ObservatoryService"
) {
    suspend fun finalizeSession(
        sessionId: String,
        sourceShutdownComplete: Boolean,
        deadline: ShutdownDeadline
    ): Boolean {
        check(writerGate.closeIngress(sessionId)) {
            "Unable to close writer ingress for session=$sessionId"
        }
        val writersQuiescent = writerGate.awaitQuiescence(sessionId, deadline.remainingMillis())
        if (!writersQuiescent) {
            gnssRawSource.finalizeDeliveryDiagnostics("FINALIZATION_INCOMPLETE")
            sensorSource.finalizeDeliveryDiagnostics("FINALIZATION_INCOMPLETE")
            Log.e(logTag, "Writer leases remain active at shutdown deadline; leaving session recoverable session=$sessionId activeWriters=${writerGate.activeWriterCount(sessionId)}")
            return false
        }

        val drained = withTimeoutOrNull(deadline.remainingMillis()) {
            while (observationQueue.pendingCount(sessionId) > 0) {
                val count = observationQueue.drain(sessionId)
                check(count > 0) { "Pending observation queue made no progress for session=$sessionId" }
            }
            true
        } ?: false
        val pendingCount = if (deadline.remainingMillis() > 0L) {
            withTimeoutOrNull(deadline.remainingMillis()) { observationQueue.pendingCount(sessionId) } ?: -1
        } else -1
        val queueEmpty = drained && pendingCount == 0

        var auditClean = false
        var pipelineAccountingClean = false
        if (sourceShutdownComplete && queueEmpty && deadline.remainingMillis() > 0L) {
            val audit = withTimeoutOrNull(deadline.remainingMillis()) {
                val expectedPersistedCount = repository.countObservations(sessionId)
                val persistedCountsByTypeResult = runCatching {
                    repository.countObservationsByType(sessionId)
                }
                val gnssPipelineMismatches = persistedCountsByTypeResult.fold(
                    onSuccess = { persistedCountsByType ->
                        runCatching {
                            reconcileGnssPipelineWithPersistedRows(
                                gnssRawSource.deliveryDiagnosticsSnapshot(),
                                persistedCountsByType
                            )
                        }.getOrElse { failure ->
                            listOf("GNSS per-type persisted count/reconciliation failed: ${failure.javaClass.simpleName}")
                        }
                    },
                    onFailure = { failure ->
                        listOf("GNSS per-type persisted count/reconciliation failed: ${failure.javaClass.simpleName}")
                    }
                )
                val sensorPipelineMismatches = persistedCountsByTypeResult.fold(
                    onSuccess = { persistedCountsByType ->
                        runCatching {
                            reconcileSensorPipelineWithPersistedRows(
                                sensorSource.deliveryDiagnosticsSnapshot(),
                                persistedCountsByType
                            )
                        }.getOrElse { failure ->
                            listOf("Sensor per-type persisted count/reconciliation failed: ${failure.javaClass.simpleName}")
                        }
                    },
                    onFailure = { failure ->
                        listOf("Sensor per-type persisted count/reconciliation failed: ${failure.javaClass.simpleName}")
                    }
                )
                val result = auditOrderedObservationPages(SESSION_AUDIT_PAGE_SIZE) { afterSequence, limit ->
                    repository.getObservationPage(sessionId, afterSequence, limit).map {
                        RawObservationView(
                            sequenceNumber = it.sequenceNumber,
                            sourceMonotonicTimestampNs = it.monotonicTimestampNs,
                            ingestionMonotonicTimestampNs = it.ingestionMonotonicTimestampNs,
                            provider = it.provider,
                            timestampDomain = TimestampDomain.fromStoredValue(it.timestampDomain)
                        )
                    }
                }
                Triple(result, expectedPersistedCount, gnssPipelineMismatches to sensorPipelineMismatches)
            }
            if (audit != null) {
                auditClean = audit.first.isClean && audit.first.observationCount == audit.second
                pipelineAccountingClean = audit.third.first.isEmpty() && audit.third.second.isEmpty()
                if (audit.third.first.isNotEmpty()) {
                    Log.e(logTag, "GNSS pipeline accounting mismatch session=$sessionId details=${audit.third.first}")
                }
                if (audit.third.second.isNotEmpty()) {
                    Log.e(logTag, "Sensor pipeline accounting mismatch session=$sessionId details=${audit.third.second}")
                }
                if (!audit.first.isClean || audit.first.observationCount != audit.second) {
                    Log.e(logTag, "Integrity audit failed session=$sessionId expected=${audit.second} audit=${audit.first}")
                }
            }
        }

        val mayFinalize = canFinalizeSession(
            sourceShutdownComplete = sourceShutdownComplete,
            writersQuiescent = writersQuiescent,
            queueEmpty = queueEmpty,
            auditClean = auditClean,
            deadlineRemainingMs = deadline.remainingMillis(),
            pipelineAccountingClean = pipelineAccountingClean
        )
        if (!mayFinalize) {
            gnssRawSource.finalizeDeliveryDiagnostics("FINALIZATION_INCOMPLETE")
            sensorSource.finalizeDeliveryDiagnostics("FINALIZATION_INCOMPLETE")
            if (deadline.remainingMillis() > 0L) {
                withTimeoutOrNull(deadline.remainingMillis()) {
                    val session = repository.getSession(sessionId)
                        ?: error("Session vanished before incomplete diagnostics update: $sessionId")
                    val metadata = JSONObject(session.deviceMetadataJson)
                    metadata.put("gnssDeliveryDiagnostics", gnssRawSource.deliveryDiagnosticsSnapshot())
                    metadata.put("sensorDeliveryDiagnostics", sensorSource.deliveryDiagnosticsSnapshot())
                    repository.updateSessionDeviceMetadata(sessionId, metadata.toString())
                }
            }
            Log.e(logTag, "Shutdown barriers incomplete; refusing session finalization session=$sessionId sourcesComplete=$sourceShutdownComplete writersQuiescent=$writersQuiescent queueEmpty=$queueEmpty auditClean=$auditClean pipelineAccountingClean=$pipelineAccountingClean")
            return false
        }

        val finalized = try {
            persistFinalizationDiagnosticsAndClose(
                repository = repository,
                sessionId = sessionId,
                diagnosticsSnapshot = gnssRawSource.deliveryDiagnosticsSnapshot(),
                deadline = deadline,
                sensorDiagnosticsSnapshot = sensorSource.deliveryDiagnosticsSnapshot()
            )
        } catch (cancellation: CancellationException) {
            gnssRawSource.finalizeDeliveryDiagnostics("FINALIZATION_INCOMPLETE")
            sensorSource.finalizeDeliveryDiagnostics("FINALIZATION_INCOMPLETE")
            throw cancellation
        }
        if (!finalized) {
            gnssRawSource.finalizeDeliveryDiagnostics("FINALIZATION_INCOMPLETE")
            sensorSource.finalizeDeliveryDiagnostics("FINALIZATION_INCOMPLETE")
            Log.e(logTag, "Final diagnostics/session close transaction failed or exceeded the shutdown deadline session=$sessionId")
            return false
        }
        gnssRawSource.finalizeDeliveryDiagnostics("FINALIZED")
        sensorSource.finalizeDeliveryDiagnostics("FINALIZED")
        check(writerGate.forgetClosedSession(sessionId)) {
            "Writer gate could not release quiescent completed session $sessionId"
        }
        Log.i(logTag, "Session COMPLETED session=$sessionId observations=${repository.countObservations(sessionId)}")
        return true
    }

    private companion object {
        const val SESSION_AUDIT_PAGE_SIZE = 512
    }
}

/**
 * Persist an explicit incomplete marker first, then atomically replace it with FINALIZED while
 * transitioning the session to COMPLETED. A failed or cancelled close therefore cannot leave
 * FINALIZED diagnostics on a session whose close did not commit.
 */
internal suspend fun persistFinalizationDiagnosticsAndClose(
    repository: SessionRepository,
    sessionId: String,
    diagnosticsSnapshot: JSONObject,
    deadline: ShutdownDeadline,
    sensorDiagnosticsSnapshot: JSONObject? = null
): Boolean {
    return try {
        val incompleteSaved = withTimeoutOrNull(deadline.remainingMillis()) {
            val session = repository.getSession(sessionId)
                ?: error("Session vanished before incomplete diagnostics update: $sessionId")
            val metadata = JSONObject(session.deviceMetadataJson)
            val incompleteDiagnostics = JSONObject(diagnosticsSnapshot.toString())
                .put("state", "FINALIZATION_INCOMPLETE")
                .put("countsComplete", false)
            metadata.put("gnssDeliveryDiagnostics", incompleteDiagnostics)
            sensorDiagnosticsSnapshot?.let { sensorSnapshot ->
                metadata.put(
                    "sensorDeliveryDiagnostics",
                    JSONObject(sensorSnapshot.toString())
                        .put("state", "FINALIZATION_INCOMPLETE")
                        .put("countsComplete", false)
                )
            }
            repository.updateSessionDeviceMetadata(sessionId, metadata.toString())
            true
        } ?: false
        if (!incompleteSaved) return false

        withTimeoutOrNull(deadline.remainingMillis()) {
            val session = repository.getSession(sessionId)
                ?: error("Session vanished before final close: $sessionId")
            val metadata = JSONObject(session.deviceMetadataJson)
            val finalizedDiagnostics = JSONObject(diagnosticsSnapshot.toString())
                .put("state", "FINALIZED")
                .put("countsComplete", true)
            metadata.put("gnssDeliveryDiagnostics", finalizedDiagnostics)
            sensorDiagnosticsSnapshot?.let { sensorSnapshot ->
                metadata.put(
                    "sensorDeliveryDiagnostics",
                    JSONObject(sensorSnapshot.toString())
                        .put("state", "FINALIZED")
                        .put("countsComplete", true)
                )
            }
            repository.closeSessionWithDeviceMetadata(sessionId, metadata.toString())
            true
        } ?: false
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        false
    }
}
