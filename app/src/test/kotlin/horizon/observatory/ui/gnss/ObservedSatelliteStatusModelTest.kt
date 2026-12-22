package horizon.observatory.ui.gnss

import horizon.observatory.domain.gnss.NavigationAssociation
import horizon.observatory.domain.gnss.SatelliteCorrelationKey
import horizon.observatory.domain.gnss.SatelliteEvidence
import horizon.observatory.domain.gnss.SatelliteEvidenceMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObservedSatelliteStatusModelTest {
    @Test
    fun resolvesKnownAndUnknownConstellationAndSvidIdentities() {
        val groups = ObservedSatelliteStatusModel.from(
            listOf(
                evidence(type = 1, svid = 3),
                evidence(type = 77, svid = 900),
                evidence(type = 6, svid = 100)
            )
        )

        assertEquals(listOf(1, 6, 77), groups.map { it.constellationType })
        assertEquals("GPS 3", groups[0].rows.single().identity)
        assertEquals("UNK_C6_SV100", groups[1].rows.single().identity)
        assertEquals("Unknown constellation 77", groups[2].label)
        assertEquals("UNK_C77_SV900", groups[2].rows.single().identity)
    }

    @Test
    fun missingCarrierAndMeasurementFieldsAreExplicitlyUnavailable() {
        val row = ObservedSatelliteStatusModel.from(
            listOf(evidence(type = 1, svid = 1))
        ).single().rows.single()

        assertEquals("UNAVAILABLE", row.carrierFrequency)
        assertEquals("UNKNOWN", row.carrierBand)
        assertEquals("UNAVAILABLE", row.cn0)
        assertEquals("UNAVAILABLE", row.elevation)
        assertEquals("UNAVAILABLE", row.azimuth)
        assertEquals("UNKNOWN", row.usedInFix)
        assertNull(row.carrierFrequencyHz)
    }

    @Test
    fun derivesCarrierBandOnlyFromRecordedFrequencyAndSortsGroupsAndRowsStably() {
        val input = listOf(
            evidence(type = 6, svid = 2, frequency = 1_207_140_000.0),
            evidence(type = 1, svid = 8, frequency = 1_575_420_000.0),
            evidence(type = 1, svid = 2, frequency = 1_575_420_000.0),
            evidence(type = 1, svid = 2, frequency = 1_176_450_000.0),
            evidence(type = 6, svid = 1, frequency = 1_575_420_000.0)
        )

        val formatted = ObservedSatelliteStatusModel.from(input)
        val shuffled = ObservedSatelliteStatusModel.from(input.reversed())

        assertEquals(listOf(1, 6), formatted.map { it.constellationType })
        assertEquals(
            listOf("GPS 2", "GPS 2", "GPS 8"),
            formatted.first().rows.map { it.identity }
        )
        assertEquals("L5 / E5a / B2a", formatted.first().rows[0].carrierBand)
        assertEquals("L1 / E1 / B1C", formatted.first().rows[1].carrierBand)
        assertEquals("L1 / E1 / B1C", formatted.last().rows[0].carrierBand)
        assertEquals("E5b / B2I", formatted.last().rows[1].carrierBand)
        assertEquals(formatted, shuffled)
    }

    private fun evidence(
        type: Int,
        svid: Int,
        frequency: Double? = null,
        cn0: Double? = null,
        elevation: Double? = null,
        azimuth: Double? = null,
        used: Boolean? = null
    ) = SatelliteEvidence(
        key = SatelliteCorrelationKey(type, svid, frequency?.toLong()),
        constellationType = type,
        svid = svid,
        carrierFrequencyHz = frequency,
        cn0DbHz = cn0,
        basebandCn0DbHz = null,
        elevationDegrees = elevation,
        azimuthDegrees = azimuth,
        usedInFix = used,
        measurementState = null,
        multipathIndicator = null,
        accumulatedDeltaRangeMeters = null,
        accumulatedDeltaRangeState = null,
        automaticGainControlLevelDb = null,
        navigationMessageCount = 0,
        navigationAssociation = NavigationAssociation.NOT_ASSOCIATED,
        lastNavigationMessageMonotonicTimestampNs = null,
        observationMonotonicTimestampNs = null,
        statusMonotonicTimestampNs = null,
        rawSequenceNumber = null,
        statusSequenceNumber = null,
        match = SatelliteEvidenceMatch.STATUS_ONLY
    )
}
