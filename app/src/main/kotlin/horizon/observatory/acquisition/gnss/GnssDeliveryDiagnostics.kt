package horizon.observatory.acquisition.gnss

import horizon.observatory.domain.model.ObservationType
import kotlinx.coroutines.channels.ChannelResult
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Counts source-side callback activity and channel-delivery results. Each row is accounted independently;
 * a single measurements callback can produce one clock row and N raw-measurement rows.
 */
internal class GnssDeliveryDiagnostics {
    enum class FailureReason { CHANNEL_FULL, CHANNEL_CLOSED }

    data class TypeSnapshot(
        val attempted: Long,
        val accepted: Long,
        val rejected: Long,
        val channelFull: Long,
        val channelClosed: Long,
        val collected: Long,
        val enqueued: Long
    ) {
        val invariantHolds: Boolean
            get() = attempted == accepted + rejected &&
                rejected == channelFull + channelClosed

        val pipelineConserved: Boolean
            get() = accepted == collected && collected == enqueued
    }

    private class MutableType {
        val attempted = AtomicLong()
        val accepted = AtomicLong()
        val rejected = AtomicLong()
        val full = AtomicLong()
        val closed = AtomicLong()
        val collected = AtomicLong()
        val enqueued = AtomicLong()

        fun snapshot() = TypeSnapshot(
            attempted = attempted.get(),
            accepted = accepted.get(),
            rejected = rejected.get(),
            channelFull = full.get(),
            channelClosed = closed.get(),
            collected = collected.get(),
            enqueued = enqueued.get()
        )
    }

    private val types = ObservationType.entries.associateWith { MutableType() }
    private val measurementCallbacks = AtomicLong()
    private val measurementCount = AtomicLong()
    private val statusCallbacks = AtomicLong()
    private val navigationCallbacks = AtomicLong()
    private val antennaCallbacks = AtomicLong()
    private val initialAntennaRows = AtomicLong()
    private val state = AtomicReference("RECORDING")

    /** Called only after the prior session's GNSS source jobs have stopped. */
    @Synchronized
    fun resetForSession() {
        types.values.forEach { counter ->
            counter.attempted.set(0L)
            counter.accepted.set(0L)
            counter.rejected.set(0L)
            counter.full.set(0L)
            counter.closed.set(0L)
            counter.collected.set(0L)
            counter.enqueued.set(0L)
        }
        measurementCallbacks.set(0L)
        measurementCount.set(0L)
        statusCallbacks.set(0L)
        navigationCallbacks.set(0L)
        antennaCallbacks.set(0L)
        initialAntennaRows.set(0L)
        state.set("RECORDING")
    }

    fun onMeasurementsCallback(measurements: Int) {
        measurementCallbacks.incrementAndGet()
        measurementCount.addAndGet(measurements.toLong())
    }

    fun onStatusCallback() { statusCallbacks.incrementAndGet() }
    fun onNavigationCallback() { navigationCallbacks.incrementAndGet() }
    fun onAntennaCallback(rows: Int) { antennaCallbacks.incrementAndGet() }
    fun onInitialAntennaRows(rows: Int) { initialAntennaRows.addAndGet(rows.toLong()) }

    fun recordDelivery(type: ObservationType, success: Boolean, reason: FailureReason? = null) {
        val counter = types.getValue(type)
        counter.attempted.incrementAndGet()
        if (success) {
            counter.accepted.incrementAndGet()
        } else {
            counter.rejected.incrementAndGet()
            when (reason ?: FailureReason.CHANNEL_CLOSED) {
                FailureReason.CHANNEL_FULL -> counter.full.incrementAndGet()
                FailureReason.CHANNEL_CLOSED -> counter.closed.incrementAndGet()
            }
        }
    }

    fun recordCollected(type: ObservationType) {
        types.getValue(type).collected.incrementAndGet()
    }

    fun recordEnqueued(type: ObservationType) {
        types.getValue(type).enqueued.incrementAndGet()
    }

    /** Idempotent terminal transition. Call only after source callbacks have been unregistered. */
    fun finalizeSession(finalState: String = "FINALIZED") {
        state.compareAndSet("RECORDING", finalState)
    }

    fun snapshot(): JSONObject {
        val perType = JSONObject()
        val valid = types.all { (_, counters) -> counters.snapshot().invariantHolds }
        types.toSortedMap(compareBy { it.name }).forEach { (type, counters) ->
            val s = counters.snapshot()
            perType.put(type.name, JSONObject()
                .put("attempted", s.attempted)
                .put("accepted", s.accepted)
                .put("rejected", s.rejected)
                .put("channelFull", s.channelFull)
                .put("channelClosed", s.channelClosed)
                .put("collected", s.collected)
                .put("enqueued", s.enqueued)
                .put("invariantHolds", s.invariantHolds)
                .put("pipelineConserved", s.pipelineConserved))
        }
        val currentState = state.get()
        val countsComplete = currentState == "FINALIZED"
        return JSONObject()
            .put("schemaVersion", 1)
            .put("state", currentState)
            .put("countsComplete", countsComplete)
            .put("callbackCounts", JSONObject()
                .put("gnssMeasurements", measurementCallbacks.get())
                .put("gnssMeasurementRows", measurementCount.get())
                .put("gnssStatus", statusCallbacks.get())
                .put("gnssNavigationMessage", navigationCallbacks.get())
                .put("gnssAntennaCallbacks", antennaCallbacks.get())
                .put("initialAntennaRows", initialAntennaRows.get()))
            .put("deliveryByObservationType", perType)
            .put("invariantsHold", valid)
    }

