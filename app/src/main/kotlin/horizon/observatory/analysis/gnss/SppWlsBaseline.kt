package horizon.observatory.analysis.gnss

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * GNSS-only single-epoch WLS core. It intentionally accepts already-derived pseudoranges
 * and satellite ECEF coordinates; it does not pretend Android's raw callbacks contain a
 * solved position or decoded ephemeris. Satellite states and clock/atmosphere corrections
 * must be produced by a separately verified navigation-data pipeline.
 */
data class SppObservation(
    val constellation: Int,
    val svid: Int,
    val pseudorangeMeters: Double,
    val satelliteEcefXMeters: Double,
    val satelliteEcefYMeters: Double,
    val satelliteEcefZMeters: Double,
    val sigmaMeters: Double,
    /** c * satellite clock bias, in metres; the standard pseudorange model subtracts this term. */
    val satelliteClockCorrectionMeters: Double = 0.0,
    /** Signed additive model correction (for example ionosphere + troposphere), in metres. */
    val additionalCorrectionMeters: Double = 0.0
)

data class SppWlsConfig(
    val minimumSatellites: Int = 4,
    val maximumIterations: Int = 12,
    val convergenceMeters: Double = 1e-4,
    val maximumNormalizedResidual: Double = 8.0,
    /** Numerical guard on the 2-norm condition of the weighted design matrix, not an accuracy bound. */
    val maximumConditionNumber2: Double = 1e12
) {
    init {
        require(minimumSatellites >= 4)
        require(maximumIterations > 0)
        require(convergenceMeters > 0.0 && convergenceMeters.isFinite())
        require(maximumNormalizedResidual > 0.0 && maximumNormalizedResidual.isFinite())
        require(maximumConditionNumber2 > 1.0 && maximumConditionNumber2.isFinite())
    }
}

enum class SppStatus {
    SOLVED,
    INSUFFICIENT_OBSERVATIONS,
    INVALID_OBSERVATIONS,
    SINGULAR_GEOMETRY,
    NO_CONVERGENCE,
    RESIDUAL_REJECTED
}

data class SppWlsResult(
    val status: SppStatus,
    val ecefXMeters: Double? = null,
    val ecefYMeters: Double? = null,
    val ecefZMeters: Double? = null,
    /** Receiver clock bias in metres, relative to the supplied time system/model. */
    val receiverClockBiasMeters: Double? = null,
    /** Independent receiver clock biases for the active constellation set. */
    val receiverClockBiasMetersByConstellation: Map<Int, Double> = emptyMap(),
    val iterations: Int = 0,
    val usedObservationCount: Int = 0,
    val rejectedObservationCount: Int = 0,
    val weightedResidualRmsMeters: Double? = null,
    val maximumNormalizedResidual: Double? = null,
    /** Numerical rank of the weighted four-column design matrix at the last linearization. */
    val matrixRank: Int? = null,
    /** 2-norm condition number of the weighted design matrix; null when it is numerically rank deficient. */
    val conditionNumber2: Double? = null,
    val residualsMeters: List<Double> = emptyList(),
    val stateDimension: Int = 4,
    val reason: String
) {
    /** At least one residual degree of freedom remains beyond the solved state. */
    val residualRedundancyAvailable: Boolean get() = usedObservationCount > stateDimension

    /** Numerical convergence is not an independent verification of the physical outcome. */
    val outcomeVerified: Boolean get() = false
}

/**
 * Weighted nonlinear least-squares solver for state [x, y, z, receiverClockBiasByConstellation]
 * in ECEF. Every active constellation has its own receiver clock state; time offsets are never
 * silently absorbed into a shared bias.
 *
 * The input must use compatible time systems and the caller must apply appropriate satellite
 * clock, signal/inter-system bias and propagation corrections before solving. This numerical core
 * treats each constellation's receiver clock as an independent unknown.
 *
 * Each linearized weighted least-squares step is solved directly from the weighted design
 * matrix using Householder QR with column pivoting. The small R factor is passed through a
 * one-sided Jacobi SVD to determine numerical rank and the actual 2-norm condition number.
 * The solver deliberately does not form normal equations or derive covariance/DOP here.
 */
