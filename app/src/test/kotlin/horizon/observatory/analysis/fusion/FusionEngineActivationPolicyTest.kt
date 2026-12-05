package horizon.observatory.analysis.fusion

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionEngineActivationPolicyTest {
    @Test
    fun disabledEngineNeverRuns() {
        assertFalse(FusionEngineActivationPolicy.shouldAnalyze(manuallyEnabled = false))
    }

    @Test
    fun manuallyEnabledEngineRunsIndependentOfSelectedWorkspace() {
        // Workspace visibility is intentionally not an activation input.
        assertTrue(FusionEngineActivationPolicy.shouldAnalyze(manuallyEnabled = true))
    }
}
