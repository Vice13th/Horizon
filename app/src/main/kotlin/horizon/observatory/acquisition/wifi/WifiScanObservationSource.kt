package horizon.observatory.acquisition.wifi

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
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
 * One-shot Wi-Fi scan adapter. It is never started by normal session startup.
 * Result records omit SSID/BSSID and cannot claim that a platform broadcast
 * belongs exclusively to this app's scan request.
 */
class WifiScanObservationSource(private val context: Context) : ObservationSource {
    private val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var channel = Channel<RawObservation>(Channel.UNLIMITED)
    private var receiver: BroadcastReceiver? = null
    private var timeout: Runnable? = null
    private var running = false
    private var requestId: String? = null
    private var requestStartNs: Long? = null

    override val observationFlow: Flow<RawObservation>
        get() = channel.receiveAsFlow()

    override val status: SourceStatus
        get() = when {
            wifiManager == null -> SourceStatus.UNAVAILABLE
            !hasRequiredPermissions() -> SourceStatus.PERMISSION_DENIED
            else -> SourceStatus.AVAILABLE
        }

    override fun start() {
        if (running) return
        channel = Channel(Channel.UNLIMITED)
        running = true
        requestId = UUID.randomUUID().toString()
        requestStartNs = SystemClock.elapsedRealtimeNanos()

        val manager = wifiManager
        if (manager == null) {
            emitEvent("SOURCE_UNAVAILABLE", "UNAVAILABLE")
            finish()
            return
        }
        if (!hasRequiredPermissions()) {
            emitEvent("PERMISSION_DENIED", "PERMISSION_DENIED")
            finish()
            return
        }
        if (!locationServicesEnabled()) {
            emitEvent("LOCATION_SERVICES_DISABLED", "SOURCE_DISABLED")
            finish()
            return
        }
        if (!manager.isWifiEnabled) {
            emitEvent("WIFI_DISABLED", "SOURCE_DISABLED")
            finish()
            return
        }

        val scanReceiver = object : BroadcastReceiver() {
            override fun onReceive(receiveContext: Context?, intent: Intent?) {
                if (intent?.action != WifiManager.SCAN_RESULTS_AVAILABLE_ACTION || !running) return
                val updated = intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)
                if (!updated) {
                    val assessment = RadioScanStateClassifier.assessWifiResults(false, emptyList(), requestStartNs)
                    emitEvent(assessment.state, assessment.state, mapOf("resultsUpdated" to false))
                    finish()
                    return
                }
                try {
                    val results = manager.scanResults.orEmpty()
                    val nowNs = SystemClock.elapsedRealtimeNanos()
                    val startedNs = requestStartNs
                    val batchAssessment = RadioScanStateClassifier.assessWifiResults(
                        resultsUpdated = true,
                        resultTimestampsNs = results.mapNotNull { item -> item.timestamp.takeIf { it > 0L }?.times(1_000L) },
                        requestStartNs = startedNs
                    )
                    results.forEach { result ->
                        val resultTimestampNs = result.timestamp.takeIf { it > 0L }?.times(1_000L)
                        val ageMs = resultTimestampNs?.let { (nowNs - it).coerceAtLeast(0L) / 1_000_000L }
                        val resultAssessment = RadioScanStateClassifier.assessWifiResults(
                            resultsUpdated = true,
                            resultTimestampsNs = listOfNotNull(resultTimestampNs),
                            requestStartNs = startedNs
                        )
                        emit(
                            type = ObservationType.WIFI_SCAN_RESULT,
                            evidenceStatus = resultAssessment.evidenceStatus,
                            payload = JSONObject()
                                .put("scanRequestId", requestId)
                                .put("scanState", resultAssessment.state)
                                .put("requestAttribution", "UNVERIFIED_PLATFORM_BROADCAST")
                                .put("resultTimestampNs", resultTimestampNs ?: JSONObject.NULL)
                                .put("resultAgeMs", ageMs ?: JSONObject.NULL)
                                .put("rssiDbm", result.level)
                                .put("frequencyMhz", result.frequency)
                                .toString(),
                            measurementTimestampNs = resultTimestampNs
                        )
                    }
                    emitEvent(
                        if (results.isEmpty()) "SCAN_RESULTS_BROADCAST_EMPTY" else "SCAN_RESULTS_RECEIVED",
                        batchAssessment.state,
                        mapOf("resultCount" to results.size, "resultsUpdated" to true)
                    )
                } catch (security: SecurityException) {
                    emitEvent("PERMISSION_REVOKED_DURING_SCAN", "PERMISSION_DENIED")
                } catch (failure: RuntimeException) {
                    emitEvent("SCAN_RESULT_READ_FAILED", "FAILED", mapOf("errorType" to failure.javaClass.simpleName))
                } finally {
                    finish()
                }
            }
        }
        receiver = scanReceiver
        try {
            ContextCompat.registerReceiver(
                context.applicationContext,
                scanReceiver,
                IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
                // This callback is delivered by the Android Wi-Fi service. Android's dynamic
                // receiver guidance requires EXPORTED for system/privileged-app broadcasts.
                // We accept only the expected action while this bounded request is active and
                // mark result attribution as unverified because Android 10+ broadcasts are device-wide.
                ContextCompat.RECEIVER_EXPORTED
            )
        } catch (security: SecurityException) {
            receiver = null
            emitEvent("RECEIVER_REGISTRATION_DENIED", "PERMISSION_DENIED")
            finish()
            return
        }

