package horizon.observatory.domain.coordinate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoordinateDistanceTest {
    @Test fun identicalCoordinatesHaveZeroDistance() {
        assertEquals(0.0, CoordinateDistance.haversineMeters(50.0, 8.0, 50.0, 8.0)!!, 1e-6)
    }

    @Test fun oneDegreeAtEquatorIsApproximately111Point2Km() {
        assertEquals(111_195.0, CoordinateDistance.haversineMeters(0.0, 0.0, 0.0, 1.0)!!, 2.0)
    }

    @Test fun antimeridianUsesShortestSurfaceDistance() {
        val distance = CoordinateDistance.haversineMeters(0.0, 179.9, 0.0, -179.9)!!
        assertTrue(distance in 22_000.0..22_300.0)
    }

    @Test fun invalidCoordinatesReturnNull() {
        assertNull(CoordinateDistance.haversineMeters(91.0, 0.0, 0.0, 0.0))
        assertNull(CoordinateDistance.haversineMeters(0.0, Double.NaN, 0.0, 0.0))
    }
}
