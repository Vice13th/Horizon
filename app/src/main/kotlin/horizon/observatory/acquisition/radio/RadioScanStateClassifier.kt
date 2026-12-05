package horizon.observatory.acquisition.radio

import horizon.observatory.domain.model.EvidenceStatus

data class RadioScanAssessment(
    val state: String,
    val evidenceStatus: EvidenceStatus
)

/**
 * Pure classifier for Wi-Fi scan-result semantics.
 *
 * Android broadcasts on API 29+ are device-wide, so a result timestamp after a
 * local request is still not proof that the broadcast belongs to that request.
 */
object RadioScanStateClassifier {
    fun wifiRequestState(accepted: Boolean): String =
        if (accepted) "SCAN_REQUEST_ACCEPTED" else "REQUEST_REJECTED_OR_THROTTLED"

    fun assessWifiResults(
        resultsUpdated: Boolean,
        resultTimestampsNs: List<Long>,
        requestStartNs: Long?
    ): RadioScanAssessment {
        if (!resultsUpdated) {
            return RadioScanAssessment("SCAN_RESULTS_NOT_UPDATED", EvidenceStatus.STALE)
        }
        if (resultTimestampsNs.isEmpty()) {
            return RadioScanAssessment("EMPTY_RESULTS_UNATTRIBUTED", EvidenceStatus.UNVERIFIED)
        }
        val afterRequest = requestStartNs != null && resultTimestampsNs.any { it >= requestStartNs }
        return if (afterRequest) {
            RadioScanAssessment("RESULTS_AFTER_REQUEST_UNATTRIBUTED", EvidenceStatus.UNVERIFIED)
        } else {
            RadioScanAssessment("STALE_OR_CACHED", EvidenceStatus.STALE)
        }
    }

    fun assessBleResult(resultTimestampNs: Long?, scanStartNs: Long?): RadioScanAssessment {
        val isWithinWindow = resultTimestampNs != null && scanStartNs != null && resultTimestampNs >= scanStartNs
        return if (isWithinWindow) {
            RadioScanAssessment("WITHIN_SCAN_WINDOW", EvidenceStatus.OBSERVED)
        } else {
            RadioScanAssessment("TIMESTAMP_BEFORE_SCAN_START_OR_UNKNOWN", EvidenceStatus.UNVERIFIED)
        }
    }
}
