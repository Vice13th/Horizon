package horizon.observatory.acquisition.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistedDataRequestPolicyTest {
    @Test fun automaticRequestRequiresExplicitOptInAndUserStartedSession() {
        assertFalse(AssistedDataRequestPolicy.mayAutoRequest(false, true, false, 100_000L, null))
        assertFalse(AssistedDataRequestPolicy.mayAutoRequest(true, false, false, 100_000L, null))
        assertTrue(AssistedDataRequestPolicy.mayAutoRequest(true, true, false, 100_000L, null))
    }

    @Test fun automaticRequestHappensAtMostOncePerSession() {
        assertFalse(AssistedDataRequestPolicy.mayAutoRequest(true, true, true, 100_000L, null))
    }

    @Test fun automaticRequestRespectsCooldownAndClockRegression() {
        assertFalse(
            AssistedDataRequestPolicy.mayAutoRequest(
                true, true, false, 1_000_000L,
                1_000_000L - AssistedDataRequestPolicy.REQUEST_COOLDOWN_MS + 1L
            )
        )
        assertFalse(AssistedDataRequestPolicy.mayAutoRequest(true, true, false, 10L, 20L))
        assertTrue(
            AssistedDataRequestPolicy.mayAutoRequest(
                true, true, false,
                AssistedDataRequestPolicy.REQUEST_COOLDOWN_MS + 21L, 20L
            )
        )
    }

    @Test fun manualAndAutomaticRequestsSharePersistentCooldownRules() {
        assertEquals(
            AssistedDataRequestPolicy.REQUEST_COOLDOWN_MS,
            AssistedDataRequestPolicy.cooldownRemainingMs(100L, 100L)
        )
        assertEquals(
            1L,
            AssistedDataRequestPolicy.cooldownRemainingMs(
                100L + AssistedDataRequestPolicy.REQUEST_COOLDOWN_MS - 1L,
                100L
            )
        )
        assertNull(
            AssistedDataRequestPolicy.cooldownRemainingMs(
                100L + AssistedDataRequestPolicy.REQUEST_COOLDOWN_MS,
                100L
            )
        )
        assertEquals(Long.MAX_VALUE, AssistedDataRequestPolicy.cooldownRemainingMs(99L, 100L))
    }
}
