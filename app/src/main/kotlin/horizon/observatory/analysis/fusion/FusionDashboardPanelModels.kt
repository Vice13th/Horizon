package horizon.observatory.analysis.fusion

import horizon.observatory.analysis.SessionAnalysisExecutionState
import horizon.observatory.analysis.PanelScopePolicy

/** Canonical order and identity of the nine requested Fusion dashboard panels. */
enum class FusionDashboardPanelId(val title: String) {
    FUSION_OVERVIEW("Fusion Overview"),
    SENSOR_RELIABILITY("Sensor Reliability"),
    MULTIMODAL_EVIDENCE("Multimodal Evidence"),
    FUSION_PROCESSING("Fusion Processing"),
    POSITION_MOTION_ESTIMATION("Position & Motion Estimation"),
    TOPOLOGY_EXPLORER("Fusion Topology Explorer"),
    INTEGRITY_DIAGNOSTICS("Integrity & Diagnostics"),
    PROCESSING_LINK("Processing Link"),
    EMERGENCY_COMMUNICATIONS("Emergency Communications")
}

object FusionDashboardPanelRegistry {
    val order: List<FusionDashboardPanelId> = listOf(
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
}

/** A display availability is not a sensor-health score or a probability. */
enum class FusionDashboardAvailability {
    AVAILABLE,
    DEGRADED,
    UNAVAILABLE,
    NO_COMMITTED_SNAPSHOT,
    NO_SOURCE_SUMMARIES,
    NO_EVIDENCE,
    NO_OBSERVATION,
    INVALID_OBSERVATION,
    NO_DIAGNOSTICS,
    NOT_CONFIGURED
}

enum class FusionProcessingLinkKind {
    IN_PROCESS
}

enum class FusionEmergencyCommunicationsStatus {
    NOT_CONFIGURED
}

/** Provider fix fields are kept distinct from any future Fusion position estimate. */
data class FusionReceiverFix(
    val latitude: Double?,
    val longitude: Double?,
    val altitudeM: Double?,
    val accuracyM: Double?,
    val timestampUtcMs: Long?,
    val provider: String?,
    val isMock: Boolean?
) {
    val hasCoordinatePair: Boolean
        get() = latitude != null && longitude != null

    val hasValidCoordinates: Boolean
        get() = latitude?.isFinite() == true &&
            longitude?.isFinite() == true &&
            latitude in -90.0..90.0 &&
            longitude in -180.0..180.0
}

data class FusionDashboardSourceRow(
    val source: String,
    val state: String,
    val freshness: FusionFreshness,
    val observationCount: Int,
    val featureCount: Int,
    val latestMonotonicTimestampNs: Long?,
    /** No calibrated reliability model exists in P1, so this remains null. */
    val reliabilityScore: Double? = null
)

data class FusionDashboardOverviewModel(
    val availability: FusionDashboardAvailability,
    val connectionStatus: FusionConnectionStatus,
    val executionState: SessionAnalysisExecutionState,
    val snapshotAvailable: Boolean,
    val inputObservationCount: Int?,
    val sourceCount: Int?,
    val featureCount: Int?,
    val associationCount: Int?,
    val outlierCount: Int?,
    val findingCount: Int?
)

data class FusionSensorReliabilityModel(
    val availability: FusionDashboardAvailability,
    val sources: List<FusionDashboardSourceRow>,
    val reliabilityScoreAvailable: Boolean = false,
    val limitation: String = "Source state, freshness and observed counts only; no calibrated sensor reliability score or noise model is available."
)

data class FusionMultimodalEvidenceModel(
    val availability: FusionDashboardAvailability,
    val features: List<FusionFeatureValue>,
    val associations: List<TemporalAssociation>,
    val truncatedAssociationsCount: Int,
    val totalAssociationCount: Int? = null,
    val omittedForDisplayCount: Int = 0
)

data class FusionProcessingModel(
    val availability: FusionDashboardAvailability,
    val algorithmVersion: String?,
    val executionState: SessionAnalysisExecutionState,
    val inputObservationCount: Int?,
    val sourceCount: Int?,
    val featureCount: Int?,
    val associationCount: Int?,
    val outlierCount: Int?,
    val findingCount: Int?,
    val truncatedAssociationsCount: Int
)

data class FusionPositionMotionModel(
    val availability: FusionDashboardAvailability,
    val providerFix: FusionReceiverFix?,
    val speedFeature: FusionFeatureValue?,
    val fusedPositionAvailable: Boolean = false,
    val fusedMotionAvailable: Boolean = false,
    val covarianceAvailable: Boolean = false,
    val limitation: String = "The displayed fix is the persisted Android GNSS provider fix, not a Fusion PVT/INS solution; fused motion and covariance are not implemented."
)

data class FusionTopologyModel(
    val availability: FusionDashboardAvailability,
    val sources: List<FusionSourceSummary>,
    val associations: List<TemporalAssociation>,
    val totalAssociationCount: Int?,
    val omittedForDisplayCount: Int,
    val truncatedAssociationsCount: Int,
    val limitation: String = "Edges represent temporal overlap only; they do not establish causation or physical connectivity."
)

data class FusionIntegrityDiagnosticsModel(
    val availability: FusionDashboardAvailability,
    val findings: List<FusionFinding>,
    val outliers: List<FusionOutlierCandidate>,
    val detectorExecuted: Boolean = false,
    val protectionLevelAvailable: Boolean = false,
    val covarianceValidated: Boolean = false,
    val limitation: String = "Findings and robust-deviation candidates are diagnostics only; no integrity detector, RAIM, protection level or validated covariance is established."
)

data class FusionProcessingLinkModel(
    val availability: FusionDashboardAvailability,
    val connectionStatus: FusionConnectionStatus,
    val executionState: SessionAnalysisExecutionState,
    val snapshotAvailable: Boolean,
    val linkKind: FusionProcessingLinkKind = FusionProcessingLinkKind.IN_PROCESS,
    val limitation: String = "This is an in-process software link, not a network, socket, USB or radio transport."
)

data class FusionEmergencyCommunicationsModel(
    val availability: FusionDashboardAvailability = FusionDashboardAvailability.NOT_CONFIGURED,
    val status: FusionEmergencyCommunicationsStatus = FusionEmergencyCommunicationsStatus.NOT_CONFIGURED,
    val configuredTransports: List<String> = emptyList(),
    val queueAvailable: Boolean = false,
    val acknowledgementsAvailable: Boolean = false,
    val limitation: String = "No emergency-message transport, persistent queue or acknowledgement implementation is configured."
)

data class FusionDashboardModel(
    val overview: FusionDashboardOverviewModel,
    val sensorReliability: FusionSensorReliabilityModel,
    val multimodalEvidence: FusionMultimodalEvidenceModel,
    val processing: FusionProcessingModel,
    val positionMotion: FusionPositionMotionModel,
    val topology: FusionTopologyModel,
    val integrityDiagnostics: FusionIntegrityDiagnosticsModel,
    val processingLink: FusionProcessingLinkModel,
    val emergencyCommunications: FusionEmergencyCommunicationsModel,
    val sessionId: String? = null,
    val windowVersion: String? = null
) {
    val panelOrder: List<FusionDashboardPanelId>
        get() = FusionDashboardPanelRegistry.order
}

/** Pure mapping from the committed Fusion snapshot and existing Horizon UI inputs. */
object FusionDashboardPanelModelMapper {
    fun map(
        envelope: FusionPrimaryProcessingEnvelope,
        connectionStatus: FusionConnectionStatus,
        executionState: SessionAnalysisExecutionState = envelope.executionState
    ): FusionDashboardModel {
        val snapshot = envelope.fusionSnapshot ?: FusionAnalysisSnapshot(
            features = emptyList(),
            sourceSummaries = emptyList(),
            temporalAssociations = emptyList(),
            outlierCandidates = emptyList(),
            findings = emptyList()
        )
        return map(
            snapshot = snapshot,
            snapshotAvailable = envelope.fusionSnapshot != null,
            connectionStatus = connectionStatus,
            executionState = executionState,
            inputObservationCount = envelope.observationCount,
            providerFix = envelope.providerFix,
            sessionId = envelope.sessionId,
            windowVersion = envelope.windowVersion
        )
    }

