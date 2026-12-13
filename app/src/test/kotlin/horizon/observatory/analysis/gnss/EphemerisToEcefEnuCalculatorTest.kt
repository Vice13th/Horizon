package horizon.observatory.analysis.gnss

import horizon.observatory.astronomy.ObserverLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.sqrt

class EphemerisToEcefEnuCalculatorTest {
    @Test
    fun computesReferenceWeekBroadcastEcefAndEquatorialEnuWithExplicitUnits() {
        val result = EphemerisToEcefEnuCalculator.calculate(
            candidate,
            100_600.0,
            ObserverLocation(0.0, 0.0, 0.0)
        )
        val geometry = (result as BroadcastGeometryResult.Available).geometry

        assertEquals(11_475_021.18976466, geometry.satelliteEcefXMeters, 1e-5)
        assertEquals(16_494_474.372005266, geometry.satelliteEcefYMeters, 1e-5)
        assertEquals(21_350_335.78170577, geometry.satelliteEcefZMeters, 1e-5)
        assertEquals(16_494_474.372005266, geometry.eastMeters, 1e-5)
        assertEquals(21_350_335.78170577, geometry.northMeters, 1e-5)
        assertEquals(11_475_021.18976466 - 6_378_137.0, geometry.upMeters, 1e-5)
        assertEquals(
            sqrt(geometry.eastMeters * geometry.eastMeters +
                geometry.northMeters * geometry.northMeters + geometry.upMeters * geometry.upMeters),
            geometry.rangeMeters,
            1e-5
        )
        assertEquals(Math.toDegrees(atan2(geometry.eastMeters, geometry.northMeters)), geometry.azimuthDegrees, 1e-12)
        assertNull(geometry.rangeRateMetersPerSecond)
        assertEquals("BROADCAST_EPHEMERIS_DERIVED_DIAGNOSTIC", geometry.provenance)
    }

    @Test
    fun rejectsInvalidObserverAndPropagatorRejectedEpoch() {
        assertEquals(
            BroadcastGeometryUnavailableReason.INVALID_OBSERVER,
            (EphemerisToEcefEnuCalculator.calculate(
                candidate,
                100_600.0,
                ObserverLocation(91.0, 0.0, 0.0)
            ) as BroadcastGeometryResult.Unavailable).reason
        )
        assertEquals(
            BroadcastGeometryUnavailableReason.PROPAGATION_REJECTED,
            (EphemerisToEcefEnuCalculator.calculate(
                candidate,
                Double.NaN,
                ObserverLocation(0.0, 0.0, 0.0)
            ) as BroadcastGeometryResult.Unavailable).reason
        )
    }

    @Test
    fun neverLabelsBroadcastGeometryAsPositionFix() {
        val geometry = (EphemerisToEcefEnuCalculator.calculate(
            candidate,
            100_600.0,
            ObserverLocation(37.0, -122.0, 0.02)
        ) as BroadcastGeometryResult.Available).geometry

        assertFalse(geometry.provenance.contains("POSITION"))
        assertTrue(geometry.rangeMeters > 0.0)
        assertTrue(geometry.azimuthDegrees in 0.0..<360.0)
        assertTrue(geometry.elevationDegrees in -90.0..90.0)
    }

    private companion object {
        val candidate = GalileoCedCandidate(
            "synthetic", 12, 5, 0, 1,
            GalileoCedWord.W1(5, 100000, .3, .01, 5440.0),
            GalileoCedWord.W2(5, 1.2, .97, .7, 1e-10),
            GalileoCedWord.W3(5, -8e-9, 0.0, -3e-6, 2e-6, -40.0, 20.0, 1),
            GalileoCedWord.W4(5, 12, -2e-7, 1e-7, 100020, 2e-4, -3e-12, 4e-18)
        )
    }
}
