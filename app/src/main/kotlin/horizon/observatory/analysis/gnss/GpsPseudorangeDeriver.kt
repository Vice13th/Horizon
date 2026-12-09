package horizon.observatory.analysis.gnss

/**
 * Typed input contract for one Android GPS raw measurement and its matching clock epoch.
 * Values are copied from the persisted raw fields; absent API fields stay null.
 */
data class GpsClockSample(
    val timeNanos: Long,
    val fullBiasNanos: Long?,
    val biasNanos: Double?,
    val hardwareClockDiscontinuityCount: Int,
    /**
     * First FullBiasNanos observed in the current continuous hardware-clock segment.
     * Null preserves the legacy single-epoch behavior for direct callers.
     */
    val fullBiasAnchorNanos: Long? = null
)

data class GpsMeasurementSample(
    val constellationType: Int,
    val svid: Int,
    val state: Int,
    val receivedSvTimeNanos: Long,
    val receivedSvTimeUncertaintyNanos: Double,
    val timeOffsetNanos: Double,
    val codeType: String?,
    val carrierFrequencyHz: Double? = null,
    val fullInterSignalBiasNanos: Double? = null,
    val fullInterSignalBiasUncertaintyNanos: Double? = null
)

enum class GpsPseudorangeAbstentionReason {
    UNSUPPORTED_CONSTELLATION,
    MISSING_CODE_TYPE,
    UNSUPPORTED_CODE_TYPE,
    MISSING_CARRIER_FREQUENCY,
    INVALID_CARRIER_FREQUENCY,
    UNSUPPORTED_CARRIER_FREQUENCY,
    MISSING_FULL_BIAS,
    INVALID_FULL_BIAS,
    MISSING_BIAS,
    INVALID_BIAS,
    INVALID_CLOCK_VALUE,
    CLOCK_DISCONTINUITY,
    GPS_CODE_LOCK_MISSING,
    GPS_TOW_NOT_DECODED,
    GPS_MSEC_AMBIGUOUS,
    INVALID_RECEIVED_SV_TIME,
    INVALID_TIME_OFFSET,
    INVALID_SV_TIME_UNCERTAINTY,
    NON_PHYSICAL_PSEUDORANGE,
    INVALID_FULL_INTER_SIGNAL_BIAS,
    INVALID_FULL_INTER_SIGNAL_BIAS_UNCERTAINTY
}

data class GpsPseudorangeResult(
    val pseudorangeMeters: Double? = null,
    val uncertaintyMeters: Double? = null,
    val gpsWeekNumber: Long? = null,
    val receiveTowSeconds: Double? = null,
    val transmitTowSeconds: Double? = null,
    val travelTimeSeconds: Double? = null,
    val abstentionReason: GpsPseudorangeAbstentionReason? = null,
    val signalIdentityKey: String? = null,
    val fullInterSignalBiasApplied: Boolean = false,
    val fullInterSignalBiasCorrectionMeters: Double? = null,
    val fullInterSignalBiasUncertaintyMeters: Double? = null
) {
    val isSuccess: Boolean
        get() = abstentionReason == null &&
            pseudorangeMeters?.let { it.isFinite() && it > 0.0 } == true &&
            uncertaintyMeters?.let { it.isFinite() && it > 0.0 } == true &&
            gpsWeekNumber != null &&
            receiveTowSeconds?.isFinite() == true &&
            transmitTowSeconds?.isFinite() == true &&
            travelTimeSeconds?.let { it.isFinite() && it > 0.0 } == true &&
            signalIdentityKey == GpsPseudorangeDeriver.GPS_L1_CA_SIGNAL_KEY
}

/**
 * Intermediate timing arithmetic, intentionally independent of constellation/code identity.
 * Call only after the signal-identity gate; useful for independent time-conversion verification.
 */
