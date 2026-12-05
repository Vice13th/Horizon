package horizon.observatory.acquisition.sensor

import horizon.observatory.domain.model.ObservationType
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorDeliveryDiagnosticsTest {
    @Test
    fun classifiesAcceptedFullAndClosedSendsWithoutBlocking() {
        val diagnostics = SensorDeliveryDiagnostics()
        val channel = Channel<Int>(capacity = 1)

        recordSensorTrySend(diagnostics, ObservationType.SENSOR_ACCEL) { channel.trySend(1) }
        recordSensorTrySend(diagnostics, ObservationType.SENSOR_ACCEL) { channel.trySend(2) }
        channel.close()
        val closed = recordSensorTrySend(diagnostics, ObservationType.SENSOR_ACCEL) { channel.trySend(3) }

        assertTrue(closed.isClosed)
        val snapshot = diagnostics.snapshot()
        val counters = snapshot.getJSONObject("deliveryByObservationType").getJSONObject("SENSOR_ACCEL")
        assertEquals(3L, counters.getLong("attempted"))
        assertEquals(1L, counters.getLong("accepted"))
        assertEquals(2L, counters.getLong("rejected"))
        assertEquals(1L, counters.getLong("channelFull"))
        assertEquals(1L, counters.getLong("channelClosed"))
        assertTrue(counters.getBoolean("invariantHolds"))
        assertFalse(counters.getBoolean("pipelineConserved"))
        assertTrue(snapshot.getBoolean("invariantsHold"))
    }

    @Test
    fun processLossMarksOnlyNonFinalizedSensorDiagnosticsIncomplete() {
        val inFlight = org.json.JSONObject()
            .put(
                "sensorDeliveryDiagnostics",
                org.json.JSONObject()
                    .put("state", "RECORDING")
                    .put("countsComplete", false)
                    .put("invariantsHold", true)
                    .put("pipelineConserved", true)
            )
        val finalized = org.json.JSONObject()
            .put("sensorDeliveryDiagnostics", org.json.JSONObject().put("state", "FINALIZED"))
        val missing = org.json.JSONObject()

        assertTrue(markSensorDeliveryDiagnosticsUnavailableAfterProcessLoss(inFlight))
        val recovered = inFlight.getJSONObject("sensorDeliveryDiagnostics")
        assertEquals("UNAVAILABLE_PROCESS_LOSS", recovered.getString("state"))
        assertFalse(recovered.getBoolean("countsComplete"))
        assertFalse(recovered.getBoolean("invariantsHold"))
        assertFalse(recovered.getBoolean("pipelineConserved"))
        assertTrue(recovered.getBoolean("processLossDetected"))
        assertFalse(markSensorDeliveryDiagnosticsUnavailableAfterProcessLoss(finalized))
        assertEquals("FINALIZED", finalized.getJSONObject("sensorDeliveryDiagnostics").getString("state"))
        assertFalse(markSensorDeliveryDiagnosticsUnavailableAfterProcessLoss(missing))
    }

    @Test
    fun balancedPipelineReconcilesAcceptedRowsWithPersistedCounts() {
        val diagnostics = SensorDeliveryDiagnostics()
        diagnostics.recordDelivery(ObservationType.SENSOR_ACCEL, success = true)
        diagnostics.recordDelivery(ObservationType.SENSOR_ACCEL, success = true)
        diagnostics.recordCollected(ObservationType.SENSOR_ACCEL)
        diagnostics.recordCollected(ObservationType.SENSOR_ACCEL)
        diagnostics.recordEnqueued(ObservationType.SENSOR_ACCEL)
        diagnostics.recordEnqueued(ObservationType.SENSOR_ACCEL)

        val mismatches = reconcileSensorPipelineWithPersistedRows(
            diagnostics.snapshot(),
            mapOf("SENSOR_ACCEL" to 2)
        )

        assertTrue(mismatches.isEmpty())
        assertTrue(
            diagnostics.snapshot().getJSONObject("deliveryByObservationType")
                .getJSONObject("SENSOR_ACCEL").getBoolean("pipelineConserved")
        )
    }

    @Test
    fun detectsAcceptedButNotCollectedAndUnexpectedPersistedRows() {
        val diagnostics = SensorDeliveryDiagnostics()
        diagnostics.recordDelivery(ObservationType.SENSOR_GYRO, success = true)

        val mismatches = reconcileSensorPipelineWithPersistedRows(
            diagnostics.snapshot(),
            mapOf("SENSOR_GYRO" to 2)
        )

        assertTrue(mismatches.any { it.contains("SENSOR_GYRO accepted=1 collected=0") })
        assertTrue(mismatches.any { it.contains("SENSOR_GYRO enqueued=0 persisted=2") })
    }

    @Test
    fun callbackThreadShutdownFailuresFailClosed() {
        val diagnostics = SensorDeliveryDiagnostics()
        diagnostics.recordCallbackThreadShutdownFailure()

        val snapshot = diagnostics.snapshot()
        assertEquals(1L, snapshot.getLong("callbackThreadShutdownFailures"))
        assertTrue(
            reconcileSensorPipelineWithPersistedRows(snapshot, emptyMap())
                .any { it.contains("callbackThreadShutdownFailures=1") }
        )
    }

    @Test
    fun conversionFailuresFailClosedAndAreVisibleByType() {
        val diagnostics = SensorDeliveryDiagnostics()
        diagnostics.recordConversionFailure(ObservationType.SENSOR_MAGNETIC)

        val snapshot = diagnostics.snapshot()
        assertEquals(1L, snapshot.getLong("conversionFailures"))
        assertEquals(
            1L,
            snapshot.getJSONObject("deliveryByObservationType")
                .getJSONObject("SENSOR_MAGNETIC").getLong("conversionFailures")
        )
        assertTrue(
            reconcileSensorPipelineWithPersistedRows(snapshot, emptyMap())
                .any { it.contains("conversionFailures=1") }
        )
    }

    @Test
    fun registrationSuccessAndFailureAreRecordedWithoutInventingObservations() {
        val diagnostics = SensorDeliveryDiagnostics()
        diagnostics.recordRegistration(1, "Accelerometer", success = true)
        diagnostics.recordRegistration(2, "Gyroscope", success = false)
        diagnostics.finishRegistration()

        val snapshot = diagnostics.snapshot()
        assertEquals("PARTIAL", snapshot.getString("availabilityState"))
        val registrations = snapshot.getJSONObject("registrationBySensorType")
        assertEquals(1L, registrations.getJSONObject("1").getLong("registered"))
        assertEquals(1L, registrations.getJSONObject("2").getLong("failed"))
        assertTrue(snapshot.getBoolean("registrationInvariantsHold"))
        assertEquals(
            0L,
            snapshot.getJSONObject("deliveryByObservationType")
                .getJSONObject("SENSOR_ACCEL").getLong("attempted")
        )
    }

    @Test
    fun registrationCounterMismatchIsDetectedDuringReconciliation() {
        val diagnostics = SensorDeliveryDiagnostics()
        diagnostics.recordRegistration(1, "Accelerometer", success = true)
        val snapshot = diagnostics.snapshot()
        snapshot.getJSONObject("registrationBySensorType").getJSONObject("1").put("attempted", 2)

        val mismatches = reconcileSensorPipelineWithPersistedRows(snapshot, emptyMap())

        assertTrue(mismatches.any { it.contains("registration invariant failed") })
    }

    @Test
    fun noAvailableSensorsIsStillAValidEmptyAccountingDomain() {
        val diagnostics = SensorDeliveryDiagnostics()
        diagnostics.markUnavailable("NO_SUPPORTED_SENSOR_OR_PERMISSION")

        val snapshot = diagnostics.snapshot()
        assertEquals("UNAVAILABLE", snapshot.getString("availabilityState"))
        assertTrue(reconcileSensorPipelineWithPersistedRows(snapshot, emptyMap()).isEmpty())
    }

    @Test
    fun perSessionResetClearsCountersAndRestoresRecordingState() {
        val diagnostics = SensorDeliveryDiagnostics()
        diagnostics.recordDelivery(ObservationType.SENSOR_STEP, success = true)
        diagnostics.recordCollected(ObservationType.SENSOR_STEP)
        diagnostics.recordEnqueued(ObservationType.SENSOR_STEP)
        diagnostics.finalizeSession()
        diagnostics.resetForSession()

        val snapshot = diagnostics.snapshot()
        val counters = snapshot.getJSONObject("deliveryByObservationType").getJSONObject("SENSOR_STEP")
        assertEquals("RECORDING", snapshot.getString("state"))
        assertFalse(snapshot.getBoolean("countsComplete"))
        assertEquals(0L, counters.getLong("attempted"))
        assertEquals(0L, counters.getLong("accepted"))
        assertEquals(0L, counters.getLong("collected"))
        assertEquals(0L, counters.getLong("enqueued"))
    }

    @Test
    fun sensorPipelineStageAccountingRecordsOnlySuccessfulDurableEnqueue() = runBlocking {
        val diagnostics = SensorDeliveryDiagnostics()
        val accounting = SensorPipelineStageAccounting(
            enabled = true,
            onCollectorReceipt = diagnostics::recordCollected,
            onDurableEnqueue = diagnostics::recordEnqueued
        )
        diagnostics.recordDelivery(ObservationType.SENSOR_ACCEL, success = true)
        accounting.recordCollectorReceipt(ObservationType.SENSOR_ACCEL)

        val result = accounting.enqueueDurably(ObservationType.SENSOR_ACCEL) { "persisted" }
        assertEquals("persisted", result)
        val counters = diagnostics.snapshot()
            .getJSONObject("deliveryByObservationType")
            .getJSONObject("SENSOR_ACCEL")
        assertEquals(1L, counters.getLong("collected"))
        assertEquals(1L, counters.getLong("enqueued"))
    }
}
