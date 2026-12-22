package horizon.observatory.acquisition.gnss

import horizon.observatory.domain.model.ObservationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test

class GnssDeliveryDiagnosticsTest {
    @Test
    fun accountsAcceptedRejectedAndQueueFailureByType() {
        val diagnostics = GnssDeliveryDiagnostics()
        diagnostics.onMeasurementsCallback(3)
        diagnostics.recordDelivery(ObservationType.GNSS_CLOCK, success = true)
        diagnostics.recordDelivery(ObservationType.GNSS_RAW_MEASUREMENT, success = true)
        diagnostics.recordDelivery(
            ObservationType.GNSS_RAW_MEASUREMENT,
            success = false,
            reason = GnssDeliveryDiagnostics.FailureReason.CHANNEL_FULL
        )
        diagnostics.recordDelivery(
            ObservationType.GNSS_RAW_MEASUREMENT,
            success = false,
            reason = GnssDeliveryDiagnostics.FailureReason.CHANNEL_CLOSED
        )

        val snapshot = diagnostics.snapshot()
        val byType = snapshot.getJSONObject("deliveryByObservationType")
        val clock = byType.getJSONObject("GNSS_CLOCK")
        val raw = byType.getJSONObject("GNSS_RAW_MEASUREMENT")
        assertEquals(1L, clock.getLong("attempted"))
        assertEquals(1L, clock.getLong("accepted"))
        assertEquals(0L, clock.getLong("rejected"))
        assertEquals(3L, raw.getLong("attempted"))
        assertEquals(1L, raw.getLong("accepted"))
        assertEquals(2L, raw.getLong("rejected"))
        assertEquals(1L, raw.getLong("channelFull"))
        assertEquals(1L, raw.getLong("channelClosed"))
        assertTrue(snapshot.getJSONObject("callbackCounts").getLong("gnssMeasurements") == 1L)
        assertEquals(3L, snapshot.getJSONObject("callbackCounts").getLong("gnssMeasurementRows"))
        assertTrue(snapshot.getBoolean("invariantsHold"))
    }

    @Test
    fun classifiesClosedSeparatelyFromCapacityFailure() {
        assertEquals(
            GnssDeliveryDiagnostics.FailureReason.CHANNEL_CLOSED,
            GnssDeliveryDiagnostics.classifyFailure(isClosed = true)
        )
        assertEquals(
            GnssDeliveryDiagnostics.FailureReason.CHANNEL_FULL,
            GnssDeliveryDiagnostics.classifyFailure(isClosed = false)
        )
    }

    @Test
    fun perSessionResetClearsCountersAndRestoresRecordingState() {
        val diagnostics = GnssDeliveryDiagnostics()
        diagnostics.recordDelivery(ObservationType.GNSS_STATUS, success = true)
        diagnostics.recordCollected(ObservationType.GNSS_STATUS)
        diagnostics.recordEnqueued(ObservationType.GNSS_STATUS)
        diagnostics.finalizeSession()
        diagnostics.resetForSession()
        val snapshot = diagnostics.snapshot()
        val status = snapshot.getJSONObject("deliveryByObservationType").getJSONObject("GNSS_STATUS")
        assertEquals("RECORDING", snapshot.getString("state"))
        assertFalse(snapshot.getBoolean("countsComplete"))
        assertEquals(0L, status.getLong("attempted"))
        assertEquals(0L, status.getLong("accepted"))
        assertEquals(0L, status.getLong("collected"))
        assertEquals(0L, status.getLong("enqueued"))
        assertTrue(snapshot.getBoolean("invariantsHold"))
    }

    @Test
    fun finalizationIsIdempotentAndSnapshotRoundTrips() {
        val diagnostics = GnssDeliveryDiagnostics()
        diagnostics.recordDelivery(ObservationType.GNSS_STATUS, success = true)
        diagnostics.finalizeSession()
        diagnostics.finalizeSession("CRASH_CLOSED")
        val stored = diagnostics.snapshot().toString()
        val readBack = JSONObject(stored)
        assertEquals("FINALIZED", readBack.getString("state"))
        assertTrue(readBack.getBoolean("countsComplete"))
        assertTrue(readBack.getBoolean("invariantsHold"))
        assertTrue(readBack.getJSONObject("deliveryByObservationType")
            .getJSONObject("GNSS_STATUS").getBoolean("invariantHolds"))
    }

