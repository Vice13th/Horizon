package horizon.satscope

import org.junit.Assert.*
import org.junit.Test

class TimelineTest {
    private val bounds = TimeViewport(1700000000000, 1700001800000)

    @Test fun halfHourToTwoSecondsKeepsExactCursor() {
        val scrub = Timeline(bounds, bounds.startEpochMillis).scrub(.375)
        val zoom = scrub.zoom(.375, 100, bounds)
        assertFalse(zoom.followLive)
        assertEquals(2000L, zoom.view.durationMillis)
        assertEquals(scrub.cursorMillis, zoom.cursorMillis)
        assertEquals(scrub.cursorMillis, zoom.view.at(.375))
        assertEquals(bounds, zoom.zoom(.5, Long.MAX_VALUE, bounds).view)
    }

    @Test fun gapsAndInvalidValuesBreakSegments() {
        val series = TelemetrySeries(longArrayOf(0,10,20,30,100,110), doubleArrayOf(1.0,3.0,Double.NaN,5.0,7.0,9.0), 15)
        assertEquals(2.0, series.interpolate(5)!!, 0.0)
        for (ms in listOf(-1L,15,20,25,60,111)) assertNull(series.interpolate(ms))
        val moves = mutableListOf<Int>()
        series.render(TimeViewport(0,110), 100) { i, _, _, move -> if (move) moves.add(i) }
        assertEquals(listOf(0,3,4), moves)
        moves.clear()
        series.render(TimeViewport(0,110), 2) { i, _, _, move -> if (move) moves.add(i) }
        assertEquals(listOf(0,5), moves)
        assertThrows(IllegalArgumentException::class.java) {
            TelemetrySeries(longArrayOf(3,2), doubleArrayOf(1.0,2.0), 5)
        }
    }

    @Test fun lttbRetainsPeakAndEndpointsWithinWidth() {
        val times = LongArray(90001) { bounds.startEpochMillis + 20L * it }
        val series = TelemetrySeries(times, DoubleArray(times.size) { if (it == 43210) 1.0 else 0.0 }, 25)
        for (width in listOf(3, 37, 720, 4096)) {
            val output = mutableListOf<Int>()
            series.render(bounds, width) { i, _, _, _ -> output.add(i) }
            assertEquals(minOf(width, 2000), output.size)
            assertEquals(0, output.first())
            assertEquals(times.lastIndex, output.last())
            assertTrue(43210 in output)
            assertTrue(output.zipWithNext().all { it.first < it.second })
        }
    }
}
