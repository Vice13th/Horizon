package horizon.observatory.acquisition.gnss

import org.junit.Assert.assertEquals
import org.junit.Test

class GnssEventTimestampTest {
    @Test
    fun invalidReceiverValuesFallBackWithoutBeingCountedAsMissingOrDelayed() {
        val diagnostics = GnssDeliveryDiagnostics()
        val invalid = listOf(Long.MIN_VALUE, -1L, 0L, 457L, Long.MAX_VALUE)
        for (raw in invalid) {
            val selected = selectGnssEventTimestamp(29, true, raw, 456L)
            assertEquals(456L, selected.elapsedRealtimeNanos)
            assertEquals("CALLBACK_RECEIPT_INVALID_RECEIVER_TIMESTAMP", selected.source)
            diagnostics.onMeasurementSourceTimestamp(selected.forDeliveryDiagnostics(), 456L)
        }
        val timing = diagnostics.snapshot().getJSONObject("timing")
        assertEquals(invalid.size.toLong(), timing.getLong("invalidReceiverTimestampCallbacks"))
        assertEquals(0L, timing.getLong("receiverTimestampUnavailableCallbacks"))
        assertEquals(0L, timing.getLong("receiverTimestampCallbacks"))
        assertEquals(0L, timing.getLong("receiverToCallbackDelayAtLeast5s"))
    }

    @Test
    fun simultaneousReceiverAndCallbackRemainValid() {
        val selected = selectGnssEventTimestamp(29, true, 456L, 456L)
        assertEquals("GNSS_CLOCK_ELAPSED_REALTIME", selected.source)
        assertEquals(selected, selected.forDeliveryDiagnostics())
    }

    @Test
    fun api28UsesCallbackReceiptTimeWithoutCallingReceiverElapsedRealtimeApi() {
        val selected = selectGnssEventTimestamp(
            apiLevel = 28,
            hasReceiverElapsedRealtime = false,
            receiverElapsedRealtimeNanos = 123L,
            callbackElapsedRealtimeNanos = 456L
        )

        assertEquals(456L, selected.elapsedRealtimeNanos)
        assertEquals("CALLBACK_RECEIPT_API_UNAVAILABLE", selected.source)
    }

    @Test
    fun api29UsesCallbackReceiptTimeWhenReceiverClockDoesNotAdvertiseElapsedRealtime() {
        val selected = selectGnssEventTimestamp(
            apiLevel = 29,
            hasReceiverElapsedRealtime = false,
            receiverElapsedRealtimeNanos = 123L,
            callbackElapsedRealtimeNanos = 456L
        )

        assertEquals(456L, selected.elapsedRealtimeNanos)
        assertEquals("CALLBACK_RECEIPT_CLOCK_FIELD_UNAVAILABLE", selected.source)
    }

    @Test
    fun api29UsesReceiverElapsedRealtimeOnlyWhenAdvertisedAvailable() {
        val selected = selectGnssEventTimestamp(
            apiLevel = 29,
            hasReceiverElapsedRealtime = true,
            receiverElapsedRealtimeNanos = 123L,
            callbackElapsedRealtimeNanos = 456L
        )

        assertEquals(123L, selected.elapsedRealtimeNanos)
        assertEquals("GNSS_CLOCK_ELAPSED_REALTIME", selected.source)
    }

    @Test
    fun apiBelow29NeverUsesReceiverElapsedRealtimeEvenIfCallerPassesTrue() {
        val selected = selectGnssEventTimestamp(
            apiLevel = 26,
            hasReceiverElapsedRealtime = true,
            receiverElapsedRealtimeNanos = 123L,
            callbackElapsedRealtimeNanos = 456L
        )

        assertEquals(456L, selected.elapsedRealtimeNanos)
        assertEquals("CALLBACK_RECEIPT_API_UNAVAILABLE", selected.source)
    }
}
