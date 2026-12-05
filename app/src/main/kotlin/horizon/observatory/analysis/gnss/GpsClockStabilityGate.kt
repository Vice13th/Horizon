package horizon.observatory.analysis.gnss

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import java.io.Serializable

/**
 * One clock epoch used by the receiver-clock settling diagnostic.
 *
 * Uncertainty fields are optional because Android exposes them conditionally. Missing uncertainty
 * is not interpreted as zero evidence: the configured floor threshold is used and
 * [GpsClockStabilityResult.uncertaintyComplete] is false.
 */
data class GpsClockStabilitySample(
    val eventElapsedRealtimeNanos: Long,
    val timeNanos: Long,
    val fullBiasNanos: Long?,
    val biasNanos: Double?,
    val timeUncertaintyNanos: Double?,
    val biasUncertaintyNanos: Double?,
    val elapsedRealtimeUncertaintyNanos: Double?,
    val hardwareClockDiscontinuityCount: Int
) : Serializable

enum class GpsClockStabilityStatus {
    WARMING_UP,
    STABLE,
    CLOCK_STEP,
    HARDWARE_DISCONTINUITY,
    UNCERTAINTY_TOO_HIGH,
    INVALID_SAMPLE
}

data class GpsClockStabilityResult(
    val status: GpsClockStabilityStatus,
    val consecutiveStableIntervals: Int,
    val residualStepNanos: Double? = null,
    val thresholdNanos: Double? = null,
    val segmentFullBiasAnchorNanos: Long? = null,
    val uncertaintyComplete: Boolean = false
)

/** Versioned, self-contained state required to resume identical decisions after a window boundary. */
data class GpsClockStabilityCheckpoint(
    val schemaVersion: Int,
    val streamId: String,
    val previousSample: GpsClockStabilitySample?,
    val consecutiveStableIntervals: Int,
    val candidateFullBiasAnchorNanos: Long?,
    val acceptedFullBiasAnchorNanos: Long?,
    val stableResidualFloorNanos: Double,
    val uncertaintyMultiplier: Double,
    val maximumUncertaintyThresholdNanos: Double,
    val requiredStableIntervals: Int
) : Serializable {
    companion object { const val CURRENT_SCHEMA_VERSION = 1 }
}

/**
 * Stateful, diagnostic-only gate for detecting GNSS receiver-clock re-estimation.
 *
 * It compares *changes* in (TimeNanos - FullBiasNanos - BiasNanos - elapsedRealtimeNanos).
 * The absolute residual is not expected to be zero because GPS and Android elapsed-realtime
 * clocks have different epochs. A segment anchor is published only after a configurable run of
 * consecutive stable intervals. This class is not yet wired into production derivation: callers
 * must persist/restore its state before using bounded-window replay.
 */
