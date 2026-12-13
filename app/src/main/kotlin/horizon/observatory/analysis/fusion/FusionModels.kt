package horizon.observatory.analysis.fusion

import horizon.observatory.analysis.AnalysisSnapshot
import horizon.observatory.analysis.SessionAnalysisExecutionState
import horizon.observatory.analysis.SessionObservationSnapshot

/**
 * One immutable primary-processing commit. Every displayed Fusion value and its
 * observation-window metadata are read from this object, never from a newer request.
 */
data class FusionPrimaryProcessingEnvelope(
    val observationSnapshot: SessionObservationSnapshot,
    val analysisSnapshot: AnalysisSnapshot,
    val fusionSnapshot: FusionAnalysisSnapshot?,
    val fusionEnabled: Boolean,
    val executionState: SessionAnalysisExecutionState,
    val providerFix: FusionReceiverFix?
) {
    init {
        require(observationSnapshot.version.sessionId.isNotBlank()) {
            "Committed session identity must not be blank"
        }
        require(fusionEnabled == (fusionSnapshot != null)) {
            "Fusion enablement and committed Fusion payload must agree"
        }
        require(executionState in COMMITTED_STATES) {
            "A primary envelope can contain only a completed execution state"
        }
    }

    val sessionId: String
        get() = observationSnapshot.version.sessionId

    val windowVersion: String
        get() = observationSnapshot.version.token

    val observationCount: Int
        get() = observationSnapshot.version.observationCount

    val sourceCoverage: List<FusionSourceSummary>
        get() = fusionSnapshot?.sourceSummaries.orEmpty()

    fun belongsTo(requestedSessionId: String?): Boolean =
        requestedSessionId != null && sessionId == requestedSessionId

    companion object {
        private val COMMITTED_STATES = setOf(
            SessionAnalysisExecutionState.DISABLED,
            SessionAnalysisExecutionState.COMMITTED,
            SessionAnalysisExecutionState.PARTIAL,
            SessionAnalysisExecutionState.ABSTAINED
        )
    }
}

/**
 * Typed, reproducible outputs from the Fusion Lab. These are derived summaries,
 * not raw sensor observations and never a claim of causal attribution.
 */
enum class FusionFreshness { FRESH, STALE, TIME_UNKNOWN, NOT_ASSESSABLE }

data class FusionFeatureValue(
    val featureId: String,
    val value: Double,
    val unit: String,
    val source: String,
    val observationId: Long,
    val sequenceNumber: Long,
    val monotonicTimestampNs: Long?,
    val timestampDomain: String,
    val evidenceStatus: String,
    val freshness: FusionFreshness
)

data class FusionSourceSummary(
    val source: String,
    val observationCount: Int,
    val featureCount: Int,
    val latestMonotonicTimestampNs: Long?,
    val freshness: FusionFreshness,
    val state: String
)

data class TemporalAssociation(
    val leftObservationId: Long,
    val rightObservationId: Long,
    val leftSource: String,
    val rightSource: String,
    val deltaNs: Long,
    val toleranceNs: Long,
    val kind: String = "TEMPORAL_OVERLAP",
    val description: String = "Temporally close observations; this does not imply causation."
)

data class TemporalAlignmentDiagnostics(
    val timestampMissingRows: Long = 0,
    val domainMismatchRows: Long = 0,
    val unusableEvidenceRows: Long = 0,
    val futureTimestampRows: Long = 0,
    val staleSourceRows: Long = 0,
    val outOfWindowPairs: Long = 0,
    val truncatedResultPairs: Long = 0
)

data class FusionOutlierCandidate(
    val featureId: String,
    val observationId: Long,
    val value: Double,
    val unit: String,
    val robustZScore: Double,
    val sampleCount: Int,
    val method: String = "MEDIAN_MAD"
)

data class FusionFinding(
    val code: String,
    val severity: String,
    val message: String,
    val observationIds: List<Long> = emptyList(),
    val limitations: List<String> = emptyList()
)

data class FusionAssistanceRequestEvent(
    val observationId: Long,
    val sequenceNumber: Long,
    val attemptedAtUtcMs: Long?,
    val command: String,
    val status: String,
    val providerReturnValue: Boolean?,
    val detail: String,
    val outcomeVerified: Boolean = false
)

/**
 * Auditable aggregate coverage and freshness counts derived only from a committed snapshot.
 * Coverage is unavailable when the snapshot has no input observations.
 */
data class FusionSnapshotTelemetry(
    val inputObservationCount: Int,
    val observationsWithNumericFeatures: Int,
    val numericFeatureObservationCoverage: Double?,
    val freshFeatureCount: Int,
    val staleFeatureCount: Int,
    val timeUnknownFeatureCount: Int,
    val notAssessableFeatureCount: Int
)

data class FusionAnalysisSnapshot(
    val features: List<FusionFeatureValue>,
    val sourceSummaries: List<FusionSourceSummary>,
    val temporalAssociations: List<TemporalAssociation>,
    val outlierCandidates: List<FusionOutlierCandidate>,
    val findings: List<FusionFinding>,
    val truncatedAssociationsCount: Int = 0,
    val algorithmVersion: String = "fusion-core/1",
    val assistanceRequests: List<FusionAssistanceRequestEvent> = emptyList(),
    val temporalAlignmentDiagnostics: TemporalAlignmentDiagnostics = TemporalAlignmentDiagnostics()
) {
    val telemetry: FusionSnapshotTelemetry
        get() {
            val inputObservationCount = sourceSummaries.sumOf { it.observationCount }
            val observationsWithNumericFeatures = features.asSequence()
                .map { it.observationId }
                .distinct()
                .count()
            return FusionSnapshotTelemetry(
                inputObservationCount = inputObservationCount,
                observationsWithNumericFeatures = observationsWithNumericFeatures,
                numericFeatureObservationCoverage = inputObservationCount
                    .takeIf { it > 0 }
                    ?.let { observationsWithNumericFeatures.toDouble() / it },
                freshFeatureCount = features.count { it.freshness == FusionFreshness.FRESH },
                staleFeatureCount = features.count { it.freshness == FusionFreshness.STALE },
                timeUnknownFeatureCount = features.count { it.freshness == FusionFreshness.TIME_UNKNOWN },
                notAssessableFeatureCount = features.count { it.freshness == FusionFreshness.NOT_ASSESSABLE }
            )
        }
}
