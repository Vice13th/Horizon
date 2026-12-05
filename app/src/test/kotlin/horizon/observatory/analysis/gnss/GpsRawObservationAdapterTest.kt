package horizon.observatory.analysis.gnss

import horizon.observatory.storage.entity.ObservationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsRawObservationAdapterTest {
    private val adapter = GpsRawObservationAdapter()

    private fun row(
        sequence: Long,
        type: String,
        payload: String,
        monotonicNs: Long? = sequence * 1_000_000L
    ) = ObservationEntity(
        sessionId = "adapter-test",
        sequenceNumber = sequence,
        timestampUtcMs = sequence * 1_000L,
        monotonicTimestampNs = monotonicNs,
        ingestionMonotonicTimestampNs = monotonicNs,
        timestampDomain = "ANDROID_ELAPSED_REALTIME_NANOS",
        source = "GNSS",
        technology = "GNSS",
        type = type,
        provider = if (type == "GNSS_CLOCK") "GnssClock" else "GnssMeasurement",
        rawPayloadJson = payload
    )

    private fun clock(
        eventNs: Long,
        timeNanos: Long = 100_000_000_000L,
        fullBiasNanos: Long = -2_000L * GpsPseudorangeDeriver.GPS_WEEK_NANOS,
        biasNanos: Double = 0.0,
        discontinuity: Int = 7
    ) = row(
        sequence = eventNs / 1_000_000L,
        type = "GNSS_CLOCK",
        payload = """{"eventElapsedRealtimeNanos":$eventNs,"timeNanos":$timeNanos,"fullBiasNanos":$fullBiasNanos,"biasNanos":$biasNanos,"hardwareClockDiscontinuityCount":$discontinuity}"""
    )

    private fun measurement(
        sequence: Long,
        eventNs: Long?,
        svid: Int = 3,
        constellation: Int = 1,
        state: Int = GpsPseudorangeDeriver.STATE_CODE_LOCK or GpsPseudorangeDeriver.STATE_TOW_DECODED,
        receivedSvTimeNanos: Long = 99_920_000_000L,
        uncertaintyNanos: Number = 10L,
        timeOffsetNanos: Double = 0.0,
        codeType: String? = "C",
        carrierFrequencyHz: Double? = 1_575_420_000.0,
        fullInterSignalBiasNanos: Double? = null,
        fullInterSignalBiasUncertaintyNanos: Double? = null,
        satelliteInterSignalBiasNanos: Double? = null
    ): ObservationEntity {
        val event = eventNs?.let { "\"eventElapsedRealtimeNanos\":$it," }.orEmpty()
        val code = codeType?.let { "\"codeType\":\"$it\"," } ?: "\"codeType\":null,"
        val frequency = carrierFrequencyHz?.let { "\"carrierFrequencyHz\":$it" } ?: "\"carrierFrequencyHz\":null"
        val fullIsb = fullInterSignalBiasNanos?.let { "\"fullInterSignalBiasNanos\":$it," }.orEmpty()
        val fullIsbUncertainty = fullInterSignalBiasUncertaintyNanos?.let { "\"fullInterSignalBiasUncertaintyNanos\":$it," }.orEmpty()
        val satelliteIsb = satelliteInterSignalBiasNanos?.let { "\"satelliteInterSignalBiasNanos\":$it," }.orEmpty()
        return row(
            sequence,
            "GNSS_RAW_MEASUREMENT",
            """{$event"constellationType":$constellation,"svid":$svid,"state":$state,"receivedSvTimeNanos":$receivedSvTimeNanos,"receivedSvTimeUncertaintyNanos":$uncertaintyNanos,"timeOffsetNanos":$timeOffsetNanos,$code$fullIsb$fullIsbUncertainty$satelliteIsb$frequency}"""
        )
    }

    @Test
    fun joinsByExactEventKeyAndDerivesGpsL1CaPseudorange() {
        val rows = listOf(
            measurement(sequence = 2, eventNs = 1_000_000_000L),
            clock(eventNs = 1_000_000_000L, discontinuity = 7)
        )

        val summary = adapter.summarize(rows)

        assertEquals(1, summary.rawMeasurementCount)
        assertEquals(1, summary.matchedClockCount)
        assertEquals(1, summary.derivedCount)
        assertEquals(0, summary.abstainedCount)
        assertEquals(1, summary.latestDerived.size)
        assertEquals(23_983_396.64, summary.latestDerived.single().pseudorangeMeters!!, 0.02)
        assertEquals("GPS:L1:C", summary.latestDerived.single().signalIdentityKey)
        assertEquals(2L, summary.latestDerived.single().rawSequenceNumber)
    }

    @Test
    fun appliesFullInterSignalBiasFromPersistedRawMeasurement() {
        val summary = adapter.summarize(
            listOf(
                clock(eventNs = 1_000_000_000L),
                measurement(
                    sequence = 2,
                    eventNs = 1_000_000_000L,
                    fullInterSignalBiasNanos = 100.0,
                    fullInterSignalBiasUncertaintyNanos = 2.0
                )
            )
        )
        val sample = summary.latestDerived.single()

        assertEquals(1, summary.derivedCount)
        assertEquals(1, summary.fullInterSignalBiasCorrectedCount)
        assertEquals(0, summary.fullInterSignalBiasUnavailableCount)
        assertTrue(sample.fullInterSignalBiasApplied)
        assertEquals(29.9792458, sample.fullInterSignalBiasCorrectionMeters!!, 1e-9)
        assertEquals(0.599584916, sample.fullInterSignalBiasUncertaintyMeters!!, 1e-9)
        assertEquals(23_983_366.6607542, sample.pseudorangeMeters!!, 1e-5)
    }

    @Test
    fun doesNotTreatSatelliteOnlyInterSignalBiasAsFullCorrection() {
        val summary = adapter.summarize(
            listOf(
                clock(eventNs = 1_000_000_000L),
                measurement(
                    sequence = 2,
                    eventNs = 1_000_000_000L,
                    satelliteInterSignalBiasNanos = 100.0
                )
            )
        )
        val sample = summary.latestDerived.single()

        assertFalse(sample.fullInterSignalBiasApplied)
        assertEquals(0, summary.fullInterSignalBiasCorrectedCount)
        assertEquals(1, summary.fullInterSignalBiasUnavailableCount)
        assertNull(sample.fullInterSignalBiasCorrectionMeters)
    }

    @Test
    fun doesNotJoinByRowAdjacencyOrMonotonicTimestampWhenEventKeyIsMissing() {
        val rows = listOf(
            clock(eventNs = 1_000_000_000L),
            measurement(sequence = 2, eventNs = null).copy(monotonicTimestampNs = 1_000_000L)
        )

        val summary = adapter.summarize(rows)

        assertEquals(0, summary.matchedClockCount)
        assertEquals(0, summary.derivedCount)
        assertEquals(
            GpsRawAdapterAbstentionReason.MISSING_EVENT_TIMESTAMP,
            summary.latestAbstentions.single().adapterAbstentionReason
        )
    }

    @Test
    fun rejectsFloatingPointEventKeysThatCannotProveExactNanosecondIdentity() {
        val rows = listOf(
            clock(eventNs = 1_000_000_000L),
            row(
                2,
                "GNSS_RAW_MEASUREMENT",
                """{"eventElapsedRealtimeNanos":1000000000.0,"constellationType":1,"svid":3}"""
            )
        )

        val summary = adapter.summarize(rows)

        assertEquals(
            GpsRawAdapterAbstentionReason.INVALID_EVENT_TIMESTAMP,
            summary.latestAbstentions.single().adapterAbstentionReason
        )
    }
    @Test
    fun abstainsWhenNoClockRowMatchesTheExactEventKey() {
        val summary = adapter.summarize(
            listOf(measurement(sequence = 2, eventNs = 2_000_000_000L), clock(eventNs = 1_000_000_000L))
        )

        assertEquals(0, summary.matchedClockCount)
        assertEquals(
            GpsRawAdapterAbstentionReason.MISSING_CLOCK_EVENT,
            summary.latestAbstentions.single().adapterAbstentionReason
        )
    }

    @Test
    fun abstainsWhenClockEventKeyIsDuplicated() {
        val rows = listOf(
            clock(eventNs = 1_000_000_000L),
            clock(eventNs = 1_000_000_000L, timeNanos = 101_000_000_000L),
            measurement(sequence = 3, eventNs = 1_000_000_000L)
        )

        val summary = adapter.summarize(rows)

        assertEquals(0, summary.derivedCount)
        assertEquals(
            GpsRawAdapterAbstentionReason.AMBIGUOUS_CLOCK_EVENT,
            summary.latestAbstentions.single().adapterAbstentionReason
        )
    }

    @Test
    fun anchorsFullBiasToFirstClockEventWithinContinuousDiscontinuitySegment() {
        val initialFullBiasNanos =
            -2_000L * GpsPseudorangeDeriver.GPS_WEEK_NANOS - 100_000_000_000L
        val rows = listOf(
            clock(
                eventNs = 1_000_000_000L,
                timeNanos = 100_000_000_000L,
                fullBiasNanos = initialFullBiasNanos,
                discontinuity = 7
            ),
            measurement(
                sequence = 2,
                eventNs = 1_000_000_000L,
                receivedSvTimeNanos = 199_920_000_000L
            ),
            clock(
                eventNs = 2_000_000_000L,
                timeNanos = 101_000_000_000L,
                fullBiasNanos = initialFullBiasNanos + 100L,
                discontinuity = 7
            ),
            measurement(
                sequence = 4,
                eventNs = 2_000_000_000L,
                receivedSvTimeNanos = 200_920_000_000L
            )
        )

        val summary = adapter.summarize(rows)

        assertEquals(2, summary.derivedCount)
        val firstRange = summary.latestDerived.single { it.eventElapsedRealtimeNanos == 1_000_000_000L }
            .pseudorangeMeters!!
        val secondRange = summary.latestDerived.single { it.eventElapsedRealtimeNanos == 2_000_000_000L }
            .pseudorangeMeters!!
        assertEquals(firstRange, secondRange, 0.02)
    }

    @Test
    fun usesCurrentBiasNanosWithinTheAnchoredFullBiasSegment() {
        val initialFullBiasNanos =
            -2_000L * GpsPseudorangeDeriver.GPS_WEEK_NANOS - 100_000_000_000L
        val rows = listOf(
            clock(
                eventNs = 1_000_000_000L,
                timeNanos = 100_000_000_000L,
                fullBiasNanos = initialFullBiasNanos,
                biasNanos = 0.0,
                discontinuity = 7
            ),
            measurement(
                sequence = 2,
                eventNs = 1_000_000_000L,
                receivedSvTimeNanos = 199_920_000_000L
            ),
            clock(
                eventNs = 2_000_000_000L,
                timeNanos = 101_000_000_000L,
                fullBiasNanos = initialFullBiasNanos + 100L,
                biasNanos = 0.5,
                discontinuity = 7
            ),
            measurement(
                sequence = 4,
                eventNs = 2_000_000_000L,
                receivedSvTimeNanos = 200_920_000_000L
            )
        )

        val summary = adapter.summarize(rows)

        assertEquals(2, summary.derivedCount)
        val firstRange = summary.latestDerived.single { it.eventElapsedRealtimeNanos == 1_000_000_000L }
            .pseudorangeMeters!!
        val secondRange = summary.latestDerived.single { it.eventElapsedRealtimeNanos == 2_000_000_000L }
            .pseudorangeMeters!!
        assertEquals(-0.149896229, secondRange - firstRange, 1e-5)
    }

    @Test
    fun resetsFullBiasAnchorAtHardwareClockDiscontinuity() {
        val firstSegmentFullBias =
            -2_000L * GpsPseudorangeDeriver.GPS_WEEK_NANOS - 100_000_000_000L
        val secondSegmentFullBias = firstSegmentFullBias + 10_000L
        val rows = listOf(
            clock(
                eventNs = 1_000_000_000L,
                timeNanos = 100_000_000_000L,
                fullBiasNanos = firstSegmentFullBias,
                discontinuity = 7
            ),
            measurement(
                sequence = 2,
                eventNs = 1_000_000_000L,
                receivedSvTimeNanos = 199_920_000_000L
            ),
            clock(
                eventNs = 2_000_000_000L,
                timeNanos = 10_000_000_000L,
                fullBiasNanos = secondSegmentFullBias,
                discontinuity = 8
            ),
            measurement(
                sequence = 4,
                eventNs = 2_000_000_000L,
                receivedSvTimeNanos = 109_919_990_000L
            ),
            clock(
                eventNs = 3_000_000_000L,
                timeNanos = 11_000_000_000L,
                fullBiasNanos = secondSegmentFullBias + 100L,
                discontinuity = 8
            ),
            measurement(
                sequence = 6,
                eventNs = 3_000_000_000L,
                receivedSvTimeNanos = 110_919_990_000L
            )
        )

        val summary = adapter.summarize(rows)

        assertEquals(2, summary.derivedCount)
        assertEquals(1, summary.clockDiscontinuityCount)
        assertEquals(
            GpsPseudorangeAbstentionReason.CLOCK_DISCONTINUITY,
            summary.latestAbstentions.single().deriverAbstentionReason
        )
        val firstRangeInSecondSegment = summary.latestDerived
            .single { it.eventElapsedRealtimeNanos == 3_000_000_000L }
            .pseudorangeMeters!!
        assertEquals(23_983_396.64, firstRangeInSecondSegment, 0.02)
    }

    @Test
    fun discontinuityIsDetectedUsingEventTimeOrderNotInputListOrder() {
        val firstClock = clock(eventNs = 1_000_000_000L, discontinuity = 7).copy(sequenceNumber = 10)
        val secondClock = clock(eventNs = 2_000_000_000L, discontinuity = 8).copy(sequenceNumber = 20)
        val firstMeasurement = measurement(sequence = 11, eventNs = 1_000_000_000L)
        val secondMeasurement = measurement(sequence = 21, eventNs = 2_000_000_000L, svid = 4)

        val summary = adapter.summarize(listOf(secondMeasurement, secondClock, firstMeasurement, firstClock))

        assertEquals(1, summary.derivedCount)
        assertEquals(1, summary.clockDiscontinuityCount)
        assertEquals(
            GpsPseudorangeAbstentionReason.CLOCK_DISCONTINUITY,
            summary.latestAbstentions.single().deriverAbstentionReason
        )
        assertEquals(11L, summary.latestDerived.single().rawSequenceNumber)
    }

    @Test
    fun malformedClockAndMeasurementPayloadsAbstainWithoutThrowing() {
        val badClock = row(1, "GNSS_CLOCK", """{"eventElapsedRealtimeNanos":1000000000,"hardwareClockDiscontinuityCount":7}""")
        val rawForBadClock = measurement(sequence = 2, eventNs = 1_000_000_000L)
        val validClock = clock(eventNs = 2_000_000_000L)
        val badMeasurement = row(4, "GNSS_RAW_MEASUREMENT", """{"eventElapsedRealtimeNanos":2000000000,"constellationType":1,"svid":3,"receivedSvTimeNanos":99920000000}""")

        val summary = adapter.summarize(listOf(badClock, rawForBadClock, validClock, badMeasurement))

        assertEquals(0, summary.derivedCount)
        assertEquals(
            GpsRawAdapterAbstentionReason.INVALID_MEASUREMENT_PAYLOAD,
            summary.latestAbstentions.first { it.rawSequenceNumber == 4L }.adapterAbstentionReason
        )
        assertEquals(
            GpsRawAdapterAbstentionReason.INVALID_CLOCK_PAYLOAD,
            summary.latestAbstentions.first { it.rawSequenceNumber == 2L }.adapterAbstentionReason
        )
    }

    @Test
    fun nullOptionalSignalFieldsReachTheExistingDeriverAndRemainFailClosed() {
        val summary = adapter.summarize(
            listOf(
                clock(eventNs = 1_000_000_000L),
                measurement(
                    sequence = 2,
                    eventNs = 1_000_000_000L,
                    codeType = null,
                    carrierFrequencyHz = null
                )
            )
        )

        assertEquals(0, summary.derivedCount)
        assertEquals(
            GpsPseudorangeAbstentionReason.MISSING_CODE_TYPE,
            summary.latestAbstentions.single().deriverAbstentionReason
        )
        assertNull(summary.latestAbstentions.single().pseudorangeMeters)
    }

    @Test
    fun unsupportedConstellationAndCodeRemainVisibleAsDeriverAbstentions() {
        val rows = listOf(
            clock(eventNs = 1_000_000_000L),
            measurement(sequence = 2, eventNs = 1_000_000_000L, constellation = 6),
            clock(eventNs = 2_000_000_000L),
            measurement(sequence = 4, eventNs = 2_000_000_000L, codeType = "Q")
        )

        val summary = adapter.summarize(rows)

        assertEquals(0, summary.derivedCount)
        assertEquals(2, summary.abstainedCount)
        assertEquals(2, summary.abstentionReasonCounts.sumOf { it.count })
        assertTrue(summary.latestAbstentions.any {
            it.deriverAbstentionReason == GpsPseudorangeAbstentionReason.UNSUPPORTED_CONSTELLATION
        })
        assertTrue(summary.latestAbstentions.any {
            it.deriverAbstentionReason == GpsPseudorangeAbstentionReason.UNSUPPORTED_CODE_TYPE
        })
    }

    @Test
    fun latestDerivedSamplesAreOrderedByEventTimeRatherThanIngressSequence() {
        val latestOnly = GpsRawObservationAdapter(latestSampleLimit = 1)
        val rows = listOf(
            clock(eventNs = 1_000_000_000L).copy(sequenceNumber = 1),
            measurement(sequence = 20, eventNs = 1_000_000_000L, svid = 3),
            clock(eventNs = 2_000_000_000L).copy(sequenceNumber = 2),
            measurement(sequence = 11, eventNs = 2_000_000_000L, svid = 4)
        )

        val summary = latestOnly.summarize(rows)

        assertEquals(2, summary.derivedCount)
        assertEquals(11L, summary.latestDerived.single().rawSequenceNumber)
        assertEquals(4, summary.latestDerived.single().svid)
    }
    @Test
    fun rejectsFractionalReceivedSvTimeUncertaintyBecauseAndroidFieldIsIntegralNanoseconds() {
        val rows = listOf(
            clock(eventNs = 1_000_000_000L),
            measurement(
                sequence = 2,
                eventNs = 1_000_000_000L,
                uncertaintyNanos = 10.5
            )
        )

        val summary = adapter.summarize(rows)

        assertEquals(0, summary.derivedCount)
        assertEquals(
            GpsRawAdapterAbstentionReason.INVALID_MEASUREMENT_PAYLOAD,
            summary.latestAbstentions.single().adapterAbstentionReason
        )
    }

    @Test
    fun summaryDoesNotMutateInputRows() {
        val rows = listOf(
            measurement(sequence = 2, eventNs = 1_000_000_000L),
            clock(eventNs = 1_000_000_000L)
        )
        val before = rows.map { it.sequenceNumber to it.rawPayloadJson }

        adapter.summarize(rows)

        assertEquals(before, rows.map { it.sequenceNumber to it.rawPayloadJson })
    }
}
