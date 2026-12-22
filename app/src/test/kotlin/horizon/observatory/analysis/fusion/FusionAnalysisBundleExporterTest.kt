package horizon.observatory.analysis.fusion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

class FusionAnalysisBundleExporterTest {
    private fun snapshot() = FusionAnalysisSnapshot(
        features = listOf(
            FusionFeatureValue(
                featureId = "wifi.rssi_dbm",
                value = -62.0,
                unit = "dBm",
                source = "WIFI",
                observationId = 22L,
                sequenceNumber = 7L,
                monotonicTimestampNs = 1_000_000_000L,
                timestampDomain = FusionAnalysisEngine.ELAPSED_REALTIME_DOMAIN,
                evidenceStatus = "UNVERIFIED",
                freshness = FusionFreshness.FRESH
            )
        ),
        sourceSummaries = listOf(
            FusionSourceSummary("WIFI", 1, 1, 1_000_000_000L, FusionFreshness.FRESH, "RESULTS_AFTER_REQUEST_UNATTRIBUTED")
        ),
        temporalAssociations = emptyList(),
        outlierCandidates = emptyList(),
        findings = listOf(
            FusionFinding("TIME_NOT_COMPARABLE", "WARNING", "No causal conclusion.", listOf(22L), listOf("Timestamp not comparable."))
        ),
    )

    private fun readEntry(zip: ZipFile, name: String): String =
        zip.getInputStream(zip.getEntry(name)).bufferedReader().use { it.readText() }

    /** Writes a minimal valid ZIP central directory containing two equal names. */
    private fun writeDuplicateNameZip(file: File) {
        val name = "features.csv".toByteArray(Charsets.UTF_8)
        val data = "same".toByteArray(Charsets.UTF_8)
        val crc = java.util.zip.CRC32().apply { update(data) }.value
        val bytes = java.io.ByteArrayOutputStream()
        val localOffsets = mutableListOf<Int>()

        fun u16(value: Int) {
            bytes.write(value and 0xff)
            bytes.write((value ushr 8) and 0xff)
        }
        fun u32(value: Long) {
            bytes.write((value and 0xff).toInt())
            bytes.write(((value ushr 8) and 0xff).toInt())
            bytes.write(((value ushr 16) and 0xff).toInt())
            bytes.write(((value ushr 24) and 0xff).toInt())
        }

        repeat(2) {
            localOffsets += bytes.size()
            u32(0x04034b50L) // local file header signature
            u16(20); u16(0); u16(0) // version, flags, stored method
            u16(0); u16(0) // DOS time and date
            u32(crc); u32(data.size.toLong()); u32(data.size.toLong())
            u16(name.size); u16(0) // name length, extra length
            bytes.write(name); bytes.write(data)
        }

        val centralOffset = bytes.size()
        repeat(2) { index ->
            u32(0x02014b50L) // central directory signature
            u16(20); u16(20); u16(0); u16(0) // versions, flags, stored method
            u16(0); u16(0) // DOS time and date
            u32(crc); u32(data.size.toLong()); u32(data.size.toLong())
            u16(name.size); u16(0); u16(0) // name, extra, comment lengths
            u16(0); u16(0); u32(0) // disk, internal/external attributes
            u32(localOffsets[index].toLong())
            bytes.write(name)
        }
        val centralSize = bytes.size() - centralOffset
        u32(0x06054b50L) // end of central directory signature
        u16(0); u16(0); u16(2); u16(2)
        u32(centralSize.toLong()); u32(centralOffset.toLong()); u16(0)
        file.writeBytes(bytes.toByteArray())
    }

