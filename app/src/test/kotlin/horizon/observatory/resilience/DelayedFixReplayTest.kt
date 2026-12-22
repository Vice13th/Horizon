package horizon.observatory.resilience

import horizon.observatory.domain.model.ObservationType
import org.junit.Assert.*
import org.junit.Test

class DelayedFixReplayTest {
    private fun fix(source: Long, arrival: Long = source) =
        rawObs(ObservationType.GNSS_FIX, fixJson(speed = 2.0, bearing = 90.0), source, arrival)

    private fun tick(at: Long) = rawObs(ObservationType.SENSOR_ACCEL, "{}", at)

    private fun lossTrace() = listOf(fix(S), fix(2 * S), fix(3 * S)) +
        (1..6).map { tick(8 * S + it) }

    @Test fun delayedFixCannotReuseTheHealthyStreakBeforeLoss() {
        val runtime = ResilienceRuntime()
        lossTrace().forEach { runtime.accept(it) }
        assertEquals(NavigationState.COASTING_ESTIMATE, runtime.navigationState)

        // A 4 s old fix is admissible. Its source is just 5 s after the old anchor,
        // but the runtime has already entered coasting while the fix was queued.
        runtime.accept(fix(8 * S, 12 * S))
        assertEquals(8 * S, runtime.debugLastValidPvtNs)
        assertEquals(4000L, runtime.debugLastPvtAgeMs)
        for (i in 1..6) {
            assertNull(runtime.accept(tick(12 * S + i))?.estimate)
            assertNotEquals(NavigationState.RECOVERY, runtime.navigationState)
            assertNotEquals(NavigationState.FULL_GNSS, runtime.navigationState)
        }
        runtime.accept(fix(9 * S, 12 * S + 7))
        runtime.accept(fix(9 * S, 12 * S + 8))
        runtime.accept(fix(8 * S, 12 * S + 9))
        assertEquals(2, runtime.debugOutOfOrderPvtCount)
        assertEquals(NavigationState.GNSS_LOST, runtime.navigationState)
        runtime.accept(fix(10 * S, 12 * S + 10))
        for (i in 11..16) runtime.accept(tick(12 * S + i))
        assertEquals(NavigationState.FULL_GNSS, runtime.navigationState)
    }

    @Test fun expiredAnchorCannotBeRevivedByAnOldArrivalOrAReorderedFix() {
        val trace = lossTrace() + listOf(
            tick(23 * S),                 // exactly 20 seconds is still allowed
            tick(23 * S + 1),             // one nanosecond past the horizon
            fix(4 * S, 5 * S),            // stale against the monotonic evaluation clock
            fix(2 * S, 24 * S),
            fix(3 * S, 25 * S),
            tick(26 * S)
        )
        val updates = ResilienceRuntime.replay(trace)
        assertEquals(updates, ResilienceRuntime.replay(trace))
        val estimates = updates.mapNotNull { it.estimate }
        assertEquals(23 * S, estimates.last().timestampMonotonicNs)
        assertTrue(estimates.all { it.anchorTimestampMonotonicNs == 3 * S })
        assertEquals(listOf(CoastingRejection.MAX_AGE_EXCEEDED), updates.mapNotNull { it.coastingRejection })
        val runtime = ResilienceRuntime()
        trace.forEach { runtime.accept(it) }
        assertEquals(3 * S, runtime.debugLastValidPvtNs)
        assertEquals(1, runtime.debugStaleOnArrivalPvtCount)
        assertEquals(2, runtime.debugOutOfOrderPvtCount)
        assertEquals(NavigationState.GNSS_LOST, runtime.navigationState)
    }
}
