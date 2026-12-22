package horizon.observatory.analysis.gnss

import kotlin.math.abs

enum class DiagnosticTimeScale { GPS, GST, BDT, UTC, UNKNOWN }
enum class DiagnosticCoordinateFrame { ECEF, TEME, ENU, UNKNOWN }
enum class DiagnosticSatelliteStateSource {
    BROADCAST_EPHEMERIS_DERIVED,
    SGP4_OMM_PREDICTED,
    SYNTHETIC_TEST_ONLY
}

data class DiagnosticNavigationEpoch(
    val weekNumber: Long?,
    val timeOfWeekSeconds: Double,
    val timeScale: DiagnosticTimeScale
)

data class DiagnosticSppObservation(
    val pseudorangeMeters: Double,
    val sigmaMeters: Double,
    val satellite: SppObservation,
    val coordinateFrame: DiagnosticCoordinateFrame,
    val measurementTimeScale: DiagnosticTimeScale,
    val transmitEpoch: DiagnosticNavigationEpoch?,
    val satelliteStateEpoch: DiagnosticNavigationEpoch?,
    val stateSource: DiagnosticSatelliteStateSource
)

data class DiagnosticSppRequest(
    val receiverMonotonicNs: Long,
    val receiverTimeScale: DiagnosticTimeScale,
    val observations: List<DiagnosticSppObservation>,
    /** Caller-supplied tolerance for the age of the satellite state at signal transmission. */
    val maximumStateAgeSeconds: Double
)

enum class DiagnosticSppAbstentionReason {
    INVALID_RECEIVER_EPOCH,
    UNKNOWN_TIME_SCALE,
    INVALID_STATE_AGE_POLICY,
    INSUFFICIENT_OBSERVATIONS,
    MIXED_CONSTELLATIONS,
    DUPLICATE_SATELLITE,
    NON_ECEF_SATELLITE_STATE,
    TIME_SCALE_MISMATCH,
    MISSING_TRANSMIT_EPOCH,
    INVALID_NAVIGATION_EPOCH,
    SATELLITE_STATE_TOO_OLD,
    MIXED_SATELLITE_STATE_SOURCES,
    INVALID_MEASUREMENT
}

enum class DiagnosticSppDisposition { SOLVED_CANDIDATE, ABSTAINED }

data class DiagnosticSppResult(
    val disposition: DiagnosticSppDisposition,
    val abstentionReason: DiagnosticSppAbstentionReason? = null,
    val solverResult: SppWlsResult? = null,
    val stateSource: DiagnosticSatelliteStateSource? = null,
    val provenance: String = "DIAGNOSTIC_UNVERIFIED"
) {
    val outcomeVerified: Boolean get() = false
}

/**
 * Validates temporal/frame/source preconditions before calling the existing isolated single-
 * constellation WLS core. It does not derive ranges, convert time scales, correct ephemeris,
 * or connect to live session analysis.
 */
