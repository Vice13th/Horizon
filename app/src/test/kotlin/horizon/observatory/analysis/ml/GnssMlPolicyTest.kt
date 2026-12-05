package horizon.observatory.analysis.ml

import org.junit.Assert.*
import org.junit.Test

class GnssMlPolicyTest {
    private val identity = GnssMlModelIdentity("a".repeat(64), "b".repeat(64), 3)
    private val guard = GnssMlGuardrails(5f, 10f, 0.5f)
    private val input = GnssMlInput(floatArrayOf(1f, 2f, 3f), 0L, identity.featureSpecSha256)
    private val prediction = GnssMlPrediction(0.8f, 9f, 2f)
    private val model = GnssMlInferencePort { prediction }

    @Test fun offPreservesLegacyAndDoesNotNeedModel() {
        val result = GnssMlPolicy(GnssMlMode.OFF, guardrails = guard).evaluate(input, 100f)
        assertEquals(100f, result.selectedValueMeters)
        assertFalse(result.usedModel)
        assertEquals("MODE_OFF", result.fallbackReason)
    }

    @Test fun shadowRunsInferenceButNeverChangesLegacyValue() {
        val result = GnssMlPolicy(GnssMlMode.SHADOW, model, identity, guard).evaluate(input, 100f)
        assertEquals(100f, result.selectedValueMeters)
        assertEquals("SHADOW_ONLY", result.fallbackReason)
        assertNotNull(result.prediction)
        assertFalse(result.usedModel)
    }

    @Test fun activeClampsCorrectionAndKeepsPredictionEvidence() {
        val result = GnssMlPolicy(GnssMlMode.ACTIVE, model, identity, guard).evaluate(input, 100f)
        assertEquals(105f, result.selectedValueMeters)
        assertTrue(result.usedModel)
    }

    @Test fun featureSpecMismatchFallsBack() {
        val bad = input.copy(featureSpecSha256 = "c".repeat(64))
        val result = GnssMlPolicy(GnssMlMode.ACTIVE, model, identity, guard).evaluate(bad, 100f)
        assertEquals(100f, result.selectedValueMeters)
        assertEquals("FEATURE_SPEC_MISMATCH", result.fallbackReason)
    }

    @Test fun missingMaskBitsOutsideFeatureVectorFallBack() {
        val bad = input.copy(missingMask = 1L shl 3)
        val result = GnssMlPolicy(GnssMlMode.ACTIVE, model, identity, guard).evaluate(bad, 100f)
        assertEquals(100f, result.selectedValueMeters)
        assertEquals("MISSING_MASK_OUT_OF_RANGE", result.fallbackReason)
    }

    @Test fun inferenceExceptionFallsBack() {
        val broken = GnssMlInferencePort { error("test failure") }
        val result = GnssMlPolicy(GnssMlMode.ACTIVE, broken, identity, guard).evaluate(input, 100f)
        assertEquals(100f, result.selectedValueMeters)
        assertEquals("INFERENCE_FAILURE", result.fallbackReason)
    }

    @Test fun nonFiniteInputFallsBack() {
        val bad = input.copy(values = floatArrayOf(1f, Float.NaN, 3f))
        val result = GnssMlPolicy(GnssMlMode.ACTIVE, model, identity, guard).evaluate(bad, 100f)
        assertEquals("INPUT_NON_FINITE", result.fallbackReason)
        assertEquals(100f, result.selectedValueMeters)
    }

    @Test fun malformedModelDigestFallsBack() {
        val badIdentity = identity.copy(modelSha256 = "not-a-sha256")
        val result = GnssMlPolicy(GnssMlMode.ACTIVE, model, badIdentity, guard).evaluate(input, 100f)
        assertEquals("MODEL_IDENTITY_INVALID", result.fallbackReason)
        assertEquals(100f, result.selectedValueMeters)
    }

    @Test fun inputShapeMismatchFallsBack() {
        val bad = input.copy(values = floatArrayOf(1f, 2f))
        val result = GnssMlPolicy(GnssMlMode.ACTIVE, model, identity, guard).evaluate(bad, 100f)
        assertEquals("INPUT_SHAPE_MISMATCH", result.fallbackReason)
        assertEquals(100f, result.selectedValueMeters)
    }

    @Test fun lowNlosConfidenceFallsBack() {
        val lowConfidence = GnssMlInferencePort { prediction.copy(nlosProbability = 0.2f) }
        val result = GnssMlPolicy(GnssMlMode.ACTIVE, lowConfidence, identity, guard).evaluate(input, 100f)
        assertEquals("LOW_NLOS_CONFIDENCE", result.fallbackReason)
        assertEquals(100f, result.selectedValueMeters)
    }

    @Test fun excessiveUncertaintyFallsBack() {
        val uncertain = GnssMlInferencePort { prediction.copy(correctionStdDevMeters = 11f) }
        val result = GnssMlPolicy(GnssMlMode.ACTIVE, uncertain, identity, guard).evaluate(input, 100f)
        assertEquals("UNCERTAINTY_TOO_HIGH", result.fallbackReason)
        assertEquals(100f, result.selectedValueMeters)
    }
}
