package horizon.observatory.analysis.gnss

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun crcQualifiesAndAssociatesWordFiveAndSixInOneWindow() {
        val word5 = crcQualifiedGalileoPage(wordType = 5, week = 4095, tow = 604799)
        val word6 = crcQualifiedGalileoPage(wordType = 6, week = null, tow = 604799)
        val summary = GstNavigationAssembler.screen(listOf(
            GstNavigationRecord("session-a", 1_000_000_000L, word5),
            GstNavigationRecord("session-a", 2_000_000_000L, word6)
        ))

        assertEquals(2, summary.rows)
        assertEquals(2, summary.crcMatches)
        assertEquals(0, summary.crcMismatches)
        assertEquals(0, summary.conflicts)
        val candidate = summary.candidates.single()
        assertEquals(4095, candidate.weekNumberModulo4096)
        assertEquals(604799, candidate.towSeconds)
        assertEquals(31, candidate.svid)
    }

    @Test
    fun assemblerRejectsDifferentSvidsUnqualifiedCrcAndTows() {
        val word5 = crcQualifiedGalileoPage(wordType = 5, week = 4095, tow = 604799)
        val word6 = crcQualifiedGalileoPage(wordType = 6, week = null, tow = 604798)
        val summary = GstNavigationAssembler.screen(listOf(
            GstNavigationRecord("session-a", 1_000_000_000L, word5),
            GstNavigationRecord("session-a", 2_000_000_000L, word6)
        ))
        assertTrue(summary.candidates.isEmpty())

        val bad = Base64.getDecoder().decode(word5.let {
            org.json.JSONObject(it).getString("dataBase64")
        }).copyOf()
        bad[8] = (bad[8].toInt() xor 1).toByte()
        val badPayload = org.json.JSONObject()
            .put("type", 0x0601).put("status", 1).put("svid", 31)
            .put("messageId", 15).put("submessageId", 9)
            .put("dataLength", 29)
            .put("dataBase64", Base64.getEncoder().encodeToString(bad)).toString()
        val badSummary = GstNavigationAssembler.screen(listOf(
            GstNavigationRecord("session-a", 1_000_000_000L, badPayload)
        ))
        assertEquals(1, badSummary.crcMismatches)
        assertTrue(badSummary.candidates.isEmpty())
    }

    @Test
    fun assemblerSeparatesSessionsSatellitesAndExpiredWindows() {
        val word5 = crcQualifiedGalileoPage(wordType = 5, week = 4095, tow = 604799)
        val word6Same = crcQualifiedGalileoPage(wordType = 6, week = null, tow = 604799)
        val word6OtherSvid = crcQualifiedGalileoPage(wordType = 6, week = null, tow = 604799, svid = 30)

        val differentSession = GstNavigationAssembler.screen(listOf(
            GstNavigationRecord("session-a", 1_000_000_000L, word5),
            GstNavigationRecord("session-b", 2_000_000_000L, word6Same)
        ))
        val differentSvid = GstNavigationAssembler.screen(listOf(
            GstNavigationRecord("session-a", 1_000_000_000L, word5),
            GstNavigationRecord("session-a", 2_000_000_000L, word6OtherSvid)
        ))
        val expiredWindow = GstNavigationAssembler.screen(listOf(
            GstNavigationRecord("session-a", 1_000_000_000L, word5),
            GstNavigationRecord("session-a", 1_000_000_000L + GstNavigationAssembler.WINDOW_NS + 1, word6Same)
        ))

        assertTrue(differentSession.candidates.isEmpty())
        assertTrue(differentSvid.candidates.isEmpty())
        assertTrue(expiredWindow.candidates.isEmpty())
    }

    @Test
    fun assemblerRejectsConflictingWordFiveValues() {
        val word5 = crcQualifiedGalileoPage(wordType = 5, week = 4095, tow = 604799)
        val conflictingWord5 = crcQualifiedGalileoPage(wordType = 5, week = 4094, tow = 604799)
        val word6 = crcQualifiedGalileoPage(wordType = 6, week = null, tow = 604799)
        val summary = GstNavigationAssembler.screen(listOf(
            GstNavigationRecord("session-a", 1_000_000_000L, word5),
            GstNavigationRecord("session-a", 2_000_000_000L, conflictingWord5),
            GstNavigationRecord("session-a", 3_000_000_000L, word6)
        ))

        assertEquals(1, summary.conflicts)
        assertTrue(summary.candidates.isEmpty())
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
        fun crcQualifiedGalileoPage(wordType: Int, week: Int?, tow: Int, svid: Int = 31): String {
            val bytes = ByteArray(29)
            fun setBit(offset: Int, value: Int) {
                val mask = 1 shl (7 - offset % 8)
                if (value != 0) bytes[offset / 8] = (bytes[offset / 8].toInt() or mask).toByte()
                else bytes[offset / 8] = (bytes[offset / 8].toInt() and mask.inv()).toByte()
            }
            fun setLogical(offset: Int, length: Int, value: Int) {
                for (index in 0 until length) {
                    val logical = offset + index
                    val packed = if (logical < 112) logical + 2 else logical + 4
                    setBit(packed, (value ushr (length - 1 - index)) and 1)
                }
            }

            setBit(0, 0)
            setBit(114, 1)
            setBit(1, 0)
            setBit(115, 0)
            setLogical(0, 6, wordType)
            if (week != null) setLogical(73, 12, week)
            setLogical(if (wordType == 5) 85 else 105, 20, tow)

            var remainder = 0
            for (index in 0 until 220) {
                remainder = (remainder shl 1) or ((bytes[index / 8].toInt() ushr (7 - index % 8)) and 1)
                if ((remainder and 0x1000000) != 0) remainder = remainder xor 0x1864CFB
            }
            for (index in 196 until 220) {
                setBit(index, (remainder ushr (219 - index)) and 1)
            }

            val payload = JSONObject()
                .put("type", 0x0601).put("status", 1).put("svid", svid)
                .put("messageId", 15).put("submessageId", 9)
                .put("dataLength", 29)
                .put("dataBase64", Base64.getEncoder().encodeToString(bytes)).toString()
            return payload
        }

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
