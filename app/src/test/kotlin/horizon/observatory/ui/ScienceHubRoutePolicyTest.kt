package horizon.observatory.ui

import horizon.observatory.ui.navigation.AppSectionRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ScienceHubRoutePolicyTest {
    @Test
    fun scienceHubDestinationsKeepsOrbitalSystemsSeparateFromIntegratedNeuralLab() {
        assertEquals(
            listOf(AppSectionRegistry.ORBITAL_SYSTEMS),
            AppSectionRegistry.scienceHubDestinations,
        )
        assertEquals(2, AppSectionRegistry.selectedPrimaryIndex(AppSectionRegistry.NEURAL_LAB))
        assertEquals(AppSectionRegistry.FUSION, AppSectionRegistry.backTarget(AppSectionRegistry.NEURAL_LAB, -1))
    }

    @Test
    fun scienceHubDestinations_excludesFusionAndOtherPrimaryRoutes() {
        assertEquals(1, AppSectionRegistry.scienceHubDestinations.size)
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.FUSION))
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.OVERVIEW))
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.GNSS))
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.SESSIONS))
    }
}
