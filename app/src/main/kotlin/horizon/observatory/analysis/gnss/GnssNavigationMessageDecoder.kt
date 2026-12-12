package horizon.observatory.analysis.gnss

import org.json.JSONException
import org.json.JSONObject
import java.util.Base64

internal enum class NavigationMessageFormat(val androidType: Int, val label: String) {
    GPS_L1_CA(0x0101, "GPS L1 C/A"),
    BEIDOU_D1(0x0501, "BeiDou D1"),
    GALILEO_INAV(0x0601, "Galileo I/NAV");

    companion object {
        fun fromAndroidType(type: Int?): NavigationMessageFormat? =
            entries.firstOrNull { it.androidType == type }
    }
}

internal enum class NavigationReceiverParity(val label: String) {
    PASSED("Receiver parity passed"),
    REBUILT("Receiver rebuilt parity"),
    UNKNOWN("Receiver parity unavailable");

    companion object {
        fun fromAndroidStatus(status: Int?): NavigationReceiverParity = when (status) {
            1 -> PASSED
            2 -> REBUILT
            else -> UNKNOWN
        }
    }
}

internal data class GalileoGst(
    val weekNumberModulo4096: Int?,
    val timeOfWeekSeconds: Int
)

internal sealed interface NavigationWordResult {
    data class GalileoNominalWord(
        val wordType: Int,
        val iodNav: Int? = null,
        val gst: GalileoGst? = null
    ) : NavigationWordResult

    data class Unavailable(val reason: NavigationWordUnavailableReason) : NavigationWordResult
}

internal enum class NavigationWordUnavailableReason(val label: String) {
    RECORD_UNREADABLE("Navigation record is unreadable"),
    FORMAT_UNKNOWN("Navigation message type is unmapped"),
    DECODER_UNAVAILABLE("Word decoder unavailable for this format"),
    PARITY_UNKNOWN("Word decoding requires a receiver parity result"),
    PAYLOAD_MISSING("Navigation payload unavailable"),
    INVALID_BASE64("Navigation payload has invalid Base64"),
    INVALID_LENGTH("Galileo I/NAV requires a 29-byte payload"),
    LENGTH_MISMATCH("Recorded length differs from the payload length"),
    PAGE_PAIR_INVALID("I/NAV page parts have inconsistent headers"),
    ALERT_PAGE("I/NAV alert page")
}

internal data class NavigationMessageInspection(
    val androidType: Int?,
    val svid: Int?,
    val rawReceiverStatus: Int?,
    val messageId: Int?,
    val submessageId: Int?,
    val recordedLength: Int?,
    val format: NavigationMessageFormat?,
    val parity: NavigationReceiverParity,
    val word: NavigationWordResult
)

internal object GnssNavigationMessageDecoder {
    private const val GALILEO_INAV_BYTES = 29
    private const val GALILEO_INAV_MAX_BASE64_LENGTH = 40
    private const val EVEN_DATA_BITS = 112
    private const val ODD_HEADER_OFFSET = 114
    private const val PAGE_HEADER_BITS = 2
    private const val GST_SECONDS_PER_WEEK = 604_800

    fun inspect(rawPayloadJson: String): NavigationMessageInspection {
        val root = try {
            JSONObject(rawPayloadJson)
        } catch (_: JSONException) {
            null
        }
        val type = root?.opt("type") as? Int
        val status = root?.opt("status") as? Int
        val recordedLength = root?.opt("dataLength") as? Int
        val format = NavigationMessageFormat.fromAndroidType(type)
        val parity = NavigationReceiverParity.fromAndroidStatus(status)
        val word = when {
            root == null -> unavailable(NavigationWordUnavailableReason.RECORD_UNREADABLE)
            format == null -> unavailable(NavigationWordUnavailableReason.FORMAT_UNKNOWN)
            format != NavigationMessageFormat.GALILEO_INAV ->
                unavailable(NavigationWordUnavailableReason.DECODER_UNAVAILABLE)
            parity == NavigationReceiverParity.UNKNOWN ->
                unavailable(NavigationWordUnavailableReason.PARITY_UNKNOWN)
            else -> decodeGalileo(root.opt("dataBase64") as? String, recordedLength)
        }
        return NavigationMessageInspection(
            androidType = type,
            svid = root?.opt("svid") as? Int,
            rawReceiverStatus = status,
            messageId = root?.opt("messageId") as? Int,
            submessageId = root?.opt("submessageId") as? Int,
            recordedLength = recordedLength,
            format = format,
            parity = parity,
            word = word
        )
    }

    private fun decodeGalileo(encoded: String?, recordedLength: Int?): NavigationWordResult {
        if (encoded.isNullOrEmpty()) return unavailable(NavigationWordUnavailableReason.PAYLOAD_MISSING)
        if (encoded.length > GALILEO_INAV_MAX_BASE64_LENGTH) {
            return unavailable(NavigationWordUnavailableReason.INVALID_LENGTH)
        }
        val bytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            return unavailable(NavigationWordUnavailableReason.INVALID_BASE64)
        }
        if (recordedLength != null && recordedLength != bytes.size) {
            return unavailable(NavigationWordUnavailableReason.LENGTH_MISMATCH)
        }
        if (bytes.size != GALILEO_INAV_BYTES) return unavailable(NavigationWordUnavailableReason.INVALID_LENGTH)

