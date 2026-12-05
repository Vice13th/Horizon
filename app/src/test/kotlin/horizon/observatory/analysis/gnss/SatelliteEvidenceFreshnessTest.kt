package horizon.observatory.analysis.gnss

import horizon.observatory.domain.gnss.SatelliteEvidenceFreshness
import org.junit.Assert.assertEquals
import org.junit.Test

class SatelliteEvidenceFreshnessTest {
    @Test
    fun usesNewestAvailableRawOrStatusTimestamp() {
        assertEquals(
            "FRESH 2.0 s",
            SatelliteEvidenceFreshness.label(8_000_000_000L, 7_000_000_000L, 10_000_000_000L)
        )
    }

    @Test
    fun fallsBackToStatusTimestampWhenRawTimestampIsMissing() {
        assertEquals(
            "FRESH 4.0 s",
            SatelliteEvidenceFreshness.label(null, 6_000_000_000L, 10_000_000_000L)
        )
    }

    @Test
    fun marksEvidenceStaleAfterTenSeconds() {
        assertEquals(
            "STALE 10.1 s",
            SatelliteEvidenceFreshness.label(1_000_000_000L, null, 11_100_000_000L)
        )
    }

    @Test
    fun doesNotInventAgeWhenBothTimestampsAreMissing() {
        assertEquals("TIME UNKNOWN", SatelliteEvidenceFreshness.label(null, null, 10_000_000_000L))
    }

    @Test
    fun detectsMonotonicClockBasisMismatch() {
        assertEquals(
            "CLOCK MISMATCH",
            SatelliteEvidenceFreshness.label(20_000_000_000L, null, 10_000_000_000L)
        )
    }

    @Test
    fun recordedEvidenceDoesNotClaimComparableMonotonicAge() {
        assertEquals(
            "RECORDED · AGE NOT VERIFIED",
            SatelliteEvidenceFreshness.displayLabel(
                isLive = false,
                observationMonotonicTimestampNs = 1_000_000_000L,
                statusMonotonicTimestampNs = null,
                nowMonotonicTimestampNs = 20_000_000_000L
            )
        )
    }

    @Test
    fun liveEvidenceContinuesToExposeMonotonicAge() {
        assertEquals(
            "FRESH 2.0 s",
            SatelliteEvidenceFreshness.displayLabel(
                isLive = true,
                observationMonotonicTimestampNs = 8_000_000_000L,
                statusMonotonicTimestampNs = 7_000_000_000L,
                nowMonotonicTimestampNs = 10_000_000_000L
            )
        )
    }
}
