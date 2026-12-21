package horizon.observatory.ui

import horizon.observatory.resilience.CoastingPolicy
import horizon.observatory.resilience.ResilientFixKind
import org.json.JSONObject

data class DecisionLogDisplay(
    val title: String,
    val summary: String,
    val reasons: List<String> = emptyList()
)

data class DecisionLogDecisionSummary(
    val resilienceUpdateCount: Int,
    val shortHorizonEstimateCount: Int,
    val coastingRejectionCount: Int,
    val navigationStates: Map<String, Int>,
    val interferenceStates: Map<String, Int>,
    val transitions: Map<String, Int>,
    val trustActions: Map<String, Int>,
    val reasonCodeOccurrences: Map<String, Int>
)

/** Formats only persisted event fields; absent decision details remain absent. */
object DecisionLogFormatter {
    fun summarize(entries: List<Pair<String, String>>): DecisionLogDecisionSummary {
        val navigationStates = linkedMapOf<String, Int>()
        val interferenceStates = linkedMapOf<String, Int>()
        val transitions = linkedMapOf<String, Int>()
        val trustActions = linkedMapOf<String, Int>()
        val reasonCodes = linkedMapOf<String, Int>()
        var updateCount = 0
        var estimateCount = 0
        var rejectionCount = 0

        entries.forEach { (type, rawPayloadJson) ->
            if (type != "SYSTEM_EVENT") return@forEach
            val payload = runCatching { JSONObject(rawPayloadJson) }.getOrNull() ?: return@forEach
            if (payload.optString("event") != "RESILIENCE_UPDATE") return@forEach
            val details = payload.optJSONObject("details") ?: return@forEach
            updateCount += 1
            if (details.shortHorizonEstimate() != null) estimateCount += 1
            if (details.coastingRejection() != null) rejectionCount += 1
            details.optString("navigationState").takeIf(String::isNotBlank)?.let {
                navigationStates.increment(it)
            }
            details.optString("interferenceState").takeIf(String::isNotBlank)?.let {
                interferenceStates.increment(it)
            }
            details.optJSONObject("transition")?.let { transition ->
                val from = transition.optString("from")
                val to = transition.optString("to")
                if (from.isNotBlank() && to.isNotBlank()) transitions.increment("$from → $to")
            }
            details.optJSONArray("trustDecisions")?.let { decisions ->
                for (index in 0 until decisions.length()) {
                    val decision = decisions.optJSONObject(index) ?: continue
                    decision.optString("decision").takeIf(String::isNotBlank)?.let {
                        trustActions.increment(it)
                    }
                    decision.optJSONArray("reasons")?.let { reasons ->
                        for (reasonIndex in 0 until reasons.length()) {
                            reasons.optString(reasonIndex).takeIf(String::isNotBlank)?.let {
                                reasonCodes.increment(it)
                            }
                        }
                    }
                }
            }
        }

        return DecisionLogDecisionSummary(
            resilienceUpdateCount = updateCount,
            shortHorizonEstimateCount = estimateCount,
            coastingRejectionCount = rejectionCount,
            navigationStates = navigationStates.toSortedMap(),
            interferenceStates = interferenceStates.toSortedMap(),
            transitions = transitions.toSortedMap(),
            trustActions = trustActions.toSortedMap(),
            reasonCodeOccurrences = reasonCodes.toSortedMap()
        )
    }

    fun format(type: String, rawPayloadJson: String): DecisionLogDisplay {
        val payload = runCatching { JSONObject(rawPayloadJson) }.getOrNull()
        if (type == "ERROR_EVENT") {
            val errorType = payload?.optString("errorType")?.takeIf(String::isNotBlank)
            return DecisionLogDisplay(
                title = "ERROR",
                summary = errorType?.let { "Recorded error type: $it" } ?: "Error recorded; type unavailable."
            )
        }

        val event = payload?.optString("event")?.takeIf(String::isNotBlank) ?: type
        val details = payload?.optJSONObject("details")
        if (type != "SYSTEM_EVENT" || event != "RESILIENCE_UPDATE" || details == null) {
            return DecisionLogDisplay(
                title = event,
                summary = "Persisted event; no structured decision summary is available."
            )
        }

        val summary = buildList {
            details.optString("navigationState").takeIf(String::isNotBlank)?.let { add("Navigation: $it") }
            details.optString("interferenceState").takeIf(String::isNotBlank)?.let { add("Interference: $it") }
            details.optString("provenance").takeIf(String::isNotBlank)?.let { add("Provenance: $it") }
            details.shortHorizonEstimate()?.let { estimate ->
                // The event records a candidate before the separate snapshot publication gate.
                add("Short-horizon estimate recorded")
                if (estimate.opt("estimator") == CoastingPolicy.ESTIMATOR_ID) {
                    add("Dead reckoning by constant velocity (provisional, no IMU integration)")
                }
                (estimate.opt("anchorAgeMs") as? Number)?.toLong()?.takeIf { it >= 0L }
                    ?.let { add("Time since source fix: $it ms") }
                (estimate.opt("horizontalUncertaintyM") as? Number)?.toDouble()
                    ?.takeIf { it.isFinite() && it >= 0.0 }
                    ?.let { add("Reported horizontal uncertainty: $it m") }
            }
            details.opt("interferenceScore")
                ?.takeIf { it is Number && it.toDouble().isFinite() }
                ?.let { add("Interference score: ${it as Number}") }
            details.optJSONObject("transition")?.let { transition ->
                val from = transition.optString("from")
                val to = transition.optString("to")
                if (from.isNotBlank() || to.isNotBlank()) add("Transition: ${from.ifBlank { "UNKNOWN" }} → ${to.ifBlank { "UNKNOWN" }}")
            }
        }.ifEmpty { listOf("Persisted resilience update; no state summary fields recorded.") }

        val reasons = buildList {
            details.optJSONArray("interferenceEvidence")?.let { evidence ->
                for (index in 0 until evidence.length()) {
                    val item = evidence.optJSONObject(index) ?: continue
                    val name = item.optString("name").takeIf(String::isNotBlank) ?: continue
                    val value = item.opt("value")?.takeIf { it is Number && it.toDouble().isFinite() }
                    add(if (value == null) "$name contributed (value unavailable)" else "$name contributed: $value")
                }
            }
            val trust = details.optJSONArray("trustDecisions")
            if (trust != null) {
                for (index in 0 until trust.length()) {
                    val decision = trust.optJSONObject(index) ?: continue
                    val action = decision.optString("decision").ifBlank { "UNKNOWN" }
                    val why = decision.optJSONArray("reasons")
                    val reasonText = if (why == null || why.length() == 0) {
                        "reason unavailable"
                    } else {
                        (0 until why.length()).mapNotNull { why.optString(it).takeIf(String::isNotBlank) }
                            .joinToString(", ").ifBlank { "reason unavailable" }
                    }
                    add("Trust decision $action — $reasonText")
                }
            }
            details.coastingRejection()?.let {
                add("Estimate withheld: $it")
            }
        }
        return DecisionLogDisplay(event, summary.joinToString(" · "), reasons)
    }

    // State and transition rows can exist without a new estimate. Never infer one from provenance.
    private fun JSONObject.shortHorizonEstimate(): JSONObject? =
        optJSONObject("estimate")?.takeIf { it.opt("fixKind") == ResilientFixKind.SHORT_HORIZON_ESTIMATE.name }

    private fun JSONObject.coastingRejection(): String? =
        (opt("coastingRejection") as? String)?.takeIf(String::isNotBlank)

    private fun MutableMap<String, Int>.increment(key: String) {
        this[key] = (this[key] ?: 0) + 1
    }
}
