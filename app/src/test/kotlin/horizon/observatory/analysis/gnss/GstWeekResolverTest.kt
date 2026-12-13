package horizon.observatory.analysis.gnss

import org.junit.Assert.*
import org.junit.Test

class GstWeekResolverTest {
    private val era = 2477260800L
    private fun bounds(lo: Long, hi: Long) = GstEpochBounds(lo, hi, "synthetic")
    private fun resolved(w: Int, t: Int, lo: Long, hi: Long) =
        GstWeekResolver.resolve(w, t, bounds(lo, hi)) as GstWeekResolution.Resolved
    private fun reason(w: Int, t: Int, b: GstEpochBounds?) =
        (GstWeekResolver.resolve(w, t, b) as GstWeekResolution.Abstained).reason

    @Test fun resolvesOriginAndEraRollover() {
        assertEquals(0L, resolved(0, 0, 0, 0).absoluteGstSeconds)
        assertEquals(4095L, resolved(4095, 604799, era-1, era+1).absoluteWeek)
        assertEquals(4096L, resolved(0, 0, era-1, era+1).absoluteWeek)
        assertEquals(8192L, resolved(0, 1, 2*era, 2*era+2).absoluteWeek)
    }

    @Test fun rejectsMissingInvalidAndContradictoryEvidence() {
        val r = GstWeekResolution.Reason.INVALID_WEEK
        assertEquals(r, reason(-1, 0, bounds(0, 0)))
        assertEquals(r, reason(4096, 0, bounds(0, 0)))
        assertEquals(GstWeekResolution.Reason.INVALID_TOW, reason(0, 604800, bounds(0, 0)))
        assertEquals(GstWeekResolution.Reason.MISSING_BOUNDS, reason(0, 0, null))
        assertEquals(GstWeekResolution.Reason.INVALID_BOUNDS, reason(0, 0, bounds(-1, 1)))
        assertEquals(GstWeekResolution.Reason.INVALID_BOUNDS, reason(0, 0, bounds(1, 0)))
        assertEquals(GstWeekResolution.Reason.INVALID_BOUNDS, reason(0, 0, GstEpochBounds(0, 1, "")))
        assertEquals(GstWeekResolution.Reason.CONTRADICTORY_BOUNDS, reason(0, 0, bounds(1, era-1)))
        assertEquals(GstWeekResolution.Reason.AMBIGUOUS_ERA, reason(0, 0, bounds(0, era)))
    }

    @Test fun handlesLongLimitWithoutOverflow() {
        val max = Long.MAX_VALUE
        val w = ((max / 604800L) % 4096L).toInt()
        val t = (max % 604800L).toInt()
        assertEquals(max, resolved(w, t, max, max).absoluteGstSeconds)
        assertEquals(GstWeekResolution.Reason.CONTRADICTORY_BOUNDS, reason(0, 0, bounds(max, max)))
    }

    @Test fun agreesWithIndependentEnumeration() {
        val rng = java.util.Random(417L)
        repeat(2000) {
            val w = rng.nextInt(4096)
            val t = rng.nextInt(604800)
            val lo = (rng.nextDouble() * 5 * era).toLong()
            val hi = lo + (rng.nextDouble() * 2 * era).toLong()
            val matches = (0L..7L).map { (it * 4096 + w) * 604800 + t }
                .filter { it in lo..hi }
            when (matches.size) {
                0 -> assertEquals(GstWeekResolution.Reason.CONTRADICTORY_BOUNDS, reason(w,t,bounds(lo,hi)))
                1 -> assertEquals(matches.single(), resolved(w,t,lo,hi).absoluteGstSeconds)
                else -> assertEquals(GstWeekResolution.Reason.AMBIGUOUS_ERA, reason(w,t,bounds(lo,hi)))
            }
        }
    }
}