class SppWlsBaseline(private val config: SppWlsConfig = SppWlsConfig()) {
    private data class QrLeastSquaresResult(
        val solution: DoubleArray?,
        val rank: Int,
        val conditionNumber2: Double?
    )

    private data class QrFactorization(
        val upperTriangular: Array<DoubleArray>,
        val transformedRightHandSide: DoubleArray,
        val permutation: IntArray
    )

    fun solve(observations: List<SppObservation>, initialEcefMeters: DoubleArray? = null): SppWlsResult {
        val constellations = observations.map { it.constellation }.distinct().sorted()
        val stateDimension = 3 + constellations.size
        val minimumObservations = maxOf(config.minimumSatellites, stateDimension)
        if (observations.size < minimumObservations) {
            return SppWlsResult(
                status = SppStatus.INSUFFICIENT_OBSERVATIONS,
                usedObservationCount = observations.size,
                stateDimension = stateDimension,
                reason = "Need at least $minimumObservations valid observations for $stateDimension position/clock unknowns."
            )
        }
        if (observations.any { !it.isValid() }) {
            return SppWlsResult(
                status = SppStatus.INVALID_OBSERVATIONS,
                usedObservationCount = observations.count { it.isValid() },
                rejectedObservationCount = observations.count { !it.isValid() },
                stateDimension = stateDimension,
                reason = "At least one observation had non-finite coordinates/range/corrections or non-positive uncertainty."
            )
        }
        if (observations.map { it.constellation to it.svid }.distinct().size != observations.size) {
            return SppWlsResult(
                status = SppStatus.INVALID_OBSERVATIONS,
                usedObservationCount = observations.size,
                stateDimension = stateDimension,
                reason = "Duplicate satellite identity is not allowed in one epoch; resolve signal/constellation identity and inter-signal bias explicitly."
            )
        }

        var x = initialEcefMeters?.getOrNull(0) ?: 0.0
        var y = initialEcefMeters?.getOrNull(1) ?: 0.0
        var z = initialEcefMeters?.getOrNull(2) ?: 0.0
        val clockBiases = DoubleArray(constellations.size) { index ->
            initialEcefMeters?.getOrNull(3 + index) ?: 0.0
        }
        if (!listOf(x, y, z).all(Double::isFinite) || !clockBiases.all(Double::isFinite)) {
            x = 0.0
            y = 0.0
            z = 0.0
            clockBiases.fill(0.0)
        }
        val clockIndexByConstellation = constellations.mapIndexed { index, constellation ->
            constellation to index
        }.toMap()

        var finalIterations = 0
        var converged = false
        var lastMatrixRank: Int? = null
        var lastConditionNumber2: Double? = null

        for (index in 0 until config.maximumIterations) {
            val designRows = ArrayList<DoubleArray>(observations.size)
            val weightedResiduals = DoubleArray(observations.size)
            for ((observationIndex, observation) in observations.withIndex()) {
                val dx = x - observation.satelliteEcefXMeters
                val dy = y - observation.satelliteEcefYMeters
                val dz = z - observation.satelliteEcefZMeters
                val geometricRange = sqrt(dx * dx + dy * dy + dz * dz)
                if (!geometricRange.isFinite() || geometricRange < 1.0) {
                    return SppWlsResult(
                        status = SppStatus.INVALID_OBSERVATIONS,
                        usedObservationCount = observations.size,
                        iterations = index,
                        matrixRank = lastMatrixRank,
                        conditionNumber2 = lastConditionNumber2,
                        stateDimension = stateDimension,
                        reason = "Degenerate receiver/satellite geometry."
                    )
                }

                val constellationClock = clockBiases[clockIndexByConstellation.getValue(observation.constellation)]
                val predicted = geometricRange + constellationClock - observation.satelliteClockCorrectionMeters +
                    observation.additionalCorrectionMeters
                val residual = observation.pseudorangeMeters - predicted
                val inverseSigma = 1.0 / observation.sigmaMeters
                if (!inverseSigma.isFinite()) {
                    return SppWlsResult(
                        status = SppStatus.INVALID_OBSERVATIONS,
                        usedObservationCount = observations.size,
                        iterations = index,
                        stateDimension = stateDimension,
                        reason = "Observation uncertainty is too small to form a finite weighted design row."
                    )
                }
                val row = DoubleArray(stateDimension)
                row[0] = dx / geometricRange * inverseSigma
                row[1] = dy / geometricRange * inverseSigma
                row[2] = dz / geometricRange * inverseSigma
                row[3 + clockIndexByConstellation.getValue(observation.constellation)] = inverseSigma
                designRows += row
                weightedResiduals[observationIndex] = residual * inverseSigma
            }

            val solved = solveWeightedLeastSquaresQr(
                design = designRows.toTypedArray(),
                rightHandSide = weightedResiduals
            )
            lastMatrixRank = solved.rank
            lastConditionNumber2 = solved.conditionNumber2

            if (solved.rank < stateDimension) {
                return SppWlsResult(
                    status = SppStatus.SINGULAR_GEOMETRY,
                    usedObservationCount = observations.size,
                    iterations = index + 1,
                    matrixRank = solved.rank,
                    conditionNumber2 = solved.conditionNumber2,
                    stateDimension = stateDimension,
                    reason = "The weighted design matrix is numerically rank deficient; no position is published."
                )
            }
            val conditionNumber = solved.conditionNumber2
            if (conditionNumber == null || !conditionNumber.isFinite() ||
                conditionNumber > config.maximumConditionNumber2
            ) {
                return SppWlsResult(
                    status = SppStatus.SINGULAR_GEOMETRY,
                    usedObservationCount = observations.size,
                    iterations = index + 1,
                    matrixRank = solved.rank,
                    conditionNumber2 = conditionNumber,
                    stateDimension = stateDimension,
                    reason = "The weighted design matrix 2-norm condition number exceeds the configured numerical stability limit."
                )
            }
            val delta = solved.solution ?: return SppWlsResult(
                status = SppStatus.SINGULAR_GEOMETRY,
                usedObservationCount = observations.size,
                iterations = index + 1,
                matrixRank = solved.rank,
                conditionNumber2 = conditionNumber,
                stateDimension = stateDimension,
                reason = "The full-rank QR factorization did not produce a finite solution."
            )

            x += delta[0]
            y += delta[1]
            z += delta[2]
            for (clockIndex in clockBiases.indices) {
                clockBiases[clockIndex] += delta[3 + clockIndex]
            }
            finalIterations = index + 1
            if (!listOf(x, y, z).all(Double::isFinite) || !clockBiases.all(Double::isFinite)) {
                return SppWlsResult(
                    status = SppStatus.NO_CONVERGENCE,
                    iterations = finalIterations,
                    usedObservationCount = observations.size,
                    matrixRank = lastMatrixRank,
                    conditionNumber2 = lastConditionNumber2,
                    stateDimension = stateDimension,
                    reason = "State diverged to a non-finite value."
                )
            }
            val positionConverged =
                sqrt(delta[0] * delta[0] + delta[1] * delta[1] + delta[2] * delta[2]) <= config.convergenceMeters
            val clockConverged = clockBiases.indices.all { abs(delta[3 + it]) <= config.convergenceMeters }
            converged = positionConverged && clockConverged
            if (converged) break
        }

        val residuals = observations.map { observation ->
            val range = sqrt(
                (x - observation.satelliteEcefXMeters) * (x - observation.satelliteEcefXMeters) +
                    (y - observation.satelliteEcefYMeters) * (y - observation.satelliteEcefYMeters) +
                    (z - observation.satelliteEcefZMeters) * (z - observation.satelliteEcefZMeters)
            )
            val clock = clockBiases[clockIndexByConstellation.getValue(observation.constellation)]
            observation.pseudorangeMeters -
                (range + clock - observation.satelliteClockCorrectionMeters + observation.additionalCorrectionMeters)
        }
        val normalized = residuals.indices.map { abs(residuals[it]) / observations[it].sigmaMeters }
        val maximumNormalized = normalized.maxOrNull()
        val weightedSquaredResidualSum = residuals.indices.sumOf { i ->
            val normalizedResidual = residuals[i] / observations[i].sigmaMeters
            normalizedResidual * normalizedResidual
        }
        val sumWeights = observations.sumOf { 1.0 / (it.sigmaMeters * it.sigmaMeters) }
        val wrms = sqrt(weightedSquaredResidualSum / sumWeights)

        if (!converged) return SppWlsResult(
            status = SppStatus.NO_CONVERGENCE,
            iterations = finalIterations,
            usedObservationCount = observations.size,
            weightedResidualRmsMeters = wrms,
            maximumNormalizedResidual = maximumNormalized,
            matrixRank = lastMatrixRank,
            conditionNumber2 = lastConditionNumber2,
            residualsMeters = residuals,
            stateDimension = stateDimension,
            reason = "The iterative WLS state did not meet the configured convergence criterion; no position is published."
        )
        if (maximumNormalized == null || !maximumNormalized.isFinite() || maximumNormalized > config.maximumNormalizedResidual) {
            return SppWlsResult(
                status = SppStatus.RESIDUAL_REJECTED,
                iterations = finalIterations,
                usedObservationCount = observations.size,
                weightedResidualRmsMeters = wrms,
                maximumNormalizedResidual = maximumNormalized,
                matrixRank = lastMatrixRank,
                conditionNumber2 = lastConditionNumber2,
                residualsMeters = residuals,
                stateDimension = stateDimension,
                reason = "A normalized residual exceeded the configured rejection threshold; no fix is published."
            )
        }
        return SppWlsResult(
            status = SppStatus.SOLVED,
            ecefXMeters = x,
            ecefYMeters = y,
            ecefZMeters = z,
            receiverClockBiasMeters = clockBiases.singleOrNull(),
            receiverClockBiasMetersByConstellation = constellations.mapIndexed { index, constellation ->
                constellation to clockBiases[index]
            }.toMap(),
            iterations = finalIterations,
            usedObservationCount = observations.size,
            weightedResidualRmsMeters = wrms,
            maximumNormalizedResidual = maximumNormalized,
            matrixRank = lastMatrixRank,
            conditionNumber2 = lastConditionNumber2,
            residualsMeters = residuals,
            stateDimension = stateDimension,
            reason = if (observations.size == stateDimension) {
                "The solution converged, but observation count equals state dimension and leaves no residual degrees of freedom for outlier detection; candidate is not integrity-verified."
            } else {
                "A single-epoch weighted least-squares candidate with independent constellation clock states converged. Independent ground-truth validation is still required."
            }
        )
    }

