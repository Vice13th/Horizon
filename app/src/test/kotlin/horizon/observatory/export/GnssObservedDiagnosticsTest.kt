package horizon.observatory.export

import horizon.observatory.storage.entity.ObservationEntity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GnssObservedDiagnosticsTest {
    private fun observation(sequence: Long, type: String, payload: String, monotonicNs: Long?) =
        ObservationEntity(
            sessionId = "session-1",
            sequenceNumber = sequence,
            timestampUtcMs = 1_760_000_000_000L + sequence,
            monotonicTimestampNs = monotonicNs,
            type = type,
            provider = "TEST",
            rawPayloadJson = payload
        )

    @Test
    fun exportedShapeIncludesObservedScopeAndExplicitUnknownStatusIdentities() {
        val builder = GnssObservedDiagnosticsBuilder()
        builder.append(observation(
            1,
            "GNSS_STATUS",
            """{"satellites":[
                {"constellationType":1,"svid":3,"cn0DbHz":22.0,"usedInFix":true,"carrierFrequencyHz":1575420000.0},
                {"constellationType":99,"svid":8,"cn0DbHz":25.0,"usedInFix":false},
                {"constellationType":99,"svid":8,"cn0DbHz":0.0,"usedInFix":false},
                {"constellationType":1,"svid":99,"cn0DbHz":20.0,"usedInFix":false}
            ]}""",
            5_000_000_000L
        ))

        val json = builder.finish().toJson()
        assertEquals("GNSS_OBSERVED_DIAGNOSTICS", json.getString("artifactType"))
        assertEquals("OBSERVED", json.getString("evidenceStatus"))
        assertTrue(json.getBoolean("diagnosticOnly"))
        assertEquals("PERSISTED_SESSION_ROWS_ONLY", json.getString("scope"))

        val discovery = json.getJSONObject("identityDiscovery")
        assertEquals("GNSS_STATUS", discovery.getString("sourceObservationType"))
        assertEquals(1, discovery.getInt("statusObservationRows"))
        assertEquals(4, discovery.getInt("observedSignalRows"))
        assertEquals(3, discovery.getInt("distinctIdentityCount"))

        val identities = discovery.getJSONArray("identities")
        val mappedGps = identity(identities, constellation = 1, svid = 3)
        assertEquals("GPS 3", mappedGps.getString("displayLabel"))
        assertEquals("MAPPED", mappedGps.getString("mappingState"))

        val unknown = identity(discovery.getJSONArray("unknownIdentities"), 99, 8)
        assertEquals("UNK_C99_SV8", unknown.getString("displayLabel"))
        assertEquals("UNKNOWN_CONSTELLATION", unknown.getString("mappingState"))
        assertEquals(2, unknown.getInt("observedRows"))
        assertEquals(1, unknown.getInt("activeEvidenceRows"))
        assertEquals(1, unknown.getInt("indeterminateRows"))

        assertEquals(3, json.getJSONArray("nonClaims").length())
        assertFalse(json.toString().contains("authenticated"))
        assertFalse(json.toString().contains("PVT solution"))
    }

    @Test
    fun navigationTelemetryAggregatesPersistedRowsByTypeAndSvid() {
        val builder = GnssObservedDiagnosticsBuilder()
        builder.append(observation(
            1,
            "GNSS_NAVIGATION_MESSAGE",
            """{"type":32766,"status":1,"svid":22}""",
            1_000_000_000L
        ))
        builder.append(observation(
            2,
            "GNSS_NAVIGATION_MESSAGE",
            """{"type":32766,"status":1,"svid":22}""",
            3_000_000_000L
        ))

        val telemetry = builder.finish().toJson().getJSONObject("navigationTelemetry")
        assertEquals("GNSS_NAVIGATION_MESSAGE", telemetry.getString("sourceObservationType"))
        assertEquals(2, telemetry.getInt("observationRows"))
        assertEquals(2, telemetry.getInt("recordCount"))
        val stream = telemetry.getJSONArray("streams").getJSONObject(0)
        assertEquals(32766, stream.getInt("androidType"))
        assertEquals(22, stream.getInt("svid"))
        assertEquals("UNKNOWN_TYPE_0x7FFE", stream.getString("formatLabel"))
        assertEquals(2, stream.getInt("recordCount"))
        assertEquals(2, stream.getInt("receiverParityPassedCount"))
        assertEquals(0.5, stream.getDouble("arrivalRateHz"), 0.0)
        assertEquals(1_000_000_000L, stream.getLong("firstMonotonicNs"))
        assertEquals(3_000_000_000L, stream.getLong("lastMonotonicNs"))
        assertTrue(stream.getJSONArray("observedWordTypes").length() == 0)
    }

    private fun identity(rows: JSONArray, constellation: Int, svid: Int): JSONObject =
        (0 until rows.length()).map(rows::getJSONObject).first {
            it.getInt("rawConstellationType") == constellation && it.getInt("rawSvid") == svid
        }
}
