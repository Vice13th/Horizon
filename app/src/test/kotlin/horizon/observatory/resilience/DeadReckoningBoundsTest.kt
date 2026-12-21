package horizon.observatory.resilience

import horizon.observatory.domain.model.ObservationType
import org.junit.Assert.*
import org.junit.Test

/** G4: coasting estimate bounds. Constants are provisional (uncalibrated). */
class DeadReckoningBoundsTest {
    private val bridge = DeadReckoningBridge()
    private fun pvt(lat: Double = 50.0, lon: Double = 8.0, alt: Double? = null, speed: Double? = 10.0, heading: Double? = 0.0, hu: Double = 5.0, vu: Double? = null, ts: Long = 1 * S) =
        TrustedPvt(lat, lon, alt, speed, heading, ts, hu, vu)
    private fun est(p: TrustedPvt, t: Double, accel: Double? = null) = bridge.estimate(BridgeInput(p, t, accelerationMps2 = accel))
    private fun ok(r: CoastingResult) = (r as CoastingResult.Estimate).estimate
    private fun why(r: CoastingResult) = (r as CoastingResult.Rejected).reason

    @Test fun validAnchorSpeedAndCourse_projectsAlongTheCourse() {
        val a = ok(est(pvt(speed = 10.0, heading = 0.0), 10.0))
        assertEquals(100.0, PositionConsistencyChecker.distanceM(50.0, 8.0, a.latitudeDeg, a.longitudeDeg), 0.5)
        assertTrue(a.latitudeDeg > 50.0); assertEquals(8.0, a.longitudeDeg, 1e-9)
        assertEquals(1 * S + 10 * S, a.timestampMonotonicNs)
        assertEquals("DEAD_RECKONED_FROM_LAST_TRUSTED_PVT", a.provenance); assertEquals(CoastingPolicy.ESTIMATOR_ID, a.estimator)
        assertEquals(NavigationState.COASTING_ESTIMATE, a.navigationState)
        val east = ok(est(pvt(speed = 10.0, heading = 90.0), 10.0))
        assertEquals(100.0, PositionConsistencyChecker.distanceM(50.0, 8.0, east.latitudeDeg, east.longitudeDeg), 0.5)
        assertTrue(east.longitudeDeg > 8.0)
    }
    @Test fun constantVelocityFallbackIsNeverLabelledAsInertialBridging() {
        assertEquals(NavigationState.COASTING_ESTIMATE, ok(est(pvt(), 5.0)).navigationState)
    }
    @Test fun absentSpeed_isRejected() { assertEquals(CoastingRejection.SPEED_UNAVAILABLE, why(est(pvt(speed = null), 5.0))) }
    @Test fun absentOrInvalidHeading_whileMoving_isRejected_neverInvented() {
        assertEquals(CoastingRejection.HEADING_UNAVAILABLE_WHILE_MOVING, why(est(pvt(speed = 10.0, heading = null), 5.0)))
        assertEquals(CoastingRejection.HEADING_UNAVAILABLE_WHILE_MOVING, why(est(pvt(speed = 10.0, heading = Double.NaN), 5.0)))
    }
    @Test fun stationaryWithoutHeading_holdsPosition_andWidensUncertainty_withoutABearing() {
        val a = ok(est(pvt(speed = 0.2, heading = null), 10.0))
        assertEquals(50.0, a.latitudeDeg, 0.0); assertEquals(8.0, a.longitudeDeg, 0.0)
        assertNull(a.bearingDeg); assertNull(a.speedMps)
        val moving = ok(est(pvt(speed = 0.2, heading = 0.0), 10.0))
        assertTrue(a.horizontalUncertaintyM > moving.horizontalUncertaintyM)   // possible displacement is accounted for
    }
    @Test fun invalidElapsedTime_isRejected() {
        for (t in listOf(-0.001, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) assertEquals("t=$t", CoastingRejection.INVALID_ELAPSED_TIME, why(est(pvt(), t)))
    }
    @Test fun invalidSpeedAndAcceleration_areRejected() {
        assertEquals(CoastingRejection.INVALID_SPEED, why(est(pvt(speed = -1.0), 5.0)))
        assertEquals(CoastingRejection.INVALID_SPEED, why(est(pvt(speed = Double.NaN), 5.0)))
        assertEquals(CoastingRejection.INVALID_ACCELERATION, why(est(pvt(), 5.0, accel = Double.NaN)))
    }
    @Test fun uncertaintyGrowsMonotonically_andTimeAdvances() {
        var lastU = -1.0; var lastTs = 0L
        for (i in 0..200) {
            val t = i * 0.1
            val e = ok(est(pvt(vu = 3.0, alt = 100.0), t))
            assertTrue("u at t=$t", e.horizontalUncertaintyM >= lastU); assertTrue(e.timestampMonotonicNs >= lastTs)
            assertTrue(e.horizontalUncertaintyM >= 5.0)
            lastU = e.horizontalUncertaintyM; lastTs = e.timestampMonotonicNs
        }
        assertTrue(lastU > 5.0)
    }
    @Test fun maximumAgeExceeded_isRejected() {
        assertTrue(est(pvt(), 20.0) is CoastingResult.Estimate)
        assertEquals(CoastingRejection.MAX_AGE_EXCEEDED, why(est(pvt(), 20.001)))
    }
    @Test fun uncertaintyCeilingExceeded_isRejected() {
        assertEquals(CoastingRejection.UNCERTAINTY_CEILING_EXCEEDED, why(est(pvt(hu = 140.0), 8.0)))
        assertTrue(est(pvt(hu = 5.0), 8.0) is CoastingResult.Estimate)
    }
    @Test fun crossingPlusMinus180Longitude_staysInBounds() {
        val e = ok(est(pvt(lon = 179.9999, speed = 20.0, heading = 90.0), 10.0))
        assertTrue(e.longitudeDeg >= -180.0 && e.longitudeDeg <= 180.0); assertTrue("crossed to the western hemisphere: ${e.longitudeDeg}", e.longitudeDeg < 0.0)
        assertEquals(200.0, PositionConsistencyChecker.distanceM(50.0, 179.9999, e.latitudeDeg, e.longitudeDeg), 1.0)
        val w = ok(est(pvt(lon = -179.9999, speed = 20.0, heading = 270.0), 10.0))
        assertTrue(w.longitudeDeg > 0.0 && w.longitudeDeg <= 180.0)
    }
    @Test fun highLatitudeAndPoleCrossing_staysInBounds() {
        val high = ok(est(pvt(lat = 89.99, speed = 10.0, heading = 0.0), 10.0))
        assertTrue(high.latitudeDeg <= 90.0 && high.longitudeDeg >= -180.0 && high.longitudeDeg <= 180.0)
        assertEquals(100.0, PositionConsistencyChecker.distanceM(89.99, 8.0, high.latitudeDeg, high.longitudeDeg), 1.0)
        val over = ok(est(pvt(lat = 89.9999, speed = 20.0, heading = 0.0), 10.0))
        assertTrue(over.latitudeDeg <= 90.0 && over.latitudeDeg >= -90.0)
        assertEquals(200.0, PositionConsistencyChecker.distanceM(89.9999, 8.0, over.latitudeDeg, over.longitudeDeg), 2.0)
    }
    @Test fun invalidAnchorCoordinates_areRejected() {
        for (p in listOf(pvt(lat = 91.0), pvt(lat = Double.NaN), pvt(lon = 181.0), pvt(hu = -1.0), pvt(hu = Double.POSITIVE_INFINITY), pvt(ts = 0L), pvt(vu = -1.0), pvt(alt = Double.NaN))) {
            assertEquals(CoastingRejection.INVALID_ANCHOR, why(est(p, 1.0)))
        }
    }
    @Test fun noFakeAltitude_carriedOnlyWhenItsUncertaintyIsKnown() {
        assertNull(ok(est(pvt(alt = 100.0, vu = null), 5.0)).altitudeM)
        assertNull(ok(est(pvt(alt = null, vu = 3.0), 5.0)).altitudeM)
        val e = ok(est(pvt(alt = 100.0, vu = 3.0), 5.0))
        assertEquals(100.0, e.altitudeM!!, 0.0); assertEquals(3.0 + 5.0, e.verticalUncertaintyM!!, 1e-9)
        assertNull(ok(est(pvt(alt = 100.0, vu = null), 5.0)).verticalUncertaintyM)
    }
    @Test fun speedAndBearing_areTheCarriedAssumption_notNewData() {
        val e = ok(est(pvt(speed = 7.0, heading = 365.0), 3.0))
        assertEquals(7.0, e.speedMps!!, 1e-9); assertEquals(5.0, e.bearingDeg!!, 1e-9)
    }
    @Test fun deceleration_stopsAndNeverReverses() {
        val e = ok(est(pvt(speed = 10.0, heading = 0.0), 15.0, accel = -2.0))
        assertEquals(25.0, PositionConsistencyChecker.distanceM(50.0, 8.0, e.latitudeDeg, e.longitudeDeg), 0.5)   // v^2 / 2a
        assertEquals(0.0, e.speedMps!!, 1e-9)
    }
    @Test fun policyIsMarkedProvisional() { assertFalse(CoastingPolicy().calibrated) }
    @Test fun invalidPolicyCannotDisableBoundsOrShrinkUncertainty() {
        for (invalid in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { CoastingPolicy(maxAgeSeconds = invalid) }
            assertThrows(IllegalArgumentException::class.java) { CoastingPolicy(maxHorizontalUncertaintyM = invalid) }
            assertThrows(IllegalArgumentException::class.java) { CoastingPolicy(horizontalGrowthMps = invalid) }
            assertThrows(IllegalArgumentException::class.java) { CoastingPolicy(verticalGrowthMps = invalid) }
            assertThrows(IllegalArgumentException::class.java) { CoastingPolicy(unmodelledAccelerationMps2 = invalid) }
            assertThrows(IllegalArgumentException::class.java) { CoastingPolicy(stationarySpeedMps = invalid) }
        }
    }

    @Test fun finiteInputsCannotPublishOverflowedMotionOrVerticalUncertainty() {
        assertEquals(CoastingRejection.NON_FINITE_PROJECTION, why(est(pvt(speed = Double.MAX_VALUE), 10.0)))
        assertEquals(CoastingRejection.NON_FINITE_PROJECTION, why(est(pvt(), 2.0, accel = Double.MAX_VALUE)))
        val vertical = DeadReckoningBridge(CoastingPolicy(verticalGrowthMps = Double.MAX_VALUE))
        val result = vertical.estimate(BridgeInput(pvt(alt = 100.0, vu = 1.0), 2.0))
        assertEquals(CoastingRejection.NON_FINITE_PROJECTION, why(result))
    }

    @Test fun timestampRoundTripsIntegerNanosAndNeverWraps() {
        val elapsedNs = 8_000_000_011L
        assertEquals(S + elapsedNs, ok(est(pvt(), elapsedNs / 1e9)).timestampMonotonicNs)
        assertEquals(Long.MAX_VALUE, ok(est(pvt(ts = Long.MAX_VALUE - S), 1.0)).timestampMonotonicNs)
        assertEquals(CoastingRejection.INVALID_ELAPSED_TIME, why(est(pvt(ts = Long.MAX_VALUE - S + 1), 1.0)))
    }

    @Test fun heldPositionIncludesAccelerationAndRequiresHeadingOnceMoving() {
        val anchor = pvt(speed = 0.0, heading = null)
        val held = ok(est(anchor, 10.0, accel = 0.05))
        assertEquals(anchor.latitudeDeg, held.latitudeDeg, 0.0)
        assertEquals(anchor.longitudeDeg, held.longitudeDeg, 0.0)
        assertEquals(5.0 + 15.0 + 25.0 + 2.5, held.horizontalUncertaintyM, 1e-9)
        assertEquals(CoastingRejection.HEADING_UNAVAILABLE_WHILE_MOVING, why(est(anchor, 10.0, accel = 2.0)))
    }

    @Test fun obliqueCourseNearBothPolesPreservesLongitudeAsWellAsDistance() {
        // At the north pole this bearing exits on longitude 135 degrees. The starting offset
        // is under 0.12 mm, tiny compared with 100 m of travel. Mirror across the equator.
        for (sign in listOf(-1.0, 1.0)) {
            val lat = sign * 89.999999999
            val e = ok(est(pvt(lat = lat, lon = 0.0, heading = 90.0 - sign * 45.0), 10.0))
            assertEquals(135.0, e.longitudeDeg, 0.0001)
            assertEquals(100.0, PositionConsistencyChecker.distanceM(lat, 0.0, e.latitudeDeg, e.longitudeDeg), 0.001)
        }
    }

    // --- runtime integration ---
    private fun accel(r: ResilienceRuntime, ns: Long) = r.accept(rawObs(ObservationType.SENSOR_ACCEL, "{}", ns))

    @Test fun runtime_refreshesEstimatesAtMostOncePerPeriod_andStopsAtTheAgeCeiling() {
        val r = ResilienceRuntime()
        r.accept(rawObs(ObservationType.GNSS_FIX, fixJson(speed = 2.0, bearing = 0.0), 1 * S))
        val updates = (0..390).mapNotNull { accel(r, 2 * S + it * 100_000_000L) }       // Sensor callbacks at 10 Hz; not integrated by the coasting estimator
        val estimates = updates.mapNotNull { it.estimate }
        assertTrue("estimate count=${estimates.size}", estimates.size in 10..16)
        for (i in 1 until estimates.size) assertTrue(estimates[i].timestampMonotonicNs - estimates[i - 1].timestampMonotonicNs >= 1 * S)
        assertTrue(estimates.all { it.anchorTimestampMonotonicNs == 1 * S })
        assertTrue(estimates.all { it.timestampMonotonicNs - 1 * S <= 20 * S })
        assertTrue(estimates.all { it.horizontalUncertaintyM <= 150.0 && it.estimator == CoastingPolicy.ESTIMATOR_ID })
        assertEquals(listOf(CoastingRejection.MAX_AGE_EXCEEDED), updates.mapNotNull { it.coastingRejection })
        assertEquals(NavigationState.GNSS_LOST, r.navigationState)           // no estimate -> no bridging label
    }
    @Test fun runtime_stopsCoastingWhenGnssReturns_andEmitsNoEstimateWhileCurrent() {
        val r = ResilienceRuntime()
        r.accept(rawObs(ObservationType.GNSS_FIX, fixJson(speed = 2.0, bearing = 0.0), 1 * S))
        for (i in 0..100) accel(r, 2 * S + i * 100_000_000L)                       // loss + coasting until 12 s
        assertEquals(NavigationState.COASTING_ESTIMATE, r.navigationState)
        r.accept(rawObs(ObservationType.GNSS_FIX, fixJson(speed = 2.0, bearing = 0.0), 13 * S))
        val after = (1..20).mapNotNull { accel(r, 13 * S + it * 100_000_000L) }
        assertTrue(after.none { it.estimate != null })
    }
}
