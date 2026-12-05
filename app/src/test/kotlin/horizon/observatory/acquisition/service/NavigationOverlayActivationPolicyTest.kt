package horizon.observatory.acquisition.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationOverlayActivationPolicyTest {
    @Test
    fun restoreRequiresExplicitRequest() {
        assertFalse(NavigationOverlayActivationPolicy.shouldRestore(false, true, true, true))
    }

    @Test
    fun restoreRequiresLocationContinuity() {
        assertFalse(NavigationOverlayActivationPolicy.shouldRestore(true, false, true, true))
    }

    @Test
    fun restoreWaitsForActiveSession() {
        assertFalse(NavigationOverlayActivationPolicy.shouldRestore(true, true, false, true))
    }

    @Test
    fun restoreRequiresOverlayPermission() {
        assertFalse(NavigationOverlayActivationPolicy.shouldRestore(true, true, true, false))
    }

    @Test
    fun restoreAllowedWhenAllPrerequisitesHold() {
        assertTrue(NavigationOverlayActivationPolicy.shouldRestore(true, true, true, true))
    }
}
