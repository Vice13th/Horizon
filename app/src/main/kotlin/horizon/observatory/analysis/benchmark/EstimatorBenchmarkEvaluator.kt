package horizon.observatory.analysis.benchmark

import kotlin.math.floor
import kotlin.math.sqrt

/** Run identity binds one estimator result to the exact W8 immutable observation snapshot. */
data class BenchmarkRunMetadata(
    val estimatorId: String,
    val algorithmVersion: String,
    val datasetId: String,
    val sessionId: String,
    val routeId: String,
    val snapshotVersion: String,
    val eventTimeDomain: String,
    val coordinateFrame: String,
    val configurationSha256: String,
    val truthSource: String
)

data class BenchmarkReferenceEpoch(
    val sessionId: String,
    val eventTimeDomain: String,
    val coordinateFrame: String,
    val epochTimestampNs: Long,
    val eastMeters: Double,
    val northMeters: Double,
    val upMeters: Double,
    val truthUncertaintyMeters: Double? = null
)

data class BenchmarkEstimateEpoch(
    val estimatorId: String,
    val sessionId: String,
    val snapshotVersion: String,
    val eventTimeDomain: String,
    val coordinateFrame: String,
    val epochTimestampNs: Long,
    val valid: Boolean,
    val eastMeters: Double? = null,
    val northMeters: Double? = null,
    val upMeters: Double? = null
)

data class BenchmarkResourceMetrics(
    val perEpochLatencyMs: List<Double> = emptyList(),
    val cpuTimeMs: Double? = null,
    val peakMemoryBytes: Long? = null,
    val energyMilliJoules: Double? = null
)

data class EstimatorBenchmarkMetrics(
    val referenceEpochCount: Int,
    val matchedEpochCount: Int,
    val validSolutionCount: Int,
    val unavailableEpochCount: Int,
    val unmatchedEstimateCount: Int,
    val availabilityFraction: Double,
    val eastBiasMeters: Double?,
    val northBiasMeters: Double?,
    val upBiasMeters: Double?,
    val horizontalRmseMeters: Double?,
    val verticalRmseMeters: Double?,
    val threeDimensionalRmseMeters: Double?,
    val horizontalP50Meters: Double?,
    val horizontalP95Meters: Double?,
    val horizontalP99Meters: Double?,
    val threeDimensionalP95Meters: Double?,
    val latencyP50Ms: Double?,
    val latencyP95Ms: Double?,
    val cpuTimeMs: Double?,
    val peakMemoryBytes: Long?,
    val energyMilliJoules: Double?
)

data class EstimatorBenchmarkReport(
    val metadata: BenchmarkRunMetadata,
    val metrics: EstimatorBenchmarkMetrics
)

/**
 * Deterministic epoch-aligned evaluator. It does not interpolate, extrapolate, or compare
 * timestamps from different event-time domains. Missing/invalid estimates reduce availability
 * and are never silently removed from the denominator.
 */
