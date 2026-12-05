package horizon.neurallab.importer

import horizon.neurallab.contracts.GnssLoggerConstellation
import horizon.neurallab.contracts.GnssLoggerImportSummary
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class GnssLoggerRawCsvParserTest {
    @Test
    fun parsesOfficialRawRowsAndIgnoresOtherRecordTypes() {
        val input = csv(
            rawRow(svid = "10", cn0 = "29.6", constellation = "1"),
            "Fix,GPS,28.1435,-82.2971",
            rawRow(svid = "10", cn0 = "30.0", constellation = "1"),
            "Status,1663712658000,18,0,1,1,,12.80",
            rawRow(svid = "1", cn0 = "35.0", constellation = "6"),
            "Nav,3,769,1,-1,14"
        )

        val result = parse(input)

        assertEquals(input.toByteArray(StandardCharsets.UTF_8).size.toLong(), result.bytesRead)
        assertEquals(3, result.rawRows)
        assertEquals(3, result.validRows)
        assertEquals(0, result.invalidRows)
        assertEquals(2, result.uniqueSatellites)
        assertEquals(2, result.signalRowsByConstellation[GnssLoggerConstellation.GPS])
        assertEquals(1, result.signalRowsByConstellation[GnssLoggerConstellation.GALILEO])
        assertEquals(1, result.satellitesByConstellation[GnssLoggerConstellation.GPS])
        assertEquals(1, result.satellitesByConstellation[GnssLoggerConstellation.GALILEO])
        assertEquals(29.6, result.cn0Summary?.minimumDbHz ?: Double.NaN, 1e-9)
        assertEquals((29.6 + 30.0 + 35.0) / 3.0, result.cn0Summary?.meanDbHz ?: Double.NaN, 1e-9)
        assertEquals(35.0, result.cn0Summary?.maximumDbHz ?: Double.NaN, 1e-9)
    }

    @Test
    fun mapsRequiredFieldsByHeaderNameRatherThanColumnPosition() {
        val input = listOf(
            "# Raw,ConstellationType,Cn0DbHz,Svid",
            "Raw,1,25.5,7"
        ).joinToString("\n")

        val result = parse(input)

        assertEquals(1, result.validRows)
        assertEquals(1, result.uniqueSatellites)
        assertEquals(25.5, result.cn0Summary?.meanDbHz ?: Double.NaN, 1e-9)
    }

    @Test
    fun acceptsInclusiveCn0BoundsAndRejectsOutOfRangeOrNonFiniteValues() {
        val input = csv(
            rawRow(svid = "1", cn0 = "0.0", constellation = "1"),
            rawRow(svid = "2", cn0 = "63.0", constellation = "1"),
            rawRow(svid = "3", cn0 = "-0.01", constellation = "1"),
            rawRow(svid = "4", cn0 = "63.01", constellation = "1"),
            rawRow(svid = "5", cn0 = "NaN", constellation = "1"),
            rawRow(svid = "6", cn0 = "Infinity", constellation = "1"),
            rawRow(svid = "7", cn0 = "", constellation = "1")
        )

        val result = parse(input)

        assertEquals(7, result.rawRows)
        assertEquals(2, result.validRows)
        assertEquals(5, result.invalidRows)
        assertEquals(0.0, result.cn0Summary?.minimumDbHz ?: Double.NaN, 0.0)
        assertEquals(63.0, result.cn0Summary?.maximumDbHz ?: Double.NaN, 0.0)
    }

    @Test
    fun rejectsUnknownConstellationsAndOutOfRangeSvids() {
        val input = csv(
            rawRow(svid = "1", cn0 = "30", constellation = "0"),
            rawRow(svid = "1", cn0 = "30", constellation = "8"),
            rawRow(svid = "33", cn0 = "30", constellation = "1"),
            rawRow(svid = "152", cn0 = "30", constellation = "2")
        )

        val result = parse(input)

        assertEquals(4, result.rawRows)
        assertEquals(0, result.validRows)
        assertEquals(4, result.invalidRows)
        assertNull(result.cn0Summary)
    }

    @Test
    fun handlesUtf8BomCrLfAndQuotedEscapedFields() {
        val header = "$RAW_HEADER_LINE,Extra"
        val row = rawRow(svid = "3", cn0 = "42.25", constellation = "6", extra = "signal, \"quoted\"")
        val input = "\uFEFF" + listOf(header, row, "# trailing comment").joinToString("\r\n")

        val result = parse(input)

        assertEquals(1, result.validRows)
        assertEquals(42.25, result.cn0Summary?.meanDbHz ?: Double.NaN, 1e-9)
    }

    @Test
    fun recordsMalformedCsvAsIssueAndContinuesWithLaterRows() {
        val malformed = rawRow(svid = "9", cn0 = "22.0", constellation = "1", extra = "unterminated", closeExtraQuote = false)
        val input = csv(malformed, rawRow(svid = "10", cn0 = "23.0", constellation = "1"))

        val result = parse(input)

        assertEquals(2, result.rawRows)
        assertEquals(1, result.validRows)
        assertEquals(1, result.invalidRows)
        assertEquals(1, result.issues.size)
        assertTrue(result.issues.first().lineNumber > 1)
    }

    @Test
    fun reportsShortRowsAndMissingRequiredValuesWithoutCoercion() {
        val input = csv(
            "Raw,1663707711608",
            rawRow(svid = "", cn0 = "20.0", constellation = "1"),
            rawRow(svid = "4", cn0 = "20.0", constellation = "")
        )

        val result = parse(input)

        assertEquals(3, result.rawRows)
        assertEquals(0, result.validRows)
        assertEquals(3, result.invalidRows)
    }

    @Test
    fun failsWhenRawHeaderIsMissingOrRequiredColumnsAreAbsent() {
        val noHeader = "Status,1663712658000,18,0,1,1"
        val missingColumn = "# Raw,utcTimeMillis,Svid,Cn0DbHz\nRaw,1,10,25.0"

        assertEquals(
            GnssLoggerCsvFailure.MISSING_RAW_HEADER,
            assertThrows(GnssLoggerCsvParseException::class.java) { parse(noHeader) }.failure
        )
        assertEquals(
            GnssLoggerCsvFailure.MISSING_REQUIRED_COLUMN,
            assertThrows(GnssLoggerCsvParseException::class.java) { parse(missingColumn) }.failure
        )
    }

    @Test
    fun failsOnDuplicateRawHeader() {
        val input = listOf(RAW_HEADER_LINE, RAW_HEADER_LINE, rawRow("1", "30", "1")).joinToString("\n")

        val error = assertThrows(GnssLoggerCsvParseException::class.java) { parse(input) }

        assertEquals(GnssLoggerCsvFailure.DUPLICATE_RAW_HEADER, error.failure)
    }

    @Test
    fun capsIssueSamplesWithoutDroppingInvalidRowCount() {
        val rows = (1..25).map { rawRow(svid = "999", cn0 = "30", constellation = "1") }
        val result = parse(csv(*rows.toTypedArray()))

        assertEquals(25, result.rawRows)
        assertEquals(0, result.validRows)
        assertEquals(25, result.invalidRows)
        assertEquals(GnssLoggerRawCsvParser.MAX_ISSUE_SAMPLES, result.issues.size)
    }

    @Test
    fun acceptsMaximumPhysicalLineLengthAndRejectsOneByteMore() {
        val atLimit = csv("#" + "x".repeat(GnssLoggerRawCsvParser.MAX_LINE_BYTES - 1))
        assertEquals(0, parse(atLimit).rawRows)

        val overLimit = csv("#" + "x".repeat(GnssLoggerRawCsvParser.MAX_LINE_BYTES))
        val error = assertThrows(GnssLoggerCsvParseException::class.java) { parse(overLimit) }
        assertEquals(GnssLoggerCsvFailure.LINE_TOO_LONG, error.failure)
    }

    @Test
    fun acceptsMaximumFileSizeAndRejectsOneByteMore() {
        val exact = payloadAtSize(GnssLoggerRawCsvParser.MAX_FILE_BYTES)
        assertEquals(GnssLoggerRawCsvParser.MAX_FILE_BYTES.toLong(), parse(exact).bytesRead)

        val over = payloadAtSize(GnssLoggerRawCsvParser.MAX_FILE_BYTES + 1)
        val error = assertThrows(GnssLoggerCsvParseException::class.java) { parse(over) }
        assertEquals(GnssLoggerCsvFailure.FILE_TOO_LARGE, error.failure)
    }

    @Test
    fun acceptsMaximumRawRowCountAndRejectsTheNextRow() {
        val exact = rawRows(GnssLoggerRawCsvParser.MAX_RAW_ROWS)
        val result = parse(exact)
        assertEquals(GnssLoggerRawCsvParser.MAX_RAW_ROWS, result.rawRows)
        assertEquals(GnssLoggerRawCsvParser.MAX_RAW_ROWS, result.validRows)
        assertEquals(1, result.uniqueSatellites)

        val over = rawRows(GnssLoggerRawCsvParser.MAX_RAW_ROWS + 1)
        val error = assertThrows(GnssLoggerCsvParseException::class.java) { parse(over) }
        assertEquals(GnssLoggerCsvFailure.TOO_MANY_RAW_ROWS, error.failure)
    }

    @Test
    fun nonRawRowsDoNotConsumeRawRowBudget() {
        val input = csv(
            "Status,1663712658000,18,0,1,1",
            "Fix,GPS,28.1435,-82.2971",
            rawRow(svid = "1", cn0 = "30", constellation = "1")
        )

        val result = parse(input)

        assertEquals(1, result.rawRows)
        assertEquals(1, result.validRows)
    }

    @Test
    fun rejectsInvalidUtf8InsteadOfReplacingBytes() {
        val bytes = RAW_HEADER_LINE.toByteArray(StandardCharsets.UTF_8) +
            byteArrayOf(10, 0xC3.toByte(), 0x28)
        val error = assertThrows(GnssLoggerCsvParseException::class.java) {
            GnssLoggerRawCsvParser.parse(ByteArrayInputStream(bytes))
        }
        assertEquals(GnssLoggerCsvFailure.INVALID_UTF8, error.failure)
    }

    private fun parse(text: String): GnssLoggerImportSummary =
        GnssLoggerRawCsvParser.parse(ByteArrayInputStream(text.toByteArray(StandardCharsets.UTF_8)))

    private fun parse(bytes: ByteArray): GnssLoggerImportSummary =
        GnssLoggerRawCsvParser.parse(ByteArrayInputStream(bytes))

    private fun csv(vararg rows: String): String =
        (listOf(RAW_HEADER_LINE) + rows).joinToString("\n")

    private fun rawRow(
        svid: String,
        cn0: String,
        constellation: String,
        extra: String? = null,
        closeExtraQuote: Boolean = true
    ): String {
        val fields = MutableList(RAW_COLUMNS.size) { "" }
        fields[0] = "Raw"
        fields[11] = svid
        fields[16] = cn0
        fields[28] = constellation
        if (extra != null) {
            val escaped = extra.replace("\"", "\"\"")
            val suffix = if (closeExtraQuote) "\"" else ""
            return fields.joinToString(",") + ",\"" + escaped + suffix
        }
        return fields.joinToString(",")
    }

    private fun rawRows(count: Int): ByteArray {
        val builder = StringBuilder(count * 16 + 64)
        builder.append("# Raw,Svid,Cn0DbHz,ConstellationType\n")
        repeat(count) { builder.append("Raw,1,0,1\n") }
        return builder.toString().toByteArray(StandardCharsets.UTF_8)
    }

    private fun payloadAtSize(targetBytes: Int): ByteArray {
        val output = ByteArrayOutputStream(targetBytes)
        output.write(RAW_HEADER_LINE.toByteArray(StandardCharsets.UTF_8))
        output.write('\n'.code)
        var remaining = targetBytes - output.size()
        while (remaining > 0) {
            val lineLength = minOf(remaining, GnssLoggerRawCsvParser.MAX_LINE_BYTES)
            output.write('#'.code)
            repeat(lineLength - 1) { output.write('x'.code) }
            remaining -= lineLength
            if (remaining > 0) {
                output.write('\n'.code)
                remaining--
            }
        }
        return output.toByteArray()
    }

    private companion object {
        val RAW_COLUMNS = listOf(
            "Raw", "utcTimeMillis", "TimeNanos", "LeapSecond", "TimeUncertaintyNanos",
            "FullBiasNanos", "BiasNanos", "BiasUncertaintyNanos", "DriftNanosPerSecond",
            "DriftUncertaintyNanosPerSecond", "HardwareClockDiscontinuityCount", "Svid",
            "TimeOffsetNanos", "State", "ReceivedSvTimeNanos", "ReceivedSvTimeUncertaintyNanos",
            "Cn0DbHz", "PseudorangeRateMetersPerSecond", "PseudorangeRateUncertaintyMetersPerSecond",
            "AccumulatedDeltaRangeState", "AccumulatedDeltaRangeMeters",
            "AccumulatedDeltaRangeUncertaintyMeters", "CarrierFrequencyHz", "CarrierCycles",
            "CarrierPhase", "CarrierPhaseUncertainty", "MultipathIndicator", "SnrInDb",
            "ConstellationType", "AgcDb", "BasebandCn0DbHz", "FullInterSignalBiasNanos",
            "FullInterSignalBiasUncertaintyNanos", "SatelliteInterSignalBiasNanos",
            "SatelliteInterSignalBiasUncertaintyNanos", "CodeType", "ChipsetElapsedRealtimeNanos"
        )
        val RAW_HEADER_LINE = "# " + RAW_COLUMNS.joinToString(",")
        val RAW_HEADER = RAW_HEADER_LINE.removePrefix("# ")
    }
}
