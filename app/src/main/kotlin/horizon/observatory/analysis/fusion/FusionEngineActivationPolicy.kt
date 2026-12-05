package horizon.observatory.analysis.fusion

/** Manual operator enablement controls Fusion execution, independent of workspace visibility. */
internal object FusionEngineActivationPolicy {
    fun shouldAnalyze(manuallyEnabled: Boolean): Boolean = manuallyEnabled
}
