package horizon.observatory.analysis

/** Keeps a recent committed analysis visible while its next same-session window is computed. */
data class SessionAnalysisDisplayDecision(
    val showCommittedAnalysis: Boolean,
    val isRefreshing: Boolean
)

object SessionAnalysisDisplayPolicy {
    fun decide(
        committed: SessionAnalysisVersion?,
        requested: SessionAnalysisVersion?
    ): SessionAnalysisDisplayDecision {
        if (committed == null || requested == null) {
            return SessionAnalysisDisplayDecision(showCommittedAnalysis = false, isRefreshing = false)
        }

        val sameSessionAndLifecycle = committed.sessionId == requested.sessionId &&
            committed.lifecycleState == requested.lifecycleState
        val committedIsNotAhead = committed.observationCount <= requested.observationCount &&
            when {
                committed.lastSequenceNumber == null -> requested.lastSequenceNumber == null
                requested.lastSequenceNumber == null -> false
                else -> committed.lastSequenceNumber <= requested.lastSequenceNumber
            }
        if (!sameSessionAndLifecycle || !committedIsNotAhead) {
            return SessionAnalysisDisplayDecision(showCommittedAnalysis = false, isRefreshing = false)
        }

        val isRefreshing = committed.token != requested.token
        return SessionAnalysisDisplayDecision(
            showCommittedAnalysis = true,
            isRefreshing = isRefreshing
        )
    }
}
