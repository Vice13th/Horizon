package horizon.observatory.analysis.fusion

import horizon.observatory.analysis.SessionAnalysisVersion
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionSnapshotDisplayPolicyTest {
    private fun version(
        sessionId: String = "session-a",
        lifecycle: String = "RECORDING",
        count: Int = 100,
        lastSequence: Long = count.toLong()
    ) = SessionAnalysisVersion(
        sessionId = sessionId,
        lifecycleState = lifecycle,
        observationCount = count,
        firstSequenceNumber = if (count > 0) 1L else null,
        lastSequenceNumber = if (count > 0) lastSequence else null,
        latestObservationId = if (count > 0) lastSequence else null,
        rowIdentitySha256 = "hash-$sessionId-$lifecycle-$count-$lastSequence"
    )

    @Test
    fun retainsCommittedFusionSnapshotWhileSameSessionWindowRefreshes() {
        val decision = FusionSnapshotDisplayPolicy.decide(
            committedVersion = version(count = 100),
            requestedVersion = version(count = 120),
            fusionEngineEnabled = true,
            committedFusionEnabled = true
        )

        assertTrue(decision.showCommittedSnapshot)
        assertTrue(decision.isRefreshing)
    }

    @Test
    fun currentCommittedFusionSnapshotIsShownWithoutRefreshFlag() {
        val current = version(count = 100)
        val decision = FusionSnapshotDisplayPolicy.decide(current, current, true, true)

        assertTrue(decision.showCommittedSnapshot)
        assertFalse(decision.isRefreshing)
    }

    @Test
    fun hidesSnapshotWhenFusionIsOffOrCommittedResultWasNotFusionEnabled() {
        val current = version()
        assertFalse(FusionSnapshotDisplayPolicy.decide(current, current, false, true).showCommittedSnapshot)
        assertFalse(FusionSnapshotDisplayPolicy.decide(current, current, true, false).showCommittedSnapshot)
    }

    @Test
    fun doesNotReuseSnapshotAcrossSessionOrLifecycleBoundary() {
        val committed = version()
        assertFalse(
            FusionSnapshotDisplayPolicy.decide(
                committed,
                version(sessionId = "session-b"),
                true,
                true
            ).showCommittedSnapshot
        )
        assertFalse(
            FusionSnapshotDisplayPolicy.decide(
                committed,
                version(lifecycle = "COMPLETED"),
                true,
                true
            ).showCommittedSnapshot
        )
    }

    @Test
    fun doesNotShowCommittedSnapshotWhenItIsAheadOfRequestedWindow() {
        val decision = FusionSnapshotDisplayPolicy.decide(
            committedVersion = version(count = 120),
            requestedVersion = version(count = 100),
            fusionEngineEnabled = true,
            committedFusionEnabled = true
        )

        assertFalse(decision.showCommittedSnapshot)
    }
}
