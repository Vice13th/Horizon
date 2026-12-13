package horizon.observatory.analysis.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.json.JSONObject
import java.util.Base64

class GnssNavigationMessageTelemetryTest {
    @Test
    fun groupsBySessionTypeAndSvidAndReportsOnlyObservedWordTypes() {
        val word5 = crcQualifiedGalileoPage(wordType = 5, week = 4095, tow = 604_799)
        val word6 = crcQualifiedGalileoPage(wordType = 6, week = null, tow = 604_799)
        val summary = GnssNavigationMessageTelemetry.summarize(
            listOf(
                NavigationStreamRecord("one", 1_000_000_000L, word5),
                NavigationStreamRecord("one", 3_000_000_000L, word6),
                NavigationStreamRecord("two", 4_000_000_000L, word5)
            )
        )

        assertEquals(3, summary.recordCount)
        assertEquals(2, summary.streams.size)
        val stream = summary.streams.first { it.sessionId == "one" }
        assertEquals("Galileo I/NAV", stream.formatLabel)
        assertEquals(31, stream.svid)
        assertEquals(2, stream.recordCount)
        assertEquals(2, stream.receiverParityPassedCount)
        assertEquals(2, stream.decodedGalileoWordCount)
        assertEquals(listOf(5, 6), stream.observedWordTypes)
        assertEquals(2, stream.crcMatches)
        assertEquals(0, stream.crcMismatches)
        assertEquals(0, stream.crcUnavailable)
        assertEquals(0.5, stream.arrivalRateHz!!, 0.0)
    }

    @Test
    fun keepsReceiverParityAndComputedCrcSeparateAndCountsUnavailableDecodes() {
        val good = crcQualifiedGalileoPage(wordType = 1, week = null, tow = 100)
        val corrupt = JSONObject(good)
        val bytes = Base64.getDecoder().decode(corrupt.getString("dataBase64"))
        bytes[4] = (bytes[4].toInt() xor 1).toByte()
        corrupt.put("dataBase64", Base64.getEncoder().encodeToString(bytes))
        val unknownType = JSONObject(good).put("type", 0x7ffe).toString()
        val missingParity = JSONObject(good).put("status", 0).toString()

        val summary = GnssNavigationMessageTelemetry.summarize(
            listOf(
                NavigationStreamRecord("one", null, good),
                NavigationStreamRecord("one", null, corrupt.toString()),
                NavigationStreamRecord("one", null, unknownType),
                NavigationStreamRecord("one", null, missingParity)
            )
        )
        val streams = summary.streams.associateBy { it.androidType }
        val galileo = streams.getValue(0x0601)
        assertEquals(1, galileo.crcMatches)
        assertEquals(1, galileo.crcMismatches)
        assertEquals(1, galileo.receiverParityUnknownCount)
        assertEquals(2, galileo.decodedGalileoWordCount)
        assertNull(galileo.arrivalRateHz)
        assertEquals("UNKNOWN_TYPE_0x7FFE", streams.getValue(0x7ffe).formatLabel)
    }

    @Test
    fun incrementalAccumulatorMatchesListBasedSummary() {
        val good = crcQualifiedGalileoPage(wordType = 5, week = 4095, tow = 604_799)
        val unknownType = JSONObject(good).put("type", 0x7ffe).toString()
        val records = listOf(
            NavigationStreamRecord("two", 8_000_000_000L, good),
            NavigationStreamRecord("one", 4_000_000_000L, unknownType),
            NavigationStreamRecord("one", 1_000_000_000L, good),
            NavigationStreamRecord("one", -1L, good),
            NavigationStreamRecord("one", null, """not-json"""),
            NavigationStreamRecord("one", 7_000_000_000L, good)
        )

        val accumulator = GnssNavigationMessageTelemetry.Accumulator()
        records.forEach(accumulator::append)

        assertEquals(GnssNavigationMessageTelemetry.summarize(records), accumulator.finish())
    }

    private fun crcQualifiedGalileoPage(wordType: Int, week: Int?, tow: Int): String {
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
        setLogical(0, 6, wordType)
        if (week != null) setLogical(73, 12, week)
        setLogical(if (wordType == 5) 85 else 105, 20, tow)
        var remainder = 0
        for (index in 0 until 220) {
            remainder = (remainder shl 1) or ((bytes[index / 8].toInt() ushr (7 - index % 8)) and 1)
            if ((remainder and 0x1000000) != 0) remainder = remainder xor 0x1864CFB
        }
        for (index in 196 until 220) setBit(index, (remainder ushr (219 - index)) and 1)
        return JSONObject()
            .put("type", 0x0601)
            .put("status", 1)
            .put("svid", 31)
            .put("messageId", 15)
            .put("submessageId", 9)
            .put("dataLength", bytes.size)
            .put("dataBase64", Base64.getEncoder().encodeToString(bytes))
            .toString()
    }
}
