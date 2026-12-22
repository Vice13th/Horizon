package horizon.observatory.analysis.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalileoBroadcastSequenceDiagnosticsTest {
    @Test
    fun reportsIodChangeGapAndTimeRegressionWithoutSortingOrRepairingInput() {
        val result = GalileoBroadcastSequenceDiagnostics(maximumObservationGapNs = 5_000_000_000L).inspect(
            listOf(
                row(time = 10_000_000_000L, iod = 100),
                row(time = 17_000_000_001L, iod = 101),
                row(time = 16_000_000_000L, iod = 101)
            )
        )

        assertEquals(3, result.inputRows)
        assertEquals(
            listOf(
                GalileoSequenceFindingKind.IODNAV_CHANGED,
                GalileoSequenceFindingKind.OBSERVATION_GAP,
                GalileoSequenceFindingKind.MONOTONIC_TIME_REGRESSION
            ),
            result.findings.map { it.kind }
        )
        assertEquals(0, result.findings[0].previousRowIndex)
        assertEquals(10_000_000_000L, result.findings[0].previousMonotonicNs)
        assertTrue(result.findings.all { it.diagnosticOnly })
    }

    @Test
    fun keepsSessionsAndSatellitesSeparateAndDoesNotInventMissingTimeFindings() {
        val result = GalileoBroadcastSequenceDiagnostics(maximumObservationGapNs = 1L).inspect(
            listOf(
                row(session = "a", svid = 1, time = 10, iod = 1),
                row(session = "b", svid = 1, time = 20, iod = 2),
                row(session = "a", svid = 2, time = 30, iod = 3),
                row(session = "a", svid = 1, time = null, iod = 1)
            )
        )

        assertTrue(result.findings.isEmpty())
    }

    @Test
    fun reportsInvalidRowsInsteadOfSilentlyDroppingThem() {
        val result = GalileoBroadcastSequenceDiagnostics(maximumObservationGapNs = 1L).inspect(
            listOf(row(session = "", svid = 0, time = -1, iod = 2048, word = 11))
        )

        assertEquals(1, result.findings.size)
        assertEquals(GalileoSequenceFindingKind.INVALID_RECORD, result.findings.single().kind)
    }

    private fun row(
        session: String = "session-a",
        svid: Int = 12,
        time: Long?,
        iod: Int?,
        word: Int = 1
    ) = GalileoSequenceObservation(session, svid, time, iod, word)
}
