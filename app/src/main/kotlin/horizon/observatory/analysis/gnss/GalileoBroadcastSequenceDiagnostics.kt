package horizon.observatory.analysis.gnss

data class GalileoSequenceObservation(
    val sessionId: String,
    val svid: Int,
    val monotonicNs: Long?,
    val iodNav: Int?,
    val wordType: Int?
)

enum class GalileoSequenceFindingKind {
    INVALID_RECORD,
    IODNAV_CHANGED,
    MONOTONIC_TIME_REGRESSION,
    OBSERVATION_GAP
}

data class GalileoSequenceFinding(
    val kind: GalileoSequenceFindingKind,
    val currentRowIndex: Int,
    val previousRowIndex: Int? = null,
    val previousMonotonicNs: Long? = null,
    val currentMonotonicNs: Long? = null,
    val previousIodNav: Int? = null,
    val currentIodNav: Int? = null,
    val diagnosticOnly: Boolean = true
)

data class GalileoSequenceDiagnostics(
    val inputRows: Int,
    val findings: List<GalileoSequenceFinding>
)

/**
 * Detects observable IOD changes and monotonic-time discontinuities in callback order.
 * It does not infer a missing word sequence, classify a change as malicious, or repair timestamps.
 */
class GalileoBroadcastSequenceDiagnostics(
    private val maximumObservationGapNs: Long
) {
    init {
        require(maximumObservationGapNs > 0L)
    }

    private data class Key(val sessionId: String, val svid: Int)
    private data class Indexed(val index: Int, val observation: GalileoSequenceObservation)

    fun inspect(observations: List<GalileoSequenceObservation>): GalileoSequenceDiagnostics {
        val findings = mutableListOf<GalileoSequenceFinding>()
        val valid = mutableListOf<Indexed>()
        observations.forEachIndexed { index, observation ->
            val invalid = observation.sessionId.isBlank() || observation.svid !in 1..36 ||
                observation.monotonicNs?.let { it < 0L } == true ||
                observation.iodNav?.let { it !in 0..1023 } == true ||
                observation.wordType?.let { it !in 1..10 } == true
            if (invalid) {
                findings += GalileoSequenceFinding(
                    kind = GalileoSequenceFindingKind.INVALID_RECORD,
                    currentRowIndex = index,
                    currentMonotonicNs = observation.monotonicNs,
                    currentIodNav = observation.iodNav
                )
            } else {
                valid += Indexed(index, observation)
            }
        }

        valid.groupBy { Key(it.observation.sessionId, it.observation.svid) }.values.forEach { rows ->
            rows.zipWithNext().forEach { (previous, current) ->
                val before = previous.observation
                val now = current.observation
                if (before.iodNav != null && now.iodNav != null && before.iodNav != now.iodNav) {
                    findings += GalileoSequenceFinding(
                        kind = GalileoSequenceFindingKind.IODNAV_CHANGED,
                        currentRowIndex = current.index,
                        previousRowIndex = previous.index,
                        previousMonotonicNs = before.monotonicNs,
                        currentMonotonicNs = now.monotonicNs,
                        previousIodNav = before.iodNav,
                        currentIodNav = now.iodNav
                    )
                }
                val previousTime = before.monotonicNs
                val currentTime = now.monotonicNs
                if (previousTime != null && currentTime != null) {
                    val delta = currentTime - previousTime
                    val kind = when {
                        delta < 0L -> GalileoSequenceFindingKind.MONOTONIC_TIME_REGRESSION
                        delta > maximumObservationGapNs -> GalileoSequenceFindingKind.OBSERVATION_GAP
                        else -> null
                    }
                    if (kind != null) {
                        findings += GalileoSequenceFinding(
                            kind = kind,
                            currentRowIndex = current.index,
                            previousRowIndex = previous.index,
                            previousMonotonicNs = previousTime,
                            currentMonotonicNs = currentTime,
                            previousIodNav = before.iodNav,
                            currentIodNav = now.iodNav
                        )
                    }
                }
            }
        }
        return GalileoSequenceDiagnostics(
            inputRows = observations.size,
            findings = findings.sortedWith(compareBy<GalileoSequenceFinding>({ it.currentRowIndex }, { it.kind }))
        )
    }
}
