package horizon.observatory.resilience

import android.location.GnssNavigationMessage
import horizon.observatory.export.NavigationMessageDocument
import horizon.observatory.export.NavigationMessageDocumentEntry
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

private const val MAX_DIAGNOSTIC_TEXT_CHARS = 160
private const val MAX_DIAGNOSTIC_FIELDS = 8
private const val MAX_NAV_PAYLOAD_JSON_CHARS = 8_192
private const val MAX_NAV_BASE64_CHARS = 5_464
private const val MAX_NAV_MESSAGE_BYTES = 4_096

internal enum class NavigationMessageLocalValidation {
    PARTIAL,
    INVALID,
    UNSUPPORTED,
    UNAVAILABLE,
    MALFORMED,
    MISSING
}

internal data class NavigationMessageDiagnostic(
    val messageType: Int?,
    val svid: Int?,
    val messageId: Int?,
    val submessageId: Int?,
    val receiverParity: String,
    val localValidation: NavigationMessageLocalValidation,
    val signal: String?,
    val summary: String,
    val decodedFields: List<Pair<String, String>>,
    val completeLocallyValidated: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject()
        .put("event", "GNSS_NAVIGATION_MESSAGE_DIAGNOSTIC")
        .put("messageType", messageType ?: JSONObject.NULL)
        .put("svid", svid ?: JSONObject.NULL)
        .put("messageId", messageId ?: JSONObject.NULL)
        .put("submessageId", submessageId ?: JSONObject.NULL)
        .put("receiverParity", receiverParity)
        .put("localValidation", localValidation.name)
        .put("signal", signal ?: JSONObject.NULL)
        .put("summary", summary.take(MAX_DIAGNOSTIC_TEXT_CHARS))
        .put("decodedFields", JSONArray().apply {
            decodedFields.take(MAX_DIAGNOSTIC_FIELDS).forEach { (name, value) ->
                put(JSONObject().put("name", name.take(MAX_DIAGNOSTIC_TEXT_CHARS))
                    .put("value", value.take(MAX_DIAGNOSTIC_TEXT_CHARS)))
            }
        })
        .put("completeLocallyValidated", completeLocallyValidated)
        .put("navigationImpact", "NONE")
        .put("influence", "DIAGNOSTICS_ONLY")
}

/**
 * Bounds event volume and retains only low-cardinality counters. Raw navigation bytes stay in their
 * acquisition rows; these internal diagnostics contain no raw payload and cannot affect a fix.
 */
internal class NavigationMessageDiagnosticsLedger(
    private val maxDetailEvents: Int = MAX_NAV_DIAGNOSTIC_EVENTS
) {
    private var observed = 0L
    private var emitted = 0L
    private var suppressed = 0L
    private val parityCounts = linkedMapOf<String, Long>()
    private val validationCounts = linkedMapOf<NavigationMessageLocalValidation, Long>()

    init {
        require(maxDetailEvents >= 0)
    }

    fun reset() {
        observed = 0
        emitted = 0
        suppressed = 0
        parityCounts.clear()
        validationCounts.clear()
    }

    fun record(diagnostic: NavigationMessageDiagnostic): JSONObject? {
        observed = observed.incrementSaturated()
        parityCounts[diagnostic.receiverParity] =
            (parityCounts[diagnostic.receiverParity] ?: 0L).incrementSaturated()
        validationCounts[diagnostic.localValidation] =
            (validationCounts[diagnostic.localValidation] ?: 0L).incrementSaturated()
        if (emitted >= maxDetailEvents.toLong()) {
            suppressed = suppressed.incrementSaturated()
            return null
        }
        emitted = emitted.incrementSaturated()
        return diagnostic.toJson()
    }

    fun summary(): JSONObject = JSONObject()
        .put("event", "GNSS_NAVIGATION_MESSAGE_DIAGNOSTICS_SUMMARY")
        .put("observedMessages", observed)
        .put("detailEventsEmitted", emitted)
        .put("detailEventsSuppressed", suppressed)
        .put("sessionMessageStatus", if (observed == 0L) "MISSING" else "RECEIVED")
        .put("receiverParityCounts", JSONObject().apply {
            parityCounts.forEach { (status, count) -> put(status, count) }
        })
        .put("localValidationCounts", JSONObject().apply {
            NavigationMessageLocalValidation.entries.forEach { status ->
                put(status.name, validationCounts[status] ?: 0L)
            }
        })
        .put("completeLocallyValidatedMessages", 0)
        .put("navigationImpact", "NONE")
        .put("influence", "DIAGNOSTICS_ONLY")

    companion object {
        const val MAX_NAV_DIAGNOSTIC_EVENTS = 128
    }

    private fun Long.incrementSaturated(): Long = if (this == Long.MAX_VALUE) this else this + 1L
}

