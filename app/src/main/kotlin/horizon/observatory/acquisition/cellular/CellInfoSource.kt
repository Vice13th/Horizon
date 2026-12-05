package horizon.observatory.acquisition.cellular

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellIdentityNr
import android.telephony.CellSignalStrengthNr
import android.telephony.CellInfoTdscdma
import android.telephony.CellInfoWcdma
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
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
import org.json.JSONObject
import java.util.concurrent.Executors

class CellInfoSource(private val context: Context) : ObservationSource {
    private val telephonyManager = context.getSystemService(TelephonyManager::class.java)
    private var closeFlow: (() -> Unit)? = null

    override val status: SourceStatus
        get() = when {
            telephonyManager == null -> SourceStatus.UNAVAILABLE
            !context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) -> SourceStatus.UNSUPPORTED
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED -> SourceStatus.PERMISSION_DENIED
            !context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS) -> SourceStatus.UNSUPPORTED
            else -> SourceStatus.AVAILABLE
        }

    override val observationFlow: Flow<RawObservation> = callbackFlow {
        val tm = telephonyManager ?: run { close(); return@callbackFlow }
        if (status != SourceStatus.AVAILABLE) { close(); return@callbackFlow }
        val callbackExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "horizon-cell-observations").apply { isDaemon = true }
        }

        fun emitAll(items: List<CellInfo>?, trigger: String) {
            items.orEmpty().forEach { info -> trySend(info.toRawObservation(trigger)) }
        }

        // Request one modem snapshot per collection; Android controls refresh throttling.
        // Live callbacks remain the update path when READ_PHONE_STATE is granted.
        fun requestFreshSnapshot() {
            if (Build.VERSION.SDK_INT >= 29) {
                runCatching {
                    tm.requestCellInfoUpdate(callbackExecutor, object : TelephonyManager.CellInfoCallback() {
                        override fun onCellInfo(cellInfo: MutableList<CellInfo>) = emitAll(cellInfo, "REQUEST_CELL_INFO_UPDATE")
                        override fun onError(errorCode: Int, detail: Throwable?) {
                            // The request is rate-limited by Android and can fail transiently.
                            // Do not terminate the source; the live callback may still deliver data.
                        }
                    })
                }
            } else {
                runCatching { emitAll(tm.allCellInfo, "CACHED_ALL_CELL_INFO") }
            }
        }

        closeFlow = { close() }

        val canRegisterLiveCellInfo = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && canRegisterLiveCellInfo) {
            val callback = object : TelephonyCallback(), TelephonyCallback.CellInfoListener {
                override fun onCellInfoChanged(cellInfo: MutableList<CellInfo>) = emitAll(cellInfo, "TELEPHONY_CALLBACK")
            }
            runCatching { tm.registerTelephonyCallback(callbackExecutor, callback) }
            requestFreshSnapshot()
            awaitClose {
                runCatching { tm.unregisterTelephonyCallback(callback) }
                callbackExecutor.shutdownNow()
                closeFlow = null
            }
        } else if (canRegisterLiveCellInfo) {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Suppress("DEPRECATION")
                override fun onCellInfoChanged(cellInfo: MutableList<CellInfo>?) = emitAll(cellInfo, "PHONE_STATE_CALLBACK")
            }
            @Suppress("DEPRECATION")
            runCatching { tm.listen(listener, PhoneStateListener.LISTEN_CELL_INFO) }
            requestFreshSnapshot()
            @Suppress("DEPRECATION")
            awaitClose {
                tm.listen(listener, PhoneStateListener.LISTEN_NONE)
                callbackExecutor.shutdownNow()
                closeFlow = null
            }
        } else {
            requestFreshSnapshot()
            awaitClose {
                callbackExecutor.shutdownNow()
                closeFlow = null
            }
        }
    }

    override fun start() = Unit
    override fun stop() { closeFlow?.invoke() }

    private fun Int.unavailableToNull(): Any =
        if (this == CellInfo.UNAVAILABLE || this == Int.MAX_VALUE) JSONObject.NULL else this

    private fun Long.unavailableToNull(): Any =
        if (this == CellInfo.UNAVAILABLE_LONG || this == Long.MAX_VALUE) JSONObject.NULL else this

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun CellInfo.mapCellInfoApi29(payload: JSONObject): String = when (this) {
        is CellInfoNr -> {
            val id = cellIdentity as CellIdentityNr
            payload.put("mcc", id.mccString ?: JSONObject.NULL)
            payload.put("mnc", id.mncString ?: JSONObject.NULL)
            payload.put("tac", id.tac.unavailableToNull())
            payload.put("nci", id.nci.unavailableToNull())
            payload.put("pci", id.pci.unavailableToNull())
            payload.put("nrarfcn", id.nrarfcn.unavailableToNull())
            val ss = cellSignalStrength as CellSignalStrengthNr
            payload.put("ssRsrp", ss.ssRsrp.unavailableToNull())
            payload.put("ssRsrq", ss.ssRsrq.unavailableToNull())
            payload.put("ssSinr", ss.ssSinr.unavailableToNull())
            payload.put("signalLevel", ss.level)
            "NR"
        }
        is CellInfoTdscdma -> {
            payload.put("raw", toString())
            payload.put("mapped", false)
            "TDSCDMA"
        }
        else -> mapCellInfoLegacy(payload)
    }

    private fun CellInfo.mapCellInfoLegacy(payload: JSONObject): String = when (this) {
        is CellInfoLte -> {
            val id = cellIdentity
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                payload.put("mcc", id.mccString ?: JSONObject.NULL)
                payload.put("mnc", id.mncString ?: JSONObject.NULL)
            } else {
                payload.put("mcc", id.mcc.unavailableToNull())
                payload.put("mnc", id.mnc.unavailableToNull())
            }
            payload.put("tac", id.tac.unavailableToNull())
            payload.put("ci", id.ci.unavailableToNull())
            payload.put("pci", id.pci.unavailableToNull())
            payload.put("earfcn", id.earfcn.unavailableToNull())
            val ss = cellSignalStrength
            payload.put("rsrp", ss.rsrp.unavailableToNull())
            payload.put("rsrq", ss.rsrq.unavailableToNull())
            payload.put("rssnr", ss.rssnr.unavailableToNull())
            payload.put("signalLevel", ss.level)
            "LTE"
        }
        is CellInfoWcdma -> {
            val id = cellIdentity
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                payload.put("mcc", id.mccString ?: JSONObject.NULL)
                payload.put("mnc", id.mncString ?: JSONObject.NULL)
            } else {
                payload.put("mcc", id.mcc.unavailableToNull())
                payload.put("mnc", id.mnc.unavailableToNull())
            }
            payload.put("lac", id.lac.unavailableToNull())
            payload.put("cid", id.cid.unavailableToNull())
            payload.put("psc", id.psc.unavailableToNull())
            payload.put("uarfcn", id.uarfcn.unavailableToNull())
            payload.put("rscp", cellSignalStrength.dbm.unavailableToNull())
            payload.put("signalLevel", cellSignalStrength.level)
            "WCDMA"
        }
        is CellInfoGsm -> {
            val id = cellIdentity
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                payload.put("mcc", id.mccString ?: JSONObject.NULL)
                payload.put("mnc", id.mncString ?: JSONObject.NULL)
            } else {
                payload.put("mcc", id.mcc.unavailableToNull())
                payload.put("mnc", id.mnc.unavailableToNull())
            }
            payload.put("lac", id.lac.unavailableToNull())
            payload.put("cid", id.cid.unavailableToNull())
            payload.put("arfcn", id.arfcn.unavailableToNull())
            payload.put("rssi", cellSignalStrength.dbm.unavailableToNull())
            payload.put("signalLevel", cellSignalStrength.level)
            "GSM"
        }
        else -> {
            payload.put("raw", toString())
            payload.put("mapped", false)
            javaClass.simpleName.removePrefix("CellInfo")
        }
    }

    private fun CellInfo.toRawObservation(trigger: String): RawObservation {
        val sourceTimeNs: Long? = if (Build.VERSION.SDK_INT >= 30) {
            val millis = timestampMillis
            if (millis >= 0L) millis * 1_000_000L else null
        } else {
            val nanos = timeStamp
            if (nanos >= 0L) nanos else null
        }
        val ingestionNs = android.os.SystemClock.elapsedRealtimeNanos()
        val timestampNs = sourceTimeNs ?: ingestionNs
        val timestampDomain = if (sourceTimeNs != null) TimestampDomain.SOURCE_TIMESTAMP else TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS
        val technology: String
        val payload = JSONObject()

        payload.put("registered", isRegistered)
        if (Build.VERSION.SDK_INT >= 31) payload.put("connectionStatus", getCellConnectionStatus())
        payload.put("sourceTimestampMillis", if (Build.VERSION.SDK_INT >= 30) timestampMillis else JSONObject.NULL)
        payload.put("ingestionElapsedRealtimeNanos", ingestionNs)
        payload.put("acquisitionTrigger", trigger)
        payload.put("freshness", if (sourceTimeNs != null) "TIMESTAMPED_CELL_INFO" else "INGESTION_TIMESTAMP_ONLY")
        if (sourceTimeNs != null) {
            payload.put("sourceAgeMs", ((ingestionNs - sourceTimeNs).coerceAtLeast(0L)) / 1_000_000L)
        } else {
            payload.put("sourceAgeMs", JSONObject.NULL)
        }

        technology = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mapCellInfoApi29(payload)
        } else {
            mapCellInfoLegacy(payload)
        }

        return RawObservation(
            type = ObservationType.CELLULAR_INFO,
            utcTimestampMs = TimestampEngine.elapsedNanosToUtcMillis(timestampNs),
            provider = "TelephonyManager",
            payloadJson = payload.toString(),
            monotonicTimestampNs = timestampNs,
            technology = technology,
            capabilityState = CapabilityState.AVAILABLE_NOW,
            evidenceStatus = EvidenceStatus.MEASURED,
            provenance = ObservationProvenance.RAW_ACQUISITION,
            timestampDomain = timestampDomain,
            // Android documents this as an approximate modem-receipt timestamp, not a 1 ms sigma.
            timestampUncertaintyNs = null
        )
    }
}
