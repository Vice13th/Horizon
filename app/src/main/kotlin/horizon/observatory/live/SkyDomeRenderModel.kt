package horizon.observatory.live

/**
 * Immutable presentation snapshot for one SkyDome draw state.
 *
 * Projection is recomputed only when the observed points, heading or camera angles change,
 * not for every Canvas draw. Source observations remain attached and are never rewritten.
 */
data class ProjectedSkySatellite(
    val source: ObservedSkyPoint,
    val projection: DomePoint,
    val cn0Fraction: Double?,
    val label: String
)

object SkyDomeRenderModel {
    fun project(
        points: List<ObservedSkyPoint>,
        headingDeg: Double,
        yawRad: Double,
        pitchRad: Double
    ): List<ProjectedSkySatellite> {
        if (!headingDeg.isFinite() || !yawRad.isFinite() || !pitchRad.isFinite()) return emptyList()

        return points.mapNotNull { point ->
            if (!point.azimuthDeg.isFinite() || !point.elevationDeg.isFinite()) return@mapNotNull null
            val projection = SkyDomeMath.project(
                point.azimuthDeg - headingDeg,
                point.elevationDeg,
                yawRad,
                pitchRad
            ) ?: return@mapNotNull null

            ProjectedSkySatellite(
                source = point,
                projection = projection,
                cn0Fraction = SkyDomeStyle.cn0Fraction(point.cn0DbHz),
                label = SkyDomeStyle.label(
                    point.satelliteId.constellationType,
                    point.satelliteId.svid
                )
            )
        }.sortedByDescending { it.projection.depth }
    }
}
