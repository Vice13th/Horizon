package horizon.observatory.domain.coordinate

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Geodesic surface distance on a mean-radius sphere; altitude is deliberately excluded. */
object CoordinateDistance {
    private const val MEAN_EARTH_RADIUS_METERS = 6_371_008.8

    fun haversineMeters(
        latitudeA: Double,
        longitudeA: Double,
        latitudeB: Double,
        longitudeB: Double
    ): Double? {
        if (!listOf(latitudeA, longitudeA, latitudeB, longitudeB).all(Double::isFinite)) return null
        if (latitudeA !in -90.0..90.0 || latitudeB !in -90.0..90.0) return null
        if (longitudeA !in -180.0..180.0 || longitudeB !in -180.0..180.0) return null
        val lat1 = Math.toRadians(latitudeA)
        val lat2 = Math.toRadians(latitudeB)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(longitudeB - longitudeA)
        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val a = (sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon).coerceIn(0.0, 1.0)
        return 2.0 * MEAN_EARTH_RADIUS_METERS * atan2(sqrt(a), sqrt(1.0 - a))
    }
}
