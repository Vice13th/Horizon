package horizon.observatory.analysis.gnss

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class GnssNavigationMessageDecoderTest {
    @Test
    fun usesPackedWordTypeInsteadOfAndroidSubmessageIdAndIgnoresLastFourPaddingBits() {
        val result = inspect(payload = WORD_2)

        assertEquals(NavigationMessageFormat.GALILEO_INAV, result.format)
        assertEquals(NavigationReceiverParity.PASSED, result.parity)
        assertEquals(1, result.rawReceiverStatus)
        assertEquals(31, result.svid)
        assertEquals(15, result.messageId)
        assertEquals(9, result.submessageId)
        assertEquals(NavigationWordResult.GalileoNominalWord(2, iodNav = 677), result.word)
    }

    @Test
    fun decodesWordFiveGstAndPreservesReceiverRebuiltStatus() {
        val result = inspect(status = 2, payload = WORD_5)

        assertEquals(NavigationReceiverParity.REBUILT, result.parity)
        assertEquals(NavigationWordResult.GalileoNominalWord(5, gst = GalileoGst(4095, 604_799)), result.word)
    }

    @Test
    fun readsWordSixTowAcrossPageBoundaryWithoutInventingWeekNumber() {
        assertEquals(
            NavigationWordResult.GalileoNominalWord(6, gst = GalileoGst(null, 524_293)),
            inspect(payload = WORD_6).word
        )
        assertEquals(
            NavigationWordResult.GalileoNominalWord(6, gst = GalileoGst(null, 0)),
            inspect(payload = WORD_6_ZERO).word
        )
    }

    @Test
    fun leavesOutOfRangeGstUnavailable() {
        assertEquals(NavigationWordResult.GalileoNominalWord(5), inspect(payload = INVALID_WORD_5_TOW).word)
    }

    @Test
    fun classifiesSupportedIdentitiesAndKeepsUnknownAndroidCode() {
        val gps = inspect(type = 0x0101)
        val beiDou = inspect(type = 0x0501)
        val unknown = inspect(type = 0x7ffe)

        assertEquals(NavigationMessageFormat.GPS_L1_CA, gps.format)
        assertEquals(NavigationMessageFormat.BEIDOU_D1, beiDou.format)
        assertEquals(NavigationWordResult.Unavailable(NavigationWordUnavailableReason.DECODER_UNAVAILABLE), gps.word)
        assertEquals(0x7ffe, unknown.androidType)
        assertNull(unknown.format)
        assertEquals(NavigationWordResult.Unavailable(NavigationWordUnavailableReason.FORMAT_UNKNOWN), unknown.word)
    }

    @Test
    fun abstainsWhenReceiverParityIsUnavailable() {
        for (status in listOf(null, 0, 3)) {
            val result = inspect(status = status)
            assertEquals(status, result.rawReceiverStatus)
            assertEquals(NavigationReceiverParity.UNKNOWN, result.parity)
            assertEquals(NavigationWordResult.Unavailable(NavigationWordUnavailableReason.PARITY_UNKNOWN), result.word)
        }
    }

    @Test
    fun rejectsTruncatedMismatchedAndMalformedPayloads() {
        val truncated = Base64.getEncoder().encodeToString(ByteArray(28))
        val oversized = Base64.getEncoder().encodeToString(ByteArray(32))
        assertUnavailable(NavigationWordUnavailableReason.INVALID_LENGTH, inspect(length = 28, payload = truncated))
        assertUnavailable(NavigationWordUnavailableReason.INVALID_LENGTH, inspect(length = 32, payload = oversized))
        assertUnavailable(NavigationWordUnavailableReason.LENGTH_MISMATCH, inspect(length = 30))
        assertUnavailable(NavigationWordUnavailableReason.INVALID_BASE64, inspect(payload = "not-base64!"))
        assertUnavailable(NavigationWordUnavailableReason.PAYLOAD_MISSING, inspect(payload = null))
        assertUnavailable(NavigationWordUnavailableReason.RECORD_UNREADABLE, GnssNavigationMessageDecoder.inspect("{"))
    }

    @Test
    fun distinguishesAlertFromInconsistentPagePair() {
        assertUnavailable(NavigationWordUnavailableReason.ALERT_PAGE, inspect(payload = ALERT))
        assertUnavailable(NavigationWordUnavailableReason.PAGE_PAIR_INVALID, inspect(payload = MIXED_PAGE_TYPES))
        assertUnavailable(NavigationWordUnavailableReason.PAGE_PAIR_INVALID, inspect(payload = ODD_FIRST))
    }

    private fun assertUnavailable(reason: NavigationWordUnavailableReason, result: NavigationMessageInspection) {
        assertEquals(NavigationWordResult.Unavailable(reason), result.word)
    }

    private fun inspect(
        type: Int = 0x0601,
        status: Int? = 1,
        length: Int = 29,
        payload: String? = WORD_2
    ): NavigationMessageInspection = GnssNavigationMessageDecoder.inspect(
        JSONObject()
            .put("type", type)
            .put("status", status)
            .put("svid", 31)
            .put("messageId", 15)
            .put("submessageId", 9)
            .put("dataLength", length)
            .put("dataBase64", payload)
            .toString()
    )

    private companion object {
        // Synthetic packed Android pages from the ICD allocation tables.
        const val WORD_2 = "AqlAAAAAAAAAAAAAAAAgAAAAAAAAAAAAAAAAAAo="
        const val WORD_5 = "BQAAAAAAAAAAH/8nT+AgAAAAAAAAAAAAAAAAAAA="
        const val WORD_6 = "BgAAAAAAAAAAAAAAABAgAoAAAAAAAAAAAAAAAAY="
        const val WORD_6_ZERO = "BgAAAAAAAAAAAAAAAAAgAAAAAAAAAAAAAAAAAAA="
        const val INVALID_WORD_5_TOW = "BQAAAAAAAAAAAPcnUAAgAAAAAAAAAAAAAAAAAAA="
        const val ALERT = "QgAAAAAAAAAAAAAAAAAwAAAAAAAAAAAAAAAAAAA="
        const val MIXED_PAGE_TYPES = "AgAAAAAAAAAAAAAAAAAwAAAAAAAAAAAAAAAAAAA="
        const val ODD_FIRST = "ggAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
    }
}
