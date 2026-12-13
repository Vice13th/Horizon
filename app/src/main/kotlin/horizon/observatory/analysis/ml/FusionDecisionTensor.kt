package horizon.observatory.analysis.ml

import horizon.observatory.analysis.fusion.FusionAnalysisSnapshot
import horizon.observatory.analysis.fusion.FusionFeatureValue
import horizon.observatory.analysis.fusion.FusionFreshness
import java.security.MessageDigest

/**
 * Stable, bounded projection of one committed Fusion window for a future local model.
 * The fixed channel order and normalization rules are part of FEATURE_SPEC_CANONICAL.
 */
data class FusionDecisionTensor(
    val windowVersion: String,
    val values: List<Float>,
    val missingMask: Long,
    val featureSpecSha256: String,
    val availableChannelCount: Int,
    val freshFeatureCount: Int,
    val sourceCount: Int,
    val freshSourceCount: Int
) {
    init {
        require(windowVersion.isNotBlank())
        require(values.size == CHANNEL_COUNT)
        require(availableChannelCount in 0..CHANNEL_COUNT)
        require(freshFeatureCount >= 0)
        require(sourceCount >= 0 && freshSourceCount in 0..sourceCount)
        require(missingMask >= 0L)
    }

    fun asModelInput(): GnssMlInput =
        GnssMlInput(values.toFloatArray(), missingMask, featureSpecSha256)

    companion object {
        const val FEATURE_SPEC_ID = "horizon-fusion-decision/1"
        private val CHANNELS = listOf(
            FeatureChannel("gnss.cn0_db_hz", "gnss.cn0_db_hz", 0.0, 60.0),
            FeatureChannel("gnss.pseudorange_rate_mps", "gnss.pseudorange_rate_mps", -1_000.0, 1_000.0),
            FeatureChannel("gnss.fix_accuracy_m", "gnss.fix_accuracy_m", 0.0, 1_000.0),
            FeatureChannel("gnss.speed_mps", "gnss.speed_mps", 0.0, 100.0),
            FeatureChannel("cellular.rsrp_dbm", "cellular.rsrp_dbm", -140.0, -40.0),
            FeatureChannel("wifi.rssi_dbm", "wifi.rssi_dbm", -100.0, -20.0),
            FeatureChannel("ble.rssi_dbm", "ble.rssi_dbm", -100.0, -20.0)
        )
        private const val CHANNEL_COUNT = 8
        private val FEATURE_SPEC_CANONICAL = buildString {
            append(FEATURE_SPEC_ID)
            CHANNELS.forEach { channel ->
                append('\n')
                append(channel.name)
                append('|')
                append(channel.minimum)
                append('|')
                append(channel.maximum)
                append("|median_fresh_trusted|clip_then_scale_0_1")
            }
            append("\nfusion.fresh_source_fraction|fresh_sources/source_count|0_1")
        }
        val FEATURE_SPEC_SHA256: String = sha256(FEATURE_SPEC_CANONICAL)

        fun build(snapshot: FusionAnalysisSnapshot, windowVersion: String): FusionDecisionTensor {
            require(windowVersion.isNotBlank()) { "Fusion window identity must not be blank" }
            val trustedFeatures = snapshot.features.filter(::isTrustedFreshFeature)
            var missingMask = 0L
            var available = 0
            val values = CHANNELS.mapIndexed { index, channel ->
                val value = trustedFeatures
                    .asSequence()
                    .filter { it.featureId == channel.sourceFeatureId }
                    .map { it.value }
                    .toList()
                    .let(::median)
                if (value == null) {
                    missingMask = missingMask or (1L shl index)
                    0f
                } else {
                    available++
                    normalize(value, channel)
                }
            }.toMutableList()

            val sources = snapshot.sourceSummaries
            val freshSources = sources.count { it.freshness == FusionFreshness.FRESH }
            if (sources.isEmpty()) {
                missingMask = missingMask or (1L shl CHANNELS.size)
                values += 0f
            } else {
                values += freshSources.toFloat() / sources.size.toFloat()
                available++
            }

            return FusionDecisionTensor(
                windowVersion = windowVersion,
                values = values,
                missingMask = missingMask,
                featureSpecSha256 = FEATURE_SPEC_SHA256,
                availableChannelCount = available,
                freshFeatureCount = trustedFeatures.size,
                sourceCount = sources.size,
                freshSourceCount = freshSources
            )
        }

        private fun isTrustedFreshFeature(feature: FusionFeatureValue): Boolean =
            feature.freshness == FusionFreshness.FRESH &&
                feature.evidenceStatus in TRUSTED_EVIDENCE &&
                feature.value.isFinite()

        private fun normalize(value: Double, channel: FeatureChannel): Float {
            val clipped = value.coerceIn(channel.minimum, channel.maximum)
            val normalized = (clipped - channel.minimum) / (channel.maximum - channel.minimum)
            return normalized.toFloat()
        }

        private fun median(values: List<Double>): Double? {
            val sorted = values.filter(Double::isFinite).sorted()
            if (sorted.isEmpty()) return null
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 1) {
                sorted[middle]
            } else {
                sorted[middle - 1] / 2.0 + sorted[middle] / 2.0
            }
        }

        private fun sha256(value: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        private val TRUSTED_EVIDENCE = setOf("VERIFIED", "OBSERVED", "MEASURED", "SUPPORTED")
    }
}

