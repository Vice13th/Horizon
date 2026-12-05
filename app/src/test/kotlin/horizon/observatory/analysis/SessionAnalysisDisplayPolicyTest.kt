package horizon.observatory.analysis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionAnalysisDisplayPolicyTest {
    private fun version(
        sessionId: String = "session-a",
        lifecycleState: String = "RECORDING",
        observationCount: Int = 20,
        rowIdentitySha256: String = "revision-a"
    ) = SessionAnalysisVersion(
        sessionId = sessionId,
        lifecycleState = lifecycleState,
        observationCount = observationCount,
        firstSequenceNumber = if (observationCount == 0) null else 1L,
        lastSequenceNumber = if (observationCount == 0) null else observationCount.toLong(),
        latestObservationId = if (observationCount == 0) null else observationCount.toLong(),
        rowIdentitySha256 = rowIdentitySha256
    )

    @Test
    fun exactCommittedSnapshotIsDisplayedWithoutRefreshingStatus() {
        val snapshot = version()

        val decision = SessionAnalysisDisplayPolicy.decide(snapshot, snapshot)

        assertTrue(decision.showCommittedAnalysis)
        assertFalse(decision.isRefreshing)
    }

    @Test
    fun newerSnapshotInSameSessionAndLifecycleKeepsLastResultVisibleWhileRefreshing() {
        val decision = SessionAnalysisDisplayPolicy.decide(
            committed = version(),
            requested = version(observationCount = 21, rowIdentitySha256 = "revision-b")
        )

        assertTrue(decision.showCommittedAnalysis)
        assertTrue(decision.isRefreshing)
    }

    @Test
    fun sessionChangeDoesNotReuseCommittedAnalysis() {
        val decision = SessionAnalysisDisplayPolicy.decide(
            committed = version(),
            requested = version(sessionId = "session-b")
        )

        assertFalse(decision.showCommittedAnalysis)
        assertFalse(decision.isRefreshing)
    }

    @Test
    fun lifecycleChangeDoesNotReuseCommittedAnalysis() {
        val decision = SessionAnalysisDisplayPolicy.decide(
            committed = version(),
            requested = version(lifecycleState = "COMPLETED")
        )

        assertFalse(decision.showCommittedAnalysis)
        assertFalse(decision.isRefreshing)
    }

    @Test
    fun olderRequestedWindowDoesNotReuseACommittedResultFromAheadOfIt() {
        val decision = SessionAnalysisDisplayPolicy.decide(
            committed = version(observationCount = 21, rowIdentitySha256 = "revision-b"),
            requested = version(observationCount = 20, rowIdentitySha256 = "revision-a")
        )

        assertFalse(decision.showCommittedAnalysis)
        assertFalse(decision.isRefreshing)
    }
}
