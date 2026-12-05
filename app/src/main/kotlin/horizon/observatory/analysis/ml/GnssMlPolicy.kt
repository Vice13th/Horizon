package horizon.observatory.analysis.ml

/** Runtime mode is local-only; OFF is the default and must preserve legacy output exactly. */
enum class GnssMlMode { OFF, SHADOW, ACTIVE }

data class GnssMlInput(
    val values: FloatArray,
    val missingMask: Long,
    val featureSpecSha256: String
)

data class GnssMlPrediction(
    val nlosProbability: Float,
    val pseudorangeCorrectionMeters: Float,
    val correctionStdDevMeters: Float
)

/** Narrow seam: the app depends on this contract, never on a particular inference runtime. */
fun interface GnssMlInferencePort {
    fun predict(input: GnssMlInput): GnssMlPrediction
}

data class GnssMlModelIdentity(
    val modelSha256: String,
    val featureSpecSha256: String,
    val expectedInputSize: Int
)

data class GnssMlGuardrails(
    val maximumCorrectionMeters: Float,
    val maximumCorrectionStdDevMeters: Float,
    val minimumConfidence: Float
) {
    init {
        require(maximumCorrectionMeters > 0f && maximumCorrectionMeters.isFinite())
        require(maximumCorrectionStdDevMeters > 0f && maximumCorrectionStdDevMeters.isFinite())
        require(minimumConfidence in 0f..1f)
    }
}

data class GnssMlDecision(
    val legacyValueMeters: Float,
    val selectedValueMeters: Float,
    val prediction: GnssMlPrediction?,
    val usedModel: Boolean,
    val fallbackReason: String?
)

/**
 * Fail-closed policy only. The existing engine value is always supplied by the caller.
 * SHADOW never changes selectedValueMeters. ACTIVE is eligible only after the caller has
 * independently verified model identity, feature identity, bounds and confidence.
 * This policy deliberately does not define fusion weighting; that belongs to a reviewed ADR.
 */
class GnssMlPolicy(
    private val mode: GnssMlMode = GnssMlMode.OFF,
    private val inference: GnssMlInferencePort? = null,
    private val identity: GnssMlModelIdentity? = null,
    private val guardrails: GnssMlGuardrails
) {
    fun evaluate(input: GnssMlInput, legacyValueMeters: Float): GnssMlDecision {
        if (!legacyValueMeters.isFinite()) return fallback(legacyValueMeters, "LEGACY_VALUE_INVALID")
        if (mode == GnssMlMode.OFF) return fallback(legacyValueMeters, "MODE_OFF")
        val model = inference ?: return fallback(legacyValueMeters, "MODEL_UNAVAILABLE")
        val id = identity ?: return fallback(legacyValueMeters, "MODEL_IDENTITY_UNAVAILABLE")
        val sha256Pattern = Regex("^[0-9a-fA-F]{64}$")
        if (!sha256Pattern.matches(id.modelSha256) || !sha256Pattern.matches(id.featureSpecSha256)) {
            return fallback(legacyValueMeters, "MODEL_IDENTITY_INVALID")
        }
        if (input.missingMask < 0L) return fallback(legacyValueMeters, "MISSING_MASK_INVALID")
        if (id.expectedInputSize <= 0 || input.values.size != id.expectedInputSize) return fallback(legacyValueMeters, "INPUT_SHAPE_MISMATCH")
        // Reject absent-feature bits that do not correspond to a declared input feature.
        if (id.expectedInputSize < 63 && (input.missingMask ushr id.expectedInputSize) != 0L) {
            return fallback(legacyValueMeters, "MISSING_MASK_OUT_OF_RANGE")
        }
        if (input.featureSpecSha256 != id.featureSpecSha256) return fallback(legacyValueMeters, "FEATURE_SPEC_MISMATCH")
        if (input.values.any { !it.isFinite() }) return fallback(legacyValueMeters, "INPUT_NON_FINITE")
        val prediction = runCatching { model.predict(input) }.getOrElse { return fallback(legacyValueMeters, "INFERENCE_FAILURE") }
        if (!prediction.nlosProbability.isFinite() || prediction.nlosProbability !in 0f..1f ||
            !prediction.pseudorangeCorrectionMeters.isFinite() ||
            !prediction.correctionStdDevMeters.isFinite() || prediction.correctionStdDevMeters <= 0f
        ) return fallback(legacyValueMeters, "PREDICTION_INVALID")
        if (prediction.correctionStdDevMeters > guardrails.maximumCorrectionStdDevMeters) return fallback(legacyValueMeters, "UNCERTAINTY_TOO_HIGH", prediction)
        if (prediction.nlosProbability < guardrails.minimumConfidence) return fallback(legacyValueMeters, "LOW_NLOS_CONFIDENCE", prediction)
        val bounded = prediction.pseudorangeCorrectionMeters.coerceIn(-guardrails.maximumCorrectionMeters, guardrails.maximumCorrectionMeters)
        if (mode == GnssMlMode.SHADOW) return GnssMlDecision(legacyValueMeters, legacyValueMeters, prediction, false, "SHADOW_ONLY")
        return GnssMlDecision(legacyValueMeters, legacyValueMeters + bounded, prediction, true, null)
    }

    private fun fallback(value: Float, reason: String, prediction: GnssMlPrediction? = null) =
        GnssMlDecision(value, value, prediction, false, reason)
}
