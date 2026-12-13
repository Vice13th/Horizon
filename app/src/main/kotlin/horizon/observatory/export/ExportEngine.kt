package horizon.observatory.export

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import android.util.JsonReader
import android.util.JsonToken
import horizon.observatory.domain.model.IncrementalIntegrityAudit
import horizon.observatory.domain.model.RawObservationView
import horizon.observatory.analysis.gnss.GnssCorrelationEngine
import horizon.observatory.export.model.DatasetManifest
import horizon.observatory.storage.entity.ObservationEntity
import horizon.observatory.storage.entity.SessionEntity
import horizon.observatory.storage.repository.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.concurrent.Executors

/**
 * Exports the real persisted session without synthesizing observations.
 * The archive contains measurements, the session event/error log, capability/permission
 * snapshots, integrity evidence, and a self-verification receipt.
 */
internal object GnssExportSafetyPolicy {
    const val MAX_SATELLITES_PER_STATUS_ROW = 2_000

    fun isStatusRowAllowed(count: Int): Boolean = count in 0..MAX_SATELLITES_PER_STATUS_ROW
}

class ExportEngine(
    private val context: Context,
    private val repository: SessionRepository
) {
    sealed class ExportResult {
        data class Success(val zipFile: File, val observationCount: Int) : ExportResult()
        data class Failed(val stage: String, val reason: String) : ExportResult()
    }

    private data class CollectedExport(
        val roomCount: Int,
        val systemEventCount: Int,
        val errorEventCount: Int,
        val gnssCorrelationSourceRows: Int,
        val gnssPayloadChars: Long,
        val audit: horizon.observatory.domain.model.IntegrityAuditResult,
        val gnssSummary: GnssSpoolSummary,
        val observedGnssDiagnostics: GnssObservedDiagnostics
    )

    private data class ObservationArtifacts(
        val jsonFile: File,
        val csvFile: File,
        val eventsJsonFile: File,
        val eventsCsvFile: File,
        val sessionLogFile: File,
        val outputCount: Int,
        val jsonCount: Int,
        val outputEventCount: Int,
        val eventJsonCount: Int
    )

    private data class GnssArtifacts(
        val domainFile: File,
        val satelliteEvidenceCsvFile: File,
        val antennaEvidenceFile: File
    )

    private data class ExportArtifactBundle(
        val filesWithoutChecksums: List<File>,
        val expectedCount: Int,
        val gnssSummary: GnssSpoolSummary
    )

    private class ExportStageFailure(val stage: String, message: String) : Exception(message)

    suspend fun exportSession(sessionId: String): ExportResult = withContext(Dispatchers.IO) {
        val session = repository.getSession(sessionId)
            ?: return@withContext ExportResult.Failed("lookup", "No session found for id=" + sessionId)
        if (!SessionExportEligibilityPolicy.canExportArchive(session.lifecycleState)) {
            return@withContext ExportResult.Failed(
                "eligibility",
                "Only COMPLETED or CRASH_CLOSED sessions can be exported as immutable snapshots; state=" + session.lifecycleState + "."
            )
        }

        val safeSessionToken = safeFileToken(sessionId)
        val tempDir = File(context.cacheDir, "export_tmp_" + safeSessionToken + "_" + System.nanoTime())
        var spoolDispatcher: ExecutorCoroutineDispatcher? = null
        var correlationSpool: GnssCorrelationSpool? = null

        try {
            check(tempDir.mkdirs()) { "Unable to create export temp directory: " + tempDir }
            val spoolExecutor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "horizon-gnss-spool")
            }
            val dispatcher = spoolExecutor.asCoroutineDispatcher()
            spoolDispatcher = dispatcher
            Log.i(TAG, "GNSS spool freeDiskBytes=" + tempDir.usableSpace + " pageSize=256")
            val correlationEngine = GnssCorrelationEngine()
            val activeSpool = withContext(dispatcher) {
                GnssCorrelationSpool(File(tempDir, "gnss-correlation-spool.sqlite"), dispatcher)
            }
            correlationSpool = activeSpool

            val collected = collectAndCorrelate(sessionId, activeSpool, correlationEngine)
            val artifacts = writePrimaryArtifacts(session, sessionId, collected, activeSpool, tempDir)
            buildAndPublishArchive(sessionId, safeSessionToken, artifacts, tempDir)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ExportStageFailure) {
            ExportResult.Failed(failure.stage, failure.message ?: failure.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Export failed for session=" + sessionId, e)
            ExportResult.Failed("exception", e.message ?: e.toString())
        } finally {
            try {
                correlationSpool?.let { spool ->
                    runCatching {
                        withContext(NonCancellable) { spool.closeAndDelete() }
                    }.onSuccess { deleted ->
                        if (!deleted) Log.w(TAG, "Private GNSS spool file remained after close")
                    }.onFailure {
                        Log.w(TAG, "Unable to close/delete private GNSS spool", it)
                    }
                }
            } finally {
                spoolDispatcher?.close()
                tempDir.deleteRecursively()
            }
        }
    }

    private suspend fun collectAndCorrelate(
        sessionId: String,
        spool: GnssCorrelationSpool,
        correlationEngine: GnssCorrelationEngine
    ): CollectedExport {
        val roomCount = repository.countObservations(sessionId)
        val auditBuilder = IncrementalIntegrityAudit()
        var gnssCorrelationSourceRows = 0
        var preflightCount = 0
        var systemEventCount = 0
        var errorEventCount = 0
        var gnssPayloadChars = 0L
        var afterSequence = Long.MIN_VALUE
        val observedGnssDiagnostics = GnssObservedDiagnosticsBuilder()

        while (true) {
            currentCoroutineContext().ensureActive()
            val page = repository.getObservationPage(sessionId, afterSequence, PAGE_SIZE)
            if (page.isEmpty()) break
            for (row in page) {
                observedGnssDiagnostics.append(row)
                preflightCount += 1
                auditBuilder.append(
                    RawObservationView(
                        sequenceNumber = row.sequenceNumber,
                        sourceMonotonicTimestampNs = row.monotonicTimestampNs,
                        ingestionMonotonicTimestampNs = row.ingestionMonotonicTimestampNs,
                        provider = row.provider
                    )
                )
                when (row.type) {
                    "SYSTEM_EVENT" -> systemEventCount += 1
                    "ERROR_EVENT" -> errorEventCount += 1
                }

                if (row.type in GNSS_CORRELATION_TYPES) {
                    gnssCorrelationSourceRows += 1
                    gnssPayloadChars += row.rawPayloadJson.length.toLong()
                    if (row.type == "GNSS_STATUS") {
                        val satellites = runCatching {
                            JSONObject(row.rawPayloadJson).optJSONArray("satellites")?.length() ?: 0
                        }.getOrDefault(0)
                        if (!GnssExportSafetyPolicy.isStatusRowAllowed(satellites)) {
                            throw ExportStageFailure(
                                "GNSS correlation safety limit",
                                "GNSS status satellite-row budget exceeded; export aborted without altering source evidence."
                            )
                        }
                    }
                }
            }
            spool.ingestPage(page, correlationEngine)
            afterSequence = page.last().sequenceNumber
        }

        if (preflightCount != roomCount) {
            throw ExportStageFailure(
                "pre-write verification",
                "Paged preflight count (" + preflightCount + ") != Room COUNT(*) (" + roomCount + ")"
            )
        }
        val audit = auditBuilder.finish()
        val gnssSummary = spool.finish(correlationEngine)
        Log.i(TAG, "GNSS spool finalized sourceRows=" + gnssCorrelationSourceRows +
            " rawPayloadChars=" + gnssPayloadChars + " evidence=" + gnssSummary.satelliteEvidenceCount +
            " latest=" + gnssSummary.latestSatelliteEvidenceCount)
        return CollectedExport(
            roomCount = roomCount,
            systemEventCount = systemEventCount,
            errorEventCount = errorEventCount,
            gnssCorrelationSourceRows = gnssCorrelationSourceRows,
            gnssPayloadChars = gnssPayloadChars,
            audit = audit,
            gnssSummary = gnssSummary,
            observedGnssDiagnostics = observedGnssDiagnostics.finish()
        )
    }

    private suspend fun writeObservationArtifacts(
        session: SessionEntity,
        sessionId: String,
        collected: CollectedExport,
        tempDir: File
    ): ObservationArtifacts {
        val jsonFile = File(tempDir, "observations.json")
        val csvFile = File(tempDir, "observations.csv")
        val eventsJsonFile = File(tempDir, "session_events.json")
        val eventsCsvFile = File(tempDir, "session_events.csv")
        val sessionLogFile = File(tempDir, "session_log.txt")
        var outputCount = 0
        var outputEventCount = 0
        var jsonCount = 0
        var eventJsonCount = 0

        val jsonArray = StreamingJsonArrayWriter.open(jsonFile)
        val eventJsonArray = StreamingJsonArrayWriter.open(eventsJsonFile)
        try {
            jsonArray.use { json ->
                eventJsonArray.use { events ->
                    csvFile.bufferedWriter().use { csvWriter ->
                        eventsCsvFile.bufferedWriter().use { eventCsvWriter ->
                            sessionLogFile.bufferedWriter().use { logWriter ->
                                csvWriter.appendLine(CSV_HEADER)
                                eventCsvWriter.appendLine(EVENT_CSV_HEADER)
                                writeSessionLogHeader(session, collected.roomCount, collected.audit, logWriter)
                                var outputAfterSequence = Long.MIN_VALUE
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val page = repository.getObservationPage(sessionId, outputAfterSequence, PAGE_SIZE)
                                    if (page.isEmpty()) break
                                    for (row in page) {
                                        json.append(row.toJson())
                                        csvWriter.appendLine(row.toCsvRow())
                                        if (row.type == "SYSTEM_EVENT" || row.type == "ERROR_EVENT") {
                                            events.append(row.toJson())
                                            eventCsvWriter.appendLine(row.toEventCsvRow())
                                            logWriter.appendLine(
                                                "[seq=" + row.sequenceNumber + "] [" + row.timestampUtcMs + "] [" +
                                                    row.type + "] [" + row.provider + "] " + row.rawPayloadJson
                                            )
                                            outputEventCount += 1
                                        }
                                        outputCount += 1
                                    }
                                    outputAfterSequence = page.last().sequenceNumber
                                }
                                json.finish()
                                events.finish()
                                jsonCount = json.count
                                eventJsonCount = events.count
                            }
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        }

        return ObservationArtifacts(
            jsonFile = jsonFile,
            csvFile = csvFile,
            eventsJsonFile = eventsJsonFile,
            eventsCsvFile = eventsCsvFile,
            sessionLogFile = sessionLogFile,
            outputCount = outputCount,
            jsonCount = jsonCount,
            outputEventCount = outputEventCount,
            eventJsonCount = eventJsonCount
        )
    }

    private suspend fun writeGnssArtifacts(
        spool: GnssCorrelationSpool,
        summary: GnssSpoolSummary,
        tempDir: File
    ): GnssArtifacts {
        val domainFile = File(tempDir, "gnss_domain_snapshot.json")
        GnssDomainSnapshotJsonWriter.write(domainFile, spool)

        val satelliteCsvFile = File(tempDir, "satellite_evidence.csv")
        val satelliteCsvCount = spool.satelliteEvidenceCsv(satelliteCsvFile)
        if (satelliteCsvCount != summary.satelliteEvidenceCount) {
            throw ExportStageFailure(
                "GNSS artifact verification",
                "Satellite evidence CSV count mismatch: expected=" + summary.satelliteEvidenceCount +
                    " actual=" + satelliteCsvCount
            )
        }

        val antennaFile = File(tempDir, "gnss_antenna_evidence.json")
        val antennaJsonCount = GnssDomainSnapshotJsonWriter.writeAntennaEvidence(antennaFile, spool)
        if (antennaJsonCount != summary.antennaEvidenceCount) {
            throw ExportStageFailure(
                "GNSS artifact verification",
                "Antenna evidence JSON count mismatch: expected=" + summary.antennaEvidenceCount +
                    " actual=" + antennaJsonCount
            )
        }
        return GnssArtifacts(domainFile, satelliteCsvFile, antennaFile)
    }

    private suspend fun writePrimaryArtifacts(
        session: SessionEntity,
        sessionId: String,
        collected: CollectedExport,
        spool: GnssCorrelationSpool,
        tempDir: File
    ): ExportArtifactBundle {
        val manifest = DatasetManifest(
            exportTimestampUtcMs = System.currentTimeMillis(),
            schemaVersion = session.schemaVersion,
            sessionId = sessionId,
            deviceManufacturer = session.deviceManufacturer,
            deviceModel = session.deviceModel,
            totalObservations = collected.roomCount,
            totalSystemEvents = collected.systemEventCount,
            totalErrorEvents = collected.errorEventCount,
            startTimeUtcMs = session.startTimeMs,
            endTimeUtcMs = session.endTimeMs,
            capabilityReportJson = session.capabilityReportJson,
            permissionStateJson = session.permissionStateJson,
            sequenceMin = collected.audit.firstSequence,
            sequenceMax = collected.audit.lastSequence,
            integrityClean = collected.audit.isClean,
            sequenceContiguous = collected.audit.sequenceContiguous,
            ingestionTimestampsNonDecreasing = collected.audit.ingestionTimestampsNonDecreasing,
            ingestionTimestampedObservationCount = collected.audit.ingestionTimestampedObservationCount,
            sourceTimestampRegressions = collected.audit.sourceTimestampRegressions,
            sourceTimestampedObservationCount = collected.audit.sourceTimestampedObservationCount,
            gnssDeliveryDiagnosticsJson = runCatching {
                JSONObject(session.deviceMetadataJson).optJSONObject("gnssDeliveryDiagnostics")?.toString() ?: "{}"
            }.getOrDefault("{}")
        )
        val manifestFile = File(tempDir, "dataset_manifest.json")
        manifestFile.writeText(manifest.toJson().toString(2))

        val observations = writeObservationArtifacts(session, sessionId, collected, tempDir)
        if (observations.outputCount != collected.roomCount ||
            observations.jsonCount != collected.roomCount ||
            observations.outputEventCount != collected.systemEventCount + collected.errorEventCount ||
            observations.eventJsonCount != observations.outputEventCount
        ) {
            throw ExportStageFailure(
                "stream verification",
                "Pass count mismatch: room=" + collected.roomCount +
                    " output=" + observations.outputCount + " json=" + observations.jsonCount +
                    " events=" + observations.outputEventCount + "/" + observations.eventJsonCount
            )
        }

        val capabilityFile = File(tempDir, "capabilities.json")
        capabilityFile.writeText(JSONObject(session.capabilityReportJson).toString(2))
        val permissionsFile = File(tempDir, "permissions.json")
        permissionsFile.writeText(JSONObject(session.permissionStateJson).toString(2))
        val auditFile = File(tempDir, "integrity_audit.json")
        auditFile.writeText(collected.audit.toJson().toString(2))
        val observedGnssDiagnosticsFile = File(tempDir, "gnss_observed_diagnostics.json")
        observedGnssDiagnosticsFile.writeText(collected.observedGnssDiagnostics.toJson().toString(2))

        val gnss = writeGnssArtifacts(spool, collected.gnssSummary, tempDir)
        val sqliteFile = File(tempDir, "horizon_session.sqlite")
        writeSessionSqlite(sqliteFile, session, sessionId, collected.audit, collected.roomCount)

        val csvRowCount = observations.csvFile.useLines { it.drop(1).count { row -> row.isNotBlank() } }
        val sqliteCount = verifySqlite(sqliteFile, sessionId)
        if (observations.jsonCount != collected.roomCount ||
            csvRowCount != collected.roomCount ||
            sqliteCount != collected.roomCount
        ) {
            throw ExportStageFailure(
                "post-write verification",
                "Count mismatch: room=" + collected.roomCount + " json=" + observations.jsonCount +
                    " csv=" + csvRowCount + " sqlite=" + sqliteCount
            )
        }

        return ExportArtifactBundle(
            filesWithoutChecksums = listOf(
                manifestFile,
                observations.jsonFile,
                observations.csvFile,
                observations.eventsJsonFile,
                observations.eventsCsvFile,
                observations.sessionLogFile,
                capabilityFile,
                permissionsFile,
                auditFile,
                observedGnssDiagnosticsFile,
                gnss.domainFile,
                gnss.satelliteEvidenceCsvFile,
                gnss.antennaEvidenceFile,
                sqliteFile
            ),
            expectedCount = collected.roomCount,
            gnssSummary = collected.gnssSummary
        )
    }

    private suspend fun buildAndPublishArchive(
        sessionId: String,
        safeSessionToken: String,
        artifacts: ExportArtifactBundle,
        tempDir: File
    ): ExportResult.Success {
        val exportsBase = context.getExternalFilesDir(null) ?: context.filesDir
        val exportsDir = File(exportsBase, "exports").apply {
            if (!exists()) check(mkdirs()) { "Unable to create exports directory: " + this }
            check(isDirectory) { "Exports path is not a directory: " + this }
        }
        val finalFile = File(exportsDir, "horizon_session_" + safeSessionToken + ".zip")
        val temporaryZip = File(exportsDir, "." + safeSessionToken + "." + System.nanoTime() + ".zip.tmp")
        try {
            check(!temporaryZip.exists()) { "Temporary ZIP path collision: " + temporaryZip }
            val checksumsFile = File(tempDir, "checksums.sha256")
            checksumsFile.bufferedWriter().use { writer ->
                artifacts.filesWithoutChecksums.forEach { file ->
                    writer.appendLine(sha256File(file) + "  " + file.name)
                }
            }
            val archiveFiles = artifacts.filesWithoutChecksums + checksumsFile
            ZipOutputStream(temporaryZip.outputStream().buffered()).use { zip ->
                archiveFiles.forEach { file ->
                    zip.putNextEntry(ZipEntry(file.name))
                    file.inputStream().use { input -> input.copyTo(zip) }
                    zip.closeEntry()
                }
            }

            val readback = verifyFinalArchive(
                temporaryZip, sessionId, artifacts.expectedCount, artifacts.gnssSummary
            )
            if (readback != null) throw ExportStageFailure("readback", readback)
            replaceAtomically(temporaryZip, finalFile)
            Log.i(TAG, "Export SUCCESS session=" + sessionId +
                " observations=" + artifacts.expectedCount + " file=" + finalFile)
            return ExportResult.Success(finalFile, artifacts.expectedCount)
        } finally {
            temporaryZip.delete()
        }
    }
    /**
     * Writes a JSON array incrementally. Avoids retaining every JSONObject and one giant
     * pretty-printed String at once when exporting long measurement sessions.
     */
    private fun writeJsonArray(file: File, objects: Sequence<JSONObject>): Int {
        var count = 0
        file.bufferedWriter().use { writer ->
            writer.append("[\n")
            objects.forEach { item ->
                if (count > 0) writer.append(",\n")
                writer.append("  ")
                writer.append(item.toString())
                count += 1
            }
            writer.append("\n]\n")
        }
        return count
    }

    private suspend fun writeSessionSqlite(
        file: File,
        session: SessionEntity,
        sessionId: String,
        audit: horizon.observatory.domain.model.IntegrityAuditResult,
        expectedCount: Int
    ): Int {
        var writtenCount = 0
        val db = SQLiteDatabase.openOrCreateDatabase(file.absolutePath, null)
        try {
            db.execSQL("PRAGMA foreign_keys=ON")
            db.execSQL("CREATE TABLE sessions (sessionId TEXT PRIMARY KEY, startTimeMs INTEGER NOT NULL, endTimeMs INTEGER, lifecycleState TEXT NOT NULL, deviceManufacturer TEXT NOT NULL, deviceModel TEXT NOT NULL, androidVersion TEXT NOT NULL, sdkVersion INTEGER NOT NULL, applicationVersion TEXT NOT NULL, schemaVersion INTEGER NOT NULL, deviceMetadataJson TEXT NOT NULL, capabilityReportJson TEXT NOT NULL, permissionStateJson TEXT NOT NULL)")
            db.execSQL("CREATE TABLE observations (observationId INTEGER PRIMARY KEY, sessionId TEXT NOT NULL, sequenceNumber INTEGER NOT NULL, timestampUtcMs INTEGER NOT NULL, monotonicTimestampNs INTEGER, ingestionMonotonicTimestampNs INTEGER, timestampDomain TEXT NOT NULL, timestampUncertaintyNs INTEGER, source TEXT NOT NULL, technology TEXT NOT NULL, type TEXT NOT NULL, provider TEXT NOT NULL, rawPayloadJson TEXT NOT NULL, normalizedPayloadJson TEXT NOT NULL, capabilityState TEXT NOT NULL, evidenceStatus TEXT NOT NULL, provenance TEXT NOT NULL, UNIQUE(sessionId, sequenceNumber))")
            db.execSQL("CREATE TABLE integrity_audit (sessionId TEXT PRIMARY KEY, observationCount INTEGER NOT NULL, firstSequence INTEGER, lastSequence INTEGER, sequenceContiguous INTEGER NOT NULL, ingestionTimestampsNonDecreasing INTEGER NOT NULL, ingestionTimestampedObservationCount INTEGER NOT NULL, sourceTimestampRegressions INTEGER NOT NULL, sourceTimestampedObservationCount INTEGER NOT NULL)")
            // Keep raw SQLite transactions confined to non-suspending blocks. The enclosing
            // Dispatchers.IO coroutine may resume on a different worker after a Room query;
            // SQLiteDatabase transactions are thread-bound.
            db.beginTransaction()
            try {
                val sessionValues = ContentValues().apply {
                    put("sessionId", session.sessionId); put("startTimeMs", session.startTimeMs)
                    session.endTimeMs?.let { put("endTimeMs", it) }
                    put("lifecycleState", session.lifecycleState); put("deviceManufacturer", session.deviceManufacturer)
                    put("deviceModel", session.deviceModel); put("androidVersion", session.androidVersion)
                    put("sdkVersion", session.sdkVersion); put("applicationVersion", session.applicationVersion)
                    put("schemaVersion", session.schemaVersion); put("deviceMetadataJson", session.deviceMetadataJson)
                    put("capabilityReportJson", session.capabilityReportJson); put("permissionStateJson", session.permissionStateJson)
                }
                db.insertOrThrow("sessions", null, sessionValues)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            var afterSequence = Long.MIN_VALUE
            while (true) {
                currentCoroutineContext().ensureActive()
                val page = repository.getObservationPage(sessionId, afterSequence, PAGE_SIZE)
                if (page.isEmpty()) break
                db.beginTransaction()
                try {
                    for (row in page) {
                        val values = ContentValues().apply {
                            put("observationId", row.observationId); put("sessionId", row.sessionId); put("sequenceNumber", row.sequenceNumber)
                            put("timestampUtcMs", row.timestampUtcMs); row.monotonicTimestampNs?.let { put("monotonicTimestampNs", it) }
                            row.ingestionMonotonicTimestampNs?.let { put("ingestionMonotonicTimestampNs", it) }
                            put("timestampDomain", row.timestampDomain); row.timestampUncertaintyNs?.let { put("timestampUncertaintyNs", it) }
                            put("source", row.source); put("technology", row.technology); put("type", row.type); put("provider", row.provider)
                            put("rawPayloadJson", row.rawPayloadJson); put("normalizedPayloadJson", row.normalizedPayloadJson)
                            put("capabilityState", row.capabilityState); put("evidenceStatus", row.evidenceStatus); put("provenance", row.provenance)
                        }
                        db.insertOrThrow("observations", null, values)
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                writtenCount += page.size
                afterSequence = page.last().sequenceNumber
            }
            check(writtenCount == expectedCount) {
                "SQLite export row count changed during export: expected=$expectedCount actual=$writtenCount"
            }

            db.beginTransaction()
            try {
                val auditValues = ContentValues().apply {
                    put("sessionId", session.sessionId); put("observationCount", audit.observationCount)
                    audit.firstSequence?.let { put("firstSequence", it) }
                    audit.lastSequence?.let { put("lastSequence", it) }
                    put("sequenceContiguous", if (audit.sequenceContiguous) 1 else 0)
                    put("ingestionTimestampsNonDecreasing", if (audit.ingestionTimestampsNonDecreasing) 1 else 0)
                    put("ingestionTimestampedObservationCount", audit.ingestionTimestampedObservationCount)
                    put("sourceTimestampRegressions", audit.sourceTimestampRegressions)
                    put("sourceTimestampedObservationCount", audit.sourceTimestampedObservationCount)
                }
                db.insertOrThrow("integrity_audit", null, auditValues)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            db.close()
        }
        return writtenCount
    }

    private fun verifySqliteDeviceMetadata(file: File, sessionId: String): String {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val cursor = db.rawQuery("SELECT deviceMetadataJson FROM sessions WHERE sessionId = ?", arrayOf(sessionId))
            try {
                check(cursor.moveToFirst()) { "SQLite session metadata row missing" }
                return cursor.getString(0)
            } finally {
                cursor.close()
            }
        } finally {
            db.close()
        }
    }

    private fun verifySqliteObservationTypeCounts(file: File, sessionId: String): Map<String, Int> {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val counts = linkedMapOf<String, Int>()
            val cursor = db.rawQuery(
                "SELECT type, COUNT(*) FROM observations WHERE sessionId = ? GROUP BY type",
                arrayOf(sessionId)
            )
            try {
                while (cursor.moveToNext()) counts[cursor.getString(0)] = cursor.getInt(1)
            } finally {
                cursor.close()
            }
            return counts
        } finally {
            db.close()
        }
    }

    private fun verifySqlite(file: File, sessionId: String): Int {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val sessionCursor = db.rawQuery("SELECT COUNT(*) FROM sessions WHERE sessionId = ?", arrayOf(sessionId))
            try {
                check(sessionCursor.moveToFirst() && sessionCursor.getInt(0) == 1) { "SQLite session row missing" }
            } finally {
                sessionCursor.close()
            }
            val observationCursor = db.rawQuery("SELECT COUNT(*) FROM observations WHERE sessionId = ?", arrayOf(sessionId))
            try {
                check(observationCursor.moveToFirst()) { "SQLite observation count query failed" }
                return observationCursor.getInt(0)
            } finally {
                observationCursor.close()
            }
        } finally {
            db.close()
        }
    }

    private fun verifyFinalArchive(
        file: File,
        sessionId: String,
        expectedCount: Int,
        expectedGnss: GnssSpoolSummary
    ): String? {
        // Verify the archive using disk-backed entries. readBytes() plus retained JSON/CSV strings
        // duplicated the largest export payloads in the 256 MiB app heap and caused OOM on long sessions.
        val verifyDir = File(file.parentFile, "readback_" + safeFileToken(sessionId) + "_" + System.nanoTime())
        try {
            check(verifyDir.mkdirs()) { "Unable to create archive readback directory" }
            val entryFiles = linkedMapOf<String, File>()
            val entryHashes = linkedMapOf<String, String>()
            ZipInputStream(file.inputStream().buffered()).use { zipInput ->
                while (true) {
                    val entry = zipInput.nextEntry ?: break
                    check(!entry.isDirectory && entry.name == File(entry.name).name) {
                        "Unexpected archive path: ${entry.name}"
                    }
                    val entryFile = File(verifyDir, entry.name)
                    entryFile.outputStream().buffered().use { output -> zipInput.copyTo(output) }
                    entryFiles[entry.name] = entryFile
                    entryHashes[entry.name] = sha256File(entryFile)
                    zipInput.closeEntry()
                }
            }

            val required = listOf(
                "dataset_manifest.json", "observations.json", "observations.csv",
                "session_events.json", "session_events.csv", "session_log.txt",
                "integrity_audit.json", "capabilities.json", "permissions.json",
                "gnss_observed_diagnostics.json",
                "gnss_domain_snapshot.json", "satellite_evidence.csv",
                "gnss_antenna_evidence.json", "checksums.sha256", "horizon_session.sqlite"
            )
            val missing = required.filter { entryFiles[it] == null }
            check(missing.isEmpty()) { "Required archive entries missing: ${missing.joinToString()}" }

            val checksumsFile = entryFiles.getValue("checksums.sha256")
            val checksumLines = checksumsFile.readLines().filter { it.isNotBlank() }
            checksumLines.forEach { line ->
                val parts = line.trim().split(Regex("\\s+"), limit = 2)
                check(parts.size == 2) { "Invalid checksum line: $line" }
                val expectedHash = parts[0]
                val entryName = parts[1].trim()
                check(entryName != "checksums.sha256") { "Checksum file must not checksum itself" }
                check(entryHashes[entryName] == expectedHash) { "Checksum mismatch for $entryName" }
            }
            check(checksumLines.size == entryFiles.size - 1) { "Unexpected checksum entry count" }

            val manifest = JSONObject(entryFiles.getValue("dataset_manifest.json").readText())
            check(manifest.optString("sessionId") == sessionId) { "Manifest sessionId mismatch" }
            check(manifest.optInt("totalObservations", -1) == expectedCount) { "Manifest count mismatch" }
            val diagnostics = manifest.optJSONObject("gnssDeliveryDiagnostics")
                ?: error("GNSS delivery diagnostics missing from manifest")
            if (diagnostics.length() > 0) {
                check(diagnostics.optInt("schemaVersion", -1) == 1) { "Unsupported GNSS diagnostics schema" }
                if (diagnostics.optString("state") == "FINALIZED") {
                    check(diagnostics.optBoolean("invariantsHold", false)) { "GNSS delivery diagnostics invariant failed" }
                }
                if (diagnostics.optString("state") == "FINALIZATION_INCOMPLETE" ||
                    diagnostics.optString("state") == "UNAVAILABLE_PROCESS_LOSS") {
                    check(!diagnostics.optBoolean("countsComplete", true)) { "Incomplete GNSS diagnostics incorrectly marked complete" }
                }
            }

            val jsonCount = StreamingJsonArrayWriter.countObjects(entryFiles.getValue("observations.json"))
            val csvCount = entryFiles.getValue("observations.csv").useLines { lines ->
                lines.drop(1).count { it.isNotBlank() }
            }
            val sqliteCount = verifySqlite(entryFiles.getValue("horizon_session.sqlite"), sessionId)
            val sqliteTypeCounts = verifySqliteObservationTypeCounts(entryFiles.getValue("horizon_session.sqlite"), sessionId)
            val observedGnssDiagnostics = JSONObject(
                entryFiles.getValue("gnss_observed_diagnostics.json").readText()
            )
            check(observedGnssDiagnostics.optString("artifactType") == "GNSS_OBSERVED_DIAGNOSTICS") {
                "Unexpected GNSS observed diagnostics artifact type"
            }
            check(observedGnssDiagnostics.optString("evidenceStatus") == "OBSERVED" &&
                observedGnssDiagnostics.optBoolean("diagnosticOnly", false) &&
                observedGnssDiagnostics.optString("scope") == "PERSISTED_SESSION_ROWS_ONLY"
            ) { "GNSS observed diagnostics are not explicitly observed and diagnostic-only" }
            val identityDiagnostics = observedGnssDiagnostics.optJSONObject("identityDiscovery")
                ?: error("GNSS identity discovery diagnostics missing")
            check(identityDiagnostics.optString("sourceObservationType") == "GNSS_STATUS" &&
                identityDiagnostics.optInt("statusObservationRows", -1) ==
                (sqliteTypeCounts["GNSS_STATUS"] ?: 0)
            ) { "GNSS status diagnostics count mismatch" }
            val navigationDiagnostics = observedGnssDiagnostics.optJSONObject("navigationTelemetry")
                ?: error("GNSS navigation telemetry diagnostics missing")
            check(navigationDiagnostics.optString("sourceObservationType") == "GNSS_NAVIGATION_MESSAGE" &&
                navigationDiagnostics.optInt("observationRows", -1) ==
                (sqliteTypeCounts["GNSS_NAVIGATION_MESSAGE"] ?: 0) &&
                navigationDiagnostics.optInt("recordCount", -1) ==
                (sqliteTypeCounts["GNSS_NAVIGATION_MESSAGE"] ?: 0)
            ) { "GNSS navigation telemetry diagnostics count mismatch" }
            check(observedGnssDiagnostics.optJSONArray("nonClaims")?.length() == 3) {
                "GNSS observed diagnostics non-claims missing"
            }
            val sqliteMetadata = verifySqliteDeviceMetadata(entryFiles.getValue("horizon_session.sqlite"), sessionId)
            val sqliteDiagnostics = runCatching { JSONObject(sqliteMetadata).optJSONObject("gnssDeliveryDiagnostics") }.getOrNull()
            check((diagnostics.length() == 0 && sqliteDiagnostics == null) ||
                (sqliteDiagnostics != null && sqliteDiagnostics.toString() == diagnostics.toString())) {
                "GNSS delivery diagnostics mismatch between manifest and SQLite session metadata"
            }
            if (diagnostics.optString("state") == "FINALIZED") {
                val mismatches = horizon.observatory.acquisition.gnss.reconcileAcceptedDeliveriesWithPersistedRows(
                    diagnostics,
                    sqliteTypeCounts
                )
                check(mismatches.isEmpty()) {
                    "GNSS accepted-to-persisted row mismatch: ${mismatches.joinToString(separator = "; ")}"
                }
            }
            val sessionLog = entryFiles.getValue("session_log.txt").readText()
            if (diagnostics.length() > 0) {
                check(sessionLog.contains("gnssDeliveryDiagnosticsState=${diagnostics.optString("state")}")) {
                    "GNSS delivery diagnostics state mismatch in session log"
                }
                check(sessionLog.contains("gnssDeliveryDiagnostics=${diagnostics.toString()}")) {
                    "GNSS delivery diagnostics payload mismatch in session log"
                }
            }
            check(jsonCount == expectedCount && csvCount == expectedCount && sqliteCount == expectedCount) {
                "Readback count mismatch: expected=$expectedCount json=$jsonCount csv=$csvCount sqlite=$sqliteCount"
            }

            check(entryFiles.getValue("integrity_audit.json").length() > 0L) { "Integrity audit readback empty" }
            check(entryFiles.getValue("session_events.json").length() > 0L) { "Session event log JSON readback empty" }
            check(entryFiles.getValue("session_events.csv").length() > 0L) { "Session event log CSV readback empty" }
            check(entryFiles.getValue("session_log.txt").length() > 0L) { "Session log text readback empty" }
            check(entryFiles.getValue("capabilities.json").length() > 0L) { "Capability export readback empty" }
            check(entryFiles.getValue("permissions.json").length() > 0L) { "Permission export readback empty" }
            val domainFile = entryFiles.getValue("gnss_domain_snapshot.json")
            check(domainFile.length() > 0L) { "GNSS domain snapshot readback empty" }
            val domainReadback = readGnssSnapshotReadback(domainFile)
            check(domainReadback.integers["sampleCount"] == expectedGnss.sampleCount) { "GNSS sampleCount readback mismatch" }
            check(domainReadback.integers["navigationMessageCount"] == expectedGnss.navigationMessageCount) { "GNSS navigation count readback mismatch" }
            check(domainReadback.integers["correlatedMeasurementCount"] == expectedGnss.correlatedMeasurementCount) { "GNSS correlated count readback mismatch" }
            check(domainReadback.integers["statusOnlySatelliteCount"] == expectedGnss.statusOnlySatelliteCount) { "GNSS status-only count readback mismatch" }
            check(domainReadback.integers["rawOnlySatelliteCount"] == expectedGnss.rawOnlySatelliteCount) { "GNSS raw-only count readback mismatch" }
            check(domainReadback.arrays["satelliteEvidence"] == expectedGnss.satelliteEvidenceCount) { "GNSS satellite evidence JSON count mismatch" }
            check(domainReadback.arrays["latestSatelliteEvidence"] == expectedGnss.latestSatelliteEvidenceCount) { "GNSS latest evidence JSON count mismatch" }
            check(domainReadback.arrays["historyPoints"] == expectedGnss.historyPointCount) { "GNSS history JSON count mismatch" }
            check(domainReadback.arrays["distinctFrequenciesHz"] == expectedGnss.distinctFrequencyCount) { "GNSS frequency JSON count mismatch" }
            check(domainReadback.arrays["constellationSummaries"] == expectedGnss.constellationSummaryCount) { "GNSS constellation summary JSON count mismatch" }
            check(domainReadback.arrays["antennaEvidence"] == expectedGnss.antennaEvidenceCount) { "GNSS antenna evidence embedded count mismatch" }

            val satelliteEvidenceFile = entryFiles.getValue("satellite_evidence.csv")
            check(satelliteEvidenceFile.length() > 0L) { "Satellite evidence CSV readback empty" }
            val satelliteCsvCount = satelliteEvidenceFile.useLines { lines -> lines.drop(1).count { it.isNotBlank() } }
            check(satelliteCsvCount == expectedGnss.satelliteEvidenceCount) { "Satellite evidence CSV readback count mismatch" }
            val antennaFile = entryFiles.getValue("gnss_antenna_evidence.json")
            check(antennaFile.length() > 0L) { "Antenna evidence JSON readback empty" }
            check(countRootJsonArray(antennaFile) == expectedGnss.antennaEvidenceCount) { "Antenna evidence JSON readback count mismatch" }
            return null
        } catch (e: Exception) {
            return e.message ?: e.toString()
        } finally {
            verifyDir.deleteRecursively()
        }
    }

    private data class GnssSnapshotReadback(
        val integers: Map<String, Int>,
        val arrays: Map<String, Int>
    )

    private fun readGnssSnapshotReadback(file: File): GnssSnapshotReadback {
        val integers = linkedMapOf<String, Int>()
        val arrays = linkedMapOf<String, Int>()
        val integerFields = setOf(
            "sampleCount", "navigationMessageCount", "correlatedMeasurementCount",
            "statusOnlySatelliteCount", "rawOnlySatelliteCount"
        )
        val arrayFields = setOf(
            "satelliteEvidence", "latestSatelliteEvidence", "historyPoints",
            "distinctFrequenciesHz", "constellationSummaries", "antennaEvidence"
        )
        JsonReader(file.reader()).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                when {
                    name in integerFields -> {
                        if (reader.peek() == JsonToken.NUMBER) integers[name] = reader.nextInt()
                        else reader.skipValue()
                    }
                    name in arrayFields -> {
                        reader.beginArray()
                        var count = 0
                        while (reader.hasNext()) {
                            reader.skipValue()
                            count += 1
                        }
                        reader.endArray()
                        arrays[name] = count
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
        return GnssSnapshotReadback(integers, arrays)
    }

    private fun countRootJsonArray(file: File): Int {
        JsonReader(file.reader()).use { reader ->
            reader.beginArray()
            var count = 0
            while (reader.hasNext()) {
                reader.skipValue()
                count += 1
            }
            reader.endArray()
            return count
        }
    }

    /** Same JSON the session package uses for antenna evidence (single source of truth for reports). */
    fun antennaEvidenceJson(e: horizon.observatory.domain.gnss.GnssAntennaEvidence): String = e.toJson().toString(2)

    private fun horizon.observatory.domain.gnss.GnssAntennaEvidence.toJson(): JSONObject = JSONObject().apply {
        put("carrierFrequencyMHz", carrierFrequencyMHz ?: JSONObject.NULL)
        put("phaseCenterOffset", phaseCenterOffset ?: JSONObject.NULL)
        put("phaseCenterVariationCorrections", phaseCenterVariationCorrections ?: JSONObject.NULL)
        put("signalGainCorrections", signalGainCorrections ?: JSONObject.NULL)
        put("monotonicTimestampNs", monotonicTimestampNs ?: JSONObject.NULL)
        put("capabilityState", capabilityState)
        put("provenance", provenance)
    }

    private fun satelliteCsvRow(s: horizon.observatory.domain.gnss.SatelliteEvidence): String = listOf(
        s.constellationType, s.svid, s.carrierFrequencyHz, s.cn0DbHz, s.basebandCn0DbHz,
        s.elevationDegrees, s.azimuthDegrees, s.usedInFix, s.automaticGainControlLevelDb,
        s.navigationMessageCount, s.navigationAssociation.name, s.rawSequenceNumber,
        s.statusSequenceNumber, s.match.name, s.observationMonotonicTimestampNs,
        s.statusMonotonicTimestampNs
    ).joinToString(",") { csvEscape(it.toString()) }

    private fun writeSessionLogHeader(
        session: SessionEntity,
        observationCount: Int,
        audit: horizon.observatory.domain.model.IntegrityAuditResult,
        writer: BufferedWriter
    ) {
        writer.appendLine("HORIZON SESSION LOG")
        writer.appendLine("sessionId=${session.sessionId}")
        writer.appendLine("lifecycle=${session.lifecycleState}")
        writer.appendLine("device=${session.deviceManufacturer} ${session.deviceModel}")
        writer.appendLine("android=${session.androidVersion} api=${session.sdkVersion}")
        writer.appendLine("startUtcMs=${session.startTimeMs}")
        writer.appendLine("endUtcMs=${session.endTimeMs ?: "UNSET"}")
        writer.appendLine("observationCount=$observationCount")
        writer.appendLine("integrityClean=${audit.isClean}")
        writer.appendLine("sequenceContiguous=${audit.sequenceContiguous}")
        writer.appendLine("ingestionTimestampsNonDecreasing=${audit.ingestionTimestampsNonDecreasing}")
        writer.appendLine("ingestionTimestampedObservationCount=${audit.ingestionTimestampedObservationCount}")
        writer.appendLine("sourceTimestampRegressions=${audit.sourceTimestampRegressions}")
        writer.appendLine("sourceTimestampedObservationCount=${audit.sourceTimestampedObservationCount}")
        val diagnostics = runCatching { JSONObject(session.deviceMetadataJson).optJSONObject("gnssDeliveryDiagnostics") }
            .getOrNull()
        writer.appendLine("gnssDeliveryDiagnosticsState=${diagnostics?.optString("state", "UNAVAILABLE") ?: "UNAVAILABLE"}")
        writer.appendLine("gnssDeliveryDiagnosticsInvariantsHold=${diagnostics?.optBoolean("invariantsHold", false) ?: false}")
        writer.appendLine("gnssDeliveryDiagnostics=${diagnostics?.toString() ?: "{}"}")
        writer.appendLine()
    }

    private fun DatasetManifest.toJson(): JSONObject = JSONObject().apply {
        put("exportTimestampUtcMs", exportTimestampUtcMs)
        put("schemaVersion", schemaVersion)
        put("sessionId", sessionId)
        put("deviceManufacturer", deviceManufacturer)
        put("deviceModel", deviceModel)
        put("totalObservations", totalObservations)
        put("totalSystemEvents", totalSystemEvents)
        put("totalErrorEvents", totalErrorEvents)
        put("startTimeUtcMs", startTimeUtcMs)
        put("endTimeUtcMs", endTimeUtcMs ?: JSONObject.NULL)
        put("capabilityReport", JSONObject(capabilityReportJson))
        put("permissionState", JSONObject(permissionStateJson))
        put("sequenceMin", sequenceMin ?: JSONObject.NULL)
        put("sequenceMax", sequenceMax ?: JSONObject.NULL)
        put("integrityClean", integrityClean)
        put("sequenceContiguous", sequenceContiguous)
        put("ingestionTimestampsNonDecreasing", ingestionTimestampsNonDecreasing)
        put("ingestionTimestampedObservationCount", ingestionTimestampedObservationCount)
        put("sourceTimestampRegressions", sourceTimestampRegressions)
        put("sourceTimestampedObservationCount", sourceTimestampedObservationCount)
        put("provenanceNote", provenanceNote)
        put("gnssDeliveryDiagnostics", JSONObject(gnssDeliveryDiagnosticsJson))
    }

    private fun horizon.observatory.domain.model.IntegrityAuditResult.toJson(): JSONObject = JSONObject().apply {
        put("observationCount", observationCount)
        put("firstSequence", firstSequence ?: JSONObject.NULL)
        put("lastSequence", lastSequence ?: JSONObject.NULL)
        put("sequenceContiguous", sequenceContiguous)
        put("ingestionTimestampsNonDecreasing", ingestionTimestampsNonDecreasing)
        put("ingestionTimestampedObservationCount", ingestionTimestampedObservationCount)
        put("sourceTimestampRegressions", sourceTimestampRegressions)
        put("sourceTimestampedObservationCount", sourceTimestampedObservationCount)
        put("isClean", isClean)
    }

    private fun ObservationEntity.toJson(): JSONObject = JSONObject().apply {
        put("observationId", observationId)
        put("sessionId", sessionId)
        put("sequenceNumber", sequenceNumber)
        put("timestampUtcMs", timestampUtcMs)
        put("sourceMonotonicTimestampNs", monotonicTimestampNs ?: JSONObject.NULL)
        put("ingestionMonotonicTimestampNs", ingestionMonotonicTimestampNs ?: JSONObject.NULL)
        put("source", source)
        put("technology", technology)
        put("type", type)
        put("provider", provider)
        put("timestampDomain", timestampDomain)
        put("timestampUncertaintyNs", timestampUncertaintyNs ?: JSONObject.NULL)
        put("rawPayloadJson", JSONObject(rawPayloadJson))
        put("normalizedPayloadJson", JSONObject(normalizedPayloadJson))
        put("capabilityState", capabilityState)
        put("evidenceStatus", evidenceStatus)
        put("provenance", provenance)
    }

    private fun ObservationEntity.toEventCsvRow(): String = listOf(
        observationId, sessionId, sequenceNumber, timestampUtcMs, monotonicTimestampNs, ingestionMonotonicTimestampNs,
        type, provider, capabilityState, evidenceStatus, rawPayloadJson
    ).joinToString(",") { csvEscape(it.toString()) }

    private fun ObservationEntity.toCsvRow(): String = listOf(
        observationId, sessionId, sequenceNumber, timestampUtcMs, monotonicTimestampNs, ingestionMonotonicTimestampNs,
        source, technology, type, provider, timestampDomain, timestampUncertaintyNs, capabilityState, evidenceStatus, provenance
    ).joinToString(",") { csvEscape(it.toString()) }

    private fun csvEscape(value: String): String =
        if (value.contains(',') || value.contains('"') || value.contains('\n')) {
            "\"${value.replace("\"", "\"\"")}\""
        } else value

    private fun safeFileToken(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").take(96).trim('.').ifBlank { "session" }

    private fun replaceAtomically(source: File, destination: File) {
        try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (unsupported: AtomicMoveNotSupportedException) {
            // Some filesystems do not implement atomic replacement; do the safest same-directory
            // replacement supported by that filesystem, without deleting the old file first.
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sha256File(file: File): String =
        file.inputStream().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }

    private fun sha256Bytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        private const val TAG = "HorizonExport"
        private const val PAGE_SIZE = 256
        private val GNSS_CORRELATION_TYPES = setOf(
            "GNSS_STATUS",
            "GNSS_RAW_MEASUREMENT",
            "GNSS_NAVIGATION_MESSAGE",
            "GNSS_ANTENNA_INFO"
        )
        private const val CSV_HEADER =
            "observationId,sessionId,sequenceNumber,timestampUtcMs,sourceMonotonicTimestampNs,ingestionMonotonicTimestampNs,source,technology,type,provider,timestampDomain,timestampUncertaintyNs,capabilityState,evidenceStatus,provenance"
        private const val SATELLITE_CSV_HEADER = "constellationType,svid,carrierFrequencyHz,cn0DbHz,basebandCn0DbHz,elevationDegrees,azimuthDegrees,usedInFix,automaticGainControlLevelDb,navigationMessageCount,navigationAssociation,rawSequenceNumber,statusSequenceNumber,match,observationMonotonicTimestampNs,statusMonotonicTimestampNs"
        private const val EVENT_CSV_HEADER =
            "observationId,sessionId,sequenceNumber,timestampUtcMs,sourceMonotonicTimestampNs,ingestionMonotonicTimestampNs,type,provider,capabilityState,evidenceStatus,rawPayloadJson"
    }
}
