package horizon.observatory.ui

import horizon.observatory.ui.navigation.AppSectionRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ScienceHubRoutePolicyTest {
    @Test
    fun scienceHubDestinations_exposesIndependentWorkspacesInOrder() {
        assertEquals(
            listOf(AppSectionRegistry.ORBITAL_SYSTEMS, AppSectionRegistry.NEURAL_LAB, AppSectionRegistry.SATSCOPE),
            AppSectionRegistry.scienceHubDestinations,
        )
    }

    @Test
    fun satScopeKeepsTheEngineTabAndReturnsToScience() {
        assertEquals(4, AppSectionRegistry.selectedPrimaryIndex(AppSectionRegistry.SATSCOPE))
        assertEquals(AppSectionRegistry.SCIENCE, AppSectionRegistry.backTarget(AppSectionRegistry.SATSCOPE, 0))
    }

    @Test
    fun scienceHubDestinations_excludesFusionAndOtherPrimaryRoutes() {
        assertEquals(3, AppSectionRegistry.scienceHubDestinations.size)
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.FUSION))
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.OVERVIEW))
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.GNSS))
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.SESSIONS))
    }
}
