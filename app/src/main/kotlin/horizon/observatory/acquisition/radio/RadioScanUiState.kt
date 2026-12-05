package horizon.observatory.acquisition.radio

import org.json.JSONObject

/**
 * Minimal persisted observation projection used by the radio controls.
 *
 * It deliberately does not depend on Fusion output: acquisition state must
 * remain visible when the optional analysis engine is disabled or refreshing.
 */
data class RadioScanObservation(
    val sequenceNumber: Long,
    val type: String,
    val rawPayloadJson: String,
    val timestampUtcMs: Long
)

data class RadioSourceUiStatus(
    val state: String,
    val resultCount: Int,
    val requestId: String?,
    val lastEventTimestampUtcMs: Long?,
    val permissionGranted: Boolean
)

data class RadioScanUiState(
    val wifi: RadioSourceUiStatus,
    val ble: RadioSourceUiStatus
) {
    companion object {
        fun fromObservations(
            observations: List<RadioScanObservation>,
            wifiPermissionGranted: Boolean,
            blePermissionGranted: Boolean
        ): RadioScanUiState = RadioScanUiState(
            wifi = projectSource(
                observations = observations,
                eventType = "WIFI_SCAN_EVENT",
                resultType = "WIFI_SCAN_RESULT",
                permissionGranted = wifiPermissionGranted
            ),
            ble = projectSource(
                observations = observations,
                eventType = "BLE_SCAN_EVENT",
                resultType = "BLE_SCAN_RESULT",
                permissionGranted = blePermissionGranted
            )
        )

        private fun projectSource(
            observations: List<RadioScanObservation>,
            eventType: String,
            resultType: String,
            permissionGranted: Boolean
        ): RadioSourceUiStatus {
            if (!permissionGranted) {
                return RadioSourceUiStatus(
                    state = "PERMISSION_REQUIRED",
                    resultCount = 0,
                    requestId = null,
                    lastEventTimestampUtcMs = null,
                    permissionGranted = false
                )
            }

            val sourceRows = observations
                .asSequence()
                .filter { it.type == eventType || it.type == resultType }
                .sortedBy { it.sequenceNumber }
                .toList()

            if (sourceRows.isEmpty()) {
                return RadioSourceUiStatus(
                    state = "NOT_REQUESTED",
                    resultCount = 0,
                    requestId = null,
                    lastEventTimestampUtcMs = null,
                    permissionGranted = true
                )
            }

            var latestRequestId: String? = null
            var latestState: String? = null
            var latestEventTimestamp: Long? = null

            sourceRows.asSequence()
                .filter { it.type == eventType }
                .forEach { row ->
                    val parsed = runCatching { JSONObject(row.rawPayloadJson) }.getOrNull()
                    if (parsed == null) {
                        // A malformed latest event invalidates the displayed status; never retain
                        // an older "successful" state or attribute results to an unknown request.
                        latestRequestId = null
                        latestState = "UNKNOWN"
                        latestEventTimestamp = row.timestampUtcMs
                    } else {
                        latestRequestId = parsed.optString("scanRequestId")
                            .takeIf { it.isNotBlank() && it != "null" }
                        latestState = parsed.optString("scanState")
                            .takeIf { it.isNotBlank() && it != "null" }
                        latestEventTimestamp = row.timestampUtcMs
                    }
                }

            val count = if (latestRequestId == null) {
                0
            } else {
                sourceRows.count { row ->
                    if (row.type != resultType) return@count false
                    val parsed = runCatching { JSONObject(row.rawPayloadJson) }.getOrNull()
                        ?: return@count false
                    parsed.optString("scanRequestId") == latestRequestId
                }
            }

            val state = latestState ?: "UNKNOWN"

            return RadioSourceUiStatus(
                state = state,
                resultCount = count,
                requestId = latestRequestId,
                lastEventTimestampUtcMs = latestEventTimestamp,
                permissionGranted = true
            )
        }
    }
}

/** One radio may run when the other radio's optional permission is denied. */
object RadioScanPermissionPolicy {
    fun canStart(
        sessionActive: Boolean,
        wifiPermissionGranted: Boolean,
        blePermissionGranted: Boolean
    ): Boolean = sessionActive && (wifiPermissionGranted || blePermissionGranted)
}
