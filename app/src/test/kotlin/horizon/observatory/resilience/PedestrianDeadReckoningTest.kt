package horizon.observatory.resilience

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PedestrianDeadReckoningTest {
    @Test
    fun cardinalHeadingsAdvanceRelativeEnuPosition() {
        val pdr = PedestrianDeadReckoning(strideLengthM = 0.8)
        pdr.recordStep(0.0)
        pdr.recordStep(90.0)
        val result = pdr.snapshot()

        assertEquals(2, result.totalSteps)
        assertEquals(2, result.locatedSteps)
        assertEquals(0, result.unlocatedSteps)
        assertEquals(0.8, result.northM, 1e-9)
        assertEquals(0.8, result.eastM, 1e-9)
        assertEquals(1.13137085, result.distanceFromOriginM, 1e-7)
    }

    @Test
    fun missingOrInvalidHeadingCountsButDoesNotInventMovement() {
        val pdr = PedestrianDeadReckoning()
        pdr.recordStep(null)
        pdr.recordStep(Double.NaN)
        pdr.recordStep(Double.POSITIVE_INFINITY)
        val result = pdr.snapshot()

        assertEquals(3, result.totalSteps)
        assertEquals(0, result.locatedSteps)
        assertEquals(3, result.unlocatedSteps)
        assertEquals(0.0, result.distanceFromOriginM, 0.0)
        assertEquals(1, result.track.size)
    }

    @Test
    fun changingStrideOnlyChangesFutureSteps() {
        val pdr = PedestrianDeadReckoning(strideLengthM = 0.5)
        pdr.recordStep(0.0)
        pdr.setStrideLength(1.0)
        pdr.recordStep(0.0)

        assertEquals(1.5, pdr.snapshot().northM, 1e-9)
        assertEquals(1.0, pdr.snapshot().strideLengthM, 0.0)
    }

    @Test
    fun resetReturnsToRelativeOriginAndClearsCounters() {
        val pdr = PedestrianDeadReckoning()
        pdr.recordStep(45.0)
        pdr.recordStep(null)
        pdr.reset()
        val result = pdr.snapshot()

        assertEquals(0, result.totalSteps)
        assertEquals(0, result.locatedSteps)
        assertEquals(0, result.unlocatedSteps)
        assertEquals(0.0, result.eastM, 0.0)
        assertEquals(0.0, result.northM, 0.0)
        assertEquals(1, result.track.size)
    }

    @Test
    fun trackHistoryIsBoundedWhilePositionKeepsAccumulating() {
        val pdr = PedestrianDeadReckoning(maxTrackPoints = 3)
        repeat(5) { pdr.recordStep(0.0) }
        val result = pdr.snapshot()

        assertEquals(3, result.track.size)
        assertEquals(5 * PedestrianDeadReckoning.DEFAULT_STRIDE_LENGTH_M, result.northM, 1e-9)
        assertTrue(result.track.last().northM == result.northM)
    }

    @Test
    fun rejectsInvalidStrideAndTrackBounds() {
        assertThrows(IllegalArgumentException::class.java) {
            PedestrianDeadReckoning(strideLengthM = Double.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PedestrianDeadReckoning(strideLengthM = 1.3)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PedestrianDeadReckoning(maxTrackPoints = 1)
        }
    }
}
