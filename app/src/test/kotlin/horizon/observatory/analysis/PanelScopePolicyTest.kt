package horizon.observatory.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelScopePolicyTest {
    @Test
    fun describe_reportsPopulationStatisticUnitsAndPerTypeWindowLimit() {
        val label = PanelScopePolicy.describe(
            population = "GNSS_RAW_MEASUREMENT C/N0",
            statistic = "ARITHMETIC MEAN",
            sampleCount = 118,
            sampleLimit = PanelScopePolicy.OVERVIEW_CN0_SAMPLE_LIMIT,
            windowCount = 512,
            windowLimit = PanelScopePolicy.OBSERVATION_WINDOW_LIMIT,
            unit = "dB-Hz",
            timeBasis = "newest sequence-ordered rows; elapsed duration varies"
        )

        assertEquals(
            "ARITHMETIC MEAN · n=118/120 GNSS_RAW_MEASUREMENT C/N0 · window=512 rows, max 512 per observation type · dB-Hz · newest sequence-ordered rows; elapsed duration varies",
            label
        )
    }

    @Test
    fun everyDeclaredPanelAndFusionLimitIsPositiveAndRegistered() {
        assertEquals(20, PanelScopePolicy.ALL_LIMITS.size)
        assertEquals(20, PanelScopePolicy.FUSION_OUTLIER_DETAIL_LIMIT)
        assertEquals(30, PanelScopePolicy.FUSION_FINDING_DETAIL_LIMIT)
        assertEquals(512, PanelScopePolicy.ALL_LIMITS["OBSERVATION_WINDOW_LIMIT"])
        assertEquals(160, PanelScopePolicy.ALL_LIMITS["GNSS_RAW_HISTORY_ROW_LIMIT"])
        assertEquals(160, PanelScopePolicy.ALL_LIMITS["GNSS_CLOCK_HISTORY_ROW_LIMIT"])
        assertEquals(80, PanelScopePolicy.ALL_LIMITS["AGC_HISTORY_PER_GROUP_LIMIT"])
        assertEquals(220, PanelScopePolicy.ALL_LIMITS["CNO_ELEVATION_PLOT_POINT_LIMIT"])
        assertEquals(100, PanelScopePolicy.ALL_LIMITS["CELLULAR_HISTORY_ROW_LIMIT"])
        assertEquals(50, PanelScopePolicy.ALL_LIMITS["SENSOR_DETAIL_ROW_LIMIT"])
        assertEquals(200, PanelScopePolicy.ALL_LIMITS["LOG_HISTORY_ROW_LIMIT"])
        assertTrue(PanelScopePolicy.ALL_LIMITS.values.all { it > 0 })
    }

    @Test
    fun describe_reportsCountsOverDisplayCapsWithoutCrashingOrHidingThem() {
        val label = PanelScopePolicy.describe(
            population = "GNSS_RAW_MEASUREMENT C/N0",
            statistic = "ARITHMETIC MEAN",
            sampleCount = 125,
            sampleLimit = 120,
            windowCount = 600,
            windowLimit = 512,
            unit = "dB-Hz",
            timeBasis = "newest sequence-ordered rows"
        )

        assertTrue(label.contains("n=125/120"))
        assertTrue(label.contains("SAMPLE CAP EXCEEDED"))
        assertTrue(label.contains("window=600 rows, max 512 per observation type"))
        assertFalse(label.contains("WINDOW CAP EXCEEDED"))
    }

    @Test
    fun describe_surfacesInvalidCountsLimitsAndLabelsWithoutCrashing() {
        val label = PanelScopePolicy.describe(
            population = " ",
            statistic = "",
            sampleCount = -1,
            sampleLimit = 0,
            windowCount = -2,
            windowLimit = 0,
            unit = "",
            timeBasis = " "
        )

        assertTrue(label.contains("UNKNOWN POPULATION"))
        assertTrue(label.contains("UNSPECIFIED STATISTIC"))
        assertTrue(label.contains("INVALID SAMPLE COUNT"))
        assertTrue(label.contains("INVALID SAMPLE LIMIT"))
        assertTrue(label.contains("INVALID WINDOW COUNT"))
        assertTrue(label.contains("INVALID PER-TYPE WINDOW LIMIT"))
        assertTrue(label.contains("UNIT UNAVAILABLE"))
        assertTrue(label.contains("TIME BASIS UNAVAILABLE"))
    }

    @Test
    fun sharedLimitsMatchTheDocumentedPanelContracts() {
        assertEquals(512, PanelScopePolicy.OBSERVATION_WINDOW_LIMIT)
        assertEquals(120, PanelScopePolicy.OVERVIEW_CN0_SAMPLE_LIMIT)
        assertEquals(120, PanelScopePolicy.CELLULAR_RSRP_SAMPLE_LIMIT)
        assertEquals(160, PanelScopePolicy.GNSS_RAW_HISTORY_ROW_LIMIT)
        assertEquals(160, PanelScopePolicy.GNSS_CLOCK_HISTORY_ROW_LIMIT)
        assertEquals(160, PanelScopePolicy.AGC_SELECTED_SAMPLE_LIMIT)
        assertEquals(80, PanelScopePolicy.AGC_HISTORY_PER_GROUP_LIMIT)
        assertEquals(220, PanelScopePolicy.CNO_ELEVATION_PLOT_POINT_LIMIT)
        assertEquals(40, PanelScopePolicy.NAVIGATION_MESSAGE_HISTORY_ROW_LIMIT)
    }
}
