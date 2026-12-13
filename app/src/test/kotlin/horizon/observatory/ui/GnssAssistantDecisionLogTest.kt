package horizon.observatory.ui

import horizon.observatory.analysis.integrity.IndicatorMetric
import horizon.observatory.analysis.integrity.IndicatorResult
import horizon.observatory.analysis.integrity.IndicatorStatus
import horizon.observatory.analysis.integrity.IntegrityAssessment
import horizon.observatory.analysis.integrity.IntegrityReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GnssAssistantDecisionLogTest {
    @Test
    fun deviationEntryShowsRuleEvidenceTimeOutcomeAndConfounders() {
        val entry = GnssAssistantDecisionLog.from(report(IndicatorStatus.DEVIATES)).single()

        assertEquals("GNSS.CN0.EXISTING_INDICATOR", entry.ruleId)
        assertTrue(entry.evidenceMetric.contains("Observed baseline departure"))
        assertTrue(entry.evidenceMetric.contains("level_shift_max_abs_z=7.000 robust z"))
        assertTrue(entry.timeWindow.contains("observed span=12.5 s"))
        assertTrue(entry.timeWindow.contains("level_shift_onset=4.000 s from start"))
        assertEquals("CANDIDATE DEVIATION", entry.outcome)
        assertTrue(entry.why.contains("cause is undetermined"))
        assertTrue(entry.why.contains("sky view"))
    }

    @Test
    fun insufficientHistoryAndUnavailableInputsAreLoggedAsAbstentions() {
        val entries = GnssAssistantDecisionLog.from(
            report(IndicatorStatus.INSUFFICIENT_HISTORY).copy(
                indicators = listOf(
                    indicator(IndicatorStatus.INSUFFICIENT_HISTORY),
                    indicator(IndicatorStatus.UNAVAILABLE).copy(id = "agc")
                )
            )
        )

        assertEquals("ABSTAINED · INSUFFICIENT HISTORY", entries[0].outcome)
        assertTrue(entries[0].why.contains("not a normal result"))
        assertEquals("ABSTAINED · INPUT UNAVAILABLE", entries[1].outcome)
        assertTrue(entries[1].why.contains("not evidence either way"))
    }

    @Test
    fun missingReportProducesExplicitNonConclusiveLogEntry() {
        val entry = GnssAssistantDecisionLog.from(null).single()

        assertEquals("GNSS.REPORT.UNAVAILABLE", entry.ruleId)
        assertEquals("ABSTAINED", entry.outcome)
        assertTrue(entry.timeWindow.contains("duration unavailable"))
        assertTrue(entry.why.contains("not evidence of normal operation"))
    }

    private fun report(status: IndicatorStatus) = IntegrityReport(
        assessment = IntegrityAssessment.SUSPECT,
        reasonCodes = listOf("TEST"),
        indicators = listOf(indicator(status)),
        profileId = "test",
        epochCount = 1,
        timeSpanSeconds = 12.5,
        notes = emptyList()
    )

    private fun indicator(status: IndicatorStatus) = IndicatorResult(
        id = "cn0",
        title = "C/N₀",
        status = status,
        reasonCodes = listOf("CN0_COMMON_MODE_SHIFT"),
        metrics = listOf(
            IndicatorMetric("level_shift_max_abs_z", 7.0, "robust z", 5, 10.0),
            IndicatorMetric("level_shift_onset", 4.0, "s from start", 5, null)
        ),
        summary = "Observed baseline departure",
        confounders = listOf("sky view")
    )
}
