package horizon.observatory.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import horizon.observatory.analysis.AnalysisSnapshot
import horizon.observatory.analysis.integrity.IndicatorResult
import horizon.observatory.analysis.integrity.IndicatorStatus
import horizon.observatory.analysis.integrity.IntegrityAssessment
import horizon.observatory.analysis.integrity.IntegrityReport
import horizon.observatory.analysis.fusion.FusionSnapshotTelemetry
import horizon.observatory.domain.gnss.SatelliteEvidenceFreshness
import horizon.observatory.live.SkyDomeStyle
import horizon.observatory.storage.entity.SessionEntity
import org.json.JSONObject
import java.util.Locale

private const val EVIDENCE_LIMIT_NOTE =
    "Evidence limits: these are diagnostic candidates only, not validated integrity results. " +
        "A deviation does not diagnose spoofing, jamming, NLOS, or multipath. Missing data is unavailable, not a clean result."

@Composable
fun GnssHealthSummary(
    analysis: AnalysisSnapshot,
    report: IntegrityReport?,
    onOpenHealth: () -> Unit,
    modifier: Modifier = Modifier
) {
    HealthCard(modifier) {
        Text("GNSS HEALTH · DIAGNOSTIC CANDIDATES", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (report == null) {
            Text("Current-window indicators are unavailable while this snapshot is being prepared.")
        } else {
            val candidates = report.indicators.filter { it.status == IndicatorStatus.DEVIATES }
            Text(
                when {
                    candidates.isNotEmpty() -> "${candidates.size} indicator(s) deviated from the uncalibrated session baseline."
                    report.assessment == IntegrityAssessment.UNAVAILABLE -> "No usable indicator data is exposed in this window."
                    else -> "No deviation flagged; integrity is not established."
                },
                style = MaterialTheme.typography.bodyMedium
            )
            candidates.take(2).forEach { Text("Candidate · ${it.title}: ${it.summary}", style = MaterialTheme.typography.bodySmall) }
            if (candidates.size > 2) {
                Text("${candidates.size - 2} additional candidate indicator(s); open GNSS Health for details.", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "C/N₀ samples ${analysis.gnssDomain.signalStatistics.sampleCount} · AGC samples ${analysis.agcSampleCount} · tracking rows ${analysis.gnssDomain.latestSatelliteEvidence.size}",
                style = MaterialTheme.typography.labelSmall
            )
        }
        OutlinedButton(onClick = onOpenHealth, modifier = Modifier.fillMaxWidth()) {
            Text("OPEN GNSS HEALTH & CONTROLS")
        }
        Text(EVIDENCE_LIMIT_NOTE, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
fun GnssHealthScreen(
    session: SessionEntity?,
    analysis: AnalysisSnapshot,
    report: IntegrityReport?,
    isLive: Boolean,
    fusionTelemetry: FusionSnapshotTelemetry?,
    sessionControls: @Composable () -> Unit
) {
    val delivery = remember(session?.deviceMetadataJson) {
        runCatching {
            JSONObject(session?.deviceMetadataJson ?: "{}").optJSONObject("gnssDeliveryDiagnostics")
        }.getOrNull()
    }
    val freshnessNowNs = SystemClock.elapsedRealtimeNanos()
    val latestSatellites = analysis.gnssDomain.latestSatelliteEvidence

    LazyColumn(
        Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        item {
            HealthCard {
                Text("GNSS CAPTURE CONTROLS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                sessionControls()
                Text("Session: ${session?.lifecycleState ?: "NO SESSION"}", style = MaterialTheme.typography.labelMedium)
            }
        }
        item {
            HealthCard {
                Text("CURRENT-WINDOW SIGNALS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val signal = analysis.gnssDomain.signalStatistics
                HealthRow("C/N₀", signal.averageCn0DbHz?.let { "${format(it)} dB-Hz · n=${signal.sampleCount}" } ?: "UNAVAILABLE")
                HealthRow(
                    "AGC",
                    if (analysis.agcSampleCount == 0) "UNAVAILABLE · source=${analysis.agcSource}" else {
                        "min ${analysis.agcMinDb?.let(::format) ?: "n/a"} · max ${analysis.agcMaxDb?.let(::format) ?: "n/a"} · spread ${analysis.agcSpreadDb?.let(::format) ?: "n/a"} dB · n=${analysis.agcSampleCount} · source=${analysis.agcSource}"
                    }
                )
                HealthRow("Tracked / used in fix", if (latestSatellites.isEmpty()) "UNAVAILABLE" else {
                    val used = latestSatellites.count { it.usedInFix == true }
                    val knownUsed = latestSatellites.count { it.usedInFix != null }
                    "${latestSatellites.size} latest correlated rows · $used marked used-in-fix · flag known for $knownUsed"
                })
                HealthRow("Latest evidence freshness", if (latestSatellites.isEmpty()) "UNAVAILABLE" else {
                    latestSatellites.take(6).joinToString(" · ") { satellite ->
                        val freshness = SatelliteEvidenceFreshness.displayLabel(
                            isLive = isLive,
                            observationMonotonicTimestampNs = satellite.observationMonotonicTimestampNs,
                            statusMonotonicTimestampNs = satellite.statusMonotonicTimestampNs,
                            nowMonotonicTimestampNs = freshnessNowNs
                        )
                        "${SkyDomeStyle.constellationName(satellite.constellationType)} SVID ${satellite.svid} $freshness"
                    }
                })
            }
        }
        item {
            HealthCard {
                Text("CONSTELLATION / TRACKING EVIDENCE", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (analysis.gnssDomain.constellationSummaries.isEmpty()) {
                    Text("Constellation summaries are UNAVAILABLE in the current window.")
                } else {
                    analysis.gnssDomain.constellationSummaries.forEach { summary ->
                        Text(
                            "${SkyDomeStyle.constellationName(summary.constellationType)} (Android type ${summary.constellationType}): ${summary.distinctSatelliteCount} satellites · matched ${summary.matchedCount} · status-only ${summary.statusOnlyCount} · raw-only ${summary.rawOnlyCount}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Text("Tracking and used-in-fix flags are source-reported evidence, not an independent navigation-quality validation.", style = MaterialTheme.typography.labelSmall)
            }
        }
        item {
            HealthCard {
                Text("FUSION SNAPSHOT TELEMETRY", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (fusionTelemetry == null) {
                    Text("UNAVAILABLE · no committed Fusion telemetry for this exact GNSS observation window (Fusion may be off or refreshing).")
                } else {
                    HealthRow("Input observations", fusionTelemetry.inputObservationCount.toString())
                    HealthRow(
                        "Observations with numeric features",
                        "${fusionTelemetry.observationsWithNumericFeatures} · coverage ${
                            fusionTelemetry.numericFeatureObservationCoverage?.let {
                                "${format(it * 100.0)}%"
                            } ?: "UNAVAILABLE"
                        }"
                    )
                    HealthRow("Fresh features", fusionTelemetry.freshFeatureCount.toString())
                    HealthRow("Stale features", fusionTelemetry.staleFeatureCount.toString())
                    HealthRow("Time unknown features", fusionTelemetry.timeUnknownFeatureCount.toString())
                    HealthRow("Not assessable features", fusionTelemetry.notAssessableFeatureCount.toString())
                    Text(
                        "Snapshot-derived Fusion aggregates; counts describe Fusion feature records and distinct observations, not GNSS-only coverage.",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
        item {
            HealthCard {
                Text("INTEGRITY INDICATOR CANDIDATES", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (report == null) {
                    Text("UNAVAILABLE · no committed current-window indicator report.")
                } else {
                    Text(
                        when {
                            report.assessment == IntegrityAssessment.UNAVAILABLE -> "Indicator result: UNAVAILABLE"
                            report.indicators.any { it.status == IndicatorStatus.DEVIATES } -> "Diagnostic candidate deviation(s) flagged; this is not an integrity diagnosis."
                            else -> "No candidate deviation flagged; integrity is not established."
                        }
                    )
                    Text("Profile: ${report.profileId} · epochs: ${report.epochCount}")
                    report.indicators.forEach { indicator ->
                        IndicatorRow(indicator)
                        when (indicator.id) {
                            "clock" -> HealthRow(
                                "Clock discontinuity count changes",
                                indicator.metrics.firstOrNull { it.name == "discontinuity_count_changes" }
                                    ?.let { metric -> metric.value?.let { "${metric.value.toLong()} changes · n=${metric.sampleCount}" } }
                                    ?: "UNAVAILABLE"
                            )
                            "adr" -> HealthRow("ADR / range-rate consistency", indicator.summary)
                        }
                    }
                    report.notes.forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
                }
                Text(EVIDENCE_LIMIT_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            }
        }
        item {
            val decisionLog = remember(report) { GnssAssistantDecisionLog.from(report) }
            HealthCard {
                Text("ASSISTANT INSIGHTS · LOCAL DECISION LOG", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Read-only summary of existing typed indicator outputs. Each row shows rule ID, evidence, window, outcome and rationale. No cloud/model, persistence, probability score or additional detector.",
                    style = MaterialTheme.typography.labelSmall
                )
                decisionLog.forEach { entry ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(entry.ruleId, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                        Text("Evidence / metric: ${entry.evidenceMetric}", style = MaterialTheme.typography.bodySmall)
                        Text("Time / window: ${entry.timeWindow}", style = MaterialTheme.typography.labelSmall)
                        Text("Outcome: ${entry.outcome}", style = MaterialTheme.typography.labelSmall)
                        Text("Why: ${entry.why}", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Text(EVIDENCE_LIMIT_NOTE, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
            }
        }
        item {
            HealthCard {
                Text("GNSS DELIVERY COUNTERS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (delivery == null) {
                    Text("UNAVAILABLE · this session has no persisted GNSS delivery diagnostics.")
                } else {
                    val state = delivery.optString("state", "UNKNOWN")
                    val countsComplete = delivery.optBoolean("countsComplete", false)
                    Text("Snapshot state: $state · counts complete: $countsComplete")
                    val callbacks = delivery.optJSONObject("callbackCounts")
                    listOf(
                        "gnssMeasurements" to "Measurements callbacks",
                        "gnssMeasurementRows" to "Measurement rows in callbacks",
                        "gnssStatus" to "Status callbacks",
                        "gnssNavigationMessage" to "Navigation callbacks",
                        "gnssAntennaCallbacks" to "Antenna callbacks"
                    ).forEach { (key, label) ->
                        HealthRow(label, callbacks?.takeIf { it.has(key) }?.optLong(key)?.toString() ?: "UNAVAILABLE")
                    }
                    val byType = delivery.optJSONObject("deliveryByObservationType")
                    listOf("GNSS_RAW_MEASUREMENT", "GNSS_CLOCK", "GNSS_STATUS").forEach { type ->
                        val counts = byType?.optJSONObject(type)
                        val value = counts?.let {
                            "attempted ${it.optLong("attempted", -1)} · accepted ${it.optLong("accepted", -1)} · rejected ${it.optLong("rejected", -1)} · collected ${it.optLong("collected", -1)} · enqueued ${it.optLong("enqueued", -1)}"
                        } ?: "UNAVAILABLE"
                        HealthRow(type, value)
                    }
                    if (!countsComplete) {
                        Text("Counters are an incomplete persisted snapshot; do not treat them as final reconciliation.", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        item {
            HealthCard {
                Text("EVIDENCE LIMIT", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(EVIDENCE_LIMIT_NOTE)
            }
        }
    }
}

@Composable
private fun IndicatorRow(indicator: IndicatorResult) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("${indicator.title} · ${indicator.status}", fontWeight = FontWeight.SemiBold)
        Text(indicator.summary, style = MaterialTheme.typography.bodySmall)
        if (indicator.reasonCodes.isNotEmpty()) {
            Text("Candidate reasons: ${indicator.reasonCodes.joinToString()}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun HealthRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.9f))
        Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1.1f))
    }
}

@Composable
private fun HealthCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            content()
        }
    }
}

private fun format(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
