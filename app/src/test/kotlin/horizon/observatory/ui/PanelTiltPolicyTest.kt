package horizon.observatory.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelTiltPolicyTest {
    @Test
    fun interactiveChartCanDisableParentTiltWhileKeepingCardStyle() {
        assertEquals(0f, PanelTiltPolicy.resolveMaxTiltDeg(7f, enabled = false), 0f)
    }

    @Test
    fun enabledPanelKeepsItsConfiguredTilt() {
        assertEquals(5f, PanelTiltPolicy.resolveMaxTiltDeg(5f, enabled = true), 0f)
    }

    @Test
    fun cardsAreStationaryByDefaultAndDoNotObserveScrollPointerEvents() {
        val source = java.io.File("src/main/kotlin/horizon/observatory/ui/Panel3D.kt").readText()
        assertTrue(source.contains("enableTilt: Boolean = false"))
        assertTrue(source.contains("val pointerTiltModifier = if (tilt > 0f)"))
    }
}
