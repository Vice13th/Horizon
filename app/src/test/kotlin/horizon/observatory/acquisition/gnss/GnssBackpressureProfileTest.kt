package horizon.observatory.acquisition.gnss

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class GnssBackpressureProfileTest {
    @Test
    fun accountsForPendingOffersAndSeparatesStageTimings() = runBlocking {
        var now = 0L
        val profile = GnssBackpressureProfile { now }
        profile.recordMeasurementBurst(33)
        profile.offerStarted()
        profile.offerStarted()
        profile.offerRejected()
        now = 3_000_000L
        profile.recordReceipt(0L)

        val result = profile.measureGnssStage(GnssBackpressureProfile.Stage.DURABLE_ENQUEUE) {
            now += 1_000_000L
            "persisted"
        }
        assertEquals("persisted", result)

        val snapshot = profile.snapshot()
        assertEquals(0L, snapshot.getLong("offersInProgressOrUnreceived"))
        assertEquals(2L, snapshot.getLong("offersInProgressOrUnreceivedHighWater"))
        assertEquals(33L, snapshot.getJSONObject("measurementRowsPerCallback").getLong("maximum"))
        assertEquals(1L, snapshot.getJSONObject("offerToReceiptNs").getLong("samples"))
        assertEquals(3_000_000L, snapshot.getJSONObject("offerToReceiptNs").getLong("sum"))
        assertEquals(1_000_000L, snapshot.getJSONObject("durableEnqueueNs").getLong("maximum"))
        assertEquals(0L, snapshot.getJSONObject("roomDrainNs").getLong("samples"))
    }
}
