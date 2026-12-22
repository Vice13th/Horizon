package horizon.observatory.analysis.fusion

import horizon.observatory.analysis.SessionAnalysisExecutionState
import horizon.observatory.analysis.PanelScopePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionDashboardPanelModelsTest {
    private val standalone = FusionConnectionStatus(
        FusionConnectionState.FUSION_STANDALONE,
        "Fusion is not connected."
    )
    private val connected = FusionConnectionStatus(
        FusionConnectionState.FUSION_CONNECTED,
        "Fusion is connected."
    )

    private fun snapshot(
        features: List<FusionFeatureValue> = emptyList(),
        sources: List<FusionSourceSummary> = emptyList(),
        associations: List<TemporalAssociation> = emptyList(),
        outliers: List<FusionOutlierCandidate> = emptyList(),
        findings: List<FusionFinding> = emptyList(),
        truncatedAssociationsCount: Int = 0,
        algorithmVersion: String = "fusion-core/test"
    ) = FusionAnalysisSnapshot(
        features = features,
        sourceSummaries = sources,
        temporalAssociations = associations,
        outlierCandidates = outliers,
        findings = findings,
        truncatedAssociationsCount = truncatedAssociationsCount,
        algorithmVersion = algorithmVersion
    )

    private fun map(
        snapshot: FusionAnalysisSnapshot = snapshot(),
        snapshotAvailable: Boolean = true,
        connection: FusionConnectionStatus = standalone,
        execution: SessionAnalysisExecutionState = SessionAnalysisExecutionState.COMMITTED,
        inputCount: Int = 0,
        providerFix: FusionReceiverFix? = null
    ) = FusionDashboardPanelModelMapper.map(
        snapshot = snapshot,
        snapshotAvailable = snapshotAvailable,
        connectionStatus = connection,
        executionState = execution,
        inputObservationCount = inputCount,
        providerFix = providerFix
    )

    @Test
    fun panelRegistryContainsExactlyNineCanonicalUniquePanels() {
        val expected = listOf(
            FusionDashboardPanelId.FUSION_OVERVIEW,
            FusionDashboardPanelId.SENSOR_RELIABILITY,
            FusionDashboardPanelId.MULTIMODAL_EVIDENCE,
            FusionDashboardPanelId.FUSION_PROCESSING,
            FusionDashboardPanelId.POSITION_MOTION_ESTIMATION,
            FusionDashboardPanelId.TOPOLOGY_EXPLORER,
            FusionDashboardPanelId.INTEGRITY_DIAGNOSTICS,
            FusionDashboardPanelId.PROCESSING_LINK,
            FusionDashboardPanelId.EMERGENCY_COMMUNICATIONS
        )

        assertEquals(9, FusionDashboardPanelRegistry.order.size)
        assertEquals(expected, FusionDashboardPanelRegistry.order)
        assertEquals(9, FusionDashboardPanelRegistry.order.toSet().size)
    }

    @Test
    fun sourceSummariesArePreservedWithoutInventedReliabilityScore() {
        val source = FusionSourceSummary(
            source = "GNSS",
            observationCount = 7,
            featureCount = 2,
            latestMonotonicTimestampNs = 1_000L,
            freshness = FusionFreshness.FRESH,
            state = "AVAILABLE"
        )

        val model = map(snapshot = snapshot(sources = listOf(source)), inputCount = 7)
        val row = model.sensorReliability.sources.single()

        assertEquals("GNSS", row.source)
        assertEquals("AVAILABLE", row.state)
        assertEquals(FusionFreshness.FRESH, row.freshness)
        assertEquals(7, row.observationCount)
        assertEquals(2, row.featureCount)
        assertNull(row.reliabilityScore)
        assertFalse(model.sensorReliability.reliabilityScoreAvailable)
    }

    @Test
    fun providerFixAndSpeedFeatureRemainDistinctFromUnavailableFusionPositionAndMotion() {
        val speed = FusionFeatureValue(
            featureId = "gnss.speed_mps",
            value = 4.5,
            unit = "m/s",
            source = "GNSS_FIX",
            observationId = 11L,
            sequenceNumber = 2L,
            monotonicTimestampNs = 1_000L,
            timestampDomain = "ELAPSED_REALTIME",
            evidenceStatus = "OBSERVED",
            freshness = FusionFreshness.STALE
        )
        val fix = FusionReceiverFix(
            latitude = 52.5,
            longitude = 13.4,
            altitudeM = 40.0,
            accuracyM = 5.0,
            timestampUtcMs = 1_700_000_000_000L,
            provider = "gps",
            isMock = false
        )

        val model = map(snapshot = snapshot(features = listOf(speed)), providerFix = fix)

        assertEquals(fix, model.positionMotion.providerFix)
        assertEquals(speed, model.positionMotion.speedFeature)
        assertEquals(FusionDashboardAvailability.AVAILABLE, model.positionMotion.availability)
        assertFalse(model.positionMotion.fusedPositionAvailable)
        assertFalse(model.positionMotion.fusedMotionAvailable)
        assertFalse(model.positionMotion.covarianceAvailable)
    }

    @Test
    fun integrityPanelPreservesFindingsAndOutliersWithoutClaimingProtection() {
        val finding = FusionFinding(
            code = "SOURCE_STALE",
            severity = "WARNING",
            message = "Source freshness is stale.",
            observationIds = listOf(11L),
            limitations = listOf("No integrity detector was executed.")
        )
        val outlier = FusionOutlierCandidate(
            featureId = "gnss.speed_mps",
            observationId = 11L,
            value = 4.5,
            unit = "m/s",
            robustZScore = 3.2,
            sampleCount = 7
        )

        val model = map(snapshot = snapshot(outliers = listOf(outlier), findings = listOf(finding)))

        assertEquals(listOf(finding), model.integrityDiagnostics.findings)
        assertEquals(listOf(outlier), model.integrityDiagnostics.outliers)
        assertFalse(model.integrityDiagnostics.detectorExecuted)
        assertFalse(model.integrityDiagnostics.protectionLevelAvailable)
        assertFalse(model.integrityDiagnostics.covarianceValidated)
    }

    @Test
    fun emergencyCommunicationsRemainsNotConfiguredWithoutTransportOrQueue() {
        val model = map()

        assertEquals(
            FusionEmergencyCommunicationsStatus.NOT_CONFIGURED,
            model.emergencyCommunications.status
        )
        assertTrue(model.emergencyCommunications.configuredTransports.isEmpty())
        assertFalse(model.emergencyCommunications.queueAvailable)
        assertFalse(model.emergencyCommunications.acknowledgementsAvailable)
    }

    @Test
    fun absentSnapshotMapsToUnavailableStatesRatherThanSyntheticZeroCounts() {
        val model = map(
            snapshot = snapshot(),
            snapshotAvailable = false,
            execution = SessionAnalysisExecutionState.IDLE,
            inputCount = 0
        )

        assertEquals(FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT, model.overview.availability)
        assertNull(model.overview.inputObservationCount)
        assertNull(model.overview.sourceCount)
        assertNull(model.overview.featureCount)
        assertEquals(FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT, model.sensorReliability.availability)
        assertTrue(model.sensorReliability.sources.isEmpty())
        assertEquals(FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT, model.multimodalEvidence.availability)
        assertEquals(FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT, model.processing.availability)
        assertEquals(FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT, model.topology.availability)
        assertEquals(FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT, model.integrityDiagnostics.availability)
        assertEquals(FusionDashboardAvailability.NO_OBSERVATION, model.positionMotion.availability)
    }

    @Test
    fun processingLinkReflectsInProcessConnectionAndExecutionState() {
        val model = map(
            snapshot = snapshot(algorithmVersion = "fusion-core/2"),
            snapshotAvailable = true,
            connection = connected,
            execution = SessionAnalysisExecutionState.COMMITTED,
            inputCount = 4
        )

        assertEquals(FusionConnectionState.FUSION_CONNECTED, model.processingLink.connectionStatus.state)
        assertEquals(SessionAnalysisExecutionState.COMMITTED, model.processingLink.executionState)
        assertTrue(model.processingLink.snapshotAvailable)
        assertEquals(FusionProcessingLinkKind.IN_PROCESS, model.processingLink.linkKind)
    }

    @Test
    fun temporalAssociationsAndTruncationArePreservedWithoutCausalClaim() {
        val association = TemporalAssociation(
            leftObservationId = 1L,
            rightObservationId = 2L,
            leftSource = "GNSS",
            rightSource = "WIFI",
            deltaNs = 100L,
            toleranceNs = 500L
        )
        val model = map(
            snapshot = snapshot(
                sources = listOf(
                    FusionSourceSummary("GNSS", 1, 1, 100L, FusionFreshness.FRESH, "AVAILABLE"),
                    FusionSourceSummary("WIFI", 1, 1, 100L, FusionFreshness.TIME_UNKNOWN, "OBSERVED")
                ),
                associations = listOf(association),
                truncatedAssociationsCount = 3
            )
        )

        assertEquals(listOf(association), model.multimodalEvidence.associations)
        assertEquals(listOf(association), model.topology.associations)
        assertEquals(1, model.topology.totalAssociationCount)
        assertEquals(0, model.topology.omittedForDisplayCount)
        assertEquals(1, model.multimodalEvidence.totalAssociationCount)
        assertEquals(0, model.multimodalEvidence.omittedForDisplayCount)
        assertEquals(3, model.multimodalEvidence.truncatedAssociationsCount)
        assertEquals(3, model.topology.truncatedAssociationsCount)
        assertTrue(association.description.contains("does not imply causation"))
    }

    @Test
    fun topologyDisplayIsBoundedAndReportsDisplayOmissionsSeparatelyFromEngineTruncation() {
        val associations = (1..(PanelScopePolicy.FUSION_TEMPORAL_ASSOCIATION_LIMIT + 5)).map { id ->
            TemporalAssociation(
                leftObservationId = id.toLong(),
                rightObservationId = (id + 1).toLong(),
                leftSource = "GNSS",
                rightSource = "SENSOR",
                deltaNs = id.toLong(),
                toleranceNs = 500L
            )
        }

        val model = map(
            snapshot = snapshot(associations = associations, truncatedAssociationsCount = 99)
        )

        assertEquals(PanelScopePolicy.FUSION_TEMPORAL_ASSOCIATION_LIMIT, model.topology.associations.size)
        assertEquals(associations.size, model.topology.totalAssociationCount)
        assertEquals(5, model.topology.omittedForDisplayCount)
        assertEquals(99, model.topology.truncatedAssociationsCount)
        assertEquals(associations.take(PanelScopePolicy.FUSION_TEMPORAL_ASSOCIATION_LIMIT), model.multimodalEvidence.associations)
        assertEquals(associations.size, model.multimodalEvidence.totalAssociationCount)
        assertEquals(5, model.multimodalEvidence.omittedForDisplayCount)
        assertEquals(99, model.multimodalEvidence.truncatedAssociationsCount)
        // This presentation bound does not truncate the committed snapshot or bundle evidence.
        assertEquals(associations, snapshot(associations = associations).temporalAssociations)
    }

    @Test
    fun populatedTopologyAtDisplayLimitHasNoDisplayOmissions() {
        val associations = (1..PanelScopePolicy.FUSION_TEMPORAL_ASSOCIATION_LIMIT).map { id ->
            TemporalAssociation(id.toLong(), (id + 1).toLong(), "SENSOR", "CELLULAR", id.toLong(), 500L)
        }
        val model = map(snapshot = snapshot(associations = associations, truncatedAssociationsCount = 2))

        assertEquals(associations, model.topology.associations)
        assertEquals(associations, model.multimodalEvidence.associations)
        assertEquals(0, model.topology.omittedForDisplayCount)
        assertEquals(0, model.multimodalEvidence.omittedForDisplayCount)
        assertEquals(2, model.topology.truncatedAssociationsCount)
        assertEquals(2, model.multimodalEvidence.truncatedAssociationsCount)
    }

    @Test
    fun topologyCountsRemainUnavailableWithoutCommittedSnapshot() {
        val model = map(
            snapshot = snapshot(associations = listOf(
                TemporalAssociation(1, 2, "GNSS", "SENSOR", 1, 500)
            )),
            snapshotAvailable = false
        )

        assertNull(model.topology.totalAssociationCount)
        assertEquals(0, model.topology.omittedForDisplayCount)
        assertTrue(model.topology.associations.isEmpty())
        assertNull(model.multimodalEvidence.totalAssociationCount)
        assertEquals(0, model.multimodalEvidence.omittedForDisplayCount)
        assertTrue(model.multimodalEvidence.associations.isEmpty())
    }
}