    @Test
    fun finalizedAcceptedCountsMustMatchPersistedRows() {
        val diagnostics = JSONObject()
            .put("state", "FINALIZED")
            .put("deliveryByObservationType", JSONObject()
                .put("GNSS_RAW_MEASUREMENT", JSONObject().put("attempted", 2).put("accepted", 2).put("rejected", 0))
                .put("GNSS_STATUS", JSONObject().put("attempted", 1).put("accepted", 1).put("rejected", 0)))

        val mismatches = reconcileAcceptedDeliveriesWithPersistedRows(
            diagnostics,
            mapOf("GNSS_RAW_MEASUREMENT" to 1, "GNSS_STATUS" to 1)
        )

        assertEquals(listOf("GNSS_RAW_MEASUREMENT accepted=2 persisted=1"), mismatches)
    }

    @Test
    fun incompleteDiagnosticsDoNotClaimPersistenceReconciliation() {
        val diagnostics = JSONObject()
            .put("state", "FINALIZATION_INCOMPLETE")
            .put("deliveryByObservationType", JSONObject()
                .put("GNSS_STATUS", JSONObject().put("attempted", 1).put("accepted", 1).put("rejected", 0)))
        assertTrue(reconcileAcceptedDeliveriesWithPersistedRows(diagnostics, emptyMap()).isEmpty())
    }

    @Test
    fun recordsCollectorAndDurableEnqueueStagesPerType() = runBlocking {
        val diagnostics = GnssDeliveryDiagnostics()
        val accounting = GnssPipelineStageAccounting(
            enabled = true,
            onCollectorReceipt = diagnostics::recordCollected,
            onDurableEnqueue = diagnostics::recordEnqueued
        )
        diagnostics.recordDelivery(ObservationType.GNSS_RAW_MEASUREMENT, success = true)
        accounting.recordCollectorReceipt(ObservationType.GNSS_RAW_MEASUREMENT)
        accounting.enqueueDurably(ObservationType.GNSS_RAW_MEASUREMENT) { "inserted" }

        val counters = diagnostics.snapshot()
            .getJSONObject("deliveryByObservationType")
            .getJSONObject("GNSS_RAW_MEASUREMENT")
        assertEquals(1L, counters.getLong("accepted"))
        assertEquals(1L, counters.getLong("collected"))
        assertEquals(1L, counters.getLong("enqueued"))
        assertTrue(counters.getBoolean("pipelineConserved"))
    }

    @Test
    fun disabledAccountingDoesNotTouchGnssCountersOrCallbacks() = runBlocking {
        val diagnostics = GnssDeliveryDiagnostics()
        var callbackCount = 0
        val accounting = GnssPipelineStageAccounting(
            enabled = false,
            onCollectorReceipt = { callbackCount++ },
            onDurableEnqueue = { callbackCount++ }
        )

        accounting.recordCollectorReceipt(ObservationType.GNSS_STATUS)
        assertEquals("ok", accounting.enqueueDurably(ObservationType.GNSS_STATUS) { "ok" })
        val counters = diagnostics.snapshot()
            .getJSONObject("deliveryByObservationType")
            .getJSONObject("GNSS_STATUS")
        assertEquals(0L, counters.getLong("collected"))
        assertEquals(0L, counters.getLong("enqueued"))
        assertEquals(0, callbackCount)
    }

    @Test
    fun failedDurableEnqueueDoesNotRecordEnqueuedStage() = runBlocking {
        val diagnostics = GnssDeliveryDiagnostics()
        val accounting = GnssPipelineStageAccounting(
            enabled = true,
            onCollectorReceipt = diagnostics::recordCollected,
            onDurableEnqueue = diagnostics::recordEnqueued
        )
        accounting.recordCollectorReceipt(ObservationType.GNSS_STATUS)

        var failed = false
        try {
            accounting.enqueueDurably(ObservationType.GNSS_STATUS) {
                throw IllegalStateException("simulated queue insert failure")
            }
        } catch (_: IllegalStateException) {
            failed = true
        }

        val counters = diagnostics.snapshot()
            .getJSONObject("deliveryByObservationType")
            .getJSONObject("GNSS_STATUS")
        assertTrue(failed)
        assertEquals(1L, counters.getLong("collected"))
        assertEquals(0L, counters.getLong("enqueued"))
    }

    @Test
    fun balancedPipelineReconcilesByObservationType() {
        val diagnostics = pipelineDiagnostics(attempted = 2, accepted = 2, rejected = 0, collected = 2, enqueued = 2)
        assertTrue(reconcileGnssPipelineWithPersistedRows(
            diagnostics, mapOf("GNSS_RAW_MEASUREMENT" to 2)
        ).isEmpty())
    }

