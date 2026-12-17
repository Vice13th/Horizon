package horizon.observatory.analysis

import horizon.observatory.storage.entity.ObservationEntity
import horizon.observatory.domain.model.TimestampDomain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionAnalysisEngineTest {
    private fun row(
        sequence: Long,
        type: String,
        technology: String = "UNKNOWN",
        payload: String
    ) = ObservationEntity(
        sessionId = "test",
        sequenceNumber = sequence,
        timestampUtcMs = sequence * 1000,
        monotonicTimestampNs = sequence * 1_000_000,
        ingestionMonotonicTimestampNs = sequence * 1_000_000,
        source = when {
            type.startsWith("GNSS") -> "GNSS"
            type == "CELLULAR_INFO" -> "CELLULAR"
            else -> "SYSTEM"
        },
        technology = technology,
        type = type,
        provider = "TEST",
        rawPayloadJson = payload
    )

    @Test
    fun exactConstantAgcIsReportedWithoutInventingVariation() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", payload = "{\"cn0DbHz\":31.0,\"automaticGainControlLevelDb\":-6.5}"),
            row(2, "GNSS_RAW_MEASUREMENT", payload = "{\"cn0DbHz\":32.0,\"automaticGainControlLevelDb\":-6.5}"),
            row(3, "GNSS_NAVIGATION_MESSAGE", payload = "{\"svid\":5,\"dataLength\":40}"),
            row(4, "GNSS_STATUS", payload = "{\"satelliteCount\":3,\"satellites\":[{\"constellationType\":1,\"svid\":5},{\"constellationType\":3,\"svid\":24},{\"constellationType\":5,\"svid\":29}]}"),
        )

        val a = SessionAnalysisEngine().analyze(rows)
        assertEquals("EXACTLY_CONSTANT", a.agcState)
        assertEquals("LEGACY_MEASUREMENT", a.agcSource)
        assertEquals(2, a.agcSampleCount)
        assertEquals(0.0, a.agcSpreadDb!!, 0.0)
        assertEquals(1, a.navigationMessageCount)
        assertEquals(3, a.distinctSatelliteCount)
        assertEquals(1, a.multiSatelliteEpochs)
    }

    @Test
    fun summaryCountsAndAveragesAreScopedToTheProvidedObservationWindow() {
        val rows = listOf(
            row(100, "GNSS_RAW_MEASUREMENT", payload = "{\"cn0DbHz\":30.0}"),
            row(101, "GNSS_RAW_MEASUREMENT", payload = "{\"cn0DbHz\":40.0}"),
            row(102, "CELLULAR_INFO", "LTE", "{\"registered\":true,\"rsrp\":-95}")
        )

        val analysis = SessionAnalysisEngine().analyze(rows)

        assertEquals(3, analysis.observationCount)
        assertEquals(2, analysis.gnssRawCount)
        assertEquals(1, analysis.cellularCount)
        assertEquals(35.0, analysis.averageCn0DbHz!!, 0.0)
    }

    @Test
    fun sessionAnalysisPublishesDerivedGpsPseudorangeFromExactClockEventJoin() {
        val rows = listOf(
            row(
                1,
                "GNSS_CLOCK",
                payload = """{"eventElapsedRealtimeNanos":1000000000,"timeNanos":100000000000,"fullBiasNanos":-1209600000000000000,"biasNanos":0.0,"hardwareClockDiscontinuityCount":7}"""
            ),
            row(
                2,
                "GNSS_RAW_MEASUREMENT",
                payload = """{"eventElapsedRealtimeNanos":1000000000,"constellationType":1,"svid":3,"state":9,"receivedSvTimeNanos":99920000000,"receivedSvTimeUncertaintyNanos":10,"timeOffsetNanos":0.0,"codeType":"C","carrierFrequencyHz":1575420000.0}"""
            )
        )

        val analysis = SessionAnalysisEngine().analyze(rows)

        assertEquals(2, analysis.observationCount)
        assertEquals(1, analysis.gpsPseudorange.rawMeasurementCount)
        assertEquals(1, analysis.gpsPseudorange.matchedClockCount)
        assertEquals(1, analysis.gpsPseudorange.derivedCount)
        assertEquals(23_983_396.64, analysis.gpsPseudorange.latestDerived.single().pseudorangeMeters!!, 0.02)
    }
    @Test
    fun sourceClockRegressionDoesNotBecomeAnIngressClockViolationAndTimelineUsesUtc() {
        val rows = listOf(
            row(1, "GNSS_STATUS", payload = "{}").copy(
                timestampUtcMs = 1_000,
                monotonicTimestampNs = 200,
                ingestionMonotonicTimestampNs = 100,
                timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS.name
            ),
            row(2, "GNSS_RAW_MEASUREMENT", payload = "{}").copy(
                timestampUtcMs = 2_000,
                monotonicTimestampNs = 100,
                ingestionMonotonicTimestampNs = 200,
                timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS.name
            )
        )

        val engine = SessionAnalysisEngine()
        val analysis = engine.analyze(rows)

        assertEquals(1, analysis.sourceTimestampRegressions)
        assertEquals(0, analysis.ingestionTimestampRegressions)
        assertEquals(listOf(1L, 2L), engine.timeline(rows).map { it.sequence })
    }

    @Test
    fun sourceClockRegressionsIgnoreIncomparableAndUnknownTimestampDomains() {
        val rows = listOf(
            row(1, "GNSS_STATUS", payload = "{}").copy(
                monotonicTimestampNs = 300,
                timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS.name
            ),
            row(2, "GNSS_RAW_MEASUREMENT", payload = "{}").copy(
                monotonicTimestampNs = 100,
                timestampDomain = TimestampDomain.SOURCE_TIMESTAMP.name
            ),
            row(3, "GNSS_STATUS", payload = "{}").copy(
                monotonicTimestampNs = 200,
                timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS.name
            ),
            row(4, "GNSS_STATUS", payload = "{}").copy(monotonicTimestampNs = 50)
        )

        assertEquals(1, SessionAnalysisEngine().analyze(rows).sourceTimestampRegressions)
    }

    @Test
    fun timelineSortsCopyByUtcThenSequenceWithoutMutatingInput() {
        val rows = listOf(
            row(2, "GNSS_RAW_MEASUREMENT", payload = "{}").copy(timestampUtcMs = 2_000),
            row(3, "GNSS_STATUS", payload = "{}").copy(timestampUtcMs = 1_000),
            row(1, "GNSS_STATUS", payload = "{}").copy(timestampUtcMs = 1_000)
        )

        val timeline = SessionAnalysisEngine().timeline(rows)

        assertEquals(listOf(1L, 3L, 2L), timeline.map { it.sequence })
        assertEquals(listOf(2L, 3L, 1L), rows.map { it.sequenceNumber })
    }

    @Test
    fun ingressClockRegressionIsReportedSeparatelyFromSourceTime() {
        val rows = listOf(
            row(1, "GNSS_STATUS", payload = "{}").copy(
                monotonicTimestampNs = 100,
                ingestionMonotonicTimestampNs = 200
            ),
            row(2, "GNSS_RAW_MEASUREMENT", payload = "{}").copy(
                monotonicTimestampNs = 200,
                ingestionMonotonicTimestampNs = 100
            )
        )

        val analysis = SessionAnalysisEngine().analyze(rows)

        assertEquals(0, analysis.sourceTimestampRegressions)
        assertEquals(1, analysis.ingestionTimestampRegressions)
    }

    @Test
    fun servingCellIsPreferredForLiveRsrpAnalysis() {
        val rows = listOf(
            row(1, "CELLULAR_INFO", "LTE", "{\"registered\":false,\"rsrp\":-85,\"acquisitionTrigger\":\"REQUEST_CELL_INFO_UPDATE\"}"),
            row(2, "CELLULAR_INFO", "LTE", "{\"registered\":true,\"rsrp\":-104,\"sourceAgeMs\":120,\"acquisitionTrigger\":\"REQUEST_CELL_INFO_UPDATE\"}"),
            row(3, "CELLULAR_INFO", "LTE", "{\"registered\":true,\"rsrp\":-101,\"sourceAgeMs\":80,\"acquisitionTrigger\":\"TELEPHONY_CALLBACK\"}"),
        )

        val a = SessionAnalysisEngine().analyze(rows)
        assertEquals(-102.5, a.averageRsrpDbm!!, 0.01)
        assertEquals(-101.0, a.latestServingRsrpDbm!!, 0.01)
        assertEquals("LTE", a.latestServingTechnology)
        assertEquals(2, a.freshCellRequestSamples)
        assertEquals(1, a.cellularCallbackSamples)
        assertTrue(a.latestCellAgeMs!! <= 80L)
    }

    @Test
    fun eventLevelAgcPopulatesSummaryWhenLegacyMeasurementAgcIsMissing() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", payload = "{\"cn0DbHz\":36.0,\"automaticGainControlLevelDb\":null}"),
            row(2, "GNSS_CLOCK", payload = "{\"eventElapsedRealtimeNanos\":1000000,\"eventExtras\":{\"agcApi\":\"EVENT_LEVEL\",\"agcEvents\":[{\"levelDb\":11.5,\"constellationType\":1,\"carrierFrequencyHz\":1575420000.0},{\"levelDb\":12.5,\"constellationType\":1,\"carrierFrequencyHz\":1575420000.0}]}}"),
        )

        val a = SessionAnalysisEngine().analyze(rows)
        assertEquals("EVENT_LEVEL", a.agcSource)
        assertEquals(2, a.agcSampleCount)
        assertEquals(11.5, a.agcMinDb!!, 0.0)
        assertEquals(12.5, a.agcMaxDb!!, 0.0)
        assertEquals(1.0, a.agcSpreadDb!!, 0.0)
        assertEquals("VARYING", a.agcState)
    }

    @Test
    fun eventLevelAgcTakesPrecedenceOverLegacyValuesWhenBothExist() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", payload = "{\"automaticGainControlLevelDb\":-60.0}"),
            row(2, "GNSS_RAW_MEASUREMENT", payload = "{\"automaticGainControlLevelDb\":-61.0}"),
            row(3, "GNSS_CLOCK", payload = "{\"eventElapsedRealtimeNanos\":1000000,\"eventExtras\":{\"agcEvents\":[{\"levelDb\":10.0,\"constellationType\":1,\"carrierFrequencyHz\":1575420000.0}]}}"),
        )

        val a = SessionAnalysisEngine().analyze(rows)
        assertEquals("EVENT_LEVEL", a.agcSource)
        assertEquals(1, a.agcSampleCount)
        assertEquals(10.0, a.agcMinDb!!, 0.0)
        assertEquals(10.0, a.agcMaxDb!!, 0.0)
        assertEquals(0.0, a.agcSpreadDb!!, 0.0)
        assertEquals("EXACTLY_CONSTANT", a.agcState)
    }
}
