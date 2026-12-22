package horizon.observatory.acquisition.gnss

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssAntennaInfo
import android.location.GnssMeasurement
import android.location.GnssMeasurementsEvent
import android.location.GnssNavigationMessage
import android.location.GnssStatus
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.location.LocationManagerCompat
import androidx.core.content.ContextCompat
import horizon.observatory.acquisition.base.ObservationSource
import horizon.observatory.core.time.TimestampEngine
import horizon.observatory.domain.model.CapabilityState
import horizon.observatory.domain.model.EvidenceStatus
import horizon.observatory.domain.model.ObservationProvenance
import horizon.observatory.domain.model.ObservationType
import horizon.observatory.domain.model.RawObservation
import horizon.observatory.domain.model.SourceStatus
import horizon.observatory.domain.model.TimestampDomain
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.buffer
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.Executors

class GnssObservationSource(private val context: Context) : ObservationSource {
    private val locationManager = context.getSystemService(LocationManager::class.java)

    override val status: SourceStatus
        get() = when {
            locationManager == null -> SourceStatus.UNAVAILABLE
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED -> SourceStatus.PERMISSION_DENIED
            !runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) -> SourceStatus.UNAVAILABLE
            else -> SourceStatus.AVAILABLE
        }

    private val deliveryDiagnostics = GnssDeliveryDiagnostics()

    internal fun resetDeliveryDiagnosticsForSession() = deliveryDiagnostics.resetForSession()

    internal fun deliveryDiagnosticsSnapshot(): JSONObject = deliveryDiagnostics.snapshot()

    internal fun finalizeDeliveryDiagnostics(finalState: String = "FINALIZED") =
        deliveryDiagnostics.finalizeSession(finalState)

    internal fun recordCollectorReceipt(type: ObservationType) =
        deliveryDiagnostics.recordCollected(type)

    internal fun recordDurableEnqueue(type: ObservationType) =
        deliveryDiagnostics.recordEnqueued(type)

    @RequiresApi(Build.VERSION_CODES.R)
    private fun antennaObservation(info: GnssAntennaInfo, callbackElapsedNs: Long): RawObservation {
        val elapsed = callbackElapsedNs
        val pco = info.phaseCenterOffset.toString()
        val payload = JSONObject()
            .putFiniteNumber("carrierFrequencyMHz", info.carrierFrequencyMHz)
            .put("phaseCenterOffset", pco)
            .put("phaseCenterVariationCorrections", info.phaseCenterVariationCorrections?.toString() ?: JSONObject.NULL)
            .put("signalGainCorrections", info.signalGainCorrections?.toString() ?: JSONObject.NULL)
            .put("callbackElapsedRealtimeNanos", callbackElapsedNs)
            .put("sourceTimestampSource", "CALLBACK_RECEIPT_NO_RECEIVER_TIMESTAMP")
        return RawObservation(
            type = ObservationType.GNSS_ANTENNA_INFO,
            utcTimestampMs = TimestampEngine.elapsedNanosToUtcMillis(elapsed),
            monotonicTimestampNs = elapsed,
            provider = "GnssAntennaInfo",
            payloadJson = payload.toString(),
            technology = "GNSS",
            capabilityState = CapabilityState.AVAILABLE_NOW,
            evidenceStatus = EvidenceStatus.OBSERVED,
            provenance = ObservationProvenance.RAW_ACQUISITION,
            timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS
        )
    }

    override val observationFlow: Flow<RawObservation> = callbackFlow {
        val manager = locationManager ?: run { close(); return@callbackFlow }
        if (status != SourceStatus.AVAILABLE) { close(); return@callbackFlow }
        val callbackExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "horizon-gnss-observations").apply { isDaemon = true }
        }

        fun offer(observation: RawObservation) {
            // No suspension or unbounded overflow on Android's callback threads. A full channel
            // drops this row explicitly; diagnostics retain the distinction from a closed flow.
            recordGnssTrySend(deliveryDiagnostics, observation.type) { trySend(observation) }
        }

        val measurementCallback = object : GnssMeasurementsEvent.Callback() {
            override fun onGnssMeasurementsReceived(eventArgs: GnssMeasurementsEvent) {
                val callbackElapsedNs = android.os.SystemClock.elapsedRealtimeNanos()
                deliveryDiagnostics.onMeasurementsCallback(eventArgs.measurements.size, callbackElapsedNs)
                val receiverClock = eventArgs.clock
                // These GnssClock elapsed-realtime accessors were added in API 29.
                // Do not access them on API 26-28 or trust the receiver value when unavailable.
                val hasReceiverElapsedRealtime = Build.VERSION.SDK_INT >= 29 && receiverClock.hasElapsedRealtimeNanos()
                val receiverElapsedNs = if (hasReceiverElapsedRealtime) receiverClock.elapsedRealtimeNanos else 0L
                val eventTimestamp = selectGnssEventTimestamp(
                    apiLevel = Build.VERSION.SDK_INT,
                    hasReceiverElapsedRealtime = hasReceiverElapsedRealtime,
                    receiverElapsedRealtimeNanos = receiverElapsedNs,
                    callbackElapsedRealtimeNanos = callbackElapsedNs
                )
                val eventElapsedNs = eventTimestamp.elapsedRealtimeNanos
                // Receipt-time fallback is not receiver measurement time; persist the source on both row types.
                deliveryDiagnostics.onMeasurementSourceTimestamp(eventTimestamp.forDeliveryDiagnostics(), callbackElapsedNs)
                offer(eventArgs.toClockObservation(eventElapsedNs, eventTimestamp.source, callbackElapsedNs))
                eventArgs.measurements.forEach { measurement ->
                    offer(measurement.toRawObservation(eventElapsedNs, eventTimestamp.source, callbackElapsedNs))
                }
            }
        }
        val statusCallback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                val elapsed = android.os.SystemClock.elapsedRealtimeNanos()
                deliveryDiagnostics.onStatusCallback(elapsed)
                val satellites = JSONArray()
                for (i in 0 until status.satelliteCount) {
                    val row = JSONObject()
                        .put("svid", status.getSvid(i))
                        .put("constellationType", status.getConstellationType(i))
                        .putFiniteNumber("azimuthDegrees", status.getAzimuthDegrees(i).toDouble())
                        .putFiniteNumber("elevationDegrees", status.getElevationDegrees(i).toDouble())
                        .putFiniteNumber("cn0DbHz", status.getCn0DbHz(i).toDouble())
                        .put("usedInFix", status.usedInFix(i))
                        .put("hasAlmanacData", status.hasAlmanacData(i))
                        .put("hasEphemerisData", status.hasEphemerisData(i))
                    if (Build.VERSION.SDK_INT >= 26 && status.hasCarrierFrequencyHz(i)) {
                        row.putFiniteNumber("carrierFrequencyHz", status.getCarrierFrequencyHz(i).toDouble())
                    } else {
                        row.put("carrierFrequencyHz", JSONObject.NULL)
                    }
                    if (Build.VERSION.SDK_INT >= 30 && status.hasBasebandCn0DbHz(i)) {
                        row.putFiniteNumber("basebandCn0DbHz", status.getBasebandCn0DbHz(i).toDouble())
                    } else {
                        row.put("basebandCn0DbHz", JSONObject.NULL)
                    }
                    satellites.put(row)
                }
                val payload = JSONObject()
                    .put("satelliteCount", status.satelliteCount)
                    .put("satellites", satellites)
                    .put("callbackElapsedRealtimeNanos", elapsed)
                    .put("sourceTimestampSource", "CALLBACK_RECEIPT_NO_RECEIVER_TIMESTAMP")
                offer(RawObservation(
                    type = ObservationType.GNSS_STATUS,
                    utcTimestampMs = TimestampEngine.elapsedNanosToUtcMillis(elapsed),
                    monotonicTimestampNs = elapsed,
                    provider = "GnssStatus",
                    payloadJson = payload.toString(),
                    technology = "GNSS",
                    capabilityState = CapabilityState.AVAILABLE_NOW,
                    evidenceStatus = EvidenceStatus.MEASURED,
                    provenance = ObservationProvenance.RAW_ACQUISITION,
                    timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS
                ))
            }
        }
        val antennaListener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) object : GnssAntennaInfo.Listener {
            override fun onGnssAntennaInfoReceived(antennaInfos: MutableList<GnssAntennaInfo>) {
                val callbackElapsedNs = android.os.SystemClock.elapsedRealtimeNanos()
                deliveryDiagnostics.onAntennaCallback(antennaInfos.size, callbackElapsedNs)
                antennaInfos.forEach { info -> offer(antennaObservation(info, callbackElapsedNs)) }
            }
        } else null

        val navCallback = object : GnssNavigationMessage.Callback() {
            override fun onGnssNavigationMessageReceived(event: GnssNavigationMessage) {
                val elapsed = android.os.SystemClock.elapsedRealtimeNanos()
                deliveryDiagnostics.onNavigationCallback(elapsed)
                val payload = JSONObject()
                    .put("type", event.type)
                    .put("svid", event.svid)
                    .put("messageId", event.messageId)
                    .put("submessageId", event.submessageId)
                    .put("status", event.status)
                    .put("dataLength", event.data.size)
                    .put("dataBase64", Base64.getEncoder().encodeToString(event.data))
                    .put("callbackElapsedRealtimeNanos", elapsed)
                    .put("sourceTimestampSource", "CALLBACK_RECEIPT_NO_RECEIVER_TIMESTAMP")
                offer(RawObservation(
                    type = ObservationType.GNSS_NAVIGATION_MESSAGE,
                    utcTimestampMs = TimestampEngine.elapsedNanosToUtcMillis(elapsed),
                    monotonicTimestampNs = elapsed,
                    provider = "GnssNavigationMessage",
                    payloadJson = payload.toString(),
                    technology = "GNSS",
                    capabilityState = CapabilityState.AVAILABLE_NOW,
                    evidenceStatus = EvidenceStatus.MEASURED,
                    provenance = ObservationProvenance.RAW_ACQUISITION,
                    timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS
                ))
            }
        }

        val measurementRegistered = runCatching {
            if (Build.VERSION.SDK_INT >= 30) manager.registerGnssMeasurementsCallback(callbackExecutor, measurementCallback)
            else LocationManagerCompat.registerGnssMeasurementsCallback(manager, callbackExecutor, measurementCallback)
        }.getOrDefault(false)

        val statusRegistered = runCatching {
            manager.registerGnssStatusCallback(statusCallback, Handler(Looper.getMainLooper()))
        }.getOrDefault(false)

        val navRegistered = runCatching {
            if (Build.VERSION.SDK_INT >= 30) manager.registerGnssNavigationMessageCallback(callbackExecutor, navCallback)
            else manager.registerGnssNavigationMessageCallback(navCallback, Handler(Looper.getMainLooper()))
        }.getOrDefault(false)

        var antennaRegistered = false
        if (Build.VERSION.SDK_INT >= 30 && antennaListener != null) {
            antennaRegistered = runCatching { manager.registerAntennaInfoListener(callbackExecutor, antennaListener) }.getOrDefault(false)
            if (Build.VERSION.SDK_INT >= 31) {
                val initialAntennaInfos = runCatching { manager.getGnssAntennaInfos() }.getOrNull().orEmpty()
                deliveryDiagnostics.onInitialAntennaRows(initialAntennaInfos.size)
                initialAntennaInfos.forEach { offer(antennaObservation(it, android.os.SystemClock.elapsedRealtimeNanos())) }
            }
        }

        if (!measurementRegistered && !statusRegistered && !navRegistered) {
            close()
        }

        closeFlow = { close() }
        awaitClose {
            closeFlow = null
            runCatching {
                if (Build.VERSION.SDK_INT >= 30) manager.unregisterGnssMeasurementsCallback(measurementCallback)
                else if (Build.VERSION.SDK_INT >= 24) LocationManagerCompat.unregisterGnssMeasurementsCallback(manager, measurementCallback)
            }
            runCatching { manager.unregisterGnssStatusCallback(statusCallback) }
            runCatching {
                if (Build.VERSION.SDK_INT >= 30) manager.unregisterGnssNavigationMessageCallback(navCallback)
                else manager.unregisterGnssNavigationMessageCallback(navCallback)
            }
            if (Build.VERSION.SDK_INT >= 30 && antennaRegistered && antennaListener != null) {
                runCatching { manager.unregisterAntennaInfoListener(antennaListener) }
            }
            callbackExecutor.shutdownNow()
        }
    }.buffer(GNSS_CALLBACK_CAPACITY)

    override fun start() = Unit

    private var closeFlow: (() -> Unit)? = null

    override fun stop() {
        closeFlow?.invoke()
    }

    private fun GnssMeasurement.toRawObservation(eventElapsedNs: Long, eventTimestampSource: String, callbackElapsedNs: Long): RawObservation {
        val payload = JSONObject().apply {
            put("constellationType", constellationType)
            put("svid", svid)
            put("state", state)
            putFiniteNumber("cn0DbHz", cn0DbHz)
            put("receivedSvTimeNanos", receivedSvTimeNanos)
            put("receivedSvTimeUncertaintyNanos", receivedSvTimeUncertaintyNanos)
            putFiniteNumber("timeOffsetNanos", timeOffsetNanos)
            putFiniteNumber("pseudorangeRateMetersPerSecond", pseudorangeRateMetersPerSecond)
            putFiniteNumber("pseudorangeRateUncertaintyMetersPerSecond", pseudorangeRateUncertaintyMetersPerSecond)
            put("multipathIndicator", multipathIndicator)
            putFiniteNumber("carrierFrequencyHz", if (Build.VERSION.SDK_INT >= 26 && hasCarrierFrequencyHz()) carrierFrequencyHz.toDouble() else null)
            putFiniteNumber("accumulatedDeltaRangeMeters", accumulatedDeltaRangeMeters)
            putFiniteNumber("accumulatedDeltaRangeUncertaintyMeters", accumulatedDeltaRangeUncertaintyMeters)
            put("accumulatedDeltaRangeState", accumulatedDeltaRangeState)
            putFiniteNumber("automaticGainControlLevelDb", if (Build.VERSION.SDK_INT >= 26 && hasAutomaticGainControlLevelDb()) automaticGainControlLevelDb else null)
            if (Build.VERSION.SDK_INT >= 29 && hasCodeType()) put("codeType", codeType) else put("codeType", JSONObject.NULL)
            putFiniteNumber("carrierPhase", if (hasCarrierPhase()) carrierPhase else null)
            putFiniteNumber("carrierPhaseUncertainty", if (hasCarrierPhaseUncertainty()) carrierPhaseUncertainty else null)
            putFiniteNumber("fullInterSignalBiasNanos", if (Build.VERSION.SDK_INT >= 30 && hasFullInterSignalBiasNanos()) fullInterSignalBiasNanos else null)
            putFiniteNumber("fullInterSignalBiasUncertaintyNanos", if (Build.VERSION.SDK_INT >= 30 && hasFullInterSignalBiasUncertaintyNanos()) fullInterSignalBiasUncertaintyNanos else null)
            putFiniteNumber("satelliteInterSignalBiasNanos", if (Build.VERSION.SDK_INT >= 30 && hasSatelliteInterSignalBiasNanos()) satelliteInterSignalBiasNanos else null)
            putFiniteNumber("satelliteInterSignalBiasUncertaintyNanos", if (Build.VERSION.SDK_INT >= 30 && hasSatelliteInterSignalBiasUncertaintyNanos()) satelliteInterSignalBiasUncertaintyNanos else null)
            putFiniteNumber("basebandCn0DbHz", if (Build.VERSION.SDK_INT >= 30 && hasBasebandCn0DbHz()) basebandCn0DbHz else null)
            put("eventElapsedRealtimeNanos", eventElapsedNs)
            put("eventTimestampSource", eventTimestampSource)
            put("callbackElapsedRealtimeNanos", callbackElapsedNs)
        }
        return RawObservation(
            type = ObservationType.GNSS_RAW_MEASUREMENT,
            utcTimestampMs = TimestampEngine.elapsedNanosToUtcMillis(eventElapsedNs),
            monotonicTimestampNs = eventElapsedNs,
            provider = "GnssMeasurement",
            payloadJson = payload.toString(),
            technology = "GNSS",
            capabilityState = CapabilityState.AVAILABLE_NOW,
            evidenceStatus = EvidenceStatus.MEASURED,
            provenance = ObservationProvenance.RAW_ACQUISITION,
            timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS
        )
    }
}
