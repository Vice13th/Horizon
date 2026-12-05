package horizon.observatory.acquisition.radio

import horizon.observatory.domain.model.EvidenceStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class RadioScanStateClassifierTest {
    @Test
    fun rejectedWifiRequestIsNotReportedAsSuccessfulScan() {
        assertEquals("REQUEST_REJECTED_OR_THROTTLED", RadioScanStateClassifier.wifiRequestState(accepted = false))
    }

    @Test
    fun failedBroadcastIsStaleAndDoesNotBecomeAValidEmptyScan() {
        val result = RadioScanStateClassifier.assessWifiResults(
            resultsUpdated = false,
            resultTimestampsNs = emptyList(),
            requestStartNs = 100L
        )
        assertEquals("SCAN_RESULTS_NOT_UPDATED", result.state)
        assertEquals(EvidenceStatus.STALE, result.evidenceStatus)
    }

    @Test
    fun emptyUpdatedBroadcastIsUnattributedRatherThanClaimedAsOurEmptyScan() {
        val result = RadioScanStateClassifier.assessWifiResults(
            resultsUpdated = true,
            resultTimestampsNs = emptyList(),
            requestStartNs = 100L
        )
        assertEquals("EMPTY_RESULTS_UNATTRIBUTED", result.state)
        assertEquals(EvidenceStatus.UNVERIFIED, result.evidenceStatus)
    }

    @Test
    fun resultTimestampBeforeRequestIsExplicitlyStaleOrCached() {
        val result = RadioScanStateClassifier.assessWifiResults(
            resultsUpdated = true,
            resultTimestampsNs = listOf(90L),
            requestStartNs = 100L
        )
        assertEquals("STALE_OR_CACHED", result.state)
        assertEquals(EvidenceStatus.STALE, result.evidenceStatus)
    }

    @Test
    fun resultTimestampAfterRequestStillDoesNotClaimRequestAttribution() {
        val result = RadioScanStateClassifier.assessWifiResults(
            resultsUpdated = true,
            resultTimestampsNs = listOf(101L),
            requestStartNs = 100L
        )
        assertEquals("RESULTS_AFTER_REQUEST_UNATTRIBUTED", result.state)
        assertEquals(EvidenceStatus.UNVERIFIED, result.evidenceStatus)
    }

    @Test
    fun bleResultInsideBoundedWindowIsObserved() {
        val result = RadioScanStateClassifier.assessBleResult(resultTimestampNs = 101L, scanStartNs = 100L)
        assertEquals("WITHIN_SCAN_WINDOW", result.state)
        assertEquals(EvidenceStatus.OBSERVED, result.evidenceStatus)
    }

    @Test
    fun bleResultWithUnknownOrPreWindowTimestampAbstains() {
        val unknown = RadioScanStateClassifier.assessBleResult(resultTimestampNs = null, scanStartNs = 100L)
        val before = RadioScanStateClassifier.assessBleResult(resultTimestampNs = 90L, scanStartNs = 100L)
        assertEquals("TIMESTAMP_BEFORE_SCAN_START_OR_UNKNOWN", unknown.state)
        assertEquals(EvidenceStatus.UNVERIFIED, unknown.evidenceStatus)
        assertEquals("TIMESTAMP_BEFORE_SCAN_START_OR_UNKNOWN", before.state)
        assertEquals(EvidenceStatus.UNVERIFIED, before.evidenceStatus)
    }
}
