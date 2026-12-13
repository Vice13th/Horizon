package horizon.observatory.astronomy.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GnssConstellationRegistryTest {
    @Test
    fun resolvesDocumentedAndroidConstellationRangesWithoutChangingRawIdentity() {
        val identities = listOf(
            RawGnssSignalIdentity(1, 32, 1_575_420_000.0) to "GPS 32",
            RawGnssSignalIdentity(2, 120, null) to "SBAS 120",
            RawGnssSignalIdentity(3, 24, null) to "GLONASS 24",
            RawGnssSignalIdentity(4, 202, null) to "QZSS 202",
            RawGnssSignalIdentity(5, 63, 1_561_098_000.0) to "BeiDou 63",
            RawGnssSignalIdentity(6, 36, null) to "Galileo 36",
            RawGnssSignalIdentity(7, 14, null) to "IRNSS 14"
        )

        identities.forEach { (raw, label) ->
            val result = GnssConstellationRegistry.resolve(raw)
            assertSame(raw, result.raw)
            assertEquals(GnssIdentityMappingState.MAPPED, result.mappingState)
            assertEquals(label, result.displayLabel)
        }
    }

    @Test
    fun preservesUnknownCodesAndOutOfRangeSvidsAsUnmappedRawLabels() {
        val unknownConstellation = GnssConstellationRegistry.resolve(
            RawGnssSignalIdentity(77, 900, null)
        )
        val outOfRangeSvid = GnssConstellationRegistry.resolve(
            RawGnssSignalIdentity(GnssConstellation.GALILEO.androidType, 100, null)
        )

        assertNull(unknownConstellation.constellation)
        assertEquals(GnssIdentityMappingState.UNKNOWN_CONSTELLATION, unknownConstellation.mappingState)
        assertEquals("UNK_C77_SV900", unknownConstellation.displayLabel)
        assertEquals(GnssIdentityMappingState.SVID_OUT_OF_DOCUMENTED_RANGE, outOfRangeSvid.mappingState)
        assertEquals("UNK_C6_SV100", outOfRangeSvid.displayLabel)
    }

    @Test
    fun glonassFrequencyChannelNumberConventionIsOnlyAnUnverifiedHint() {
        val result = GnssConstellationRegistry.resolve(
            RawGnssSignalIdentity(GnssConstellation.GLONASS.androidType, 107, 1_602_000_000.0)
        )

        assertEquals(GnssIdentityMappingState.GLONASS_FCN_ENCODED_UNVERIFIED, result.mappingState)
        assertEquals(7, result.glonassFrequencyChannelCandidate)
        assertEquals("UNK_C3_SV107", result.displayLabel)
    }

    @Test
    fun distinguishesActiveEvidenceExplicitPlaceholdersAndUnknownActivity() {
        assertEquals(GnssSignalActivity.ACTIVE_EVIDENCE, GnssSignalDiscovery.classify(row(cn0 = 0.1)))
        assertEquals(GnssSignalActivity.ACTIVE_EVIDENCE, GnssSignalDiscovery.classify(row(used = true)))
        assertEquals(GnssSignalActivity.ACTIVE_EVIDENCE, GnssSignalDiscovery.classify(row(navCount = 1)))
        assertEquals(
            GnssSignalActivity.INACTIVE_PLACEHOLDER,
            GnssSignalDiscovery.classify(row(cn0 = 0.0, used = false, navCount = 0))
        )
        assertEquals(
            GnssSignalActivity.INDETERMINATE,
            GnssSignalDiscovery.classify(row(cn0 = 0.0, used = null, navCount = 0))
        )
        assertEquals(
            GnssSignalActivity.INDETERMINATE,
            GnssSignalDiscovery.classify(row(cn0 = Double.NaN, used = false, navCount = 0))
        )
        assertEquals(
            GnssSignalActivity.INDETERMINATE,
            GnssSignalDiscovery.classify(row(cn0 = 0.0, used = false, navCount = 0, present = false))
        )
    }

    @Test
    fun summarizesOnlyUnmappedIdsAndRetainsRawFrequencyAndMessageTypeEvidence() {
        val summary = GnssSignalDiscovery.summarize(
            listOf(
                row(type = 1, svid = 225, cn0 = 0.0, used = false, navCount = 0, timestamp = 20),
                row(type = 1, svid = 225, frequency = 1_575_420_000.0, cn0 = 27.0, used = false,
                    navCount = 2, messageType = 0x7ffe, timestamp = 10),
                row(type = 6, svid = 1, cn0 = 35.0, used = true, navCount = 0)
            )
        )

        assertEquals(3, summary.observedRows)
        val signature = summary.unknownSignatures.single()
        assertEquals(1, signature.rawConstellationType)
        assertEquals(225, signature.rawSvid)
        assertEquals(2, signature.observations)
        assertEquals(1, signature.activeEvidenceObservations)
        assertEquals(1, signature.inactivePlaceholderObservations)
        assertEquals(10L, signature.firstMonotonicTimestampNs)
        assertEquals(20L, signature.lastMonotonicTimestampNs)
        assertEquals(listOf(1_575_420_000.0), signature.carrierFrequenciesHz)
        assertEquals(listOf(0x7ffe), signature.navigationMessageTypes)
        assertTrue(summary.unknownSignatures.all {
            it.rawConstellationType != GnssConstellation.GALILEO.androidType
        })
    }

    private fun row(
        type: Int = 77,
        svid: Int = 900,
        frequency: Double? = null,
        cn0: Double? = null,
        used: Boolean? = null,
        navCount: Int? = null,
        messageType: Int? = null,
        timestamp: Long? = null,
        present: Boolean = true
    ) = GnssSignalObservation(
        raw = RawGnssSignalIdentity(type, svid, frequency),
        cn0DbHz = cn0,
        usedInFix = used,
        navigationMessageCount = navCount,
        navigationMessageType = messageType,
        monotonicTimestampNs = timestamp,
        sourcePresent = present
    )
}