class GpsClockStabilityGate(
    private val stableResidualFloorNanos: Double = DEFAULT_STABLE_RESIDUAL_FLOOR_NANOS,
    private val uncertaintyMultiplier: Double = DEFAULT_UNCERTAINTY_MULTIPLIER,
    private val maximumUncertaintyThresholdNanos: Double = DEFAULT_MAXIMUM_UNCERTAINTY_THRESHOLD_NANOS,
    private val requiredStableIntervals: Int = DEFAULT_REQUIRED_STABLE_INTERVALS
) {
    private var previous: GpsClockStabilitySample? = null
    private var stableIntervals = 0
    private var candidateAnchorNanos: Long? = null
    private var acceptedAnchorNanos: Long? = null

    init {
        require(stableResidualFloorNanos.isFinite() && stableResidualFloorNanos > 0.0)
        require(uncertaintyMultiplier.isFinite() && uncertaintyMultiplier > 0.0)
        require(maximumUncertaintyThresholdNanos.isFinite() &&
            maximumUncertaintyThresholdNanos >= stableResidualFloorNanos)
        require(requiredStableIntervals > 0)
    }

    fun reset() {
        previous = null
        stableIntervals = 0
        candidateAnchorNanos = null
        acceptedAnchorNanos = null
    }

    /** Captures every state variable that can affect a subsequent observe() decision. */
    fun checkpoint(streamId: String): GpsClockStabilityCheckpoint {
        require(streamId.isNotBlank() && streamId.length <= 128)
        return GpsClockStabilityCheckpoint(
        schemaVersion = GpsClockStabilityCheckpoint.CURRENT_SCHEMA_VERSION,
        streamId = streamId,
        previousSample = previous,
        consecutiveStableIntervals = stableIntervals,
        candidateFullBiasAnchorNanos = candidateAnchorNanos,
        acceptedFullBiasAnchorNanos = acceptedAnchorNanos,
        stableResidualFloorNanos = stableResidualFloorNanos,
        uncertaintyMultiplier = uncertaintyMultiplier,
        maximumUncertaintyThresholdNanos = maximumUncertaintyThresholdNanos,
        requiredStableIntervals = requiredStableIntervals
        )
    }

    /**
     * Restores only a structurally valid checkpoint created with identical gate configuration.
     * Invalid or incompatible state fails closed: this gate is reset and false is returned.
     */
    fun restore(checkpoint: GpsClockStabilityCheckpoint, expectedStreamId: String): Boolean {
        reset()
        if (expectedStreamId.isBlank() || expectedStreamId.length > 128 ||
            checkpoint.streamId != expectedStreamId ||
            checkpoint.schemaVersion != GpsClockStabilityCheckpoint.CURRENT_SCHEMA_VERSION ||
            checkpoint.stableResidualFloorNanos != stableResidualFloorNanos ||
            checkpoint.uncertaintyMultiplier != uncertaintyMultiplier ||
            checkpoint.maximumUncertaintyThresholdNanos != maximumUncertaintyThresholdNanos ||
            checkpoint.requiredStableIntervals != requiredStableIntervals
        ) return false

        val count = checkpoint.consecutiveStableIntervals
        val candidate = checkpoint.candidateFullBiasAnchorNanos
        val accepted = checkpoint.acceptedFullBiasAnchorNanos
        val prior = checkpoint.previousSample
        val validState = count in 0..requiredStableIntervals &&
            (if (count == 0) prior == null || prior.isValid() else prior != null && prior.isValid()) &&
            (count == 0 && candidate == null && accepted == null ||
                count in 1 until requiredStableIntervals && candidate != null && accepted == null ||
                count == requiredStableIntervals && candidate != null && accepted == candidate) &&
            (candidate == null || candidate < 0L)
        if (!validState) return false

        previous = prior
        stableIntervals = count
        candidateAnchorNanos = candidate
        acceptedAnchorNanos = accepted
        return true
    }

    fun observe(sample: GpsClockStabilitySample): GpsClockStabilityResult {
        if (!sample.isValid()) {
            reset()
            return GpsClockStabilityResult(
                status = GpsClockStabilityStatus.INVALID_SAMPLE,
                consecutiveStableIntervals = 0
            )
        }

        val prior = previous
        if (prior == null) {
            previous = sample
            return result(GpsClockStabilityStatus.WARMING_UP)
        }

        if (sample.hardwareClockDiscontinuityCount != prior.hardwareClockDiscontinuityCount) {
            previous = sample
            stableIntervals = 0
            candidateAnchorNanos = null
            acceptedAnchorNanos = null
            return result(GpsClockStabilityStatus.HARDWARE_DISCONTINUITY)
        }

        val residualStep = residualStepNanos(prior, sample)
        if (residualStep == null) {
            reset()
            return GpsClockStabilityResult(
                status = GpsClockStabilityStatus.INVALID_SAMPLE,
                consecutiveStableIntervals = 0
            )
        }

        val uncertainty = combinedResidualUncertaintyNanos(prior, sample)
        val uncertaintyComplete = prior.hasCompleteUncertainty() && sample.hasCompleteUncertainty()
        val threshold = max(stableResidualFloorNanos, uncertainty * uncertaintyMultiplier)
        previous = sample

        // A residual beyond the hard ceiling is a gross clock step even when the uncertainty
        // estimate itself is too large to support a finer adaptive threshold. Keep the gate
        // fail-closed, but do not hide a multi-millisecond/second discontinuity as uncertainty-only.
        if (abs(residualStep) > maximumUncertaintyThresholdNanos) {
            stableIntervals = 0
            candidateAnchorNanos = null
            acceptedAnchorNanos = null
            return GpsClockStabilityResult(
                status = GpsClockStabilityStatus.CLOCK_STEP,
                consecutiveStableIntervals = 0,
                residualStepNanos = residualStep,
                thresholdNanos = threshold,
                uncertaintyComplete = uncertaintyComplete
            )
        }

        if (!threshold.isFinite() || threshold > maximumUncertaintyThresholdNanos) {
            stableIntervals = 0
            candidateAnchorNanos = null
            acceptedAnchorNanos = null
            return GpsClockStabilityResult(
                status = GpsClockStabilityStatus.UNCERTAINTY_TOO_HIGH,
                consecutiveStableIntervals = 0,
                residualStepNanos = residualStep,
                thresholdNanos = threshold,
                uncertaintyComplete = uncertaintyComplete
            )
        }

        if (abs(residualStep) > threshold) {
            stableIntervals = 0
            candidateAnchorNanos = null
            acceptedAnchorNanos = null
            return GpsClockStabilityResult(
                status = GpsClockStabilityStatus.CLOCK_STEP,
                consecutiveStableIntervals = 0,
                residualStepNanos = residualStep,
                thresholdNanos = threshold,
                uncertaintyComplete = uncertaintyComplete
            )
        }

        if (stableIntervals == 0) {
            candidateAnchorNanos = prior.fullBiasNanos
        }
        stableIntervals = (stableIntervals + 1).coerceAtMost(requiredStableIntervals)
        if (stableIntervals == requiredStableIntervals) {
            acceptedAnchorNanos = candidateAnchorNanos
        }

        return GpsClockStabilityResult(
            status = if (acceptedAnchorNanos != null) {
                GpsClockStabilityStatus.STABLE
            } else {
                GpsClockStabilityStatus.WARMING_UP
            },
            consecutiveStableIntervals = stableIntervals,
            residualStepNanos = residualStep,
            thresholdNanos = threshold,
            segmentFullBiasAnchorNanos = acceptedAnchorNanos,
            uncertaintyComplete = uncertaintyComplete
        )
    }

    private fun result(status: GpsClockStabilityStatus) = GpsClockStabilityResult(
        status = status,
        consecutiveStableIntervals = stableIntervals,
        segmentFullBiasAnchorNanos = acceptedAnchorNanos
    )

    private fun residualStepNanos(
        prior: GpsClockStabilitySample,
        current: GpsClockStabilitySample
    ): Double? {
        val timeDelta = runCatching {
            Math.subtractExact(current.timeNanos, prior.timeNanos)
        }.getOrNull() ?: return null
        val fullBiasDelta = runCatching {
            Math.subtractExact(current.fullBiasNanos!!, prior.fullBiasNanos!!)
        }.getOrNull() ?: return null
        val elapsedDelta = runCatching {
            Math.subtractExact(current.eventElapsedRealtimeNanos, prior.eventElapsedRealtimeNanos)
        }.getOrNull() ?: return null
        if (timeDelta <= 0L || elapsedDelta <= 0L) return null

        val integralDelta = runCatching {
            Math.subtractExact(Math.subtractExact(timeDelta, fullBiasDelta), elapsedDelta)
        }.getOrNull() ?: return null
        val fractionalBiasDelta = current.biasNanos!! - prior.biasNanos!!
        return (integralDelta.toDouble() - fractionalBiasDelta).takeIf { it.isFinite() }
    }

    private fun combinedResidualUncertaintyNanos(
        prior: GpsClockStabilitySample,
        current: GpsClockStabilitySample
    ): Double {
        val variance = prior.uncertaintyVarianceNanosSquared() +
            current.uncertaintyVarianceNanosSquared()
        return sqrt(variance)
    }

    private fun GpsClockStabilitySample.uncertaintyVarianceNanosSquared(): Double {
        val time = timeUncertaintyNanos ?: 0.0
        val bias = biasUncertaintyNanos ?: 0.0
        val elapsed = elapsedRealtimeUncertaintyNanos ?: 0.0
        return time * time + bias * bias + elapsed * elapsed
    }

    private fun GpsClockStabilitySample.hasCompleteUncertainty(): Boolean =
        timeUncertaintyNanos != null &&
            biasUncertaintyNanos != null &&
            elapsedRealtimeUncertaintyNanos != null

    private fun GpsClockStabilitySample.isValid(): Boolean =
        eventElapsedRealtimeNanos >= 0L &&
            timeNanos >= 0L &&
            fullBiasNanos?.let { it < 0L && it != Long.MIN_VALUE } == true &&
            biasNanos?.isFinite() == true &&
            listOf(timeUncertaintyNanos, biasUncertaintyNanos, elapsedRealtimeUncertaintyNanos)
                .all { it == null || (it.isFinite() && it >= 0.0) }

    companion object {
        // Empirical diagnostic starting point from two SM-A075F sessions; not a production limit.
        const val DEFAULT_STABLE_RESIDUAL_FLOOR_NANOS = 10_000_000.0
        const val DEFAULT_UNCERTAINTY_MULTIPLIER = 3.0
        const val DEFAULT_MAXIMUM_UNCERTAINTY_THRESHOLD_NANOS = 100_000_000.0
        const val DEFAULT_REQUIRED_STABLE_INTERVALS = 3
    }
}