    fun map(
        snapshot: FusionAnalysisSnapshot,
        snapshotAvailable: Boolean,
        connectionStatus: FusionConnectionStatus,
        executionState: SessionAnalysisExecutionState,
        inputObservationCount: Int,
        providerFix: FusionReceiverFix?,
        sessionId: String? = null,
        windowVersion: String? = null
    ): FusionDashboardModel {
        require(inputObservationCount >= 0) { "inputObservationCount must not be negative" }

        val sources = if (snapshotAvailable) snapshot.sourceSummaries else emptyList()
        val features = if (snapshotAvailable) snapshot.features else emptyList()
        val associations = if (snapshotAvailable) snapshot.temporalAssociations else emptyList()
        val displayedAssociations = associations.take(PanelScopePolicy.FUSION_TEMPORAL_ASSOCIATION_LIMIT)
        val displayOmissions = associations.size - displayedAssociations.size
        val outliers = if (snapshotAvailable) snapshot.outlierCandidates else emptyList()
        val findings = if (snapshotAvailable) snapshot.findings else emptyList()
        val truncatedAssociations = if (snapshotAvailable) snapshot.truncatedAssociationsCount else 0
        val speedFeature = features.lastOrNull { it.featureId == "gnss.speed_mps" }

        val countOrNull: (Int) -> Int? = { count -> if (snapshotAvailable) count else null }
        val snapshotAvailability = if (snapshotAvailable) {
            FusionDashboardAvailability.AVAILABLE
        } else {
            FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT
        }

        val sourceRows = sources.map { source ->
            FusionDashboardSourceRow(
                source = source.source,
                state = source.state,
                freshness = source.freshness,
                observationCount = source.observationCount,
                featureCount = source.featureCount,
                latestMonotonicTimestampNs = source.latestMonotonicTimestampNs
            )
        }

        val positionAvailability = when {
            providerFix?.hasCoordinatePair == true && !providerFix.hasValidCoordinates ->
                FusionDashboardAvailability.INVALID_OBSERVATION
            providerFix?.hasValidCoordinates == true || speedFeature != null ->
                FusionDashboardAvailability.AVAILABLE
            else -> FusionDashboardAvailability.NO_OBSERVATION
        }

        val processingLinkAvailability = when {
            connectionStatus.state == FusionConnectionState.FUSION_DEGRADED ->
                FusionDashboardAvailability.DEGRADED
            connectionStatus.state != FusionConnectionState.FUSION_CONNECTED ->
                FusionDashboardAvailability.UNAVAILABLE
            !snapshotAvailable ->
                FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT
            else -> FusionDashboardAvailability.AVAILABLE
        }

        return FusionDashboardModel(
            overview = FusionDashboardOverviewModel(
                availability = snapshotAvailability,
                connectionStatus = connectionStatus,
                executionState = executionState,
                snapshotAvailable = snapshotAvailable,
                inputObservationCount = countOrNull(inputObservationCount),
                sourceCount = countOrNull(sources.size),
                featureCount = countOrNull(features.size),
                associationCount = countOrNull(associations.size),
                outlierCount = countOrNull(outliers.size),
                findingCount = countOrNull(findings.size)
            ),
            sensorReliability = FusionSensorReliabilityModel(
                availability = when {
                    !snapshotAvailable -> FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT
                    sourceRows.isEmpty() -> FusionDashboardAvailability.NO_SOURCE_SUMMARIES
                    else -> FusionDashboardAvailability.AVAILABLE
                },
                sources = sourceRows
            ),
            multimodalEvidence = FusionMultimodalEvidenceModel(
                availability = when {
                    !snapshotAvailable -> FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT
                    features.isEmpty() && associations.isEmpty() -> FusionDashboardAvailability.NO_EVIDENCE
                    else -> FusionDashboardAvailability.AVAILABLE
                },
                features = features,
                associations = displayedAssociations,
                truncatedAssociationsCount = truncatedAssociations,
                totalAssociationCount = countOrNull(associations.size),
                omittedForDisplayCount = displayOmissions
            ),
            processing = FusionProcessingModel(
                availability = snapshotAvailability,
                algorithmVersion = if (snapshotAvailable) snapshot.algorithmVersion else null,
                executionState = executionState,
                inputObservationCount = countOrNull(inputObservationCount),
                sourceCount = countOrNull(sources.size),
                featureCount = countOrNull(features.size),
                associationCount = countOrNull(associations.size),
                outlierCount = countOrNull(outliers.size),
                findingCount = countOrNull(findings.size),
                truncatedAssociationsCount = truncatedAssociations
            ),
            positionMotion = FusionPositionMotionModel(
                availability = positionAvailability,
                providerFix = providerFix,
                speedFeature = speedFeature
            ),
            topology = FusionTopologyModel(
                availability = when {
                    !snapshotAvailable -> FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT
                    sources.isEmpty() && associations.isEmpty() -> FusionDashboardAvailability.NO_EVIDENCE
                    else -> FusionDashboardAvailability.AVAILABLE
                },
                sources = sources,
                associations = displayedAssociations,
                totalAssociationCount = countOrNull(associations.size),
                omittedForDisplayCount = displayOmissions,
                truncatedAssociationsCount = truncatedAssociations
            ),
            integrityDiagnostics = FusionIntegrityDiagnosticsModel(
                availability = when {
                    !snapshotAvailable -> FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT
                    findings.isEmpty() && outliers.isEmpty() -> FusionDashboardAvailability.NO_DIAGNOSTICS
                    else -> FusionDashboardAvailability.AVAILABLE
                },
                findings = findings,
                outliers = outliers
            ),
            processingLink = FusionProcessingLinkModel(
                availability = processingLinkAvailability,
                connectionStatus = connectionStatus,
                executionState = executionState,
                snapshotAvailable = snapshotAvailable
            ),
            emergencyCommunications = FusionEmergencyCommunicationsModel(),
            sessionId = sessionId,
            windowVersion = windowVersion
        )
    }
}
