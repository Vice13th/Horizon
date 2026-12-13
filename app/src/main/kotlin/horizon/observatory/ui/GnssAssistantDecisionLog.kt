package horizon.observatory.ui

import horizon.observatory.analysis.integrity.IndicatorMetric
import horizon.observatory.analysis.integrity.IndicatorStatus
import horizon.observatory.analysis.integrity.IntegrityReport
import java.util.Locale

data class GnssDecisionLogEntry(
    val ruleId: String,
    val evidenceMetric: String,
    val timeWindow: String,
    val outcome: String,
    val why: String
)

/** Transparent presentation of the existing typed indicator outputs; this policy runs no detector. */
object GnssAssistantDecisionLog {
    fun from(
        report: IntegrityReport?,
        windowLabel: String = "Current UI observation window"
    ): List<GnssDecisionLogEntry> {
        if (report == null) {
            return listOf(
                GnssDecisionLogEntry(
                    ruleId = "GNSS.REPORT.UNAVAILABLE",
                    evidenceMetric = "No committed typed indicator report is available.",
                    timeWindow = "$windowLabel · duration unavailable",
                    outcome = "ABSTAINED",
                    why = "The analysis snapshot is not ready; absence of a report is not evidence of normal operation."
                )
            )
        }

        val duration = report.timeSpanSeconds?.let {
            String.format(Locale.ROOT, "%.1f s", it)
        } ?: "unavailable"
        return report.indicators.map { indicator ->
            val reason = when (indicator.status) {
                IndicatorStatus.DEVIATES -> "CANDIDATE DEVIATION"
                IndicatorStatus.WITHIN_BASELINE -> "NO DEVIATION FLAGGED"
                IndicatorStatus.INSUFFICIENT_HISTORY -> "ABSTAINED · INSUFFICIENT HISTORY"
                IndicatorStatus.UNAVAILABLE -> "ABSTAINED · INPUT UNAVAILABLE"
            }
            val metrics = indicator.metrics.map(::formatMetric)
            val timing = indicator.metrics
                .filter { it.name.endsWith("_at") || it.name.endsWith("_onset") }
                .mapNotNull { metric ->
                    metric.value?.let { "${metric.name}=${formatNumber(it)} ${metric.unit}" }
                }
            val evidence = buildList {
                add(indicator.summary)
                addAll(metrics)
            }.joinToString(" · ")
            val why = buildList {
                add(
                    when (indicator.status) {
                        IndicatorStatus.DEVIATES ->
                            "Existing indicator reported a departure from its uncalibrated baseline; cause is undetermined."
                        IndicatorStatus.WITHIN_BASELINE ->
                            "Existing indicator did not flag a departure; this does not establish integrity."
                        IndicatorStatus.INSUFFICIENT_HISTORY ->
                            "Existing indicator abstained because history was insufficient; this is not a normal result."
                        IndicatorStatus.UNAVAILABLE ->
                            "Required evidence was not exposed or usable; unavailable is not evidence either way."
                    }
                )
                indicator.reasonCodes.takeIf { it.isNotEmpty() }?.let { add("Reason codes: ${it.joinToString()}") }
                indicator.confounders.takeIf { indicator.status == IndicatorStatus.DEVIATES && it.isNotEmpty() }
                    ?.let { add("Possible confounders: ${it.joinToString()}") }
            }.joinToString(" ")

            GnssDecisionLogEntry(
                ruleId = "GNSS.${indicator.id.uppercase(Locale.ROOT)}.EXISTING_INDICATOR",
                evidenceMetric = evidence.ifBlank { "No metric details reported." },
                timeWindow = buildString {
                    append(windowLabel)
                    append(" · observed span=")
                    append(duration)
                    if (timing.isNotEmpty()) {
                        append(" · ")
                        append(timing.joinToString())
                    }
                },
                outcome = reason,
                why = why
            )
        }.ifEmpty {
            listOf(
                GnssDecisionLogEntry(
                    ruleId = "GNSS.REPORT.EMPTY",
                    evidenceMetric = "Report contained no indicator outputs.",
                    timeWindow = "$windowLabel · observed span=$duration",
                    outcome = "ABSTAINED",
                    why = "No decision rule output was supplied, so no integrity conclusion can be drawn."
                )
            )
        }
    }

    private fun formatMetric(metric: IndicatorMetric): String {
        val value = metric.value?.let(::formatNumber) ?: "unavailable"
        return "${metric.name}=$value ${metric.unit} (n=${metric.sampleCount})"
    }

    private fun formatNumber(value: Double): String = String.format(Locale.ROOT, "%.3f", value)
}
