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
        val streams = records.groupBy { record ->
            val inspection = GnssNavigationMessageDecoder.inspect(record.rawPayload)
            Key(record.sessionId, inspection.androidType, inspection.svid)
        }.map { (key, rows) ->
            var parityPassed = 0
            var parityRebuilt = 0
            var parityUnknown = 0
            var decoded = 0
            var crcMatches = 0
            var crcMismatches = 0
            var crcUnavailable = 0
            val unavailable = sortedMapOf<String, Int>()
            val wordTypes = sortedSetOf<Int>()

            rows.forEach { row ->
                val inspection = GnssNavigationMessageDecoder.inspect(row.rawPayload)
                when (inspection.parity) {
                    NavigationReceiverParity.PASSED -> parityPassed++
                    NavigationReceiverParity.REBUILT -> parityRebuilt++
                    NavigationReceiverParity.UNKNOWN -> parityUnknown++
                }
                when (val word = inspection.word) {
                    is NavigationWordResult.GalileoNominalWord -> {
                        decoded++
                        wordTypes += word.wordType
                    }
                    is NavigationWordResult.Unavailable ->
                        unavailable[word.reason.name] = (unavailable[word.reason.name] ?: 0) + 1
                }
                if (inspection.format == NavigationMessageFormat.GALILEO_INAV) {
                    when (GalileoCedDecoder.inspect(row.rawPayload).crc) {
                        GalileoCrc.MATCH -> crcMatches++
                        GalileoCrc.MISMATCH -> crcMismatches++
                        GalileoCrc.UNAVAILABLE -> crcUnavailable++
                    }
                } else {
                    crcUnavailable++
                }
            }

            val timestamps = rows.mapNotNull { it.monotonicNs }.filter { it >= 0L }
            val first = timestamps.minOrNull()
            val last = timestamps.maxOrNull()
            val arrivalRate = if (timestamps.size >= 2 && first != null && last != null && last > first) {
                (timestamps.size - 1).toDouble() / ((last - first).toDouble() / 1_000_000_000.0)
            } else {
                null
            }
            val typeLabel = NavigationMessageFormat.fromAndroidType(key.androidType)?.label
                ?: key.androidType?.let { "UNKNOWN_TYPE_0x${it.toString(16).uppercase()}" }
                ?: "UNREADABLE_TYPE"
            NavigationStreamTelemetry(
                sessionId = key.sessionId,
                androidType = key.androidType,
                formatLabel = typeLabel,
                svid = key.svid,
                recordCount = rows.size,
                receiverParityPassedCount = parityPassed,
                receiverParityRebuiltCount = parityRebuilt,
                receiverParityUnknownCount = parityUnknown,
                decodedGalileoWordCount = decoded,
                decodeUnavailableCounts = unavailable.toMap(),
                crcMatches = crcMatches,
                crcMismatches = crcMismatches,
                crcUnavailable = crcUnavailable,
                observedWordTypes = wordTypes.toList(),
                firstMonotonicNs = first,
                lastMonotonicNs = last,
                arrivalRateHz = arrivalRate
            )
        }.sortedWith(
            compareBy<NavigationStreamTelemetry>({ it.sessionId }, { it.androidType ?: Int.MIN_VALUE },
                { it.svid ?: Int.MIN_VALUE })
        )
        return GnssNavigationMessageTelemetrySummary(records.size, streams)
    }
}
