package horizon.observatory.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyDomeRotationPolicyTest {
    @Test
    fun reducedMotionStopsAutoRotationButManualRotationRemainsAvailable() {
        assertTrue(SkyDomeRotationPolicy.reducedMotionEnabled(0f))
        assertFalse(SkyDomeRotationPolicy.reducedMotionEnabled(1f))
        assertFalse(SkyDomeRotationPolicy.shouldAutoRotate(reducedMotionEnabled = true))
        assertTrue(SkyDomeRotationPolicy.shouldAutoRotate(reducedMotionEnabled = false))
    }

    @Test
    fun automaticRotationUsesOnlyTheNormalCameraRate() {
        assertEquals(0.18f, SkyDomeRotationPolicy.deltaRadians(1_000_000_000L), 0.000001f)
    }
}
