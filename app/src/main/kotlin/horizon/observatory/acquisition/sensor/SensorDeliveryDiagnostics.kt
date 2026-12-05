package horizon.observatory.acquisition.sensor

import horizon.observatory.domain.model.ObservationType
import kotlinx.coroutines.channels.ChannelResult
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Session-scoped accounting for SensorManager callback delivery and downstream persistence.
 *
 * A failed trySend is a dropped callback row, never an accepted row. Conversion failures are
 * tracked separately because no channel attempt exists for a row that could not be serialized.
 */
internal class SensorDeliveryDiagnostics {
    enum class FailureReason { CHANNEL_FULL, CHANNEL_CLOSED }

    data class TypeSnapshot(
        val attempted: Long,
        val accepted: Long,
        val rejected: Long,
        val channelFull: Long,
        val channelClosed: Long,
        val collected: Long,
        val enqueued: Long,
        val conversionFailures: Long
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
        val conversionFailures = AtomicLong()

        fun reset() {
            attempted.set(0L)
            accepted.set(0L)
            rejected.set(0L)
            full.set(0L)
            closed.set(0L)
            collected.set(0L)
            enqueued.set(0L)
            conversionFailures.set(0L)
        }

        fun snapshot() = TypeSnapshot(
            attempted = attempted.get(),
            accepted = accepted.get(),
            rejected = rejected.get(),
            channelFull = full.get(),
            channelClosed = closed.get(),
            collected = collected.get(),
            enqueued = enqueued.get(),
            conversionFailures = conversionFailures.get()
        )
    }

    private class MutableRegistration(sensorName: String) {
        @Volatile var sensorName: String = sensorName
        val attempted = AtomicLong()
        val registered = AtomicLong()
        val failed = AtomicLong()
    }

    private val types = SENSOR_TYPES.associateWith { MutableType() }
    private val registrations = ConcurrentHashMap<Int, MutableRegistration>()
    private val state = AtomicReference("RECORDING")
    private val callbackThreadShutdownFailures = AtomicLong()
    private val availabilityState = AtomicReference("UNKNOWN")
    private val availabilityReason = AtomicReference<String?>(null)

    @Synchronized
    fun resetForSession() {
        types.values.forEach(MutableType::reset)
        registrations.clear()
        callbackThreadShutdownFailures.set(0L)
        state.set("RECORDING")
        availabilityState.set("UNKNOWN")
        availabilityReason.set(null)
    }

    fun recordRegistration(sensorType: Int, sensorName: String, success: Boolean) {
        val counter = registrations.computeIfAbsent(sensorType) { MutableRegistration(sensorName) }
        counter.sensorName = sensorName
        counter.attempted.incrementAndGet()
        if (success) counter.registered.incrementAndGet() else counter.failed.incrementAndGet()
    }

    /** Call once after attempting registration for every discovered sensor. */
    fun finishRegistration() {
        val attempts = registrations.values.sumOf { it.attempted.get() }
        val registered = registrations.values.sumOf { it.registered.get() }
        val failed = registrations.values.sumOf { it.failed.get() }
        availabilityState.set(
            when {
                attempts == 0L || registered == 0L -> "UNAVAILABLE"
                failed > 0L -> "PARTIAL"
                else -> "AVAILABLE"
            }
        )
        if (registered == 0L && attempts > 0L) {
            availabilityReason.compareAndSet(null, "ALL_SENSOR_REGISTRATIONS_FAILED")
        }
    }

    fun markUnavailable(reason: String) {
        availabilityState.set("UNAVAILABLE")
        availabilityReason.set(reason)
    }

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

    fun recordConversionFailure(type: ObservationType) {
        types.getValue(type).conversionFailures.incrementAndGet()
    }

    fun recordCallbackThreadShutdownFailure() {
        callbackThreadShutdownFailures.incrementAndGet()
    }

    fun recordCollected(type: ObservationType) {
        types.getValue(type).collected.incrementAndGet()
    }

    fun recordEnqueued(type: ObservationType) {
        types.getValue(type).enqueued.incrementAndGet()
    }

    /** Idempotent terminal transition; invoke after callbacks have been unregistered. */
    fun finalizeSession(finalState: String = "FINALIZED") {
        state.compareAndSet("RECORDING", finalState)
    }

