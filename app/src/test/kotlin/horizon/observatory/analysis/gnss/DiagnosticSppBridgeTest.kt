package horizon.observatory.analysis.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class DiagnosticSppBridgeTest {
    @Test
    fun delegatesCompatibleEcefSingleConstellationInputAndLabelsCandidateUnverified() {
        val request = request(observations = syntheticInputs())

        val result = DiagnosticSppBridge().solve(request)

        assertEquals(DiagnosticSppDisposition.SOLVED_CANDIDATE, result.disposition)
        assertNull(result.abstentionReason)
        assertEquals(DiagnosticSatelliteStateSource.SYNTHETIC_TEST_ONLY, result.stateSource)
        assertEquals("DIAGNOSTIC_UNVERIFIED", result.provenance)
        assertFalse(result.outcomeVerified)
        assertEquals(SppStatus.SOLVED, result.solverResult?.status)
        assertFalse(result.solverResult!!.outcomeVerified)
    }

    @Test
    fun abstainsForMixedConstellationsAndDuplicateSatelliteKeys() {
        val inputs = syntheticInputs()
        val mixed = inputs.mapIndexed { index, input ->
            if (index == 3) input.copy(satellite = input.satellite.copy(constellation = 6)) else input
        }
        assertEquals(
            DiagnosticSppAbstentionReason.MIXED_CONSTELLATIONS,
            DiagnosticSppBridge().solve(request(observations = mixed)).abstentionReason
        )
        val duplicate = inputs.mapIndexed { index, input ->
            if (index == 2) input.copy(satellite = input.satellite.copy(svid = inputs[0].satellite.svid)) else input
        }
        assertEquals(
            DiagnosticSppAbstentionReason.DUPLICATE_SATELLITE,
            DiagnosticSppBridge().solve(request(observations = duplicate)).abstentionReason
        )
    }

    @Test
    fun abstainsForIncompatibleTimeScaleOrStaleSatelliteState() {
        val inputs = syntheticInputs()
        val wrongScale = inputs.mapIndexed { index, input ->
            if (index == 0) input.copy(transmitEpoch = epoch(timeScale = DiagnosticTimeScale.GST)) else input
        }
        assertEquals(
            DiagnosticSppAbstentionReason.TIME_SCALE_MISMATCH,
            DiagnosticSppBridge().solve(request(observations = wrongScale)).abstentionReason
        )
        val stale = inputs.mapIndexed { index, input ->
            if (index == 0) input.copy(satelliteStateEpoch = epoch(week = 2199)) else input
        }
        assertEquals(
            DiagnosticSppAbstentionReason.SATELLITE_STATE_TOO_OLD,
            DiagnosticSppBridge().solve(request(observations = stale, maxAge = 0.1)).abstentionReason
        )
    }

    @Test
    fun rejectsMissingEpochAndNonEcefFrameWithoutInvokingSolver() {
        val inputs = syntheticInputs()
        assertEquals(
            DiagnosticSppAbstentionReason.MISSING_TRANSMIT_EPOCH,
            DiagnosticSppBridge().solve(
                request(observations = inputs.mapIndexed { index, input ->
                    if (index == 0) input.copy(transmitEpoch = null) else input
                })
            ).abstentionReason
        )
        assertEquals(
            DiagnosticSppAbstentionReason.NON_ECEF_SATELLITE_STATE,
            DiagnosticSppBridge().solve(
                request(observations = inputs.mapIndexed { index, input ->
                    if (index == 0) input.copy(coordinateFrame = DiagnosticCoordinateFrame.TEME) else input
                })
            ).abstentionReason
        )
    }

    @Test
    fun rejectsInvalidSigmaAndUnsupportedEpochBeforeSolver() {
        val inputs = syntheticInputs().mapIndexed { index, input ->
            if (index == 0) input.copy(sigmaMeters = 0.0) else input
        }
        assertEquals(
            DiagnosticSppAbstentionReason.INVALID_MEASUREMENT,
            DiagnosticSppBridge().solve(request(observations = inputs)).abstentionReason
        )
        assertEquals(
            DiagnosticSppAbstentionReason.UNKNOWN_TIME_SCALE,
            DiagnosticSppBridge().solve(
                request(observations = syntheticInputs(), timeScale = DiagnosticTimeScale.UNKNOWN)
            ).abstentionReason
        )
        assertTrue(DiagnosticSppBridge().solve(request(observations = syntheticInputs().take(3)))
            .abstentionReason == DiagnosticSppAbstentionReason.INSUFFICIENT_OBSERVATIONS)
    }

    private fun request(
        observations: List<DiagnosticSppObservation>,
        timeScale: DiagnosticTimeScale = DiagnosticTimeScale.GPS,
        maxAge: Double = 0.01
    ) = DiagnosticSppRequest(
        receiverMonotonicNs = 10_000_000_000L,
        receiverTimeScale = timeScale,
        observations = observations,
        maximumStateAgeSeconds = maxAge
    )

    private fun epoch(
        week: Long = 2200,
        tow: Double = 100_000.0,
        timeScale: DiagnosticTimeScale = DiagnosticTimeScale.GPS
    ) = DiagnosticNavigationEpoch(week, tow, timeScale)

    private fun syntheticInputs(): List<DiagnosticSppObservation> {
        val receiver = doubleArrayOf(1_113_194.9, -4_841_695.5, 3_985_350.2)
        val satellites = listOf(
            doubleArrayOf(15_600_000.0, 7_540_000.0, 20_140_000.0),
            doubleArrayOf(-18_700_000.0, 2_750_000.0, 16_100_000.0),
            doubleArrayOf(17_800_000.0, -15_400_000.0, 5_600_000.0),
            doubleArrayOf(-2_100_000.0, -21_000_000.0, 14_300_000.0),
            doubleArrayOf(21_200_000.0, 13_100_000.0, -6_400_000.0),
            doubleArrayOf(-13_500_000.0, 17_900_000.0, -12_200_000.0)
        )
        return satellites.mapIndexed { index, position ->
            val range = sqrt((receiver[0] - position[0]) * (receiver[0] - position[0]) +
                (receiver[1] - position[1]) * (receiver[1] - position[1]) +
                (receiver[2] - position[2]) * (receiver[2] - position[2]))
            val clock = (index - 2) * 0.7
            val correction = if (index % 2 == 0) 1.25 else -0.5
            val satellite = SppObservation(
                constellation = 1,
                svid = index + 1,
                pseudorangeMeters = range + 74_000.0 - clock + correction,
                satelliteEcefXMeters = position[0],
                satelliteEcefYMeters = position[1],
                satelliteEcefZMeters = position[2],
                sigmaMeters = 2.0 + index * 0.25,
                satelliteClockCorrectionMeters = clock,
                additionalCorrectionMeters = correction
            )
            DiagnosticSppObservation(
                pseudorangeMeters = satellite.pseudorangeMeters,
                sigmaMeters = satellite.sigmaMeters,
                satellite = satellite,
                coordinateFrame = DiagnosticCoordinateFrame.ECEF,
                measurementTimeScale = DiagnosticTimeScale.GPS,
                transmitEpoch = epoch(),
                satelliteStateEpoch = epoch(),
                stateSource = DiagnosticSatelliteStateSource.SYNTHETIC_TEST_ONLY
            )
        }
    }
}
