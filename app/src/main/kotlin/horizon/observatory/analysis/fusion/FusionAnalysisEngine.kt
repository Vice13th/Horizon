package horizon.observatory.analysis.fusion

import horizon.observatory.storage.entity.ObservationEntity
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import java.util.ArrayDeque

/**
 * Pure, deterministic first-stage Fusion analysis.
 *
 * It deliberately performs temporal association rather than claiming a shared
 * physical state. State estimators must be separate modules with typed models.
 */
class FusionAnalysisEngine(
    private val associationToleranceNs: Long = DEFAULT_ASSOCIATION_TOLERANCE_NS,
    private val outlierThreshold: Double = DEFAULT_ROBUST_Z_THRESHOLD,
    private val minimumOutlierSamples: Int = DEFAULT_MINIMUM_OUTLIER_SAMPLES
) {
    init {
        require(associationToleranceNs >= 0L)
        require(outlierThreshold > 0.0 && outlierThreshold.isFinite())
        require(minimumOutlierSamples >= 3)
    }

    fun analyze(
        observations: List<ObservationEntity>,
        nowMonotonicNs: Long?
    ): FusionAnalysisSnapshot {
        if (observations.isEmpty()) return FusionAnalysisSnapshot(
            features = emptyList(),
            sourceSummaries = emptyList(),
            temporalAssociations = emptyList(),
            outlierCandidates = emptyList(),
            findings = emptyList()
        )

        val ordered = observations.sortedWith(
            compareBy<ObservationEntity> { it.sequenceNumber }
                .thenBy { it.observationId }
        )
        val unreliableSensorRows = ordered.filter(::hasUnreliableSensorAccuracy)
        val features = ordered
            .filterNot(::hasUnreliableSensorAccuracy)
            .flatMap { row -> extractFeatures(row, nowMonotonicNs) }
        val assistanceRequests = ordered.mapNotNull(::extractAssistanceRequest)
        val findings = mutableListOf<FusionFinding>()

        if (unreliableSensorRows.isNotEmpty()) {
            findings += FusionFinding(
                code = "SENSOR_ACCURACY_UNRELIABLE",
                severity = "WARNING",
                message = "${unreliableSensorRows.size} sensor observation(s) reported Android SENSOR_STATUS_UNRELIABLE (accuracy=0) and were excluded from quantitative Fusion features.",
                observationIds = unreliableSensorRows.map { it.observationId },
                limitations = listOf(
                    "Raw sensor observations remain persisted and unchanged; this gate only excludes their numeric features and derived outlier inputs.",
                    "Only the explicit SENSOR_STATUS_UNRELIABLE status is excluded. LOW and MEDIUM accuracy readings remain eligible and are not treated as calibrated accuracy."
                )
            )
        }

        // Android reports SBAS satellites in GnssStatus (constellationType=2), but visibility
        // alone does not expose a trustworthy receipt that SBAS corrections were applied.
        val latestStatus = ordered.lastOrNull { it.type == "GNSS_STATUS" }
        val statusPayload = latestStatus?.let { parseJson(it.rawPayloadJson) }
        val satelliteRows = statusPayload?.optJSONArray("satellites")
        if (satelliteRows != null) {
            var sbasVisible = 0
            var sbasUsedInFix = 0
            for (index in 0 until satelliteRows.length()) {
                val satellite = satelliteRows.optJSONObject(index) ?: continue
                if (satellite.optInt("constellationType", -1) != SBAS_CONSTELLATION_TYPE) continue
                sbasVisible++
                if (satellite.optBoolean("usedInFix", false)) sbasUsedInFix++
            }
            findings += FusionFinding(
                code = "SBAS_VISIBILITY_OBSERVED",
                severity = "INFO",
                message = "Latest GNSS status reports $sbasVisible SBAS satellite(s) visible; $sbasUsedInFix marked used in the platform fix.",
                observationIds = listOf(latestStatus.observationId),
                limitations = listOf(
                    "Visibility or usedInFix does not prove SBAS correction messages were decoded or applied.",
                    "No SBAS fast/long-term correction, ionospheric grid, integrity bound, or protection-level pipeline is currently connected to the SPP solver."
                )
            )
        }

        if (assistanceRequests.isNotEmpty()) {
            findings += FusionFinding(
                code = "GNSS_ASSISTANCE_COMMAND_UNVERIFIED",
                severity = "INFO",
                message = "${assistanceRequests.size} provider-specific GNSS assistance command request(s) were logged. These are application command attempts, not observations that A-GPS/PSDS data was downloaded or used.",
                observationIds = assistanceRequests.map { it.observationId },
                limitations = listOf(
                    "Android public APIs do not expose a general completion/consumption receipt for these provider-specific commands.",
                    "The provider Boolean return value is recorded for traceability only and is not interpreted as success."
                )
            )
        }

        if (features.isEmpty()) {
            findings += FusionFinding(
                code = "INSUFFICIENT_EVIDENCE",
                severity = "INFO",
                message = "No supported numeric features were available; missing values were not replaced with zero.",
                observationIds = ordered.map { it.observationId },
                limitations = listOf("Feature extraction is versioned and currently supports a bounded allowlist.")
            )
        }

        // Sweep sorted event-time rows rather than doing an O(n²) all-pairs join.
        // A hard result cap prevents dense sensor streams from creating unbounded UI state.
        val associations = mutableListOf<TemporalAssociation>()
        var totalEligiblePairs = 0L
        var hasIncomparableCrossSourceTimes = false
        var timestampMissingRows = 0L
        var domainMismatchRows = 0L
        var unusableEvidenceRows = 0L
        var futureTimestampRows = 0L
        var staleSourceRows = 0L
        var outOfWindowPairs = 0L
        ordered.groupBy { it.sessionId }.values.forEach { allSessionRows ->
            val sessionRows = allSessionRows.filter(::isMeasurementRow)
            val modalities = sessionRows.map(::sourceLabel).distinct()
            val canAssociateAcrossSources = modalities.size > 1
            var sessionHasIncomparableTimes = false
            val eligibleRows = sessionRows.filter { row ->
                when {
                    row.monotonicTimestampNs == null -> {
                        if (canAssociateAcrossSources) {
                            timestampMissingRows++
                            sessionHasIncomparableTimes = true
                        }
                        false
                    }
                    row.timestampDomain != ELAPSED_REALTIME_DOMAIN -> {
                        if (canAssociateAcrossSources) {
                            domainMismatchRows++
                            sessionHasIncomparableTimes = true
                        }
                        false
                    }
                    !isUsableEvidence(row.evidenceStatus) -> {
                        if (canAssociateAcrossSources) unusableEvidenceRows++
                        false
                    }
                    nowMonotonicNs != null && nowMonotonicNs < row.monotonicTimestampNs -> {
                        if (canAssociateAcrossSources) futureTimestampRows++
                        false
                    }
                    nowMonotonicNs != null &&
                        nowMonotonicNs - row.monotonicTimestampNs > freshnessLimitNs(sourceLabel(row)) -> {
                        if (canAssociateAcrossSources) staleSourceRows++
                        false
                    }
                    else -> true
                }
            }
            if (sessionHasIncomparableTimes) {
                hasIncomparableCrossSourceTimes = true
            }

            val timed = eligibleRows
                .sortedBy { it.monotonicTimestampNs }
            var windowStart = 0
            val activeBySource = mutableMapOf<String, ArrayDeque<Int>>()
            val priorCountBySource = mutableMapOf<String, Long>()
            for (currentIndex in timed.indices) {
                val current = timed[currentIndex]
                val currentTime = current.monotonicTimestampNs ?: continue
                while (windowStart < currentIndex) {
                    val oldest = timed[windowStart]
                    val oldestTime = oldest.monotonicTimestampNs ?: break
                    if (currentTime >= oldestTime && currentTime - oldestTime > associationToleranceNs) {
                        val expiredSource = sourceLabel(oldest)
                        activeBySource[expiredSource]?.removeFirst()
                        if (activeBySource[expiredSource]?.isEmpty() == true) activeBySource.remove(expiredSource)
                        windowStart++
                    } else {
                        break
                    }
                }

                val currentSource = sourceLabel(current)
                val allPriorCrossSourcePairs = currentIndex.toLong() -
                    (priorCountBySource[currentSource] ?: 0L)
                val activeCrossSourcePairs = activeBySource.entries
                    .asSequence()
                    .filter { it.key != currentSource }
                    .sumOf { it.value.size.toLong() }
                totalEligiblePairs += activeCrossSourcePairs
                outOfWindowPairs += (allPriorCrossSourcePairs - activeCrossSourcePairs).coerceAtLeast(0L)

                if (associations.size < MAX_ASSOCIATIONS) {
                    for ((priorSource, activeIndices) in activeBySource) {
                        if (priorSource == currentSource) continue
                        val iterator = activeIndices.descendingIterator()
                        while (iterator.hasNext() && associations.size < MAX_ASSOCIATIONS) {
                            val prior = timed[iterator.next()]
                            val priorTime = prior.monotonicTimestampNs ?: continue
                            associations += TemporalAssociation(
                                leftObservationId = prior.observationId,
                                rightObservationId = current.observationId,
                                leftSource = priorSource,
                                rightSource = currentSource,
                                deltaNs = currentTime - priorTime,
                                toleranceNs = associationToleranceNs
                            )
                        }
                        if (associations.size >= MAX_ASSOCIATIONS) break
                    }
                }
                activeBySource.getOrPut(currentSource) { ArrayDeque() }.addLast(currentIndex)
                priorCountBySource[currentSource] = (priorCountBySource[currentSource] ?: 0L) + 1L
            }
        }
        val truncatedAssociations = (totalEligiblePairs - associations.size.toLong())
            .coerceAtLeast(0L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        if (hasIncomparableCrossSourceTimes) {
            findings += FusionFinding(
                code = "TIME_NOT_COMPARABLE",
                severity = "WARNING",
                message = "Some cross-source observations were excluded because event-time domains were absent, unknown, or incompatible.",
                limitations = listOf("Excluded rows are not treated as simultaneous and do not contribute to temporal association.")
            )
        }
        if (truncatedAssociations > 0) {
            findings += FusionFinding(
                code = "ASSOCIATION_RESULT_CAPPED",
                severity = "INFO",
                message = "The association output cap was reached; $truncatedAssociations additional temporal pairs were omitted from this view.",
                limitations = listOf("The cap protects memory and UI responsiveness; omitted pairs remain in raw observations.")
            )
        }
        val temporalAlignmentDiagnostics = TemporalAlignmentDiagnostics(
            timestampMissingRows = timestampMissingRows,
            domainMismatchRows = domainMismatchRows,
            unusableEvidenceRows = unusableEvidenceRows,
            futureTimestampRows = futureTimestampRows,
            staleSourceRows = staleSourceRows,
            outOfWindowPairs = outOfWindowPairs,
            truncatedResultPairs = truncatedAssociations.toLong()
        )
        if (temporalAlignmentDiagnostics != TemporalAlignmentDiagnostics()) {
            findings += FusionFinding(
                code = "TEMPORAL_ALIGNMENT_EXCLUSIONS",
                severity = "INFO",
                message = "Temporal alignment exclusions: missing timestamps=${temporalAlignmentDiagnostics.timestampMissingRows}, domain mismatches=${temporalAlignmentDiagnostics.domainMismatchRows}, unusable evidence=${temporalAlignmentDiagnostics.unusableEvidenceRows}, future timestamps=${temporalAlignmentDiagnostics.futureTimestampRows}, stale rows=${temporalAlignmentDiagnostics.staleSourceRows}, out-of-window pairs=${temporalAlignmentDiagnostics.outOfWindowPairs}, result-cap omissions=${temporalAlignmentDiagnostics.truncatedResultPairs}.",
                limitations = listOf(
                    "Counts explain this analysis window only; excluded raw observations remain unchanged.",
                    "Temporal proximity does not imply causation or physical synchronization."
                )
            )
        }

        val outliers = detectOutliers(features)
        outliers.forEach { outlier ->
            findings += FusionFinding(
                code = "ROBUST_DEVIATION",
                severity = "REVIEW",
                message = "${outlier.featureId} has a robust deviation of ${"%.2f".format(java.util.Locale.ROOT, outlier.robustZScore)} MAD-scaled units; this is not a causal diagnosis.",
                observationIds = listOf(outlier.observationId),
                limitations = listOf(
                    "Threshold is a configurable statistical screen, not a calibrated probability.",
                    "Baseline contamination and non-stationarity can change outlier behavior."
                )
            )
        }

        val summaries = ordered.groupBy(::sourceLabel)
            .toSortedMap()
            .map { (source, rows) ->
                // Lifecycle events explain collector state but must not make an old measurement look fresh.
                val measurements = rows.filter(::isMeasurementRow)
                val latest = measurements.mapNotNull { it.monotonicTimestampNs }.maxOrNull()
                val freshness = when {
                    measurements.isEmpty() -> FusionFreshness.TIME_UNKNOWN
                    latest == null || measurements.none { it.timestampDomain == ELAPSED_REALTIME_DOMAIN } -> FusionFreshness.TIME_UNKNOWN
                    nowMonotonicNs == null -> FusionFreshness.NOT_ASSESSABLE
                    nowMonotonicNs < latest -> FusionFreshness.TIME_UNKNOWN
                    nowMonotonicNs - latest > freshnessLimitNs(source) -> FusionFreshness.STALE
                    else -> FusionFreshness.FRESH
                }
                val latestRow = rows.maxByOrNull { it.sequenceNumber }
                val state = latestRow?.let { row ->
                    val payload = parseJson(row.rawPayloadJson)
                    payload?.optString("scanState")?.takeIf { it.isNotBlank() }
                        ?: payload?.optString("state")?.takeIf { it.isNotBlank() }
                        ?: when {
                            row.capabilityState == "PERMISSION_DENIED" || row.evidenceStatus == "PERMISSION_DENIED" -> "PERMISSION_DENIED"
                            row.evidenceStatus == "FAILED" -> "FAILED"
                            row.evidenceStatus == "STALE" -> "STALE_RESULT"
                            else -> "OBSERVED"
                        }
                } ?: "UNKNOWN"
                FusionSourceSummary(
                    source = source,
                    observationCount = rows.size,
                    featureCount = features.count { it.source == source },
                    latestMonotonicTimestampNs = latest,
                    freshness = freshness,
                    state = state
                )
            }

        return FusionAnalysisSnapshot(
            features = features.sortedWith(compareBy<FusionFeatureValue> { it.sequenceNumber }.thenBy { it.featureId }),
            sourceSummaries = summaries,
            temporalAssociations = associations.sortedWith(
                compareBy<TemporalAssociation> { it.deltaNs }
                    .thenBy { it.leftObservationId }
                    .thenBy { it.rightObservationId }
            ),
            outlierCandidates = outliers.sortedWith(compareBy<FusionOutlierCandidate> { it.featureId }.thenBy { it.observationId }),
            findings = findings,
            truncatedAssociationsCount = truncatedAssociations,
            assistanceRequests = assistanceRequests,
            temporalAlignmentDiagnostics = temporalAlignmentDiagnostics
        )
    }

    private fun hasUnreliableSensorAccuracy(row: ObservationEntity): Boolean {
        if (!row.type.startsWith("SENSOR_")) return false
        val json = parseJson(row.rawPayloadJson) ?: return false
        val accuracy = json.opt("accuracy") as? Number ?: return false
        return accuracy.toDouble() == SENSOR_STATUS_UNRELIABLE.toDouble()
    }

    private fun extractFeatures(row: ObservationEntity, nowMonotonicNs: Long?): List<FusionFeatureValue> {
        val json = parseJson(row.rawPayloadJson) ?: return emptyList()
        val candidates = mutableListOf<Triple<String, Double, String>>()
        fun numeric(key: String, id: String, unit: String) {
            val value = json.opt(key)
            val number = when (value) {
                is Number -> value.toDouble()
                null -> null
                else -> null
            }
            if (number != null && number.isFinite()) candidates += Triple(id, number, unit)
        }

        when (row.type) {
            "GNSS_RAW_MEASUREMENT" -> {
                numeric("cn0DbHz", "gnss.cn0_db_hz", "dB-Hz")
                numeric("automaticGainControlLevelDb", "gnss.agc_db", "dB")
                // Keep the Android framework's serialized key canonical; an alias would silently drop this feature.
                numeric("pseudorangeRateMetersPerSecond", "gnss.pseudorange_rate_mps", "m/s")
                numeric("carrierFrequencyHz", "gnss.carrier_frequency_hz", "Hz")
            }
            "GNSS_FIX" -> {
                numeric("accuracy", "gnss.fix_accuracy_m", "m")
                numeric("speed", "gnss.speed_mps", "m/s")
                numeric("altitude", "gnss.altitude_m", "m")
            }
            "CELLULAR_INFO" -> {
                numeric("rsrp", "cellular.rsrp_dbm", "dBm")
                numeric("rsrq", "cellular.rsrq_db", "dB")
                numeric("rssnr", "cellular.rssnr_db", "dB")
                numeric("cqi", "cellular.cqi", "index")
            }
            "WIFI_SCAN_RESULT" -> {
                numeric("rssiDbm", "wifi.rssi_dbm", "dBm")
                numeric("frequencyMhz", "wifi.frequency_mhz", "MHz")
                numeric("resultAgeMs", "wifi.result_age_ms", "ms")
            }
            "BLE_SCAN_RESULT" -> {
                numeric("rssiDbm", "ble.rssi_dbm", "dBm")
                numeric("advertisementDataLength", "ble.advertisement_data_length_bytes", "bytes")
            }
            else -> if (row.type.startsWith("SENSOR_")) {
                val values = json.optJSONArray("values")
                if (values != null) {
                    val unit = sensorUnit(row.type)
                    for (index in 0 until values.length()) {
                        val value = values.opt(index) as? Number ?: continue
                        if (value.toDouble().isFinite()) {
                            candidates += Triple("sensor.${row.type.removePrefix("SENSOR_").lowercase()}.axis$index", value.toDouble(), unit)
                        }
                    }
                }
            }
        }

        return candidates.map { (featureId, value, unit) ->
            val freshness = freshnessFor(row, nowMonotonicNs)
            FusionFeatureValue(
                featureId = featureId,
                value = value,
                unit = unit,
                source = sourceLabel(row),
                observationId = row.observationId,
                sequenceNumber = row.sequenceNumber,
                monotonicTimestampNs = row.monotonicTimestampNs,
                timestampDomain = row.timestampDomain,
                evidenceStatus = row.evidenceStatus,
                freshness = freshness
            )
        }
    }

    private fun extractAssistanceRequest(row: ObservationEntity): FusionAssistanceRequestEvent? {
        if (row.type != "SYSTEM_EVENT") return null
        val outer = parseJson(row.rawPayloadJson) ?: return null
        if (outer.optString("event") != "GNSS_ASSISTANCE_COMMAND_REQUEST") return null
        val details = outer.optJSONObject("details") ?: JSONObject()
        val returnValue = if (details.has("providerReturnValue") && !details.isNull("providerReturnValue")) {
            details.optBoolean("providerReturnValue")
        } else null
        return FusionAssistanceRequestEvent(
            observationId = row.observationId,
            sequenceNumber = row.sequenceNumber,
            attemptedAtUtcMs = details.optLong("attemptedAtUtcMs", row.timestampUtcMs),
            command = details.optString("command", "UNKNOWN"),
            status = details.optString("status", "UNKNOWN"),
            providerReturnValue = returnValue,
            detail = details.optString("detail", ""),
            outcomeVerified = false
        )
    }

    private fun freshnessFor(row: ObservationEntity, nowMonotonicNs: Long?): FusionFreshness {
        val timestamp = row.monotonicTimestampNs ?: return FusionFreshness.TIME_UNKNOWN
        if (row.timestampDomain != ELAPSED_REALTIME_DOMAIN || nowMonotonicNs == null || nowMonotonicNs < timestamp) {
            return FusionFreshness.TIME_UNKNOWN
        }
        return if (nowMonotonicNs - timestamp > freshnessLimitNs(sourceLabel(row))) FusionFreshness.STALE else FusionFreshness.FRESH
    }

    private fun sourceLabel(row: ObservationEntity): String = when {
        row.type == "GNSS_FIX" || row.type.startsWith("GNSS_") -> "GNSS"
        row.type == "CELLULAR_INFO" -> "CELLULAR"
        row.type.startsWith("WIFI_") -> "WIFI"
        row.type.startsWith("BLE_") -> "BLE"
        row.type.startsWith("SENSOR_") -> "SENSOR"
        else -> row.source.ifBlank { "UNKNOWN" }
    }

    private fun isMeasurementRow(row: ObservationEntity): Boolean =
        row.type == "GNSS_FIX" ||
            row.type == "GNSS_RAW_MEASUREMENT" ||
            row.type == "CELLULAR_INFO" ||
            row.type == "WIFI_SCAN_RESULT" ||
            row.type == "BLE_SCAN_RESULT" ||
            row.type.startsWith("SENSOR_")

    private fun isUsableEvidence(status: String): Boolean = when (status) {
        "VERIFIED", "OBSERVED", "MEASURED", "SUPPORTED" -> true
        else -> false
    }

    private fun detectOutliers(features: List<FusionFeatureValue>): List<FusionOutlierCandidate> {
        val eligible = features.filter {
            it.freshness == FusionFreshness.FRESH && isUsableEvidence(it.evidenceStatus)
        }
        return eligible.groupBy { it.featureId to it.unit }.values.flatMap { group ->
            if (group.size < minimumOutlierSamples) return@flatMap emptyList()
            val values = group.map { it.value }
            val center = median(values)
            val mad = median(values.map { abs(it - center) })
            if (mad <= 0.0 || !mad.isFinite()) return@flatMap emptyList()
            group.mapNotNull { feature ->
                val score = ROBUST_NORMAL_SCALE * (feature.value - center) / mad
                if (score.isFinite() && abs(score) >= outlierThreshold) {
                    FusionOutlierCandidate(
                        featureId = feature.featureId,
                        observationId = feature.observationId,
                        value = feature.value,
                        unit = feature.unit,
                        robustZScore = score,
                        sampleCount = group.size
                    )
                } else null
            }
        }
    }

    private fun parseJson(value: String): JSONObject? = runCatching { JSONObject(value) }.getOrNull()

    private fun freshnessLimitNs(source: String): Long = when (source.uppercase()) {
        "GNSS" -> 10L * NANOS_PER_SECOND
        "CELLULAR" -> 60L * NANOS_PER_SECOND
        "WIFI" -> 120L * NANOS_PER_SECOND
        "BLUETOOTH", "BLE" -> 30L * NANOS_PER_SECOND
        "SENSOR" -> 5L * NANOS_PER_SECOND
        else -> 60L * NANOS_PER_SECOND
    }

    private fun sensorUnit(type: String): String = when (type) {
        "SENSOR_ACCEL", "SENSOR_LINEAR_ACCEL", "SENSOR_GRAVITY" -> "m/s²"
        "SENSOR_GYRO" -> "rad/s"
        "SENSOR_MAGNETIC" -> "µT"
        "SENSOR_LIGHT" -> "lx"
        "SENSOR_PRESSURE" -> "hPa"
        "SENSOR_PROXIMITY" -> "cm"
        "SENSOR_STEP" -> "count"
        else -> "sensor-unit"
    }

    private fun median(input: List<Double>): Double {
        val sorted = input.filter { it.isFinite() }.sorted()
        if (sorted.isEmpty()) return Double.NaN
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[middle] else sorted[middle - 1] / 2.0 + sorted[middle] / 2.0
    }

    private fun absoluteDifference(left: Long, right: Long): Long {
        val delta = if (left >= right) left - right else right - left
        return max(0L, delta)
    }

    companion object {
        const val ELAPSED_REALTIME_DOMAIN = "ANDROID_ELAPSED_REALTIME_NANOS"
        const val DEFAULT_ASSOCIATION_TOLERANCE_NS = 500_000_000L
        const val DEFAULT_ROBUST_Z_THRESHOLD = 3.5
        const val DEFAULT_MINIMUM_OUTLIER_SAMPLES = 5
        const val SBAS_CONSTELLATION_TYPE = 2
        /** Android SensorManager.SENSOR_STATUS_UNRELIABLE; kept numeric to keep this engine JVM-pure. */
        const val SENSOR_STATUS_UNRELIABLE = 0
        private const val NANOS_PER_SECOND = 1_000_000_000L
        private const val ROBUST_NORMAL_SCALE = 0.6744897501960817
        private const val MAX_ASSOCIATIONS = 500
    }
}
