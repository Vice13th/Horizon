package horizon.observatory.export

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.CancellationSignal
import horizon.observatory.analysis.gnss.GnssCorrelationEngine
import horizon.observatory.domain.gnss.ConstellationSummary
import horizon.observatory.domain.gnss.GnssAntennaEvidence
import horizon.observatory.domain.gnss.NavigationAssociation
import horizon.observatory.domain.gnss.SatelliteCorrelationKey
import horizon.observatory.domain.gnss.SatelliteEvidence
import horizon.observatory.domain.gnss.SatelliteEvidenceMatch
import horizon.observatory.storage.entity.ObservationEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.round

internal data class GnssSpoolSummary(
    val sampleCount: Int,
    val averageCn0DbHz: Double?,
    val minCn0DbHz: Double?,
    val maxCn0DbHz: Double?,
    val averageElevationDegrees: Double?,
    val minElevationDegrees: Double?,
    val maxElevationDegrees: Double?,
    val averageAgcDb: Double?,
    val minAgcDb: Double?,
    val maxAgcDb: Double?,
    val navigationMessageCount: Int,
    val correlatedMeasurementCount: Int,
    val statusOnlySatelliteCount: Int,
    val rawOnlySatelliteCount: Int,
    val satelliteEvidenceCount: Int,
    val latestSatelliteEvidenceCount: Int,
    val historyPointCount: Int,
    val distinctFrequencyCount: Int,
    val constellationSummaryCount: Int,
    val antennaEvidenceCount: Int
)

internal data class EvidencePageKey(
    val sortTime: Long,
    val constellationType: Int,
    val svid: Int,
    val sortRawSequence: Long,
    val ordinal: Long
)

internal data class KeyPageKey(val constellationType: Int, val svid: Int)
internal data class OrdinalPageKey(val ordinal: Long)
internal data class FrequencyPageKey(val value: Double, val bits: Long)

internal data class SpoolPage<T, K>(val rows: List<T>, val next: K?)

