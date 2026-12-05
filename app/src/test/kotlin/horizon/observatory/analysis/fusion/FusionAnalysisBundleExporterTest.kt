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
        assistanceRequests = listOf(
            FusionAssistanceRequestEvent(
                observationId = 41L,
                sequenceNumber = 8L,
                attemptedAtUtcMs = 2233L,
                command = "force_psds_injection",
                status = "REQUEST_ATTEMPTED_UNVERIFIED",
                providerReturnValue = true,
                detail = "Provider command attempted; no independent completion receipt.",
                outcomeVerified = false
            )
        )
    )

    private fun readEntry(zip: ZipFile, name: String): String =
        zip.getInputStream(zip.getEntry(name)).bufferedReader().use { it.readText() }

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
                assertTrue(zip.getEntry("assistance_requests.csv") != null)
                assertTrue(zip.getEntry("integrity.json") != null)
                val assistance = readEntry(zip, "assistance_requests.csv")
                assertTrue(assistance.contains("force_psds_injection"))
                assertTrue(assistance.contains("REQUEST_ATTEMPTED_UNVERIFIED"))
                assertTrue(assistance.contains(",true,Provider command attempted; no independent completion receipt.,false"))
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
                assertTrue(integrity.contains(receipt.entrySha256.getValue("assistance_requests.csv")))
                assertTrue(manifest.contains("\"schemaVersion\":\"fusion-bundle/2\""))
                assertTrue(manifest.contains("\"assistanceRequestCount\":1"))
                assertEquals(1, receipt.rowCounts.getValue("features"))
                assertEquals(1, receipt.rowCounts.getValue("findings"))
                assertEquals(1, receipt.rowCounts.getValue("assistanceRequests"))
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
