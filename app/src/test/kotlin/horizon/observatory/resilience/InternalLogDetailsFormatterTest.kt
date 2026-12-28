package horizon.observatory.resilience

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InternalLogDetailsFormatterTest {
    @Test
    fun resilienceSummaryShowsStateWithoutExposingEstimateCoordinates() {
        val details = JSONObject()
            .put("navigationState", "COASTING_ESTIMATE")
            .put("interferenceState", "DEGRADED")
            .put("transition", JSONObject().put("from", "GNSS_LOST").put("to", "COASTING_ESTIMATE"))
            .put(
                "estimate",
                JSONObject()
                    .put("latitudeDeg", 41.123456)
                    .put("longitudeDeg", -72.654321)
                    .put("altitudeM", 99.0)
                    .put("navigationState", "COASTING_ESTIMATE")
                    .put("fixKind", "SHORT_HORIZON_ESTIMATE")
                    .put("estimator", "DEAD_RECKONING")
            )
        val summary = formatSystemEvent("RESILIENCE_UPDATE", details)

        assertTrue(summary.contains("navigation=COASTING_ESTIMATE"))
        assertTrue(summary.contains("transition=GNSS_LOST->COASTING_ESTIMATE"))
        assertTrue(summary.contains("derived=SHORT_HORIZON_ESTIMATE"))
        assertFalse(summary.contains("latitude"))
        assertFalse(summary.contains("longitude"))
        assertFalse(summary.contains("41.123456"))
        assertFalse(summary.contains("-72.654321"))
        assertFalse(summary.contains("99.0"))
    }

    @Test
    fun decoderSummaryKeepsValidationAndDecodedHeadersButOmitsRawPayload() {
        val details = JSONObject()
            .put("signal", "GPS L1 C/A")
            .put("svid", 7)
            .put("receiverParity", "REBUILT")
            .put("localValidation", "PARTIAL")
            .put("summary", "partial/local HOW parity check")
            .put("decodedFields", JSONArray().put(JSONObject().put("name", "TOW").put("value", "60 s")))
            .put("rawDataHex", "DEADBEEF")
            .put("dataBase64", "c2VjcmV0")
        val summary = formatSystemEvent("GNSS_NAVIGATION_MESSAGE_DIAGNOSTIC", details)

        assertTrue(summary.contains("GPS L1 C/A"))
        assertTrue(summary.contains("SVID 7"))
        assertTrue(summary.contains("receiver parity=REBUILT"))
        assertTrue(summary.contains("local=PARTIAL"))
        assertTrue(summary.contains("TOW=60 s"))
        assertFalse(summary.contains("DEADBEEF"))
        assertFalse(summary.contains("c2VjcmV0"))
    }

    @Test
    fun logDetailAndErrorMessageAreBoundedAndDoNotEchoArbitraryPayload() {
        val hugeText = "private-value-".repeat(2_000)
        val event = JSONObject()
            .put("event", "GNSS_NAVIGATION_MESSAGE_DIAGNOSTIC")
            .put("details", JSONObject().put("summary", hugeText))
        val formatted = InternalLogDetailsFormatter.format("SYSTEM_EVENT", event.toString())
        val error = InternalLogDetailsFormatter.format(
            "ERROR_EVENT",
            JSONObject()
                .put("source", "RawSource")
                .put("errorType", "IllegalStateException")
                .put("message", "coordinates 41.123456,-72.654321")
                .toString()
        )

        assertTrue(formatted.length <= 800)
        assertFalse(error.contains("41.123456"))
        assertFalse(error.contains("-72.654321"))
        assertFalse(error.contains("coordinates"))
        assertTrue(error.contains("source=RawSource"))
        assertTrue(error.contains("error=IllegalStateException"))
    }

    @Test
    fun malformedAndGenericEventsHaveExplicitBoundedSummaries() {
        assertTrue(InternalLogDetailsFormatter.format("SYSTEM_EVENT", "{").contains("malformed"))

        val generic = JSONObject()
            .put("event", "GNSS_ASSISTANCE_COMMAND_REQUEST")
            .put("details", JSONObject().put("latitude", 41.0).put("longitude", -72.0))
        val summary = InternalLogDetailsFormatter.format("SYSTEM_EVENT", generic.toString())

        assertTrue(summary.contains("additional details omitted"))
        assertFalse(summary.contains("41.0"))
        assertFalse(summary.contains("-72.0"))
    }

    private fun formatSystemEvent(event: String, details: JSONObject): String =
        InternalLogDetailsFormatter.format(
            "SYSTEM_EVENT",
            JSONObject().put("event", event).put("details", details).toString()
        )
}
