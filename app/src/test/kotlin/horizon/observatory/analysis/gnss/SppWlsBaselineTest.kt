package horizon.observatory.analysis.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class SppWlsBaselineTest {
    private fun syntheticObservations(): List<SppObservation> {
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
        return satellites.mapIndexed { i, s ->
            val range = sqrt((receiver[0] - s[0]) * (receiver[0] - s[0]) +
                (receiver[1] - s[1]) * (receiver[1] - s[1]) +
                (receiver[2] - s[2]) * (receiver[2] - s[2]))
            val sigma = 2.0 + i * 0.25
            val satClock = (i - 2) * 0.7
            val extra = if (i % 2 == 0) 1.25 else -0.5
            SppObservation(
                constellation = 1,
                svid = i + 1,
                pseudorangeMeters = range + clockBias - satClock + extra,
                satelliteEcefXMeters = s[0],
                satelliteEcefYMeters = s[1],
                satelliteEcefZMeters = s[2],
                sigmaMeters = sigma,
                satelliteClockCorrectionMeters = satClock,
                additionalCorrectionMeters = extra
            )
        }
    }

    private fun syntheticMultiConstellationObservations(constellationCount: Int): List<SppObservation> {
        require(constellationCount in 1..3)
        val constellations = listOf(1, 6, 5).take(constellationCount)
        val receiver = doubleArrayOf(1_113_194.9, -4_841_695.5, 3_985_350.2)
        val receiverClocks = mapOf(1 to 31_000.0, 6 to -47_000.0, 5 to 83_000.0)
        val satellites = listOf(
            doubleArrayOf(15_600_000.0, 7_540_000.0, 20_140_000.0),
            doubleArrayOf(-18_700_000.0, 2_750_000.0, 16_100_000.0),
            doubleArrayOf(17_800_000.0, -15_400_000.0, 5_600_000.0),
            doubleArrayOf(-2_100_000.0, -21_000_000.0, 14_300_000.0),
            doubleArrayOf(21_200_000.0, 13_100_000.0, -6_400_000.0),
            doubleArrayOf(-13_500_000.0, 17_900_000.0, -12_200_000.0)
        )
        return satellites.mapIndexed { index, satellite ->
            val constellation = constellations[index % constellationCount]
            val range = sqrt((receiver[0] - satellite[0]) * (receiver[0] - satellite[0]) +
                (receiver[1] - satellite[1]) * (receiver[1] - satellite[1]) +
                (receiver[2] - satellite[2]) * (receiver[2] - satellite[2]))
            val satelliteClock = (index - 2) * 0.7
            val correction = if (index % 2 == 0) 1.25 else -0.5
            SppObservation(
                constellation = constellation,
                svid = index + 1,
                pseudorangeMeters = range + receiverClocks.getValue(constellation) - satelliteClock + correction,
                satelliteEcefXMeters = satellite[0],
                satelliteEcefYMeters = satellite[1],
                satelliteEcefZMeters = satellite[2],
                sigmaMeters = 2.0 + index * 0.25,
                satelliteClockCorrectionMeters = satelliteClock,
                additionalCorrectionMeters = correction
            )
        }
    }

    @Test
    fun solvesSyntheticSingleConstellationEpochAndRecoversReceiverClock() {
        val expected = doubleArrayOf(1_113_194.9, -4_841_695.5, 3_985_350.2)
        val result = SppWlsBaseline().solve(syntheticObservations())
        assertEquals(SppStatus.SOLVED, result.status)
        assertNotNull(result.ecefXMeters)
        assertNotNull(result.receiverClockBiasMeters)
        assertTrue("x error=" + kotlin.math.abs(result.ecefXMeters!! - expected[0]) + "; residuals=" + result.residualsMeters, kotlin.math.abs(result.ecefXMeters!! - expected[0]) < 0.01)
        assertTrue("y error=" + kotlin.math.abs(result.ecefYMeters!! - expected[1]) + "; residuals=" + result.residualsMeters, kotlin.math.abs(result.ecefYMeters!! - expected[1]) < 0.01)
        assertTrue("z error=" + kotlin.math.abs(result.ecefZMeters!! - expected[2]) + "; residuals=" + result.residualsMeters, kotlin.math.abs(result.ecefZMeters!! - expected[2]) < 0.01)
        assertTrue(kotlin.math.abs(result.receiverClockBiasMeters!! - 74_000.0) < 0.01)
        assertEquals(4, result.stateDimension)
        assertEquals(74_000.0, result.receiverClockBiasMetersByConstellation.getValue(1), 0.01)
        assertTrue(result.outcomeVerified.not())
        assertTrue((result.weightedResidualRmsMeters ?: Double.POSITIVE_INFINITY) < 0.01)
    }

    @Test
    fun refusesToPublishWhenObservationCountIsBelowFour() {
        val result = SppWlsBaseline().solve(syntheticObservations().take(3))
        assertEquals(SppStatus.INSUFFICIENT_OBSERVATIONS, result.status)
        assertNull(result.ecefXMeters)
    }

    @Test
    fun refusesDuplicateSatelliteIdentities() {
        val observations = syntheticObservations().toMutableList()
        observations[1] = observations[1].copy(svid = observations[0].svid)
        val result = SppWlsBaseline().solve(observations)
        assertEquals(SppStatus.INVALID_OBSERVATIONS, result.status)
        assertNull(result.ecefXMeters)
    }

    @Test
    fun rejectsNonFinitePseudorangeInsteadOfSubstitutingZero() {
        val observations = syntheticObservations().toMutableList()
        observations[0] = observations[0].copy(pseudorangeMeters = Double.NaN)
        val result = SppWlsBaseline().solve(observations)
        assertEquals(SppStatus.INVALID_OBSERVATIONS, result.status)
        assertNull(result.ecefXMeters)
    }

    @Test
    fun solvesMixedConstellationsWithSeparateReceiverClockStates() {
        val result = SppWlsBaseline().solve(syntheticMultiConstellationObservations(2))

        assertEquals(SppStatus.SOLVED, result.status)
        assertEquals(5, result.stateDimension)
        assertNull(result.receiverClockBiasMeters)
        assertEquals(31_000.0, result.receiverClockBiasMetersByConstellation.getValue(1), 0.01)
        assertEquals(-47_000.0, result.receiverClockBiasMetersByConstellation.getValue(6), 0.01)
        assertTrue(result.residualRedundancyAvailable)
        assertTrue(kotlin.math.abs(result.ecefXMeters!! - 1_113_194.9) < 0.01)
        assertFalse(result.outcomeVerified)
    }

    @Test
    fun usesThreePlusActiveConstellationsForMinimumAndResidualRedundancy() {
        for (constellationCount in 1..3) {
            val observations = syntheticMultiConstellationObservations(constellationCount)
            val required = 3 + constellationCount
            val atMinimum = SppWlsBaseline().solve(observations.take(required))
            assertEquals(SppStatus.SOLVED, atMinimum.status)
            assertEquals(required, atMinimum.stateDimension)
            assertFalse(atMinimum.residualRedundancyAvailable)

            val belowMinimum = SppWlsBaseline().solve(observations.take(required - 1))
            assertEquals(SppStatus.INSUFFICIENT_OBSERVATIONS, belowMinimum.status)
            assertEquals(required, belowMinimum.stateDimension)
        }

        val redundant = SppWlsBaseline().solve(syntheticMultiConstellationObservations(2).take(6))
        assertEquals(SppStatus.SOLVED, redundant.status)
        assertTrue(redundant.residualRedundancyAvailable)
    }

    @Test
    fun rejectsDuplicateConstellationSvidEvenWhenSignalsDiffer() {
        val observations = syntheticMultiConstellationObservations(2).toMutableList()
        observations[1] = observations[1].copy(
            svid = observations[0].svid,
            constellation = observations[0].constellation
        )
        val result = SppWlsBaseline().solve(observations)

        assertEquals(SppStatus.INVALID_OBSERVATIONS, result.status)
        assertNull(result.ecefXMeters)
    }

    @Test
    fun doesNotPublishCoordinatesWhenResidualGateRejectsCandidate() {
        val observations = syntheticObservations().toMutableList()
        observations[0] = observations[0].copy(pseudorangeMeters = observations[0].pseudorangeMeters + 2_000.0)
        val result = SppWlsBaseline(SppWlsConfig(maximumNormalizedResidual = 0.1)).solve(observations)
        assertEquals(SppStatus.RESIDUAL_REJECTED, result.status)
        assertNull(result.ecefXMeters)
        assertNull(result.ecefYMeters)
        assertNull(result.ecefZMeters)
        assertNull(result.receiverClockBiasMeters)
        assertNotNull(result.maximumNormalizedResidual)
    }

    @Test
    fun doesNotPublishCoordinatesWhenSolverDoesNotConverge() {
        val result = SppWlsBaseline(SppWlsConfig(maximumIterations = 1)).solve(syntheticObservations())
        assertEquals(SppStatus.NO_CONVERGENCE, result.status)
        assertNull(result.ecefXMeters)
        assertNull(result.ecefYMeters)
        assertNull(result.ecefZMeters)
        assertNull(result.receiverClockBiasMeters)
    }

    @Test
    fun weightedResidualRmsIsMeasuredInMeters() {
        val observations = syntheticObservations().toMutableList()
        observations[0] = observations[0].copy(
            pseudorangeMeters = observations[0].pseudorangeMeters + 1.0
        )

        val result = SppWlsBaseline().solve(observations)
        assertEquals(SppStatus.SOLVED, result.status)

        val sumSquaredNormalizedResiduals = result.residualsMeters.indices.sumOf { i ->
            val normalized = result.residualsMeters[i] / observations[i].sigmaMeters
            normalized * normalized
        }
        val sumWeights = observations.sumOf { 1.0 / (it.sigmaMeters * it.sigmaMeters) }
        val expectedMeters = sqrt(sumSquaredNormalizedResiduals / sumWeights)

        assertEquals(expectedMeters, result.weightedResidualRmsMeters!!, 1e-10)
    }

    @Test
    fun fourObservationFitExplicitlyFlagsNoResidualRedundancyForOutlierDetection() {
        val observations = syntheticObservations().take(4).toMutableList()
        observations[0] = observations[0].copy(
            pseudorangeMeters = observations[0].pseudorangeMeters + 2_000.0
        )

        val result = SppWlsBaseline().solve(observations)

        assertEquals(SppStatus.SOLVED, result.status)
        assertFalse(result.residualRedundancyAvailable)
        assertFalse(result.outcomeVerified)
        assertTrue(result.reason.contains("no residual degrees of freedom"))
    }
}
