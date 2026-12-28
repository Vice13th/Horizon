package horizon.observatory.resilience

import android.location.GnssNavigationMessage
import horizon.observatory.domain.model.ObservationType
import horizon.observatory.domain.model.RawObservation
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class NavigationMessageDiagnosticsTest {
    @Test
    fun diagnosticsSeparateReceiverParityFromLocalValidationAndBoundEventFields() {
        val unsupported = ConstellationNavDecoder.diagnosePayload(
            payload(type = 0x0501, status = GnssNavigationMessage.STATUS_PARITY_PASSED, data = ByteArray(40))
        )

        assertEquals("PASSED", unsupported.receiverParity)
        assertEquals(NavigationMessageLocalValidation.UNSUPPORTED, unsupported.localValidation)
        assertFalse(unsupported.completeLocallyValidated)
        val json = unsupported.toJson()
        assertEquals("DIAGNOSTICS_ONLY", json.getString("influence"))
        assertEquals("NONE", json.getString("navigationImpact"))
        assertTrue(json.length() < 1_500)
    }

    @Test
    fun malformedAndMissingPayloadsAreExplicit() {
        val malformed = ConstellationNavDecoder.diagnosePayload(
            """{"type":258,"status":${GnssNavigationMessage.STATUS_PARITY_PASSED},"dataBase64":"not base64"}"""
        )
        val missing = ConstellationNavDecoder.diagnosePayload("""{"type":258,"status":-1}""")

        assertEquals(NavigationMessageLocalValidation.MALFORMED, malformed.localValidation)
        assertEquals("PASSED", malformed.receiverParity)
        assertEquals(NavigationMessageLocalValidation.MISSING, missing.localValidation)
        assertEquals("UNKNOWN", missing.receiverParity)
    }

    @Test
    fun ingestionKeepsReceiverParitySeparateFromPartialLocalValidation() {
        val data = ByteArray(38)
        setBits(data, 0, 8, 0x8B)
        setBits(data, 14, 6, 7)
        setBits(data, 20, 17, 10)
        val rawPayload = payload(
            type = 0x0102,
            status = GnssNavigationMessage.STATUS_PARITY_REBUILT,
            data = data
        )
        val runtime = ResilienceRuntime()
        val observation = navObservation(rawPayload)

        assertNull(runtime.accept(observation))
        val diagnostic = runtime.lastNavigationMessageDiagnostic!!

        assertEquals(0x0102, diagnostic.messageType)
        assertEquals(4, diagnostic.svid)
        assertEquals(1, diagnostic.messageId)
        assertEquals(0, diagnostic.submessageId)
        assertEquals("REBUILT", diagnostic.receiverParity)
        assertEquals(NavigationMessageLocalValidation.PARTIAL, diagnostic.localValidation)
        assertEquals(listOf("Message type" to "7", "TOW" to "60 s"), diagnostic.decodedFields)
        assertFalse(diagnostic.completeLocallyValidated)
        assertEquals(rawPayload, observation.payloadJson)
    }

    @Test
    fun shortFrameIsUnavailableRatherThanPartialOrInvalid() {
        val diagnostic = ConstellationNavDecoder.diagnosePayload(
            payload(
                type = 0x0102,
                status = GnssNavigationMessage.STATUS_UNKNOWN,
                data = ByteArray(37)
            )
        )

        assertEquals("UNKNOWN", diagnostic.receiverParity)
        assertEquals(NavigationMessageLocalValidation.UNAVAILABLE, diagnostic.localValidation)
        assertTrue(diagnostic.summary.contains("unavailable: short message"))
        assertFalse(diagnostic.completeLocallyValidated)
    }

    @Test
    fun oversizedPayloadIsRejectedBeforeDecode() {
        val oversized = Base64.getEncoder().encodeToString(ByteArray(4_097))
        val result = ConstellationNavDecoder.diagnosePayload(
            """{"type":258,"status":-1,"dataBase64":"$oversized"}"""
        )

        assertEquals(NavigationMessageLocalValidation.MALFORMED, result.localValidation)
        assertTrue(result.summary.contains("bounded byte limit"))
    }

    @Test
    fun ledgerCapsDetailedEventsAndPreservesSummaryCountsIncludingMissing() {
        val ledger = NavigationMessageDiagnosticsLedger(maxDetailEvents = 1)
        val first = ConstellationNavDecoder.diagnosePayload(
            payload(type = 0x0501, status = GnssNavigationMessage.STATUS_UNKNOWN, data = ByteArray(40))
        )
        val second = ConstellationNavDecoder.diagnosePayload(
            payload(type = 0x0101, status = GnssNavigationMessage.STATUS_PARITY_REBUILT, data = ByteArray(40))
        )

        assertNotNull(ledger.record(first))
        assertNull(ledger.record(second))
        val summary = ledger.summary()
        assertEquals(2, summary.getInt("observedMessages"))
        assertEquals(1, summary.getInt("detailEventsEmitted"))
        assertEquals(1, summary.getInt("detailEventsSuppressed"))
        assertEquals(2, summary.getJSONObject("localValidationCounts").getInt("UNSUPPORTED") +
            summary.getJSONObject("localValidationCounts").getInt("INVALID"))
        assertEquals("NONE", summary.getString("navigationImpact"))
        assertEquals("MISSING", NavigationMessageDiagnosticsLedger().summary().getString("sessionMessageStatus"))
    }

    @Test
    fun persistedDiagnosticEventHasBoundedStructuredFieldsAndNoRawOrPositionData() {
        val secretBytes = byteArrayOf(11, 22, 33, 44)
        val encoded = Base64.getEncoder().encodeToString(secretBytes)
        val diagnostic = ConstellationNavDecoder.diagnosePayload(
            JSONObject(payload(
                type = 0x0102,
                status = GnssNavigationMessage.STATUS_PARITY_PASSED,
                data = secretBytes
            ))
                .put("latitude", 51.5)
                .put("longitude", -0.12)
                .put("rawDataHex", "0B16212C")
                .toString()
        )
        val details = NavigationMessageDiagnosticsLedger(maxDetailEvents = 1).record(diagnostic)!!

        assertEquals("GNSS_NAVIGATION_MESSAGE_DIAGNOSTIC", details.getString("event"))
        assertEquals("PASSED", details.getString("receiverParity"))
        assertEquals("UNAVAILABLE", details.getString("localValidation"))
        assertEquals("DIAGNOSTICS_ONLY", details.getString("influence"))
        assertEquals("NONE", details.getString("navigationImpact"))
        assertTrue(details.getJSONArray("decodedFields").length() <= 8)
        assertTrue(details.toString().length < 1_500)
        assertFalse(details.toString().contains(encoded))
        assertFalse(details.toString().contains("0B16212C"))
        assertFalse(details.toString().contains("latitude"))
        assertFalse(details.toString().contains("longitude"))
        assertFalse(details.toString().contains("51.5"))
        assertFalse(details.toString().contains("-0.12"))
    }

    @Test
    fun ledgerCountersSaturateInsteadOfWrapping() {
        val ledger = NavigationMessageDiagnosticsLedger(maxDetailEvents = 0)
        val diagnostic = ConstellationNavDecoder.diagnosePayload(
            payload(type = 0x7FFE, status = Int.MIN_VALUE, data = ByteArray(1))
        )
        repeat(3) { ledger.record(diagnostic) }

        val summary = ledger.summary()
        assertEquals(3L, summary.getLong("observedMessages"))
        assertEquals(3L, summary.getLong("detailEventsSuppressed"))
        assertEquals(3L, summary.getJSONObject("receiverParityCounts").getLong("UNKNOWN"))
    }

    @Test
    fun navDiagnosticsNeverBecomeFixesOrChangeNavigationState() {
        val runtime = ResilienceRuntime()
        val stateBefore = runtime.navigationState
        val observation = navObservation(payload(
            type = 0x0501,
            status = GnssNavigationMessage.STATUS_PARITY_PASSED,
            data = ByteArray(40)
        ))

        val update = runtime.accept(observation)

        assertNull(update)
        assertEquals(stateBefore, runtime.navigationState)
        assertNull(runtime.debugLastValidPvtNs)
        assertEquals(NavigationMessageLocalValidation.UNSUPPORTED,
            runtime.lastNavigationMessageDiagnostic?.localValidation)
        assertFalse(runtime.lastNavigationMessageDiagnostic!!.completeLocallyValidated)
    }

    @Test
    fun navigationMessageIngestionCannotChangeLaterNavigationDecisions() {
        val baseline = ResilienceRuntime()
        val withNavigation = ResilienceRuntime()
        val commonObservations = listOf(
            observation(ObservationType.GNSS_FIX, """{"latitude":40.0,"longitude":-70.0,"accuracyMeters":8.0}""", 1_000_000_000L),
            observation(ObservationType.GNSS_STATUS, """{"satelliteCount":9,"satellites":[{"cn0DbHz":38,"usedInFix":true}]}""", 2_000_000_000L),
            observation(ObservationType.GNSS_STATUS, """{"satelliteCount":9,"satellites":[{"cn0DbHz":38,"usedInFix":true}]}""", 3_000_000_000L),
            observation(ObservationType.SENSOR_ACCEL, "{}", 9_000_000_000L),
            observation(ObservationType.SENSOR_ACCEL, "{}", 10_000_000_000L),
            observation(ObservationType.SENSOR_ACCEL, "{}", 11_000_000_000L)
        )
        val nav = navObservation(
            payload(type = 0x0104, status = GnssNavigationMessage.STATUS_PARITY_REBUILT, data = ByteArray(40)),
            2_500_000_000L
        )

        val baselineUpdates = commonObservations.map(baseline::accept)
        var navigationValidation: NavigationMessageLocalValidation? = null
        val integratedUpdates = commonObservations.mapIndexed { index, item ->
            if (index == 2) {
                assertNull(withNavigation.accept(nav))
                navigationValidation = withNavigation.lastNavigationMessageDiagnostic?.localValidation
            }
            withNavigation.accept(item)
        }

        assertEquals(baselineUpdates, integratedUpdates)
        assertEquals(baseline.navigationState, withNavigation.navigationState)
        assertEquals(baseline.debugLastValidPvtNs, withNavigation.debugLastValidPvtNs)
        assertEquals(NavigationMessageLocalValidation.UNSUPPORTED, navigationValidation)
    }

    private fun navObservation(payloadJson: String, monotonicNs: Long = 1_000_000_000L) = observation(
        ObservationType.GNSS_NAVIGATION_MESSAGE,
        payloadJson,
        monotonicNs
    )

    private fun observation(type: ObservationType, payloadJson: String, monotonicNs: Long) = RawObservation(
        type = type,
        utcTimestampMs = monotonicNs / 1_000_000L,
        monotonicTimestampNs = monotonicNs,
        ingestionMonotonicTimestampNs = monotonicNs,
        provider = "test",
        payloadJson = payloadJson
    )

    private fun payload(type: Int, status: Int, data: ByteArray): String = JSONObject()
        .put("type", type)
        .put("svid", 4)
        .put("messageId", 1)
        .put("submessageId", 0)
        .put("status", status)
        .put("dataBase64", Base64.getEncoder().encodeToString(data))
        .toString()

    private fun setBits(data: ByteArray, at: Int, width: Int, value: Int) {
        for (offset in 0 until width) {
            val bit = at + offset
            if ((value ushr (width - offset - 1) and 1) == 1) {
                data[bit / 8] = (data[bit / 8].toInt() or (1 shl (7 - bit % 8))).toByte()
            }
        }
    }
}
