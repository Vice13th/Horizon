package horizon.observatory.analysis.integrity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class IntegrityReadinessPolicyTest {
    private fun validated(
        measurementCount: Int,
        rank: Int = 4,
        dimension: Int = 4,
        singleFault: Boolean = true
    ) = IntegrityReadinessInputs(
        independentMeasurementCount = measurementCount,
        designMatrixRank = rank,
        stateDimension = dimension,
        covarianceValidated = true,
        faultHypothesesValidated = true,
        riskAllocationValidated = true,
        alertLimitsValidated = true,
        singleFaultAtATimeAssumption = singleFault
    )

    @Test
    fun fourIndependentMeasurementsForFourFullRankStatesHaveNoResidualRedundancy() {
        val result = IntegrityReadinessPolicy.evaluate(validated(measurementCount = 4))
        assertEquals(IntegrityReadinessStatus.NO_REDUNDANCY, result.status)
        assertEquals(0, result.residualDegreesOfFreedom)
        assertFalse(result.detectorExecuted)
        assertFalse(result.protectionLevelAvailable)
    }

    @Test
    fun fiveRowsAndFourStatesAreOnlyDetectionCandidateAfterEveryValidationGate() {
        val unvalidated = IntegrityReadinessPolicy.evaluate(
            IntegrityReadinessInputs(independentMeasurementCount = 5, designMatrixRank = 4, stateDimension = 4)
        )
        assertEquals(IntegrityReadinessStatus.MODEL_NOT_VALIDATED, unvalidated.status)
        assertEquals(1, unvalidated.residualDegreesOfFreedom)
        assertTrue(unvalidated.reasonCodes.contains("COVARIANCE_NOT_VALIDATED"))
        val validated = IntegrityReadinessPolicy.evaluate(validated(measurementCount = 5))
        assertEquals(IntegrityReadinessStatus.DETECTION_CANDIDATE, validated.status)
        assertEquals(1, validated.residualDegreesOfFreedom)
    }

    @Test
    fun sixRowsAndFourStatesAreOnlyExclusionCandidateUnderValidatedSingleFaultModel() {
        val result = IntegrityReadinessPolicy.evaluate(validated(measurementCount = 6))
        assertEquals(IntegrityReadinessStatus.EXCLUSION_CANDIDATE, result.status)
        assertEquals(2, result.residualDegreesOfFreedom)
    }

    @Test
    fun multipleFaultModelDoesNotReceiveSingleFaultExclusionCandidate() {
        val result = IntegrityReadinessPolicy.evaluate(validated(measurementCount = 8, singleFault = false))
        assertEquals(IntegrityReadinessStatus.DETECTION_CANDIDATE, result.status)
        assertTrue(result.reasonCodes.contains("MULTI_FAULT_EXCLUSION_NOT_ESTABLISHED"))
    }

    @Test
    fun rankDeficientGeometryHasNoRedundancyEvenWhenMeasurementCountIsLarge() {
        val result = IntegrityReadinessPolicy.evaluate(validated(measurementCount = 12, rank = 3, dimension = 4))
        assertEquals(IntegrityReadinessStatus.NO_REDUNDANCY, result.status)
        assertTrue(result.reasonCodes.contains("DESIGN_MATRIX_RANK_DEFICIENT"))
    }

    @Test
    fun missingGeometryNeverInventsDegreesOfFreedom() {
        val result = IntegrityReadinessPolicy.evaluate(IntegrityReadinessInputs())
        assertEquals(IntegrityReadinessStatus.MODEL_NOT_VALIDATED, result.status)
        assertNull(result.residualDegreesOfFreedom)
        assertTrue(result.reasonCodes.contains("MODEL_GEOMETRY_INPUTS_MISSING"))
    }

    @Test
    fun invalidRankAndNegativeCountsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            IntegrityReadinessPolicy.evaluate(validated(measurementCount = -1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            IntegrityReadinessPolicy.evaluate(validated(measurementCount = 4, rank = 5))
        }
    }
}