    fun snapshot(): JSONObject {
        val perType = JSONObject()
        var invariantsHold = true
        var pipelineConserved = true
        types.toSortedMap(compareBy { it.name }).forEach { (type, counters) ->
            val snapshot = counters.snapshot()
            invariantsHold = invariantsHold && snapshot.invariantHolds
            pipelineConserved = pipelineConserved && snapshot.pipelineConserved
            perType.put(type.name, JSONObject()
                .put("attempted", snapshot.attempted)
                .put("accepted", snapshot.accepted)
                .put("rejected", snapshot.rejected)
                .put("channelFull", snapshot.channelFull)
                .put("channelClosed", snapshot.channelClosed)
                .put("collected", snapshot.collected)
                .put("enqueued", snapshot.enqueued)
                .put("conversionFailures", snapshot.conversionFailures)
                .put("invariantHolds", snapshot.invariantHolds)
                .put("pipelineConserved", snapshot.pipelineConserved))
        }

        val registrationJson = JSONObject()
        var registrationInvariantsHold = true
        registrations.toSortedMap().forEach { (sensorType, counter) ->
            val attempted = counter.attempted.get()
            val registered = counter.registered.get()
            val failed = counter.failed.get()
            registrationInvariantsHold = registrationInvariantsHold && attempted == registered + failed
            registrationJson.put(sensorType.toString(), JSONObject()
                .put("sensorName", counter.sensorName)
                .put("attempted", attempted)
                .put("registered", registered)
                .put("failed", failed)
                .put("invariantHolds", attempted == registered + failed))
        }

        val conversionFailures = types.values.sumOf { it.conversionFailures.get() }
        val currentState = state.get()
        return JSONObject()
            .put("schemaVersion", 1)
            .put("state", currentState)
            .put("countsComplete", currentState == "FINALIZED")
            .put("availabilityState", availabilityState.get())
            .put("availabilityReason", availabilityReason.get() ?: JSONObject.NULL)
            .put("registrationBySensorType", registrationJson)
            .put("conversionFailures", conversionFailures)
            .put("callbackThreadShutdownFailures", callbackThreadShutdownFailures.get())
            .put("deliveryByObservationType", perType)
            .put("registrationInvariantsHold", registrationInvariantsHold)
            .put("invariantsHold", invariantsHold && registrationInvariantsHold)
            .put("pipelineConserved", pipelineConserved)
    }

    companion object {
        val SENSOR_TYPES: List<ObservationType> = ObservationType.entries
            .filter { it.name.startsWith("SENSOR_") }
            .sortedBy { it.name }

        fun classifyFailure(isClosed: Boolean): FailureReason =
            if (isClosed) FailureReason.CHANNEL_CLOSED else FailureReason.CHANNEL_FULL
    }
}

/** Non-blocking, testable delivery seam shared by SensorManager callbacks and JVM tests. */
internal fun <T> recordSensorTrySend(
    diagnostics: SensorDeliveryDiagnostics,
    type: ObservationType,
    send: () -> ChannelResult<T>
): ChannelResult<T> {
    val result = send()
    diagnostics.recordDelivery(
        type = type,
        success = result.isSuccess,
        reason = if (result.isFailure) {
            SensorDeliveryDiagnostics.classifyFailure(isClosed = result.isClosed)
        } else null
    )
    return result
}

/** Mark an in-flight sensor checkpoint as incomplete when Android restarts after process loss. */
internal fun markSensorDeliveryDiagnosticsUnavailableAfterProcessLoss(metadata: JSONObject): Boolean {
    val diagnostics = metadata.optJSONObject("sensorDeliveryDiagnostics") ?: return false
    if (diagnostics.optString("state") == "FINALIZED") return false
    diagnostics.put("state", "UNAVAILABLE_PROCESS_LOSS")
        .put("countsComplete", false)
        .put("invariantsHold", false)
        .put("pipelineConserved", false)
        .put("processLossDetected", true)
    metadata.put("sensorDeliveryDiagnostics", diagnostics)
    return true
}

