package horizon.observatory.acquisition.microcontroller

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** App-private, bounded diagnostics. Serial payload bytes and USB identifiers are never recorded. */
class MicrocontrollerDiagnosticsRecorder(
    private val directory: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val clockMillis: () -> Long = System::currentTimeMillis
) {
    private val eventsFile = File(directory, EVENTS_FILE)

    init { require(maxBytes >= 256L) { "maxBytes must be at least 256" } }

    @Synchronized
    fun record(category: String, event: String, details: String = "") {
        directory.mkdirs()
        val line = """{"timeMs":${clockMillis()},"category":"${json(safeLabel(category))}","event":"${json(safeLabel(event))}","details":"${json(redact(details).take(MAX_DETAILS_CHARS))}"}""" + "\n"
        eventsFile.appendText(line, Charsets.UTF_8)
        trimToLimit()
    }

    @Synchronized
    fun eventCount(): Int = if (!eventsFile.isFile) 0 else eventsFile.useLines { lines -> lines.count() }

    @Synchronized
    fun storedBytes(): Long = if (eventsFile.isFile) eventsFile.length() else 0L

    @Synchronized
    fun exportZip(output: OutputStream) {
        val report = "Horizon Microcontroller Diagnostics\n" +
            "Generated at: ${clockMillis()} ms since Unix epoch\n" +
            "Events retained: ${eventCount()}\n" +
            "Stored bytes: ${storedBytes()} / $maxBytes\n" +
            "Privacy: serial payloads, network credentials, IP and hardware addresses are omitted or redacted.\n"
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("report.txt"))
            zip.write(report.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(EVENTS_FILE))
            if (eventsFile.isFile) eventsFile.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    private fun trimToLimit() {
        if (eventsFile.length() <= maxBytes) return
        val retained = eventsFile.readLines(Charsets.UTF_8).asReversed().let { newestFirst ->
            val lines = mutableListOf<String>()
            var size = 0L
            for (line in newestFirst) {
                val bytes = line.toByteArray(Charsets.UTF_8).size + 1L
                if (size + bytes > maxBytes) break
                lines += line
                size += bytes
            }
            lines.asReversed()
        }
        eventsFile.writeText(if (retained.isEmpty()) "" else retained.joinToString(separator = "\n", postfix = "\n"), Charsets.UTF_8)
    }

    private fun safeLabel(value: String): String = value.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(40).ifBlank { "event" }

    private fun redact(value: String): String {
        var result = value
        val sensitive = Regex("(?is)(ssid|password|passphrase|wifi[_ -]?key|token|secret|credential|network[_ -]?name)\\s*[:=].*")
        result = sensitive.replace(result) { "${it.groupValues[1]}=[REDACTED]" }
        result = Regex("(?i)\\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\\b").replace(result, "[ADDRESS]")
        result = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b").replace(result, "[IP]")
        result = Regex("(?i)\\b(?:COM|USB)[-_ ]?[A-Z0-9]+\\b").replace(result, "[DEVICE]")
        return result
    }

    private fun json(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append(' ') else append(ch)
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 4L * 1024L * 1024L
        private const val EVENTS_FILE = "events.jsonl"
        private const val MAX_DETAILS_CHARS = 512
    }
}