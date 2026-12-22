package horizon.observatory.analysis.gnss

data class NavigationStreamRecord(
    val sessionId: String,
    val monotonicNs: Long?,
    val rawPayload: String
)

data class NavigationStreamTelemetry(
    val sessionId: String,
    val androidType: Int?,
    val formatLabel: String,
    val svid: Int?,
    val recordCount: Int,
    val receiverParityPassedCount: Int,
    val receiverParityRebuiltCount: Int,
    val receiverParityUnknownCount: Int,
    val decodedGalileoWordCount: Int,
    val decodeUnavailableCounts: Map<String, Int>,
    val crcMatches: Int,
    val crcMismatches: Int,
    val crcUnavailable: Int,
    /** Word types actually observed in decodable pages; no expected/missing words are inferred. */
    val observedWordTypes: List<Int>,
    val firstMonotonicNs: Long?,
    val lastMonotonicNs: Long?,
    /** (recordCount - 1) / observed monotonic span; null unless at least two timed rows exist. */
    val arrivalRateHz: Double?
)

data class GnssNavigationMessageTelemetrySummary(
    val recordCount: Int,
    val streams: List<NavigationStreamTelemetry>
)

/**
 * Produces session/SVID-scoped navigation telemetry from preserved callback payloads.
 * Receiver parity and computed Galileo CRC are separate counts. This summary does not infer
 * authentication, frame completeness, freshness, or whether a decoded word is suitable for PVT.
 */
object GnssNavigationMessageTelemetry {
    private data class Key(val sessionId: String, val androidType: Int?, val svid: Int?)

    fun summarize(records: List<NavigationStreamRecord>): GnssNavigationMessageTelemetrySummary {
        val accumulator = Accumulator()
        records.forEach(accumulator::append)
        return accumulator.finish()
    }

    /**
     * Incrementally summarizes records without retaining their payloads. Memory use is
     * proportional to distinct session/type/SVID streams and observed word/decode categories.
     */
    class Accumulator {
        private data class MutableStream(
            val key: Key,
            var recordCount: Int = 0,
            var parityPassed: Int = 0,
            var parityRebuilt: Int = 0,
            var parityUnknown: Int = 0,
            var decoded: Int = 0,
            val unavailable: MutableMap<String, Int> = sortedMapOf(),
            var crcMatches: Int = 0,
            var crcMismatches: Int = 0,
            var crcUnavailable: Int = 0,
            val wordTypes: MutableSet<Int> = sortedSetOf(),
            var timedRecordCount: Int = 0,
            var firstMonotonicNs: Long? = null,
            var lastMonotonicNs: Long? = null
        )

        private val streams = LinkedHashMap<Key, MutableStream>()
        private var recordCount = 0

        fun append(record: NavigationStreamRecord) {
            recordCount += 1
            val inspection = GnssNavigationMessageDecoder.inspect(record.rawPayload)
            val key = Key(record.sessionId, inspection.androidType, inspection.svid)
            val stream = streams.getOrPut(key) { MutableStream(key) }
            stream.recordCount += 1

            when (inspection.parity) {
                NavigationReceiverParity.PASSED -> stream.parityPassed += 1
                NavigationReceiverParity.REBUILT -> stream.parityRebuilt += 1
                NavigationReceiverParity.UNKNOWN -> stream.parityUnknown += 1
            }
            when (val word = inspection.word) {
                is NavigationWordResult.GalileoNominalWord -> {
                    stream.decoded += 1
                    stream.wordTypes += word.wordType
                }
                is NavigationWordResult.Unavailable ->
                    stream.unavailable[word.reason.name] = (stream.unavailable[word.reason.name] ?: 0) + 1
            }
            if (inspection.format == NavigationMessageFormat.GALILEO_INAV) {
                when (GalileoCedDecoder.inspect(record.rawPayload).crc) {
                    GalileoCrc.MATCH -> stream.crcMatches += 1
                    GalileoCrc.MISMATCH -> stream.crcMismatches += 1
                    GalileoCrc.UNAVAILABLE -> stream.crcUnavailable += 1
                }
            } else {
                stream.crcUnavailable += 1
            }

            val timestamp = record.monotonicNs?.takeIf { it >= 0L } ?: return
            stream.timedRecordCount += 1
            stream.firstMonotonicNs = stream.firstMonotonicNs?.let { minOf(it, timestamp) } ?: timestamp
            stream.lastMonotonicNs = stream.lastMonotonicNs?.let { maxOf(it, timestamp) } ?: timestamp
        }

        fun finish(): GnssNavigationMessageTelemetrySummary {
            val telemetry = streams.values.map { stream ->
                val first = stream.firstMonotonicNs
                val last = stream.lastMonotonicNs
                val arrivalRate = if (stream.timedRecordCount >= 2 &&
                    first != null && last != null && last > first
                ) {
                    (stream.timedRecordCount - 1).toDouble() /
                        ((last - first).toDouble() / 1_000_000_000.0)
                } else {
                    null
                }
                val typeLabel = NavigationMessageFormat.fromAndroidType(stream.key.androidType)?.label
                    ?: stream.key.androidType?.let { "UNKNOWN_TYPE_0x${it.toString(16).uppercase()}" }
                    ?: "UNREADABLE_TYPE"
                NavigationStreamTelemetry(
                    sessionId = stream.key.sessionId,
                    androidType = stream.key.androidType,
                    formatLabel = typeLabel,
                    svid = stream.key.svid,
                    recordCount = stream.recordCount,
                    receiverParityPassedCount = stream.parityPassed,
                    receiverParityRebuiltCount = stream.parityRebuilt,
                    receiverParityUnknownCount = stream.parityUnknown,
                    decodedGalileoWordCount = stream.decoded,
                    decodeUnavailableCounts = stream.unavailable.toMap(),
                    crcMatches = stream.crcMatches,
                    crcMismatches = stream.crcMismatches,
                    crcUnavailable = stream.crcUnavailable,
                    observedWordTypes = stream.wordTypes.toList(),
                    firstMonotonicNs = first,
                    lastMonotonicNs = last,
                    arrivalRateHz = arrivalRate
                )
            }.sortedWith(
                compareBy<NavigationStreamTelemetry>({ it.sessionId }, { it.androidType ?: Int.MIN_VALUE },
                    { it.svid ?: Int.MIN_VALUE })
            )
            return GnssNavigationMessageTelemetrySummary(recordCount, telemetry)
        }
    }
}
