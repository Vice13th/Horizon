package horizon.observatory.analysis.integrity

/**
 * A fail-closed readiness gate for future residual-based GNSS integrity monitoring.
 *
 * This policy does not run a detector, exclude a satellite, compute a protection level,
 * or certify integrity. Candidate states are returned only after the caller explicitly
 * attests that the covariance, fault model, risk allocation and alert limits are validated.
 */
data class IntegrityReadinessInputs(
    /** Count of independent scalar measurement rows in the actual solution model. */
    val independentMeasurementCount: Int? = null,
    /** Numerical rank of the whitened design matrix, not a pivot-count heuristic. */
    val designMatrixRank: Int? = null,
    /** Number of unknown states in that same design matrix (including clock/bias states). */
    val stateDimension: Int? = null,
    val covarianceValidated: Boolean = false,
    val faultHypothesesValidated: Boolean = false,
    val riskAllocationValidated: Boolean = false,
    val alertLimitsValidated: Boolean = false,
    /** Exclusion candidacy below assumes one fault at a time. */
    val singleFaultAtATimeAssumption: Boolean = false
)

enum class IntegrityReadinessStatus {
    NO_REDUNDANCY,
    MODEL_NOT_VALIDATED,
    DETECTION_CANDIDATE,
    EXCLUSION_CANDIDATE
}

data class IntegrityReadinessReport(
    val status: IntegrityReadinessStatus,
    val independentMeasurementCount: Int?,
    val designMatrixRank: Int?,
    val stateDimension: Int?,
    val residualDegreesOfFreedom: Int?,
    val reasonCodes: List<String>,
    val assumptions: List<String>
) {
    val detectorExecuted: Boolean get() = false
    val protectionLevelAvailable: Boolean get() = false
}

object IntegrityReadinessPolicy {
    fun evaluate(input: IntegrityReadinessInputs): IntegrityReadinessReport {
        val measurementCount = input.independentMeasurementCount
        val rank = input.designMatrixRank
        val dimension = input.stateDimension
        require(measurementCount == null || measurementCount >= 0) {
            "Independent measurement count cannot be negative"
        }
        require(rank == null || rank >= 0) { "Design matrix rank cannot be negative" }
        require(dimension == null || dimension > 0) { "State dimension must be positive" }
        if (measurementCount != null && rank != null) {
            require(rank <= measurementCount) { "Design matrix rank cannot exceed measurement count" }
        }
        if (rank != null && dimension != null) {
            require(rank <= dimension) { "Design matrix rank cannot exceed state dimension" }
        }

        val dof = if (measurementCount != null && rank != null) measurementCount - rank else null
        val assumptions = buildList {
            add("Degrees of freedom are m - rank(A) for the supplied independent scalar rows.")
            add("stateDimension must include every estimated clock/constellation bias state.")
            add("Detection and exclusion are candidates only; this policy does not execute either test.")
            if (input.singleFaultAtATimeAssumption) add("Exclusion candidacy assumes one fault at a time.")
            else add("No single-fault-only exclusion assumption was supplied.")
        }

        if (measurementCount == null || rank == null || dimension == null) {
            return report(
                IntegrityReadinessStatus.MODEL_NOT_VALIDATED,
                input,
                dof,
                listOf("MODEL_GEOMETRY_INPUTS_MISSING") + missingValidationReasons(input),
                assumptions
            )
        }

        if (rank < dimension || dof == null || dof <= 0) {
            val reasons = buildList {
                if (rank < dimension) add("DESIGN_MATRIX_RANK_DEFICIENT")
                if (dof != null && dof <= 0) add("NO_RESIDUAL_DEGREES_OF_FREEDOM")
            }
            return report(IntegrityReadinessStatus.NO_REDUNDANCY, input, dof, reasons, assumptions)
        }

        val missing = missingValidationReasons(input)
        if (missing.isNotEmpty()) {
            return report(IntegrityReadinessStatus.MODEL_NOT_VALIDATED, input, dof, missing, assumptions)
        }

        return if (input.singleFaultAtATimeAssumption && dof >= 2) {
            report(
                IntegrityReadinessStatus.EXCLUSION_CANDIDATE,
                input,
                dof,
                listOf("REDUNDANCY_AND_VALIDATION_GATES_MET_SINGLE_FAULT_MODEL"),
                assumptions
            )
        } else {
            report(
                IntegrityReadinessStatus.DETECTION_CANDIDATE,
                input,
                dof,
                listOf(if (input.singleFaultAtATimeAssumption) "ONE_RESIDUAL_DOF_DETECTION_ONLY"
                    else "MULTI_FAULT_EXCLUSION_NOT_ESTABLISHED"),
                assumptions
            )
        }
    }

    private fun missingValidationReasons(input: IntegrityReadinessInputs): List<String> = buildList {
        if (!input.covarianceValidated) add("COVARIANCE_NOT_VALIDATED")
        if (!input.faultHypothesesValidated) add("FAULT_HYPOTHESES_NOT_VALIDATED")
        if (!input.riskAllocationValidated) add("RISK_ALLOCATION_NOT_VALIDATED")
        if (!input.alertLimitsValidated) add("ALERT_LIMITS_NOT_VALIDATED")
    }

    private fun report(
        status: IntegrityReadinessStatus,
        input: IntegrityReadinessInputs,
        dof: Int?,
        reasons: List<String>,
        assumptions: List<String>
    ) = IntegrityReadinessReport(
        status = status,
        independentMeasurementCount = input.independentMeasurementCount,
        designMatrixRank = input.designMatrixRank,
        stateDimension = input.stateDimension,
        residualDegreesOfFreedom = dof,
        reasonCodes = reasons,
        assumptions = assumptions
    )
}
