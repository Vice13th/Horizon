package horizon.observatory.export

import horizon.observatory.domain.gnss.ConstellationSummary
import horizon.observatory.domain.gnss.GnssAntennaEvidence
import horizon.observatory.domain.gnss.GnssDomainSnapshot
import horizon.observatory.domain.gnss.SatelliteEvidence
import horizon.observatory.domain.gnss.SatelliteHistoryPoint
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File

/**
 * Writes a potentially long derived GNSS snapshot incrementally.
 *
 * The previous exporter assembled every result list into nested JSONArrays and then
 * serialized the entire JSONObject to one String. That duplicated the largest report
 * payloads in memory. This writer retains the input snapshot (owned by correlation) and
 * emits one JSON element at a time.
 */
internal object GnssDomainSnapshotJsonWriter {
    suspend fun write(file: File, spool: GnssCorrelationSpool) {
        val summary = spool.summary()
        file.bufferedWriter().use { writer ->
            writer.append("{\n")
            appendField(writer, "sampleCount", summary.sampleCount, true)
            appendField(writer, "averageCn0DbHz", summary.averageCn0DbHz, true)
            appendField(writer, "minCn0DbHz", summary.minCn0DbHz, true)
            appendField(writer, "maxCn0DbHz", summary.maxCn0DbHz, true)
            appendField(writer, "averageElevationDegrees", summary.averageElevationDegrees, true)
            appendField(writer, "minElevationDegrees", summary.minElevationDegrees, true)
            appendField(writer, "maxElevationDegrees", summary.maxElevationDegrees, true)
            appendField(writer, "averageAgcDb", summary.averageAgcDb, true)
            appendField(writer, "minAgcDb", summary.minAgcDb, true)
            appendField(writer, "maxAgcDb", summary.maxAgcDb, true)
            appendFrequencyArray(writer, "distinctFrequenciesHz", spool, true)
            appendField(writer, "navigationMessageCount", summary.navigationMessageCount, true)
            appendField(writer, "correlatedMeasurementCount", summary.correlatedMeasurementCount, true)
            appendField(writer, "statusOnlySatelliteCount", summary.statusOnlySatelliteCount, true)
            appendField(writer, "rawOnlySatelliteCount", summary.rawOnlySatelliteCount, true)
            appendEvidenceArray(writer, "satelliteEvidence", spool, false, true)
            appendEvidenceArray(writer, "latestSatelliteEvidence", spool, true, true)
            appendHistoryArray(writer, "historyPoints", spool, true)
            appendSummaryArray(writer, "constellationSummaries", spool, true)
            appendAntennaArray(writer, "antennaEvidence", spool, true)
            appendField(writer, "provenance", "DERIVED_FROM_PERSISTED_GNSS_OBSERVATIONS", false)
            writer.append("}\n")
        }
    }

    suspend fun writeAntennaEvidence(file: File, spool: GnssCorrelationSpool): Int {
        var count = 0
        file.bufferedWriter().use { writer ->
            writer.append("[\n")
            var key: OrdinalPageKey? = null
            var first = true
            while (true) {
                currentCoroutineContext().ensureActive()
                val page = spool.antennaPage(key)
                if (page.rows.isEmpty()) break
                page.rows.forEach { item ->
                    if (!first) writer.append(',')
                    writer.append("    ").append(item.toSnapshotJson().toString()).append('\n')
                    first = false
                    count += 1
                }
                key = page.next
            }
            writer.append("]\n")
        }
        return count
    }

