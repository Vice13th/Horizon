package horizon.observatory.analysis

/**
 * Shared row/sample limits used by the bounded analysis panels.
 *
 * These are presentation and memory bounds, not fixed elapsed-time windows or
 * claims about the completeness of a recorded session.
 */
object PanelScopePolicy {
    const val OBSERVATION_WINDOW_LIMIT = 512
    const val OVERVIEW_CN0_SAMPLE_LIMIT = 120
    const val CELLULAR_RSRP_SAMPLE_LIMIT = 120
    const val GNSS_RAW_HISTORY_ROW_LIMIT = 160
    const val GNSS_CLOCK_HISTORY_ROW_LIMIT = 160
    const val AGC_SELECTED_SAMPLE_LIMIT = 160
    const val AGC_HISTORY_PER_GROUP_LIMIT = 80
    const val CNO_ELEVATION_PLOT_POINT_LIMIT = 220
    const val NAVIGATION_MESSAGE_HISTORY_ROW_LIMIT = 40
    const val OBSERVATION_DETAIL_ROW_LIMIT = 40
    const val TIMELINE_POINT_LIMIT = 100
    const val SENSOR_DETAIL_ROW_LIMIT = 50
    const val CELLULAR_HISTORY_ROW_LIMIT = 100
    const val ANTENNA_OVERVIEW_RECORD_LIMIT = 8
    const val ANTENNA_DETAIL_RECORD_LIMIT = 12
    const val LOG_HISTORY_ROW_LIMIT = 200
    const val FUSION_TEMPORAL_ASSOCIATION_LIMIT = 12
    const val FUSION_FEATURE_DETAIL_LIMIT = 30
    const val FUSION_OUTLIER_DETAIL_LIMIT = 20
    const val FUSION_FINDING_DETAIL_LIMIT = 30

    /** Machine-readable registry used by tests and audit documentation. */
    val ALL_LIMITS: Map<String, Int> = linkedMapOf(
        "OBSERVATION_WINDOW_LIMIT" to OBSERVATION_WINDOW_LIMIT,
        "OVERVIEW_CN0_SAMPLE_LIMIT" to OVERVIEW_CN0_SAMPLE_LIMIT,
        "CELLULAR_RSRP_SAMPLE_LIMIT" to CELLULAR_RSRP_SAMPLE_LIMIT,
        "GNSS_RAW_HISTORY_ROW_LIMIT" to GNSS_RAW_HISTORY_ROW_LIMIT,
        "GNSS_CLOCK_HISTORY_ROW_LIMIT" to GNSS_CLOCK_HISTORY_ROW_LIMIT,
        "AGC_SELECTED_SAMPLE_LIMIT" to AGC_SELECTED_SAMPLE_LIMIT,
        "AGC_HISTORY_PER_GROUP_LIMIT" to AGC_HISTORY_PER_GROUP_LIMIT,
        "CNO_ELEVATION_PLOT_POINT_LIMIT" to CNO_ELEVATION_PLOT_POINT_LIMIT,
        "NAVIGATION_MESSAGE_HISTORY_ROW_LIMIT" to NAVIGATION_MESSAGE_HISTORY_ROW_LIMIT,
        "OBSERVATION_DETAIL_ROW_LIMIT" to OBSERVATION_DETAIL_ROW_LIMIT,
        "TIMELINE_POINT_LIMIT" to TIMELINE_POINT_LIMIT,
        "SENSOR_DETAIL_ROW_LIMIT" to SENSOR_DETAIL_ROW_LIMIT,
        "CELLULAR_HISTORY_ROW_LIMIT" to CELLULAR_HISTORY_ROW_LIMIT,
        "ANTENNA_OVERVIEW_RECORD_LIMIT" to ANTENNA_OVERVIEW_RECORD_LIMIT,
        "ANTENNA_DETAIL_RECORD_LIMIT" to ANTENNA_DETAIL_RECORD_LIMIT,
        "LOG_HISTORY_ROW_LIMIT" to LOG_HISTORY_ROW_LIMIT,
        "FUSION_TEMPORAL_ASSOCIATION_LIMIT" to FUSION_TEMPORAL_ASSOCIATION_LIMIT,
        "FUSION_FEATURE_DETAIL_LIMIT" to FUSION_FEATURE_DETAIL_LIMIT,
        "FUSION_OUTLIER_DETAIL_LIMIT" to FUSION_OUTLIER_DETAIL_LIMIT,
        "FUSION_FINDING_DETAIL_LIMIT" to FUSION_FINDING_DETAIL_LIMIT
    )

    fun describe(
        population: String,
        statistic: String,
        sampleCount: Int,
        sampleLimit: Int,
        windowCount: Int,
        windowLimit: Int,
        unit: String,
        timeBasis: String
    ): String {
        // This is presentation code on a live screen: malformed limits or labels must be
        // visible diagnostics, never an exception that can terminate the Activity.
        val populationLabel = population.trim().ifBlank { "UNKNOWN POPULATION" }
        val statisticLabel = statistic.trim().ifBlank { "UNSPECIFIED STATISTIC" }
        val unitLabel = unit.trim().ifBlank { "UNIT UNAVAILABLE" }
        val timeBasisLabel = timeBasis.trim().ifBlank { "TIME BASIS UNAVAILABLE" }
        val sampleIssues = buildList {
            if (sampleCount < 0) add("INVALID SAMPLE COUNT")
            if (sampleLimit <= 0) add("INVALID SAMPLE LIMIT")
            if (sampleCount >= 0 && sampleLimit > 0 && sampleCount > sampleLimit) add("SAMPLE CAP EXCEEDED")
        }.joinToString(separator = " · ", prefix = if (sampleCount < 0 || sampleLimit <= 0 || sampleCount > sampleLimit) " · " else "")
        val windowIssues = buildList {
            if (windowCount < 0) add("INVALID WINDOW COUNT")
            if (windowLimit <= 0) add("INVALID WINDOW LIMIT")
            if (windowCount >= 0 && windowLimit > 0 && windowCount > windowLimit) add("WINDOW CAP EXCEEDED")
        }.joinToString(separator = " · ", prefix = if (windowCount < 0 || windowLimit <= 0 || windowCount > windowLimit) " · " else "")
        return "$statisticLabel · n=$sampleCount/$sampleLimit $populationLabel$sampleIssues · " +
            "window=$windowCount/$windowLimit observations$windowIssues · $unitLabel · $timeBasisLabel"
    }
}
