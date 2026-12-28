package horizon.observatory.resilience

import org.json.JSONArray
import org.json.JSONObject

/** Produces bounded, coordinate-free summaries for the in-app persisted event log. */
internal object InternalLogDetailsFormatter {
    private const val MAX_SUMMARY_CHARS = 800
    private const val MAX_FIELDS = 8
    private const val MAX_VALUE_CHARS = 120
    private val DISPLAYABLE_NAV_FIELDS = setOf(
        "Subframe",
        "TOW",
        "Message type",
        "String header value",
        "Word type",
        "WN (header field)",
        "TOW (header field)",
        "Page type",
        "TOWC",
        "Validation",
        "Page"
    )

    fun format(observationType: String, rawPayloadJson: String): String {
        val payload = runCatching { JSONObject(rawPayloadJson) }.getOrNull()
            ?: return "Persisted event payload is malformed."
        return when (observationType) {
            "ERROR_EVENT" -> formatError(payload)
            "SYSTEM_EVENT" -> formatSystemEvent(payload)
            else -> "Details unavailable for this log entry."
        }.take(MAX_SUMMARY_CHARS)
    }

    private fun formatError(payload: JSONObject): String {
        val source = payload.optString("source").boundedValue()
        val errorType = payload.optString("errorType").boundedValue()
        return listOfNotNull(
            source.takeIf(String::isNotBlank)?.let { "source=$it" },
            errorType.takeIf(String::isNotBlank)?.let { "error=$it" }
        ).joinToString(" · ").ifBlank { "Error recorded; message omitted from the bounded log view." }
    }

    private fun formatSystemEvent(payload: JSONObject): String {
        val event = payload.optString("event", "SYSTEM_EVENT")
        val details = payload.optJSONObject("details")
        return when (event) {
            "RESILIENCE_UPDATE" -> formatResilienceUpdate(details)
            "GNSS_NAVIGATION_MESSAGE_DIAGNOSTIC" -> formatNavigationDiagnostic(details)
            "GNSS_NAVIGATION_MESSAGE_DIAGNOSTICS_SUMMARY" -> formatNavigationSummary(details)
            "SESSION_STARTED" -> "Session started; capability snapshot recorded."
            "SESSION_STOPPING" -> "Session shutdown and finalization started."
            "SESSION_STOPPED" -> "Session stopped."
            else -> "Persisted event recorded; additional details omitted from the bounded log view."
        }.take(MAX_SUMMARY_CHARS)
    }

    private fun formatResilienceUpdate(details: JSONObject?): String {
        if (details == null) return "Resilience update recorded; structured details unavailable."
        val parts = buildList {
            details.optString("navigationState").takeIf(String::isNotBlank)
                ?.let { add("navigation=$it") }
            details.optString("interferenceState").takeIf(String::isNotBlank)
                ?.let { add("interference=$it") }
            details.optJSONObject("transition")?.let { transition ->
                val from = transition.optString("from").takeIf(String::isNotBlank) ?: "UNKNOWN"
                val to = transition.optString("to").takeIf(String::isNotBlank) ?: "UNKNOWN"
                add("transition=$from->$to")
            }
            details.optString("coastingRejection").takeIf(String::isNotBlank)
                ?.let { add("coasting=$it") }
            details.optJSONObject("estimate")?.let { estimate ->
                val kind = estimate.optString("fixKind").takeIf(String::isNotBlank) ?: "estimate"
                val state = estimate.optString("navigationState").takeIf(String::isNotBlank)
                val estimator = estimate.optString("estimator").takeIf(String::isNotBlank)
                add(buildString {
                    append("derived=$kind")
                    state?.let { append(" state=$it") }
                    estimator?.let { append(" estimator=${it.boundedValue()}") }
                })
            }
        }
        return parts.joinToString(" · ").ifBlank { "Resilience update recorded without displayable state fields." }
    }

    private fun formatNavigationDiagnostic(details: JSONObject?): String {
        if (details == null) return "Navigation diagnostic recorded; structured details unavailable."
        val parts = buildList {
            details.optString("signal").takeIf(String::isNotBlank)?.let { add(it.boundedValue()) }
            details.opt("svid")?.takeUnless { it == JSONObject.NULL }?.let { add("SVID ${it.toString().boundedValue()}") }
            details.optString("receiverParity").takeIf(String::isNotBlank)?.let { add("receiver parity=$it") }
            details.optString("localValidation").takeIf(String::isNotBlank)?.let { add("local=$it") }
            details.optString("summary").takeIf(String::isNotBlank)?.let { add(it.boundedValue()) }
            details.optJSONArray("decodedFields")?.let { fields ->
                addDecodedFields(fields)?.let { add(it) }
            }
        }
        return parts.joinToString(" · ").ifBlank { "Navigation diagnostic recorded without decoded fields." }
    }

    private fun formatNavigationSummary(details: JSONObject?): String {
        if (details == null) return "Navigation diagnostic summary unavailable."
        val observed = details.optInt("observedMessages", 0).coerceAtLeast(0)
        val emitted = details.optInt("detailEventsEmitted", 0).coerceAtLeast(0)
        val suppressed = details.optInt("detailEventsSuppressed", 0).coerceAtLeast(0)
        val status = details.optString("sessionMessageStatus", "UNKNOWN").boundedValue()
        val validations = details.optJSONObject("localValidationCounts")
        val validationSummary = validations?.let { counts ->
            NavigationMessageLocalValidation.entries
                .mapNotNull { state -> counts.optInt(state.name, 0).takeIf { it > 0 }?.let { "${state.name}=$it" } }
                .joinToString(", ")
        }.orEmpty()
        return buildString {
            append("status=$status · observed=$observed · details=$emitted emitted/$suppressed suppressed")
            if (validationSummary.isNotBlank()) append(" · local validation: $validationSummary")
        }
    }

    private fun addDecodedFields(fields: JSONArray): String? {
        val shown = (0 until minOf(fields.length(), MAX_FIELDS)).mapNotNull { index ->
            fields.optJSONObject(index)?.let { field ->
                val name = field.optString("name").boundedValue()
                val value = field.optString("value").boundedValue()
                if (name !in DISPLAYABLE_NAV_FIELDS || value.isBlank()) null else "$name=$value"
            }
        }
        return shown.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "fields: ")
    }

    private fun String.boundedValue(): String = take(MAX_VALUE_CHARS)
}