class DiagnosticSppBridge(
    private val solver: SppWlsBaseline = SppWlsBaseline()
) {
    fun solve(request: DiagnosticSppRequest): DiagnosticSppResult {
        fun abstain(reason: DiagnosticSppAbstentionReason) = DiagnosticSppResult(
            disposition = DiagnosticSppDisposition.ABSTAINED,
            abstentionReason = reason
        )

        if (request.receiverMonotonicNs < 0L) {
            return abstain(DiagnosticSppAbstentionReason.INVALID_RECEIVER_EPOCH)
        }
        if (request.receiverTimeScale == DiagnosticTimeScale.UNKNOWN) {
            return abstain(DiagnosticSppAbstentionReason.UNKNOWN_TIME_SCALE)
        }
        if (!request.maximumStateAgeSeconds.isFinite() || request.maximumStateAgeSeconds < 0.0) {
            return abstain(DiagnosticSppAbstentionReason.INVALID_STATE_AGE_POLICY)
        }
        if (request.observations.size < 4) {
            return abstain(DiagnosticSppAbstentionReason.INSUFFICIENT_OBSERVATIONS)
        }
        val observations = request.observations
        if (observations.map { it.satellite.constellation }.distinct().size != 1) {
            return abstain(DiagnosticSppAbstentionReason.MIXED_CONSTELLATIONS)
        }
        if (observations.map { it.satellite.constellation to it.satellite.svid }.distinct().size != observations.size) {
            return abstain(DiagnosticSppAbstentionReason.DUPLICATE_SATELLITE)
        }
        if (observations.any { it.coordinateFrame != DiagnosticCoordinateFrame.ECEF }) {
            return abstain(DiagnosticSppAbstentionReason.NON_ECEF_SATELLITE_STATE)
        }
        if (observations.any { it.measurementTimeScale != request.receiverTimeScale }) {
            return abstain(DiagnosticSppAbstentionReason.TIME_SCALE_MISMATCH)
        }
        if (observations.any { it.transmitEpoch == null }) {
            return abstain(DiagnosticSppAbstentionReason.MISSING_TRANSMIT_EPOCH)
        }
        if (observations.any {
                !it.pseudorangeMeters.isFinite() || it.pseudorangeMeters <= 0.0 ||
                    !it.sigmaMeters.isFinite() || it.sigmaMeters <= 0.0 ||
                    !it.satellite.satelliteEcefXMeters.isFinite() ||
                    !it.satellite.satelliteEcefYMeters.isFinite() ||
                    !it.satellite.satelliteEcefZMeters.isFinite() ||
                    !it.satellite.satelliteClockCorrectionMeters.isFinite() ||
                    !it.satellite.additionalCorrectionMeters.isFinite()
            }
        ) {
            return abstain(DiagnosticSppAbstentionReason.INVALID_MEASUREMENT)
        }

        val epochs = observations.map { observation ->
            val transmit = observation.transmitEpoch!!
            val state = observation.satelliteStateEpoch
                ?: return abstain(DiagnosticSppAbstentionReason.MISSING_TRANSMIT_EPOCH)
            if (!transmit.isValid() || !state.isValid()) {
                return abstain(DiagnosticSppAbstentionReason.INVALID_NAVIGATION_EPOCH)
            }
            if (transmit.timeScale != request.receiverTimeScale || state.timeScale != request.receiverTimeScale) {
                return abstain(DiagnosticSppAbstentionReason.TIME_SCALE_MISMATCH)
            }
            val age = navigationEpochDifferenceSeconds(transmit, state)
                ?: return abstain(DiagnosticSppAbstentionReason.INVALID_NAVIGATION_EPOCH)
            if (age > request.maximumStateAgeSeconds) {
                return abstain(DiagnosticSppAbstentionReason.SATELLITE_STATE_TOO_OLD)
            }
            observation.stateSource
        }
        val stateSources = epochs.distinct()
        if (stateSources.size != 1) {
            return abstain(DiagnosticSppAbstentionReason.MIXED_SATELLITE_STATE_SOURCES)
        }
        val stateSource = stateSources.single()

        val solverObservations = observations.map { input ->
            input.satellite.copy(
                pseudorangeMeters = input.pseudorangeMeters,
                sigmaMeters = input.sigmaMeters
            )
        }
        val result = solver.solve(solverObservations)
        return if (result.status == SppStatus.SOLVED) {
            DiagnosticSppResult(
                disposition = DiagnosticSppDisposition.SOLVED_CANDIDATE,
                solverResult = result,
                stateSource = stateSource
            )
        } else {
            DiagnosticSppResult(
                disposition = DiagnosticSppDisposition.ABSTAINED,
                solverResult = result,
                stateSource = stateSource
            )
        }
    }

    private fun DiagnosticNavigationEpoch.isValid(): Boolean =
        weekNumber != null && timeScale != DiagnosticTimeScale.UNKNOWN &&
            timeOfWeekSeconds.isFinite() && timeOfWeekSeconds >= 0.0 && timeOfWeekSeconds < SECONDS_PER_WEEK

    private fun navigationEpochDifferenceSeconds(
        first: DiagnosticNavigationEpoch,
        second: DiagnosticNavigationEpoch
    ): Double? {
        val firstWeek = first.weekNumber ?: return null
        val secondWeek = second.weekNumber ?: return null
        val weekDifference = try {
            Math.subtractExact(firstWeek, secondWeek)
        } catch (_: ArithmeticException) {
            return null
        }
        val difference = weekDifference.toDouble() * SECONDS_PER_WEEK +
            (first.timeOfWeekSeconds - second.timeOfWeekSeconds)
        return difference.takeIf { it.isFinite() }?.let(::abs)
    }

    private companion object {
        const val SECONDS_PER_WEEK = 604_800.0
    }
}