    private fun SppObservation.isValid(): Boolean =
        pseudorangeMeters.isFinite() && pseudorangeMeters > 1_000_000.0 &&
            satelliteEcefXMeters.isFinite() && satelliteEcefYMeters.isFinite() && satelliteEcefZMeters.isFinite() &&
            sigmaMeters.isFinite() && sigmaMeters > 0.0 && sigmaMeters <= 1_000_000.0 &&
            satelliteClockCorrectionMeters.isFinite() && additionalCorrectionMeters.isFinite()

    private fun solveWeightedLeastSquaresQr(
        design: Array<DoubleArray>,
        rightHandSide: DoubleArray
    ): QrLeastSquaresResult {
        val rows = design.size
        val columns = design.firstOrNull()?.size ?: 0
        if (rows == 0 || columns == 0 || rightHandSide.size != rows ||
            design.any { it.size != columns || it.any { value -> !value.isFinite() } } ||
            rightHandSide.any { !it.isFinite() }
        ) {
            return QrLeastSquaresResult(solution = null, rank = 0, conditionNumber2 = null)
        }
        if (rows < columns) {
            return QrLeastSquaresResult(solution = null, rank = rows, conditionNumber2 = null)
        }

        val factorization = factorQrWithColumnPivoting(design, rightHandSide)
        val singularValues = singularValuesOf(factorization.upperTriangular)
        val largestSingularValue = singularValues.firstOrNull() ?: 0.0
        if (!largestSingularValue.isFinite() || largestSingularValue <= 0.0) {
            return QrLeastSquaresResult(solution = null, rank = 0, conditionNumber2 = null)
        }
        val rankTolerance = max(rows, columns) * Math.ulp(1.0) * largestSingularValue
        val rank = singularValues.count { it > rankTolerance }
        val smallestSingularValue = singularValues.lastOrNull() ?: 0.0
        val conditionNumber2 = if (rank == columns && smallestSingularValue > 0.0) {
            largestSingularValue / smallestSingularValue
        } else {
            null
        }
        if (rank < columns || conditionNumber2 == null || !conditionNumber2.isFinite()) {
            return QrLeastSquaresResult(solution = null, rank = rank, conditionNumber2 = conditionNumber2)
        }

        val permutedSolution = DoubleArray(columns)
        for (row in columns - 1 downTo 0) {
            var value = factorization.transformedRightHandSide[row]
            for (column in row + 1 until columns) {
                value -= factorization.upperTriangular[row][column] * permutedSolution[column]
            }
            val diagonal = factorization.upperTriangular[row][row]
            if (!diagonal.isFinite() || diagonal == 0.0) {
                return QrLeastSquaresResult(solution = null, rank = rank, conditionNumber2 = conditionNumber2)
            }
            permutedSolution[row] = value / diagonal
        }
        val solution = DoubleArray(columns)
        for (column in 0 until columns) {
            solution[factorization.permutation[column]] = permutedSolution[column]
        }
        if (!solution.all(Double::isFinite)) {
            return QrLeastSquaresResult(solution = null, rank = rank, conditionNumber2 = conditionNumber2)
        }
        return QrLeastSquaresResult(solution = solution, rank = rank, conditionNumber2 = conditionNumber2)
    }