object EstimatorBenchmarkEvaluator {
    fun evaluate(
        metadata: BenchmarkRunMetadata,
        referenceEpochs: List<BenchmarkReferenceEpoch>,
        estimateEpochs: List<BenchmarkEstimateEpoch>,
        resources: BenchmarkResourceMetrics = BenchmarkResourceMetrics()
    ): EstimatorBenchmarkReport {
        require(metadata.estimatorId.isNotBlank())
        require(metadata.algorithmVersion.isNotBlank())
        require(metadata.datasetId.isNotBlank())
        require(metadata.sessionId.isNotBlank())
        require(metadata.routeId.isNotBlank())
        require(metadata.snapshotVersion.isNotBlank())
        require(metadata.eventTimeDomain.isNotBlank())
        require(metadata.coordinateFrame.isNotBlank())
        require(metadata.configurationSha256.isNotBlank())
        require(metadata.truthSource.isNotBlank())
        require(referenceEpochs.isNotEmpty()) { "At least one independent truth epoch is required" }

        require(referenceEpochs.all { it.sessionId == metadata.sessionId }) {
            "Reference epochs must belong to the benchmark session"
        }
        require(referenceEpochs.all { it.eventTimeDomain == metadata.eventTimeDomain }) {
            "Reference and estimate event-time domains must match exactly"
        }
        require(referenceEpochs.all { it.coordinateFrame == metadata.coordinateFrame }) {
            "Reference coordinate frames must match the benchmark frame"
        }
        require(referenceEpochs.map { it.epochTimestampNs }.distinct().size == referenceEpochs.size) {
            "Duplicate reference epoch timestamps are not allowed"
        }
        referenceEpochs.forEach {
            require(it.eastMeters.isFinite() && it.northMeters.isFinite() && it.upMeters.isFinite())
            require(it.truthUncertaintyMeters == null ||
                (it.truthUncertaintyMeters.isFinite() && it.truthUncertaintyMeters >= 0.0))
        }

        require(estimateEpochs.all { it.sessionId == metadata.sessionId }) {
            "Estimate epochs must belong to the benchmark session"
        }
        require(estimateEpochs.all { it.estimatorId == metadata.estimatorId }) {
            "Estimate epochs must belong to the declared estimator"
        }
        require(estimateEpochs.all { it.snapshotVersion == metadata.snapshotVersion }) {
            "Estimate epochs must use the declared immutable snapshot version"
        }
        require(estimateEpochs.all { it.eventTimeDomain == metadata.eventTimeDomain }) {
            "Estimate event-time domains must match the benchmark domain exactly"
        }
        require(estimateEpochs.all { it.coordinateFrame == metadata.coordinateFrame }) {
            "Estimate coordinate frames must match the benchmark frame"
        }
        require(estimateEpochs.map { it.epochTimestampNs }.distinct().size == estimateEpochs.size) {
            "Duplicate estimate epoch timestamps are not allowed"
        }
        estimateEpochs.forEach {
            if (it.valid) {
                require(it.eastMeters?.isFinite() == true &&
                    it.northMeters?.isFinite() == true &&
                    it.upMeters?.isFinite() == true) {
                    "A valid estimate must contain finite ENU coordinates"
                }
            } else {
                require(it.eastMeters == null && it.northMeters == null && it.upMeters == null) {
                    "An invalid estimate must not publish coordinates"
                }
            }
        }
        require(resources.perEpochLatencyMs.all { it.isFinite() && it >= 0.0 })
        require(resources.cpuTimeMs == null || (resources.cpuTimeMs.isFinite() && resources.cpuTimeMs >= 0.0))
        require(resources.peakMemoryBytes == null || resources.peakMemoryBytes >= 0L)
        require(resources.energyMilliJoules == null ||
            (resources.energyMilliJoules.isFinite() && resources.energyMilliJoules >= 0.0))

        val truthByEpoch = referenceEpochs.associateBy { it.epochTimestampNs }
        val estimatesByEpoch = estimateEpochs.associateBy { it.epochTimestampNs }
        val matched = truthByEpoch.keys.intersect(estimatesByEpoch.keys)
        val validErrors = matched.mapNotNull { epoch ->
            val truth = truthByEpoch.getValue(epoch)
            val estimate = estimatesByEpoch.getValue(epoch)
            if (!estimate.valid) null else {
                val east = estimate.eastMeters!! - truth.eastMeters
                val north = estimate.northMeters!! - truth.northMeters
                val up = estimate.upMeters!! - truth.upMeters
                ErrorVector(east, north, up)
            }
        }
        val horizontal = validErrors.map { sqrt(it.east * it.east + it.north * it.north) }
        val threeDimensional = validErrors.map {
            sqrt(it.east * it.east + it.north * it.north + it.up * it.up)
        }
        val validCount = validErrors.size
        val metrics = EstimatorBenchmarkMetrics(
            referenceEpochCount = referenceEpochs.size,
            matchedEpochCount = matched.size,
            validSolutionCount = validCount,
            unavailableEpochCount = referenceEpochs.size - validCount,
            unmatchedEstimateCount = estimateEpochs.count { it.epochTimestampNs !in truthByEpoch },
            availabilityFraction = validCount.toDouble() / referenceEpochs.size.toDouble(),
            eastBiasMeters = validErrors.meanOrNull { it.east },
            northBiasMeters = validErrors.meanOrNull { it.north },
            upBiasMeters = validErrors.meanOrNull { it.up },
            horizontalRmseMeters = if (horizontal.isEmpty()) null else sqrt(horizontal.map { it * it }.average()),
            verticalRmseMeters = if (validErrors.isEmpty()) null else sqrt(validErrors.map { it.up * it.up }.average()),
            threeDimensionalRmseMeters = if (threeDimensional.isEmpty()) null else sqrt(threeDimensional.map { it * it }.average()),
            horizontalP50Meters = horizontal.percentile(50.0),
            horizontalP95Meters = horizontal.percentile(95.0),
            horizontalP99Meters = horizontal.percentile(99.0),
            threeDimensionalP95Meters = threeDimensional.percentile(95.0),
            latencyP50Ms = resources.perEpochLatencyMs.percentile(50.0),
            latencyP95Ms = resources.perEpochLatencyMs.percentile(95.0),
            cpuTimeMs = resources.cpuTimeMs,
            peakMemoryBytes = resources.peakMemoryBytes,
            energyMilliJoules = resources.energyMilliJoules
        )
        return EstimatorBenchmarkReport(metadata, metrics)
    }

    private data class ErrorVector(val east: Double, val north: Double, val up: Double)

    private fun List<ErrorVector>.meanOrNull(selector: (ErrorVector) -> Double): Double? =
        if (isEmpty()) null else map(selector).average()

    private fun List<Double>.percentile(percent: Double): Double? {
        if (isEmpty()) return null
        require(percent in 0.0..100.0)
        val sorted = sorted()
        val position = percent / 100.0 * (sorted.size - 1)
        val lower = floor(position).toInt()
        val upper = kotlin.math.ceil(position).toInt()
        if (lower == upper) return sorted[lower]
        val fraction = position - lower
        return sorted[lower] * (1.0 - fraction) + sorted[upper] * fraction
    }
}
