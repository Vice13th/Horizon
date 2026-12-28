package horizon.observatory.export

import java.time.Instant

data class NavigationMessageDocumentEntry(
    val callbackReceivedAtUtcMs: Long?,
    val constellation: String,
    val svid: Int?,
    val messageType: String,
    val messageId: String?,
    val submessageId: String?,
    val receiverParityStatus: String,
    val decodeStatus: String,
    val decodedFields: List<Pair<String, String>>,
    val rawDataHex: String?
)

data class NavigationMessageDocument(
    val generatedAtUtcMs: Long,
    val entries: List<NavigationMessageDocumentEntry>,
    val coverageNotes: List<String>
)

/** Portable, human-readable decoder report. Raw data and decoder limitations remain explicit. */
object NavigationMessageDocumentExporter {
    fun markdown(document: NavigationMessageDocument): String = buildString {
        appendLine("# Horizon GNSS Navigation Message Decoder Report")
        appendLine()
        appendLine("- Generated (UTC): ${document.generatedAtUtcMs.toUtc()}")
        appendLine("- Messages included: ${document.entries.size}")
        appendLine("- Evidence: receiver-reported Android GNSS navigation-message callbacks.")
        appendLine()
        appendLine(
            "> Receiver parity status is reported by Android and is not an independent parity " +
                "verification. Decoded values are limited to fields explicitly shown below. " +
                "Raw navigation bytes are preserved as hexadecimal when available. Missing or " +
                "unsupported data is not inferred."
        )
        appendLine()
        appendLine("## Decoder coverage and limitations")
        appendLine()
        if (document.coverageNotes.isEmpty()) appendLine("- NOT AVAILABLE")
        document.coverageNotes.forEach { appendLine("- ${it.asMarkdownText()}") }
        appendLine()
        appendLine("## Messages")
        appendLine()
        if (document.entries.isEmpty()) {
            appendLine("No navigation messages were available in the selected observation window.")
            return@buildString
        }

        document.entries.forEachIndexed { index, entry ->
            appendLine("### Message ${index + 1}")
            appendLine()
            appendLine("- Callback receipt (UTC): ${entry.callbackReceivedAtUtcMs?.toUtc() ?: "NOT AVAILABLE"}")
            appendLine("- Constellation: ${entry.constellation.asMarkdownText()}")
            appendLine("- SVID: ${entry.svid?.toString() ?: "NOT AVAILABLE"}")
            appendLine("- Android message type: ${entry.messageType.asMarkdownText()}")
            appendLine("- Message ID: ${entry.messageId ?: "NOT AVAILABLE"}")
            appendLine("- Submessage ID: ${entry.submessageId ?: "NOT AVAILABLE"}")
            appendLine("- Receiver-reported parity: ${entry.receiverParityStatus.asMarkdownText()}")
            appendLine("- Decoder status: ${entry.decodeStatus.asMarkdownText()}")
            appendLine()
            appendLine("Decoded fields:")
            appendLine()
            if (entry.decodedFields.isEmpty()) {
                appendLine("- No fields decoded.")
            } else {
                entry.decodedFields.forEach { (name, value) ->
                    appendLine("- **${name.asMarkdownText()}**: ${value.asMarkdownText()}")
                }
            }
            appendLine()
            appendLine("Raw navigation data (hex):")
            appendLine()
            val rawHex = entry.rawDataHex?.takeIf { it.isNotBlank() } ?: "NOT AVAILABLE"
            appendLine("```text")
            appendLine(rawHex.replace("```", "'''"))
            appendLine("```")
            appendLine()
        }
    }

    private fun Long.toUtc(): String = Instant.ofEpochMilli(this).toString()

    private fun String.asMarkdownText(): String = replace("\r", " ").replace("\n", " ")
        .replace("|", "\\|")
}