    private suspend fun appendFrequencyArray(
        writer: BufferedWriter,
        name: String,
        spool: GnssCorrelationSpool,
        commaAfter: Boolean
    ) {
        writer.append("  ").append(JSONObject.quote(name)).append(": [\n")
        var key: FrequencyPageKey? = null
        var first = true
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = spool.frequencyPage(key)
            if (page.rows.isEmpty()) break
            page.rows.forEach { value ->
                if (!first) writer.append(',')
                writer.append("    ").append(encodeJsonScalar(value)).append('\n')
                first = false
            }
            key = page.next
        }
        writer.append("  ]")
        if (commaAfter) writer.append(',')
        writer.append('\n')
    }

    private suspend fun appendEvidenceArray(
        writer: BufferedWriter,
        name: String,
        spool: GnssCorrelationSpool,
        latest: Boolean,
        commaAfter: Boolean
    ) {
        writer.append("  ").append(JSONObject.quote(name)).append(": [\n")
        var evidenceKey: EvidencePageKey? = null
        var latestKey: KeyPageKey? = null
        var first = true
        while (true) {
            currentCoroutineContext().ensureActive()
            val rows = if (latest) spool.latestEvidencePage(latestKey).also { latestKey = it.next }.rows
                else spool.evidencePage(evidenceKey).also { evidenceKey = it.next }.rows
            if (rows.isEmpty()) break
            rows.forEach { item ->
                if (!first) writer.append(',')
                writer.append("    ").append(item.toSnapshotJson().toString()).append('\n')
                first = false
            }
        }
        writer.append("  ]")
        if (commaAfter) writer.append(',')
        writer.append('\n')
    }

    private suspend fun appendHistoryArray(
        writer: BufferedWriter,
        name: String,
        spool: GnssCorrelationSpool,
        commaAfter: Boolean
    ) {
        writer.append("  ").append(JSONObject.quote(name)).append(": [\n")
        var key: EvidencePageKey? = null
        var first = true
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = spool.evidencePage(key)
            if (page.rows.isEmpty()) break
            page.rows.forEach { item ->
                val history = SatelliteHistoryPoint(
                    sequenceNumber = item.rawSequenceNumber ?: item.statusSequenceNumber,
                    constellationType = item.constellationType,
                    svid = item.svid,
                    carrierFrequencyHz = item.carrierFrequencyHz,
                    cn0DbHz = item.cn0DbHz,
                    basebandCn0DbHz = item.basebandCn0DbHz,
                    elevationDegrees = item.elevationDegrees,
                    azimuthDegrees = item.azimuthDegrees,
                    usedInFix = item.usedInFix,
                    agcDb = item.automaticGainControlLevelDb,
                    navigationMessageCount = item.navigationMessageCount,
                    match = item.match,
                    monotonicTimestampNs = item.observationMonotonicTimestampNs ?: item.statusMonotonicTimestampNs
                )
                if (!first) writer.append(',')
                writer.append("    ").append(history.toSnapshotJson().toString()).append('\n')
                first = false
            }
            key = page.next
        }
        writer.append("  ]")
        if (commaAfter) writer.append(',')
        writer.append('\n')
    }

    private suspend fun appendSummaryArray(
        writer: BufferedWriter,
        name: String,
        spool: GnssCorrelationSpool,
        commaAfter: Boolean
    ) {
        writer.append("  ").append(JSONObject.quote(name)).append(": [\n")
        var key: Int? = null
        var first = true
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = spool.summaryPage(key)
            if (page.rows.isEmpty()) break
            page.rows.forEach { item ->
                if (!first) writer.append(',')
                writer.append("    ").append(item.toSnapshotJson().toString()).append('\n')
                first = false
            }
            key = page.next
        }
        writer.append("  ]")
        if (commaAfter) writer.append(',')
        writer.append('\n')
    }

    private suspend fun appendAntennaArray(
        writer: BufferedWriter,
        name: String,
        spool: GnssCorrelationSpool,
        commaAfter: Boolean
    ) {
        writer.append("  ").append(JSONObject.quote(name)).append(": [\n")
        var key: OrdinalPageKey? = null
        var first = true
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = spool.antennaPage(key)
            if (page.rows.isEmpty()) break
            page.rows.forEach { item ->
                if (!first) writer.append(',')
                writer.append("    ").append(item.toSnapshotJson().toString()).append('\n')
                first = false
            }
            key = page.next
        }
        writer.append("  ]")
        if (commaAfter) writer.append(',')
        writer.append('\n')
    }

    suspend fun write(file: File, snapshot: GnssDomainSnapshot) {
        val stats = snapshot.signalStatistics
        file.bufferedWriter().use { writer ->
            writer.append("{\n")
            appendField(writer, "sampleCount", stats.sampleCount, true)
            appendField(writer, "averageCn0DbHz", stats.averageCn0DbHz, true)
            appendField(writer, "minCn0DbHz", stats.minCn0DbHz, true)
            appendField(writer, "maxCn0DbHz", stats.maxCn0DbHz, true)
            appendField(writer, "averageElevationDegrees", stats.averageElevationDegrees, true)
            appendField(writer, "minElevationDegrees", stats.minElevationDegrees, true)
            appendField(writer, "maxElevationDegrees", stats.maxElevationDegrees, true)
            appendField(writer, "averageAgcDb", stats.averageAgcDb, true)
            appendField(writer, "minAgcDb", stats.minAgcDb, true)
            appendField(writer, "maxAgcDb", stats.maxAgcDb, true)
            appendArrayField(writer, "distinctFrequenciesHz", stats.distinctFrequenciesHz, { encodeJsonScalar(it) }, true)
            appendField(writer, "navigationMessageCount", snapshot.navigationMessageCount, true)
            appendField(writer, "correlatedMeasurementCount", snapshot.correlatedMeasurementCount, true)
            appendField(writer, "statusOnlySatelliteCount", snapshot.statusOnlySatelliteCount, true)
            appendField(writer, "rawOnlySatelliteCount", snapshot.rawOnlySatelliteCount, true)
            appendArrayField(writer, "satelliteEvidence", snapshot.satelliteEvidence, { it.toSnapshotJson().toString() }, true)
            appendArrayField(writer, "latestSatelliteEvidence", snapshot.latestSatelliteEvidence, { it.toSnapshotJson().toString() }, true)
            appendArrayField(writer, "historyPoints", snapshot.historyPoints, { it.toSnapshotJson().toString() }, true)
            appendArrayField(writer, "constellationSummaries", snapshot.constellationSummaries, { it.toSnapshotJson().toString() }, true)
            appendArrayField(writer, "antennaEvidence", snapshot.antennaEvidence, { it.toSnapshotJson().toString() }, true)
            appendField(writer, "provenance", "DERIVED_FROM_PERSISTED_GNSS_OBSERVATIONS", false)
            writer.append("}\n")
        }
    }

    suspend fun writeAntennaEvidence(file: File, evidence: List<GnssAntennaEvidence>): Int {
        val sink = StreamingJsonArrayWriter.open(file)
        sink.use { writer ->
            evidence.forEachIndexed { index, item ->
                if (index % PAGE_SIZE == 0) currentCoroutineContext().ensureActive()
                writer.append(item.toSnapshotJson())
            }
            writer.finish()
            return writer.count
        }
    }

    private suspend fun <T> appendArrayField(
        writer: BufferedWriter,
        name: String,
        values: Iterable<T>,
        serialize: (T) -> String,
        commaAfter: Boolean
    ) {
        writer.append("  ").append(JSONObject.quote(name)).append(": [\n")
        val iterator = values.iterator()
        var index = 0
        while (iterator.hasNext()) {
            if (index % PAGE_SIZE == 0) currentCoroutineContext().ensureActive()
            writer.append("    ").append(serialize(iterator.next()))
            if (iterator.hasNext()) writer.append(',')
            writer.append('\n')
            index += 1
        }
        writer.append("  ]")
        if (commaAfter) writer.append(',')
        writer.append('\n')
    }

    private fun appendField(writer: BufferedWriter, name: String, value: Any?, commaAfter: Boolean) {
        val encoded = JSONObject().put(name, value ?: JSONObject.NULL).toString()
        writer.append("  ").append(encoded, 1, encoded.length - 1)
        if (commaAfter) writer.append(',')
        writer.append('\n')
    }

    private fun encodeJsonScalar(value: Double): String =
        JSONObject().put("value", value).toString().substringAfter(':').dropLast(1)

    private fun SatelliteEvidence.toSnapshotJson(): JSONObject = JSONObject().apply {
        put("constellationType", constellationType)
        put("svid", svid)
        put("carrierFrequencyHz", carrierFrequencyHz ?: JSONObject.NULL)
        put("cn0DbHz", cn0DbHz ?: JSONObject.NULL)
        put("basebandCn0DbHz", basebandCn0DbHz ?: JSONObject.NULL)
        put("elevationDegrees", elevationDegrees ?: JSONObject.NULL)
        put("azimuthDegrees", azimuthDegrees ?: JSONObject.NULL)
        put("usedInFix", usedInFix ?: JSONObject.NULL)
        put("measurementState", measurementState ?: JSONObject.NULL)
        put("multipathIndicator", multipathIndicator ?: JSONObject.NULL)
        put("accumulatedDeltaRangeMeters", accumulatedDeltaRangeMeters ?: JSONObject.NULL)
        put("accumulatedDeltaRangeState", accumulatedDeltaRangeState ?: JSONObject.NULL)
        put("automaticGainControlLevelDb", automaticGainControlLevelDb ?: JSONObject.NULL)
        put("navigationMessageCount", navigationMessageCount)
        put("navigationAssociation", navigationAssociation.name)
        put("observationMonotonicTimestampNs", observationMonotonicTimestampNs ?: JSONObject.NULL)
        put("statusMonotonicTimestampNs", statusMonotonicTimestampNs ?: JSONObject.NULL)
        put("rawSequenceNumber", rawSequenceNumber ?: JSONObject.NULL)
        put("statusSequenceNumber", statusSequenceNumber ?: JSONObject.NULL)
        put("match", match.name)
        put("provenance", provenance)
    }

    private fun SatelliteHistoryPoint.toSnapshotJson(): JSONObject = JSONObject().apply {
        put("sequenceNumber", sequenceNumber ?: JSONObject.NULL)
        put("constellationType", constellationType)
        put("svid", svid)
        put("carrierFrequencyHz", carrierFrequencyHz ?: JSONObject.NULL)
        put("cn0DbHz", cn0DbHz ?: JSONObject.NULL)
        put("basebandCn0DbHz", basebandCn0DbHz ?: JSONObject.NULL)
        put("elevationDegrees", elevationDegrees ?: JSONObject.NULL)
        put("azimuthDegrees", azimuthDegrees ?: JSONObject.NULL)
        put("usedInFix", usedInFix ?: JSONObject.NULL)
        put("agcDb", agcDb ?: JSONObject.NULL)
        put("navigationMessageCount", navigationMessageCount)
        put("match", match.name)
        put("monotonicTimestampNs", monotonicTimestampNs ?: JSONObject.NULL)
    }

    private fun ConstellationSummary.toSnapshotJson(): JSONObject = JSONObject().apply {
        put("constellationType", constellationType)
        put("evidenceCount", evidenceCount)
        put("distinctSatelliteCount", distinctSatelliteCount)
        put("matchedCount", matchedCount)
        put("statusOnlyCount", statusOnlyCount)
        put("rawOnlyCount", rawOnlyCount)
        put("navigationMessageCount", navigationMessageCount)
        put("averageCn0DbHz", averageCn0DbHz ?: JSONObject.NULL)
        put("averageElevationDegrees", averageElevationDegrees ?: JSONObject.NULL)
        put("averageAgcDb", averageAgcDb ?: JSONObject.NULL)
    }

    private fun GnssAntennaEvidence.toSnapshotJson(): JSONObject = JSONObject().apply {
        put("carrierFrequencyMHz", carrierFrequencyMHz ?: JSONObject.NULL)
        put("phaseCenterOffset", phaseCenterOffset ?: JSONObject.NULL)
        put("phaseCenterVariationCorrections", phaseCenterVariationCorrections ?: JSONObject.NULL)
        put("signalGainCorrections", signalGainCorrections ?: JSONObject.NULL)
        put("monotonicTimestampNs", monotonicTimestampNs ?: JSONObject.NULL)
        put("capabilityState", capabilityState)
        put("provenance", provenance)
    }

    private const val PAGE_SIZE = 256
}