    @Test
    fun rejectedChannelSendsAreExcludedFromDownstreamConservation() {
        val diagnostics = pipelineDiagnostics(attempted = 2, accepted = 1, rejected = 1, collected = 1, enqueued = 1)
        assertTrue(reconcileGnssPipelineWithPersistedRows(
            diagnostics, mapOf("GNSS_RAW_MEASUREMENT" to 1)
        ).isEmpty())
    }

    @Test
    fun detectsAcceptedButNotCollectedObservations() {
        val diagnostics = pipelineDiagnostics(attempted = 1, accepted = 1, rejected = 0, collected = 0, enqueued = 0)
        assertTrue(reconcileGnssPipelineWithPersistedRows(diagnostics, emptyMap())
            .any { it.contains("accepted=1 collected=0") })
    }

    @Test
    fun detectsCollectedButNotEnqueuedObservations() {
        val diagnostics = pipelineDiagnostics(attempted = 1, accepted = 1, rejected = 0, collected = 1, enqueued = 0)
        assertTrue(reconcileGnssPipelineWithPersistedRows(diagnostics, emptyMap())
            .any { it.contains("collected=1 enqueued=0") })
    }

    @Test
    fun detectsEnqueuedButNotPersistedObservations() {
        val diagnostics = pipelineDiagnostics(attempted = 1, accepted = 1, rejected = 0, collected = 1, enqueued = 1)
        assertTrue(reconcileGnssPipelineWithPersistedRows(diagnostics, emptyMap())
            .any { it.contains("enqueued=1 persisted=0") })
    }

    @Test
    fun detectsUnexpectedPersistedRowsForGnssType() {
        val diagnostics = pipelineDiagnostics(attempted = 1, accepted = 1, rejected = 0, collected = 1, enqueued = 1)
        assertTrue(reconcileGnssPipelineWithPersistedRows(diagnostics, mapOf("GNSS_RAW_MEASUREMENT" to 2))
            .any { it.contains("enqueued=1 persisted=2") })
    }

    @Test
    fun missingStageCountersFailClosed() {
        val diagnostics = JSONObject()
            .put("state", "RECORDING")
            .put("deliveryByObservationType", JSONObject()
                .put("GNSS_STATUS", JSONObject().put("attempted", 1).put("accepted", 1).put("rejected", 0)))
        assertTrue(reconcileGnssPipelineWithPersistedRows(diagnostics, mapOf("GNSS_STATUS" to 1)).isNotEmpty())
    }

    @Test
    fun missingChannelRejectionBreakdownFailsClosed() {
        val diagnostics = JSONObject()
            .put("state", "RECORDING")
            .put("deliveryByObservationType", JSONObject()
                .put("GNSS_STATUS", JSONObject()
                    .put("attempted", 1)
                    .put("accepted", 0)
                    .put("rejected", 1)
                    .put("collected", 0)
                    .put("enqueued", 0)))

        assertTrue(reconcileGnssPipelineWithPersistedRows(diagnostics, emptyMap()).isNotEmpty())
    }

    @Test
    fun inconsistentCallbackCountersFailEvenWhenAttemptedIsZero() {
        val diagnostics = JSONObject()
            .put("state", "RECORDING")
            .put("deliveryByObservationType", JSONObject()
                .put("GNSS_STATUS", JSONObject()
                    .put("attempted", 0)
                    .put("accepted", 1)
                    .put("rejected", 0)
                    .put("channelFull", 0)
                    .put("channelClosed", 0)
                    .put("collected", 1)
                    .put("enqueued", 1)))

        assertTrue(reconcileGnssPipelineWithPersistedRows(
            diagnostics, mapOf("GNSS_STATUS" to 1)
        ).isNotEmpty())
    }

    @Test
    fun nonRecordingDiagnosticsStateFailsClosed() {
        val diagnostics = pipelineDiagnostics(
            attempted = 1, accepted = 1, rejected = 0, collected = 1, enqueued = 1
        ).put("state", "FINALIZATION_INCOMPLETE")

        assertTrue(reconcileGnssPipelineWithPersistedRows(
            diagnostics, mapOf("GNSS_RAW_MEASUREMENT" to 1)
        ).isNotEmpty())
    }

