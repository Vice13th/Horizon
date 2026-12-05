package horizon.observatory.analysis.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class SppWlsQrStabilityTest {
    private fun wellConditionedObservations(): List<SppObservation> {
        val receiver = doubleArrayOf(1_113_194.9, -4_841_695.5, 3_985_350.2)
        val clockBias = 74_000.0
        val satellites = listOf(
            doubleArrayOf(15_600_000.0, 7_540_000.0, 20_140_000.0),
            doubleArrayOf(-18_700_000.0, 2_750_000.0, 16_100_000.0),
            doubleArrayOf(17_800_000.0, -15_400_000.0, 5_600_000.0),
            doubleArrayOf(-2_100_000.0, -21_000_000.0, 14_300_000.0),
            doubleArrayOf(21_200_000.0, 13_100_000.0, -6_400_000.0),
            doubleArrayOf(-13_500_000.0, 17_900_000.0, -12_200_000.0)
        )
        return satellites.mapIndexed { i, satellite ->
            val range = sqrt(
                (receiver[0] - satellite[0]) * (receiver[0] - satellite[0]) +
                    (receiver[1] - satellite[1]) * (receiver[1] - satellite[1]) +
                    (receiver[2] - satellite[2]) * (receiver[2] - satellite[2])
            )
            val satelliteClock = (i - 2) * 0.7
            val correction = if (i % 2 == 0) 1.25 else -0.5
            SppObservation(
                constellation = 1,
                svid = i + 1,
                pseudorangeMeters = range + clockBias - satelliteClock + correction,
                satelliteEcefXMeters = satellite[0],
                satelliteEcefYMeters = satellite[1],
                satelliteEcefZMeters = satellite[2],
                sigmaMeters = 2.0 + i * 0.25,
                satelliteClockCorrectionMeters = satelliteClock,
                additionalCorrectionMeters = correction
            )
        }
    }

    private fun nearCollinearObservations(spread: Double): List<SppObservation> =
        (0 until 6).map { index ->
            val y = spread * (index - 2.5)
            val z = spread * ((index % 3) - 1)
            val norm = sqrt(1.0 + y * y + z * z)
            val satellite = doubleArrayOf(
                20_000_000.0 / norm,
                20_000_000.0 * y / norm,
                20_000_000.0 * z / norm
            )
            SppObservation(
                constellation = 1,
                svid = index + 1,
                pseudorangeMeters = 20_074_000.0,
                satelliteEcefXMeters = satellite[0],
                satelliteEcefYMeters = satellite[1],
                satelliteEcefZMeters = satellite[2],
                sigmaMeters = 2.0 + index * 0.25
            )
        }

    @Test
    fun reportsNumericalRankAndTwoNormConditionFromWeightedDesignMatrix() {
        val expectedReceiver = doubleArrayOf(1_113_194.9, -4_841_695.5, 3_985_350.2)
        val result = SppWlsBaseline().solve(
            wellConditionedObservations(),
            doubleArrayOf(expectedReceiver[0], expectedReceiver[1], expectedReceiver[2], 74_000.0)
        )

        assertEquals(SppStatus.SOLVED, result.status)
        assertEquals(4, result.matrixRank)
        assertEquals(2.9102137406627246, result.conditionNumber2!!, 1e-8)
    }

    @Test
    fun rejectsRankDeficientGeometryAndReportsNumericalRank() {
        val result = SppWlsBaseline().solve(nearCollinearObservations(spread = 0.0))

        assertEquals(SppStatus.SINGULAR_GEOMETRY, result.status)
        assertEquals(1, result.matrixRank)
        assertNull(result.conditionNumber2)
        assertNull(result.ecefXMeters)
    }

    @Test
    fun rejectsIllConditionedGeometryUsingActualTwoNormConditionNumber() {
        val result = SppWlsBaseline(
            SppWlsConfig(maximumConditionNumber2 = 1e10)
        ).solve(nearCollinearObservations(spread = 1e-6))

        assertEquals(SppStatus.SINGULAR_GEOMETRY, result.status)
        assertEquals(4, result.matrixRank)
        assertTrue((result.conditionNumber2 ?: 0.0) > 1e12)
        assertNull(result.ecefXMeters)
    }
}
