package horizon.observatory.export

import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationMessageDocumentExporterTest {
    @Test
    fun exportsAllMessageMetadataDecodedFieldsRawBytesAndCoverageNotes() {
        val report = NavigationMessageDocumentExporter.markdown(
            NavigationMessageDocument(
                generatedAtUtcMs = 0L,
                entries = listOf(
                    NavigationMessageDocumentEntry(
                        callbackReceivedAtUtcMs = 1_000L,
                        constellation = "GPS",
                        svid = 7,
                        messageType = "L1 C/A",
                        messageId = "1",
                        submessageId = "0",
                        receiverParityStatus = "PASSED",
                        decodeStatus = "PARTIAL",
                        decodedFields = listOf("TOW" to "42 s"),
                        rawDataHex = "0102A0"
                    ),
                    NavigationMessageDocumentEntry(
                        callbackReceivedAtUtcMs = null,
                        constellation = "GALILEO",
                        svid = null,
                        messageType = "I/NAV",
                        messageId = null,
                        submessageId = null,
                        receiverParityStatus = "UNKNOWN",
                        decodeStatus = "UNSUPPORTED",
                        decodedFields = emptyList(),
                        rawDataHex = null
                    )
                ),
                coverageNotes = listOf("Only complete validated words are decoded.")
            )
        )

        assertTrue(report.contains("Messages included: 2"))
        assertTrue(report.contains("Only complete validated words are decoded."))
        assertTrue(report.contains("Receiver-reported parity"))
        assertTrue(report.contains("Callback receipt (UTC)"))
        assertTrue(report.contains("**TOW**: 42 s"))
        assertTrue(report.contains("0102A0"))
        assertTrue(report.contains("NOT AVAILABLE"))
        assertTrue(report.contains("No fields decoded."))
    }

    @Test
    fun escapesMarkdownLineAndTableDelimitersInUntrustedValues() {
        val report = NavigationMessageDocumentExporter.markdown(
            NavigationMessageDocument(
                generatedAtUtcMs = 0L,
                entries = listOf(
                    NavigationMessageDocumentEntry(
                        callbackReceivedAtUtcMs = 0L,
                        constellation = "GPS|spoofed\nname",
                        svid = 1,
                        messageType = "type",
                        messageId = null,
                        submessageId = null,
                        receiverParityStatus = "UNKNOWN",
                        decodeStatus = "RAW",
                        decodedFields = listOf("name|part" to "first\nsecond"),
                        rawDataHex = null
                    )
                ),
                coverageNotes = emptyList()
            )
        )

        assertTrue(report.contains("GPS\\|spoofed name"))
        assertTrue(report.contains("**name\\|part**: first second"))
    }
}