        // Android packs two 114-bit parts, MSB first, with sync and tail bits removed.
        // Galileo OS SIS ICD 2.2 Table 38 puts the part and page type before each data segment.
        val evenPageType = bytes.bit(1)
        val oddPageType = bytes.bit(ODD_HEADER_OFFSET + 1)
        if (bytes.bit(0) != 0 || bytes.bit(ODD_HEADER_OFFSET) != 1 || evenPageType != oddPageType) {
            return unavailable(NavigationWordUnavailableReason.PAGE_PAIR_INVALID)
        }
        if (evenPageType == 1) return unavailable(NavigationWordUnavailableReason.ALERT_PAGE)

        val wordType = bytes.wordUnsigned(0, 6)
        val iodNav = if (wordType in 1..4) bytes.wordUnsigned(6, 10) else null
        // ICD Tables 46–47. Word 6 has TOW but no current GST week number.
        val gst = when (wordType) {
            5 -> bytes.gst(towOffset = 85, weekNumber = bytes.wordUnsigned(73, 12))
            6 -> bytes.gst(towOffset = 105, weekNumber = null)
            else -> null
        }
        return NavigationWordResult.GalileoNominalWord(wordType, iodNav, gst)
    }

    private fun ByteArray.gst(towOffset: Int, weekNumber: Int?): GalileoGst? {
        val tow = wordUnsigned(towOffset, 20)
        return if (tow < GST_SECONDS_PER_WEEK) GalileoGst(weekNumber, tow) else null
    }

    private fun ByteArray.wordUnsigned(offset: Int, length: Int): Int {
        var value = 0
        for (index in offset until offset + length) {
            val packedBit = if (index < EVEN_DATA_BITS) index + PAGE_HEADER_BITS else index + 2 * PAGE_HEADER_BITS
            value = (value shl 1) or bit(packedBit)
        }
        return value
    }

    private fun ByteArray.bit(index: Int): Int =
        (this[index / 8].toInt() ushr (7 - index % 8)) and 1

    private fun unavailable(reason: NavigationWordUnavailableReason) =
        NavigationWordResult.Unavailable(reason)
}

internal data class GstNavigationRecord(
    val sessionId: String,
    val monotonicNs: Long?,
    val payload: String
)

internal data class GstNavigationCandidate(
    val sessionId: String,
    val svid: Int,
    val weekNumberModulo4096: Int,
    val towSeconds: Int,
    val firstNs: Long,
    val lastNs: Long
)

internal data class GstNavigationSummary(
    val rows: Int,
    val crcMatches: Int,
    val crcMismatches: Int,
    val conflicts: Int,
    val candidates: List<GstNavigationCandidate>
)

/** Qualifies and associates Galileo I/NAV word 5 and word 6 GST timing fields.
 * This is bounded historical screening, not a live receiver-time or PVT claim.
 */
internal object GstNavigationAssembler {
    const val WINDOW_NS = 120_000_000_000L
    const val MAX_ROWS = 4096

    private data class Key(val session: String, val svid: Int)
    private data class Bucket(
        val start: Long,
        var last: Long,
        val word5: MutableSet<Pair<Int, Int>> = mutableSetOf(),
        val word6Tows: MutableSet<Int> = mutableSetOf()
    )

    fun screen(records: List<GstNavigationRecord>): GstNavigationSummary {
        require(records.size <= MAX_ROWS)
        val buckets = mutableMapOf<Key, Bucket>()
        val candidates = mutableListOf<GstNavigationCandidate>()
        var matches = 0
        var mismatches = 0
        var conflicts = 0

        fun finish(key: Key, bucket: Bucket) {
            if (bucket.word5.size != 1) {
                if (bucket.word5.size > 1) conflicts++
                return
            }
            val (week, tow) = bucket.word5.single()
            if (bucket.word6Tows.size != 1 || !bucket.word6Tows.contains(tow)) {
                if (bucket.word6Tows.size > 1) conflicts++
                return
            }
            candidates.add(
                GstNavigationCandidate(
                    key.session,
                    key.svid,
                    week,
                    tow,
                    bucket.start,
                    bucket.last
                )
            )
        }

        for (record in records.sortedWith(
            compareBy<GstNavigationRecord> { it.sessionId }.thenBy { it.monotonicNs }
        )) {
            val inspection = GnssNavigationMessageDecoder.inspect(record.payload)
            if (inspection.format != NavigationMessageFormat.GALILEO_INAV ||
                inspection.parity == NavigationReceiverParity.UNKNOWN
            ) continue

            val crcInspection = GalileoCedDecoder.inspect(record.payload)
            when (crcInspection.crc) {
                GalileoCrc.MATCH -> matches++
                GalileoCrc.MISMATCH -> {
                    mismatches++
                    continue
                }
                GalileoCrc.UNAVAILABLE -> continue
            }

            val nominal = inspection.word as? NavigationWordResult.GalileoNominalWord ?: continue
            val gst = nominal.gst ?: continue
            val svid = inspection.svid?.takeIf { it in 1..36 } ?: continue
            val timestamp = record.monotonicNs?.takeIf { it >= 0 } ?: continue
            if (record.sessionId.isBlank()) continue

            val key = Key(record.sessionId, svid)
            val previous = buckets[key]
            if (previous != null && timestamp - previous.start > WINDOW_NS) {
                finish(key, previous)
                buckets.remove(key)
            }
            val bucket = buckets.getOrPut(key) { Bucket(timestamp, timestamp) }
            bucket.last = timestamp
            when (nominal.wordType) {
                5 -> gst.weekNumberModulo4096?.let { bucket.word5.add(it to gst.timeOfWeekSeconds) }
                6 -> bucket.word6Tows.add(gst.timeOfWeekSeconds)
            }
        }

        buckets.forEach { (key, bucket) -> finish(key, bucket) }
        return GstNavigationSummary(records.size, matches, mismatches, conflicts, candidates)
    }
}