        val accepted = try {
            manager.startScan()
        } catch (security: SecurityException) {
            emitEvent("SCAN_REQUEST_PERMISSION_DENIED", "PERMISSION_DENIED")
            finish()
            return
        } catch (failure: RuntimeException) {
            emitEvent("SCAN_REQUEST_FAILED", "FAILED", mapOf("errorType" to failure.javaClass.simpleName))
            finish()
            return
        }
        if (!accepted) {
            val rejectedState = RadioScanStateClassifier.wifiRequestState(accepted = false)
            emitEvent(rejectedState, rejectedState)
            finish()
            return
        }

        timeout = Runnable {
            if (running) {
                emitEvent("SCAN_REQUEST_TIMEOUT", "FAILED")
                finish()
            }
        }.also { handler.postDelayed(it, SCAN_TIMEOUT_MS) }
        emitEvent(RadioScanStateClassifier.wifiRequestState(accepted = true), "SCAN_REQUESTED")
    }

    override fun stop() {
        if (!running) return
        emitEvent("SCAN_STOPPED_BY_USER", "STOPPED")
        finish()
    }

    private fun hasRequiredPermissions(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val wifiState = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_WIFI_STATE) == PackageManager.PERMISSION_GRANTED
        val changeWifi = ContextCompat.checkSelfPermission(context, Manifest.permission.CHANGE_WIFI_STATE) == PackageManager.PERMISSION_GRANTED
        return fine && wifiState && changeWifi
    }

    private fun locationServicesEnabled(): Boolean = runCatching {
        val manager = context.getSystemService(LocationManager::class.java) ?: return false
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) manager.isLocationEnabled
        else manager.isProviderEnabled(LocationManager.GPS_PROVIDER) || manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }.getOrDefault(false)

    private fun emitEvent(event: String, state: String, extra: Map<String, Any?> = emptyMap()) {
        val json = JSONObject()
            .put("event", event)
            .put("scanState", state)
            .put("scanRequestId", requestId)
            .put("requestStartNs", requestStartNs ?: JSONObject.NULL)
            .put("requestAttribution", "UNVERIFIED_PLATFORM_BROADCAST")
        extra.forEach { (key, value) -> json.put(key, value ?: JSONObject.NULL) }
        emit(ObservationType.WIFI_SCAN_EVENT, eventEvidence(state), json.toString())
    }

    private fun eventEvidence(state: String): EvidenceStatus = when (state) {
        "PERMISSION_DENIED" -> EvidenceStatus.PERMISSION_DENIED
        "FAILED", "THROTTLED_OR_FAILED", "REQUEST_REJECTED_OR_THROTTLED" -> EvidenceStatus.FAILED
        "STALE_RESULT", "SCAN_RESULTS_NOT_UPDATED", "STALE_OR_CACHED" -> EvidenceStatus.STALE
        "EMPTY_RESULTS_UNATTRIBUTED", "RESULTS_AFTER_REQUEST_UNATTRIBUTED" -> EvidenceStatus.UNVERIFIED
        "UNAVAILABLE", "SOURCE_DISABLED" -> EvidenceStatus.UNAVAILABLE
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
                provider = "WifiScanObservationSource",
                payloadJson = payload,
                technology = "WIFI",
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

    private fun finish() {
        if (!running) return
        running = false
        timeout?.let(handler::removeCallbacks)
        timeout = null
        receiver?.let { runCatching { context.applicationContext.unregisterReceiver(it) } }
        receiver = null
        channel.close()
    }

    companion object {
        const val SCAN_TIMEOUT_MS = 12_000L
    }
}
