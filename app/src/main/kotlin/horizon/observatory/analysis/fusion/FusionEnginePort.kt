package horizon.observatory.analysis.fusion

import horizon.observatory.storage.entity.ObservationEntity

/**
 * Stable application-facing boundary for the Fusion analysis core.
 * UI and background adapters depend on this port rather than constructing algorithms ad hoc.
 */
interface FusionEnginePort {
    fun analyze(observations: List<ObservationEntity>, nowMonotonicNs: Long?): FusionAnalysisSnapshot
}

class DefaultFusionEnginePort(
    private val delegate: FusionAnalysisEngine = FusionAnalysisEngine()
) : FusionEnginePort {
    override fun analyze(
        observations: List<ObservationEntity>,
        nowMonotonicNs: Long?
    ): FusionAnalysisSnapshot = delegate.analyze(observations, nowMonotonicNs)
}
