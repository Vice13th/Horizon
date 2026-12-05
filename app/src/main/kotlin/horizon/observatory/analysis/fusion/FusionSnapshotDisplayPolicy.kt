package horizon.observatory.analysis.fusion

import horizon.observatory.analysis.SessionAnalysisDisplayPolicy
import horizon.observatory.analysis.SessionAnalysisVersion

data class FusionSnapshotDisplayDecision(
    val showCommittedSnapshot: Boolean,
    val isRefreshing: Boolean
)

/**
 * Retains the last committed Fusion result while a newer same-session window
 * is being analyzed. Results are never carried across session/lifecycle changes
 * or shown after Fusion has been disabled.
 */
object FusionSnapshotDisplayPolicy {
    fun decide(
        committedVersion: SessionAnalysisVersion?,
        requestedVersion: SessionAnalysisVersion?,
        fusionEngineEnabled: Boolean,
        committedFusionEnabled: Boolean
    ): FusionSnapshotDisplayDecision {
        if (!fusionEngineEnabled || !committedFusionEnabled) {
            return FusionSnapshotDisplayDecision(
                showCommittedSnapshot = false,
                isRefreshing = false
            )
        }

        val base = SessionAnalysisDisplayPolicy.decide(
            committed = committedVersion,
            requested = requestedVersion
        )
        return FusionSnapshotDisplayDecision(
            showCommittedSnapshot = base.showCommittedAnalysis,
            isRefreshing = base.isRefreshing
        )
    }
}
