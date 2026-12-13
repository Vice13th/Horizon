package horizon.observatory.ui.navigation

/**
 * Stable section IDs and the mapping from the existing integer route state
 * to the five primary bottom-navigation destinations.
 *
 * This registry deliberately has no Android or Compose dependencies.
 */
object AppSectionRegistry {
    const val OVERVIEW = 0
    const val GNSS = 1
    const val SESSIONS = 2
    const val MORE = 4
    const val FUSION = 12
    const val ABOUT = 13
    const val GUIDE = 14
    const val PERMISSIONS = 15
    const val NEURAL_LAB = 16
    const val SCIENCE = 17
    const val ORBITAL_SYSTEMS = 18
    const val ENGINE_HUB = 20
    const val GNSS_HEALTH = 21

    val primaryDestinations: List<Int> = listOf(
        OVERVIEW,
        GNSS,
        FUSION,
        SESSIONS,
        ENGINE_HUB,
    )

    /**
     * Independent feature routes shown by the Science hub.
     *
     * Neural Lab remains a sibling of Orbital Systems and neither is nested
     * inside Fusion.
     */
    val scienceHubDestinations: List<Int> = listOf(
        ORBITAL_SYSTEMS,
        NEURAL_LAB,
    )

    fun selectedPrimaryIndex(section: Int): Int? = when (section) {
        OVERVIEW -> 0
        GNSS -> 1
        FUSION -> 2
        SESSIONS -> 3
        NEURAL_LAB, SCIENCE, ORBITAL_SYSTEMS, ENGINE_HUB -> 4
        else -> null
    }

    fun isMoreUtility(section: Int): Boolean =
        section == 3 || section in 5..11 || section in ABOUT..PERMISSIONS || section == GNSS_HEALTH

    fun backTarget(section: Int, moreOrigin: Int): Int? = when {
        section == GNSS_HEALTH -> OVERVIEW
        section == MORE -> moreOrigin
        isMoreUtility(section) -> MORE
        section == NEURAL_LAB || section == ORBITAL_SYSTEMS -> SCIENCE
        else -> null
    }
}

/**
 * Immutable, deterministic navigation policy for the More overflow route.
 *
 * [moreOrigin] is retained while navigating among More utilities and cleared
 * when returning to an ordinary or Science route. Direct entry into a More
 * utility records its invoking route as the saved More origin.
 */
data class AppNavigationState(
    val section: Int,
    val moreOrigin: Int? = null,
) {
    fun openMore(): AppNavigationState {
        val origin = when {
            section == AppSectionRegistry.MORE -> moreOrigin
            AppSectionRegistry.isMoreUtility(section) -> moreOrigin ?: section
            else -> section
        }
        return copy(section = AppSectionRegistry.MORE, moreOrigin = origin)
    }

    fun navigateTo(targetSection: Int): AppNavigationState {
        val targetIsMore = targetSection == AppSectionRegistry.MORE
        val targetIsUtility = AppSectionRegistry.isMoreUtility(targetSection)
        val nextMoreOrigin = when {
            targetIsMore -> moreOrigin
            targetIsUtility && (
                section == AppSectionRegistry.MORE ||
                    AppSectionRegistry.isMoreUtility(section)
            ) -> moreOrigin
            targetIsUtility -> section
            else -> null
        }
        return copy(section = targetSection, moreOrigin = nextMoreOrigin)
    }

    fun back(): AppNavigationState? {
        if (section == AppSectionRegistry.MORE && moreOrigin == null) return null

        val target = AppSectionRegistry.backTarget(
            section = section,
            moreOrigin = moreOrigin ?: -1,
        ) ?: return null

        return when {
            section == AppSectionRegistry.GNSS_HEALTH ->
                AppNavigationState(section = target)

            section == AppSectionRegistry.MORE ->
                AppNavigationState(section = target)

            AppSectionRegistry.isMoreUtility(section) ->
                copy(section = target)

            else ->
                AppNavigationState(section = target)
        }
    }
}