/** Checks source acceptance, collector receipt, durable enqueue and persisted rows per sensor type. */
internal fun reconcileSensorPipelineWithPersistedRows(
    diagnostics: JSONObject,
    persistedCountsByType: Map<String, Int>
): List<String> {
    if (diagnostics.optString("state") != "RECORDING") {
        return listOf("sensor diagnostics are missing or not in RECORDING state")
    }
    val perType = diagnostics.optJSONObject("deliveryByObservationType")
        ?: return listOf("sensor diagnostics are missing deliveryByObservationType")
    val registrationByType = diagnostics.optJSONObject("registrationBySensorType")
        ?: return listOf("sensor diagnostics are missing registrationBySensorType")
    val mismatches = mutableListOf<String>()
    val registrationKeys = registrationByType.keys()
    while (registrationKeys.hasNext()) {
        val sensorType = registrationKeys.next()
        val registration = registrationByType.optJSONObject(sensorType)
            ?: return listOf("sensor registration diagnostics are malformed for type=$sensorType")
        val attempted = registration.optLong("attempted", -1L)
        val registered = registration.optLong("registered", -1L)
        val failed = registration.optLong("failed", -1L)
        if (attempted < 0L || registered < 0L || failed < 0L || attempted != registered + failed) {
            mismatches += "sensorType=$sensorType registration invariant failed attempted=$attempted registered=$registered failed=$failed"
        }
    }
    val callbackThreadShutdownFailures = diagnostics.optLong("callbackThreadShutdownFailures", -1L)
    if (callbackThreadShutdownFailures < 0L) {
        mismatches += "sensor callbackThreadShutdownFailures counter is missing or invalid"
    } else if (callbackThreadShutdownFailures > 0L) {
        mismatches += "sensor callbackThreadShutdownFailures=$callbackThreadShutdownFailures"
    }
    val conversionFailures = diagnostics.optLong("conversionFailures", -1L)
    if (conversionFailures < 0L) {
        mismatches += "sensor conversionFailures counter is missing or invalid"
    } else if (conversionFailures > 0L) {
        mismatches += "sensor conversionFailures=$conversionFailures"
    }

    SensorDeliveryDiagnostics.SENSOR_TYPES.forEach { type ->
        val counters = perType.optJSONObject(type.name)
        if (counters == null) {
            mismatches += "${type.name} diagnostics are missing"
            return@forEach
        }
        val attempted = counters.optLong("attempted", -1L)
        val accepted = counters.optLong("accepted", -1L)
        val rejected = counters.optLong("rejected", -1L)
        val channelFull = counters.optLong("channelFull", -1L)
        val channelClosed = counters.optLong("channelClosed", -1L)
        val collected = counters.optLong("collected", -1L)
        val enqueued = counters.optLong("enqueued", -1L)
        val typeConversionFailures = counters.optLong("conversionFailures", -1L)
        if (listOf(attempted, accepted, rejected, channelFull, channelClosed, collected, enqueued, typeConversionFailures).any { it < 0L }) {
            mismatches += "${type.name} diagnostics contain missing or negative counters"
            return@forEach
        }
        if (attempted != accepted + rejected) {
            mismatches += "${type.name} attempted=$attempted accepted=$accepted rejected=$rejected"
        }
        if (rejected != channelFull + channelClosed) {
            mismatches += "${type.name} rejected=$rejected channelFull=$channelFull channelClosed=$channelClosed"
        }
        if (typeConversionFailures > 0L) {
            mismatches += "${type.name} conversionFailures=$typeConversionFailures"
        }
        if (accepted != collected) {
            mismatches += "${type.name} accepted=$accepted collected=$collected"
        }
        if (collected != enqueued) {
            mismatches += "${type.name} collected=$collected enqueued=$enqueued"
        }
        val persisted = (persistedCountsByType[type.name] ?: 0).toLong()
        if (enqueued != persisted) {
            mismatches += "${type.name} enqueued=$enqueued persisted=$persisted"
        }
    }
    return mismatches
}

internal class SensorPipelineStageAccounting(
    private val enabled: Boolean,
    private val onCollectorReceipt: (ObservationType) -> Unit,
    private val onDurableEnqueue: (ObservationType) -> Unit
) {
    fun recordCollectorReceipt(type: ObservationType) {
        if (enabled) onCollectorReceipt(type)
    }

    suspend fun <T> enqueueDurably(type: ObservationType, enqueue: suspend () -> T): T {
        val result = enqueue()
        if (enabled) onDurableEnqueue(type)
        return result
    }
}