internal object ConstellationNavDecoder {
    data class Result(
        val signal: String,
        val detail: String,
        val decodedFields: List<Pair<String, String>> = emptyList(),
        val decodeStatus: String = "PARTIAL"
    )

    enum class ReceiverParityStatus(val label: String) {
        PASSED("receiver parity passed"),
        REBUILT("receiver parity rebuilt"),
        UNKNOWN("receiver parity unknown")
    }

    private val hamming = intArrayOf(
        0xBB1F3480.toInt(), 0x5D8F9A40, 0xAEC7CD00.toInt(),
        0x5763E680, 0x6BB1F340, 0x8B7A89C0.toInt()
    )

    fun receiverParityStatus(status: Int): ReceiverParityStatus = when (status) {
        GnssNavigationMessage.STATUS_PARITY_PASSED -> ReceiverParityStatus.PASSED
        GnssNavigationMessage.STATUS_PARITY_REBUILT -> ReceiverParityStatus.REBUILT
        else -> ReceiverParityStatus.UNKNOWN
    }

    fun diagnosePayload(payloadJson: String): NavigationMessageDiagnostic {
        if (payloadJson.length > MAX_NAV_PAYLOAD_JSON_CHARS) {
            return malformedDiagnostic("navigation payload metadata exceeded the bounded input size")
        }
        val payload = runCatching { JSONObject(payloadJson) }.getOrNull()
            ?: return malformedDiagnostic("navigation payload metadata is malformed")
        val type = payload.intOrNull("type")
        val status = payload.intOrNull("status")
        val dataBase64 = (payload.opt("dataBase64") as? String)?.takeIf(String::isNotBlank)
        val receiverParity = status?.let { receiverParityStatus(it).name } ?: "MISSING"
        val svid = payload.intOrNull("svid")
        val messageId = payload.intOrNull("messageId")
        val submessageId = payload.intOrNull("submessageId")
        if (type == null || dataBase64 == null) {
            return NavigationMessageDiagnostic(
                type, svid, messageId, submessageId, receiverParity,
                NavigationMessageLocalValidation.MISSING, null,
                "message type or payload bytes are missing", emptyList()
            )
        }
        if (dataBase64.length > MAX_NAV_BASE64_CHARS) {
            return NavigationMessageDiagnostic(
                type, svid, messageId, submessageId, receiverParity,
                NavigationMessageLocalValidation.MALFORMED, null,
                "navigation payload exceeded the bounded byte limit", emptyList()
            )
        }
        val bytes = runCatching { Base64.getDecoder().decode(dataBase64) }.getOrNull()
            ?: return NavigationMessageDiagnostic(
                type, svid, messageId, submessageId, receiverParity,
                NavigationMessageLocalValidation.MALFORMED, null,
                "navigation payload encoding is malformed", emptyList()
            )
        if (bytes.size > MAX_NAV_MESSAGE_BYTES) {
            return NavigationMessageDiagnostic(
                type, svid, messageId, submessageId, receiverParity,
                NavigationMessageLocalValidation.MALFORMED, null,
                "navigation payload exceeded the bounded byte limit", emptyList()
            )
        }
        val decoded = decode(type, bytes)
        val validation = when (decoded.decodeStatus) {
            "PARTIAL" -> NavigationMessageLocalValidation.PARTIAL
            "INVALID" -> NavigationMessageLocalValidation.INVALID
            "UNSUPPORTED" -> NavigationMessageLocalValidation.UNSUPPORTED
            "UNAVAILABLE" -> NavigationMessageLocalValidation.UNAVAILABLE
            else -> NavigationMessageLocalValidation.MALFORMED
        }
        return NavigationMessageDiagnostic(
            type, svid, messageId, submessageId, receiverParity, validation,
            decoded.signal, decoded.detail.take(MAX_DIAGNOSTIC_TEXT_CHARS),
            decoded.decodedFields.take(MAX_DIAGNOSTIC_FIELDS)
        )
    }

    private fun malformedDiagnostic(summary: String) = NavigationMessageDiagnostic(
        null, null, null, null, "MISSING",
        NavigationMessageLocalValidation.MALFORMED, null, summary, emptyList()
    )

    private fun JSONObject.intOrNull(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        val value = opt(key) as? Number ?: return null
        return value.toLong().takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
    }

    fun navigationMessageIdentity(messageId: Int, submessageId: Int): String =
        "messageId=$messageId · submessageId=$submessageId"