internal class GnssCorrelationSpool(
    private val file: File,
    private val dispatcher: CoroutineDispatcher
) {
    private val db = SQLiteDatabase.openOrCreateDatabase(file.absolutePath, null)
    private var nextOrdinal = 0L
    private var sourceRowsIngested = 0
    private var ingestPages = 0
    private val startedAtNs = System.nanoTime()
    private var finalSummary: GnssSpoolSummary? = null
    private var closed = false

    init {
        try {
            createSchema()
            verifyQueryPlans()
            logRuntimeDiagnostics()
        } catch (failure: Throwable) {
            runCatching { db.close() }
            runCatching { SQLiteDatabase.deleteDatabase(file) }
            throw failure
        }
    }

    suspend fun ingestPage(rows: List<ObservationEntity>, engine: GnssCorrelationEngine) {
        withContext(dispatcher) {
            val job = currentCoroutineContext()[Job] ?: error("Missing export job")
            db.beginTransaction()
            try {
                rows.forEach { row ->
                    job.ensureActive()
                    if (row.type == "GNSS_STATUS" || row.type == "GNSS_RAW_MEASUREMENT" ||
                        row.type == "GNSS_NAVIGATION_MESSAGE" || row.type == "GNSS_ANTENNA_INFO") {
                        sourceRowsIngested += 1
                    }
                    when (row.type) {
                        "GNSS_STATUS" -> engine.parseStatus(row).orEmpty().forEach { insertStatus(it) }
                        "GNSS_RAW_MEASUREMENT" -> engine.parseRaw(row)?.let { insertRaw(it) }
                        "GNSS_NAVIGATION_MESSAGE" -> engine.parseNav(row)?.let { insertNav(it) }
                        "GNSS_ANTENNA_INFO" -> insertAntenna(engine.parseAntenna(row))
                    }
                }
                job.ensureActive()
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            ingestPages += 1
            if (ingestPages % 16 == 0) logResourceSample("ingest")
        }
    }

    suspend fun finish(engine: GnssCorrelationEngine): GnssSpoolSummary = withContext(dispatcher) {
        val job = currentCoroutineContext()[Job] ?: error("Missing export job")
        check(finalSummary == null) { "GNSS spool was already finalized" }
        correlateRawRows(engine, job)
        addStatusOnlyRows(engine, job)
        rebuildLatestEvidence(job)
        finalSummary = aggregateEvidence(job)
        logResourceSample("finalized")
        finalSummary!!
    }

    suspend fun summary(): GnssSpoolSummary = withContext(dispatcher) {
        finalSummary ?: error("GNSS spool has not been finalized")
    }

    suspend fun evidencePage(after: EvidencePageKey?): SpoolPage<SatelliteEvidence, EvidencePageKey> =
        withContext(dispatcher) {
            val job = currentCoroutineContext()[Job] ?: error("Missing export job")
            val sql = if (after == null) {
                "SELECT * FROM evidence ORDER BY sort_time,constellation_type,svid,sort_raw_sequence,ordinal LIMIT 256"
            } else {
                "SELECT * FROM evidence WHERE (sort_time,constellation_type,svid,sort_raw_sequence,ordinal) > (?,?,?,?,?) " +
                    "ORDER BY sort_time,constellation_type,svid,sort_raw_sequence,ordinal LIMIT 256"
            }
            val args = after?.let {
                arrayOf(it.sortTime.toString(), it.constellationType.toString(), it.svid.toString(),
                    it.sortRawSequence.toString(), it.ordinal.toString())
            }
            val pairs = query(sql, args, job) { cursor ->
                Pair(cursor.toEvidence(), cursor.getLong(cursor.getColumnIndexOrThrow("ordinal")))
            }
            val last = pairs.lastOrNull()
            SpoolPage(pairs.map { it.first }, last?.let { pair ->
                val item = pair.first
                EvidencePageKey(
                    item.observationMonotonicTimestampNs ?: Long.MAX_VALUE,
                    item.constellationType,
                    item.svid,
                    item.rawSequenceNumber ?: Long.MAX_VALUE,
                    pair.second
                )
            })
        }

    suspend fun latestEvidencePage(after: KeyPageKey?): SpoolPage<SatelliteEvidence, KeyPageKey> =
        withContext(dispatcher) {
            val job = currentCoroutineContext()[Job] ?: error("Missing export job")
            val sql = if (after == null) {
                "SELECT * FROM latest_evidence ORDER BY constellation_type,svid LIMIT 256"
            } else {
                "SELECT * FROM latest_evidence WHERE (constellation_type,svid) > (?,?) " +
                    "ORDER BY constellation_type,svid LIMIT 256"
            }
            val args = after?.let { arrayOf(it.constellationType.toString(), it.svid.toString()) }
            val rows = query(sql, args, job) { cursor -> cursor.toEvidence() }
            val last = rows.lastOrNull()
            SpoolPage(rows, last?.let { KeyPageKey(it.constellationType, it.svid) })
        }

    suspend fun antennaPage(after: OrdinalPageKey?): SpoolPage<GnssAntennaEvidence, OrdinalPageKey> =
        withContext(dispatcher) {
            val job = currentCoroutineContext()[Job] ?: error("Missing export job")
            val sql = if (after == null) {
                "SELECT * FROM antenna ORDER BY ordinal LIMIT 256"
            } else {
                "SELECT * FROM antenna WHERE ordinal > ? ORDER BY ordinal LIMIT 256"
            }
            val pairs = query(sql, after?.let { arrayOf(it.ordinal.toString()) }, job) { cursor ->
                Pair(
                    GnssAntennaEvidence(
                        carrierFrequencyMHz = cursor.doubleOrNull("carrier_frequency_mhz"),
                        phaseCenterOffset = cursor.stringOrNull("phase_center_offset"),
                        phaseCenterVariationCorrections = cursor.stringOrNull("phase_center_variation"),
                        signalGainCorrections = cursor.stringOrNull("signal_gain"),
                        monotonicTimestampNs = cursor.longOrNull("monotonic_ns"),
                        capabilityState = cursor.getString(cursor.getColumnIndexOrThrow("capability_state"))
                    ),
                    cursor.getLong(cursor.getColumnIndexOrThrow("ordinal"))
                )
            }
            SpoolPage(pairs.map { it.first }, pairs.lastOrNull()?.let { OrdinalPageKey(it.second) })
        }

    suspend fun summaryPage(afterConstellation: Int?): SpoolPage<ConstellationSummary, Int> =
        withContext(dispatcher) {
            val job = currentCoroutineContext()[Job] ?: error("Missing export job")
            val sql = if (afterConstellation == null) {
                "SELECT * FROM constellation_summary ORDER BY constellation_type LIMIT 256"
            } else {
                "SELECT * FROM constellation_summary WHERE constellation_type > ? ORDER BY constellation_type LIMIT 256"
            }
            val rows = query(sql, afterConstellation?.let { arrayOf(it.toString()) }, job) { cursor ->
                val cn0Count = cursor.getLong(cursor.getColumnIndexOrThrow("cn0_count"))
                val elevationCount = cursor.getLong(cursor.getColumnIndexOrThrow("elevation_count"))
                val agcCount = cursor.getLong(cursor.getColumnIndexOrThrow("agc_count"))
                ConstellationSummary(
                    constellationType = cursor.getInt(cursor.getColumnIndexOrThrow("constellation_type")),
                    evidenceCount = exactInt(cursor.getLong(cursor.getColumnIndexOrThrow("evidence_count"))),
                    distinctSatelliteCount = exactInt(cursor.getLong(cursor.getColumnIndexOrThrow("distinct_satellite_count"))),
                    matchedCount = exactInt(cursor.getLong(cursor.getColumnIndexOrThrow("matched_count"))),
                    statusOnlyCount = exactInt(cursor.getLong(cursor.getColumnIndexOrThrow("status_only_count"))),
                    rawOnlyCount = exactInt(cursor.getLong(cursor.getColumnIndexOrThrow("raw_only_count"))),
                    navigationMessageCount = exactInt(cursor.getLong(cursor.getColumnIndexOrThrow("navigation_message_count"))),
                    averageCn0DbHz = if (cn0Count == 0L) null else cursor.getDouble(cursor.getColumnIndexOrThrow("cn0_sum")) / cn0Count,
                    averageElevationDegrees = if (elevationCount == 0L) null else cursor.getDouble(cursor.getColumnIndexOrThrow("elevation_sum")) / elevationCount,
                    averageAgcDb = if (agcCount == 0L) null else cursor.getDouble(cursor.getColumnIndexOrThrow("agc_sum")) / agcCount
                )
            }
            SpoolPage(rows, rows.lastOrNull()?.constellationType)
        }

    suspend fun frequencyPage(after: FrequencyPageKey?): SpoolPage<Double, FrequencyPageKey> =
        withContext(dispatcher) {
            val job = currentCoroutineContext()[Job] ?: error("Missing export job")
            val sql = if (after == null) {
                "SELECT value,bits FROM distinct_frequency ORDER BY value,bits LIMIT 256"
            } else {
                "SELECT value,bits FROM distinct_frequency WHERE (value,bits) > (?,?) ORDER BY value,bits LIMIT 256"
            }
            val args = after?.let { arrayOf(it.value.toString(), it.bits.toString()) }
            val pairs = query(sql, args, job) { cursor ->
                Pair(cursor.getDouble(0), cursor.getLong(1))
            }
            SpoolPage(pairs.map { it.first }, pairs.lastOrNull()?.let { FrequencyPageKey(it.first, it.second) })
        }

    suspend fun satelliteEvidenceCsv(file: File): Int {
        var count = 0
        file.bufferedWriter().use { writer ->
            writer.appendLine("constellationType,svid,carrierFrequencyHz,cn0DbHz,basebandCn0DbHz,elevationDegrees,azimuthDegrees,usedInFix,automaticGainControlLevelDb,navigationMessageCount,navigationAssociation,rawSequenceNumber,statusSequenceNumber,match,observationMonotonicTimestampNs,statusMonotonicTimestampNs")
            var key: EvidencePageKey? = null
            while (true) {
                val page = evidencePage(key)
                if (page.rows.isEmpty()) break
                page.rows.forEach { item ->
                    writer.appendLine(listOf(
                        item.constellationType, item.svid, item.carrierFrequencyHz, item.cn0DbHz,
                        item.basebandCn0DbHz, item.elevationDegrees, item.azimuthDegrees,
                        item.usedInFix, item.automaticGainControlLevelDb, item.navigationMessageCount,
                        item.navigationAssociation.name, item.rawSequenceNumber, item.statusSequenceNumber,
                        item.match.name, item.observationMonotonicTimestampNs, item.statusMonotonicTimestampNs
                    ).joinToString(",") { csvEscape(it.toString()) })
                    count += 1
                }
                key = page.next
            }
        }
        return count
    }

    suspend fun closeAndDelete(): Boolean = withContext(dispatcher) {
        if (closed) return@withContext !file.exists()
        closed = true
        db.close()
        SQLiteDatabase.deleteDatabase(file) || !file.exists()
    }

    private fun createSchema() {
        db.execSQL("CREATE TABLE status(ordinal INTEGER PRIMARY KEY,sequence_number INTEGER NOT NULL,constellation_type INTEGER NOT NULL,svid INTEGER NOT NULL,frequency REAL,cn0 REAL,baseband_cn0 REAL,elevation REAL,azimuth REAL,used_in_fix INTEGER,time_ns INTEGER)")
        db.execSQL("CREATE INDEX idx_status_key_time ON status(constellation_type,svid,time_ns,ordinal)")
        db.execSQL("CREATE INDEX idx_status_svid_time ON status(svid,time_ns,ordinal)")
        db.execSQL("CREATE INDEX idx_status_svid_ordinal ON status(svid,ordinal)")
        db.execSQL("CREATE INDEX idx_status_key_ordinal ON status(constellation_type,svid,ordinal)")
        db.execSQL("CREATE TABLE raw(ordinal INTEGER PRIMARY KEY,sequence_number INTEGER NOT NULL,constellation_type INTEGER NOT NULL,svid INTEGER NOT NULL,frequency REAL,cn0 REAL,baseband_cn0 REAL,state INTEGER,multipath INTEGER,adr REAL,adr_state INTEGER,agc REAL,time_ns INTEGER)")
        db.execSQL("CREATE INDEX idx_raw_sequence ON raw(sequence_number,ordinal)")
        db.execSQL("CREATE INDEX idx_raw_key_time ON raw(constellation_type,svid,time_ns,ordinal)")
        db.execSQL("CREATE INDEX idx_raw_key_ordinal ON raw(constellation_type,svid,ordinal)")
        db.execSQL("CREATE TABLE nav(ordinal INTEGER PRIMARY KEY,sequence_number INTEGER NOT NULL,svid INTEGER NOT NULL,time_ns INTEGER)")
        db.execSQL("CREATE INDEX idx_nav_svid_time ON nav(svid,time_ns,ordinal)")
        db.execSQL("CREATE TABLE antenna(ordinal INTEGER PRIMARY KEY,carrier_frequency_mhz REAL,phase_center_offset TEXT,phase_center_variation TEXT,signal_gain TEXT,monotonic_ns INTEGER,capability_state TEXT NOT NULL)")
        db.execSQL("CREATE TABLE latest_status(ordinal INTEGER NOT NULL,sequence_number INTEGER NOT NULL,constellation_type INTEGER NOT NULL,svid INTEGER NOT NULL,frequency REAL,cn0 REAL,baseband_cn0 REAL,elevation REAL,azimuth REAL,used_in_fix INTEGER,time_ns INTEGER,PRIMARY KEY(constellation_type,svid))")
        db.execSQL("CREATE TABLE evidence(ordinal INTEGER PRIMARY KEY,sort_time INTEGER NOT NULL,constellation_type INTEGER NOT NULL,svid INTEGER NOT NULL,sort_raw_sequence INTEGER NOT NULL,latest_time INTEGER NOT NULL,latest_sequence INTEGER NOT NULL,key_frequency INTEGER,carrier_frequency REAL,cn0 REAL,baseband_cn0 REAL,elevation REAL,azimuth REAL,used_in_fix INTEGER,measurement_state INTEGER,multipath INTEGER,adr REAL,adr_state INTEGER,agc REAL,navigation_count INTEGER NOT NULL,navigation_association TEXT NOT NULL,navigation_last_time INTEGER,observation_time INTEGER,status_time INTEGER,raw_sequence INTEGER,status_sequence INTEGER,match TEXT NOT NULL,provenance TEXT NOT NULL)")
        db.execSQL("CREATE INDEX idx_evidence_order ON evidence(sort_time,constellation_type,svid,sort_raw_sequence,ordinal)")
        db.execSQL("CREATE INDEX idx_evidence_latest ON evidence(constellation_type,svid,latest_time,latest_sequence,ordinal)")
        db.execSQL("CREATE TABLE latest_evidence(ordinal INTEGER NOT NULL,sort_time INTEGER NOT NULL,constellation_type INTEGER NOT NULL,svid INTEGER NOT NULL,sort_raw_sequence INTEGER NOT NULL,latest_time INTEGER NOT NULL,latest_sequence INTEGER NOT NULL,key_frequency INTEGER,carrier_frequency REAL,cn0 REAL,baseband_cn0 REAL,elevation REAL,azimuth REAL,used_in_fix INTEGER,measurement_state INTEGER,multipath INTEGER,adr REAL,adr_state INTEGER,agc REAL,navigation_count INTEGER NOT NULL,navigation_association TEXT NOT NULL,navigation_last_time INTEGER,observation_time INTEGER,status_time INTEGER,raw_sequence INTEGER,status_sequence INTEGER,match TEXT NOT NULL,provenance TEXT NOT NULL,UNIQUE(constellation_type,svid))")
        db.execSQL("CREATE INDEX idx_latest_evidence_key ON latest_evidence(constellation_type,svid)")
        db.execSQL("CREATE TABLE matched_raw_sequence(sequence_number INTEGER PRIMARY KEY)")
        db.execSQL("CREATE TABLE distinct_frequency(bits INTEGER PRIMARY KEY,value REAL NOT NULL)")
        db.execSQL("CREATE INDEX idx_frequency_order ON distinct_frequency(value,bits)")
        db.execSQL("CREATE TABLE constellation_summary(constellation_type INTEGER PRIMARY KEY,evidence_count INTEGER NOT NULL DEFAULT 0,distinct_satellite_count INTEGER NOT NULL DEFAULT 0,matched_count INTEGER NOT NULL DEFAULT 0,status_only_count INTEGER NOT NULL DEFAULT 0,raw_only_count INTEGER NOT NULL DEFAULT 0,navigation_message_count INTEGER NOT NULL DEFAULT 0,cn0_count INTEGER NOT NULL DEFAULT 0,cn0_sum REAL NOT NULL DEFAULT 0,cn0_min REAL,cn0_max REAL,elevation_count INTEGER NOT NULL DEFAULT 0,elevation_sum REAL NOT NULL DEFAULT 0,elevation_min REAL,elevation_max REAL,agc_count INTEGER NOT NULL DEFAULT 0,agc_sum REAL NOT NULL DEFAULT 0,agc_min REAL,agc_max REAL)")
        db.execSQL("CREATE TABLE constellation_satellite_seen(constellation_type INTEGER NOT NULL,svid INTEGER NOT NULL,PRIMARY KEY(constellation_type,svid))")
    }

    private fun insertStatus(row: GnssCorrelationEngine.StatusRecord) {
        val ordinal = nextOrdinal++
        val values = ContentValues().apply {
            put("ordinal", ordinal)
            put("sequence_number", row.sequenceNumber)
            put("constellation_type", row.constellationType)
            put("svid", row.svid)
            putNullable("frequency", row.carrierFrequencyHz)
            putNullable("cn0", row.cn0DbHz)
            putNullable("baseband_cn0", row.basebandCn0DbHz)
            putNullable("elevation", row.elevationDegrees)
            putNullable("azimuth", row.azimuthDegrees)
            put("used_in_fix", if (row.usedInFix) 1 else 0)
            putNullable("time_ns", row.monotonicTimestampNs)
        }
        db.insertOrThrow("status", null, values)
        db.insertWithOnConflict("latest_status", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun insertRaw(row: GnssCorrelationEngine.RawRecord) {
        val values = ContentValues().apply {
            put("ordinal", nextOrdinal++)
            put("sequence_number", row.sequenceNumber)
            put("constellation_type", row.constellationType)
            put("svid", row.svid)
            putNullable("frequency", row.carrierFrequencyHz)
            putNullable("cn0", row.cn0DbHz)
            putNullable("baseband_cn0", row.basebandCn0DbHz)
            putNullable("state", row.state)
            putNullable("multipath", row.multipathIndicator)
            putNullable("adr", row.accumulatedDeltaRangeMeters)
            putNullable("adr_state", row.accumulatedDeltaRangeState)
            putNullable("agc", row.agcDb)
            putNullable("time_ns", row.monotonicTimestampNs)
        }
        db.insertOrThrow("raw", null, values)
    }

    private fun insertNav(row: GnssCorrelationEngine.NavRecord) {
        val values = ContentValues().apply {
            put("ordinal", nextOrdinal++)
            put("sequence_number", row.sequenceNumber)
            put("svid", row.svid)
            putNullable("time_ns", row.monotonicTimestampNs)
        }
        db.insertOrThrow("nav", null, values)
    }

    private fun insertAntenna(row: GnssAntennaEvidence) {
        val values = ContentValues().apply {
            put("ordinal", nextOrdinal++)
            putNullable("carrier_frequency_mhz", row.carrierFrequencyMHz)
            putNullable("phase_center_offset", row.phaseCenterOffset)
            putNullable("phase_center_variation", row.phaseCenterVariationCorrections)
            putNullable("signal_gain", row.signalGainCorrections)
            putNullable("monotonic_ns", row.monotonicTimestampNs)
            put("capability_state", row.capabilityState)
        }
        db.insertOrThrow("antenna", null, values)
    }

    private fun correlateRawRows(engine: GnssCorrelationEngine, job: Job) {
        var after: Pair<Long, Long>? = null
        while (true) {
            job.ensureActive()
            val page = readRawPage(after, job)
            if (page.isEmpty()) break
            db.beginTransaction()
            try {
                page.forEach { raw ->
                    job.ensureActive()
                    val status = findBestStatus(raw, engine.statusMatchWindowNs, job)
                    val navigation = associateNavigation(raw, status, engine.navigationMatchWindowNs, job)
                    if (status != null) {
                        db.insertWithOnConflict(
                            "matched_raw_sequence", null,
                            ContentValues().apply { put("sequence_number", raw.sequenceNumber) },
                            SQLiteDatabase.CONFLICT_IGNORE
                        )
                    }
                    insertEvidence(rawEvidence(raw, status, navigation), raw.ordinal)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            val last = page.last()
            after = Pair(last.sequenceNumber, last.ordinal)
        }
    }

    private fun addStatusOnlyRows(engine: GnssCorrelationEngine, job: Job) {
        var after: KeyPageKey? = null
        while (true) {
            job.ensureActive()
            val page = readLatestStatusPage(after, job)
            if (page.isEmpty()) break
            db.beginTransaction()
            try {
                page.forEach { status ->
                    job.ensureActive()
                    if (status.timeNs != null && !hasRecentRaw(status, engine.statusMatchWindowNs, job)) {
                        insertEvidence(statusOnlyEvidence(status), status.ordinal)
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            val last = page.last()
            after = KeyPageKey(last.constellationType, last.svid)
        }
    }

    private fun findBestStatus(raw: StoredRaw, window: Long, job: Job): StoredStatus? {
        var best: StoredStatus? = null
        var bestPenalty = Int.MAX_VALUE
        var bestDistance = Long.MAX_VALUE
        forEachTimedRow("status", "constellation_type=? AND svid=?", arrayOf(
            raw.constellationType.toString(), raw.svid.toString()
        ), raw.timeNs, window, job, ::cursorToStatusAsTime) { timeRow ->
            val candidate = findStatusByOrdinal(timeRow.ordinal, job) ?: return@forEachTimedRow true
            val distance = timeDistance(candidate.timeNs, raw.timeNs)
            if (distance <= window) {
                val penalty = frequencyPenalty(candidate.frequency, raw.frequency)
                if (penalty < bestPenalty ||
                    (penalty == bestPenalty && distance < bestDistance) ||
                    (penalty == bestPenalty && distance == bestDistance && (best == null || candidate.ordinal < best!!.ordinal))
                ) {
                    best = candidate
                    bestPenalty = penalty
                    bestDistance = distance
                }
            }
            true
        }
        return best
    }

    private fun hasRecentRaw(status: StoredStatus, window: Long, job: Job): Boolean {
        var found = false
        forEachTimedRow("raw", "constellation_type=? AND svid=?", arrayOf(
            status.constellationType.toString(), status.svid.toString()
        ), status.timeNs, window, job, ::cursorToRawAsTime) {
            if (it.timeNs != null && timeDistance(status.timeNs, it.timeNs) <= window) {
                found = true
                false
            } else true
        }
        return found
    }

    private fun associateNavigation(
        raw: StoredRaw,
        selectedStatus: StoredStatus?,
        window: Long,
        job: Job
    ): NavigationResult {
        val referenceTime = raw.timeNs ?: selectedStatus?.timeNs
            ?: return NavigationResult(0, NavigationAssociation.NOT_ASSOCIATED, null)
        val uniqueBySequence = LinkedHashMap<Long, StoredNav>()
        forEachTimedRow("nav", "svid=?", arrayOf(raw.svid.toString()), referenceTime, window, job, ::cursorToNavAsTime) { timeRow ->
            val nav = findNavByOrdinal(timeRow.ordinal, job) ?: return@forEachTimedRow true
            if (timeDistance(nav.timeNs, referenceTime) <= window) {
                val existing = uniqueBySequence[nav.sequenceNumber]
                if (existing == null || nav.ordinal < existing.ordinal) {
                    uniqueBySequence[nav.sequenceNumber] = nav
                }
            }
            true
        }
        if (uniqueBySequence.isEmpty()) return NavigationResult(0, NavigationAssociation.NOT_ASSOCIATED, null)

        // The reference engine filters first, then distinctBy(sequence) in source order. The time
        // index returns candidates by timestamp, so restore ordinal order before selecting the
        // first maximum (including the null-vs-Long.MIN_VALUE tie case).
        var latestRank = Long.MIN_VALUE
        var latestTime: Long? = null
        var hasLatest = false
        uniqueBySequence.values.sortedBy { it.ordinal }.forEach { nav ->
            val rank = nav.timeNs ?: Long.MIN_VALUE
            if (!hasLatest || rank > latestRank) {
                latestRank = rank
                latestTime = nav.timeNs
                hasLatest = true
            }
        }
        val uniqueCount = uniqueBySequence.size

        var firstConstellation: Int? = null
        var ambiguous = false
        forEachTimedRow("status", "svid=?", arrayOf(raw.svid.toString()), referenceTime, window, job, ::cursorToStatusAsTime) { timeRow ->
            val status = findStatusByOrdinal(timeRow.ordinal, job)
            if (status != null && timeDistance(status.timeNs, referenceTime) <= window) {
                if (firstConstellation == null) firstConstellation = status.constellationType
                else if (firstConstellation != status.constellationType) ambiguous = true
            }
            true
        }
        val association = when {
            selectedStatus == null -> NavigationAssociation.AMBIGUOUS
            !ambiguous && firstConstellation == selectedStatus.constellationType -> NavigationAssociation.ASSOCIATED
            else -> NavigationAssociation.AMBIGUOUS
        }
        return NavigationResult(uniqueCount, association, latestTime)
    }

    private fun rawEvidence(
        raw: StoredRaw,
        status: StoredStatus?,
        nav: NavigationResult
    ): SatelliteEvidence = SatelliteEvidence(
        key = SatelliteCorrelationKey(raw.constellationType, raw.svid, raw.frequency?.let { round(it).toLong() }),
        constellationType = raw.constellationType,
        svid = raw.svid,
        carrierFrequencyHz = raw.frequency ?: status?.frequency,
        cn0DbHz = raw.cn0 ?: status?.cn0,
        basebandCn0DbHz = raw.basebandCn0 ?: status?.basebandCn0,
        elevationDegrees = status?.elevation,
        azimuthDegrees = status?.azimuth,
        usedInFix = status?.usedInFix,
        measurementState = raw.state,
        multipathIndicator = raw.multipath,
        accumulatedDeltaRangeMeters = raw.adr,
        accumulatedDeltaRangeState = raw.adrState,
        automaticGainControlLevelDb = raw.agc,
        navigationMessageCount = nav.count,
        navigationAssociation = nav.association,
        lastNavigationMessageMonotonicTimestampNs = nav.lastTime,
        observationMonotonicTimestampNs = raw.timeNs,
        statusMonotonicTimestampNs = status?.timeNs,
        rawSequenceNumber = raw.sequenceNumber,
        statusSequenceNumber = status?.sequenceNumber,
        match = if (status == null) SatelliteEvidenceMatch.RAW_ONLY else SatelliteEvidenceMatch.STATUS_AND_RAW_MATCH
    )

    private fun statusOnlyEvidence(status: StoredStatus): SatelliteEvidence = SatelliteEvidence(
        key = SatelliteCorrelationKey(status.constellationType, status.svid, status.frequency?.let { round(it).toLong() }),
        constellationType = status.constellationType,
        svid = status.svid,
        carrierFrequencyHz = status.frequency,
        cn0DbHz = status.cn0,
        basebandCn0DbHz = status.basebandCn0,
        elevationDegrees = status.elevation,
        azimuthDegrees = status.azimuth,
        usedInFix = status.usedInFix,
        measurementState = null,
        multipathIndicator = null,
        accumulatedDeltaRangeMeters = null,
        accumulatedDeltaRangeState = null,
        automaticGainControlLevelDb = null,
        navigationMessageCount = 0,
        navigationAssociation = NavigationAssociation.NOT_ASSOCIATED,
        lastNavigationMessageMonotonicTimestampNs = null,
        observationMonotonicTimestampNs = null,
        statusMonotonicTimestampNs = status.timeNs,
        rawSequenceNumber = null,
        statusSequenceNumber = status.sequenceNumber,
        match = SatelliteEvidenceMatch.STATUS_ONLY
    )

    private fun insertEvidence(item: SatelliteEvidence, ordinal: Long) {
        val sortTime = item.observationMonotonicTimestampNs ?: Long.MAX_VALUE
        val sortRawSequence = item.rawSequenceNumber ?: Long.MAX_VALUE
        val latestTime = item.observationMonotonicTimestampNs ?: item.statusMonotonicTimestampNs ?: Long.MIN_VALUE
        val latestSequence = item.rawSequenceNumber ?: item.statusSequenceNumber ?: Long.MIN_VALUE
        val values = ContentValues().apply {
            put("ordinal", ordinal)
            put("sort_time", sortTime)
            put("constellation_type", item.constellationType)
            put("svid", item.svid)
            put("sort_raw_sequence", sortRawSequence)
            put("latest_time", latestTime)
            put("latest_sequence", latestSequence)
            putNullable("key_frequency", item.key.carrierFrequencyHz)
            putNullable("carrier_frequency", item.carrierFrequencyHz)
            putNullable("cn0", item.cn0DbHz)
            putNullable("baseband_cn0", item.basebandCn0DbHz)
            putNullable("elevation", item.elevationDegrees)
            putNullable("azimuth", item.azimuthDegrees)
            putNullable("used_in_fix", item.usedInFix?.let { if (it) 1 else 0 })
            putNullable("measurement_state", item.measurementState)
            putNullable("multipath", item.multipathIndicator)
            putNullable("adr", item.accumulatedDeltaRangeMeters)
            putNullable("adr_state", item.accumulatedDeltaRangeState)
            putNullable("agc", item.automaticGainControlLevelDb)
            put("navigation_count", item.navigationMessageCount)
            put("navigation_association", item.navigationAssociation.name)
            putNullable("navigation_last_time", item.lastNavigationMessageMonotonicTimestampNs)
            putNullable("observation_time", item.observationMonotonicTimestampNs)
            putNullable("status_time", item.statusMonotonicTimestampNs)
            putNullable("raw_sequence", item.rawSequenceNumber)
            putNullable("status_sequence", item.statusSequenceNumber)
            put("match", item.match.name)
            put("provenance", item.provenance)
        }
        db.insertOrThrow("evidence", null, values)
    }

    private fun rebuildLatestEvidence(job: Job) {
        db.delete("latest_evidence", null, null)
        var after: LatestPageKey? = null
        var activeConstellation: Int? = null
        var activeSvid: Int? = null
        var best: ContentValues? = null
        var bestTime = Long.MIN_VALUE
        var bestSequence = Long.MIN_VALUE

        fun flushBest() {
            best?.let { db.insertOrThrow("latest_evidence", null, it) }
            best = null
        }

        while (true) {
            job.ensureActive()
            val sql = if (after == null) {
                "SELECT * FROM evidence ORDER BY constellation_type,svid,latest_time,latest_sequence,ordinal LIMIT 256"
            } else {
                "SELECT * FROM evidence WHERE (constellation_type,svid,latest_time,latest_sequence,ordinal) > (?,?,?,?,?) " +
                    "ORDER BY constellation_type,svid,latest_time,latest_sequence,ordinal LIMIT 256"
            }
            val args = after?.let {
                arrayOf(it.constellation.toString(), it.svid.toString(), it.time.toString(),
                    it.sequence.toString(), it.ordinal.toString())
            }
            val page = query(sql, args, job) { cursor -> cursor.toContentValues() }
            if (page.isEmpty()) break
            db.beginTransaction()
            try {
                page.forEach { values ->
                    job.ensureActive()
                    val constellation = values.getAsInteger("constellation_type")
                    val svid = values.getAsInteger("svid")
                    val candidateTime = values.getAsLong("latest_time")
                    val candidateSequence = values.getAsLong("latest_sequence")
                    if (constellation != activeConstellation || svid != activeSvid) {
                        flushBest()
                        activeConstellation = constellation
                        activeSvid = svid
                        best = values
                        bestTime = candidateTime
                        bestSequence = candidateSequence
                    } else if (candidateTime > bestTime ||
                        (candidateTime == bestTime && candidateSequence > bestSequence)
                    ) {
                        // The in-memory oracle's maxWithOrNull keeps the first item on a comparator tie.
                        best = values
                        bestTime = candidateTime
                        bestSequence = candidateSequence
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            val last = page.last()
            after = LatestPageKey(
                last.getAsInteger("constellation_type"),
                last.getAsInteger("svid"),
                last.getAsLong("latest_time"),
                last.getAsLong("latest_sequence"),
                last.getAsLong("ordinal")
            )
        }
        if (best != null) {
            db.beginTransaction()
            try {
                flushBest()
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun aggregateEvidence(job: Job): GnssSpoolSummary {
        db.delete("constellation_summary", null, null)
        db.delete("constellation_satellite_seen", null, null)
        db.delete("distinct_frequency", null, null)
        val global = MutableStats()
        var matched = 0
        var statusOnly = 0
        var rawOnly = 0
        var after: EvidencePageKey? = null
        while (true) {
            job.ensureActive()
            val page = evidencePageSync(after, job)
            if (page.rows.isEmpty()) break
            db.beginTransaction()
            try {
                page.rows.forEach { item ->
                    job.ensureActive()
                    global.add(item.cn0DbHz, item.elevationDegrees, item.automaticGainControlLevelDb)
                    when (item.match) {
                        SatelliteEvidenceMatch.STATUS_AND_RAW_MATCH -> matched += 1
                        SatelliteEvidenceMatch.STATUS_ONLY -> statusOnly += 1
                        SatelliteEvidenceMatch.RAW_ONLY -> rawOnly += 1
                    }
                    updateConstellation(item)
                    item.carrierFrequencyHz?.let { frequency ->
                        db.insertWithOnConflict(
                            "distinct_frequency", null,
                            ContentValues().apply {
                                put("bits", java.lang.Double.doubleToLongBits(frequency))
                                put("value", frequency)
                            },
                            SQLiteDatabase.CONFLICT_IGNORE
                        )
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            after = page.next
        }
        val uniqueMatched = count("matched_raw_sequence", job)
        return GnssSpoolSummary(
            sampleCount = exactInt(global.cn0Count),
            averageCn0DbHz = global.averageCn0(),
            minCn0DbHz = global.cn0Min,
            maxCn0DbHz = global.cn0Max,
            averageElevationDegrees = global.averageElevation(),
            minElevationDegrees = global.elevationMin,
            maxElevationDegrees = global.elevationMax,
            averageAgcDb = global.averageAgc(),
            minAgcDb = global.agcMin,
            maxAgcDb = global.agcMax,
            navigationMessageCount = exactInt(count("nav", job)),
            correlatedMeasurementCount = exactInt(uniqueMatched),
            statusOnlySatelliteCount = statusOnly,
            rawOnlySatelliteCount = rawOnly,
            satelliteEvidenceCount = exactInt(count("evidence", job)),
            latestSatelliteEvidenceCount = exactInt(count("latest_evidence", job)),
            historyPointCount = exactInt(count("evidence", job)),
            distinctFrequencyCount = exactInt(count("distinct_frequency", job)),
            constellationSummaryCount = exactInt(count("constellation_summary", job)),
            antennaEvidenceCount = exactInt(count("antenna", job))
        )
    }

    private fun updateConstellation(item: SatelliteEvidence) {
        db.insertWithOnConflict(
            "constellation_summary", null,
            ContentValues().apply { put("constellation_type", item.constellationType) },
            SQLiteDatabase.CONFLICT_IGNORE
        )
        val cn0 = item.cn0DbHz
        val elevation = item.elevationDegrees
        val agc = item.automaticGainControlLevelDb
        val values = ContentValues().apply {
            put("evidence_count", 1)
            put("matched_count", if (item.match == SatelliteEvidenceMatch.STATUS_AND_RAW_MATCH) 1 else 0)
            put("status_only_count", if (item.match == SatelliteEvidenceMatch.STATUS_ONLY) 1 else 0)
            put("raw_only_count", if (item.match == SatelliteEvidenceMatch.RAW_ONLY) 1 else 0)
            put("navigation_message_count", item.navigationMessageCount)
            putNullable("cn0_sum", cn0)
            putNullable("cn0_count", if (cn0 == null) null else 1)
            putNullable("cn0_min", cn0)
            putNullable("cn0_max", cn0)
            putNullable("elevation_sum", elevation)
            putNullable("elevation_count", if (elevation == null) null else 1)
            putNullable("elevation_min", elevation)
            putNullable("elevation_max", elevation)
            putNullable("agc_sum", agc)
            putNullable("agc_count", if (agc == null) null else 1)
            putNullable("agc_min", agc)
            putNullable("agc_max", agc)
        }
        db.execSQL(
            "UPDATE constellation_summary SET " +
                "evidence_count=evidence_count+1," +
                "matched_count=matched_count+?," +
                "status_only_count=status_only_count+?," +
                "raw_only_count=raw_only_count+?," +
                "navigation_message_count=navigation_message_count+?," +
                "cn0_count=cn0_count+?," +
                "cn0_sum=cn0_sum+?," +
                "cn0_min=CASE WHEN ? IS NULL THEN cn0_min WHEN cn0_min IS NULL OR ?<cn0_min THEN ? ELSE cn0_min END," +
                "cn0_max=CASE WHEN ? IS NULL THEN cn0_max WHEN cn0_max IS NULL OR ?>cn0_max THEN ? ELSE cn0_max END," +
                "elevation_count=elevation_count+?," +
                "elevation_sum=elevation_sum+?," +
                "elevation_min=CASE WHEN ? IS NULL THEN elevation_min WHEN elevation_min IS NULL OR ?<elevation_min THEN ? ELSE elevation_min END," +
                "elevation_max=CASE WHEN ? IS NULL THEN elevation_max WHEN elevation_max IS NULL OR ?>elevation_max THEN ? ELSE elevation_max END," +
                "agc_count=agc_count+?," +
                "agc_sum=agc_sum+?," +
                "agc_min=CASE WHEN ? IS NULL THEN agc_min WHEN agc_min IS NULL OR ?<agc_min THEN ? ELSE agc_min END," +
                "agc_max=CASE WHEN ? IS NULL THEN agc_max WHEN agc_max IS NULL OR ?>agc_max THEN ? ELSE agc_max END " +
                "WHERE constellation_type=?",
            arrayOf<Any?>(
                values.getAsInteger("matched_count"), values.getAsInteger("status_only_count"),
                values.getAsInteger("raw_only_count"), values.getAsInteger("navigation_message_count"),
                values.getAsInteger("cn0_count") ?: 0, values.getAsDouble("cn0_sum") ?: 0.0,
                cn0, cn0, cn0, cn0, cn0, cn0,
                values.getAsInteger("elevation_count") ?: 0, values.getAsDouble("elevation_sum") ?: 0.0,
                elevation, elevation, elevation, elevation, elevation, elevation,
                values.getAsInteger("agc_count") ?: 0, values.getAsDouble("agc_sum") ?: 0.0,
                agc, agc, agc, agc, agc, agc,
                item.constellationType
            )
        )
        val inserted = db.insertWithOnConflict(
            "constellation_satellite_seen", null,
            ContentValues().apply {
                put("constellation_type", item.constellationType)
                put("svid", item.svid)
            },
            SQLiteDatabase.CONFLICT_IGNORE
        )
        if (inserted != -1L) {
            db.execSQL(
                "UPDATE constellation_summary SET distinct_satellite_count=distinct_satellite_count+1 WHERE constellation_type=?",
                arrayOf(item.constellationType)
            )
        }
    }

    private fun evidencePageSync(after: EvidencePageKey?, job: Job): SpoolPage<SatelliteEvidence, EvidencePageKey> {
        val sql = if (after == null) {
            "SELECT * FROM evidence ORDER BY sort_time,constellation_type,svid,sort_raw_sequence,ordinal LIMIT 256"
        } else {
            "SELECT * FROM evidence WHERE (sort_time,constellation_type,svid,sort_raw_sequence,ordinal) > (?,?,?,?,?) " +
                "ORDER BY sort_time,constellation_type,svid,sort_raw_sequence,ordinal LIMIT 256"
        }
        val args = after?.let {
            arrayOf(it.sortTime.toString(), it.constellationType.toString(), it.svid.toString(),
                it.sortRawSequence.toString(), it.ordinal.toString())
        }
        val pairs = query(sql, args, job) { cursor ->
            Pair(cursor.toEvidence(), cursor.getLong(cursor.getColumnIndexOrThrow("ordinal")))
        }
        val last = pairs.lastOrNull()
        return SpoolPage(pairs.map { it.first }, last?.let { pair ->
            val item = pair.first
            EvidencePageKey(item.observationMonotonicTimestampNs ?: Long.MAX_VALUE, item.constellationType,
                item.svid, item.rawSequenceNumber ?: Long.MAX_VALUE, pair.second)
        })
    }

    private fun readRawPage(after: Pair<Long, Long>?, job: Job): List<StoredRaw> {
        val sql = if (after == null) {
            "SELECT * FROM raw ORDER BY sequence_number,ordinal LIMIT 256"
        } else {
            "SELECT * FROM raw WHERE (sequence_number,ordinal) > (?,?) ORDER BY sequence_number,ordinal LIMIT 256"
        }
        val args = after?.let { arrayOf(it.first.toString(), it.second.toString()) }
        return query(sql, args, job) { cursor ->
            StoredRaw(
                cursor.getLong(cursor.getColumnIndexOrThrow("ordinal")),
                cursor.getLong(cursor.getColumnIndexOrThrow("sequence_number")),
                cursor.getInt(cursor.getColumnIndexOrThrow("constellation_type")),
                cursor.getInt(cursor.getColumnIndexOrThrow("svid")),
                cursor.doubleOrNull("frequency"), cursor.doubleOrNull("cn0"),
                cursor.doubleOrNull("baseband_cn0"), cursor.intOrNull("state"),
                cursor.intOrNull("multipath"), cursor.doubleOrNull("adr"),
                cursor.intOrNull("adr_state"), cursor.doubleOrNull("agc"),
                cursor.longOrNull("time_ns")
            )
        }
    }

    private fun readLatestStatusPage(after: KeyPageKey?, job: Job): List<StoredStatus> {
        val sql = if (after == null) {
            "SELECT * FROM latest_status ORDER BY constellation_type,svid LIMIT 256"
        } else {
            "SELECT * FROM latest_status WHERE (constellation_type,svid) > (?,?) ORDER BY constellation_type,svid LIMIT 256"
        }
        val args = after?.let { arrayOf(it.constellationType.toString(), it.svid.toString()) }
        return query(sql, args, job) { cursor -> cursorToStatus(cursor) }
    }

    private fun cursorToStatus(cursor: Cursor) = StoredStatus(
        cursor.getLong(cursor.getColumnIndexOrThrow("ordinal")),
        cursor.getLong(cursor.getColumnIndexOrThrow("sequence_number")),
        cursor.getInt(cursor.getColumnIndexOrThrow("constellation_type")),
        cursor.getInt(cursor.getColumnIndexOrThrow("svid")),
        cursor.doubleOrNull("frequency"), cursor.doubleOrNull("cn0"),
        cursor.doubleOrNull("baseband_cn0"), cursor.doubleOrNull("elevation"),
        cursor.doubleOrNull("azimuth"), cursor.intOrNull("used_in_fix")?.let { it != 0 },
        cursor.longOrNull("time_ns")
    )

    private fun cursorToRawAsTime(cursor: Cursor) = StoredTimeRow(
        cursor.getLong(cursor.getColumnIndexOrThrow("ordinal")),
        cursor.longOrNull("time_ns")
    )

    private fun cursorToNavAsTime(cursor: Cursor) = StoredTimeRow(
        cursor.getLong(cursor.getColumnIndexOrThrow("ordinal")),
        cursor.longOrNull("time_ns")
    )

    private fun forEachTimedRow(
        table: String,
        keyPredicate: String,
        keyArgs: Array<String>,
        referenceTime: Long?,
        window: Long,
        job: Job,
        mapper: (Cursor) -> StoredTimeRow,
        consume: (StoredTimeRow) -> Boolean
    ) {
        if (referenceTime == null) {
            if (window != Long.MAX_VALUE) return
            scanOrdinalRows(table, keyPredicate, keyArgs, job, mapper, consume)
            return
        }
        if (window == Long.MAX_VALUE) {
            scanOrdinalRows(table, keyPredicate, keyArgs, job, mapper, consume)
            return
        }
        var keepGoing = true
        val guardedConsume: (StoredTimeRow) -> Boolean = { row ->
            if (!keepGoing) false else {
                keepGoing = consume(row)
                keepGoing
            }
        }
        if (window >= 0L) {
            val lower = safeSubtract(referenceTime, window)
            val upper = safeAdd(referenceTime, window)
            scanTimeRange(table, keyPredicate, keyArgs, "time_ns BETWEEN ? AND ?", arrayOf(
                lower.toString(), upper.toString()
            ), job, mapper, guardedConsume)
        }
        if (!keepGoing) return
        if (referenceTime >= 0L) {
            val threshold = referenceTime - Long.MAX_VALUE
            scanTimeRange(table, keyPredicate, keyArgs, "time_ns < ?", arrayOf(threshold.toString()), job, mapper, guardedConsume)
        } else {
            val threshold = Long.MAX_VALUE + referenceTime
            scanTimeRange(table, keyPredicate, keyArgs, "time_ns > ?", arrayOf(threshold.toString()), job, mapper, guardedConsume)
        }
    }

    private fun scanOrdinalRows(
        table: String,
        keyPredicate: String,
        keyArgs: Array<String>,
        job: Job,
        mapper: (Cursor) -> StoredTimeRow,
        consume: (StoredTimeRow) -> Boolean
    ) {
        var after = -1L
        while (true) {
            job.ensureActive()
            val where = if (after < 0L) keyPredicate else keyPredicate + " AND ordinal>?"
            val args = if (after < 0L) keyArgs else keyArgs + after.toString()
            val page = query(
                "SELECT * FROM " + table + " WHERE " + where + " ORDER BY ordinal LIMIT 256",
                args, job, mapper
            )
            if (page.isEmpty()) break
            for (row in page) if (!consume(row)) return
            after = page.last().ordinal
        }
    }

    private fun scanTimeRange(
        table: String,
        keyPredicate: String,
        keyArgs: Array<String>,
        timePredicate: String,
        timeArgs: Array<String>,
        job: Job,
        mapper: (Cursor) -> StoredTimeRow,
        consume: (StoredTimeRow) -> Boolean
    ) {
        var afterTime: Long? = null
        var afterOrdinal = -1L
        while (true) {
            job.ensureActive()
            val continuation = if (afterTime == null) "" else " AND (time_ns,ordinal)>(?,?)"
            val args = keyArgs + timeArgs + if (afterTime == null) emptyArray() else arrayOf(afterTime.toString(), afterOrdinal.toString())
            val page = query(
                "SELECT * FROM " + table + " WHERE " + keyPredicate + " AND " + timePredicate +
                    continuation + " ORDER BY time_ns,ordinal LIMIT 256",
                args, job, mapper
            )
            if (page.isEmpty()) break
            for (row in page) if (!consume(row)) return
            afterTime = page.last().timeNs
            afterOrdinal = page.last().ordinal
        }
    }

    private fun readStatusPageForKey(
        constellation: Int,
        svid: Int,
        referenceTime: Long?,
        window: Long,
        job: Job,
        consume: (StoredStatus) -> Boolean
    ) {
        forEachTimedRow(
            "status", "constellation_type=? AND svid=?", arrayOf(constellation.toString(), svid.toString()),
            referenceTime, window, job, ::cursorToStatusAsTime
        ) { timeRow ->
            val status = findStatusByOrdinal(timeRow.ordinal, job) ?: return@forEachTimedRow true
            consume(status)
        }
    }

    private fun cursorToStatusAsTime(cursor: Cursor) = StoredTimeRow(
        cursor.getLong(cursor.getColumnIndexOrThrow("ordinal")),
        cursor.longOrNull("time_ns")
    )

    private fun findStatusByOrdinal(ordinal: Long, job: Job): StoredStatus? =
        query("SELECT * FROM status WHERE ordinal=? LIMIT 1", arrayOf(ordinal.toString()), job) { cursor ->
            cursorToStatus(cursor)
        }.firstOrNull()

    private fun findNavByOrdinal(ordinal: Long, job: Job): StoredNav? =
        query("SELECT * FROM nav WHERE ordinal=? LIMIT 1", arrayOf(ordinal.toString()), job) { cursor ->
            StoredNav(
                cursor.getLong(cursor.getColumnIndexOrThrow("ordinal")),
                cursor.getLong(cursor.getColumnIndexOrThrow("sequence_number")),
                cursor.longOrNull("time_ns")
            )
        }.firstOrNull()

    private fun queryOneLong(sql: String, args: Array<String>?, job: Job): Long? =
        query(sql, args, job) { cursor -> cursor.getLong(0) }.firstOrNull()

    @OptIn(InternalCoroutinesApi::class)
    private fun <T> query(
        sql: String,
        args: Array<String>?,
        job: Job,
        mapper: (Cursor) -> T
    ): List<T> {
        val signal = CancellationSignal()
        val handle = job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause != null) signal.cancel()
        }
        try {
            db.rawQuery(sql, args, signal).use { cursor ->
                val rows = ArrayList<T>(256)
                while (cursor.moveToNext()) {
                    job.ensureActive()
                    rows += mapper(cursor)
                }
                return rows
            }
        } finally {
            handle.dispose()
        }
    }

    private fun count(table: String, job: Job): Long =
        query("SELECT COUNT(*) FROM " + table + " LIMIT 1", null, job) { cursor -> cursor.getLong(0) }
            .firstOrNull() ?: 0L

    private fun verifyQueryPlans() {
        val checks = listOf(
            "status-key-time" to "SELECT * FROM status WHERE constellation_type=1 AND svid=1 AND time_ns BETWEEN 1 AND 100 ORDER BY time_ns,ordinal LIMIT 256",
            "status-svid-time" to "SELECT * FROM status WHERE svid=1 AND time_ns BETWEEN 1 AND 100 ORDER BY time_ns,ordinal LIMIT 256",
            "status-key-ordinal" to "SELECT * FROM status WHERE constellation_type=1 AND svid=1 ORDER BY ordinal LIMIT 256",
            "raw-key-time" to "SELECT * FROM raw WHERE constellation_type=1 AND svid=1 AND time_ns BETWEEN 1 AND 100 ORDER BY time_ns,ordinal LIMIT 256",
            "raw-key-ordinal" to "SELECT * FROM raw WHERE constellation_type=1 AND svid=1 ORDER BY ordinal LIMIT 256",
            "raw-sequence" to "SELECT * FROM raw WHERE (sequence_number,ordinal)>(1,1) ORDER BY sequence_number,ordinal LIMIT 256",
            "nav-svid-time" to "SELECT * FROM nav WHERE svid=1 AND time_ns BETWEEN 1 AND 100 ORDER BY time_ns,ordinal LIMIT 256",
            "evidence-order" to "SELECT * FROM evidence ORDER BY sort_time,constellation_type,svid,sort_raw_sequence,ordinal LIMIT 256",
            "evidence-latest" to "SELECT * FROM evidence ORDER BY constellation_type,svid,latest_time,latest_sequence,ordinal LIMIT 256",
            "latest-status-page" to "SELECT * FROM latest_status ORDER BY constellation_type,svid LIMIT 256",
            "latest-evidence-page" to "SELECT * FROM latest_evidence ORDER BY constellation_type,svid LIMIT 256",
            "antenna-page" to "SELECT * FROM antenna ORDER BY ordinal LIMIT 256",
            "summary-page" to "SELECT * FROM constellation_summary ORDER BY constellation_type LIMIT 256",
            "frequency-order" to "SELECT value,bits FROM distinct_frequency ORDER BY value,bits LIMIT 256"
        )
        checks.forEach { (name, sql) ->
            val details = db.rawQuery("EXPLAIN QUERY PLAN " + sql, null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(3)) }
            }
            check(details.none { it.contains("USE TEMP B-TREE", ignoreCase = true) }) {
                "GNSS spool query plan uses a temporary sort for " + name + ": " + details.joinToString(" | ")
            }
            android.util.Log.i("GnssCorrelationSpool", "query_plan=" + name + " " + details.joinToString(" | "))
        }
    }

    private fun logResourceSample(stage: String) {
        val runtime = Runtime.getRuntime()
        val usedHeap = runtime.totalMemory() - runtime.freeMemory()
        android.util.Log.i("GnssCorrelationSpool", "stage=" + stage + " sourceRows=" + sourceRowsIngested +
            " dbBytes=" + file.length() + " elapsedMs=" + ((System.nanoTime() - startedAtNs) / 1_000_000L) +
            " javaHeapUsed=" + usedHeap + " javaHeapMax=" + runtime.maxMemory() +
            " nativeHeap=" + android.os.Debug.getNativeHeapAllocatedSize() +
            " pssKb=" + android.os.Debug.getPss())
    }

    private fun logRuntimeDiagnostics() {
        val sqliteVersion = db.rawQuery("SELECT sqlite_version() LIMIT 1", null).use {
            if (it.moveToFirst()) it.getString(0) else "unknown"
        }
        val cacheSize = db.rawQuery("PRAGMA cache_size", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        val mmapSize = db.rawQuery("PRAGMA mmap_size", null).use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        }
        val runtime = Runtime.getRuntime()
        val javaHeapUsed = runtime.totalMemory() - runtime.freeMemory()
        val nativeHeap = android.os.Debug.getNativeHeapAllocatedSize()
        android.util.Log.i("GnssCorrelationSpool", "sqlite=" + sqliteVersion + " cache_size=" + cacheSize +
            " mmap_size=" + mmapSize + " javaHeapUsed=" + javaHeapUsed + " nativeHeap=" + nativeHeap +
            " file=" + file.name)
    }

    private fun Cursor.toEvidence(): SatelliteEvidence {
        val keyFrequency = longOrNull("key_frequency")
        return SatelliteEvidence(
            key = SatelliteCorrelationKey(
                getInt(getColumnIndexOrThrow("constellation_type")),
                getInt(getColumnIndexOrThrow("svid")),
                keyFrequency
            ),
            constellationType = getInt(getColumnIndexOrThrow("constellation_type")),
            svid = getInt(getColumnIndexOrThrow("svid")),
            carrierFrequencyHz = doubleOrNull("carrier_frequency"),
            cn0DbHz = doubleOrNull("cn0"),
            basebandCn0DbHz = doubleOrNull("baseband_cn0"),
            elevationDegrees = doubleOrNull("elevation"),
            azimuthDegrees = doubleOrNull("azimuth"),
            usedInFix = intOrNull("used_in_fix")?.let { it != 0 },
            measurementState = intOrNull("measurement_state"),
            multipathIndicator = intOrNull("multipath"),
            accumulatedDeltaRangeMeters = doubleOrNull("adr"),
            accumulatedDeltaRangeState = intOrNull("adr_state"),
            automaticGainControlLevelDb = doubleOrNull("agc"),
            navigationMessageCount = getInt(getColumnIndexOrThrow("navigation_count")),
            navigationAssociation = NavigationAssociation.valueOf(getString(getColumnIndexOrThrow("navigation_association"))),
            lastNavigationMessageMonotonicTimestampNs = longOrNull("navigation_last_time"),
            observationMonotonicTimestampNs = longOrNull("observation_time"),
            statusMonotonicTimestampNs = longOrNull("status_time"),
            rawSequenceNumber = longOrNull("raw_sequence"),
            statusSequenceNumber = longOrNull("status_sequence"),
            match = SatelliteEvidenceMatch.valueOf(getString(getColumnIndexOrThrow("match"))),
            provenance = getString(getColumnIndexOrThrow("provenance"))
        )
    }

    private fun Cursor.toContentValues(): ContentValues = ContentValues().apply {
        val names = arrayOf(
            "ordinal","sort_time","constellation_type","svid","sort_raw_sequence","latest_time","latest_sequence",
            "key_frequency","carrier_frequency","cn0","baseband_cn0","elevation","azimuth","used_in_fix",
            "measurement_state","multipath","adr","adr_state","agc","navigation_count","navigation_association",
            "navigation_last_time","observation_time","status_time","raw_sequence","status_sequence","match","provenance"
        )
        names.forEach { name ->
            val index = getColumnIndexOrThrow(name)
            when (getType(index)) {
                Cursor.FIELD_TYPE_NULL -> putNull(name)
                Cursor.FIELD_TYPE_INTEGER -> put(name, getLong(index))
                Cursor.FIELD_TYPE_FLOAT -> put(name, getDouble(index))
                Cursor.FIELD_TYPE_STRING -> put(name, getString(index))
                else -> putNull(name)
            }
        }
    }

    private fun Cursor.doubleOrNull(column: String): Double? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getDouble(index)
    }
    private fun Cursor.longOrNull(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }
    private fun Cursor.intOrNull(column: String): Int? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getInt(index)
    }
    private fun Cursor.stringOrNull(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    private fun ContentValues.putNullable(key: String, value: Double?) { if (value == null) putNull(key) else put(key, value) }
    private fun ContentValues.putNullable(key: String, value: Long?) { if (value == null) putNull(key) else put(key, value) }
    private fun ContentValues.putNullable(key: String, value: Int?) { if (value == null) putNull(key) else put(key, value) }
    private fun ContentValues.putNullable(key: String, value: String?) { if (value == null) putNull(key) else put(key, value) }

    private fun safeSubtract(value: Long, amount: Long): Long =
        if (value < Long.MIN_VALUE + amount) Long.MIN_VALUE else value - amount
    private fun safeAdd(value: Long, amount: Long): Long =
        if (value > Long.MAX_VALUE - amount) Long.MAX_VALUE else value + amount

    private fun timeDistance(a: Long?, b: Long?): Long {
        if (a == null || b == null) return Long.MAX_VALUE
        return if (a >= b) a - b else b - a
    }
    private fun frequencyPenalty(a: Double?, b: Double?): Int =
        if (a == null || b == null || abs(a - b) < 1.0) 0 else 1
    private fun exactInt(value: Long): Int = Math.toIntExact(value)
    private fun csvEscape(value: String): String =
        if (value.contains(',') || value.contains('"') || value.contains('\n')) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else value

    private data class StoredRaw(
        val ordinal: Long, val sequenceNumber: Long, val constellationType: Int, val svid: Int,
        val frequency: Double?, val cn0: Double?, val basebandCn0: Double?, val state: Int?,
        val multipath: Int?, val adr: Double?, val adrState: Int?, val agc: Double?, val timeNs: Long?
    )
    private data class StoredStatus(
        val ordinal: Long, val sequenceNumber: Long, val constellationType: Int, val svid: Int,
        val frequency: Double?, val cn0: Double?, val basebandCn0: Double?, val elevation: Double?,
        val azimuth: Double?, val usedInFix: Boolean?, val timeNs: Long?
    )
    private data class StoredNav(val ordinal: Long, val sequenceNumber: Long, val timeNs: Long?)
    private data class StoredTimeRow(val ordinal: Long, val timeNs: Long?)
    private data class NavigationResult(val count: Int, val association: NavigationAssociation, val lastTime: Long?)
    private data class LatestPageKey(val constellation: Int, val svid: Int, val time: Long, val sequence: Long, val ordinal: Long)

    private class MutableStats {
        var cn0Count = 0L
        var cn0Sum = 0.0
        var cn0Min: Double? = null
        var cn0Max: Double? = null
        var elevationCount = 0L
        var elevationSum = 0.0
        var elevationMin: Double? = null
        var elevationMax: Double? = null
        var agcCount = 0L
        var agcSum = 0.0
        var agcMin: Double? = null
        var agcMax: Double? = null
        fun add(cn0: Double?, elevation: Double?, agc: Double?) {
            cn0?.let { cn0Count++; cn0Sum += it; cn0Min = minOfNullable(cn0Min, it); cn0Max = maxOfNullable(cn0Max, it) }
            elevation?.let { elevationCount++; elevationSum += it; elevationMin = minOfNullable(elevationMin, it); elevationMax = maxOfNullable(elevationMax, it) }
            agc?.let { agcCount++; agcSum += it; agcMin = minOfNullable(agcMin, it); agcMax = maxOfNullable(agcMax, it) }
        }
        fun averageCn0() = if (cn0Count == 0L) null else cn0Sum / cn0Count
        fun averageElevation() = if (elevationCount == 0L) null else elevationSum / elevationCount
        fun averageAgc() = if (agcCount == 0L) null else agcSum / agcCount
        private fun minOfNullable(a: Double?, b: Double) = if (a == null || b < a) b else a
        private fun maxOfNullable(a: Double?, b: Double) = if (a == null || b > a) b else a
    }

}
