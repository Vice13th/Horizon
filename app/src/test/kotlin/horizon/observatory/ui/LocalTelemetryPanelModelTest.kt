package horizon.observatory.ui

import horizon.observatory.storage.entity.ObservationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalTelemetryPanelModelTest {
    @Test
    fun sensorsAreGroupedSortedAndKeepUnavailableFieldsExplicit() {
        val summary = LocalTelemetryPanelModel.sensors(
            listOf(
                row(1, source = "SENSOR", type = "SENSOR_GYRO", payload = """{"values":[0.1,0.2,0.3]}""", monotonicNs = 9_000_000_000),
                row(2, source = "SENSOR", type = "SENSOR_ACCEL", payload = """{"values":[1,2,3]}""", monotonicNs = 9_500_000_000),
                row(3, source = "SENSOR", type = "SENSOR_GYRO", payload = """{"accuracy":-1}""")
            ),
            nowMonotonicNs = 10_000_000_000,
            rowLimit = 10
        )

        assertEquals(3, summary.samplesInWindow)
        assertEquals(2, summary.representedTypes)
        assertEquals(listOf("ACCELEROMETER", "GYROSCOPE"), summary.types.map { it.type })
        assertEquals("[1.000, 2.000, 3.000]", summary.types.first().latestValues)
        assertEquals("UNAVAILABLE", summary.types.last().latestValues)
        assertEquals("UNAVAILABLE", summary.types.last().age)
    }

    @Test
    fun cellularPanelUsesRecordedFieldsAndDoesNotInventMeasurements() {
        val summary = LocalTelemetryPanelModel.cellular(
            listOf(
                row(1, type = "CELLULAR_INFO", technology = "LTE",
                    payload = """{"registered":true,"acquisitionTrigger":"CALLBACK","freshness":"TIMESTAMPED_CELL_INFO","sourceAgeMs":850,"rsrp":-96,"rsrq":-12}"""),
                row(2, type = "CELLULAR_INFO", technology = "LTE",
                    payload = """{"registered":true,"acquisitionTrigger":"CALLBACK","freshness":"TIMESTAMPED_CELL_INFO","sourceAgeMs":900,"rsrp":-94}""")
            ),
            rowLimit = 10
        )

        assertEquals(2, summary.rowsInWindow)
        assertEquals(2, summary.servingRows)
        assertEquals("900 ms", summary.sourceAge)
        assertEquals("-94.0", summary.rsrp)
        assertEquals("UNAVAILABLE", summary.rsrq)
        assertEquals("UNAVAILABLE", summary.sinr)
    }

    @Test
    fun timelineCoverageAndOrderingAreBoundedToRequestedWindow() {
        val rows = (1L..4L).map { sequence ->
            row(
                sequence,
                type = if (sequence % 2 == 0L) "GNSS_RAW_MEASUREMENT" else "SENSOR_ACCEL",
                technology = if (sequence % 2 == 0L) "GNSS" else "SENSOR",
                monotonicNs = sequence * 1_000_000_000
            )
        }

        val summary = LocalTelemetryPanelModel.timeline(rows, rowLimit = 2, nowMonotonicNs = 5_000_000_000)

        assertEquals(2, summary.displayedRows)
        assertEquals(2, summary.monotonicTimestampCoverage)
        assertEquals("1.00 s", summary.latestTimestampAge)
        assertEquals(listOf("GNSS" to 1, "SENSOR" to 1), summary.technologies)
        assertTrue(summary.observationTypes.all { it.second == 1 })
    }

    private fun row(
        sequence: Long,
        source: String = "UNKNOWN",
        type: String = "OTHER",
        technology: String = "UNKNOWN",
        payload: String = "{}",
        monotonicNs: Long? = null
    ) = ObservationEntity(
        sessionId = "test",
        sequenceNumber = sequence,
        timestampUtcMs = sequence * 1_000,
        monotonicTimestampNs = monotonicNs,
        source = source,
        technology = technology,
        type = type,
        provider = "test",
        rawPayloadJson = payload
    )
}