    private fun validateEntries(vararg entries: Pair<String, Int>): FusionBundleValidation {
        val file = Files.createTempFile("fusion-limits", ".zip").toFile()
        try {
            val block = ByteArray(8192) { 32 }
            java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
                for ((name, size) in entries) {
                    zip.putNextEntry(java.util.zip.ZipEntry(name))
                    repeat(size / block.size) { zip.write(block) }
                    zip.write(block, 0, size % block.size)
                    zip.closeEntry()
                }
            }
            return FusionAnalysisBundleExporter.validateZip(file)
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsOversizeInflatedMember() {
        val result = validateEntries("features.csv" to (4 * 1024 * 1024 + 1))
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.contains("entry exceeds size limit") })
    }

    @Test
    fun exactMemberSizesStillCountAgainstAggregateLimit() {
        val max = 4 * 1024 * 1024
        val result = validateEntries("features.csv" to max, "outliers.csv" to max, "associations.csv" to 1)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.contains("bundle exceeds total size limit") })
    }

    @Test
    fun rejectsUnexpectedMemberAndExcessiveCount() {
        val unknown = validateEntries("other.csv" to 1)
        assertTrue(unknown.errors.any { it.contains("unexpected bundle entry") })
        val tooMany = validateEntries(*Array(8) { "entry-$it" to 1 })
        assertTrue(tooMany.errors.any { it.contains("too many bundle entries") })
    }

    @Test
    fun bundleContainsManifestFeaturesFindingsAndIntegrityWithMatchingHashes() {
        val directory = Files.createTempDirectory("fusion-bundle-test").toFile()
        try {
            val output = File(directory, "analysis.zip")
            val receipt = FusionAnalysisBundleExporter.writeZip(
                outputFile = output,
                sessionId = "test-session",
                generatedAtUtcMs = 1234L,
                inputObservationCount = 12,
                snapshot = snapshot(),
                sessionObservationCount = 100,
                analysisScope = "LATEST_BOUNDED_WINDOW",
                inputWindowLimit = 512,
                firstSequenceNumber = 89L,
                lastSequenceNumber = 100L
            )
            assertTrue(output.isFile)
            ZipFile(output).use { zip ->
                assertTrue(zip.getEntry("manifest.json") != null)
                assertTrue(zip.getEntry("features.csv") != null)
                assertTrue(zip.getEntry("associations.csv") != null)
                assertTrue(zip.getEntry("outliers.csv") != null)
                assertTrue(zip.getEntry("sources.json") != null)
                assertTrue(zip.getEntry("findings.json") != null)
                assertTrue(zip.getEntry("integrity.json") != null)
                val features = readEntry(zip, "features.csv")
                assertTrue(features.contains("wifi.rssi_dbm"))
                assertTrue(features.contains("UNVERIFIED"))
                val manifest = readEntry(zip, "manifest.json")
                assertTrue(manifest.contains("rawObservationsIncluded\":false"))
                assertTrue(manifest.contains("\"sessionObservationCount\":100"))
                assertTrue(manifest.contains("\"analysisScope\":\"LATEST_BOUNDED_WINDOW\""))
                assertTrue(manifest.contains("\"inputWindowLimit\":512"))
                assertTrue(manifest.contains("\"fullSessionIncluded\":false"))
                assertTrue(manifest.contains("\"firstSequenceNumber\":89"))
                assertTrue(manifest.contains("\"lastSequenceNumber\":100"))
                assertTrue(manifest.contains("SSID_BSSID_BLE_ADDRESS_NAME_RAW_MANUFACTURER_BYTES_OMITTED"))
                val integrity = readEntry(zip, "integrity.json")
                assertTrue(integrity.contains(receipt.entrySha256.getValue("features.csv")))
                assertTrue(zip.getEntry("assistance_requests.csv") == null)
                assertTrue(manifest.contains("\"schemaVersion\":\"fusion-bundle/3\""))
                assertEquals(1, receipt.rowCounts.getValue("features"))
                assertEquals(1, receipt.rowCounts.getValue("findings"))
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun bundleIsDeterministicForSameSnapshotAndGeneratedTime() {
        val directory = Files.createTempDirectory("fusion-bundle-determinism").toFile()
        try {
            val first = File(directory, "first.zip")
            val second = File(directory, "second.zip")
            FusionAnalysisBundleExporter.writeZip(first, "test-session", 1234L, 12, snapshot())
            FusionAnalysisBundleExporter.writeZip(second, "test-session", 1234L, 12, snapshot())
            ZipFile(first).use { zipA ->
                ZipFile(second).use { zipB ->
                    assertEquals(readEntry(zipA, "manifest.json"), readEntry(zipB, "manifest.json"))
                    assertEquals(readEntry(zipA, "features.csv"), readEntry(zipB, "features.csv"))
                    assertEquals(readEntry(zipA, "integrity.json"), readEntry(zipB, "integrity.json"))
                }
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun validatorConfirmsHashesAndRowCounts() {
        val directory = Files.createTempDirectory("fusion-bundle-validation").toFile()
        try {
            val output = File(directory, "bundle.zip")
            FusionAnalysisBundleExporter.writeZip(output, "test-session", 1234L, 12, snapshot())
            val validation = FusionAnalysisBundleExporter.validateZip(output)
            assertTrue(validation.isValid)
            assertTrue(validation.errors.isEmpty())
            assertEquals(1, validation.rowCounts.getValue("features"))
            assertEquals(1, validation.rowCounts.getValue("findings"))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun validatorDetectsModifiedEntryContent() {
        val directory = Files.createTempDirectory("fusion-bundle-tamper").toFile()
        try {
            val original = File(directory, "original.zip")
            val tampered = File(directory, "tampered.zip")
            FusionAnalysisBundleExporter.writeZip(original, "test-session", 1234L, 12, snapshot())
            ZipFile(original).use { source ->
                java.util.zip.ZipOutputStream(tampered.outputStream()).use { target ->
                    val entries = source.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val bytes = if (entry.name == "features.csv") {
                            "featureId,value,unit\\nwrong,0,unit\\n".toByteArray()
                        } else {
                            source.getInputStream(entry).use { it.readBytes() }
                        }
                        target.putNextEntry(java.util.zip.ZipEntry(entry.name))
                        target.write(bytes)
                        target.closeEntry()
                    }
                }
            }
            val validation = FusionAnalysisBundleExporter.validateZip(tampered)
            assertFalse(validation.isValid)
            assertTrue(validation.errors.any { it.contains("hash mismatch", ignoreCase = true) })
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun validatorRejectsDuplicateEntryNames() {
        val directory = Files.createTempDirectory("fusion-bundle-duplicate-entry").toFile()
        try {
            val duplicate = File(directory, "duplicate.zip")
            writeDuplicateNameZip(duplicate)

            val validation = FusionAnalysisBundleExporter.validateZip(duplicate)
            assertFalse(validation.isValid)
            assertTrue(validation.errors.any { it == "duplicate bundle entry: features.csv" })
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun exporterRefusesOverwriteAndDoesNotSerializeRadioIdentityFields() {
        val directory = Files.createTempDirectory("fusion-bundle-redaction").toFile()
        try {
            val output = File(directory, "bundle.zip")
            FusionAnalysisBundleExporter.writeZip(output, "test-session", 1234L, 12, snapshot())
            var refused = false
            try {
                FusionAnalysisBundleExporter.writeZip(output, "test-session", 1234L, 12, snapshot())
            } catch (_: IllegalArgumentException) {
                refused = true
            }
            assertTrue(refused)
            ZipFile(output).use { zip ->
                val joined = zip.entries().asSequence().joinToString("\n") { entry -> readEntry(zip, entry.name) }
                assertFalse(joined.contains("my-private-ssid"))
                assertFalse(joined.contains("AA:BB:CC:DD:EE:FF"))
                assertFalse(joined.contains("device-name-example"))
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
