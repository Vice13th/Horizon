package horizon.observatory.acquisition.service

import horizon.observatory.domain.model.RawObservation
import horizon.observatory.storage.entity.ObservationEntity
import horizon.observatory.storage.entity.SessionEntity
import horizon.observatory.storage.repository.SessionRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionIntegrityFinalizerTest {
    @Test
    fun refusesSessionCompletionWhenSensorAccountingDoesNotReconcile() {
        assertTrue(
            canFinalizeSession(
                sourceShutdownComplete = true,
                writersQuiescent = true,
                queueEmpty = true,
                auditClean = true,
                deadlineRemainingMs = 100L,
                pipelineAccountingClean = true
            )
        )
        assertFalse(
            canFinalizeSession(
                sourceShutdownComplete = true,
                writersQuiescent = true,
                queueEmpty = true,
                auditClean = true,
                deadlineRemainingMs = 100L,
                pipelineAccountingClean = false
            )
        )
    }

    @Test
    fun failedCloseLeavesPersistedDiagnosticsIncompleteAndSessionRecoverable() = runBlocking {
        val repository = FakeSessionRepository(closeFailure = IllegalStateException("injected close failure"))

        val finalized = persistFinalizationDiagnosticsAndClose(
            repository = repository,
            sessionId = SESSION_ID,
            diagnosticsSnapshot = diagnosticsSnapshot(),
            deadline = ShutdownDeadline.after(1_000),
            sensorDiagnosticsSnapshot = sensorDiagnosticsSnapshot()
        )

        assertFalse(finalized)
        assertEquals("STOPPING", repository.session.lifecycleState)
        assertEquals("FINALIZATION_INCOMPLETE", diagnosticsState(repository.session.deviceMetadataJson))
        assertEquals("FINALIZATION_INCOMPLETE", sensorDiagnosticsState(repository.session.deviceMetadataJson))
        assertEquals(false, diagnosticsCountsComplete(repository.session.deviceMetadataJson))
        assertEquals("preserved", JSONObject(repository.session.deviceMetadataJson).getString("unrelated"))
    }

    @Test
    fun closeTimeoutLeavesPersistedDiagnosticsIncompleteAndSessionRecoverable() = runBlocking {
        val repository = FakeSessionRepository(closeDelayMs = 250)

        val finalized = persistFinalizationDiagnosticsAndClose(
            repository = repository,
            sessionId = SESSION_ID,
            diagnosticsSnapshot = diagnosticsSnapshot(),
            deadline = ShutdownDeadline.after(40),
            sensorDiagnosticsSnapshot = sensorDiagnosticsSnapshot()
        )

        assertFalse(finalized)
        assertEquals("STOPPING", repository.session.lifecycleState)
        assertEquals("FINALIZATION_INCOMPLETE", diagnosticsState(repository.session.deviceMetadataJson))
        assertEquals("FINALIZATION_INCOMPLETE", sensorDiagnosticsState(repository.session.deviceMetadataJson))
        assertEquals(false, diagnosticsCountsComplete(repository.session.deviceMetadataJson))
    }

    @Test
    fun successfulCloseCommitsFinalDiagnosticsWithCompletedSession() = runBlocking {
        val repository = FakeSessionRepository()

        val finalized = persistFinalizationDiagnosticsAndClose(
            repository = repository,
            sessionId = SESSION_ID,
            diagnosticsSnapshot = diagnosticsSnapshot(),
            deadline = ShutdownDeadline.after(1_000),
            sensorDiagnosticsSnapshot = sensorDiagnosticsSnapshot()
        )

        assertTrue(finalized)
        assertEquals("COMPLETED", repository.session.lifecycleState)
        assertEquals("FINALIZED", diagnosticsState(repository.session.deviceMetadataJson))
        assertEquals("FINALIZED", sensorDiagnosticsState(repository.session.deviceMetadataJson))
        assertEquals(true, diagnosticsCountsComplete(repository.session.deviceMetadataJson))
        assertEquals("preserved", JSONObject(repository.session.deviceMetadataJson).getString("unrelated"))
    }

    private fun diagnosticsSnapshot() = JSONObject()
        .put("schemaVersion", 1)
        .put("state", "RECORDING")
        .put("countsComplete", false)

    private fun sensorDiagnosticsSnapshot() = JSONObject()
        .put("schemaVersion", 1)
        .put("state", "RECORDING")
        .put("countsComplete", false)
        .put("pipelineConserved", true)

    private fun diagnosticsState(metadataJson: String) =
        JSONObject(metadataJson).getJSONObject("gnssDeliveryDiagnostics").getString("state")

    private fun sensorDiagnosticsState(metadataJson: String) =
        JSONObject(metadataJson).getJSONObject("sensorDeliveryDiagnostics").getString("state")

    private fun diagnosticsCountsComplete(metadataJson: String) =
        JSONObject(metadataJson).getJSONObject("gnssDeliveryDiagnostics").getBoolean("countsComplete")

    private companion object {
        const val SESSION_ID = "finalizer-test-session"
    }

    private class FakeSessionRepository(
        private val closeDelayMs: Long = 0,
        private val closeFailure: Exception? = null
    ) : SessionRepository {
        var session = SessionEntity(
            sessionId = SESSION_ID,
            startTimeMs = 1L,
            lifecycleState = "STOPPING",
            deviceMetadataJson = """{"unrelated":"preserved"}"""
        )
            private set

        override suspend fun createSession(): String = error("unused")
        override suspend fun appendObservation(sessionId: String, observation: RawObservation) = error("unused")
        override suspend fun beginStopping(sessionId: String) = error("unused")
        override suspend fun closeSession(sessionId: String) = error("unused")
        override suspend fun closeSessionWithDeviceMetadata(sessionId: String, deviceMetadataJson: String) {
            delay(closeDelayMs)
            closeFailure?.let { throw it }
            check(session.sessionId == sessionId && session.lifecycleState == "STOPPING")
            session = session.copy(
                lifecycleState = "COMPLETED",
                endTimeMs = 2L,
                deviceMetadataJson = deviceMetadataJson
            )
        }
        override suspend fun recoverUnclosedSessions(): List<SessionEntity> = error("unused")
        override suspend fun markCrashClosed(sessionId: String) = error("unused")
        override suspend fun updateSessionMetadata(
            sessionId: String,
            deviceMetadataJson: String,
            capabilityReportJson: String,
            permissionStateJson: String
        ) = error("unused")
        override suspend fun updateSessionDeviceMetadata(sessionId: String, deviceMetadataJson: String) {
            check(session.sessionId == sessionId)
            session = session.copy(deviceMetadataJson = deviceMetadataJson)
        }
        override suspend fun getSession(sessionId: String): SessionEntity? =
            session.takeIf { it.sessionId == sessionId }
        override suspend fun getLatestSession(): SessionEntity? = error("unused")
        override suspend fun getLatestCompletedSession(): SessionEntity? = error("unused")
        override fun observeAllSessions(): Flow<List<SessionEntity>> = emptyFlow()
        override fun observeSession(sessionId: String): Flow<SessionEntity?> = emptyFlow()
        override fun getObservations(sessionId: String): Flow<List<ObservationEntity>> = emptyFlow()
        override fun observeRecentLogEvents(sessionId: String, limit: Int): Flow<List<ObservationEntity>> = emptyFlow()
        override suspend fun getObservationsSnapshot(sessionId: String): List<ObservationEntity> = error("unused")
        override suspend fun getObservationPage(sessionId: String, afterSequence: Long, limit: Int): List<ObservationEntity> = error("unused")
        override suspend fun getRecentObservationsSnapshot(sessionId: String, limit: Int): List<ObservationEntity> = error("unused")
        override suspend fun countObservations(sessionId: String): Int = error("unused")
        override suspend fun countObservationsByType(sessionId: String): Map<String, Int> = error("unused")
        override suspend fun minSequence(sessionId: String): Long? = error("unused")
        override suspend fun maxSequence(sessionId: String): Long? = error("unused")
    }
}
