package horizon.observatory.ui

import horizon.observatory.storage.entity.ObservationEntity
import org.json.JSONObject
import java.util.Locale

data class SensorTypeSummary(
    val type: String,
    val samples: Int,
    val latestValues: String,
    val age: String
)

data class SensorTelemetrySummary(
    val samplesInWindow: Int,
    val representedTypes: Int,
    val monotonicTimestampCoverage: Int,
    val types: List<SensorTypeSummary>
)

data class CellularTelemetrySummary(
    val rowsInWindow: Int,
    val servingRows: Int,
    val technologies: List<String>,
    val latestTrigger: String,
    val freshness: String,
    val sourceAge: String,
    val rsrp: String,
    val rsrq: String,
    val sinr: String
)

data class TimelineTelemetrySummary(
    val displayedRows: Int,
    val monotonicTimestampCoverage: Int,
    val latestTimestampAge: String,
    val technologies: List<Pair<String, Int>>,
    val observationTypes: List<Pair<String, Int>>
)

/** Source-aware, bounded summaries. Formats only fields actually recorded in the supplied rows. */
object LocalTelemetryPanelModel {
    fun sensors(
        observations: List<ObservationEntity>,
        nowMonotonicNs: Long,
        rowLimit: Int
    ): SensorTelemetrySummary {
        require(rowLimit > 0)
        val rows = observations.filter { it.source == "SENSOR" }.takeLast(rowLimit)
        val grouped = rows.groupBy { it.type }.toSortedMap()
        val summaries = grouped.map { (type, samples) ->
            val latest = samples.maxByOrNull { it.sequenceNumber }!!
            SensorTypeSummary(
                type = sensorTypeLabel(type),
                samples = samples.size,
                latestValues = sensorValues(latest.rawPayloadJson),
                age = monotonicAge(latest.monotonicTimestampNs, nowMonotonicNs)
            )
        }
        return SensorTelemetrySummary(
            samplesInWindow = rows.size,
            representedTypes = grouped.size,
            monotonicTimestampCoverage = rows.count { it.monotonicTimestampNs != null },
            types = summaries
        )
    }

    fun cellular(observations: List<ObservationEntity>, rowLimit: Int): CellularTelemetrySummary {
        require(rowLimit > 0)
        val rows = observations.filter { it.type == "CELLULAR_INFO" }.takeLast(rowLimit)
        val serving = rows.filter(::isServingCell)
        val selected = (serving.ifEmpty { rows }).maxByOrNull { it.sequenceNumber }
        val payload = selected?.let { runCatching { JSONObject(it.rawPayloadJson) }.getOrNull() }
        val age = payload?.opt("sourceAgeMs").asFiniteLong()
        val freshness = payload?.optString("freshness")?.takeIf(String::isNotBlank) ?: "UNAVAILABLE"
        return CellularTelemetrySummary(
            rowsInWindow = rows.size,
            servingRows = serving.size,
            technologies = rows.map { it.technology }.filter { it.isNotBlank() && it != "UNKNOWN" }.groupingBy { it }.eachCount()
                .toSortedMap().map { "${it.key} ${it.value}" },
            latestTrigger = payload?.optString("acquisitionTrigger")?.takeIf(String::isNotBlank) ?: "UNAVAILABLE",
            freshness = freshness,
            sourceAge = age?.let { "$it ms" } ?: "UNAVAILABLE",
            rsrp = measurement(payload, "rsrp", "ssRsrp"),
            rsrq = measurement(payload, "rsrq", "ssRsrq"),
            sinr = measurement(payload, "rssnr", "ssSinr")
        )
    }

    fun timeline(
        observations: List<ObservationEntity>,
        rowLimit: Int,
        nowMonotonicNs: Long
    ): TimelineTelemetrySummary {
        require(rowLimit > 0)
        val rows = observations.takeLast(rowLimit)
        val latestTimed = rows.asSequence()
            .filter { it.monotonicTimestampNs != null }
            .maxByOrNull { it.sequenceNumber }
        return TimelineTelemetrySummary(
            displayedRows = rows.size,
            monotonicTimestampCoverage = rows.count { it.monotonicTimestampNs != null },
            latestTimestampAge = monotonicAge(latestTimed?.monotonicTimestampNs, nowMonotonicNs),
            technologies = rows.groupingBy { it.technology }
                .eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }),
            observationTypes = rows.groupingBy { it.type }
                .eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
        )
    }

    private fun isServingCell(row: ObservationEntity): Boolean = runCatching {
        val payload = JSONObject(row.rawPayloadJson)
        payload.optBoolean("registered", false) ||
            payload.optInt("connectionStatus", 0) == 1 ||
            payload.optInt("connectionStatus", 0) == 2
    }.getOrDefault(false)

    private fun measurement(payload: JSONObject?, vararg keys: String): String {
        val value = keys.firstNotNullOfOrNull { key -> payload?.opt(key).asFiniteDouble() }
        return value?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "UNAVAILABLE"
    }

    private fun sensorValues(rawPayload: String): String {
        val values = runCatching { JSONObject(rawPayload).optJSONArray("values") }.getOrNull()
            ?: return "UNAVAILABLE"
        if (values.length() == 0) return "UNAVAILABLE"
        return (0 until minOf(values.length(), 4)).map { index ->
            values.opt(index).asFiniteDouble()?.let { String.format(Locale.ROOT, "%.3f", it) } ?: "?"
        }.joinToString(", ", prefix = "[", postfix = if (values.length() > 4) ", …]" else "]")
    }

    private fun sensorTypeLabel(type: String): String = when (type) {
        "SENSOR_ACCEL" -> "ACCELEROMETER"
        "SENSOR_GYRO" -> "GYROSCOPE"
        "SENSOR_MAGNETIC" -> "MAGNETIC FIELD"
        "SENSOR_LIGHT" -> "LIGHT"
        "SENSOR_PROXIMITY" -> "PROXIMITY"
        "SENSOR_GRAVITY" -> "GRAVITY"
        "SENSOR_LINEAR_ACCEL" -> "LINEAR ACCELERATION"
        "SENSOR_ROTATION" -> "ROTATION VECTOR"
        "SENSOR_STEP" -> "STEP"
        "SENSOR_PRESSURE" -> "PRESSURE"
        else -> type.removePrefix("SENSOR_").replace('_', ' ')
    }

    private fun monotonicAge(timestampNs: Long?, nowNs: Long): String {
        if (timestampNs == null || timestampNs <= 0L || nowNs <= 0L) return "UNAVAILABLE"
        val ageNs = nowNs - timestampNs
        if (ageNs < 0L) return "CLOCK MISMATCH"
        return String.format(Locale.ROOT, "%.2f s", ageNs / 1_000_000_000.0)
    }

    private fun Any?.asFiniteDouble(): Double? = (this as? Number)?.toDouble()?.takeIf(Double::isFinite)
    private fun Any?.asFiniteLong(): Long? = asFiniteDouble()?.toLong()
}
