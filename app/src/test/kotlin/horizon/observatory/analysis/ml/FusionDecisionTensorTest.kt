package horizon.observatory.analysis.ml

import horizon.observatory.analysis.fusion.FusionAnalysisSnapshot
import horizon.observatory.analysis.fusion.FusionFeatureValue
import horizon.observatory.analysis.fusion.FusionFinding
import horizon.observatory.analysis.fusion.FusionFreshness
import horizon.observatory.analysis.fusion.FusionOutlierCandidate
import horizon.observatory.analysis.fusion.FusionSourceSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionDecisionTensorTest {
    private fun feature(
        id: String,
        value: Double,
        evidence: String = "MEASURED",
        freshness: FusionFreshness = FusionFreshness.FRESH
    ) = FusionFeatureValue(
        featureId = id,
        value = value,
        unit = "test-unit",
        source = id.substringBefore('.').uppercase(),
        observationId = 1L,
        sequenceNumber = 1L,
        monotonicTimestampNs = 1L,
        timestampDomain = "ANDROID_ELAPSED_REALTIME_NANOS",
        evidenceStatus = evidence,
        freshness = freshness
    )

    private fun snapshot(
        features: List<FusionFeatureValue> = emptyList(),
        outliers: List<FusionOutlierCandidate> = emptyList(),
        findings: List<FusionFinding> = emptyList()
    ) = FusionAnalysisSnapshot(
        features = features,
        sourceSummaries = listOf(
            FusionSourceSummary("GNSS", 2, features.size, 1L, FusionFreshness.FRESH, "AVAILABLE"),
            FusionSourceSummary("WIFI", 1, 0, 1L, FusionFreshness.STALE, "STALE")
        ),
        temporalAssociations = emptyList(),
        outlierCandidates = outliers,
        findings = findings
    )

    @Test
    fun tensorIsStableBoundedAndTiedToOneWindow() {
        val input = snapshot(
            features = listOf(
                feature("gnss.cn0_db_hz", 30.0),
                feature("gnss.cn0_db_hz", 40.0),
                feature("gnss.pseudorange_rate_mps", 0.0),
                feature("gnss.fix_accuracy_m", 25.0),
                feature("gnss.speed_mps", 10.0),
                feature("wifi.rssi_dbm", -60.0),
                feature("ble.rssi_dbm", -50.0),
                feature("cellular.rsrp_dbm", -90.0)
            )
        )

        val first = FusionDecisionTensor.build(input, "window-42")
        val second = FusionDecisionTensor.build(input, "window-42")

        assertEquals(8, first.values.size)
        assertEquals(first.values, second.values)
        assertEquals(first.missingMask, second.missingMask)
        assertEquals(0L, first.missingMask)
        assertEquals("window-42", first.windowVersion)
        assertEquals(64, first.featureSpecSha256.length)
        assertEquals(8, first.availableChannelCount)
        assertEquals(1, first.freshSourceCount)
        assertEquals(2, first.sourceCount)
        assertEquals(0.5833333f, first.values[0], 0.00001f)
        assertEquals(0.025f, first.values[2], 0.00001f)
        assertEquals(0.5f, first.values[5], 0.00001f)
        assertEquals(first.featureSpecSha256, first.asModelInput().featureSpecSha256)
    }

    @Test
    fun tensorMarksMissingStaleAndUntrustedChannelsWithoutImputingEvidence() {
        val built = FusionDecisionTensor.build(
            snapshot(
                features = listOf(
                    feature("gnss.cn0_db_hz", 45.0, freshness = FusionFreshness.STALE),
                    feature("wifi.rssi_dbm", -50.0, evidence = "UNVERIFIED")
                )
            ),
            "window-sparse"
        )

        assertEquals(1, built.availableChannelCount)
        assertEquals(0f, built.values[0], 0f)
        assertEquals(0f, built.values[5], 0f)
        assertTrue(built.missingMask and 1L != 0L)
        assertTrue(built.missingMask and (1L shl 5) != 0L)
        assertTrue(built.missingMask and (1L shl 7) == 0L)
    }

    @Test
    fun assessmentAbstainsOrRequiresReviewAndNeverClaimsNormalityOrModelAccuracy() {
        val empty = snapshot()
        val emptyTensor = FusionDecisionTensor.build(empty, "empty")
        val abstained = FusionDecisionPolicy.assess(empty, emptyTensor)
        assertEquals(FusionDecisionOutcome.ABSTAINED, abstained.outcome)
        assertFalse(abstained.modelInferencePerformed)
        assertFalse(abstained.correctionApplied)
        assertTrue(abstained.neuralModelStatus.contains("UNAVAILABLE"))

        val evidence = snapshot(
            features = listOf(
                feature("gnss.cn0_db_hz", 35.0),
                feature("gnss.pseudorange_rate_mps", -4.0)
            ),
            outliers = listOf(
                FusionOutlierCandidate("gnss.cn0_db_hz", 9L, 35.0, "dB-Hz", 4.0, 8)
            ),
            findings = listOf(FusionFinding("TEST_WARNING", "WARNING", "Review.")),
        )
        val review = FusionDecisionPolicy.assess(
            evidence,
            FusionDecisionTensor.build(evidence, "window-review")
        )
        assertEquals(FusionDecisionOutcome.REVIEW_REQUIRED, review.outcome)
        assertTrue(review.reasons.contains("ROBUST_DEVIATION_CANDIDATES_PRESENT"))
        assertFalse(review.explanation.contains("normal", ignoreCase = true))
    }

    @Test
    fun noTriggeredRuleIsNotReportedAsNormal() {
        val data = snapshot(
            features = listOf(
                feature("gnss.cn0_db_hz", 35.0),
                feature("gnss.pseudorange_rate_mps", 0.0)
            )
        )
        val result = FusionDecisionPolicy.assess(data, FusionDecisionTensor.build(data, "window-clear"))
        assertEquals(FusionDecisionOutcome.NO_RULE_TRIGGERED, result.outcome)
        assertTrue(result.explanation.contains("not a finding of normality"))
    }

    @Test
    fun decisionAbstainsWhenOnlyOneFreshFeatureIsAvailable() {
        val data = snapshot(features = listOf(feature("gnss.cn0_db_hz", 35.0)))
        val result = FusionDecisionPolicy.assess(data, FusionDecisionTensor.build(data, "window-one-feature"))
        assertEquals(FusionDecisionOutcome.ABSTAINED, result.outcome)
        assertTrue(result.reasons.contains("INSUFFICIENT_FRESH_FEATURE_CHANNELS"))
    }
}
