package horizon.observatory.resilience

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class PedestrianTrackPoint(val eastM: Double, val northM: Double)

data class PedestrianDeadReckoningSnapshot(
    val totalSteps: Int,
    val locatedSteps: Int,
    val unlocatedSteps: Int,
    val eastM: Double,
    val northM: Double,
    val distanceFromOriginM: Double,
    val strideLengthM: Double,
    val track: List<PedestrianTrackPoint>
)

/**
 * Relative step-and-heading PDR. It intentionally does not produce latitude/longitude or a fix.
 * The assumed stride and magnetic heading are uncalibrated; accumulated displacement is not an
 * accuracy estimate and must be periodically reset against an independent position source.
 */
class PedestrianDeadReckoning(
    strideLengthM: Double = DEFAULT_STRIDE_LENGTH_M,
    private val maxTrackPoints: Int = DEFAULT_MAX_TRACK_POINTS
) {
    private var stride = validateStride(strideLengthM)
    private val track = ArrayDeque<PedestrianTrackPoint>().apply {
        addLast(PedestrianTrackPoint(0.0, 0.0))
    }
    private var totalSteps = 0
    private var locatedSteps = 0
    private var unlocatedSteps = 0
    private var eastM = 0.0
    private var northM = 0.0

    init {
        require(maxTrackPoints >= 2) { "maxTrackPoints must be at least 2" }
    }

    fun setStrideLength(strideLengthM: Double) {
        stride = validateStride(strideLengthM)
    }

    /** Counts every step; missing/invalid heading leaves the step unplaced rather than guessing. */
    fun recordStep(headingDeg: Double?) {
        totalSteps++
        val heading = headingDeg?.takeIf { it.isFinite() }
        if (heading == null) {
            unlocatedSteps++
            return
        }

        val radians = Math.toRadians(heading)
        eastM += stride * sin(radians)
        northM += stride * cos(radians)
        locatedSteps++
        track.addLast(PedestrianTrackPoint(eastM, northM))
        while (track.size > maxTrackPoints) track.removeFirst()
    }

    fun reset() {
        totalSteps = 0
        locatedSteps = 0
        unlocatedSteps = 0
        eastM = 0.0
        northM = 0.0
        track.clear()
        track.addLast(PedestrianTrackPoint(0.0, 0.0))
    }

    fun snapshot(): PedestrianDeadReckoningSnapshot = PedestrianDeadReckoningSnapshot(
        totalSteps = totalSteps,
        locatedSteps = locatedSteps,
        unlocatedSteps = unlocatedSteps,
        eastM = eastM,
        northM = northM,
        distanceFromOriginM = hypot(eastM, northM),
        strideLengthM = stride,
        track = track.toList()
    )

    private fun validateStride(value: Double): Double {
        require(value.isFinite() && value in MIN_STRIDE_LENGTH_M..MAX_STRIDE_LENGTH_M) {
            "strideLengthM must be between $MIN_STRIDE_LENGTH_M and $MAX_STRIDE_LENGTH_M meters"
        }
        return value
    }

    companion object {
        const val DEFAULT_STRIDE_LENGTH_M = 0.70
        const val MIN_STRIDE_LENGTH_M = 0.40
        const val MAX_STRIDE_LENGTH_M = 1.20
        const val DEFAULT_MAX_TRACK_POINTS = 600
    }
}