    @Test
    fun missingDiagnosticsStateFailsClosed() {
        val diagnostics = JSONObject()
            .put("deliveryByObservationType", JSONObject()
                .put("GNSS_STATUS", JSONObject()
                    .put("attempted", 1)
                    .put("accepted", 1)
                    .put("rejected", 0)
                    .put("channelFull", 0)
                    .put("channelClosed", 0)
                    .put("collected", 1)
                    .put("enqueued", 1)))

        assertTrue(reconcileGnssPipelineWithPersistedRows(
            diagnostics, mapOf("GNSS_STATUS" to 1)
        ).isNotEmpty())
    }

    @Test
    fun controlledChannelSaturationCountsOnlySuccessfulTrySendAsAccepted() {
        val diagnostics = GnssDeliveryDiagnostics()
        val channel = Channel<Int>(capacity = 1)

        recordGnssTrySend(diagnostics, ObservationType.GNSS_RAW_MEASUREMENT) { channel.trySend(1) }
        recordGnssTrySend(diagnostics, ObservationType.GNSS_RAW_MEASUREMENT) { channel.trySend(2) }

        val counters = diagnostics.snapshot()
            .getJSONObject("deliveryByObservationType")
            .getJSONObject("GNSS_RAW_MEASUREMENT")
        assertEquals(2L, counters.getLong("attempted"))
        assertEquals(1L, counters.getLong("accepted"))
        assertEquals(1L, counters.getLong("rejected"))
        assertEquals(1L, counters.getLong("channelFull"))
        assertEquals(0L, counters.getLong("channelClosed"))

        assertEquals(1, channel.tryReceive().getOrThrow())
        diagnostics.recordCollected(ObservationType.GNSS_RAW_MEASUREMENT)
        diagnostics.recordEnqueued(ObservationType.GNSS_RAW_MEASUREMENT)
        assertTrue(reconcileGnssPipelineWithPersistedRows(
            diagnostics.snapshot(), mapOf("GNSS_RAW_MEASUREMENT" to 1)
        ).isEmpty())
        channel.close()
    }

    @Test
    fun closedChannelTrySendIsRejectedAndClassifiedSeparatelyFromFull() {
        val diagnostics = GnssDeliveryDiagnostics()
        val channel = Channel<Int>(capacity = 1)
        channel.close()

        val result = recordGnssTrySend(diagnostics, ObservationType.GNSS_STATUS) {
            channel.trySend(9)
        }

        assertTrue(result.isClosed)
        val counters = diagnostics.snapshot()
            .getJSONObject("deliveryByObservationType")
            .getJSONObject("GNSS_STATUS")
        assertEquals(1L, counters.getLong("attempted"))
        assertEquals(0L, counters.getLong("accepted"))
        assertEquals(1L, counters.getLong("rejected"))
        assertEquals(0L, counters.getLong("channelFull"))
        assertEquals(1L, counters.getLong("channelClosed"))
    }

    @Test
    fun cancellationAfterChannelAcceptanceButBeforeCollectionIsDetected() {
        val diagnostics = GnssDeliveryDiagnostics()
        val channel = Channel<Int>(capacity = 1)
        recordGnssTrySend(diagnostics, ObservationType.GNSS_STATUS) { channel.trySend(7) }

        channel.cancel()
        assertFalse(channel.tryReceive().isSuccess)

        val counters = diagnostics.snapshot()
            .getJSONObject("deliveryByObservationType")
            .getJSONObject("GNSS_STATUS")
        assertEquals(1L, counters.getLong("accepted"))
        assertEquals(0L, counters.getLong("collected"))
        assertTrue(reconcileGnssPipelineWithPersistedRows(
            diagnostics.snapshot(), emptyMap()
        ).any { it.contains("accepted=1 collected=0") })
    }

    @Test
    fun sourceCallbackDelayIsCountedOnlyWithValidReceiverClock() {
        val diagnostics = GnssDeliveryDiagnostics()
        diagnostics.onMeasurementsCallback(2, 7_000_000_000L)
        diagnostics.onMeasurementSourceTimestamp(
            GnssEventTimestamp(1_000_000_000L, "GNSS_CLOCK_ELAPSED_REALTIME"),
            7_000_000_000L
        )
        diagnostics.onMeasurementSourceTimestamp(
            GnssEventTimestamp(1L, "CALLBACK_RECEIPT_CLOCK_FIELD_UNAVAILABLE"),
            7_000_000_000L
        )
        diagnostics.onMeasurementSourceTimestamp(
            GnssEventTimestamp(9_000_000_000L, "GNSS_CLOCK_ELAPSED_REALTIME"),
            7_000_000_000L
        )
        val timing = diagnostics.snapshot().getJSONObject("timing")
        assertEquals(7_000_000_000L, timing.getLong("firstMeasurementsCallbackNs"))
        assertEquals(1_000_000_000L, timing.getLong("lastReceiverSourceNs"))
        assertEquals(1L, timing.getLong("receiverTimestampCallbacks"))
        assertEquals(1L, timing.getLong("receiverTimestampUnavailableCallbacks"))
        assertEquals(1L, timing.getLong("invalidReceiverTimestampCallbacks"))
        assertEquals(6_000_000_000L, timing.getLong("maxReceiverToCallbackDelayNs"))
        assertEquals(1L, timing.getLong("receiverToCallbackDelayAtLeast5s"))
        assertEquals("RECEIVER_TO_CALLBACK_DELAY_OBSERVED", timing.getString("interpretation"))
    }

