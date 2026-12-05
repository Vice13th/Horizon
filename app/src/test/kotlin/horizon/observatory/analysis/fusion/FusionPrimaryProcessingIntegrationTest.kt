package horizon.observatory.analysis.fusion

import horizon.observatory.analysis.SessionAnalysisCoordinator
import horizon.observatory.analysis.SessionAnalysisEngine
import horizon.observatory.analysis.SessionAnalysisExecutionState
import horizon.observatory.analysis.SessionAnalysisExecutionStatePolicy
import horizon.observatory.storage.entity.ObservationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionPrimaryProcessingIntegrationTest {
    private fun fusionPort(): FusionEnginePort = object : FusionEnginePort {
        private val delegate = FusionAnalysisEngine()
        override fun analyze(
            observations: List<ObservationEntity>,
            nowMonotonicNs: Long?
        ): FusionAnalysisSnapshot = delegate.analyze(observations, nowMonotonicNs)
    }

    private fun row(sessionId: String = "session-a", sequence: Long) = ObservationEntity(
        observationId = sequence,
        sessionId = sessionId,
        sequenceNumber = sequence,
        timestampUtcMs = sequence * 1_000L,
        monotonicTimestampNs = sequence * 1_000_000L,
        ingestionMonotonicTimestampNs = sequence * 1_000_000L,
        timestampDomain = FusionAnalysisEngine.ELAPSED_REALTIME_DOMAIN,
        source = "GNSS",
        technology = "GNSS",
        type = "GNSS_RAW_MEASUREMENT",
        provider = "TEST",
        rawPayloadJson = """{"cn0DbHz":35.0}"""
    )

    private fun committedEnvelope(
        sessionId: String = "session-a",
        rows: List<ObservationEntity> = listOf(row(sequence = 1), row(sequence = 2)),
        providerFix: FusionReceiverFix? = FusionReceiverFix(
            latitude = 52.5,
            longitude = 13.4,
            altitudeM = 40.0,
            accuracyM = 5.0,
            timestampUtcMs = 2_000L,
            provider = "gps",
            isMock = false
        )
    ): FusionPrimaryProcessingEnvelope {
        val coordinator = SessionAnalysisCoordinator(
            analysisEngine = SessionAnalysisEngine(),
            fusionEngine = fusionPort()
        ) { 9_000_000L }
        val snapshot = coordinator.createSnapshot(sessionId, "RECORDING", rows)
        val result = coordinator.execute(coordinator.begin(snapshot, fusionEnabled = true, channel = "integration"))
        assertNotNull(result)
        val completed = requireNotNull(result)
        val state = SessionAnalysisExecutionStatePolicy.afterCommit(
            fusionEnabled = completed.fusionEnabled,
            fusionSnapshot = completed.fusionSnapshot
        )
        return FusionPrimaryProcessingEnvelope(
            observationSnapshot = completed.snapshot,
            analysisSnapshot = completed.analysis,
            fusionSnapshot = completed.fusionSnapshot,
            fusionEnabled = completed.fusionEnabled,
            executionState = state,
            providerFix = providerFix
        )
    }

    @Test
    fun oneEnvelopeProjectsOneSessionWindowIntoAllNinePanels() {
        val envelope = committedEnvelope()
        val model = FusionDashboardPanelModelMapper.map(
            envelope = envelope,
            connectionStatus = FusionConnectionStatus(
                FusionConnectionState.FUSION_CONNECTED,
                "Fusion is connected."
            )
        )

        assertEquals(envelope.sessionId, model.sessionId)
        assertEquals(envelope.windowVersion, model.windowVersion)
        assertEquals(envelope.observationCount, model.overview.inputObservationCount)
        assertEquals(envelope.observationCount, model.processing.inputObservationCount)
        assertEquals(envelope.providerFix, model.positionMotion.providerFix)
        assertEquals(envelope.sourceCoverage.map { it.source }, model.topology.sources.map { it.source })
        assertEquals(9, model.panelOrder.size)
        assertEquals(9, model.panelOrder.toSet().size)
        assertTrue(model.overview.snapshotAvailable)
    }

    @Test
    fun staleProjectionRetainsOldCountProviderFixAndWindowIdentityAsOneUnit() {
        val oldFix = FusionReceiverFix(52.5, 13.4, 40.0, 5.0, 2_000L, "gps", false)
        val oldEnvelope = committedEnvelope(providerFix = oldFix)
        val newerWindow = listOf(row(sequence = 1), row(sequence = 2), row(sequence = 3))
        val newerSnapshot = SessionAnalysisCoordinator(
            SessionAnalysisEngine(),
            fusionPort()
        ) { 9_000_000L }.createSnapshot("session-a", "RECORDING", newerWindow)

        val retainedModel = FusionDashboardPanelModelMapper.map(
            envelope = oldEnvelope,
            connectionStatus = FusionConnectionStatus(
                FusionConnectionState.FUSION_CONNECTED,
                "Fusion is connected."
            ),
            executionState = SessionAnalysisExecutionState.STALE_RETAINED
        )

        assertTrue(newerSnapshot.version.token != oldEnvelope.windowVersion)
        assertEquals(oldEnvelope.windowVersion, retainedModel.windowVersion)
        assertEquals(oldEnvelope.observationCount, retainedModel.overview.inputObservationCount)
        assertEquals(oldFix, retainedModel.positionMotion.providerFix)
        assertEquals(SessionAnalysisExecutionState.STALE_RETAINED, retainedModel.overview.executionState)
    }

    @Test
    fun envelopeCannotLeakAcrossSessionSwitch() {
        val envelope = committedEnvelope()
        assertTrue(envelope.belongsTo("session-a"))
        assertFalse(envelope.belongsTo("session-b"))
        assertFalse(envelope.belongsTo(null))
    }

    @Test
    fun disabledPartialAbstainedAndFailedStatesRemainExplicit() {
        assertEquals(
            SessionAnalysisExecutionState.COMMITTED,
            SessionAnalysisExecutionStatePolicy.afterCommit(false, null)
        )
        val enabledEnvelope = committedEnvelope()
        val disabledEnvelope = enabledEnvelope.copy(
            fusionSnapshot = null,
            fusionEnabled = false,
            executionState = SessionAnalysisExecutionState.DISABLED
        )
        val disabledModel = FusionDashboardPanelModelMapper.map(
            envelope = disabledEnvelope,
            connectionStatus = FusionConnectionStatus(
                FusionConnectionState.FUSION_DISCONNECTED,
                "Fusion is disabled."
            )
        )
        assertEquals(SessionAnalysisExecutionState.DISABLED, disabledModel.processingLink.executionState)
        assertFalse(disabledModel.processingLink.snapshotAvailable)
        assertEquals(enabledEnvelope.providerFix, disabledModel.positionMotion.providerFix)
        assertEquals(enabledEnvelope.windowVersion, disabledModel.windowVersion)

        assertEquals(
            SessionAnalysisExecutionState.FAILED,
            SessionAnalysisExecutionStatePolicy.afterCommit(true, null)
        )
        val abstained = FusionAnalysisSnapshot(
            features = emptyList(),
            sourceSummaries = emptyList(),
            temporalAssociations = emptyList(),
            outlierCandidates = emptyList(),
            findings = listOf(FusionFinding("INSUFFICIENT_EVIDENCE", "INFO", "No supported features."))
        )
        assertEquals(
            SessionAnalysisExecutionState.ABSTAINED,
            SessionAnalysisExecutionStatePolicy.afterCommit(true, abstained)
        )
        assertEquals(
            SessionAnalysisExecutionState.COMMITTED,
            SessionAnalysisExecutionStatePolicy.afterCommit(
                true,
                FusionAnalysisSnapshot(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
            )
        )
        val partial = FusionAnalysisSnapshot(
            features = emptyList(),
            sourceSummaries = listOf(
                FusionSourceSummary("WIFI", 1, 0, null, FusionFreshness.TIME_UNKNOWN, "PERMISSION_DENIED")
            ),
            temporalAssociations = emptyList(),
            outlierCandidates = emptyList(),
            findings = emptyList()
        )
        assertEquals(
            SessionAnalysisExecutionState.PARTIAL,
            SessionAnalysisExecutionStatePolicy.afterCommit(true, partial)
        )
    }
}
