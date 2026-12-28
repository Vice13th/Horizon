package horizon.observatory.ui

import android.location.GnssNavigationMessage
import horizon.observatory.resilience.ConstellationNavDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavDecoderPanelTest {
    private companion object {
        const val GALILEO_WN_BIT_OFFSET = 75
        const val GALILEO_TOW_BIT_OFFSET = 87
    }

    private fun setBits(data: ByteArray, at: Int, width: Int, value: Int) {
        for (offset in 0 until width) {
            val bit = at + offset
            val on = (value ushr (width - offset - 1) and 1) == 1
            if (on) data[bit / 8] = (data[bit / 8].toInt() or (1 shl (7 - bit % 8))).toByte()
        }
    }

    @Test
    fun reportsReceiverParityStatusWithoutPromotingUnknownToPassed() {
        assertEquals(
            ConstellationNavDecoder.ReceiverParityStatus.PASSED,
            ConstellationNavDecoder.receiverParityStatus(GnssNavigationMessage.STATUS_PARITY_PASSED)
        )
        assertEquals(
            ConstellationNavDecoder.ReceiverParityStatus.REBUILT,
            ConstellationNavDecoder.receiverParityStatus(GnssNavigationMessage.STATUS_PARITY_REBUILT)
        )
        assertEquals(
            ConstellationNavDecoder.ReceiverParityStatus.UNKNOWN,
            ConstellationNavDecoder.receiverParityStatus(GnssNavigationMessage.STATUS_UNKNOWN)
        )
        assertEquals(
            ConstellationNavDecoder.ReceiverParityStatus.UNKNOWN,
            ConstellationNavDecoder.receiverParityStatus(Int.MIN_VALUE)
        )
    }

    @Test
    fun emptyAndShortPayloadsAreExplicitlyUnavailable() {
        val empty = ConstellationNavDecoder.decode(0x0101, ByteArray(0))
        assertEquals("GPS L1 C/A", empty.signal)
        assertTrue(empty.detail.contains("unavailable: empty navigation payload"))

        val short = ConstellationNavDecoder.decode(0x0102, ByteArray(37))
        assertEquals("GPS L2 CNAV", short.signal)
        assertTrue(short.detail.contains("short message (37 bytes; 38 bytes required)"))
    }

    @Test
    fun gpsInvalidPreambleDoesNotClaimDecodedTime() {
        val result = ConstellationNavDecoder.decode(0x0101, ByteArray(40))
        assertEquals("GPS L1 C/A", result.signal)
        assertEquals("bad preamble", result.detail)
    }

    @Test
    fun gpsLnavExposesPartialLocalHowParityValidation() {
        val data = ByteArray(40)
        val tlm = 0x8B shl 22
        val howData = (10 shl 7) or (3 shl 2)
        val masks = intArrayOf(
            0xBB1F3480.toInt(), 0x5D8F9A40, 0xAEC7CD00.toInt(),
            0x5763E680, 0x6BB1F340, 0x8B7A89C0.toInt()
        )
        val parity = masks.fold(0) { value, mask ->
            (value shl 1) or (Integer.bitCount((howData shl 6) and mask) and 1)
        }
        val how = (howData shl 6) or parity
        setBits(data, 2, 30, tlm)
        setBits(data, 34, 30, how)

        val result = ConstellationNavDecoder.decode(0x0101, data)
        assertEquals(3, result.decodedFields.first { it.first == "Subframe" }.second.toInt())
        assertEquals("60 s", result.decodedFields.first { it.first == "TOW" }.second)
        assertTrue(result.detail.contains("partial/local HOW parity check"))
        assertTrue(result.decodedFields.any { it.second.contains("partial/local check") })
    }

    @Test
    fun gpsCnavDecodesOnlyPresentHeaderFields() {
        val data = ByteArray(38)
        setBits(data, 0, 8, 0x8B)
        setBits(data, 14, 6, 7)
        setBits(data, 20, 17, 10)

        val result = ConstellationNavDecoder.decode(0x0102, data)
        assertEquals("GPS L2 CNAV", result.signal)
        assertEquals("message type 7 · TOW 60 s", result.detail)
    }

    @Test
    fun galileoIcdBitVectorExtractsWnAndTowFromWordTypeFive() {
        val data = ByteArray(29)
        setBits(data, 1, 1, 0)
        setBits(data, 2, 6, 5)
        // Galileo OS SIS ICD Issue 2.3, Table 46: WN/TOW payload offsets 73/85 plus the two-bit I/NAV page-part header; asymmetric values catch bit-order mistakes.
        setBits(data, GALILEO_WN_BIT_OFFSET, 12, 0xABC)
        setBits(data, GALILEO_TOW_BIT_OFFSET, 20, 0xABCDE)

        val result = ConstellationNavDecoder.decode(0x0601, data)
        assertEquals("Galileo I/NAV", result.signal)
        assertEquals("word type 5 · WN 2748 · TOW 703710 s", result.detail)
        assertEquals(
            listOf(
                "Word type" to "5",
                "WN (header field)" to "2748",
                "TOW (header field)" to "703710 s"
            ),
            result.decodedFields
        )
    }

    @Test
    fun galileoNonTypeFiveWordDoesNotExposeWeekOrTow() {
        val data = ByteArray(29)
        setBits(data, 1, 1, 0)
        setBits(data, 2, 6, 4)
        setBits(data, GALILEO_WN_BIT_OFFSET, 12, 0xABC)
        setBits(data, GALILEO_TOW_BIT_OFFSET, 20, 0xABCDE)

        val result = ConstellationNavDecoder.decode(0x0601, data)
        assertEquals("word type 4", result.detail)
        assertTrue(result.decodedFields.none { it.first.startsWith("WN") || it.first.startsWith("TOW") })
    }

    @Test
    fun beidouD1AndD2AreSeparateExplicitlyUnsupportedLayouts() {
        val d1 = ConstellationNavDecoder.decode(0x0501, ByteArray(40))
        val d2 = ConstellationNavDecoder.decode(0x0502, ByteArray(40))

        assertEquals("UNSUPPORTED", d1.decodeStatus)
        assertEquals("UNSUPPORTED", d2.decodeStatus)
        assertTrue(d1.detail.contains("D1"))
        assertTrue(d2.detail.contains("D2"))
        assertTrue(d1.decodedFields.isEmpty())
        assertTrue(d2.decodedFields.isEmpty())
    }

    @Test
    fun glonassOnlyLabelsTheDisplayedStringHeaderValue() {
        val data = ByteArray(11)
        setBits(data, 1, 4, 9)

        val result = ConstellationNavDecoder.decode(0x0301, data)

        assertTrue(result.detail.contains("header value 9"))
        assertTrue(result.detail.contains("85-bit string not decoded"))
        assertEquals(listOf("String header value" to "9"), result.decodedFields)
    }

    @Test
    fun unsupportedFormatsNeverInventEphemerisOrOrbitFields() {
        val gpsL1c = ConstellationNavDecoder.decode(0x0104, ByteArray(40))
        val bdsCnav1 = ConstellationNavDecoder.decode(0x0503, ByteArray(40))
        val bdsCnav2 = ConstellationNavDecoder.decode(0x0504, ByteArray(40))
        val navicL5 = ConstellationNavDecoder.decode(0x0702, ByteArray(40))
        val navicL1 = ConstellationNavDecoder.decode(0x0703, ByteArray(40))
        listOf(gpsL1c, bdsCnav1, bdsCnav2, navicL5, navicL1).forEach { unsupported ->
            assertEquals("UNSUPPORTED", unsupported.decodeStatus)
            assertTrue(unsupported.decodedFields.isEmpty())
            assertTrue(unsupported.detail.contains("unavailable"))
        }
        assertEquals("NavIC L5", navicL5.signal)
        assertEquals("NavIC L1", navicL1.signal)

        val unknown = ConstellationNavDecoder.decode(0x7FFE, ByteArray(16))
        assertEquals("Type 32766", unknown.signal)
        assertTrue(unknown.detail.contains("unknown navigation message type"))
        assertTrue(unknown.detail.contains("fields unavailable"))
    }

    @Test
    fun gpsL5CnavUsesTheSameHeaderContractAsL2Cnav() {
        val data = ByteArray(38)
        setBits(data, 0, 8, 0x8B)
        setBits(data, 14, 6, 9)
        setBits(data, 20, 17, 12)

        val result = ConstellationNavDecoder.decode(0x0103, data)

        assertEquals("GPS L5 CNAV", result.signal)
        assertEquals(
            listOf("Message type" to "9", "TOW" to "72 s"),
            result.decodedFields
        )
    }

    @Test
    fun sbasChecksPreambleAndExtractsOnlyMessageType() {
        val data = ByteArray(32)
        setBits(data, 0, 8, 0x53)
        setBits(data, 8, 6, 42)

        val result = ConstellationNavDecoder.decode(0x0201, data)
        val invalid = ConstellationNavDecoder.decode(0x0201, ByteArray(32))

        assertEquals("SBAS L1", result.signal)
        assertEquals(listOf("Message type" to "42"), result.decodedFields)
        assertEquals("INVALID", invalid.decodeStatus)
        assertTrue(invalid.detail.contains("bad preamble"))
    }

    @Test
    fun qzssL1CaUsesTheSamePartialLnavHowCheck() {
        val data = ByteArray(40)
        val tlm = 0x8B shl 22
        val howData = (12 shl 7) or (2 shl 2)
        val masks = intArrayOf(
            0xBB1F3480.toInt(), 0x5D8F9A40, 0xAEC7CD00.toInt(),
            0x5763E680, 0x6BB1F340, 0x8B7A89C0.toInt()
        )
        val parity = masks.fold(0) { value, mask ->
            (value shl 1) or (Integer.bitCount((howData shl 6) and mask) and 1)
        }
        val how = (howData shl 6) or parity
        setBits(data, 2, 30, tlm)
        setBits(data, 34, 30, how)

        val result = ConstellationNavDecoder.decode(0x0401, data)

        assertEquals("QZSS L1 C/A", result.signal)
        assertEquals("2", result.decodedFields.first { it.first == "Subframe" }.second)
        assertEquals("72 s", result.decodedFields.first { it.first == "TOW" }.second)
        assertTrue(result.detail.contains("partial/local HOW parity check"))
    }

    @Test
    fun galileoFnavExtractsPageTypeOnly() {
        val data = ByteArray(30)
        setBits(data, 0, 6, 17)

        val result = ConstellationNavDecoder.decode(0x0602, data)

        assertEquals("Galileo F/NAV", result.signal)
        assertEquals(listOf("Page type" to "17"), result.decodedFields)
    }

    @Test
    fun navicLegacyL5CaRequiresACompleteAndroidHalSubframe() {
        val short = ConstellationNavDecoder.decode(0x0701, ByteArray(39))
        assertEquals("UNAVAILABLE", short.decodeStatus)

        val data = ByteArray(40)
        setBits(data, 27, 2, 2)
        setBits(data, 8, 17, 42)

        val result = ConstellationNavDecoder.decode(0x0701, data)

        assertEquals("NavIC L5 C/A", result.signal)
        assertEquals("3", result.decodedFields.first { it.first == "Subframe" }.second)
        assertEquals("504 s", result.decodedFields.first { it.first == "TOWC" }.second)
    }

    @Test
    fun androidNavigationIdentityUsesOnlyExposedMetadata() {
        assertEquals(
            "messageId=3 · submessageId=7",
            ConstellationNavDecoder.navigationMessageIdentity(3, 7)
        )
    }

    @Test
    fun reportAdapterPreservesAndroidMetadataRawBytesAndDecodedFields() {
        val data = ByteArray(38)
        setBits(data, 0, 8, 0x8B)
        setBits(data, 14, 6, 7)
        setBits(data, 20, 17, 10)

        val entry = ConstellationNavDecoder.toDocumentEntry(
            type = 0x0102,
            svid = 12,
            messageId = 4,
            submessageId = 2,
            status = GnssNavigationMessage.STATUS_PARITY_REBUILT,
            data = data,
            callbackReceivedAtUtcMs = 1234L
        )

        assertEquals(1234L, entry.callbackReceivedAtUtcMs)
        assertEquals("GPS", entry.constellation)
        assertEquals(12, entry.svid)
        assertTrue(entry.messageType.contains("Android type=258"))
        assertEquals("4", entry.messageId)
        assertEquals("2", entry.submessageId)
        assertTrue(entry.receiverParityStatus.contains("2"))
        assertEquals("PARTIAL", entry.decodeStatus)
        assertEquals(listOf("Message type" to "7", "TOW" to "60 s"), entry.decodedFields)
        assertTrue(entry.rawDataHex!!.startsWith("8B"))
    }

    @Test
    fun reportUsesEveryRetainedEntryAndIncludesDecoderLimitations() {
        val first = ConstellationNavDecoder.toDocumentEntry(
            type = 0x0301,
            svid = 3,
            messageId = 1,
            submessageId = 4,
            status = GnssNavigationMessage.STATUS_UNKNOWN,
            data = ByteArray(11),
            callbackReceivedAtUtcMs = 100L
        )
        val second = ConstellationNavDecoder.toDocumentEntry(
            type = 0x7FFE,
            svid = 9,
            messageId = -1,
            submessageId = -1,
            status = GnssNavigationMessage.STATUS_UNKNOWN,
            data = byteArrayOf(1, 2),
            callbackReceivedAtUtcMs = 200L
        )

        val report = ConstellationNavDecoder.reportDocument(listOf(first, second), 300L)

        assertEquals(300L, report.generatedAtUtcMs)
        assertEquals(listOf(first, second), report.entries)
        assertTrue(report.coverageNotes.isNotEmpty())
        assertTrue(report.coverageNotes.any { it.contains("ephemeris") })
        assertTrue(report.coverageNotes.any { it.contains("Synthetic unit fixtures exercise") })
        assertTrue(report.coverageNotes.any { it.contains("not official-ICD known-answer vectors") })
        assertTrue(report.coverageNotes.any { it.contains("0x0702/0x0703") })
    }
}