    private fun lnavData(word: Int, previousWord: Int): Int? {
        val d30 = previousWord and 1
        val full = (((previousWord ushr 1) and 1) shl 31) or (d30 shl 30) or word
        for (flip in intArrayOf(0x3FFFFFC0 * d30, 0)) {
            val candidate = full xor flip
            var parity = 0
            for (mask in hamming) {
                parity = (parity shl 1) or (Integer.bitCount(candidate and mask) and 1)
            }
            if (parity == (word and 0x3F)) return (candidate ushr 6) and 0xFFFFFF
        }
        return null
    }

    fun decode(type: Int, data: ByteArray): Result {
        if (data.isEmpty()) {
            return Result(signalName(type), "unavailable: empty navigation payload", decodeStatus = "UNAVAILABLE")
        }

        fun bits(at: Int, width: Int): Int =
            (at until at + width).fold(0) { value, bit ->
                (value shl 1) or ((data[bit / 8].toInt() ushr (7 - bit % 8)) and 1)
            }

        fun word(index: Int): Int = bits(index * 32 + 2, 30)
        fun frame(signal: String, minBytes: Int, read: () -> Result): Result =
            if (data.size < minBytes) {
                Result(signal, "unavailable: short message (${data.size} bytes; $minBytes bytes required)", decodeStatus = "UNAVAILABLE")
            } else {
                read()
            }

        return when (type) {
            0x0101, 0x0401 -> {
                val signal = signalName(type)
                frame(signal, 40) {
                    val how = lnavData(word(1), word(0))
                    when {
                        word(0) ushr 22 != 0x8B ->
                            Result(signal, "bad preamble", decodeStatus = "INVALID")
                        how == null ->
                            Result(signal, "parity failed", decodeStatus = "INVALID")
                        else -> {
                            val subframe = (how ushr 2) and 7
                            val towSeconds = ((how ushr 7) and 0x1FFFF) * 6
                            Result(
                                signal,
                                "subframe $subframe · TOW $towSeconds s · partial/local HOW parity check",
                                listOf(
                                    "Subframe" to subframe.toString(),
                                    "TOW" to "$towSeconds s",
                                    "Validation" to "TLM preamble and HOW parity only; partial/local check"
                                )
                            )
                        }
                    }
                }
            }
            0x0102, 0x0103 -> {
                val signal = signalName(type)
                frame(signal, 38) {
                    if (bits(0, 8) != 0x8B) {
                        Result(signal, "bad preamble", decodeStatus = "INVALID")
                    } else {
                        val messageType = bits(14, 6)
                        val towSeconds = bits(20, 17) * 6
                        Result(
                            signal,
                            "message type $messageType · TOW $towSeconds s",
                            listOf("Message type" to messageType.toString(), "TOW" to "$towSeconds s")
                        )
                    }
                }
            }
            0x0201 -> frame(signalName(type), 32) {
                if (bits(0, 8) !in listOf(0x53, 0x9A, 0xC6)) {
                    Result(signalName(type), "bad preamble", decodeStatus = "INVALID")
                } else {
                    val messageType = bits(8, 6)
                    Result(
                        signalName(type),
                        "message type $messageType",
                        listOf("Message type" to messageType.toString())
                    )
                }
            }
            0x0301 -> frame(signalName(type), 11) {
                val stringNumber = bits(1, 4)
                Result(
                    signalName(type),
                    "string header value $stringNumber; 85-bit string not decoded",
                    listOf("String header value" to stringNumber.toString())
                )
            }
            0x0501 -> Result(
                signalName(type),
                "unsupported: BeiDou D1 frame fields unavailable; no shared D1/D2 layout assumed",
                decodeStatus = "UNSUPPORTED"
            )
            0x0502 -> Result(
                signalName(type),
                "unsupported: BeiDou D2 frame fields unavailable; no shared D1/D2 layout assumed",
                decodeStatus = "UNSUPPORTED"
            )
            0x0601 -> frame(signalName(type), 29) {
                val wordType = bits(2, 6)
                if (bits(1, 1) == 1) {
                    Result(signalName(type), "alert page", listOf("Page" to "alert"))
                } else if (wordType == 5) {
                    val week = bits(75, 12)
                    val tow = bits(87, 20)
                    Result(
                        signalName(type),
                        "word type 5 · WN $week · TOW $tow s",
                        listOf(
                            "Word type" to "5",
                            "WN (header field)" to week.toString(),
                            "TOW (header field)" to "$tow s"
                        )
                    )
                } else {
                    Result(
                        signalName(type),
                        "word type $wordType",
                        listOf("Word type" to wordType.toString())
                    )
                }
            }
            0x0602 -> frame(signalName(type), 30) {
                val pageType = bits(0, 6)
                Result(signalName(type), "page type $pageType", listOf("Page type" to pageType.toString()))
            }
            // Android HAL defines a complete legacy NavIC L5 C/A subframe as 10 × 30-bit words in 40 bytes.
            0x0701 -> frame(signalName(type), 40) {
                val subframe = bits(27, 2) + 1
                val towc = bits(8, 17) * 12
                Result(
                    signalName(type),
                    "subframe $subframe · TOWC $towc s",
                    listOf("Subframe" to subframe.toString(), "TOWC" to "$towc s")
                )
            }
            0x0104, 0x0503, 0x0504, 0x0702, 0x0703 -> Result(
                signalName(type),
                "unsupported decoder format; fields unavailable",
                decodeStatus = "UNSUPPORTED"
            )
            else -> Result(
                signalName(type),
                "unknown navigation message type; fields unavailable",
                decodeStatus = "UNSUPPORTED"
            )
        }
    }

