package horizon.observatory.analysis.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EstimatorBenchmarkEvaluatorTest {
    private val metadata = BenchmarkRunMetadata(
        estimatorId = "W5_SPP",
        algorithmVersion = "1.0",
        datasetId = "pilot",
        sessionId = "session-1",
        routeId = "route-1",
        snapshotVersion = "session-1|RECORDING|3|abc",
        eventTimeDomain = "ANDROID_ELAPSED_REALTIME_NANOS",
        coordinateFrame = "ENU_LOCAL",
        configurationSha256 = "config-hash",
        truthSource = "GEODETIC_REFERENCE"
    )

    private fun truth(t: Long, e: Double = 0.0, n: Double = 0.0, u: Double = 0.0) =
        BenchmarkReferenceEpoch("session-1", metadata.eventTimeDomain, metadata.coordinateFrame, t, e, n, u, 0.02)

    private fun estimate(t: Long, e: Double, n: Double, u: Double) =
        BenchmarkEstimateEpoch(metadata.estimatorId, metadata.sessionId, metadata.snapshotVersion,
            metadata.eventTimeDomain, metadata.coordinateFrame, t, true, e, n, u)

    @Test
    fun alignsOnlyExactEpochsAndKeepsMissingAndInvalidEpochsInAvailabilityDenominator() {
        val report = EstimatorBenchmarkEvaluator.evaluate(
            metadata,
            listOf(truth(1), truth(2), truth(3)),
            listOf(
                estimate(1, 3.0, 4.0, 12.0),
                BenchmarkEstimateEpoch(metadata.estimatorId, metadata.sessionId, metadata.snapshotVersion,
                    metadata.eventTimeDomain, metadata.coordinateFrame, 2, false)
            ),
            BenchmarkResourceMetrics(perEpochLatencyMs = listOf(10.0, 30.0), cpuTimeMs = 8.0,
                peakMemoryBytes = 4096, energyMilliJoules = 15.0)
        )
        assertEquals(3, report.metrics.referenceEpochCount)
        assertEquals(2, report.metrics.matchedEpochCount)
        assertEquals(1, report.metrics.validSolutionCount)
        assertEquals(2, report.metrics.unavailableEpochCount)
        assertEquals(1.0 / 3.0, report.metrics.availabilityFraction, 1e-12)
        assertEquals(5.0, report.metrics.horizontalRmseMeters!!, 1e-12)
        assertEquals(12.0, report.metrics.verticalRmseMeters!!, 1e-12)
        assertEquals(13.0, report.metrics.threeDimensionalRmseMeters!!, 1e-12)
        assertEquals(5.0, report.metrics.horizontalP95Meters!!, 1e-12)
        assertEquals(20.0, report.metrics.latencyP50Ms!!, 1e-12)
        assertEquals(29.0, report.metrics.latencyP95Ms!!, 1e-12)
        assertEquals(4096L, report.metrics.peakMemoryBytes)
    }

    @Test
    fun emptyValidSolutionSetHasNullAccuracyMetricsAndZeroAvailability() {
        val report = EstimatorBenchmarkEvaluator.evaluate(
            metadata, listOf(truth(1), truth(2)), emptyList()
        )
        assertEquals(0.0, report.metrics.availabilityFraction, 0.0)
        assertNull(report.metrics.horizontalRmseMeters)
        assertNull(report.metrics.threeDimensionalP95Meters)
        assertEquals(2, report.metrics.unavailableEpochCount)
    }

    @Test
    fun unmatchedEstimatesAreReportedAndNotCountedAsTruthEpochs() {
        val report = EstimatorBenchmarkEvaluator.evaluate(
            metadata, listOf(truth(1)), listOf(estimate(99, 1.0, 1.0, 1.0))
        )
        assertEquals(0, report.metrics.matchedEpochCount)
        assertEquals(1, report.metrics.unmatchedEstimateCount)
        assertEquals(0, report.metrics.validSolutionCount)
    }

    @Test
    fun eventTimeDomainMismatchIsRejected() {
        val bad = metadata.copy(eventTimeDomain = "GNSS_TIME")
        assertThrows(IllegalArgumentException::class.java) {
            EstimatorBenchmarkEvaluator.evaluate(bad, listOf(truth(1)), emptyList())
        }
    }

    @Test
    fun differentSnapshotOrEstimatorIdentityIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            EstimatorBenchmarkEvaluator.evaluate(metadata, listOf(truth(1)),
                listOf(estimate(1, 0.0, 0.0, 0.0).copy(snapshotVersion = "other")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            EstimatorBenchmarkEvaluator.evaluate(metadata, listOf(truth(1)),
                listOf(estimate(1, 0.0, 0.0, 0.0).copy(estimatorId = "FGO")))
        }
    }

    @Test
    fun coordinateFrameMismatchIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            EstimatorBenchmarkEvaluator.evaluate(
                metadata,
                listOf(truth(1).copy(coordinateFrame = "ECEF")),
                emptyList()
            )
        }
    }

    @Test
    fun duplicateEpochsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            EstimatorBenchmarkEvaluator.evaluate(metadata, listOf(truth(1), truth(1)), emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            EstimatorBenchmarkEvaluator.evaluate(metadata, listOf(truth(1)),
                listOf(estimate(1, 0.0, 0.0, 0.0), estimate(1, 0.0, 0.0, 0.0)))
        }
    }

    @Test
    fun invalidEstimateCannotCarryCoordinatesAndAllErrorsRemainFinite() {
        assertThrows(IllegalArgumentException::class.java) {
            EstimatorBenchmarkEvaluator.evaluate(metadata, listOf(truth(1)),
                listOf(BenchmarkEstimateEpoch(metadata.estimatorId, metadata.sessionId,
                    metadata.snapshotVersion, metadata.eventTimeDomain, metadata.coordinateFrame, 1, false, 1.0, 0.0, 0.0)))
        }
        val report = EstimatorBenchmarkEvaluator.evaluate(
            metadata, listOf(truth(1)), listOf(estimate(1, 0.0, 0.0, 0.0))
        )
        assertTrue(report.metrics.horizontalRmseMeters!!.isFinite())
        assertFalse(report.metrics.unavailableEpochCount > report.metrics.referenceEpochCount)
    }
}
