package horizon.observatory.live

data class ObservedSignalDiagnostics(
    val visibleCount: Int,
    val usedInFixCount: Int,
    val knownCn0Count: Int,
    val zeroCn0Count: Int,
    val weakSignalCount: Int,
    val strongSignalCount: Int,
    val medianCn0DbHz: Double?,
    val medianElevationDeg: Double?,
    val geometryExcludedCount: Int
) {
    companion object {
        fun from(state: ObservedSkyState): ObservedSignalDiagnostics {
            val points = state.points
            val cn0 = points.mapNotNull { it.cn0DbHz?.takeIf(Double::isFinite) }.sorted()
            val elevations = points.map { it.elevationDeg }.filter(Double::isFinite).sorted()
            fun median(values: List<Double>): Double? {
                if (values.isEmpty()) return null
                val middle = values.size / 2
                return if (values.size % 2 == 1) values[middle]
                else (values[middle - 1] + values[middle]) / 2.0
            }
            return ObservedSignalDiagnostics(
                visibleCount = points.size,
                usedInFixCount = points.count { it.usedInFix == true },
                knownCn0Count = cn0.size,
                zeroCn0Count = cn0.count { it == 0.0 },
                weakSignalCount = cn0.count { it < 20.0 },
                strongSignalCount = cn0.count { it >= 35.0 },
                medianCn0DbHz = median(cn0),
                medianElevationDeg = median(elevations),
                geometryExcludedCount = state.excludedWithoutGeometry
            )
        }
    }
}