    fun toDocumentEntry(
        type: Int,
        svid: Int,
        messageId: Int,
        submessageId: Int,
        status: Int,
        data: ByteArray,
        callbackReceivedAtUtcMs: Long
    ): NavigationMessageDocumentEntry {
        val decoded = decode(type, data)
        return NavigationMessageDocumentEntry(
            callbackReceivedAtUtcMs = callbackReceivedAtUtcMs,
            constellation = constellationName(type),
            svid = svid,
            messageType = "${decoded.signal} (Android type=$type)",
            messageId = messageId.toString(),
            submessageId = submessageId.toString(),
            receiverParityStatus = "${receiverParityStatus(status).label} ($status)",
            decodeStatus = decoded.decodeStatus,
            decodedFields = decoded.decodedFields,
            rawDataHex = data.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
        )
    }

    fun reportDocument(
        entries: List<NavigationMessageDocumentEntry>,
        generatedAtUtcMs: Long
    ): NavigationMessageDocument = NavigationMessageDocument(
        generatedAtUtcMs = generatedAtUtcMs,
        entries = entries.toList(),
        coverageNotes = COVERAGE_NOTES
    )

    private fun signalName(type: Int): String = when (type) {
        0x0101 -> "GPS L1 C/A"
        0x0102 -> "GPS L2 CNAV"
        0x0103 -> "GPS L5 CNAV"
        0x0104 -> "GPS L1C CNAV-2"
        0x0201 -> "SBAS L1"
        0x0301 -> "GLONASS L1"
        0x0401 -> "QZSS L1 C/A"
        0x0501 -> "BeiDou D1"
        0x0502 -> "BeiDou D2"
        0x0503 -> "BeiDou CNAV-1"
        0x0504 -> "BeiDou CNAV-2"
        0x0601 -> "Galileo I/NAV"
        0x0602 -> "Galileo F/NAV"
        0x0701 -> "NavIC L5 C/A"
        0x0702 -> "NavIC L5"
        0x0703 -> "NavIC L1"
        else -> "Type $type"
    }

    private fun constellationName(type: Int): String = when (type ushr 8) {
        1 -> "GPS"
        2 -> "SBAS"
        3 -> "GLONASS"
        4 -> "QZSS"
        5 -> "BeiDou"
        6 -> "Galileo"
        7 -> "NavIC"
        else -> "Unknown"
    }

    private val COVERAGE_NOTES = listOf(
        "Header-level decoding only; ephemeris, clock corrections, health, almanac, ionosphere, and UTC parameters are not decoded.",
        "GPS L1 C/A checks the TLM preamble and HOW parity only; this is a partial/local check, not full-subframe parity validation.",
        "Galileo I/NAV page parts are not assembled across callbacks; WN/TOW are header-field extractions, not a validated navigation solution.",
        "BeiDou D1 and D2 frame layouts are not decoded by this implementation; no shared D1/D2 field assumptions are made.",
        "GLONASS display is limited to a string header value; the complete 85-bit string is not decoded.",
        "Receiver parity status and Android message identifiers are retained as reported metadata, not independent decoder validation.",
        "Synthetic unit fixtures exercise GPS L1 C/A, GPS L2/L5 CNAV, SBAS, QZSS, GLONASS, Galileo I/NAV/F/NAV, and NavIC L5 C/A header branches; they are not official-ICD known-answer vectors.",
        "BeiDou D1/D2, GPS CNAV-2, BeiDou CNAV-1/CNAV-2, and newer NavIC L5/L1 (Android types 0x0702/0x0703) are unsupported by this parser.",
        "The listed UTC time is callback receipt time, not the satellite navigation-message epoch."
    )

}
