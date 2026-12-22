package horizon.observatory.analysis.gnss

/** Inclusive bounds in whole GST seconds since the GST origin, not UTC or GPST.
 * The caller must independently establish these bounds for the broadcast epoch.
 */
internal data class GstEpochBounds(val earliest: Long, val latest: Long, val provenance: String)

internal sealed interface GstWeekResolution {
    data class Resolved(val absoluteWeek: Long, val towSeconds: Int,
        val absoluteGstSeconds: Long, val bounds: GstEpochBounds) : GstWeekResolution
    data class Abstained(val reason: Reason) : GstWeekResolution
    enum class Reason { INVALID_WEEK, INVALID_TOW, MISSING_BOUNDS, INVALID_BOUNDS,
        CONTRADICTORY_BOUNDS, AMBIGUOUS_ERA }
}

/** Galileo OS SIS ICD 2.3 section 5.1.2, table 72.
 * Resolves the broadcast integer epoch only; does not establish receiver clock
 * accuracy, satellite health, message freshness or GPST/GST synchronization.
 */
internal object GstWeekResolver {
    const val WEEK_SECONDS = 604800L
    const val WEEK_MODULUS = 4096L
    const val ERA_SECONDS = WEEK_SECONDS * WEEK_MODULUS

    fun resolve(week: Int, tow: Int, bounds: GstEpochBounds?): GstWeekResolution {
        fun fail(reason: GstWeekResolution.Reason) = GstWeekResolution.Abstained(reason)
        if (week !in 0..4095) return fail(GstWeekResolution.Reason.INVALID_WEEK)
        if (tow !in 0..604799) return fail(GstWeekResolution.Reason.INVALID_TOW)
        if (bounds == null) return fail(GstWeekResolution.Reason.MISSING_BOUNDS)
        if (bounds.earliest < 0 || bounds.latest < bounds.earliest ||
            bounds.provenance.isBlank()) return fail(GstWeekResolution.Reason.INVALID_BOUNDS)
        val residue = week * WEEK_SECONDS + tow
        val delta = Math.floorMod(residue - bounds.earliest % ERA_SECONDS, ERA_SECONDS)
        // Compare before adding: no overflow even near Long.MAX_VALUE.
        if (delta > bounds.latest - bounds.earliest)
            return fail(GstWeekResolution.Reason.CONTRADICTORY_BOUNDS)
        val candidate = bounds.earliest + delta
        if (bounds.latest - candidate >= ERA_SECONDS)
            return fail(GstWeekResolution.Reason.AMBIGUOUS_ERA)
        return GstWeekResolution.Resolved(candidate / WEEK_SECONDS, tow, candidate, bounds)
    }
}
