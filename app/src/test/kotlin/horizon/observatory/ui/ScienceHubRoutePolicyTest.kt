package horizon.observatory.ui

import horizon.observatory.ui.navigation.AppSectionRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ScienceHubRoutePolicyTest {
    @Test
    fun scienceHubDestinations_exposesOrbitalSystemsAndNeuralLabInOrder() {
        assertEquals(
            listOf(AppSectionRegistry.ORBITAL_SYSTEMS, AppSectionRegistry.NEURAL_LAB),
            AppSectionRegistry.scienceHubDestinations,
        )
    }

    @Test
    fun scienceHubDestinations_excludesFusionAndOtherPrimaryRoutes() {
        assertEquals(2, AppSectionRegistry.scienceHubDestinations.size)
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.FUSION))
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.OVERVIEW))
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.GNSS))
        assertFalse(AppSectionRegistry.scienceHubDestinations.contains(AppSectionRegistry.SESSIONS))
    }
}
