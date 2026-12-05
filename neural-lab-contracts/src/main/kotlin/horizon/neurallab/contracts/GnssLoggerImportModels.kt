package horizon.neurallab.contracts

/**
 * Android GnssStatus constellation identifiers and their documented SVID intervals.
 *
 * UNKNOWN is intentionally not represented: unsupported constellation values must be rejected.
 */
enum class GnssLoggerConstellation(
    val androidValue: Int,
    val displayName: String,
    private val validSvidRanges: List<IntRange>
) {
    GPS(1, "GPS", listOf(1..32)),
    SBAS(2, "SBAS", listOf(120..151, 183..192)),
    GLONASS(3, "GLONASS", listOf(1..25, 93..106)),
    QZSS(4, "QZSS", listOf(183..212)),
    BEIDOU(5, "BeiDou", listOf(1..63)),
    GALILEO(6, "Galileo", listOf(1..36)),
    IRNSS(7, "NavIC / IRNSS", listOf(1..14));

    fun isValidSvid(svid: Int): Boolean = validSvidRanges.any { svid in it }

    companion object {
        fun fromAndroidValue(value: Int): GnssLoggerConstellation? =
            entries.firstOrNull { it.androidValue == value }
    }
}

data class GnssLoggerCn0Summary(
    val minimumDbHz: Double,
    val meanDbHz: Double,
    val maximumDbHz: Double
)

data class GnssLoggerImportIssue(
    val lineNumber: Int,
    val reason: String
)

/**
 * Aggregate-only import result. No raw measurement row or source URI is retained.
 */
data class GnssLoggerImportSummary(
    val bytesRead: Long,
    val rawRows: Int,
    val validRows: Int,
    val invalidRows: Int,
    val uniqueSatellites: Int,
    val signalRowsByConstellation: Map<GnssLoggerConstellation, Int>,
    val satellitesByConstellation: Map<GnssLoggerConstellation, Int>,
    val cn0Summary: GnssLoggerCn0Summary?,
    val issues: List<GnssLoggerImportIssue>
)
