package horizon.observatory.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DecisionLogFormatterTest {
    @Test
    fun aggregatesPersistedStateTrustAndReasonCountsWithoutUsingRawIdentifiers() {
        val entries = buildList {
            repeat(32) {
                add(
                    "SYSTEM_EVENT" to
                        """{"event":"RESILIENCE_UPDATE","details":{"navigationState":"FULL_GNSS","interferenceState":"NORMAL"}}"""
                )
            }
            add(
                "SYSTEM_EVENT" to
                    """{"event":"RESILIENCE_UPDATE","details":{"navigationState":"GNSS_DEGRADED","interferenceState":"DEGRADED","transition":{"from":"FULL_GNSS","to":"GNSS_DEGRADED"},"trustDecisions":[{"id":"private-id","decision":"DOWN_WEIGHT","reasons":["LOW_TEMPORALCONTINUITY","LOW_FRESHNESS"]},{"id":"private-id","decision":"REJECT","reasons":["LOW_SIGNALSTABILITY"]}],"sourceSequenceNumber":999,"estimate":{"latitudeDeg":37.4,"longitudeDeg":-122.1}}}"""
            )
            add(
                "SYSTEM_EVENT" to
                    """{"event":"RESILIENCE_UPDATE","details":{"navigationState":"GNSS_DEGRADED","interferenceState":"DEGRADED","transition":{"from":"GNSS_DEGRADED","to":"FULL_GNSS"},"trustDecisions":[{"id":"another-private-id","decision":"DOWN_WEIGHT","reasons":["LOW_TEMPORALCONTINUITY"]}]}}"""
            )
            repeat(4) {
                add(
                    "SYSTEM_EVENT" to
                        """{"event":"RESILIENCE_UPDATE","details":{"navigationState":"GNSS_DEGRADED","interferenceState":"DEGRADED","trustDecisions":[{"decision":"DOWN_WEIGHT","reasons":["LOW_FRESHNESS"]}]}}"""
                )
            }
            add("ERROR_EVENT" to """{"event":"RESILIENCE_UPDATE","details":{"navigationState":"SHOULD_NOT_COUNT"}}""")
        }

        val summary = DecisionLogFormatter.summarize(entries)

        assertEquals(38, summary.resilienceUpdateCount)
        assertEquals(mapOf("FULL_GNSS" to 32, "GNSS_DEGRADED" to 6), summary.navigationStates)
        assertEquals(mapOf("DEGRADED" to 6, "NORMAL" to 32), summary.interferenceStates)
        assertEquals(mapOf("FULL_GNSS → GNSS_DEGRADED" to 1, "GNSS_DEGRADED → FULL_GNSS" to 1), summary.transitions)
        assertEquals(mapOf("DOWN_WEIGHT" to 6, "REJECT" to 1), summary.trustActions)
        assertEquals(
            mapOf("LOW_FRESHNESS" to 5, "LOW_SIGNALSTABILITY" to 1, "LOW_TEMPORALCONTINUITY" to 2),
            summary.reasonCodeOccurrences
        )
        val rendered = summary.toString()
        assertEquals(false, rendered.contains("private-id"))
        assertEquals(false, rendered.contains("999"))
        assertEquals(false, rendered.contains("37.4"))
        assertEquals(false, rendered.contains("-122.1"))
    }

    @Test
    fun formatsPersistedResilienceStateTransitionAndDecisionReasons() {
        val result = DecisionLogFormatter.format(
            type = "SYSTEM_EVENT",
            rawPayloadJson = """{
                "event":"RESILIENCE_UPDATE",
                "details":{
                    "navigationState":"DEGRADED",
                    "interferenceState":"CLEAR",
                    "provenance":"PERSISTED",
                    "interferenceScore":0.72,
                    "interferenceEvidence":[{"name":"LOW_CN0","value":0.72,"weight":0.4}],
                    "transition":{"from":"FULL_GNSS","to":"DEGRADED"},
                    "trustDecisions":[
                        {"id":"private-source-id","decision":"DOWN_WEIGHT","reasons":["LOW_CN0","STALE"]}
                    ],
                    "sourceSequenceNumber":999,
                    "estimate":{"latitudeDeg":37.4,"longitudeDeg":-122.1},
                    "coastingRejection":"INSUFFICIENT_HISTORY"
                }
            }"""
        )

        assertEquals("RESILIENCE_UPDATE", result.title)
        assertEquals(
            "Navigation: DEGRADED · Interference: CLEAR · Provenance: PERSISTED · Interference score: 0.72 · Transition: FULL_GNSS → DEGRADED",
            result.summary
        )
        assertEquals(
            listOf(
                "LOW_CN0 contributed: 0.72",
                "Trust decision DOWN_WEIGHT — LOW_CN0, STALE",
                "Estimate withheld: INSUFFICIENT_HISTORY"
            ),
            result.reasons
        )
        val rendered = result.summary + result.reasons.joinToString()
        assertEquals(false, rendered.contains("private-source-id"))
        assertEquals(false, rendered.contains("999"))
        assertEquals(false, rendered.contains("37.4"))
        assertEquals(false, rendered.contains("-122.1"))
    }

    @Test
    fun preservesErrorsAndDoesNotInventMissingReasons() {
        val error = DecisionLogFormatter.format(
            "ERROR_EVENT",
            """{"source":"GnssSource","errorType":"IllegalStateException","message":"provider stopped"}"""
        )
        val sparse = DecisionLogFormatter.format(
            "SYSTEM_EVENT",
            """{"event":"RESILIENCE_UPDATE","details":{"navigationState":"UNKNOWN"}}"""
        )

        assertEquals("ERROR", error.title)
        assertEquals("Recorded error type: IllegalStateException", error.summary)
        assertEquals("Navigation: UNKNOWN", sparse.summary)
        assertEquals(emptyList<String>(), sparse.reasons)
    }

    @Test
    fun neverFallsBackToRenderingArbitraryPayloadThatMayContainLocationOrIdentifiers() {
        val result = DecisionLogFormatter.format(
            "SYSTEM_EVENT",
            """{"event":"LOCATION_UPDATE","details":{"latitude":37.4,"longitude":-122.1,"sessionId":"secret"}}"""
        )
        assertEquals("LOCATION_UPDATE", result.title)
        assertEquals("Persisted event; no structured decision summary is available.", result.summary)
        assertEquals(emptyList<String>(), result.reasons)
    }
}
