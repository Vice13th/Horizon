package horizon.observatory.analysis.gnss

import horizon.observatory.storage.entity.ObservationEntity
import org.json.JSONObject

enum class GpsRawAdapterAbstentionReason {
    MISSING_EVENT_TIMESTAMP,
    INVALID_EVENT_TIMESTAMP,
    MISSING_CLOCK_EVENT,
    AMBIGUOUS_CLOCK_EVENT,
    INVALID_CLOCK_PAYLOAD,
    INVALID_MEASUREMENT_PAYLOAD
}

data class GpsPseudorangeSample(
    val rawSequenceNumber: Long,
    val eventElapsedRealtimeNanos: Long?,
    val constellationType: Int?,
    val svid: Int?,
    val codeType: String?,
    val carrierFrequencyHz: Double?,
    val pseudorangeMeters: Double?,
    val uncertaintyMeters: Double?,
    val signalIdentityKey: String?,
    val deriverAbstentionReason: GpsPseudorangeAbstentionReason? = null,
    val adapterAbstentionReason: GpsRawAdapterAbstentionReason? = null,
    val fullInterSignalBiasApplied: Boolean = false,
    val fullInterSignalBiasCorrectionMeters: Double? = null,
    val fullInterSignalBiasUncertaintyMeters: Double? = null
) {
    val isDerived: Boolean
        get() = adapterAbstentionReason == null &&
            deriverAbstentionReason == null &&
            pseudorangeMeters?.let { it.isFinite() && it > 0.0 } == true &&
            uncertaintyMeters?.let { it.isFinite() && it > 0.0 } == true
}

data class GpsPseudorangeReasonCount(
    val reasonCode: String,
    val count: Int
)

data class GpsPseudorangeSummary(
    val rawMeasurementCount: Int,
    val clockEventCount: Int,
    val matchedClockCount: Int,
    val derivedCount: Int,
    val abstainedCount: Int,
    val clockDiscontinuityCount: Int,
    val latestDerived: List<GpsPseudorangeSample>,
    val latestAbstentions: List<GpsPseudorangeSample>,
    val abstentionReasonCounts: List<GpsPseudorangeReasonCount>,
    val fullInterSignalBiasCorrectedCount: Int = 0,
    val fullInterSignalBiasUnavailableCount: Int = 0
) {
    companion object {
        fun empty() = GpsPseudorangeSummary(
            rawMeasurementCount = 0,
            clockEventCount = 0,
            matchedClockCount = 0,
            derivedCount = 0,
            abstainedCount = 0,
            clockDiscontinuityCount = 0,
            latestDerived = emptyList(),
            latestAbstentions = emptyList(),
            abstentionReasonCounts = emptyList()
        )
    }
}

/**
 * Joins persisted Android GNSS clock and measurement records by the exact event key written by
 * GnssClockCapture/GnssObservationSource. It never uses row adjacency, UTC, SVID or nearest-time
 * matching. It applies Android FullInterSignalBiasNanos when present and explicitly preserves an
 * uncorrected state when unavailable. Output is diagnostic GPS L1 C/A range evidence, not PVT.
 */