    private fun factorQrWithColumnPivoting(
        matrix: Array<DoubleArray>,
        rightHandSide: DoubleArray
    ): QrFactorization {
        val rows = matrix.size
        val columns = matrix.first().size
        val a = Array(rows) { matrix[it].copyOf() }
        val transformedRightHandSide = rightHandSide.copyOf()
        val permutation = IntArray(columns) { it }

        for (step in 0 until columns) {
            var pivotColumn = step
            var largestTrailingNorm = -1.0
            for (column in step until columns) {
                val trailingNorm = columnNorm(a, startRow = step, column = column)
                if (trailingNorm > largestTrailingNorm) {
                    largestTrailingNorm = trailingNorm
                    pivotColumn = column
                }
            }
            if (pivotColumn != step) {
                for (row in 0 until rows) {
                    val temporary = a[row][step]
                    a[row][step] = a[row][pivotColumn]
                    a[row][pivotColumn] = temporary
                }
                val temporaryIndex = permutation[step]
                permutation[step] = permutation[pivotColumn]
                permutation[pivotColumn] = temporaryIndex
            }

            val norm = columnNorm(a, startRow = step, column = step)
            if (!norm.isFinite() || norm == 0.0) continue
            val alpha = if (a[step][step] >= 0.0) -norm else norm
            val reflector = DoubleArray(rows - step) { offset -> a[step + offset][step] }
            reflector[0] -= alpha
            val reflectorNormSquared = reflector.sumOf { it * it }
            if (!reflectorNormSquared.isFinite() || reflectorNormSquared == 0.0) continue
            val beta = 2.0 / reflectorNormSquared

            for (column in step until columns) {
                var projection = 0.0
                for (offset in reflector.indices) {
                    projection += reflector[offset] * a[step + offset][column]
                }
                val scale = beta * projection
                for (offset in reflector.indices) {
                    a[step + offset][column] -= scale * reflector[offset]
                }
            }
            var rhsProjection = 0.0
            for (offset in reflector.indices) {
                rhsProjection += reflector[offset] * transformedRightHandSide[step + offset]
            }
            val rhsScale = beta * rhsProjection
            for (offset in reflector.indices) {
                transformedRightHandSide[step + offset] -= rhsScale * reflector[offset]
            }

            a[step][step] = alpha
            for (row in step + 1 until rows) a[row][step] = 0.0
        }

        val upperTriangular = Array(columns) { row ->
            DoubleArray(columns) { column ->
                if (column >= row) a[row][column] else 0.0
            }
        }
        return QrFactorization(upperTriangular, transformedRightHandSide, permutation)
    }

