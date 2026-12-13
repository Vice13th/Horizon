package horizon.observatory.analysis.fusion

import horizon.observatory.storage.entity.ObservationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionAnalysisEngineTest {
    private fun row(
        sequence: Long,
        type: String,
        source: String,
        technology: String = source,
        payload: String,
        monotonicNs: Long? = sequence * 1_000_000_000L,
        timestampDomain: String = "ANDROID_ELAPSED_REALTIME_NANOS",
        evidenceStatus: String = "MEASURED"
    ) = ObservationEntity(
        observationId = sequence,
        sessionId = "fusion-test",
        sequenceNumber = sequence,
        timestampUtcMs = sequence * 1_000L,
        monotonicTimestampNs = monotonicNs,
        ingestionMonotonicTimestampNs = monotonicNs,
        timestampDomain = timestampDomain,
        source = source,
        technology = technology,
        type = type,
        provider = "TEST",
        rawPayloadJson = payload,
        evidenceStatus = evidenceStatus
    )

    @Test
    fun emptyInputProducesExplicitEmptySnapshot() {
        val result = FusionAnalysisEngine().analyze(emptyList(), nowMonotonicNs = 100_000_000_000L)
        assertTrue(result.features.isEmpty())
        assertTrue(result.temporalAssociations.isEmpty())
        assertTrue(result.outlierCandidates.isEmpty())
        assertTrue(result.findings.isEmpty())
        assertEquals(TemporalAlignmentDiagnostics(), result.temporalAlignmentDiagnostics)
        assertEquals(
            FusionSnapshotTelemetry(
                inputObservationCount = 0,
                observationsWithNumericFeatures = 0,
                numericFeatureObservationCoverage = null,
                freshFeatureCount = 0,
                staleFeatureCount = 0,
                timeUnknownFeatureCount = 0,
                notAssessableFeatureCount = 0
            ),
            result.telemetry
        )
    }

    @Test
    fun snapshotTelemetryReportsNumericObservationCoverageAndFeatureFreshness() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", "GNSS", payload = """{"cn0DbHz":35.5}""", monotonicNs = 198_000_000_000L),
            row(2, "CELLULAR_INFO", "CELLULAR", payload = """{"rsrp":-90}""", monotonicNs = 1_000_000_000L),
            row(
                3,
                "GNSS_RAW_MEASUREMENT",
                "GNSS",
                payload = """{"cn0DbHz":30.0}""",
                monotonicNs = 197_000_000_000L,
                timestampDomain = "UNKNOWN"
            ),
            row(4, "SYSTEM_EVENT", "SYSTEM", payload = """{"event":"OTHER"}""")
        )

        val telemetry = FusionAnalysisEngine().analyze(rows, nowMonotonicNs = 200_000_000_000L).telemetry

        assertEquals(4, telemetry.inputObservationCount)
        assertEquals(3, telemetry.observationsWithNumericFeatures)
        assertEquals(0.75, telemetry.numericFeatureObservationCoverage!!, 0.0)
        assertEquals(1, telemetry.freshFeatureCount)
        assertEquals(1, telemetry.staleFeatureCount)
        assertEquals(1, telemetry.timeUnknownFeatureCount)
        assertEquals(0, telemetry.notAssessableFeatureCount)
    }

    @Test
    fun sbasVisibilityIsReportedWithoutClaimingCorrectionsWereApplied() {
        val status = row(
            sequence = 8,
            type = "GNSS_STATUS",
            source = "GNSS",
            technology = "GNSS",
            payload = """{"satellites":[
                {"svid":120,"constellationType":2,"usedInFix":true},
                {"svid":121,"constellationType":2,"usedInFix":false},
                {"svid":18,"constellationType":1,"usedInFix":true}
            ]}"""
        )
        val result = FusionAnalysisEngine().analyze(listOf(status), nowMonotonicNs = 9_000_000_000L)
        val finding = result.findings.single { it.code == "SBAS_VISIBILITY_OBSERVED" }
        assertTrue(finding.message.contains("2 SBAS satellite(s) visible"))
        assertTrue(finding.message.contains("1 marked used in the platform fix"))
        assertFalse(finding.limitations.isEmpty())
        assertTrue(finding.limitations.any { it.contains("does not prove SBAS correction") })
    }

    @Test
    fun unreliableSensorAccuracyIsExcludedFromNumericFeaturesButRawRowsRemainAvailable() {
        val unreliable = row(
            sequence = 1,
            type = "SENSOR_ACCEL",
            source = "SENSOR",
            technology = "SENSOR",
            payload = """{"sensorType":1,"accuracy":0,"values":[1.0,2.0,3.0]}"""
        )
        val low = row(
            sequence = 2,
            type = "SENSOR_ACCEL",
            source = "SENSOR",
            technology = "SENSOR",
            payload = """{"sensorType":1,"accuracy":1,"values":[4.0,5.0,6.0]}"""
        )
        val medium = row(
            sequence = 3,
            type = "SENSOR_ACCEL",
            source = "SENSOR",
            technology = "SENSOR",
            payload = """{"sensorType":1,"accuracy":2,"values":[7.0,8.0,9.0]}"""
        )
        val high = row(
            sequence = 4,
            type = "SENSOR_ACCEL",
            source = "SENSOR",
            technology = "SENSOR",
            payload = """{"sensorType":1,"accuracy":3,"values":[10.0,11.0,12.0]}"""
        )
        val missingAccuracy = row(
            sequence = 5,
            type = "SENSOR_ACCEL",
            source = "SENSOR",
            technology = "SENSOR",
            payload = """{"sensorType":1,"values":[13.0,14.0,15.0]}"""
        )
        val rawPayloadBefore = unreliable.rawPayloadJson

        val result = FusionAnalysisEngine().analyze(
            listOf(unreliable, low, medium, high, missingAccuracy),
            nowMonotonicNs = 10_000_000_000L
        )

        assertFalse(result.features.any { it.observationId == unreliable.observationId })
        assertEquals(setOf(2L, 3L, 4L, 5L), result.features.map { it.observationId }.toSet())
        val finding = result.findings.single { it.code == "SENSOR_ACCURACY_UNRELIABLE" }
        assertEquals(listOf(1L), finding.observationIds)
        assertTrue(finding.message.contains("1 sensor observation"))
        assertTrue(finding.limitations.any { it.contains("Raw sensor observations remain persisted") })
        assertEquals(rawPayloadBefore, unreliable.rawPayloadJson)
    }

    @Test
    fun numericFeatureExtractionPreservesUnitsAndRawObservationIdentity() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", "GNSS", "GNSS", "{\"cn0DbHz\":35.5}")
        )
        val result = FusionAnalysisEngine().analyze(rows, nowMonotonicNs = 2_000_000_000L)
        val feature = result.features.single { it.featureId == "gnss.cn0_db_hz" }
        assertEquals(35.5, feature.value, 0.0)
        assertEquals("dB-Hz", feature.unit)
        assertEquals(1L, feature.observationId)
        assertEquals("MEASURED", feature.evidenceStatus)
    }

    @Test
    fun pseudorangeRateUsesAndroidRawMeasurementJsonKey() {
        val rows = listOf(
            row(
                1,
                "GNSS_RAW_MEASUREMENT",
                "GNSS",
                payload = "{\"pseudorangeRateMetersPerSecond\":-123.5,\"pseudorangeRateUncertaintyMetersPerSecond\":0.2}"
            )
        )

        val result = FusionAnalysisEngine().analyze(rows, nowMonotonicNs = 2_000_000_000L)
        val feature = result.features.single { it.featureId == "gnss.pseudorange_rate_mps" }

        assertEquals(-123.5, feature.value, 0.0)
        assertEquals("m/s", feature.unit)
        assertEquals(1L, feature.observationId)
    }

    @Test
    fun assistanceRequestIsAuditedButNeverTreatedAsVerifiedAssistance() {
        val request = row(
            sequence = 2,
            type = "SYSTEM_EVENT",
            source = "SYSTEM",
            technology = "SYSTEM",
            payload = """{"event":"GNSS_ASSISTANCE_COMMAND_REQUEST","details":{"command":"force_psds_injection","status":"REQUEST_ATTEMPTED_UNVERIFIED","providerReturnValue":true,"outcomeVerified":false,"attemptedAtUtcMs":2000,"detail":"request test"}}""",
        )

        val snapshot = FusionAnalysisEngine().analyze(listOf(request), nowMonotonicNs = 3_000_000_000L)
        assertEquals(
            "Expected assistance event to be extracted; findings=${snapshot.findings.map { it.code }} features=${snapshot.features.size}",
            1,
            snapshot.assistanceRequests.size
        )
        val event = snapshot.assistanceRequests.first()

        assertEquals("force_psds_injection", event.command)
        assertEquals("REQUEST_ATTEMPTED_UNVERIFIED", event.status)
        assertEquals(true, event.providerReturnValue)
        assertFalse(event.outcomeVerified)
        assertTrue(snapshot.findings.any { it.code == "GNSS_ASSISTANCE_COMMAND_UNVERIFIED" })
    }

    @Test
    fun incomparableTimestampDomainsNeverCreateTemporalAssociation() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", "GNSS", payload = "{\"cn0DbHz\":35.5}", monotonicNs = 10_000_000_000L),
            row(2, "CELLULAR_INFO", "CELLULAR", payload = "{\"rsrp\":-90}", monotonicNs = 10_001_000_000L, timestampDomain = "UNKNOWN")
        )
        val result = FusionAnalysisEngine().analyze(rows, nowMonotonicNs = 11_000_000_000L)
        assertTrue(result.temporalAssociations.isEmpty())
        assertTrue(result.findings.any { it.code == "TIME_NOT_COMPARABLE" })
    }

    @Test
    fun temporalAlignmentDiagnosticsCountEachExclusionReason() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", "GNSS", payload = """{"cn0DbHz":35.5}""", monotonicNs = 99_000_000_000L),
            row(2, "CELLULAR_INFO", "CELLULAR", payload = """{"rsrp":-90}""", monotonicNs = 99_100_000_000L),
            row(3, "SENSOR_ACCEL", "SENSOR", payload = """{"values":[1,2,3]}""", monotonicNs = null),
            row(
                4,
                "WIFI_SCAN_RESULT",
                "WIFI",
                payload = """{"rssiDbm":-60}""",
                monotonicNs = 98_000_000_000L,
                timestampDomain = "UTC"
            ),
            row(5, "BLE_SCAN_RESULT", "BLE", payload = """{"rssiDbm":-65}""", monotonicNs = 101_000_000_000L),
            row(6, "CELLULAR_INFO", "CELLULAR", payload = """{"rsrp":-91}""", monotonicNs = 1_000_000_000L),
            row(
                7,
                "WIFI_SCAN_RESULT",
                "WIFI",
                payload = """{"rssiDbm":-61}""",
                monotonicNs = 99_200_000_000L,
                evidenceStatus = "UNVERIFIED"
            )
        )

        val result = FusionAnalysisEngine().analyze(rows, nowMonotonicNs = 100_000_000_000L)

        assertEquals(
            TemporalAlignmentDiagnostics(
                timestampMissingRows = 1,
                domainMismatchRows = 1,
                unusableEvidenceRows = 1,
                futureTimestampRows = 1,
                staleSourceRows = 1
            ),
            result.temporalAlignmentDiagnostics
        )
        assertEquals(1, result.temporalAssociations.size)
        assertTrue(result.findings.any { it.code == "TIME_NOT_COMPARABLE" })
        assertTrue(result.findings.any { it.code == "TEMPORAL_ALIGNMENT_EXCLUSIONS" })
    }

    @Test
    fun outOfWindowPairsAreCountedWithoutChangingAssociationEligibility() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", "GNSS", payload = """{"cn0DbHz":35.5}""", monotonicNs = 20_000_000_000L),
            row(2, "CELLULAR_INFO", "CELLULAR", payload = """{"rsrp":-90}""", monotonicNs = 21_000_000_000L)
        )

        val result = FusionAnalysisEngine(associationToleranceNs = 500_000_000L)
            .analyze(rows, nowMonotonicNs = 21_100_000_000L)

        assertTrue(result.temporalAssociations.isEmpty())
        assertEquals(1L, result.temporalAlignmentDiagnostics.outOfWindowPairs)
        assertEquals(0L, result.temporalAlignmentDiagnostics.truncatedResultPairs)
    }

    @Test
    fun robustOutlierRequiresEnoughSamplesAndNonZeroMad() {
        val values = listOf(30.0, 31.0, 30.5, 29.5, 31.0, 80.0)
        val rows = values.mapIndexed { index, value ->
            row(
                index + 1L,
                "GNSS_RAW_MEASUREMENT",
                "GNSS",
                payload = "{\"cn0DbHz\":$value}",
                monotonicNs = (index + 1L) * 1_000_000_000L
            )
        }
        val result = FusionAnalysisEngine().analyze(rows, nowMonotonicNs = 10_000_000_000L)
        assertEquals(1, result.outlierCandidates.count { it.featureId == "gnss.cn0_db_hz" })
        assertEquals(6, result.outlierCandidates.single().sampleCount)
        assertTrue(result.outlierCandidates.single().robustZScore > 3.5)
    }

    @Test
    fun missingNumericFieldsAreNotConvertedToZero() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", "GNSS", payload = "{\"cn0DbHz\":null}")
        )
        val result = FusionAnalysisEngine().analyze(rows, nowMonotonicNs = 2_000_000_000L)
        assertFalse(result.features.any { it.featureId == "gnss.cn0_db_hz" })
        assertTrue(result.findings.any { it.code == "INSUFFICIENT_EVIDENCE" })
    }

    @Test
    fun nearbyComparableEventsProduceTemporalAssociationWithoutCausalClaim() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", "GNSS", payload = "{\"cn0DbHz\":35.5}", monotonicNs = 10_000_000_000L),
            row(2, "CELLULAR_INFO", "CELLULAR", payload = "{\"rsrp\":-90}", monotonicNs = 10_100_000_000L)
        )
        val result = FusionAnalysisEngine(associationToleranceNs = 500_000_000L)
            .analyze(rows, nowMonotonicNs = 11_000_000_000L)
        assertEquals(1, result.temporalAssociations.size)
        assertEquals("TEMPORAL_OVERLAP", result.temporalAssociations.single().kind)
        assertFalse(result.temporalAssociations.single().description.contains("causes", ignoreCase = true))
    }

    @Test
    fun staleMeasurementsAreDisplayedButExcludedFromTemporalAssociation() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", "GNSS", payload = "{\"cn0DbHz\":35.5}", monotonicNs = 1_000_000_000L),
            row(2, "WIFI_SCAN_RESULT", "WIFI", payload = "{\"rssiDbm\":-60}", monotonicNs = 1_100_000_000L)
        )
        val result = FusionAnalysisEngine(associationToleranceNs = 500_000_000L)
            .analyze(rows, nowMonotonicNs = 200_000_000_000L)
        assertTrue(result.temporalAssociations.isEmpty())
        assertTrue(result.features.all { it.freshness == FusionFreshness.STALE })
    }

    @Test
    fun unverifiedWifiResultsDoNotContributeToTemporalAssociations() {
        val rows = listOf(
            row(1, "GNSS_RAW_MEASUREMENT", "GNSS", payload = "{\"cn0DbHz\":35.5}", monotonicNs = 10_000_000_000L),
            row(2, "WIFI_SCAN_RESULT", "WIFI", payload = "{\"rssiDbm\":-60}", monotonicNs = 10_100_000_000L, evidenceStatus = "UNVERIFIED")
        )
        val result = FusionAnalysisEngine(associationToleranceNs = 500_000_000L)
            .analyze(rows, nowMonotonicNs = 11_000_000_000L)
        assertTrue(result.temporalAssociations.isEmpty())
    }

    @Test
    fun denseAssociationOutputIsCappedAndReportsOmittedCount() {
        val gnss = (1L..60L).map { sequence ->
            row(sequence, "GNSS_RAW_MEASUREMENT", "GNSS", payload = "{\"cn0DbHz\":35.5}", monotonicNs = 10_000_000_000L)
        }
        val cellular = (61L..120L).map { sequence ->
            row(sequence, "CELLULAR_INFO", "CELLULAR", payload = "{\"rsrp\":-90}", monotonicNs = 10_000_000_000L)
        }
        val result = FusionAnalysisEngine(associationToleranceNs = 500_000_000L)
            .analyze(gnss + cellular, nowMonotonicNs = 11_000_000_000L)
        assertEquals(500, result.temporalAssociations.size)
        assertEquals(3_100, result.truncatedAssociationsCount)
        assertEquals(3_100L, result.temporalAlignmentDiagnostics.truncatedResultPairs)
        assertTrue(result.findings.any { it.code == "ASSOCIATION_RESULT_CAPPED" })
    }
}
