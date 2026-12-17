package horizon.observatory.domain.model

data class IntegrityAuditResult(
    val observationCount: Int,
    val firstSequence: Long?,
    val lastSequence: Long?,
    val sequenceContiguous: Boolean,
    val ingestionTimestampsNonDecreasing: Boolean,
    val ingestionTimestampedObservationCount: Int,
    val sourceTimestampRegressions: Int,
    val sourceTimestampedObservationCount: Int
) {
    /** Integrity requires a complete serialized ingress clock plus contiguous sequence order. */
    val isClean: Boolean =
        sequenceContiguous &&
            ingestionTimestampsNonDecreasing &&
            ingestionTimestampedObservationCount == observationCount

    @Deprecated("Use ingestionTimestampsNonDecreasing; source timestamps may legitimately arrive out of order.")
    val monotonicTimestampsNonDecreasing: Boolean
        get() = ingestionTimestampsNonDecreasing

    @Deprecated("Use ingestionTimestampedObservationCount")
    val timestampedObservationCount: Int
        get() = ingestionTimestampedObservationCount
}

object IntegrityAudit {
    fun audit(observations: List<RawObservationView>): IntegrityAuditResult {
        val builder = IncrementalIntegrityAudit()
        observations.sortedBy { it.sequenceNumber }.forEach(builder::append)
        return builder.finish()
    }
}

/**
 * One-pass integrity accumulator for ordered database pages.
 *
 * Rows must be provided in strictly increasing sequence order, as emitted by
 * ObservationDao.getObservationPage(). It retains counters and prior clock values only,
 * rather than a second list of all observations. Source-time regressions are compared per
 * known timestamp domain; unknown-domain rows are counted but not compared.
 */
class IncrementalIntegrityAudit {
    private var count = 0
    private var first: Long? = null
    private var last: Long? = null
    private var contiguous = true
    private var previousIngestion: Long? = null
    private var ingestionNonDecreasing = true
    private var ingestionCount = 0
    private val previousSourceByDomain = mutableMapOf<TimestampDomain, Long>()
    private var sourceRegressions = 0
    private var sourceCount = 0

    fun append(row: RawObservationView) {
        val priorSequence = last
        require(priorSequence == null || row.sequenceNumber > priorSequence) {
            "Incremental integrity audit requires strictly increasing sequence numbers: prior=" + priorSequence + " next=" + row.sequenceNumber
        }

        count += 1
        if (first == null) first = row.sequenceNumber
        last = row.sequenceNumber
        if (row.sequenceNumber != count.toLong()) contiguous = false

        row.ingestionMonotonicTimestampNs?.let { timestamp ->
            val previous = previousIngestion
            if (previous != null && timestamp < previous) ingestionNonDecreasing = false
            previousIngestion = timestamp
            ingestionCount += 1
        }

        row.sourceMonotonicTimestampNs?.let { timestamp ->
            sourceCount += 1
            if (row.timestampDomain != TimestampDomain.UNKNOWN) {
                val previous = previousSourceByDomain[row.timestampDomain]
                if (previous != null && timestamp < previous) sourceRegressions += 1
                previousSourceByDomain[row.timestampDomain] = timestamp
            }
        }
    }

    fun finish(): IntegrityAuditResult = IntegrityAuditResult(
        observationCount = count,
        firstSequence = first,
        lastSequence = last,
        sequenceContiguous = contiguous,
        ingestionTimestampsNonDecreasing = ingestionNonDecreasing,
        ingestionTimestampedObservationCount = ingestionCount,
        sourceTimestampRegressions = sourceRegressions,
        sourceTimestampedObservationCount = sourceCount
    )
}

/**
 * Audits ordered keyset pages without materializing the complete session.
 *
 * [readPage] must return rows in ascending sequence order and must apply
 * `sequenceNumber > afterSequence` plus the requested [limit]. The accumulator
 * retains only scalar state, so memory use is bounded by one page.
 */
suspend fun auditOrderedObservationPages(
    pageSize: Int,
    readPage: suspend (afterSequence: Long, limit: Int) -> List<RawObservationView>
): IntegrityAuditResult {
    require(pageSize > 0) { "pageSize must be positive" }
    val accumulator = IncrementalIntegrityAudit()
    var afterSequence = Long.MIN_VALUE

    while (true) {
        val page = readPage(afterSequence, pageSize)
        if (page.isEmpty()) break
        require(page.size <= pageSize) {
            "Page size ${page.size} exceeded requested limit $pageSize"
        }
        page.forEach(accumulator::append)
        afterSequence = page.last().sequenceNumber
    }

    return accumulator.finish()
}

data class RawObservationView(
    val sequenceNumber: Long,
    val sourceMonotonicTimestampNs: Long?,
    val ingestionMonotonicTimestampNs: Long? = sourceMonotonicTimestampNs,
    val provider: String = "UNKNOWN",
    val timestampDomain: TimestampDomain = TimestampDomain.UNKNOWN
)
