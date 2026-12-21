package horizon.observatory.resilience

import horizon.observatory.domain.model.CapabilityState
import horizon.observatory.domain.model.EvidenceStatus
import horizon.observatory.domain.model.ObservationProvenance
import horizon.observatory.domain.model.ObservationType
import horizon.observatory.domain.model.RawObservation
import horizon.observatory.domain.model.TimestampDomain
import org.junit.Assert.*
import org.junit.Test

class ResilienceRuntimeTest {
    private fun obs(type: ObservationType, json: String, ns: Long) =
        RawObservation(type, ns / 1_000_000L, "test", json, ns, ns, technology = "TEST",
            capabilityState = CapabilityState.AVAILABLE_NOW, evidenceStatus = EvidenceStatus.MEASURED,
            provenance = ObservationProvenance.RAW_ACQUISITION,
            timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS)

    @Test fun rawObservation_remainsUntouched() {
        val runtime = ResilienceRuntime()
        val raw = obs(ObservationType.GNSS_STATUS, """{"satelliteCount":8,"satellites":[{"cn0DbHz":35,"usedInFix":true}]}""", 1_000_000_000L)
        val before = raw
        runtime.accept(raw)
        assertEquals(before, raw)
    }

    @Test fun replay_is_deterministic_for_same_raw_sequence() {
        val observations = listOf(
            obs(ObservationType.GNSS_STATUS, """{"satelliteCount":8,"satellites":[{"cn0DbHz":35,"usedInFix":true}]}""", 1_000_000_000L),
            obs(ObservationType.GNSS_FIX, fixJson(), 2_000_000_000L),
            obs(ObservationType.SENSOR_ACCEL, "{}", 9_000_000_000L)
        )
        val a = ResilienceRuntime.replay(observations)
        val b = ResilienceRuntime.replay(observations)
        assertEquals(a, b)
    }

    @Test fun poorRawMeasurement_produces_a_derived_trust_decision_without_mutating_raw() {
        val runtime = ResilienceRuntime()
        val raw = obs(ObservationType.GNSS_RAW_MEASUREMENT, """{"constellationType":1,"svid":7,"cn0DbHz":5.0}""", 1_000_000_000L)
        val before = raw
        val update = runtime.accept(raw)
        assertNotNull(update)
        assertEquals(TrustDecision.REJECT, update!!.trustDecisions.single().decision)
        assertEquals(before, raw)
    }

