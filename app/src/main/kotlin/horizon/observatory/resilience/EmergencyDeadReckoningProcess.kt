package horizon.observatory.resilience

import android.hardware.Sensor
import horizon.observatory.astronomy.orientation.DeviceOrientationState
import horizon.observatory.astronomy.time.MonotonicElapsedNanos
import horizon.observatory.domain.model.ObservationType
import horizon.observatory.domain.model.RawObservation
import horizon.observatory.live.PoseMath
import org.json.JSONObject

enum class EmergencyDeadReckoningPhase {
    OFF,
    ARMED,
    TRACKING,
    STEP_SENSOR_UNAVAILABLE
}

data class EmergencyDeadReckoningStatus(
    val phase: EmergencyDeadReckoningPhase = EmergencyDeadReckoningPhase.OFF,
    val totalSteps: Int = 0,
    val locatedSteps: Int = 0,
    val unlocatedSteps: Int = 0,
    val distanceFromOriginM: Double = 0.0
)

/**
 * Service-owned relative step tracker. It only runs during explicitly enabled emergency continuity
 * and a GNSS-loss state; its output is relative displacement, never a latitude/longitude fix.
 */
class EmergencyDeadReckoningProcess(
    private val stepSensorType: Int?,
    private val maxHeadingAgeNs: Long = DEFAULT_MAX_HEADING_AGE_NS
) {
    private val estimator = PedestrianDeadReckoning()
    private var phase = EmergencyDeadReckoningPhase.OFF
    private var headingDeg: Double? = null
    private var headingTimestampNs: Long? = null
    private var previousStepCounter: Long? = null

    init {
        require(stepSensorType == null ||
            stepSensorType == Sensor.TYPE_STEP_DETECTOR ||
            stepSensorType == Sensor.TYPE_STEP_COUNTER
        ) { "stepSensorType must be a step detector, step counter, or null" }
        require(maxHeadingAgeNs >= 0L) { "maxHeadingAgeNs must be non-negative" }
    }

    fun updateState(emergencyEnabled: Boolean, gnssLost: Boolean): Boolean {
        val next = when {
            !emergencyEnabled -> EmergencyDeadReckoningPhase.OFF
            !gnssLost -> EmergencyDeadReckoningPhase.ARMED
            stepSensorType == null -> EmergencyDeadReckoningPhase.STEP_SENSOR_UNAVAILABLE
            else -> EmergencyDeadReckoningPhase.TRACKING
        }
        if (next == phase) return false
        resetTrack()
        phase = next
        return true
    }

    fun accept(observation: RawObservation): Boolean {
        if (phase != EmergencyDeadReckoningPhase.TRACKING) return false
        if (observation.type != ObservationType.SENSOR_ROTATION &&
            observation.type != ObservationType.SENSOR_STEP
        ) return false
        val timestampNs = observation.monotonicTimestampNs?.takeIf { it > 0L } ?: return false
        val payload = runCatching { JSONObject(observation.payloadJson) }.getOrNull() ?: return false
        val sensorType = payload.optInt("sensorType", -1)
        val valuesJson = payload.optJSONArray("values") ?: return false
        val values = DoubleArray(valuesJson.length()) { index ->
            valuesJson.optDouble(index, Double.NaN)
        }

        return when (observation.type) {
            ObservationType.SENSOR_ROTATION -> {
                if (sensorType != Sensor.TYPE_ROTATION_VECTOR) return false
                headingDeg = (PoseMath.fromRotationVector(
                    values = values,
                    sensorTime = MonotonicElapsedNanos(timestampNs),
                    accuracy = payload.optInt("accuracy", ACCURACY_UNAVAILABLE)
                ) as? DeviceOrientationState.Available)?.headingDeg
                headingTimestampNs = timestampNs
                false
            }
            ObservationType.SENSOR_STEP -> {
                if (sensorType != stepSensorType) return false
                val count = values.firstOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return false
                when (sensorType) {
                    Sensor.TYPE_STEP_DETECTOR -> {
                        val steps = count.toInt().coerceIn(0, MAX_STEPS_PER_SAMPLE)
                        recordSteps(steps, timestampNs)
                    }
                    Sensor.TYPE_STEP_COUNTER -> {
                        val current = count.toLong()
                        val previous = previousStepCounter
                        previousStepCounter = current
                        val steps = if (previous == null || current < previous) 0
                        else (current - previous).coerceAtMost(MAX_STEPS_PER_SAMPLE.toLong()).toInt()
                        recordSteps(steps, timestampNs)
                    }
                    else -> false
                }
            }
            else -> false
        }
    }

    fun snapshot(): EmergencyDeadReckoningStatus {
        val track = estimator.snapshot()
        return EmergencyDeadReckoningStatus(
            phase = phase,
            totalSteps = track.totalSteps,
            locatedSteps = track.locatedSteps,
            unlocatedSteps = track.unlocatedSteps,
            distanceFromOriginM = track.distanceFromOriginM
        )
    }

    private fun recordSteps(count: Int, timestampNs: Long): Boolean {
        if (count <= 0) return false
        val headingTime = headingTimestampNs
        val freshHeading = headingDeg.takeIf {
            headingTime != null && timestampNs >= headingTime &&
                timestampNs - headingTime <= maxHeadingAgeNs
        }
        repeat(count) { estimator.recordStep(freshHeading) }
        return true
    }

    private fun resetTrack() {
        estimator.reset()
        headingDeg = null
        headingTimestampNs = null
        previousStepCounter = null
    }

    companion object {
        const val DEFAULT_MAX_HEADING_AGE_NS = 2_000_000_000L
        private const val MAX_STEPS_PER_SAMPLE = 50
        private const val ACCURACY_UNAVAILABLE = -1
    }
}
