package horizon.observatory.domain.gnss

/** State classification for timestamps measured in one monotonic clock domain. */
enum class MonotonicSampleFreshness {
    FRESH,
    STALE,
    UNAVAILABLE,
    CLOCK_SKEW
}

data class MonotonicSampleFreshnessResult(
    val state: MonotonicSampleFreshness,
    val ageNs: Long?
)

object MonotonicSampleFreshnessPolicy {
    const val DEFAULT_FRESHNESS_LIMIT_NS: Long = 10_000_000_000L

    fun evaluate(
        sampleTimestampNs: Long?,
        nowMonotonicNs: Long,
        freshnessLimitNs: Long = DEFAULT_FRESHNESS_LIMIT_NS
    ): MonotonicSampleFreshnessResult {
        require(freshnessLimitNs >= 0L) { "Freshness limit must be non-negative" }
        val timestamp = sampleTimestampNs
            ?: return MonotonicSampleFreshnessResult(MonotonicSampleFreshness.UNAVAILABLE, null)
        if (nowMonotonicNs < timestamp) {
            return MonotonicSampleFreshnessResult(MonotonicSampleFreshness.CLOCK_SKEW, null)
        }
        val ageNs = nowMonotonicNs - timestamp
        val state = if (ageNs <= freshnessLimitNs) {
            MonotonicSampleFreshness.FRESH
        } else {
            MonotonicSampleFreshness.STALE
        }
        return MonotonicSampleFreshnessResult(state, ageNs)
    }
}
