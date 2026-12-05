package horizon.observatory.live

import horizon.observatory.astronomy.identity.GnssSatelliteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObservedSignalDiagnosticsTest {
    @Test fun summarizesOnlyReceiverObservedFiniteSignalValues() {
        val state = ObservedSkyState(
            points = listOf(
                ObservedSkyPoint(GnssSatelliteId(1, 1), 0.0, 20.0, 18.0, true),
                ObservedSkyPoint(GnssSatelliteId(6, 2), 180.0, 40.0, 36.0, false),
                ObservedSkyPoint(GnssSatelliteId(5, 3), 270.0, 60.0, null, null)
            ),
            excludedWithoutGeometry = 2
        )
        val result = ObservedSignalDiagnostics.from(state)
        assertEquals(3, result.visibleCount)
        assertEquals(1, result.usedInFixCount)
        assertEquals(2, result.knownCn0Count)
        assertEquals(0, result.zeroCn0Count)
        assertEquals(1, result.weakSignalCount)
        assertEquals(1, result.strongSignalCount)
        assertEquals(27.0, result.medianCn0DbHz!!, 0.0)
        assertEquals(40.0, result.medianElevationDeg!!, 0.0)
        assertEquals(2, result.geometryExcludedCount)
    }

    @Test fun zeroCn0IsCountedSeparatelyWithoutSilentlyTreatingItAsMissing() {
        val state = ObservedSkyState(
            points = listOf(
                ObservedSkyPoint(GnssSatelliteId(1, 1), 0.0, 20.0, 0.0, false),
                ObservedSkyPoint(GnssSatelliteId(1, 2), 180.0, 30.0, 12.0, false),
                ObservedSkyPoint(GnssSatelliteId(1, 3), 270.0, 40.0, 28.0, true)
            ),
            excludedWithoutGeometry = 0
        )

        val result = ObservedSignalDiagnostics.from(state)

        assertEquals(3, result.knownCn0Count)
        assertEquals(1, result.zeroCn0Count)
        assertEquals(2, result.weakSignalCount)
        assertEquals(12.0, result.medianCn0DbHz!!, 0.0)
    }

    @Test fun emptyObservedSkyDoesNotInventZeroSignalQuality() {
        val result = ObservedSignalDiagnostics.from(ObservedSkyState.EMPTY)
        assertEquals(0, result.visibleCount)
        assertNull(result.medianCn0DbHz)
        assertNull(result.medianElevationDeg)
    }
}
