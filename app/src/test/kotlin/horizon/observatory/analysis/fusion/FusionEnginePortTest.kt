package horizon.observatory.analysis.fusion

import org.junit.Assert.assertTrue
import org.junit.Test

class FusionEnginePortTest {
    @Test
    fun defaultPortReturnsAnExplicitEmptySnapshotForEmptyInput() {
        val result = DefaultFusionEnginePort().analyze(emptyList(), 1L)
        assertTrue(result.features.isEmpty())
        assertTrue(result.temporalAssociations.isEmpty())
        assertTrue(result.findings.isEmpty())
    }
}
