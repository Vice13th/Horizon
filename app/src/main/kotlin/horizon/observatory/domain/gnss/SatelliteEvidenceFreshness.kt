package horizon.observatory.domain.gnss

import java.util.Locale

/**
 * Describes the age of the newest timestamp carried by one satellite evidence record.
 * Timestamps must be from the same Android elapsed-realtime clock domain.
 */
object SatelliteEvidenceFreshness {
    const val FRESHNESS_LIMIT_NS: Long = MonotonicSampleFreshnessPolicy.DEFAULT_FRESHNESS_LIMIT_NS

    fun displayLabel(
        isLive: Boolean,
        observationMonotonicTimestampNs: Long?,
        statusMonotonicTimestampNs: Long?,
        nowMonotonicTimestampNs: Long
    ): String = if (isLive) {
        label(observationMonotonicTimestampNs, statusMonotonicTimestampNs, nowMonotonicTimestampNs)
    } else {
        "RECORDED · AGE NOT VERIFIED"
    }

    fun label(
        observationMonotonicTimestampNs: Long?,
        statusMonotonicTimestampNs: Long?,
        nowMonotonicTimestampNs: Long
    ): String {
        val newestTimestamp = listOfNotNull(
            observationMonotonicTimestampNs,
            statusMonotonicTimestampNs
        ).maxOrNull() ?: return "TIME UNKNOWN"
        val result = MonotonicSampleFreshnessPolicy.evaluate(
            sampleTimestampNs = newestTimestamp,
            nowMonotonicNs = nowMonotonicTimestampNs,
            freshnessLimitNs = FRESHNESS_LIMIT_NS
        )
        val ageNs = result.ageNs ?: return "CLOCK MISMATCH"
        val ageSeconds = ageNs / 1_000_000_000.0
        val prefix = when (result.state) {
            MonotonicSampleFreshness.FRESH -> "FRESH"
            MonotonicSampleFreshness.STALE -> "STALE"
            MonotonicSampleFreshness.UNAVAILABLE -> "TIME UNKNOWN"
            MonotonicSampleFreshness.CLOCK_SKEW -> "CLOCK MISMATCH"
        }
        return String.format(Locale.ROOT, "%s %.1f s", prefix, ageSeconds)
    }
}