class GpsRawObservationAdapter(
    private val deriver: GpsPseudorangeDeriver = GpsPseudorangeDeriver(),
    private val latestSampleLimit: Int = 8
) {
    private data class ClockEvent(
        val eventElapsedRealtimeNanos: Long,
        val row: ObservationEntity,
        val sample: GpsClockSample?
    )

    private data class ClockContinuity(
        val previousHardwareClockDiscontinuityCount: Int?,
        val segmentFullBiasAnchorNanos: Long?
    )

    private data class MeasurementPayload(
        val eventElapsedRealtimeNanos: Long?,
        val sample: GpsMeasurementSample,
        val constellationType: Int,
        val svid: Int
    )

    init {
        require(latestSampleLimit > 0)
    }

    fun summarize(observations: List<ObservationEntity>): GpsPseudorangeSummary {
        val rawRows = observations.filter { it.type == GNSS_RAW_MEASUREMENT }
            .sortedBy { it.sequenceNumber }
        val clockRows = observations.filter { it.type == GNSS_CLOCK }
        if (rawRows.isEmpty()) return GpsPseudorangeSummary.empty()

        val clockGroups = clockRows.mapNotNull(::parseClockEvent)
            .groupBy { it.eventElapsedRealtimeNanos }
        val continuityByEvent = clockContinuityByEvent(clockGroups)
        val samples = ArrayList<GpsPseudorangeSample>(rawRows.size)
        var matchedClockCount = 0

        rawRows.forEach { raw ->
            val event = readEventTimestamp(raw.rawPayloadJson)
            if (event.reason != null) {
                samples += abstained(
                    raw = raw,
                    eventTimestamp = null,
                    reason = event.reason
                )
                return@forEach
            }
            val eventNs = event.value ?: run {
                samples += abstained(raw, null, GpsRawAdapterAbstentionReason.MISSING_EVENT_TIMESTAMP)
                return@forEach
            }
            val matchingClocks = clockGroups[eventNs].orEmpty()
            if (matchingClocks.isEmpty()) {
                samples += abstained(
                    raw = raw,
                    eventTimestamp = eventNs,
                    reason = GpsRawAdapterAbstentionReason.MISSING_CLOCK_EVENT
                )
                return@forEach
            }
            if (matchingClocks.size != 1) {
                samples += abstained(
                    raw = raw,
                    eventTimestamp = eventNs,
                    reason = GpsRawAdapterAbstentionReason.AMBIGUOUS_CLOCK_EVENT
                )
                return@forEach
            }
            matchedClockCount++
            val clockEvent = matchingClocks.single()
            val clockSample = clockEvent.sample
            if (clockSample == null) {
                samples += abstained(
                    raw = raw,
                    eventTimestamp = eventNs,
                    reason = GpsRawAdapterAbstentionReason.INVALID_CLOCK_PAYLOAD
                )
                return@forEach
            }
            val measurement = parseMeasurement(raw.rawPayloadJson)
            if (measurement == null || measurement.eventElapsedRealtimeNanos != eventNs) {
                samples += abstained(
                    raw = raw,
                    eventTimestamp = eventNs,
                    reason = GpsRawAdapterAbstentionReason.INVALID_MEASUREMENT_PAYLOAD
                )
                return@forEach
            }

            val continuity = continuityByEvent[eventNs]
            val result = deriver.derive(
                clock = clockSample.copy(
                    fullBiasAnchorNanos = continuity?.segmentFullBiasAnchorNanos
                ),
                measurement = measurement.sample,
                previousHardwareClockDiscontinuityCount =
                    continuity?.previousHardwareClockDiscontinuityCount
            )
            samples += GpsPseudorangeSample(
                rawSequenceNumber = raw.sequenceNumber,
                eventElapsedRealtimeNanos = eventNs,
                constellationType = measurement.constellationType,
                svid = measurement.svid,
                codeType = measurement.sample.codeType,
                carrierFrequencyHz = measurement.sample.carrierFrequencyHz,
                pseudorangeMeters = result.pseudorangeMeters,
                uncertaintyMeters = result.uncertaintyMeters,
                signalIdentityKey = result.signalIdentityKey,
                deriverAbstentionReason = result.abstentionReason,
                fullInterSignalBiasApplied = result.fullInterSignalBiasApplied,
                fullInterSignalBiasCorrectionMeters = result.fullInterSignalBiasCorrectionMeters,
                fullInterSignalBiasUncertaintyMeters = result.fullInterSignalBiasUncertaintyMeters
            )
        }

        val derived = samples.filter { it.isDerived }
        val abstained = samples.filterNot { it.isDerived }
        val reasonCounts = abstained.groupingBy { sample ->
            sample.adapterAbstentionReason?.let { "ADAPTER_$it" }
                ?: sample.deriverAbstentionReason?.let { "DERIVER_$it" }
                ?: "UNKNOWN_ABSTENTION"
        }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { GpsPseudorangeReasonCount(it.key, it.value) }

        return GpsPseudorangeSummary(
            rawMeasurementCount = rawRows.size,
            clockEventCount = clockGroups.size,
            matchedClockCount = matchedClockCount,
            derivedCount = derived.size,
            abstainedCount = abstained.size,
            clockDiscontinuityCount = abstained.count {
                it.deriverAbstentionReason == GpsPseudorangeAbstentionReason.CLOCK_DISCONTINUITY
            },
            latestDerived = derived.sortedWith(compareBy<GpsPseudorangeSample> { it.eventElapsedRealtimeNanos ?: Long.MIN_VALUE }.thenBy { it.rawSequenceNumber }).takeLast(latestSampleLimit).asReversed(),
            latestAbstentions = abstained.sortedWith(compareBy<GpsPseudorangeSample> { it.eventElapsedRealtimeNanos ?: Long.MIN_VALUE }.thenBy { it.rawSequenceNumber }).takeLast(latestSampleLimit).asReversed(),
            abstentionReasonCounts = reasonCounts,
            fullInterSignalBiasCorrectedCount = derived.count { it.fullInterSignalBiasApplied },
            fullInterSignalBiasUnavailableCount = derived.count { !it.fullInterSignalBiasApplied }
        )
    }

    /**
     * Builds an event-time clock-continuity map. The first valid FullBiasNanos in each continuous
     * hardware-clock segment anchors TimeNanos until HardwareClockDiscontinuityCount changes.
     * Duplicate or invalid clock events break the local continuity chain conservatively.
     */
    private fun clockContinuityByEvent(
        clockGroups: Map<Long, List<ClockEvent>>
    ): Map<Long, ClockContinuity> {
        val result = HashMap<Long, ClockContinuity>()
        var previousCount: Int? = null
        var segmentFullBiasAnchorNanos: Long? = null
        clockGroups.toSortedMap().forEach { (eventNs, events) ->
            if (events.size != 1) {
                previousCount = null
                segmentFullBiasAnchorNanos = null
                return@forEach
            }
            val current = events.single().sample
            if (current == null) {
                previousCount = null
                segmentFullBiasAnchorNanos = null
                return@forEach
            }

            val discontinuityChanged =
                previousCount != null &&
                    previousCount != current.hardwareClockDiscontinuityCount
            if (previousCount == null || discontinuityChanged) {
                segmentFullBiasAnchorNanos = current.fullBiasNanos.validGpsFullBiasOrNull()
            } else if (segmentFullBiasAnchorNanos == null) {
                segmentFullBiasAnchorNanos = current.fullBiasNanos.validGpsFullBiasOrNull()
            }

            result[eventNs] = ClockContinuity(
                previousHardwareClockDiscontinuityCount = previousCount,
                segmentFullBiasAnchorNanos = segmentFullBiasAnchorNanos
            )
            previousCount = current.hardwareClockDiscontinuityCount
        }
        return result
    }

    private fun Long?.validGpsFullBiasOrNull(): Long? =
        this?.takeIf { it < 0L && it != Long.MIN_VALUE }

    private fun parseClockEvent(row: ObservationEntity): ClockEvent? {
        val json = runCatching { JSONObject(row.rawPayloadJson) }.getOrNull() ?: return null
        val eventNs = json.exactLong("eventElapsedRealtimeNanos") ?: return null
        if (eventNs < 0L) return null
        val timeNanos = json.exactLong("timeNanos")
        val discontinuity = json.exactInt("hardwareClockDiscontinuityCount")
        val fullBias = optionalExactLong(json, "fullBiasNanos")
        val bias = optionalFiniteDouble(json, "biasNanos")
        val optionalFieldsValid =
            (!json.has("fullBiasNanos") || json.isNull("fullBiasNanos") || fullBias != null) &&
                (!json.has("biasNanos") || json.isNull("biasNanos") || bias != null)
        val sample = if (timeNanos != null && discontinuity != null && optionalFieldsValid) {
            GpsClockSample(
                timeNanos = timeNanos,
                fullBiasNanos = fullBias,
                biasNanos = bias,
                hardwareClockDiscontinuityCount = discontinuity
            )
        } else null
        return ClockEvent(eventNs, row, sample)
    }

    private data class EventTimestamp(
        val value: Long?,
        val reason: GpsRawAdapterAbstentionReason?
    )

    private fun readEventTimestamp(payload: String): EventTimestamp {
        val json = runCatching { JSONObject(payload) }.getOrNull()
            ?: return EventTimestamp(null, GpsRawAdapterAbstentionReason.INVALID_MEASUREMENT_PAYLOAD)
        if (!json.has("eventElapsedRealtimeNanos") || json.isNull("eventElapsedRealtimeNanos")) {
            return EventTimestamp(null, GpsRawAdapterAbstentionReason.MISSING_EVENT_TIMESTAMP)
        }
        val value = json.exactLong("eventElapsedRealtimeNanos")
            ?: return EventTimestamp(null, GpsRawAdapterAbstentionReason.INVALID_EVENT_TIMESTAMP)
        if (value < 0L) return EventTimestamp(null, GpsRawAdapterAbstentionReason.INVALID_EVENT_TIMESTAMP)
        return EventTimestamp(value, null)
    }

    private fun parseMeasurement(payload: String): MeasurementPayload? {
        val json = runCatching { JSONObject(payload) }.getOrNull() ?: return null
        val eventNs = json.exactLong("eventElapsedRealtimeNanos") ?: return null
        val constellation = json.exactInt("constellationType") ?: return null
        val svid = json.exactInt("svid") ?: return null
        val state = json.exactInt("state") ?: return null
        val receivedSvTime = json.exactLong("receivedSvTimeNanos") ?: return null
        val uncertainty = json.exactLong("receivedSvTimeUncertaintyNanos")?.toDouble() ?: return null
        val timeOffset = json.finiteDouble("timeOffsetNanos") ?: return null

        val codeValue = json.opt("codeType")
        val codeType = codeValue as? String
        if (codeValue != null && codeValue != JSONObject.NULL && codeType == null) return null
        val carrierValue = json.opt("carrierFrequencyHz")
        val carrierFrequency = (carrierValue as? Number)?.toDouble()
        if (carrierValue != null && carrierValue != JSONObject.NULL && carrierFrequency == null) return null
        val fullIsb = optionalFiniteDouble(json, "fullInterSignalBiasNanos")
        val fullIsbUncertainty = optionalFiniteDouble(json, "fullInterSignalBiasUncertaintyNanos")
        val optionalBiasFieldsValid =
            (!json.has("fullInterSignalBiasNanos") || json.isNull("fullInterSignalBiasNanos") || fullIsb != null) &&
                (!json.has("fullInterSignalBiasUncertaintyNanos") || json.isNull("fullInterSignalBiasUncertaintyNanos") || fullIsbUncertainty != null)
        if (!optionalBiasFieldsValid) return null
        return MeasurementPayload(
            eventElapsedRealtimeNanos = eventNs,
            constellationType = constellation,
            svid = svid,
            sample = GpsMeasurementSample(
                constellationType = constellation,
                svid = svid,
                state = state,
                receivedSvTimeNanos = receivedSvTime,
                receivedSvTimeUncertaintyNanos = uncertainty,
                timeOffsetNanos = timeOffset,
                codeType = codeType,
                carrierFrequencyHz = carrierFrequency,
                fullInterSignalBiasNanos = fullIsb,
                fullInterSignalBiasUncertaintyNanos = fullIsbUncertainty
            )
        )
    }

    private fun abstained(
        raw: ObservationEntity,
        eventTimestamp: Long?,
        reason: GpsRawAdapterAbstentionReason
    ) = run {
        val payload = runCatching { JSONObject(raw.rawPayloadJson) }.getOrNull()
        val codeType = payload?.opt("codeType") as? String
        GpsPseudorangeSample(
        rawSequenceNumber = raw.sequenceNumber,
        eventElapsedRealtimeNanos = eventTimestamp,
        constellationType = payload?.exactInt("constellationType"),
        svid = payload?.exactInt("svid"),
        codeType = codeType,
        carrierFrequencyHz = payload?.finiteDouble("carrierFrequencyHz"),
        pseudorangeMeters = null,
        uncertaintyMeters = null,
        signalIdentityKey = null,
        adapterAbstentionReason = reason
        )
    }

    private fun JSONObject.exactLong(key: String): Long? {
        val value = opt(key)
        return when {
            value is Long -> value
            value is Int -> value.toLong()
            value is Short -> value.toLong()
            value is Byte -> value.toLong()
            else -> null
        }
    }

    private fun JSONObject.exactInt(key: String): Int? {
        val value = opt(key)
        return when {
            value is Int -> value
            value is Long -> value.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
            value is Short -> value.toInt()
            value is Byte -> value.toInt()
            else -> null
        }
    }

    private fun optionalExactLong(json: JSONObject, key: String): Long? =
        if (!json.has(key) || json.isNull(key)) null else json.exactLong(key)

    private fun optionalFiniteDouble(json: JSONObject, key: String): Double? =
        if (!json.has(key) || json.isNull(key)) null else json.finiteDouble(key)

    private fun JSONObject.finiteDouble(key: String): Double? =
        (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }

    private companion object {
        const val GNSS_RAW_MEASUREMENT = "GNSS_RAW_MEASUREMENT"
        const val GNSS_CLOCK = "GNSS_CLOCK"
    }
}
