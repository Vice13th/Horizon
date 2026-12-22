package horizon.observatory.analysis.fusion

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.ZipFile

data class FusionBundleReceipt(
    val outputFile: File,
    val entrySha256: Map<String, String>,
    val rowCounts: Map<String, Int>
)

data class FusionBundleValidation(
    val isValid: Boolean,
    val errors: List<String>,
    val rowCounts: Map<String, Int>
)

/**
 * Writes a deterministic, privacy-minimized analysis bundle. It contains derived
 * features and references to raw observation IDs, never raw Wi-Fi/BLE identities.
 */
object FusionAnalysisBundleExporter {
    const val SCHEMA_VERSION = "fusion-bundle/3"

    fun writeZip(
        outputFile: File,
        sessionId: String,
        generatedAtUtcMs: Long,
        inputObservationCount: Int,
        snapshot: FusionAnalysisSnapshot,
        sessionObservationCount: Int? = null,
        analysisScope: String = "UNSPECIFIED_INPUT_SCOPE",
        inputWindowLimit: Int? = null,
        firstSequenceNumber: Long? = null,
        lastSequenceNumber: Long? = null
    ): FusionBundleReceipt {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        require(inputObservationCount >= 0) { "inputObservationCount must not be negative" }
        require(sessionObservationCount == null || sessionObservationCount >= inputObservationCount) {
            "sessionObservationCount cannot be smaller than inputObservationCount"
        }
        require(analysisScope.isNotBlank()) { "analysisScope must not be blank" }
        require(inputWindowLimit == null || inputWindowLimit > 0) { "inputWindowLimit must be positive when supplied" }
        require(firstSequenceNumber == null || lastSequenceNumber == null || lastSequenceNumber >= firstSequenceNumber) {
            "lastSequenceNumber cannot precede firstSequenceNumber"
        }
        require(!outputFile.exists()) { "Refusing to overwrite an existing Fusion bundle: $outputFile" }
        outputFile.parentFile?.mkdirs()

        val contents = linkedMapOf<String, String>()
        contents["manifest.json"] = JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("algorithmVersion", snapshot.algorithmVersion)
            .put("sessionId", sessionId)
            .put("generatedAtUtcMs", generatedAtUtcMs)
            .put("inputObservationCount", inputObservationCount)
            .put("sessionObservationCount", sessionObservationCount ?: JSONObject.NULL)
            .put("analysisScope", analysisScope)
            .put("inputWindowLimit", inputWindowLimit ?: JSONObject.NULL)
            .put("firstSequenceNumber", firstSequenceNumber ?: JSONObject.NULL)
            .put("lastSequenceNumber", lastSequenceNumber ?: JSONObject.NULL)
            .put("fullSessionIncluded", sessionObservationCount?.let { it == inputObservationCount } ?: JSONObject.NULL)
            .put("featureCount", snapshot.features.size)
            .put("associationCount", snapshot.temporalAssociations.size)
            .put("truncatedAssociationCount", snapshot.truncatedAssociationsCount)
            .put("outlierCount", snapshot.outlierCandidates.size)
            .put("findingCount", snapshot.findings.size)
            .put("redactionPolicy", "SSID_BSSID_BLE_ADDRESS_NAME_RAW_MANUFACTURER_BYTES_OMITTED")
            .put("rawObservationsIncluded", false)
            .toString()

        contents["features.csv"] = csv(
            listOf("featureId", "value", "unit", "source", "observationId", "sequenceNumber", "monotonicTimestampNs", "timestampDomain", "evidenceStatus", "freshness"),
            snapshot.features.map {
                listOf(it.featureId, it.value, it.unit, it.source, it.observationId, it.sequenceNumber,
                    it.monotonicTimestampNs ?: "", it.timestampDomain, it.evidenceStatus, it.freshness)
            }
        )
        contents["associations.csv"] = csv(
            listOf("leftObservationId", "rightObservationId", "leftSource", "rightSource", "deltaNs", "toleranceNs", "kind", "description"),
            snapshot.temporalAssociations.map {
                listOf(it.leftObservationId, it.rightObservationId, it.leftSource, it.rightSource,
                    it.deltaNs, it.toleranceNs, it.kind, it.description)
            }
        )
        contents["outliers.csv"] = csv(
            listOf("featureId", "observationId", "value", "unit", "robustZScore", "sampleCount", "method"),
            snapshot.outlierCandidates.map {
                listOf(it.featureId, it.observationId, it.value, it.unit, it.robustZScore, it.sampleCount, it.method)
            }
        )
        contents["sources.json"] = JSONArray().apply {
            snapshot.sourceSummaries.forEach { source ->
                put(JSONObject()
                    .put("source", source.source)
                    .put("observationCount", source.observationCount)
                    .put("featureCount", source.featureCount)
                    .put("latestMonotonicTimestampNs", source.latestMonotonicTimestampNs ?: JSONObject.NULL)
                    .put("freshness", source.freshness.name)
                    .put("state", source.state))
            }
        }.toString()
        contents["findings.json"] = JSONArray().apply {
            snapshot.findings.forEach { finding ->
                put(JSONObject()
                    .put("code", finding.code)
                    .put("severity", finding.severity)
                    .put("message", finding.message)
                    .put("observationIds", JSONArray(finding.observationIds))
                    .put("limitations", JSONArray(finding.limitations)))
            }
        }.toString()

        val hashes = contents.mapValues { sha256(it.value.toByteArray(Charsets.UTF_8)) }
        val counts = linkedMapOf(
            "features" to snapshot.features.size,
            "associations" to snapshot.temporalAssociations.size,
            "outliers" to snapshot.outlierCandidates.size,
            "sources" to snapshot.sourceSummaries.size,
            "findings" to snapshot.findings.size
        )
        contents["integrity.json"] = JSONObject()
            .put("hashAlgorithm", "SHA-256")
            .put("entrySha256", JSONObject(hashes))
            .put("rowCounts", JSONObject(counts))
            .put("truncatedAssociationsCount", snapshot.truncatedAssociationsCount)
            .put("validation", "HASHES_COMPUTED_BEFORE_ZIP; COUNTS_FROM_SNAPSHOT")
            .toString()

        try {
            ZipOutputStream(FileOutputStream(outputFile)).use { zip ->
                contents.forEach { (name, text) ->
                    val entry = ZipEntry(name).apply { time = 0L }
                    zip.putNextEntry(entry)
                    zip.write(text.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
        } catch (failure: Throwable) {
            outputFile.delete()
            throw failure
        }
        return FusionBundleReceipt(outputFile, hashes, counts)
    }

    private const val MAX_ENTRY_BYTES = 4 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 8 * 1024 * 1024

    fun validateZip(inputFile: File): FusionBundleValidation {
        val errors = mutableListOf<String>()
        val actualCounts = linkedMapOf<String, Int>()
        if (!inputFile.isFile) {
            return FusionBundleValidation(false, listOf("bundle file does not exist"), emptyMap())
        }
        try {
            // Fusion v3 has seven fixed members. Bound the archive before opening its directory,
            // then enforce 4 MiB/member and 8 MiB total on bytes actually inflated.
            require(inputFile.length() <= MAX_TOTAL_BYTES + 1024 * 1024) { "archive exceeds size limit" }
            ZipFile(inputFile).use { zip ->
                val required = listOf(
                    "manifest.json", "features.csv", "associations.csv", "outliers.csv",
                    "sources.json", "findings.json", "integrity.json"
                )
                require(zip.size() <= required.size) { "too many bundle entries" }
                val contents = linkedMapOf<String, String>()
                val digests = mutableMapOf<String, String>()
                var remaining = MAX_TOTAL_BYTES
                val buffer = ByteArray(8192)
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    require(entry.name in required) { "unexpected bundle entry" }
                    if (entry.name in contents) {
                        return FusionBundleValidation(false, listOf("duplicate bundle entry: ${entry.name}"), emptyMap())
                    }
                    val output = java.io.ByteArrayOutputStream()
                    zip.getInputStream(entry).use { stream ->
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            require(count <= MAX_ENTRY_BYTES - output.size()) { "entry exceeds size limit" }
                            require(count <= remaining) { "bundle exceeds total size limit" }
                            remaining -= count
                            output.write(buffer, 0, count)
                        }
                    }
                    val bytes = output.toByteArray()
                    digests[entry.name] = sha256(bytes)
                    contents[entry.name] = bytes.decodeToString(throwOnInvalidSequence = true)
                }
                required.filterNot(contents::containsKey).forEach { errors += "missing required entry: $it" }

                val integrity = contents["integrity.json"]?.let(::JSONObject)
                val hashes = integrity?.optJSONObject("entrySha256")
                if (hashes == null) {
                    errors += "integrity.json has no entrySha256 object"
                } else {
                    val keys = hashes.keys()
                    while (keys.hasNext()) {
                        val name = keys.next()
                        val content = contents[name]
                        if (content == null) {
                            errors += "hash references missing entry: $name"
                        } else {
                            val expected = hashes.optString(name)
                            val actual = digests.getValue(name)
                            if (expected != actual) errors += "hash mismatch for $name"
                        }
                    }
                    required.filterNot { it == "integrity.json" }.forEach { name ->
                        if (!hashes.has(name)) errors += "missing hash for $name"
                    }
                }

                val features = contents["features.csv"].orEmpty().let(::csvDataRowCount)
                val associations = contents["associations.csv"].orEmpty().let(::csvDataRowCount)
                val outliers = contents["outliers.csv"].orEmpty().let(::csvDataRowCount)
                val sources = contents["sources.json"]?.let { runCatching { JSONArray(it).length() }.getOrNull() } ?: 0
                val findings = contents["findings.json"]?.let { runCatching { JSONArray(it).length() }.getOrNull() } ?: 0
                actualCounts["features"] = features
                actualCounts["associations"] = associations
                actualCounts["outliers"] = outliers
                actualCounts["sources"] = sources
                actualCounts["findings"] = findings

                val declaredCounts = integrity?.optJSONObject("rowCounts")
                actualCounts.forEach { (name, count) ->
                    val declared = declaredCounts?.optInt(name, -1) ?: -1
                    if (declared != count) errors += "row count mismatch for $name: declared=$declared actual=$count"
                }
                contents["manifest.json"]?.let { manifestText ->
                    val manifest = JSONObject(manifestText)
                    if (manifest.optBoolean("rawObservationsIncluded", true)) {
                        errors += "manifest violates raw-observation omission policy"
                    }
                    val inputCount = manifest.optInt("inputObservationCount", -1)
                    val sessionCount = manifest.optInt("sessionObservationCount", -1)
                    if (inputCount < 0) errors += "manifest has invalid inputObservationCount"
                    if (sessionCount >= 0 && inputCount > sessionCount) {
                        errors += "manifest inputObservationCount exceeds sessionObservationCount"
                    }
                    if (manifest.optString("analysisScope").isBlank()) {
                        errors += "manifest has no analysisScope"
                    }
                    if (!manifest.isNull("inputWindowLimit") && manifest.optInt("inputWindowLimit", -1) <= 0) {
                        errors += "manifest has invalid inputWindowLimit"
                    }
                    if (!manifest.isNull("fullSessionIncluded") && sessionCount >= 0) {
                        val expectedFullSession = inputCount == sessionCount
                        if (manifest.optBoolean("fullSessionIncluded") != expectedFullSession) {
                            errors += "manifest fullSessionIncluded flag is inconsistent with row counts"
                        }
                    }
                    val firstSequence = manifest.optLong("firstSequenceNumber", Long.MIN_VALUE)
                    val lastSequence = manifest.optLong("lastSequenceNumber", Long.MIN_VALUE)
                    if (firstSequence != Long.MIN_VALUE && lastSequence != Long.MIN_VALUE && lastSequence < firstSequence) {
                        errors += "manifest sequence range is invalid"
                    }
                    val manifestCounts = mapOf(
                        "featureCount" to features,
                        "associationCount" to associations,
                        "outlierCount" to outliers,
                        "findingCount" to findings
                    )
                    manifestCounts.forEach { (field, actual) ->
                        if (manifest.optInt(field, -1) != actual) errors += "manifest count mismatch for $field"
                    }
                }
            }
        } catch (failure: Exception) {
            errors += "bundle validation failed: ${failure.message ?: failure.javaClass.simpleName}"
        }
        return FusionBundleValidation(errors.isEmpty(), errors, actualCounts)
    }

    private fun csvDataRowCount(csv: String): Int {
        if (csv.isBlank()) return 0
        var quoted = false
        var lineCount = 0
        var index = 0
        while (index < csv.length) {
            val character = csv[index]
            if (character == 34.toChar()) {
                if (quoted && index + 1 < csv.length && csv[index + 1] == 34.toChar()) {
                    index++
                } else {
                    quoted = !quoted
                }
            } else if (character == '\n' && !quoted) {
                lineCount++
            }
            index++
        }
        if (csv.last() != '\n') lineCount++
        return (lineCount - 1).coerceAtLeast(0)
    }

    private fun csv(header: List<Any?>, rows: List<List<Any?>>): String = buildString {
        appendLine(header.joinToString(",") { csvCell(it) })
        rows.forEach { row -> appendLine(row.joinToString(",") { csvCell(it) }) }
    }

    private fun csvCell(value: Any?): String {
        val text = value?.toString().orEmpty()
        val quote = 34.toChar()
        val escaped = text.replace(quote.toString(), quote.toString() + quote)
        return if (text.any { it == ',' || it == quote || it == '\n' || it == '\r' }) {
            buildString {
                append(quote)
                append(escaped)
                append(quote)
            }
        } else {
            text
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { byte -> "%02x".format(byte) }
}
