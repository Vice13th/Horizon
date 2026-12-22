package horizon.observatory.ui.gnss

import horizon.observatory.astronomy.identity.GnssConstellationRegistry
import horizon.observatory.astronomy.identity.RawGnssSignalIdentity
import horizon.observatory.domain.gnss.SatelliteEvidence
import horizon.observatory.domain.gnss.SatelliteEvidenceMatch
import java.util.Locale

data class ObservedSatelliteStatusRow(
    val identity: String,
    val constellationGroup: String,
    val rawConstellationType: Int,
    val rawSvid: Int,
    val observationMonotonicTimestampNs: Long?,
    val statusMonotonicTimestampNs: Long?,
    val carrierFrequencyHz: Double?,
    val carrierBand: String,
    val carrierFrequency: String,
    val cn0: String,
    val elevation: String,
    val azimuth: String,
    val usedInFix: String,
    val match: String
)

data class ObservedSatelliteStatusGroup(
    val constellationType: Int,
    val label: String,
    val rows: List<ObservedSatelliteStatusRow>
)

/**
 * Read-only presentation of Android-observed satellite fields. No position, integrity, or
 * navigation-health conclusions are derived here.
 */
object ObservedSatelliteStatusModel {
    fun from(evidence: List<SatelliteEvidence>): List<ObservedSatelliteStatusGroup> =
        evidence
            .map(::format)
            .groupBy { it.rawConstellationType }
            .toSortedMap()
            .map { (type, rows) ->
                ObservedSatelliteStatusGroup(
                    constellationType = type,
                    label = rows.first().constellationGroup,
                    rows = rows.sortedWith(
                        compareBy<ObservedSatelliteStatusRow> { it.rawSvid }
                            .thenBy {
                                it.carrierFrequencyHz?.takeIf { frequency -> frequency.isFinite() && frequency > 0.0 }
                                    ?: Double.POSITIVE_INFINITY
                            }
                            .thenBy { it.identity }
                            .thenBy { it.match }
                            .thenBy { it.cn0 }
                            .thenBy { it.elevation }
                            .thenBy { it.azimuth }
                            .thenBy { it.usedInFix }
                    )
                )
            }

    private fun format(evidence: SatelliteEvidence): ObservedSatelliteStatusRow {
        val rawIdentity = RawGnssSignalIdentity(
            constellationType = evidence.constellationType,
            svid = evidence.svid,
            carrierFrequencyHz = evidence.carrierFrequencyHz
        )
        val resolution = GnssConstellationRegistry.resolve(rawIdentity)
        val constellationGroup = resolution.constellation?.label
            ?: "Unknown constellation ${evidence.constellationType}"
        val identity = resolution.displayLabel
        val frequencyHz = evidence.carrierFrequencyHz?.takeIf { it.isFinite() && it > 0.0 }
        val frequencyMHz = frequencyHz?.div(1.0e6)
        val band = frequencyMHz?.let(::knownBand)

        return ObservedSatelliteStatusRow(
            identity = identity,
            constellationGroup = constellationGroup,
            rawConstellationType = evidence.constellationType,
            rawSvid = evidence.svid,
            observationMonotonicTimestampNs = evidence.observationMonotonicTimestampNs,
            statusMonotonicTimestampNs = evidence.statusMonotonicTimestampNs,
            carrierFrequencyHz = evidence.carrierFrequencyHz,
            carrierBand = band ?: "UNKNOWN",
            carrierFrequency = frequencyMHz?.let { String.format(Locale.ROOT, "%.3f MHz", it) } ?: "UNAVAILABLE",
            cn0 = evidence.cn0DbHz.display(1, " dB-Hz"),
            elevation = evidence.elevationDegrees.display(1, "°"),
            azimuth = evidence.azimuthDegrees.display(1, "°"),
            usedInFix = when (evidence.usedInFix) {
                true -> "YES"
                false -> "NO"
                null -> "UNKNOWN"
            },
            match = when (evidence.match) {
                SatelliteEvidenceMatch.STATUS_AND_RAW_MATCH -> "STATUS + RAW"
                SatelliteEvidenceMatch.STATUS_ONLY -> "STATUS ONLY"
                SatelliteEvidenceMatch.RAW_ONLY -> "RAW ONLY"
            }
        )
    }

    private fun knownBand(frequencyMHz: Double): String? = when {
        near(frequencyMHz, 1575.420) -> "L1 / E1 / B1C"
        near(frequencyMHz, 1227.600) -> "L2"
        near(frequencyMHz, 1176.450) -> "L5 / E5a / B2a"
        near(frequencyMHz, 1207.140) -> "E5b / B2I"
        near(frequencyMHz, 1278.750) -> "E6 / L6"
        near(frequencyMHz, 1561.098) -> "B1I"
        near(frequencyMHz, 1268.520) -> "B3I"
        near(frequencyMHz, 1202.025) -> "G3"
        near(frequencyMHz, 2492.028) -> "S"
        frequencyMHz in 1598.0..1606.0 -> "GLONASS L1"
        frequencyMHz in 1242.0..1249.0 -> "GLONASS L2"
        else -> null
    }

    private fun near(value: Double, nominal: Double): Boolean = kotlin.math.abs(value - nominal) <= 0.15

    private fun Double?.display(decimals: Int, suffix: String): String =
        this?.takeIf { it.isFinite() }?.let { String.format(Locale.ROOT, "%.${decimals}f%s", it, suffix) }
            ?: "UNAVAILABLE"

}
