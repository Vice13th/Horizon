package horizon.observatory.resilience

import android.hardware.Sensor
import horizon.observatory.domain.model.ObservationType
import horizon.observatory.domain.model.RawObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyDeadReckoningProcessTest {
    @Test
    fun tracksStepsOnlyDuringEmergencyGnssLoss() {
        val process = EmergencyDeadReckoningProcess(Sensor.TYPE_STEP_DETECTOR)

        assertTrue(process.updateState(emergencyEnabled = true, gnssLost = true))
        assertFalse(process.accept(rotation(timestampNs = 1_000_000_000L)))
        assertTrue(process.accept(step(Sensor.TYPE_STEP_DETECTOR, timestampNs = 1_100_000_000L, value = 1.0)))

        val tracking = process.snapshot()
        assertEquals(EmergencyDeadReckoningPhase.TRACKING, tracking.phase)
        assertEquals(1, tracking.totalSteps)
        assertEquals(1, tracking.locatedSteps)
        assertEquals(PedestrianDeadReckoning.DEFAULT_STRIDE_LENGTH_M, tracking.distanceFromOriginM, 1e-9)

        assertTrue(process.updateState(emergencyEnabled = true, gnssLost = false))
        val armed = process.snapshot()
        assertEquals(EmergencyDeadReckoningPhase.ARMED, armed.phase)
        assertEquals(0, armed.totalSteps)
    }

    @Test
    fun staleHeadingCountsStepsWithoutInventingDirection() {
        val process = EmergencyDeadReckoningProcess(
            stepSensorType = Sensor.TYPE_STEP_DETECTOR,
            maxHeadingAgeNs = 1_000_000_000L
        )
        process.updateState(emergencyEnabled = true, gnssLost = true)
        process.accept(rotation(timestampNs = 1_000_000_000L))
        process.accept(step(Sensor.TYPE_STEP_DETECTOR, timestampNs = 2_000_000_001L, value = 1.0))

        val result = process.snapshot()
        assertEquals(1, result.totalSteps)
        assertEquals(0, result.locatedSteps)
        assertEquals(1, result.unlocatedSteps)
        assertEquals(0.0, result.distanceFromOriginM, 0.0)
    }

    @Test
    fun counterUsesDeltaAndWaitsForInitialBaseline() {
        val process = EmergencyDeadReckoningProcess(Sensor.TYPE_STEP_COUNTER)
        process.updateState(emergencyEnabled = true, gnssLost = true)
        process.accept(step(Sensor.TYPE_STEP_COUNTER, timestampNs = 1_000_000_000L, value = 100.0))
        process.accept(rotation(timestampNs = 1_100_000_000L))
        process.accept(step(Sensor.TYPE_STEP_COUNTER, timestampNs = 1_200_000_000L, value = 102.0))

        val result = process.snapshot()
        assertEquals(2, result.totalSteps)
        assertEquals(2, result.locatedSteps)
        assertEquals(2 * PedestrianDeadReckoning.DEFAULT_STRIDE_LENGTH_M, result.distanceFromOriginM, 1e-9)
    }

    @Test
    fun ignoresUnrelatedAndMalformedObservationsWithoutThrowing() {
        val process = EmergencyDeadReckoningProcess(Sensor.TYPE_STEP_DETECTOR)
        process.updateState(emergencyEnabled = true, gnssLost = true)

        val unrelated = RawObservation(
            type = ObservationType.GNSS_FIX,
            utcTimestampMs = 0L,
            provider = "test",
            payloadJson = "{"
        )
        val malformedSensor = RawObservation(
            type = ObservationType.SENSOR_STEP,
            utcTimestampMs = 0L,
            provider = "test",
            payloadJson = "{",
            monotonicTimestampNs = 1_000_000_000L
        )

        assertFalse(process.accept(unrelated))
        assertFalse(process.accept(malformedSensor))
        assertEquals(0, process.snapshot().totalSteps)
    }

    @Test
    fun missingStepSensorIsReportedAndNeverTracks() {
        val process = EmergencyDeadReckoningProcess(stepSensorType = null)
        process.updateState(emergencyEnabled = true, gnssLost = true)

        assertEquals(EmergencyDeadReckoningPhase.STEP_SENSOR_UNAVAILABLE, process.snapshot().phase)
        assertFalse(process.accept(step(Sensor.TYPE_STEP_DETECTOR, timestampNs = 1_000_000_000L, value = 1.0)))
        assertEquals(0, process.snapshot().totalSteps)
    }

    private fun rotation(timestampNs: Long) = observation(
        type = ObservationType.SENSOR_ROTATION,
        sensorType = Sensor.TYPE_ROTATION_VECTOR,
        timestampNs = timestampNs,
        values = "[0,0,0,1]"
    )

    private fun step(sensorType: Int, timestampNs: Long, value: Double) = observation(
        type = ObservationType.SENSOR_STEP,
        sensorType = sensorType,
        timestampNs = timestampNs,
        values = "[$value]"
    )

    private fun observation(
        type: ObservationType,
        sensorType: Int,
        timestampNs: Long,
        values: String
    ) = RawObservation(
        type = type,
        utcTimestampMs = 0L,
        provider = "test",
        payloadJson = """{"sensorType":$sensorType,"accuracy":3,"values":$values}""",
        monotonicTimestampNs = timestampNs
    )
}