    @Test
    fun dropsAreBackpressureNotRfOutageAndNoCallbacksRemainUnknown() {
        val diagnostics = GnssDeliveryDiagnostics()
        assertEquals("NO_CALLBACKS_CAUSE_UNKNOWN", diagnostics.snapshot()
            .getJSONObject("timing").getString("interpretation"))
        assertTrue(diagnostics.snapshot().getJSONObject("timing").isNull("lastMeasurementsCallbackNs"))
        diagnostics.recordDelivery(ObservationType.GNSS_RAW_MEASUREMENT, false,
            GnssDeliveryDiagnostics.FailureReason.CHANNEL_FULL)
        val timing = diagnostics.snapshot().getJSONObject("timing")
        assertEquals("CHANNEL_BACKPRESSURE_OBSERVED", timing.getString("interpretation"))
        assertEquals("ANDROID_ELAPSED_REALTIME_NANOS_SAME_BOOT", timing.getString("clockDomain"))
        diagnostics.resetForSession()
        assertEquals("NO_CALLBACKS_CAUSE_UNKNOWN", diagnostics.snapshot()
            .getJSONObject("timing").getString("interpretation"))
    }

    @Test
    fun boundedChannelCountsOverflowWithoutDroppingPreviouslyAcceptedRow() {
        val diagnostics = GnssDeliveryDiagnostics()
        val channel = Channel<Int>(capacity = GNSS_CALLBACK_CAPACITY)
        repeat(GNSS_CALLBACK_CAPACITY) { index ->
            assertTrue(recordGnssTrySend(diagnostics, ObservationType.GNSS_RAW_MEASUREMENT) {
                channel.trySend(index)
            }.isSuccess)
        }
        repeat(3) {
            assertFalse(recordGnssTrySend(diagnostics, ObservationType.GNSS_RAW_MEASUREMENT) {
                channel.trySend(-1)
            }.isSuccess)
        }
        val counters = diagnostics.snapshot().getJSONObject("deliveryByObservationType")
            .getJSONObject("GNSS_RAW_MEASUREMENT")
        assertEquals(GNSS_CALLBACK_CAPACITY.toLong(), counters.getLong("accepted"))
        assertEquals(3L, counters.getLong("channelFull"))
        assertEquals(GNSS_CALLBACK_CAPACITY + 3L, counters.getLong("attempted"))
        repeat(GNSS_CALLBACK_CAPACITY) { index -> assertEquals(index, channel.tryReceive().getOrThrow()) }
        assertFalse(channel.tryReceive().isSuccess)
        channel.close()
    }

    @Test
    fun unavailableReceiverTimeNeverClaimsProcessingOrRfOutage() {
        val diagnostics = GnssDeliveryDiagnostics()
        diagnostics.onMeasurementsCallback(0, 42L)
        diagnostics.onMeasurementSourceTimestamp(
            GnssEventTimestamp(42L, "CALLBACK_RECEIPT_API_UNAVAILABLE"), 42L)
        assertEquals("RECEIVER_TIME_UNAVAILABLE", diagnostics.snapshot().getJSONObject("timing")
            .getString("interpretation"))
    }

    private fun pipelineDiagnostics(
        attempted: Int,
        accepted: Int,
        rejected: Int,
        collected: Int,
        enqueued: Int
    ) = JSONObject()
        .put("state", "RECORDING")
        .put("deliveryByObservationType", JSONObject()
            .put("GNSS_RAW_MEASUREMENT", JSONObject()
                .put("attempted", attempted)
                .put("accepted", accepted)
                .put("rejected", rejected)
                .put("channelFull", rejected)
                .put("channelClosed", 0)
                .put("collected", collected)
                .put("enqueued", enqueued)))
}
