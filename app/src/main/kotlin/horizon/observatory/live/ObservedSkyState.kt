package horizon.observatory.live

import horizon.observatory.astronomy.identity.GnssSatelliteId
import horizon.observatory.domain.gnss.SatelliteEvidence

/**
 * One satellite of the OBSERVED sky layer: azimuth/elevation exactly as reported by the receiver
 * (SatelliteEvidence), true-north referenced. Never contains predicted values.
 */
data class ObservedSkyPoint(
    val satelliteId: GnssSatelliteId,
    val azimuthDeg: Double,
    val elevationDeg: Double,
    val cn0DbHz: Double?,
    val usedInFix: Boolean?
)

/**
 * Typed observed-layer state for the sky plot. A satellite with missing or non-finite az/el is NOT
 * plotted and NOT given a placeholder position; it is counted in [excludedWithoutGeometry] so the
 * UI can say so. (MISSING DATA != ZERO DATA.)
 */
data class ObservedSkyState(
    val points: List<ObservedSkyPoint>,
    val excludedWithoutGeometry: Int
) {
    companion object {
        val EMPTY = ObservedSkyState(emptyList(), 0)

        fun from(evidence: List<SatelliteEvidence>): ObservedSkyState {
            val points = ArrayList<ObservedSkyPoint>()
            var excluded = 0
            for (e in evidence) {
                val az = e.azimuthDegrees
                val el = e.elevationDegrees
                if (az == null || el == null || !az.isFinite() || !el.isFinite()) {
                    excluded++
                    continue
                }
                points.add(
                    ObservedSkyPoint(
                        satelliteId = GnssSatelliteId(e.constellationType, e.svid),
                        azimuthDeg = az,
                        elevationDeg = el,
                        cn0DbHz = e.cn0DbHz,
                        usedInFix = e.usedInFix
                    )
                )
            }
            return ObservedSkyState(points, excluded)
        }
    }
}

data class SkyPlotBand(val label: String, val count: Int)

data class ConstellationSignalSummary(
    val constellationType: Int,
    val satelliteCount: Int,
    val positiveCn0Count: Int,
    val zeroCn0Count: Int,
    val medianCn0DbHz: Double?
)

data class SkyPlotScienceData(
    val cn0Bands: List<SkyPlotBand>,
    val elevationBands: List<SkyPlotBand>,
    val constellationSignals: List<ConstellationSignalSummary>,
    val missingCn0Count: Int
) {
    companion object {
        fun from(state: ObservedSkyState): SkyPlotScienceData {
            val cn0Counts = MutableList(5) { 0 }
            val elevationCounts = MutableList(6) { 0 }
            var missingCn0 = 0

            state.points.forEach { point ->
                val cn0 = point.cn0DbHz?.takeIf(Double::isFinite)
                if (cn0 == null) {
                    missingCn0++
                } else {
                    val index = when {
                        cn0 < 10.0 -> 0
                        cn0 < 20.0 -> 1
                        cn0 < 30.0 -> 2
                        cn0 < 40.0 -> 3
                        else -> 4
                    }
                    cn0Counts[index]++
                }

                val elevation = point.elevationDeg
                val elevationIndex = when {
                    elevation < 0.0 -> 0
                    elevation < 15.0 -> 1
                    elevation < 30.0 -> 2
                    elevation < 45.0 -> 3
                    elevation < 60.0 -> 4
                    else -> 5
                }
                elevationCounts[elevationIndex]++
            }

            val constellationSignals = state.points
                .groupBy { it.satelliteId.constellationType }
                .map { (type, points) ->
                    val reportedCn0 = points.mapNotNull { it.cn0DbHz?.takeIf(Double::isFinite) }
                    val cn0 = reportedCn0.filter { it > 0.0 }.sorted()
                    val middle = cn0.size / 2
                    val median = when {
                        cn0.isEmpty() -> null
                        cn0.size % 2 == 1 -> cn0[middle]
                        else -> (cn0[middle - 1] + cn0[middle]) / 2.0
                    }
                    ConstellationSignalSummary(
                        constellationType = type,
                        satelliteCount = points.size,
                        positiveCn0Count = cn0.size,
                        zeroCn0Count = reportedCn0.count { it == 0.0 },
                        medianCn0DbHz = median
                    )
                }
                .sortedBy { it.constellationType }

            return SkyPlotScienceData(
                cn0Bands = listOf("<10", "10-19", "20-29", "30-39", "40+")
                    .mapIndexed { index, label -> SkyPlotBand(label, cn0Counts[index]) },
                elevationBands = listOf("<0", "0-14", "15-29", "30-44", "45-59", "60+")
                    .mapIndexed { index, label -> SkyPlotBand(label, elevationCounts[index]) },
                constellationSignals = constellationSignals,
                missingCn0Count = missingCn0
            )
        }
    }
}
