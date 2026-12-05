package horizon.observatory.acquisition.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioScanUiStateTest {
    private fun row(
        sequence: Long,
        type: String,
        payload: String,
        timestamp: Long = sequence * 1_000L
    ) = RadioScanObservation(
        sequenceNumber = sequence,
        type = type,
        rawPayloadJson = payload,
        timestampUtcMs = timestamp
    )

    @Test
    fun missingWifiPermissionDoesNotBlockBleAndIsNotReportedAsNotRequested() {
        val state = RadioScanUiState.fromObservations(
            observations = emptyList(),
            wifiPermissionGranted = false,
            blePermissionGranted = true
        )

        assertEquals("PERMISSION_REQUIRED", state.wifi.state)
        assertEquals("NOT_REQUESTED", state.ble.state)
        assertTrue(RadioScanPermissionPolicy.canStart(true, false, true))
        assertFalse(RadioScanPermissionPolicy.canStart(false, false, true))
    }

    @Test
    fun missingBlePermissionDoesNotBlockWifi() {
        val state = RadioScanUiState.fromObservations(
            observations = emptyList(),
            wifiPermissionGranted = true,
            blePermissionGranted = false
        )

        assertEquals("NOT_REQUESTED", state.wifi.state)
        assertEquals("PERMISSION_REQUIRED", state.ble.state)
        assertTrue(RadioScanPermissionPolicy.canStart(true, true, false))
    }

    @Test
    fun wifiStatusAndResultCountAreDerivedWithoutFusionSnapshot() {
        val rows = listOf(
            row(10, "WIFI_SCAN_EVENT", """{"event":"SCAN_REQUEST_ACCEPTED","scanState":"SCAN_REQUESTED","scanRequestId":"wifi-a"}"""),
            row(11, "WIFI_SCAN_RESULT", """{"scanRequestId":"wifi-a","rssiDbm":-55}"""),
            row(12, "WIFI_SCAN_RESULT", """{"scanRequestId":"wifi-a","rssiDbm":-61}"""),
            row(13, "WIFI_SCAN_EVENT", """{"event":"SCAN_RESULTS_RECEIVED","scanState":"RESULTS_AFTER_REQUEST_UNATTRIBUTED","scanRequestId":"wifi-a"}""")
        )

        val state = RadioScanUiState.fromObservations(rows, true, true)

        assertEquals("RESULTS_AFTER_REQUEST_UNATTRIBUTED", state.wifi.state)
        assertEquals(2, state.wifi.resultCount)
        assertEquals("wifi-a", state.wifi.requestId)
    }

    @Test
    fun newWifiRequestDoesNotCountResultsFromPriorRequest() {
        val rows = listOf(
            row(1, "WIFI_SCAN_EVENT", """{"event":"SCAN_REQUEST_ACCEPTED","scanState":"SCAN_REQUESTED","scanRequestId":"old"}"""),
            row(2, "WIFI_SCAN_RESULT", """{"scanRequestId":"old","rssiDbm":-55}"""),
            row(3, "WIFI_SCAN_EVENT", """{"event":"SCAN_REQUEST_ACCEPTED","scanState":"SCAN_REQUESTED","scanRequestId":"new"}""")
        )

        val state = RadioScanUiState.fromObservations(rows, true, true)

        assertEquals("SCAN_REQUESTED", state.wifi.state)
        assertEquals(0, state.wifi.resultCount)
        assertEquals("new", state.wifi.requestId)
    }

    @Test
    fun bleCompletionUsesRecordedResultCountAndCurrentRequest() {
        val rows = listOf(
            row(4, "BLE_SCAN_EVENT", """{"event":"BLE_SCAN_STARTED","scanState":"SCAN_REQUESTED","scanRequestId":"ble-a"}"""),
            row(5, "BLE_SCAN_RESULT", """{"scanRequestId":"ble-a","rssiDbm":-48}"""),
            row(6, "BLE_SCAN_EVENT", """{"event":"BLE_SCAN_WINDOW_COMPLETE","scanState":"SCAN_COMPLETED","scanRequestId":"ble-a","resultCount":1}""")
        )

        val state = RadioScanUiState.fromObservations(rows, true, true)

        assertEquals("SCAN_COMPLETED", state.ble.state)
        assertEquals(1, state.ble.resultCount)
        assertEquals("ble-a", state.ble.requestId)
    }

    @Test
    fun malformedEventPayloadDoesNotCrashOrInventAResult() {
        val state = RadioScanUiState.fromObservations(
            listOf(row(1, "BLE_SCAN_EVENT", "not-json")),
            true,
            true
        )

        assertEquals("UNKNOWN", state.ble.state)
        assertEquals(0, state.ble.resultCount)
    }

    @Test
    fun malformedLatestEventInvalidatesAnEarlierSuccessfulStatus() {
        val rows = listOf(
            row(1, "WIFI_SCAN_EVENT", """{"event":"SCAN_REQUEST_ACCEPTED","scanState":"SCAN_REQUESTED","scanRequestId":"wifi-a"}"""),
            row(2, "WIFI_SCAN_RESULT", """{"scanRequestId":"wifi-a","rssiDbm":-55}"""),
            row(3, "WIFI_SCAN_EVENT", "not-json")
        )

        val state = RadioScanUiState.fromObservations(rows, true, true)

        assertEquals("UNKNOWN", state.wifi.state)
        assertEquals(0, state.wifi.resultCount)
        assertEquals(null, state.wifi.requestId)
    }
}
