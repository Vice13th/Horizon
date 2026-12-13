package horizon.observatory.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSectionRegistryTest {
    @Test
    fun primaryDestinations_areExactlyFiveAndStable() {
        assertEquals(listOf(0, 1, 12, 2, 20), AppSectionRegistry.primaryDestinations)
    }

    @Test
    fun selectedPrimaryIndex_mapsPrimaryAndScienceChildren() {
        assertEquals(0, AppSectionRegistry.selectedPrimaryIndex(0))
        assertEquals(1, AppSectionRegistry.selectedPrimaryIndex(1))
        assertEquals(2, AppSectionRegistry.selectedPrimaryIndex(12))
        assertEquals(3, AppSectionRegistry.selectedPrimaryIndex(2))
        listOf(16, 17, 18, 20).forEach { assertEquals(4, AppSectionRegistry.selectedPrimaryIndex(it)) }
        assertNull(AppSectionRegistry.selectedPrimaryIndex(4))
        listOf(3, 5, 6, 7, 8, 9, 10, 11, 13, 14, 15, 21).forEach {
            assertNull(AppSectionRegistry.selectedPrimaryIndex(it))
        }
    }

    @Test
    fun backTarget_returnsMoreOriginAndParentRoutes() {
        assertEquals(0, AppSectionRegistry.backTarget(4, 0))
        assertEquals(4, AppSectionRegistry.backTarget(8, 0))
        assertEquals(17, AppSectionRegistry.backTarget(16, 0))
        assertEquals(17, AppSectionRegistry.backTarget(18, 0))
        assertEquals(0, AppSectionRegistry.backTarget(AppSectionRegistry.GNSS_HEALTH, 0))
        assertNull(AppSectionRegistry.backTarget(AppSectionRegistry.ENGINE_HUB, 0))
        assertNull(AppSectionRegistry.backTarget(1, 0))
    }

    @Test
    fun isMoreUtility_classifiesOnlyUtilitySections() {
        listOf(3, 5, 6, 7, 8, 9, 10, 11, 13, 14, 15, AppSectionRegistry.GNSS_HEALTH).forEach {
            assertTrue("section $it", AppSectionRegistry.isMoreUtility(it))
        }
        listOf(0, 1, 2, 4, 12, 16, 17, 18, 19, 20).forEach {
            assertEquals(false, AppSectionRegistry.isMoreUtility(it))
        }
        assertNull(AppSectionRegistry.backTarget(19, 0))
        assertNull(AppSectionRegistry.selectedPrimaryIndex(19))
    }

    @Test
    fun navigationState_preservesMoreOriginAndReturnsFromUtility() {
        val overview = AppNavigationState(section = 0)
        val openedMore = overview.openMore()
        assertEquals(AppNavigationState(section = 4, moreOrigin = 0), openedMore)
        assertEquals(AppNavigationState(section = 8, moreOrigin = 0), openedMore.navigateTo(8))
        assertEquals(AppNavigationState(section = 4, moreOrigin = 0).copy(), openedMore.navigateTo(8).back())
    }

    @Test
    fun navigationState_reopeningMoreFromUtilityPreservesOriginalOrigin() {
        val utility = AppNavigationState(section = 0).openMore().navigateTo(8)
        assertEquals(AppNavigationState(section = 4, moreOrigin = 0), utility.openMore())
    }

    @Test
    fun navigationState_backFromMoreReturnsToSavedOrigin() {
        val fromFusion = AppNavigationState(section = 12).openMore()
        assertEquals(AppNavigationState(section = 12), fromFusion.back())
    }

    @Test
    fun navigationState_backFromScienceChildrenReturnsToScience() {
        assertEquals(17, AppNavigationState(section = 16).back()!!.section)
        assertEquals(17, AppNavigationState(section = 18).back()!!.section)
    }

    @Test
    fun navigationState_ordinaryPrimaryBackHasNoPolicyOverride() {
        assertNull(AppNavigationState(section = 1).back())
        assertNull(AppNavigationState(section = 17).back())
    }

    @Test
    fun navigationState_gnssHealthReturnsToOverview() {
        assertEquals(
            AppNavigationState(section = AppSectionRegistry.OVERVIEW),
            AppNavigationState(section = AppSectionRegistry.OVERVIEW)
                .navigateTo(AppSectionRegistry.GNSS_HEALTH)
                .back()
        )
    }
}

class AppNavigationStateBackTest {
    @Test
    fun navigationState_directUtilityEntryPreservesInvokingRoute() {
        val directExport = AppNavigationState(
            section = AppSectionRegistry.SESSIONS,
        ).navigateTo(9)

        assertEquals(
            AppNavigationState(
                section = 9,
                moreOrigin = AppSectionRegistry.SESSIONS,
            ),
            directExport,
        )
        val more = directExport.back()
        assertEquals(
            AppNavigationState(
                section = AppSectionRegistry.MORE,
                moreOrigin = AppSectionRegistry.SESSIONS,
            ),
            more,
        )
        assertEquals(
            AppNavigationState(section = AppSectionRegistry.SESSIONS),
            more?.back(),
        )
    }

    @Test
    fun navigationState_restoredUtilityAndScienceChildReturnToTheirParents() {
        val restoredUtility = AppNavigationState(
            section = 9,
            moreOrigin = AppSectionRegistry.SESSIONS,
        )
        assertEquals(
            AppNavigationState(
                section = AppSectionRegistry.MORE,
                moreOrigin = AppSectionRegistry.SESSIONS,
            ),
            restoredUtility.back(),
        )
        assertEquals(
            AppNavigationState(section = AppSectionRegistry.SESSIONS),
            restoredUtility.back()?.back(),
        )

        val restoredOrbitalChild = AppNavigationState(
            section = AppSectionRegistry.ORBITAL_SYSTEMS,
            moreOrigin = AppSectionRegistry.SESSIONS,
        )
        assertEquals(
            AppNavigationState(section = AppSectionRegistry.SCIENCE),
            restoredOrbitalChild.back(),
        )
    }

    @Test
    fun navigationState_openMoreFromRestoredUtilityWithoutOriginReturnsToUtility() {
        val restoredUtility = AppNavigationState(section = 9)
        assertEquals(AppNavigationState(section = AppSectionRegistry.MORE), restoredUtility.back())
        val more = restoredUtility.openMore()

        assertEquals(
            AppNavigationState(
                section = AppSectionRegistry.MORE,
                moreOrigin = 9,
            ),
            more,
        )
        val restoredMore = AppNavigationState(
            section = more.section,
            moreOrigin = more.moreOrigin,
        )
        assertEquals(AppNavigationState(section = 9), restoredMore.back())
    }
}
