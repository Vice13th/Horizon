package horizon.observatory.acquisition.bluetooth

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import horizon.observatory.acquisition.base.ObservationSource
import horizon.observatory.acquisition.radio.RadioScanStateClassifier
import horizon.observatory.core.time.TimestampEngine
import horizon.observatory.domain.model.CapabilityState
import horizon.observatory.domain.model.EvidenceStatus
import horizon.observatory.domain.model.ObservationProvenance
import horizon.observatory.domain.model.ObservationType
import horizon.observatory.domain.model.RawObservation
import horizon.observatory.domain.model.SourceStatus
import horizon.observatory.domain.model.TimestampDomain
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import org.json.JSONObject
import java.util.UUID

/**
 * Explicit, bounded BLE discovery. It records signal strength and payload length
 * only; addresses, device names, service UUIDs and manufacturer payload bytes are
 * intentionally not collected.
 */
class BleScanObservationSource(private val context: Context) : ObservationSource {
    private val bluetoothManager = context.applicationContext.getSystemService(BluetoothManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var channel = Channel<RawObservation>(Channel.UNLIMITED)
    private var scanner: BluetoothLeScanner? = null
    private var callback: ScanCallback? = null
    private var timeout: Runnable? = null
    private var running = false
    private var scanStartNs: Long? = null
    private var scanRequestId: String? = null
    private var resultCount = 0

    override val observationFlow: Flow<RawObservation>
        get() = channel.receiveAsFlow()

    override val status: SourceStatus
        get() = when {
            !hasScanPermission() -> SourceStatus.PERMISSION_DENIED
            runCatching { bluetoothManager?.adapter }.getOrNull() == null -> SourceStatus.UNAVAILABLE
            else -> SourceStatus.AVAILABLE
        }

    override fun start() {
        if (running) return
        channel = Channel(Channel.UNLIMITED)
        running = true
        resultCount = 0
        scanStartNs = SystemClock.elapsedRealtimeNanos()
        scanRequestId = UUID.randomUUID().toString()

        // Android 12+ requires BLUETOOTH_CONNECT to obtain BluetoothManager.adapter.
        // Check runtime permissions before touching adapter APIs so status/start never leak SecurityException.
        if (!hasScanPermission()) {
            emitEvent("PERMISSION_DENIED", "PERMISSION_DENIED")
            finish(stopPlatformScan = false)
            return
        }
        val adapter = try {
            bluetoothManager?.adapter
        } catch (_: SecurityException) {
            null
        }
        if (adapter == null) {
            emitEvent("BLUETOOTH_ADAPTER_UNAVAILABLE_OR_PERMISSION_DENIED", "UNAVAILABLE")
            finish(stopPlatformScan = false)
            return
        }
        // Avoid reading adapter state: on Android 12+ isEnabled() needs BLUETOOTH_CONNECT.
        // Scanning is intentionally limited to BLUETOOTH_SCAN; a null scanner is reported as unavailable.
        val activeScanner = try {
            adapter.bluetoothLeScanner
        } catch (security: SecurityException) {
            emitEvent("SCANNER_ACCESS_DENIED", "PERMISSION_DENIED")
            finish(stopPlatformScan = false)
            return
        }
        if (activeScanner == null) {
            emitEvent("BLE_SCANNER_UNAVAILABLE", "UNAVAILABLE")
            finish(stopPlatformScan = false)
            return
        }
        scanner = activeScanner

        val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (!running) return
                recordResult(callbackType, result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                if (!running) return
                results.forEach { recordResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
            }

            override fun onScanFailed(errorCode: Int) {
                if (!running) return
                emitEvent("BLE_SCAN_FAILED", "FAILED", mapOf("scanErrorCode" to errorCode))
                finish(stopPlatformScan = false)
            }
        }
        callback = scanCallback
        try {
            activeScanner.startScan(
                null,
                ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                    .build(),
                scanCallback
            )
        } catch (security: SecurityException) {
            emitEvent("SCAN_PERMISSION_REVOKED", "PERMISSION_DENIED")
            finish(stopPlatformScan = false)
            return
        } catch (failure: RuntimeException) {
            emitEvent("BLE_SCAN_START_FAILED", "FAILED", mapOf("errorType" to failure.javaClass.simpleName))
            finish(stopPlatformScan = false)
            return
        }

        timeout = Runnable {
            if (running) {
                if (resultCount == 0) emitEvent("VALID_EMPTY_RESULT", "VALID_EMPTY_RESULT")
                emitEvent("BLE_SCAN_WINDOW_COMPLETE", "SCAN_COMPLETED", mapOf("resultCount" to resultCount))
                finish(stopPlatformScan = true)
            }
        }.also { handler.postDelayed(it, SCAN_WINDOW_MS) }
        emitEvent("BLE_SCAN_STARTED", "SCAN_REQUESTED", mapOf("windowMs" to SCAN_WINDOW_MS))
    }

    override fun stop() {
        if (!running) return
        emitEvent("BLE_SCAN_STOPPED_BY_USER", "STOPPED", mapOf("resultCount" to resultCount))
        finish(stopPlatformScan = true)
    }

    private fun recordResult(callbackType: Int, result: ScanResult) {
        val resultTimestampNs = runCatching { result.timestampNanos.takeIf { it > 0L } }.getOrNull()
        val assessment = RadioScanStateClassifier.assessBleResult(resultTimestampNs, scanStartNs)
        val payloadLength = runCatching { result.scanRecord?.bytes?.size }.getOrNull()
        emit(
            type = ObservationType.BLE_SCAN_RESULT,
            evidenceStatus = assessment.evidenceStatus,
            payload = JSONObject()
                .put("scanRequestId", scanRequestId)
                .put("scanState", assessment.state)
                .put("callbackType", callbackType)
                .put("resultTimestampNs", resultTimestampNs ?: JSONObject.NULL)
                .put("rssiDbm", result.rssi)
                .put("advertisementDataLength", payloadLength ?: JSONObject.NULL)
                .put("identityFieldsCollected", false)
                .toString(),
            measurementTimestampNs = resultTimestampNs
        )
        resultCount += 1
    }

    private fun hasScanPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun emitEvent(event: String, state: String, extra: Map<String, Any?> = emptyMap()) {
        val json = JSONObject()
            .put("event", event)
            .put("scanRequestId", scanRequestId)
            .put("scanState", state)
            .put("scanStartNs", scanStartNs ?: JSONObject.NULL)
            .put("scanWindowMs", SCAN_WINDOW_MS)
        extra.forEach { (key, value) -> json.put(key, value ?: JSONObject.NULL) }
        emit(ObservationType.BLE_SCAN_EVENT, eventEvidence(state), json.toString())
    }

    private fun eventEvidence(state: String): EvidenceStatus = when (state) {
        "PERMISSION_DENIED" -> EvidenceStatus.PERMISSION_DENIED
        "FAILED" -> EvidenceStatus.FAILED
        "UNAVAILABLE", "SOURCE_DISABLED" -> EvidenceStatus.UNAVAILABLE
        "TIMESTAMP_BEFORE_SCAN_START_OR_UNKNOWN" -> EvidenceStatus.UNVERIFIED
        else -> EvidenceStatus.OBSERVED
    }

    private fun emit(
        type: ObservationType,
        evidenceStatus: EvidenceStatus,
        payload: String,
        measurementTimestampNs: Long? = SystemClock.elapsedRealtimeNanos()
    ) {
        channel.trySend(
            RawObservation(
                type = type,
                utcTimestampMs = measurementTimestampNs?.let { TimestampEngine.elapsedNanosToUtcMillis(it) }
                    ?: System.currentTimeMillis(),
                monotonicTimestampNs = measurementTimestampNs,
                provider = "BleScanObservationSource",
                payloadJson = payload,
                technology = "BLE",
                capabilityState = when (evidenceStatus) {
                    EvidenceStatus.PERMISSION_DENIED -> CapabilityState.PERMISSION_DENIED
                    EvidenceStatus.STALE, EvidenceStatus.FAILED, EvidenceStatus.UNAVAILABLE -> CapabilityState.UNAVAILABLE
                    EvidenceStatus.UNVERIFIED -> CapabilityState.UNVERIFIED
                    else -> CapabilityState.AVAILABLE_NOW
                },
                evidenceStatus = evidenceStatus,
                provenance = ObservationProvenance.RAW_ACQUISITION,
                timestampDomain = if (measurementTimestampNs == null) TimestampDomain.UNKNOWN
                    else TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS
            )
        )
    }

    private fun finish(stopPlatformScan: Boolean) {
        if (!running) return
        running = false
        timeout?.let(handler::removeCallbacks)
        timeout = null
        if (stopPlatformScan) {
            val activeScanner = scanner
            val activeCallback = callback
            if (activeScanner != null && activeCallback != null) {
                try {
                    activeScanner.stopScan(activeCallback)
                } catch (_: SecurityException) {
                    // Permission may have been revoked while the scan was active.
                }
            }
        }
        callback = null
        scanner = null
        channel.close()
    }

    companion object {
        const val SCAN_WINDOW_MS = 10_000L
    }
}