    companion object {
        fun classifyFailure(isClosed: Boolean): FailureReason =
            if (isClosed) FailureReason.CHANNEL_CLOSED else FailureReason.CHANNEL_FULL
    }
}

/**
 * Shared production/test seam for callbackFlow's non-suspending channel delivery.
 * A failed trySend is classified as full or closed and is never counted as accepted.
 */
internal fun <T> recordGnssTrySend(
    diagnostics: GnssDeliveryDiagnostics,
    type: ObservationType,
    send: () -> ChannelResult<T>
): ChannelResult<T> {
    val result = send()
    diagnostics.recordDelivery(
        type = type,
        success = result.isSuccess,
        reason = if (result.isFailure) {
            GnssDeliveryDiagnostics.classifyFailure(isClosed = result.isClosed)
        } else null
    )
    return result
}

/** Checks the finalized source-side channel accepts against authoritative persisted rows. */
internal fun reconcileAcceptedDeliveriesWithPersistedRows(
    diagnostics: JSONObject,
    persistedCountsByType: Map<String, Int>
): List<String> {
    if (diagnostics.optString("state") != "FINALIZED") return emptyList()
    val perType = diagnostics.optJSONObject("deliveryByObservationType")
        ?: return listOf("finalized GNSS diagnostics are missing deliveryByObservationType")
    val mismatches = mutableListOf<String>()
    val keys = perType.keys()
    while (keys.hasNext()) {
        val type = keys.next()
        val counters = perType.optJSONObject(type) ?: continue
        // GNSS_FIX and other sources do not use GnssObservationSource's callback counters.
        if (counters.optLong("attempted", 0L) == 0L) continue
        val accepted = counters.optLong("accepted", -1L)
        val persisted = (persistedCountsByType[type] ?: 0).toLong()
        if (accepted != persisted) {
            mismatches += "$type accepted=$accepted persisted=$persisted"
        }
    }
    return mismatches
}


/**
 * Strict STOP-time reconciliation. Only types with callback attempts belong to this GNSS
 * source's conservation domain; rejected sends are accounted separately and never enter
 * collector/enqueue/persisted totals.
 */
internal fun reconcileGnssPipelineWithPersistedRows(
    diagnostics: JSONObject,
    persistedCountsByType: Map<String, Int>
): List<String> {
    if (diagnostics.optString("state") != "RECORDING") {
        return listOf("GNSS diagnostics are missing or not in RECORDING state")
    }
    val perType = diagnostics.optJSONObject("deliveryByObservationType")
        ?: return listOf("GNSS diagnostics are missing deliveryByObservationType")
    val mismatches = mutableListOf<String>()
    val keys = perType.keys()
    while (keys.hasNext()) {
        val type = keys.next()
        val counters = perType.optJSONObject(type)
            ?: return listOf("$type diagnostics are malformed")
        val attempted = counters.optLong("attempted", -1L)
        val accepted = counters.optLong("accepted", -1L)
        val rejected = counters.optLong("rejected", -1L)
        val channelFull = counters.optLong("channelFull", -1L)
        val channelClosed = counters.optLong("channelClosed", -1L)
        val collected = counters.optLong("collected", -1L)
        val enqueued = counters.optLong("enqueued", -1L)
        if (attempted < 0L || accepted < 0L || rejected < 0L ||
            channelFull < 0L || channelClosed < 0L || collected < 0L || enqueued < 0L
        ) {
            mismatches += "$type missing or invalid stage counter"
            continue
        }

        if (attempted != accepted + rejected || rejected != channelFull + channelClosed) {
            mismatches += "$type callback invariant failed attempted=$attempted accepted=$accepted rejected=$rejected channelFull=$channelFull channelClosed=$channelClosed"
        }
        if (attempted == 0L) {
            if (accepted != 0L || rejected != 0L || collected != 0L || enqueued != 0L) {
                mismatches += "$type has downstream counts without callback attempts"
            }
            continue
        }

        val persisted = (persistedCountsByType[type] ?: 0).toLong()
        if (persisted < 0L) {
            mismatches += "$type persisted count is invalid: $persisted"
            continue
        }
        if (accepted != collected) {
            mismatches += "$type accepted=$accepted collected=$collected"
        }
        if (collected != enqueued) {
            mismatches += "$type collected=$collected enqueued=$enqueued"
        }
        if (enqueued != persisted) {
            mismatches += "$type enqueued=$enqueued persisted=$persisted"
        }
    }
    return mismatches
}


/**
 * Production/test seam for the two downstream GNSS accounting stages.
 *
 * Collector receipts are recorded at flow delivery, before writer-gate admission.
 * Durable enqueue receipts are recorded only after the supplied enqueue operation
 * returns successfully. Non-GNSS sources use the same path with [enabled] false.
 */
internal class GnssPipelineStageAccounting(
    private val enabled: Boolean,
    private val onCollectorReceipt: (ObservationType) -> Unit,
    private val onDurableEnqueue: (ObservationType) -> Unit
) {
    fun recordCollectorReceipt(type: ObservationType) {
        if (enabled) onCollectorReceipt(type)
    }

    suspend fun <T> enqueueDurably(
        type: ObservationType,
        enqueue: suspend () -> T
    ): T {
        val result = enqueue()
        if (enabled) onDurableEnqueue(type)
        return result
    }
}