    @Test fun coasting_uses_elapsed_time_and_grows_uncertainty() {
        val runtime = ResilienceRuntime()
        runtime.accept(obs(ObservationType.GNSS_FIX, fixJson(alt = 100.0, speed = 2.0, bearing = 0.0), 1_000_000_000L))
        runtime.accept(obs(ObservationType.GNSS_STATUS, """{"satelliteCount":6,"satellites":[{"cn0DbHz":35,"usedInFix":true}]}""", 2_000_000_000L))
        runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 8_000_000_000L))
        runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 9_000_000_000L))
        runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 10_000_000_000L))
        runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 11_000_000_000L))
        runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 12_000_000_000L))
        val update = runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 13_000_000_000L))
        assertNotNull(update)
        assertEquals(50.0 + Math.toDegrees(24.0 / 6_371_008.8), update!!.estimate!!.latitudeDeg, 1e-10)
        assertTrue(update.estimate.horizontalUncertaintyM > 5.0)
        assertEquals(13_000_000_000L, update.estimate.timestampMonotonicNs)
    }

    @Test fun trustedFix_outageFollowsExplicitStates_andNeverInventsHeading() {
        val runtime = ResilienceRuntime()
        runtime.accept(obs(ObservationType.GNSS_FIX, fixJson(speed = 2.0), 1_000_000_000L))
        runtime.accept(obs(ObservationType.GNSS_STATUS, """{"satelliteCount":6,"satellites":[{"cn0DbHz":35,"usedInFix":true}]}""", 2_000_000_000L))
        assertEquals(1_000_000_000L, runtime.debugLastValidPvtNs)
        assertEquals(2_000_000_000L, runtime.debugLastGnssStatusNs)
        runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 8_000_000_000L))
        assertEquals(1_000_000_000L, runtime.debugLastValidPvtNs)
        runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 9_000_000_000L))
        assertEquals(NavigationState.GNSS_DEGRADED, runtime.navigationState)
        runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 10_000_000_000L))
        assertEquals(9000L, runtime.debugLastPvtAgeMs)
        runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 11_000_000_000L))
        assertEquals(10000L, runtime.debugLastPvtAgeMs)
        assertEquals(NavigationState.GNSS_LOST, runtime.navigationState)
        runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 12_000_000_000L))
        val update = runtime.accept(obs(ObservationType.SENSOR_ACCEL, "{}", 13_000_000_000L))
        // Speed is known but no heading exists: coasting must refuse to invent a course.
        assertEquals(NavigationState.GNSS_LOST, runtime.navigationState)
        assertTrue(update == null || update.estimate == null)
    }

    @Test fun unconfirmedFixCannotSeedCoastingOrReplaceThePreviousAnchor() {
        val valid = fixJson(speed = 2.0, bearing = 0.0)
        val invalid = listOf(
            valid.replace("\"gps\"", "\"network\""),
            valid.replace("\"gps\"", "\"fused\""),
            valid.replace("\"gps\"", "null"),
            valid.replace("false", "true"),
            valid.replace("false", "\"false\""),
            org.json.JSONObject(valid).apply { remove("isMock") }.toString()
        )
        for (json in invalid) {
            val runtime = ResilienceRuntime()
            val bad = rawObs(ObservationType.GNSS_FIX, json, S).copy(provider = "gps")
            val decisions = mutableListOf<ObservedFixMapping>()
            runtime.acceptAndReportFix(bad) { decisions += it }
            assertTrue(json, decisions.single() is ObservedFixMapping.Rejected)
            assertNull(runtime.debugLastValidPvtNs)
            for (s in 7..14) {
                val event = runtime.accept(rawObs(ObservationType.SENSOR_ACCEL, "{}", s * S))
                assertNull(json, event?.estimate)
            }
            runtime.accept(rawObs(ObservationType.GNSS_FIX, valid, 15 * S))
            runtime.accept(bad.copy(monotonicTimestampNs = 16 * S, ingestionMonotonicTimestampNs = 16 * S))
            assertEquals(15 * S, runtime.debugLastValidPvtNs)
        }
    }

    @Test fun observedPublicationRequiresTheSameTemporalAdmissionAsTheAnchor() {
        val runtime = ResilienceRuntime()
        val decisions = mutableListOf<ObservedFixMapping>()
        fun submit(source: Long, arrival: Long) {
            runtime.acceptAndReportFix(rawObs(ObservationType.GNSS_FIX, fixJson(), source, arrival)) {
                decisions += it
            }
        }
        submit(11 * S + 1L, 10 * S)
        submit(5 * S - 1L, 10 * S)
        submit(10 * S, 10 * S)
        submit(10 * S, 11 * S)
        submit(9 * S, 11 * S)
        submit(11 * S, 11 * S)
        assertEquals(6, decisions.size)
        val published = decisions.filterIsInstance<ObservedFixMapping.Mapped>()
        assertEquals(listOf(10 * S, 11 * S), published.map { it.snapshot.timestampMonotonicNs })
        assertEquals(runtime.navigationState, published.last().snapshot.navigationState)
    }

    @Test fun repeatedGnssStatus_withoutStateChange_doesNotEmitDuplicateResilienceEvent() {
        val runtime = ResilienceRuntime()
        val first = runtime.accept(obs(ObservationType.GNSS_STATUS, """{"satelliteCount":8,"satellites":[{"cn0DbHz":35,"usedInFix":true}]}""", 1_000_000_000L))
        val second = runtime.accept(obs(ObservationType.GNSS_STATUS, """{"satelliteCount":8,"satellites":[{"cn0DbHz":35,"usedInFix":true}]}""", 2_000_000_000L))
        assertNotNull(first)
        assertNull(second)
    }
}