private data class FeatureChannel(
    val name: String,
    val sourceFeatureId: String,
    val minimum: Double,
    val maximum: Double
)

enum class FusionDecisionOutcome {
    ABSTAINED,
    REVIEW_REQUIRED,
    NO_RULE_TRIGGERED
}

data class FusionDecisionAssessment(
    val outcome: FusionDecisionOutcome,
    val explanation: String,
    val reasons: List<String>,
    val neuralModelStatus: String,
    val modelInferencePerformed: Boolean = false,
    val correctionApplied: Boolean = false
)

/**
 * Evidence-gated advisory policy. It never labels a clear window as normal and never
 * changes a receiver fix or pseudorange. Learned inference remains unavailable until a
 * separately validated model adapter and asset are supplied.
 */
object FusionDecisionPolicy {
    private const val MINIMUM_AVAILABLE_CHANNELS = 2
    private const val MINIMUM_FRESH_FEATURES = 2

    fun assess(
        snapshot: FusionAnalysisSnapshot,
        tensor: FusionDecisionTensor
    ): FusionDecisionAssessment {
        val reasons = buildList {
            if (hasInsufficientEvidence(tensor)) {
                add("INSUFFICIENT_FRESH_FEATURE_CHANNELS")
            }
            if (snapshot.outlierCandidates.isNotEmpty()) add("ROBUST_DEVIATION_CANDIDATES_PRESENT")
            if (snapshot.findings.any { it.severity.equals("WARNING", ignoreCase = true) }) {
                add("WARNING_FINDING_PRESENT")
            }
            if (tensor.freshSourceCount < tensor.sourceCount) add("ONE_OR_MORE_SOURCES_NOT_FRESH")
        }
        val outcome = when {
            hasInsufficientEvidence(tensor) -> FusionDecisionOutcome.ABSTAINED
            snapshot.outlierCandidates.isNotEmpty() ||
                snapshot.findings.any { it.severity.equals("WARNING", ignoreCase = true) } ->
                FusionDecisionOutcome.REVIEW_REQUIRED
            else -> FusionDecisionOutcome.NO_RULE_TRIGGERED
        }
        val explanation = when (outcome) {
            FusionDecisionOutcome.ABSTAINED ->
                "Insufficient fresh, trusted channels for an evidence-based decision."
            FusionDecisionOutcome.REVIEW_REQUIRED ->
                "Existing Fusion diagnostics warrant review; they do not establish cause or classify a fault."
            FusionDecisionOutcome.NO_RULE_TRIGGERED ->
                "No current rule triggered. This is not a finding of normality or absence of interference."
        }
        return FusionDecisionAssessment(
            outcome = outcome,
            explanation = explanation,
            reasons = reasons,
            neuralModelStatus = "UNAVAILABLE_NO_VALIDATED_RUNTIME_OR_MODEL",
            modelInferencePerformed = false,
            correctionApplied = false
        )
    }

    private fun hasInsufficientEvidence(tensor: FusionDecisionTensor): Boolean =
        tensor.availableChannelCount < MINIMUM_AVAILABLE_CHANNELS ||
            tensor.freshFeatureCount < MINIMUM_FRESH_FEATURES
}
