package horizon.observatory.analysis

import horizon.observatory.analysis.fusion.FusionAnalysisSnapshot
import horizon.observatory.analysis.fusion.FusionFinding
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionAnalysisExecutionStatePolicyTest {
    private fun emptySnapshot(vararg codes: String) = FusionAnalysisSnapshot(
        features = emptyList(),
        sourceSummaries = emptyList(),
        temporalAssociations = emptyList(),
        outlierCandidates = emptyList(),
        findings = codes.map { FusionFinding(it, "INFO", it) }
    )

    @Test
    fun explicitInsufficientEvidenceIsAbstainedNotFailed() {
        assertEquals(
            SessionAnalysisExecutionState.ABSTAINED,
            SessionAnalysisExecutionStatePolicy.afterCommit(
                fusionEnabled = true,
                fusionSnapshot = emptySnapshot("INSUFFICIENT_EVIDENCE")
            )
        )
    }

    @Test
    fun noFusionRunIsStillACommittedBaseAnalysis() {
        assertEquals(
            SessionAnalysisExecutionState.COMMITTED,
            SessionAnalysisExecutionStatePolicy.afterCommit(
                fusionEnabled = false,
                fusionSnapshot = null
            )
        )
    }

    @Test
    fun emptySnapshotWithoutExplicitAbstentionIsNotMislabelled() {
        assertEquals(
            SessionAnalysisExecutionState.COMMITTED,
            SessionAnalysisExecutionStatePolicy.afterCommit(
                fusionEnabled = true,
                fusionSnapshot = emptySnapshot("TIME_NOT_COMPARABLE")
            )
        )
    }
}
