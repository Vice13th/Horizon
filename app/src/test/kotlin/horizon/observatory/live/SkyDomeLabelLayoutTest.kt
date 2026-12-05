package horizon.observatory.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyDomeLabelLayoutTest {
    private fun candidate(
        key: String,
        x: Float = 100f,
        y: Float = 100f,
        usedInFix: Boolean = false
    ) = SkyDomeLabelCandidate(
        key = key,
        label = key,
        centerX = x,
        centerY = y,
        markerRadiusPx = 5f,
        usedInFix = usedInFix
    )

    @Test
    fun crowdedLabelsArePlacedWithoutOverlapAndAllCandidatesRemainRepresented() {
        val candidates = listOf(
            candidate("G01", usedInFix = true),
            candidate("G02"),
            candidate("G03"),
            candidate("G04"),
            candidate("G05")
        )

        val placements = SkyDomeLabelLayout.arrange(candidates, widthPx = 220f, heightPx = 220f)

        assertEquals(candidates.map { it.key }, placements.map { it.key })
        val visible = placements.filter { it.visible }
        assertTrue(visible.isNotEmpty())
        assertTrue(visible.any { it.key == "G01" })
        visible.forEachIndexed { index, placement ->
            assertNotNull(placement.bounds)
            visible.drop(index + 1).forEach { other ->
                assertFalse(placement.bounds!!.overlaps(other.bounds!!))
            }
        }
    }

    @Test
    fun visibleLabelSelectionIsStableWhenInputOrderChanges() {
        val candidates = listOf(
            candidate("G04"),
            candidate("G02", usedInFix = true),
            candidate("G01"),
            candidate("G03")
        )

        val forward = SkyDomeLabelLayout.arrange(candidates, 220f, 220f)
            .filter { it.visible }.map { it.key }.toSet()
        val reversed = SkyDomeLabelLayout.arrange(candidates.reversed(), 220f, 220f)
            .filter { it.visible }.map { it.key }.toSet()

        assertEquals(forward, reversed)
        assertTrue(forward.contains("G02"))
    }
}

class Tsk036UiPolicyTest {
    @Test
    fun fusionDashboardColumnsRespectMinimumReadableCardWidth() {
        val policy = horizon.observatory.ui.fusion.FusionDashboardLayoutPolicy
        assertEquals(1, policy.columnsForWidth(360f))
        assertEquals(1, policy.columnsForWidth(649f))
        assertEquals(2, policy.columnsForWidth(650f))
        assertEquals(3, policy.columnsForWidth(980f))
        assertEquals(1, policy.columnsForWidth(Float.NaN))
    }

    @Test
    fun cn0AxisIsFixedAndReportsFiniteOutOfRangeValues() {
        val axis = horizon.observatory.ui.GnssCn0Axis
        assertEquals(0.0, axis.normalize(0.0)!!, 1e-12)
        assertEquals(0.5, axis.normalize(35.0)!!, 1e-12)
        assertEquals(1.0, axis.normalize(70.0)!!, 1e-12)
        assertEquals(0.0, axis.normalize(-5.0)!!, 1e-12)
        assertEquals(1.0, axis.normalize(75.0)!!, 1e-12)
        assertEquals(null as Double?, axis.normalize(Double.NaN))
        assertEquals(null as Double?, axis.normalize(Double.POSITIVE_INFINITY))
        assertEquals(2, axis.outOfRangeCount(listOf(-1.0, 0.0, 35.0, 70.0, 71.0, Double.NaN)))
    }

    @Test
    fun sessionLifecycleSummaryReflectsPersistedStateAndUnknownValues() {
        assertTrue(horizon.observatory.ui.sessionLifecycleSummary("STOPPING").contains("waiting for writer drain"))
        assertTrue(horizon.observatory.ui.sessionLifecycleSummary("COMPLETED").contains("finalized"))
        assertTrue(horizon.observatory.ui.sessionLifecycleSummary("CRASH_CLOSED").contains("interruption"))
        assertTrue(horizon.observatory.ui.sessionLifecycleSummary(null).contains("NO SESSION"))
        assertTrue(horizon.observatory.ui.sessionLifecycleSummary("FUTURE_STATE").contains("FUTURE_STATE"))
    }

    @Test
    fun skyDomeFixPriorityThenStableKeyWinsWhenOnlyOneLabelFits() {
        val candidates = listOf(
            SkyDomeLabelCandidate("G99", "G99", 10f, 20f, 5f, false),
            SkyDomeLabelCandidate("G02", "G02", 10f, 20f, 5f, true),
            SkyDomeLabelCandidate("G01", "G01", 10f, 20f, 5f, true)
        )
        val placements = SkyDomeLabelLayout.arrange(
            candidates = candidates,
            widthPx = 60f,
            heightPx = 40f,
            textSizePx = 14f,
            spacingPx = 4f
        )
        assertTrue(placements.single { it.key == "G01" }.visible)
        assertFalse(placements.single { it.key == "G02" }.visible)
        assertFalse(placements.single { it.key == "G99" }.visible)
    }
}