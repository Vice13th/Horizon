package horizon.observatory.analysis.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsClockStabilityGateTest {
    private val initialFullBias = -2_000L * GpsPseudorangeDeriver.GPS_WEEK_NANOS - 100_000_000_000L

    private fun sample(
        second: Long,
        fullBiasNanos: Long = initialFullBias,
        timeNanos: Long = 100_000_000_000L + second * 1_000_000_000L,
        biasNanos: Double = 0.0,
        discontinuity: Int = 7,
        timeUncertainty: Double? = 100.0,
        biasUncertainty: Double? = 200.0,
        elapsedUncertainty: Double? = 100.0
    ) = GpsClockStabilitySample(
        eventElapsedRealtimeNanos = second * 1_000_000_000L,
        timeNanos = timeNanos,
        fullBiasNanos = fullBiasNanos,
        biasNanos = biasNanos,
        timeUncertaintyNanos = timeUncertainty,
        biasUncertaintyNanos = biasUncertainty,
        elapsedRealtimeUncertaintyNanos = elapsedUncertainty,
        hardwareClockDiscontinuityCount = discontinuity
    )

    @Test
    fun rejectsBothObservedStartupFullBiasStepsEvenWhenHardwareCounterDoesNotChange() {
        val gate = GpsClockStabilityGate()
        val initial = sample(second = 0)
        val afterNegativeStep = sample(second = 1, fullBiasNanos = initialFullBias - 12_530_000_000L)
        val afterPositiveStep = sample(second = 2, fullBiasNanos = initialFullBias - 11_730_000_000L)

        assertEquals(GpsClockStabilityStatus.WARMING_UP, gate.observe(initial).status)

        val negative = gate.observe(afterNegativeStep)
        assertEquals(GpsClockStabilityStatus.CLOCK_STEP, negative.status)
        assertEquals(12_530_000_000.0, negative.residualStepNanos!!, 1.0)
        assertEquals(7, afterNegativeStep.hardwareClockDiscontinuityCount)

        val positive = gate.observe(afterPositiveStep)
        assertEquals(GpsClockStabilityStatus.CLOCK_STEP, positive.status)
        assertEquals(-800_000_000.0, positive.residualStepNanos!!, 1.0)
        assertEquals(7, afterPositiveStep.hardwareClockDiscontinuityCount)
        assertNull(positive.segmentFullBiasAnchorNanos)
    }

    @Test
    fun classifiesGrossClockStepsEvenWhenAdaptiveUncertaintyExceedsCeiling() {
        val gate = GpsClockStabilityGate()
        val highUncertainty = 33_353_073.878863223
        val initial = sample(
            second = 0,
            timeUncertainty = highUncertainty,
            biasUncertainty = highUncertainty,
            elapsedUncertainty = null
        )
        gate.observe(initial)

        val afterNegativeStep = sample(
            second = 1,
            fullBiasNanos = initialFullBias - 12_530_000_000L,
            timeUncertainty = highUncertainty,
            biasUncertainty = highUncertainty,
            elapsedUncertainty = null
        )
        val negative = gate.observe(afterNegativeStep)
        assertEquals(GpsClockStabilityStatus.CLOCK_STEP, negative.status)
        assertEquals(12_530_000_000.0, negative.residualStepNanos!!, 1.0)
        assertTrue(negative.thresholdNanos!! > GpsClockStabilityGate.DEFAULT_MAXIMUM_UNCERTAINTY_THRESHOLD_NANOS)
        assertEquals(false, negative.uncertaintyComplete)

        val afterPositiveStep = sample(
            second = 2,
            fullBiasNanos = initialFullBias - 11_730_000_000L,
            timeUncertainty = 3_582.560633340299,
            biasUncertainty = 3_582.560633340299,
            elapsedUncertainty = null
        )
        val positive = gate.observe(afterPositiveStep)
        assertEquals(GpsClockStabilityStatus.CLOCK_STEP, positive.status)
        assertEquals(-800_000_000.0, positive.residualStepNanos!!, 1.0)
        assertTrue(positive.thresholdNanos!! > GpsClockStabilityGate.DEFAULT_MAXIMUM_UNCERTAINTY_THRESHOLD_NANOS)
        assertEquals(false, positive.uncertaintyComplete)
    }

    @Test
    fun acceptsOnlyAfterThreeStableIntervalsAndAnchorsToFirstStablePlateauEpoch() {
        val gate = GpsClockStabilityGate()
        val settledFullBias = initialFullBias - 11_730_000_000L

        gate.observe(sample(second = 0))
        assertEquals(
            GpsClockStabilityStatus.CLOCK_STEP,
            gate.observe(sample(second = 1, fullBiasNanos = initialFullBias - 12_530_000_000L)).status
        )
        assertEquals(
            GpsClockStabilityStatus.CLOCK_STEP,
            gate.observe(sample(second = 2, fullBiasNanos = settledFullBias)).status
        )

        val firstStable = gate.observe(sample(second = 3, fullBiasNanos = settledFullBias + 50L))
        assertEquals(GpsClockStabilityStatus.WARMING_UP, firstStable.status)
        assertEquals(1, firstStable.consecutiveStableIntervals)
        assertNull(firstStable.segmentFullBiasAnchorNanos)

        val secondStable = gate.observe(sample(second = 4, fullBiasNanos = settledFullBias + 75L))
        assertEquals(GpsClockStabilityStatus.WARMING_UP, secondStable.status)
        assertEquals(2, secondStable.consecutiveStableIntervals)

        val accepted = gate.observe(sample(second = 5, fullBiasNanos = settledFullBias + 100L))
        assertEquals(GpsClockStabilityStatus.STABLE, accepted.status)
        assertEquals(3, accepted.consecutiveStableIntervals)
        assertEquals(settledFullBias, accepted.segmentFullBiasAnchorNanos)
    }

    @Test
    fun includesFractionalBiasChangeInReceiverClockResidual() {
        val gate = GpsClockStabilityGate()
        gate.observe(sample(second = 0, biasNanos = 0.0))
        val result = gate.observe(sample(second = 1, biasNanos = 250_000.0))

        assertEquals(GpsClockStabilityStatus.WARMING_UP, result.status)
        assertEquals(-250_000.0, result.residualStepNanos!!, 0.01)
    }

    @Test
    fun resetsStableRunWhenHardwareDiscontinuityCounterChanges() {
        val gate = GpsClockStabilityGate(requiredStableIntervals = 1)
        gate.observe(sample(second = 0))
        assertEquals(
            GpsClockStabilityStatus.STABLE,
            gate.observe(sample(second = 1)).status
        )

        val reset = gate.observe(sample(second = 2, discontinuity = 8))
        assertEquals(GpsClockStabilityStatus.HARDWARE_DISCONTINUITY, reset.status)
        assertEquals(0, reset.consecutiveStableIntervals)
        assertNull(reset.segmentFullBiasAnchorNanos)
    }

    @Test
    fun abstainsWhenCombinedClockUncertaintyExceedsConfiguredCeiling() {
        val gate = GpsClockStabilityGate()
        gate.observe(sample(second = 0))
        val result = gate.observe(
            sample(
                second = 1,
                biasUncertainty = 40_000_000.0,
                elapsedUncertainty = 40_000_000.0,
                timeUncertainty = 40_000_000.0
            )
        )

        assertEquals(GpsClockStabilityStatus.UNCERTAINTY_TOO_HIGH, result.status)
        assertNull(result.segmentFullBiasAnchorNanos)
        assertTrue(result.thresholdNanos!! > 100_000_000.0)
    }

    @Test
    fun reportsWhenOptionalUncertaintyFieldsAreIncomplete() {
        val gate = GpsClockStabilityGate(requiredStableIntervals = 1)
        gate.observe(sample(second = 0, elapsedUncertainty = null))
        val result = gate.observe(sample(second = 1, elapsedUncertainty = null))

        assertEquals(GpsClockStabilityStatus.STABLE, result.status)
        assertEquals(false, result.uncertaintyComplete)
        assertEquals(GpsClockStabilityGate.DEFAULT_STABLE_RESIDUAL_FLOOR_NANOS, result.thresholdNanos!!, 0.0)
    }

    @Test
    fun rejectsInvalidClockEpochAndRequiresAnewWarmup() {
        val gate = GpsClockStabilityGate(requiredStableIntervals = 1)
        gate.observe(sample(second = 0))
        val invalid = gate.observe(sample(second = 1, biasNanos = Double.NaN))
        assertEquals(GpsClockStabilityStatus.INVALID_SAMPLE, invalid.status)

        val next = gate.observe(sample(second = 2))
        assertEquals(GpsClockStabilityStatus.WARMING_UP, next.status)
        assertEquals(0, next.consecutiveStableIntervals)
    }

    @Test
    fun checkpointRestoreMatchesUninterruptedReplayAtEveryWindowBoundary() {
        val settled = initialFullBias - 11_730_000_000L
        val epochs = listOf(
            sample(second = 0),
            sample(second = 1, fullBiasNanos = initialFullBias - 12_530_000_000L),
            sample(second = 2, fullBiasNanos = settled),
            sample(second = 3, fullBiasNanos = settled + 50L),
            sample(second = 4, fullBiasNanos = settled + 75L),
            sample(second = 5, fullBiasNanos = settled + 100L),
            sample(second = 6, fullBiasNanos = settled + 125L),
            sample(second = 7, discontinuity = 8),
            sample(second = 8, discontinuity = 8),
            sample(second = 9, discontinuity = 8),
            sample(second = 10, discontinuity = 8)
        )

        val uninterrupted = GpsClockStabilityGate()
        val expected = epochs.map(uninterrupted::observe)
        val expectedFinalCheckpoint = uninterrupted.checkpoint("session-A")

        for (cut in 1 until epochs.size) {
            val firstWindow = GpsClockStabilityGate()
            val firstResults = epochs.take(cut).map(firstWindow::observe)
            val serialized = serializeAndRestore(firstWindow.checkpoint("session-A"))

            val resumed = GpsClockStabilityGate()
            assertTrue("checkpoint restore failed at cut=$cut", resumed.restore(serialized, "session-A"))
            val resumedResults = epochs.drop(cut).map(resumed::observe)

            assertEquals("prefix differs at cut=$cut", expected.take(cut), firstResults)
            assertEquals("suffix differs at cut=$cut", expected.drop(cut), resumedResults)
            assertEquals("final state differs at cut=$cut", expectedFinalCheckpoint, resumed.checkpoint("session-A"))
        }
    }

    @Test
    fun checkpointIsSerializableAndPreservesPartiallyWarmedState() {
        val gate = GpsClockStabilityGate()
        gate.observe(sample(second = 0))
        gate.observe(sample(second = 1))

        val checkpoint = serializeAndRestore(gate.checkpoint("session-A"))
        assertEquals(GpsClockStabilityCheckpoint.CURRENT_SCHEMA_VERSION, checkpoint.schemaVersion)
        assertEquals(1, checkpoint.consecutiveStableIntervals)
        assertEquals(sample(second = 1), checkpoint.previousSample)

        val resumed = GpsClockStabilityGate()
        assertTrue(resumed.restore(checkpoint, "session-A"))
        assertEquals(gate.checkpoint("session-A"), resumed.checkpoint("session-A"))
    }

    @Test
    fun rejectsCheckpointWithDifferentConfigurationOrImpossibleState() {
        val gate = GpsClockStabilityGate()
        gate.observe(sample(second = 0))
        val checkpoint = gate.checkpoint("session-A")

        assertEquals(false, GpsClockStabilityGate(requiredStableIntervals = 4).restore(checkpoint, "session-A"))
        assertEquals(false, GpsClockStabilityGate().restore(checkpoint, "session-B"))

        val impossible = checkpoint.copy(
            consecutiveStableIntervals = 2,
            candidateFullBiasAnchorNanos = null
        )
        val missingPrior = checkpoint.copy(consecutiveStableIntervals = 1)
        val target = GpsClockStabilityGate()
        assertEquals(false, target.restore(impossible, "session-A"))
        assertEquals(false, target.restore(missingPrior, "session-A"))
        assertEquals(GpsClockStabilityCheckpoint.CURRENT_SCHEMA_VERSION, target.checkpoint("session-A").schemaVersion)
        assertNull(target.checkpoint("session-A").previousSample)
    }

    private fun serializeAndRestore(
        checkpoint: GpsClockStabilityCheckpoint
    ): GpsClockStabilityCheckpoint {
        val bytes = java.io.ByteArrayOutputStream().use { output ->
            java.io.ObjectOutputStream(output).use { it.writeObject(checkpoint) }
            output.toByteArray()
        }
        return java.io.ObjectInputStream(bytes.inputStream()).use {
            it.readObject() as GpsClockStabilityCheckpoint
        }
    }
}