internal data class GpsPseudorangeTiming(
    val gpsWeekNumber: Long,
    val receiveTowSeconds: Double,
    val transmitTowSeconds: Double,
    val travelTimeSeconds: Double
) {
    val pseudorangeMeters: Double
        get() = travelTimeSeconds * GpsPseudorangeDeriver.SPEED_OF_LIGHT_METERS_PER_SECOND
}

/**
 * GPS L1 C/A-only pseudorange derivation. Segment anchoring follows the pinned Google ProcessGnssMeas timing policy; its exact source revision and divergence are documented in the research register.
 *
 * This is not a navigation-message decoder or satellite-state calculator. It deliberately abstains
 * when the raw fields cannot support a defensible GPS L1 C/A code-time calculation. The caller
 * supplies the previous hardware discontinuity counter and the segment's first FullBiasNanos
 * when available. A changed counter invalidates the transition epoch; subsequent epochs use the new
 * segment anchor. The current event's FullBiasNanos still determines GPS week.
 *
 * The primary uncertainty field includes the reported satellite transmit-time uncertainty only.
 * Full-ISB uncertainty is preserved separately and is not combined without a validated covariance model.
 * Neither field is a complete covariance or a position-accuracy estimate.
 */
class GpsPseudorangeDeriver {
    fun derive(
        clock: GpsClockSample,
        measurement: GpsMeasurementSample,
        previousHardwareClockDiscontinuityCount: Int? = null
    ): GpsPseudorangeResult {
        if (measurement.constellationType != CONSTELLATION_GPS) {
            return abstain(GpsPseudorangeAbstentionReason.UNSUPPORTED_CONSTELLATION)
        }
        if (measurement.codeType == null) {
            return abstain(GpsPseudorangeAbstentionReason.MISSING_CODE_TYPE)
        }
        if (measurement.codeType != GPS_L1_CA_CODE_TYPE) {
            return abstain(GpsPseudorangeAbstentionReason.UNSUPPORTED_CODE_TYPE)
        }
        val carrierFrequencyHz = measurement.carrierFrequencyHz
            ?: return abstain(GpsPseudorangeAbstentionReason.MISSING_CARRIER_FREQUENCY)
        if (!carrierFrequencyHz.isFinite() || carrierFrequencyHz <= 0.0) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_CARRIER_FREQUENCY)
        }
        if (kotlin.math.abs(carrierFrequencyHz - GPS_L1_CA_NOMINAL_FREQUENCY_HZ) >
            GPS_L1_CA_FREQUENCY_HALF_ULP_HZ
        ) {
            return abstain(GpsPseudorangeAbstentionReason.UNSUPPORTED_CARRIER_FREQUENCY)
        }
        if (previousHardwareClockDiscontinuityCount != null &&
            previousHardwareClockDiscontinuityCount != clock.hardwareClockDiscontinuityCount
        ) {
            return abstain(GpsPseudorangeAbstentionReason.CLOCK_DISCONTINUITY)
        }
        if (clock.fullBiasNanos == null) {
            return abstain(GpsPseudorangeAbstentionReason.MISSING_FULL_BIAS)
        }
        val fullBias = clock.fullBiasNanos
        // Android reports a negative GPS full bias. Reject Long.MIN_VALUE before negation.
        if (fullBias >= 0L || fullBias == Long.MIN_VALUE) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_FULL_BIAS)
        }
        val fractionalBias = clock.biasNanos
            ?: return abstain(GpsPseudorangeAbstentionReason.MISSING_BIAS)
        if (!fractionalBias.isFinite()) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_BIAS)
        }
        if (clock.timeNanos < 0L) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_CLOCK_VALUE)
        }
        if (measurement.state and STATE_CODE_LOCK == 0) {
            return abstain(GpsPseudorangeAbstentionReason.GPS_CODE_LOCK_MISSING)
        }
        if (measurement.state and STATE_TOW_DECODED == 0) {
            return abstain(GpsPseudorangeAbstentionReason.GPS_TOW_NOT_DECODED)
        }
        if (measurement.state and STATE_MSEC_AMBIGUOUS != 0) {
            return abstain(GpsPseudorangeAbstentionReason.GPS_MSEC_AMBIGUOUS)
        }
        if (measurement.receivedSvTimeNanos < 0L ||
            measurement.receivedSvTimeNanos >= GPS_WEEK_NANOS
        ) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_RECEIVED_SV_TIME)
        }
        if (!measurement.timeOffsetNanos.isFinite()) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_TIME_OFFSET)
        }
        val fullInterSignalBiasNanos = measurement.fullInterSignalBiasNanos
        if (fullInterSignalBiasNanos != null && !fullInterSignalBiasNanos.isFinite()) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_FULL_INTER_SIGNAL_BIAS)
        }
        val fullInterSignalBiasUncertaintyNanos = measurement.fullInterSignalBiasUncertaintyNanos
        if (fullInterSignalBiasUncertaintyNanos != null &&
            (!fullInterSignalBiasUncertaintyNanos.isFinite() || fullInterSignalBiasUncertaintyNanos < 0.0)
        ) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_FULL_INTER_SIGNAL_BIAS_UNCERTAINTY)
        }
        if (!measurement.receivedSvTimeUncertaintyNanos.isFinite() ||
            measurement.receivedSvTimeUncertaintyNanos <= 0.0
        ) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_SV_TIME_UNCERTAINTY)
        }

        val fullBiasAnchor = clock.fullBiasAnchorNanos ?: fullBias
        if (fullBiasAnchor >= 0L || fullBiasAnchor == Long.MIN_VALUE) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_FULL_BIAS)
        }
        val timing = calculateTiming(
            timeNanos = clock.timeNanos,
            fullBiasNanos = fullBias,
            biasNanos = fractionalBias,
            timeOffsetNanos = measurement.timeOffsetNanos,
            receivedSvTimeNanos = measurement.receivedSvTimeNanos,
            fullBiasAnchorNanos = fullBiasAnchor
        ) ?: return abstain(GpsPseudorangeAbstentionReason.INVALID_CLOCK_VALUE)
        val gpsWeekNumber = timing.gpsWeekNumber
        val receiveTowSeconds = timing.receiveTowSeconds
        val transmitTowSeconds = timing.transmitTowSeconds
        val travelTimeSeconds = timing.travelTimeSeconds
        // A negative or zero travel time is not a physical code pseudorange; do not publish it.
        if (travelTimeSeconds <= 0.0 || travelTimeSeconds >= HALF_GPS_WEEK_SECONDS) {
            return abstain(GpsPseudorangeAbstentionReason.NON_PHYSICAL_PSEUDORANGE)
        }
        val rawPseudorangeMeters = travelTimeSeconds * SPEED_OF_LIGHT_METERS_PER_SECOND
        if (!rawPseudorangeMeters.isFinite() || rawPseudorangeMeters <= 0.0) {
            return abstain(GpsPseudorangeAbstentionReason.NON_PHYSICAL_PSEUDORANGE)
        }
        // Android defines corrected pseudorange = raw pseudorange - FullInterSignalBiasNanos.
        // Satellite-only ISB is a component of the full bias and must not be subtracted twice.
        val fullInterSignalBiasCorrectionMeters = fullInterSignalBiasNanos?.let {
            it * NANOS_TO_SECONDS * SPEED_OF_LIGHT_METERS_PER_SECOND
        }
        val pseudorangeMeters = rawPseudorangeMeters - (fullInterSignalBiasCorrectionMeters ?: 0.0)
        if (!pseudorangeMeters.isFinite() || pseudorangeMeters <= 0.0) {
            return abstain(GpsPseudorangeAbstentionReason.NON_PHYSICAL_PSEUDORANGE)
        }
        val fullInterSignalBiasUncertaintyMeters = fullInterSignalBiasUncertaintyNanos?.let {
            it * NANOS_TO_SECONDS * SPEED_OF_LIGHT_METERS_PER_SECOND
        }
        if (fullInterSignalBiasUncertaintyMeters != null && !fullInterSignalBiasUncertaintyMeters.isFinite()) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_FULL_INTER_SIGNAL_BIAS_UNCERTAINTY)
        }
        val uncertaintyMeters =
            measurement.receivedSvTimeUncertaintyNanos * NANOS_TO_SECONDS * SPEED_OF_LIGHT_METERS_PER_SECOND
        if (!uncertaintyMeters.isFinite() || uncertaintyMeters <= 0.0) {
            return abstain(GpsPseudorangeAbstentionReason.INVALID_SV_TIME_UNCERTAINTY)
        }

        return GpsPseudorangeResult(
            pseudorangeMeters = pseudorangeMeters,
            uncertaintyMeters = uncertaintyMeters,
            gpsWeekNumber = gpsWeekNumber,
            receiveTowSeconds = receiveTowSeconds,
            transmitTowSeconds = transmitTowSeconds,
            travelTimeSeconds = travelTimeSeconds,
            signalIdentityKey = GPS_L1_CA_SIGNAL_KEY,
            fullInterSignalBiasApplied = fullInterSignalBiasNanos != null,
            fullInterSignalBiasCorrectionMeters = fullInterSignalBiasCorrectionMeters,
            fullInterSignalBiasUncertaintyMeters = fullInterSignalBiasUncertaintyMeters
        )
    }

    private fun abstain(reason: GpsPseudorangeAbstentionReason) =
        GpsPseudorangeResult(abstentionReason = reason)

    companion object {
        const val ALGORITHM_VERSION: String = "gps-l1-ca-pseudorange-v4"
        const val CONSTELLATION_GPS: Int = 1
        const val GPS_L1_CA_CODE_TYPE: String = "C"
        const val GPS_L1_CA_SIGNAL_KEY: String = "GPS:L1:C"
        const val GPS_L1_CA_NOMINAL_FREQUENCY_HZ: Double = 1_575_420_000.0
        private val GPS_L1_CA_FREQUENCY_HALF_ULP_HZ: Double =
            Math.ulp(GPS_L1_CA_NOMINAL_FREQUENCY_HZ.toFloat()).toDouble() / 2.0
        const val GPS_WEEK_NANOS: Long = 604_800_000_000_000L
        const val SPEED_OF_LIGHT_METERS_PER_SECOND: Double = 299_792_458.0
        const val STATE_CODE_LOCK: Int = 1
        const val STATE_TOW_DECODED: Int = 1 shl 3
        const val STATE_MSEC_AMBIGUOUS: Int = 1 shl 4
        private const val NANOS_TO_SECONDS = 1e-9
        private const val HALF_GPS_WEEK_SECONDS = 302_400.0

        /**
         * Pure GPS receive/transmit time arithmetic. This function does not validate signal identity,
         * clock-discontinuity continuity, state bits, uncertainty or physical range plausibility.
         * The public deriver must perform those gates before publishing a pseudorange.
         */
        internal fun calculateTiming(
            timeNanos: Long,
            fullBiasNanos: Long,
            biasNanos: Double,
            timeOffsetNanos: Double,
            receivedSvTimeNanos: Long,
            fullBiasAnchorNanos: Long = fullBiasNanos
        ): GpsPseudorangeTiming? {
            if (timeNanos < 0L || fullBiasNanos >= 0L || fullBiasNanos == Long.MIN_VALUE) return null
            if (fullBiasAnchorNanos >= 0L || fullBiasAnchorNanos == Long.MIN_VALUE) return null
            if (!biasNanos.isFinite() || !timeOffsetNanos.isFinite()) return null
            if (receivedSvTimeNanos < 0L || receivedSvTimeNanos >= GPS_WEEK_NANOS) return null

            val gpsWeekNumber = Math.floorDiv(-fullBiasNanos, GPS_WEEK_NANOS)
            val weekStartNanos = try {
                Math.multiplyExact(gpsWeekNumber, GPS_WEEK_NANOS)
            } catch (_: ArithmeticException) {
                return null
            }
            // Keep large epoch arithmetic integral until after removing the GPS week.
            val receiverTowNanos = try {
                // Google ProcessGnssMeas anchors TimeNanos to the first FullBiasNanos
                // in a continuous clock segment, but computes the GPS week from each row's
                // current FullBiasNanos. Keep both policies explicit and integer-exact.
                Math.subtractExact(
                    Math.subtractExact(timeNanos, fullBiasAnchorNanos),
                    weekStartNanos
                )
            } catch (_: ArithmeticException) {
                return null
            }
            if (receiverTowNanos < 0L || receiverTowNanos >= GPS_WEEK_NANOS) return null

            // Android GnssMeasurement API/HAL defines measurement time = TimeNanos + TimeOffsetNanos.
            // Retain this contract; independent decimal sign tests are not a physical nonzero-offset handset oracle.
            val receiveTowSeconds =
                (receiverTowNanos.toDouble() + timeOffsetNanos - biasNanos) * NANOS_TO_SECONDS
            val transmitTowSeconds = receivedSvTimeNanos.toDouble() * NANOS_TO_SECONDS
            if (!receiveTowSeconds.isFinite() || !transmitTowSeconds.isFinite()) return null

            // Difference the integer nanosecond epochs before converting to Double. Converting
            // each ~4e14 ns TOW independently loses tens of picoseconds through cancellation.
            val rawDifferenceNanos = try {
                Math.subtractExact(receiverTowNanos, receivedSvTimeNanos)
            } catch (_: ArithmeticException) {
                return null
            }
            val normalizedDifferenceNanos = normalizeGpsWeekDifferenceNanos(rawDifferenceNanos)
            val travelTimeSeconds =
                (normalizedDifferenceNanos.toDouble() + timeOffsetNanos - biasNanos) * NANOS_TO_SECONDS
            if (!travelTimeSeconds.isFinite()) return null

            return GpsPseudorangeTiming(
                gpsWeekNumber = gpsWeekNumber,
                receiveTowSeconds = receiveTowSeconds,
                transmitTowSeconds = transmitTowSeconds,
                travelTimeSeconds = travelTimeSeconds
            )
        }

        /**
         * Resolve an integer nanosecond modulo-week difference without floating-point cancellation.
         * The caller adds TimeOffsetNanos and subtracts BiasNanos after this normalization.
         */
        internal fun normalizeGpsWeekDifferenceNanos(rawDifferenceNanos: Long): Long {
            val halfWeekNanos = GPS_WEEK_NANOS / 2L
            return when {
                rawDifferenceNanos > halfWeekNanos -> rawDifferenceNanos - GPS_WEEK_NANOS
                rawDifferenceNanos < -halfWeekNanos -> rawDifferenceNanos + GPS_WEEK_NANOS
                else -> rawDifferenceNanos
            }
        }

        /**
         * Resolve the modulo-week difference to the nearest signed week interval.
         * Physical pseudorange validation is done by [derive], after this normalization.
         */
        internal fun normalizeGpsWeekDifferenceSeconds(rawDifferenceSeconds: Double): Double? {
            if (!rawDifferenceSeconds.isFinite()) return null
            return when {
                rawDifferenceSeconds > HALF_GPS_WEEK_SECONDS ->
                    rawDifferenceSeconds - GPS_WEEK_NANOS * NANOS_TO_SECONDS
                rawDifferenceSeconds < -HALF_GPS_WEEK_SECONDS ->
                    rawDifferenceSeconds + GPS_WEEK_NANOS * NANOS_TO_SECONDS
                else -> rawDifferenceSeconds
            }
        }
    }
}
