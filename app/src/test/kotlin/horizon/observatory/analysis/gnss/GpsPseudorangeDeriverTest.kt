package horizon.observatory.analysis.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsPseudorangeDeriverTest {
    private val deriver = GpsPseudorangeDeriver()

    private fun clock(
        receiverTowNanos: Long = 100_000_000_000L,
        fullBiasNanos: Long = -2_000L * GpsPseudorangeDeriver.GPS_WEEK_NANOS,
        biasNanos: Double? = 0.0,
        discontinuity: Int = 7
    ) = GpsClockSample(
        timeNanos = receiverTowNanos,
        fullBiasNanos = fullBiasNanos,
        biasNanos = biasNanos,
        hardwareClockDiscontinuityCount = discontinuity
    )

    private fun measurement(
        transmitTowNanos: Long = 99_920_000_000L,
        state: Int = GpsPseudorangeDeriver.STATE_CODE_LOCK or GpsPseudorangeDeriver.STATE_TOW_DECODED,
        codeType: String? = "C",
        uncertaintyNanos: Double = 10.0,
        timeOffsetNanos: Double = 0.0,
        constellation: Int = GpsPseudorangeDeriver.CONSTELLATION_GPS,
        carrierFrequencyHz: Double? = 1_575_420_000f.toDouble(),
        fullInterSignalBiasNanos: Double? = null,
        fullInterSignalBiasUncertaintyNanos: Double? = null
    ) = GpsMeasurementSample(
        constellationType = constellation,
        svid = 3,
        state = state,
        receivedSvTimeNanos = transmitTowNanos,
        receivedSvTimeUncertaintyNanos = uncertaintyNanos,
        timeOffsetNanos = timeOffsetNanos,
        codeType = codeType,
        carrierFrequencyHz = carrierFrequencyHz,
        fullInterSignalBiasNanos = fullInterSignalBiasNanos,
        fullInterSignalBiasUncertaintyNanos = fullInterSignalBiasUncertaintyNanos
    )

    @Test
    fun derivesGpsL1CaPseudorangeAndPropagatesReportedTimeUncertainty() {
        val result = deriver.derive(clock(), measurement())

        assertTrue(result.isSuccess)
        assertEquals(23_983_396.64, result.pseudorangeMeters!!, 0.02)
        assertEquals(2.99792458, result.uncertaintyMeters!!, 1e-8)
        assertEquals(2_000L, result.gpsWeekNumber)
        assertEquals(0.08, result.travelTimeSeconds!!, 1e-12)
    }

    @Test
    fun appliesFullInterSignalBiasWithAndroidDocumentedSignAndKeepsItsUncertaintySeparate() {
        val raw = deriver.derive(clock(), measurement())
        val corrected = deriver.derive(
            clock(),
            measurement(fullInterSignalBiasNanos = 100.0, fullInterSignalBiasUncertaintyNanos = 2.0)
        )

        assertTrue(raw.isSuccess)
        assertTrue(corrected.isSuccess)
        assertTrue(corrected.fullInterSignalBiasApplied)
        assertEquals(29.9792458, corrected.fullInterSignalBiasCorrectionMeters!!, 1e-9)
        assertEquals(0.599584916, corrected.fullInterSignalBiasUncertaintyMeters!!, 1e-9)
        assertEquals(raw.pseudorangeMeters!! - 29.9792458, corrected.pseudorangeMeters!!, 1e-6)
        assertEquals(raw.uncertaintyMeters, corrected.uncertaintyMeters)
    }

    @Test
    fun leavesRangeExplicitlyUncorrectedWhenFullInterSignalBiasIsNotReported() {
        val result = deriver.derive(clock(), measurement())

        assertTrue(result.isSuccess)
        assertFalse(result.fullInterSignalBiasApplied)
        assertNull(result.fullInterSignalBiasCorrectionMeters)
        assertNull(result.fullInterSignalBiasUncertaintyMeters)
    }

    @Test
    fun abstainsForNegativeFullInterSignalBiasUncertainty() {
        val result = deriver.derive(
            clock(),
            measurement(fullInterSignalBiasUncertaintyNanos = -1.0)
        )

        assertEquals(
            GpsPseudorangeAbstentionReason.INVALID_FULL_INTER_SIGNAL_BIAS_UNCERTAINTY,
            result.abstentionReason
        )
        assertNull(result.pseudorangeMeters)
    }

    @Test
    fun abstainsForNonFiniteFullInterSignalBiasRatherThanIgnoringIt() {
        val result = deriver.derive(clock(), measurement(fullInterSignalBiasNanos = Double.NaN))

        assertEquals(GpsPseudorangeAbstentionReason.INVALID_FULL_INTER_SIGNAL_BIAS, result.abstentionReason)
        assertNull(result.pseudorangeMeters)
    }

    @Test
    fun positiveTimeOffsetIsAddedToReceiverTime() {
        val baseline = deriver.derive(clock(), measurement())
        val shifted = deriver.derive(clock(), measurement(timeOffsetNanos = 100.0))

        assertTrue(baseline.isSuccess)
        assertTrue(shifted.isSuccess)
        val shiftedRange = checkNotNull(shifted.pseudorangeMeters)
        val baselineRange = checkNotNull(baseline.pseudorangeMeters)
        assertEquals(29.9792458, shiftedRange - baselineRange, 1e-5)
        assertEquals(1e-7, shifted.receiveTowSeconds!! - baseline.receiveTowSeconds!!, 1e-12)
    }

    @Test
    fun negativeTimeOffsetIsSubtractedFromReceiverTime() {
        val baseline = deriver.derive(clock(), measurement())
        val shifted = deriver.derive(clock(), measurement(timeOffsetNanos = -100.0))

        assertTrue(baseline.isSuccess)
        assertTrue(shifted.isSuccess)
        assertEquals(-29.9792458, shifted.pseudorangeMeters!! - baseline.pseudorangeMeters!!, 1e-5)
    }

    @Test
    fun positiveTimeOffsetIsAppliedAcrossGpsWeekBoundary() {
        val receiveTow = 20_000_000L
        val transmitTow = GpsPseudorangeDeriver.GPS_WEEK_NANOS - 70_000_000L
        val baseline = deriver.derive(clock(receiverTowNanos = receiveTow), measurement(transmitTowNanos = transmitTow))
        val shifted = deriver.derive(
            clock(receiverTowNanos = receiveTow),
            measurement(transmitTowNanos = transmitTow, timeOffsetNanos = 100.0)
        )

        assertTrue(baseline.isSuccess)
        assertTrue(shifted.isSuccess)
        assertEquals(0.0900001, shifted.travelTimeSeconds!!, 1e-12)
        assertEquals(29.9792458, shifted.pseudorangeMeters!! - baseline.pseudorangeMeters!!, 1e-5)
    }

    @Test
    fun addsWeekWhenTransmitTowIsNearWeekEndAndReceiveTowNearWeekStart() {
        val receiveTow = 20_000_000L
        val transmitTow = GpsPseudorangeDeriver.GPS_WEEK_NANOS - 70_000_000L
        val result = deriver.derive(clock(receiverTowNanos = receiveTow), measurement(transmitTowNanos = transmitTow))

        assertTrue(result.isSuccess)
        assertEquals(0.09, result.travelTimeSeconds!!, 1e-9)
    }

    @Test
    fun normalizesBothSignsOfGpsWeekCrossover() {
        val addWeek = GpsPseudorangeDeriver.normalizeGpsWeekDifferenceSeconds(-604_799.91)
        val subtractWeek = GpsPseudorangeDeriver.normalizeGpsWeekDifferenceSeconds(604_799.91)

        assertEquals(0.09, addWeek!!, 1e-9)
        assertEquals(-0.09, subtractWeek!!, 1e-9)
    }

    @Test
    fun subtractsWeekForPositiveHalfWeekDifferenceButAbstainsOnNegativeTravelTime() {
        val receiveTow = GpsPseudorangeDeriver.GPS_WEEK_NANOS - 20_000_000L
        val transmitTow = 70_000_000L
        val result = deriver.derive(clock(receiverTowNanos = receiveTow), measurement(transmitTowNanos = transmitTow))

        assertFalse(result.isSuccess)
        assertEquals(GpsPseudorangeAbstentionReason.NON_PHYSICAL_PSEUDORANGE, result.abstentionReason)
        assertNull(result.pseudorangeMeters)
    }

    @Test
    fun abstainsWhenFullBiasIsMissingInsteadOfTreatingItAsZero() {
        val result = deriver.derive(clock(fullBiasNanos = 0L).copy(fullBiasNanos = null), measurement())

        assertEquals(GpsPseudorangeAbstentionReason.MISSING_FULL_BIAS, result.abstentionReason)
        assertNull(result.pseudorangeMeters)
    }

    @Test
    fun abstainsWhenFractionalClockBiasIsMissingInsteadOfTreatingItAsZero() {
        val result = deriver.derive(clock(biasNanos = null), measurement())

        assertEquals(GpsPseudorangeAbstentionReason.MISSING_BIAS, result.abstentionReason)
    }

    @Test
    fun abstainsWhenHardwareClockDiscontinuityCounterChanges() {
        val result = deriver.derive(
            clock(discontinuity = 8),
            measurement(),
            previousHardwareClockDiscontinuityCount = 7
        )

        assertEquals(GpsPseudorangeAbstentionReason.CLOCK_DISCONTINUITY, result.abstentionReason)
        assertNull(result.pseudorangeMeters)
    }

    @Test
    fun abstainsForMissingGpsCodeLockOrTowDecode() {
        val noCodeLock = deriver.derive(clock(), measurement(state = GpsPseudorangeDeriver.STATE_TOW_DECODED))
        val noTow = deriver.derive(clock(), measurement(state = GpsPseudorangeDeriver.STATE_CODE_LOCK))

        assertEquals(GpsPseudorangeAbstentionReason.GPS_CODE_LOCK_MISSING, noCodeLock.abstentionReason)
        assertEquals(GpsPseudorangeAbstentionReason.GPS_TOW_NOT_DECODED, noTow.abstentionReason)
    }

    @Test
    fun abstainsForAmbiguousMillisecondTime() {
        val state = GpsPseudorangeDeriver.STATE_CODE_LOCK or
            GpsPseudorangeDeriver.STATE_TOW_DECODED or
            GpsPseudorangeDeriver.STATE_MSEC_AMBIGUOUS
        val result = deriver.derive(clock(), measurement(state = state))

        assertEquals(GpsPseudorangeAbstentionReason.GPS_MSEC_AMBIGUOUS, result.abstentionReason)
    }

    @Test
    fun abstainsForUnsupportedConstellationOrMissingNonGpsCodeType() {
        val otherConstellation = deriver.derive(clock(), measurement(constellation = 6))
        val missingCode = deriver.derive(clock(), measurement(codeType = null))
        val otherCode = deriver.derive(clock(), measurement(codeType = "Q"))

        assertEquals(GpsPseudorangeAbstentionReason.UNSUPPORTED_CONSTELLATION, otherConstellation.abstentionReason)
        assertEquals(GpsPseudorangeAbstentionReason.MISSING_CODE_TYPE, missingCode.abstentionReason)
        assertEquals(GpsPseudorangeAbstentionReason.UNSUPPORTED_CODE_TYPE, otherCode.abstentionReason)
    }

    @Test
    fun abstainsForInvalidTowOrNonPositiveTimeUncertainty() {
        val badTow = deriver.derive(clock(), measurement(transmitTowNanos = -1L))
        val badUncertainty = deriver.derive(clock(), measurement(uncertaintyNanos = 0.0))

        assertEquals(GpsPseudorangeAbstentionReason.INVALID_RECEIVED_SV_TIME, badTow.abstentionReason)
        assertEquals(GpsPseudorangeAbstentionReason.INVALID_SV_TIME_UNCERTAINTY, badUncertainty.abstentionReason)
    }

    @Test
    fun positiveFractionalClockBiasIsSubtractedFromReceiverTime() {
        val baseline = deriver.derive(clock(), measurement())
        val shifted = deriver.derive(clock(biasNanos = 100.0), measurement())

        assertTrue(baseline.isSuccess)
        assertTrue(shifted.isSuccess)
        val shiftedRange = checkNotNull(shifted.pseudorangeMeters)
        val baselineRange = checkNotNull(baseline.pseudorangeMeters)
        assertEquals(-29.9792458, shiftedRange - baselineRange, 1e-5)
    }

    @Test
    fun abstainsWhenClockEpochDoesNotNormalizeToOneGpsWeek() {
        val result = deriver.derive(
            clock(receiverTowNanos = GpsPseudorangeDeriver.GPS_WEEK_NANOS + 1L),
            measurement()
        )

        assertEquals(GpsPseudorangeAbstentionReason.INVALID_CLOCK_VALUE, result.abstentionReason)
    }

    @Test
    fun abstainsWhenFiniteTimeOffsetWouldProduceAnImpossibleTravelTime() {
        val result = deriver.derive(clock(), measurement(timeOffsetNanos = -1e20))

        assertEquals(GpsPseudorangeAbstentionReason.NON_PHYSICAL_PSEUDORANGE, result.abstentionReason)
        assertNull(result.pseudorangeMeters)
    }

    @Test
    fun abstainsForNonFiniteTimeOffsetAndInvalidFullBias() {
        val badOffset = deriver.derive(clock(), measurement(timeOffsetNanos = Double.NaN))
        val badFullBias = deriver.derive(clock(fullBiasNanos = Long.MIN_VALUE), measurement())

        assertEquals(GpsPseudorangeAbstentionReason.INVALID_TIME_OFFSET, badOffset.abstentionReason)
        assertEquals(GpsPseudorangeAbstentionReason.INVALID_FULL_BIAS, badFullBias.abstentionReason)
    }

    @Test
    fun successResultAlwaysContainsFinitePositiveRangeAndUncertainty() {
        val result = deriver.derive(clock(), measurement())

        val rangeMeters = checkNotNull(result.pseudorangeMeters)
        val uncertaintyMeters = checkNotNull(result.uncertaintyMeters)
        assertTrue(rangeMeters.isFinite() && rangeMeters > 0.0)
        assertTrue(uncertaintyMeters.isFinite() && uncertaintyMeters > 0.0)
    }



    @Test
    fun acceptsGpsL1CaFloatRepresentationAndPublishesCanonicalSignalIdentity() {
        val result = deriver.derive(
            clock(),
            measurement().copy(carrierFrequencyHz = 1_575_420_000f.toDouble())
        )

        assertTrue(result.isSuccess)
        assertEquals("GPS:L1:C", result.signalIdentityKey)
    }

    @Test
    fun abstainsForGpsL2CaEvenWhenCodeTypeIsC() {
        val result = deriver.derive(
            clock(),
            measurement().copy(carrierFrequencyHz = 1_227_600_000f.toDouble())
        )

        assertEquals(
            GpsPseudorangeAbstentionReason.UNSUPPORTED_CARRIER_FREQUENCY,
            result.abstentionReason
        )
        assertNull(result.pseudorangeMeters)
    }

    @Test
    fun abstainsWhenCarrierFrequencyIsMissing() {
        val result = deriver.derive(
            clock(),
            measurement().copy(carrierFrequencyHz = null)
        )

        assertEquals(
            GpsPseudorangeAbstentionReason.MISSING_CARRIER_FREQUENCY,
            result.abstentionReason
        )
        assertNull(result.pseudorangeMeters)
    }

    @Test
    fun abstainsWhenCarrierFrequencyIsInvalid() {
        val invalidFrequencies = listOf(
            Double.NaN,
            Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
            0.0,
            -1.0
        )

        invalidFrequencies.forEach { frequency ->
            val result = deriver.derive(
                clock(),
                measurement().copy(carrierFrequencyHz = frequency)
            )
            assertEquals(
                GpsPseudorangeAbstentionReason.INVALID_CARRIER_FREQUENCY,
                result.abstentionReason
            )
            assertNull(result.pseudorangeMeters)
        }
    }

    @Test
    fun rejectsConflictingAndroidL1ExampleUntilDeviceEvidenceResolvesIt() {
        val result = deriver.derive(
            clock(),
            measurement().copy(carrierFrequencyHz = 1_575_450_000f.toDouble())
        )

        assertEquals(
            GpsPseudorangeAbstentionReason.UNSUPPORTED_CARRIER_FREQUENCY,
            result.abstentionReason
        )
        assertNull(result.pseudorangeMeters)
    }
    @Test
    fun acceptsGoogleGnssLoggerReportedL1CarrierFrequency() {
        val result = deriver.derive(
            clock(),
            measurement().copy(carrierFrequencyHz = 1_575_420_030.0)
        )

        assertTrue(result.isSuccess)
        assertEquals("GPS:L1:C", result.signalIdentityKey)
    }

    @Test
    fun matchesIndependentGooglePixel4RawAndDerivedPseudorangeVector() {
        // Timing-only vector from Stanford-NavLab/gnss_lib_py test data (2020-05-14 Pixel4 trace).
        // Raw log pinned at 3ef0519d34b2576dcf5e4e6098e6cd94b0da5f9e; derived CSV at
        // 93e19934e3c9550b57312720ed1d2040c99e3384. Underlying Google challenge data terms
        // have not been independently re-confirmed; no raw dataset file is bundled here.
        // The legacy raw row has no CodeType; this test intentionally verifies timing only.
        val timing = GpsPseudorangeDeriver.calculateTiming(
            timeNanos = 21_091_250_000_000L,
            fullBiasNanos = -1_273_508_372_192_433_379L,
            biasNanos = -0.17327880859375,
            timeOffsetNanos = 0.0,
            receivedSvTimeNanos = 425_463_365_539_137L
        )

        assertNotNull(timing)
        val vector = checkNotNull(timing)
        assertEquals(2_105L, vector.gpsWeekNumber)
        assertEquals(425_463.4424333792, vector.receiveTowSeconds, 1e-9)
        assertEquals(425_463.365539137, vector.transmitTowSeconds, 1e-9)
        assertEquals(0.07689424217327881, vector.travelTimeSeconds, 1e-12)
        assertEquals(23_052_313.867174516, vector.pseudorangeMeters, 1e-6)
        // Stanford NavLab Pixel4_derived.csv reports 23,052,313.867 m (3 decimal places).
        assertEquals(23_052_313.867, vector.pseudorangeMeters, 0.001)
    }

    @Test
    fun keepsCurrentGpsWeekWhileUsingSegmentFullBiasAnchorAcrossWeekRollover() {
        val week = GpsPseudorangeDeriver.GPS_WEEK_NANOS
        val anchor = -2_000L * week - 100_000_000_000L
        val timing = GpsPseudorangeDeriver.calculateTiming(
            timeNanos = week + 100_000_000_000L,
            fullBiasNanos = anchor - week,
            biasNanos = 0.0,
            timeOffsetNanos = 0.0,
            receivedSvTimeNanos = 199_920_000_000L,
            fullBiasAnchorNanos = anchor
        )

        assertNotNull(timing)
        val result = checkNotNull(timing)
        assertEquals(2_001L, result.gpsWeekNumber)
        assertEquals(200.0, result.receiveTowSeconds, 1e-9)
        assertEquals(0.08, result.travelTimeSeconds, 1e-12)
    }

    @Test
    fun normalizesGpsWeekDifferenceInIntegerNanoseconds() {
        assertEquals(
            90_000_000L,
            GpsPseudorangeDeriver.normalizeGpsWeekDifferenceNanos(-604_799_910_000_000L)
        )
        assertEquals(
            -90_000_000L,
            GpsPseudorangeDeriver.normalizeGpsWeekDifferenceNanos(604_799_910_000_000L)
        )
    }

}