    private fun columnNorm(matrix: Array<DoubleArray>, startRow: Int, column: Int): Double {
        var norm = 0.0
        for (row in startRow until matrix.size) norm = hypot(norm, matrix[row][column])
        return norm
    }

    /**
     * One-sided Jacobi SVD for the small square R factor. Orthogonal column rotations
     * converge the columns toward mutually orthogonal vectors; their final norms are
     * the singular values. This avoids forming R^T R merely to estimate conditioning.
     */
    private fun singularValuesOf(matrix: Array<DoubleArray>): DoubleArray {
        val rows = matrix.size
        val columns = matrix.firstOrNull()?.size ?: 0
        if (rows == 0 || columns == 0) return DoubleArray(0)
        val rotated = Array(rows) { matrix[it].copyOf() }
        val convergenceTolerance = 8.0 * Math.ulp(1.0)

        repeat(100) {
            var changed = false
            for (first in 0 until columns - 1) {
                for (second in first + 1 until columns) {
                    var firstNormSquared = 0.0
                    var secondNormSquared = 0.0
                    var crossProduct = 0.0
                    for (row in 0 until rows) {
                        val a = rotated[row][first]
                        val b = rotated[row][second]
                        firstNormSquared += a * a
                        secondNormSquared += b * b
                        crossProduct += a * b
                    }
                    if (firstNormSquared == 0.0 || secondNormSquared == 0.0) continue
                    val orthogonalityLimit = convergenceTolerance *
                        sqrt(firstNormSquared) * sqrt(secondNormSquared)
                    if (abs(crossProduct) <= orthogonalityLimit) continue

                    val tau = (secondNormSquared - firstNormSquared) / (2.0 * crossProduct)
                    val tangent = if (tau >= 0.0) {
                        1.0 / (tau + hypot(1.0, tau))
                    } else {
                        -1.0 / (-tau + hypot(1.0, tau))
                    }
                    val cosine = 1.0 / sqrt(1.0 + tangent * tangent)
                    val sine = cosine * tangent
                    for (row in 0 until rows) {
                        val a = rotated[row][first]
                        val b = rotated[row][second]
                        rotated[row][first] = cosine * a - sine * b
                        rotated[row][second] = sine * a + cosine * b
                    }
                    changed = true
                }
            }
            if (!changed) return DoubleArray(columns) { column ->
                columnNorm(rotated, startRow = 0, column = column)
            }.sortedDescending().toDoubleArray()
        }

        return DoubleArray(columns) { column ->
            columnNorm(rotated, startRow = 0, column = column)
        }.sortedDescending().toDoubleArray()
    }
}
