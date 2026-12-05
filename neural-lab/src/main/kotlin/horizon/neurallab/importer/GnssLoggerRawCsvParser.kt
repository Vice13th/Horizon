package horizon.neurallab.importer

import horizon.neurallab.contracts.GnssLoggerCn0Summary
import horizon.neurallab.contracts.GnssLoggerConstellation
import horizon.neurallab.contracts.GnssLoggerImportIssue
import horizon.neurallab.contracts.GnssLoggerImportSummary
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.EnumMap

enum class GnssLoggerCsvFailure {
    MISSING_RAW_HEADER,
    MISSING_REQUIRED_COLUMN,
    DUPLICATE_RAW_HEADER,
    DUPLICATE_HEADER_COLUMN,
    FILE_TOO_LARGE,
    LINE_TOO_LONG,
    TOO_MANY_RAW_ROWS,
    INVALID_UTF8,
    IO_ERROR
}

class GnssLoggerCsvParseException(
    val failure: GnssLoggerCsvFailure,
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

/**
 * Streaming, aggregate-only parser for the Google GNSSLogger Raw CSV format.
 *
 * The caller owns the input stream. This parser does not close it and never retains raw rows.
 */
object GnssLoggerRawCsvParser {
    const val MAX_FILE_BYTES = 10 * 1024 * 1024
    const val MAX_RAW_ROWS = 200_000
    const val MAX_LINE_BYTES = 64 * 1024
    const val MAX_ISSUE_SAMPLES = 20

    private val requiredColumns = setOf("Svid", "Cn0DbHz", "ConstellationType")

    fun parse(input: InputStream): GnssLoggerImportSummary {
        val lineReader = BoundedUtf8LineReader(BufferedInputStream(input))
        var lineNumber = 0
        var headerIndices: Map<String, Int>? = null

        var rawRows = 0
        var validRows = 0
        var invalidRows = 0
        val issues = ArrayList<GnssLoggerImportIssue>(MAX_ISSUE_SAMPLES)
        val signalRowsByConstellation = EnumMap<GnssLoggerConstellation, Int>(
            GnssLoggerConstellation::class.java
        )
        val satelliteIdsByConstellation = EnumMap<GnssLoggerConstellation, MutableSet<Int>>(
            GnssLoggerConstellation::class.java
        )

        var cn0Count = 0L
        var cn0Mean = 0.0
        var cn0Minimum = Double.POSITIVE_INFINITY
        var cn0Maximum = Double.NEGATIVE_INFINITY

        while (true) {
            val rawLine = try {
                lineReader.readLine()
            } catch (error: GnssLoggerCsvParseException) {
                throw error
            } catch (error: IOException) {
                throw GnssLoggerCsvParseException(
                    GnssLoggerCsvFailure.IO_ERROR,
                    "Unable to read the selected GNSSLogger document.",
                    error
                )
            } ?: break

            lineNumber += 1
            val line = if (lineNumber == 1) rawLine.removePrefix("\uFEFF") else rawLine
            if (line.isBlank()) continue

            val trimmedLine = line.trimStart()
            if (trimmedLine.startsWith("#")) {
                val comment = trimmedLine.removePrefix("#").trimStart()
                val firstHeaderCell = comment.substringBefore(',').trim().removeSurrounding("\"")
                if (firstHeaderCell == "Raw") {
                    if (headerIndices != null) {
                        throw GnssLoggerCsvParseException(
                            GnssLoggerCsvFailure.DUPLICATE_RAW_HEADER,
                            "The file contains more than one Raw header."
                        )
                    }
                    headerIndices = parseHeader(comment, lineNumber)
                }
                continue
            }

            val row = line.trimStart()
            val firstCell = row.substringBefore(',').trim().removeSurrounding("\"")
            if (firstCell != "Raw") continue

            val indices = headerIndices ?: throw GnssLoggerCsvParseException(
                GnssLoggerCsvFailure.MISSING_RAW_HEADER,
                "A Raw data row was found before a Raw header."
            )

            if (rawRows >= MAX_RAW_ROWS) {
                throw GnssLoggerCsvParseException(
                    GnssLoggerCsvFailure.TOO_MANY_RAW_ROWS,
                    "The file contains more than $MAX_RAW_ROWS Raw rows."
                )
            }
            rawRows += 1

            val fields = try {
                parseCsvFields(row)
            } catch (error: CsvLineFormatException) {
                invalidRows += 1
                addIssue(issues, lineNumber, error.message ?: "Malformed CSV row.")
                continue
            }

            if (fields.firstOrNull()?.trim() != "Raw") {
                invalidRows += 1
                addIssue(issues, lineNumber, "The first CSV field is not Raw.")
                continue
            }

            val svidIndex = indices.getValue("Svid")
            val cn0Index = indices.getValue("Cn0DbHz")
            val constellationIndex = indices.getValue("ConstellationType")
            val requiredLastIndex = maxOf(svidIndex, cn0Index, constellationIndex)
            if (fields.size <= requiredLastIndex) {
                invalidRows += 1
                addIssue(issues, lineNumber, "The Raw row is missing one or more required fields.")
                continue
            }

            val svid = fields[svidIndex].trim().toIntOrNull()
            if (svid == null) {
                invalidRows += 1
                addIssue(issues, lineNumber, "SVID is missing or is not an integer.")
                continue
            }

            val constellationValue = fields[constellationIndex].trim().toIntOrNull()
            val constellation = constellationValue?.let(GnssLoggerConstellation::fromAndroidValue)
            if (constellation == null) {
                invalidRows += 1
                addIssue(issues, lineNumber, "ConstellationType is unknown or unsupported.")
                continue
            }

            if (!constellation.isValidSvid(svid)) {
                invalidRows += 1
                addIssue(issues, lineNumber, "SVID is outside the supported range for this constellation.")
                continue
            }

            val cn0 = fields[cn0Index].trim().toDoubleOrNull()
            if (cn0 == null || !cn0.isFinite() || cn0 !in 0.0..63.0) {
                invalidRows += 1
                addIssue(issues, lineNumber, "Cn0DbHz must be finite and within 0.0..63.0 dB-Hz.")
                continue
            }

            validRows += 1
            signalRowsByConstellation[constellation] =
                (signalRowsByConstellation[constellation] ?: 0) + 1
            satelliteIdsByConstellation.getOrPut(constellation) { LinkedHashSet() }.add(svid)

            cn0Count += 1
            cn0Mean += (cn0 - cn0Mean) / cn0Count.toDouble()
            cn0Minimum = minOf(cn0Minimum, cn0)
            cn0Maximum = maxOf(cn0Maximum, cn0)
        }

        val indices = headerIndices ?: throw GnssLoggerCsvParseException(
            GnssLoggerCsvFailure.MISSING_RAW_HEADER,
            "The file does not contain a GNSSLogger Raw header."
        )

        requiredColumns.forEach { required ->
            if (indices[required] == null) {
                throw GnssLoggerCsvParseException(
                    GnssLoggerCsvFailure.MISSING_REQUIRED_COLUMN,
                    "The Raw header is missing required column " + required + "."
                )
            }
        }

        val satellitesByConstellation = EnumMap<GnssLoggerConstellation, Int>(
            GnssLoggerConstellation::class.java
        )
        satelliteIdsByConstellation.forEach { (constellation, satelliteIds) ->
            satellitesByConstellation[constellation] = satelliteIds.size
        }

        val cn0Summary = if (cn0Count == 0L) {
            null
        } else {
            GnssLoggerCn0Summary(
                minimumDbHz = cn0Minimum,
                meanDbHz = cn0Mean,
                maximumDbHz = cn0Maximum
            )
        }

        return GnssLoggerImportSummary(
            bytesRead = lineReader.bytesRead,
            rawRows = rawRows,
            validRows = validRows,
            invalidRows = invalidRows,
            uniqueSatellites = satelliteIdsByConstellation.values.sumOf { it.size },
            signalRowsByConstellation = signalRowsByConstellation.toMap(),
            satellitesByConstellation = satellitesByConstellation.toMap(),
            cn0Summary = cn0Summary,
            issues = issues.toList()
        )
    }

    private fun parseHeader(line: String, lineNumber: Int): Map<String, Int> {
        val fields = try {
            parseCsvFields(line)
        } catch (error: CsvLineFormatException) {
            throw GnssLoggerCsvParseException(
                GnssLoggerCsvFailure.MISSING_REQUIRED_COLUMN,
                "The Raw header on line " + lineNumber + " is malformed.",
                error
            )
        }

        if (fields.firstOrNull()?.trim() != "Raw") {
            throw GnssLoggerCsvParseException(
                GnssLoggerCsvFailure.MISSING_RAW_HEADER,
                "The CSV header does not begin with Raw."
            )
        }

        val indices = LinkedHashMap<String, Int>()
        for (index in 1 until fields.size) {
            val name = fields[index].trim()
            if (name.isEmpty()) continue
            if (indices.containsKey(name)) {
                if (name in requiredColumns) {
                    throw GnssLoggerCsvParseException(
                        GnssLoggerCsvFailure.DUPLICATE_HEADER_COLUMN,
                        "The Raw header contains duplicate required column " + name + "."
                    )
                }
                continue
            }
            indices[name] = index
        }

        val missing = requiredColumns - indices.keys
        if (missing.isNotEmpty()) {
            throw GnssLoggerCsvParseException(
                GnssLoggerCsvFailure.MISSING_REQUIRED_COLUMN,
                "The Raw header is missing required columns: " + missing.sorted().joinToString() + "."
            )
        }
        return indices
    }

    private fun addIssue(
        issues: MutableList<GnssLoggerImportIssue>,
        lineNumber: Int,
        reason: String
    ) {
        if (issues.size < MAX_ISSUE_SAMPLES) {
            issues += GnssLoggerImportIssue(lineNumber = lineNumber, reason = reason)
        }
    }

    private fun parseCsvFields(line: String): List<String> {
        val fields = ArrayList<String>()
        var cursor = 0

        while (true) {
            val field = StringBuilder()
            if (cursor < line.length && line[cursor] == '"') {
                cursor += 1
                var closed = false
                while (cursor < line.length) {
                    val current = line[cursor]
                    if (current == '"') {
                        if (cursor + 1 < line.length && line[cursor + 1] == '"') {
                            field.append('"')
                            cursor += 2
                        } else {
                            cursor += 1
                            closed = true
                            break
                        }
                    } else {
                        field.append(current)
                        cursor += 1
                    }
                }
                if (!closed) throw CsvLineFormatException("A quoted CSV field is not terminated.")
                while (cursor < line.length && (line[cursor] == ' ' || line[cursor] == '\t')) {
                    cursor += 1
                }
                if (cursor < line.length && line[cursor] != ',') {
                    throw CsvLineFormatException("Unexpected text follows a quoted CSV field.")
                }
            } else {
                while (cursor < line.length && line[cursor] != ',') {
                    if (line[cursor] == '"') {
                        throw CsvLineFormatException("A quote appears inside an unquoted CSV field.")
                    }
                    field.append(line[cursor])
                    cursor += 1
                }
            }

            fields += field.toString()
            if (cursor >= line.length) break
            cursor += 1
            if (cursor == line.length) {
                fields += ""
                break
            }
        }
        return fields
    }

    private class BoundedUtf8LineReader(private val input: InputStream) {
        var bytesRead: Long = 0
            private set

        fun readLine(): String? {
            val line = ByteArrayOutputStream()
            var receivedAnyByte = false

            while (true) {
                val next = input.read()
                if (next == -1) {
                    return if (receivedAnyByte) decodeLine(line.toByteArray()) else null
                }

                bytesRead += 1
                if (bytesRead > MAX_FILE_BYTES) {
                    throw GnssLoggerCsvParseException(
                        GnssLoggerCsvFailure.FILE_TOO_LARGE,
                        "The selected file exceeds the " + MAX_FILE_BYTES + "-byte limit."
                    )
                }

                if (next == '\n'.code) {
                    return decodeLine(line.toByteArray())
                }

                receivedAnyByte = true
                if (line.size() >= MAX_LINE_BYTES) {
                    throw GnssLoggerCsvParseException(
                        GnssLoggerCsvFailure.LINE_TOO_LONG,
                        "A physical CSV line exceeds the " + MAX_LINE_BYTES + "-byte limit."
                    )
                }
                line.write(next)
            }
        }

        private fun decodeLine(bytes: ByteArray): String {
            val length = if (bytes.lastOrNull() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return try {
                decoder.decode(ByteBuffer.wrap(bytes, 0, length)).toString()
            } catch (error: CharacterCodingException) {
                throw GnssLoggerCsvParseException(
                    GnssLoggerCsvFailure.INVALID_UTF8,
                    "The selected file contains invalid UTF-8.",
                    error
                )
            }
        }
    }

    private class CsvLineFormatException(message: String) : Exception(message)
}
