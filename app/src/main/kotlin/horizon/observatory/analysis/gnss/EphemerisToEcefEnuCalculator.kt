package horizon.observatory.analysis.gnss

import horizon.observatory.astronomy.CoordinateTransforms
import horizon.observatory.astronomy.EcefPositionKm
import horizon.observatory.astronomy.ObserverLocation
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

enum class BroadcastGeometryUnavailableReason {
    INVALID_OBSERVER,
    PROPAGATION_REJECTED,
    INVALID_GEOMETRY
}

data class BroadcastEphemerisGeometry(
    val satelliteEcefXMeters: Double,
    val satelliteEcefYMeters: Double,
    val satelliteEcefZMeters: Double,
    val eastMeters: Double,
    val northMeters: Double,
    val upMeters: Double,
    val rangeMeters: Double,
    val azimuthDegrees: Double,
    val elevationDegrees: Double,
    val satelliteClockBiasSeconds: Double,
    val relativitySeconds: Double,
    val gstSecondsFromReferenceWeek: Double,
    val provenance: String = "BROADCAST_EPHEMERIS_DERIVED_DIAGNOSTIC"
) {
    /** Velocity/range-rate is not calculated by the current broadcast propagator. */
    val rangeRateMetersPerSecond: Double? get() = null
}

sealed interface BroadcastGeometryResult {
    data class Available(val geometry: BroadcastEphemerisGeometry) : BroadcastGeometryResult
    data class Unavailable(val reason: BroadcastGeometryUnavailableReason) : BroadcastGeometryResult
}

/**
 * Converts the existing Galileo broadcast-derived ECEF state to observer-relative ENU.
 * The GST input is relative to the ephemeris reference week; this module does not resolve an
 * absolute GST epoch, transform time scales, or create a receiver position.
 */
internal object EphemerisToEcefEnuCalculator {
    fun calculate(
        ephemeris: GalileoCedCandidate,
        gstSecondsFromReferenceWeek: Double,
        observer: ObserverLocation
    ): BroadcastGeometryResult {
        if (!observer.latitudeDeg.isFinite() || observer.latitudeDeg !in -90.0..90.0 ||
            !observer.longitudeDeg.isFinite() || observer.longitudeDeg !in -180.0..180.0 ||
            !observer.altitudeKm.isFinite()
        ) {
            return BroadcastGeometryResult.Unavailable(BroadcastGeometryUnavailableReason.INVALID_OBSERVER)
        }
        val satellite = GalileoSatellitePropagator.propagate(ephemeris, gstSecondsFromReferenceWeek)
            ?: return BroadcastGeometryResult.Unavailable(BroadcastGeometryUnavailableReason.PROPAGATION_REJECTED)
        val observerEcef = observer.toEcef()
        val enuKm = CoordinateTransforms.ecefPositionToEnu(
            observerEcef,
            EcefPositionKm(
                satellite.xMeters / METERS_PER_KILOMETER,
                satellite.yMeters / METERS_PER_KILOMETER,
                satellite.zMeters / METERS_PER_KILOMETER
            ),
            observer.latRad,
            observer.lonRad
        )
        val eastKm = enuKm[0]
        val northKm = enuKm[1]
        val upKm = enuKm[2]
        val rangeKm = sqrt(eastKm * eastKm + northKm * northKm + upKm * upKm)
        if (!listOf(eastKm, northKm, upKm, rangeKm).all(Double::isFinite) || rangeKm <= 0.0) {
            return BroadcastGeometryResult.Unavailable(BroadcastGeometryUnavailableReason.INVALID_GEOMETRY)
        }
        var azimuth = atan2(eastKm, northKm)
        if (azimuth < 0.0) azimuth += 2.0 * PI
        val elevation = asin((upKm / rangeKm).coerceIn(-1.0, 1.0))
        val geometry = BroadcastEphemerisGeometry(
            satelliteEcefXMeters = satellite.xMeters,
            satelliteEcefYMeters = satellite.yMeters,
            satelliteEcefZMeters = satellite.zMeters,
            eastMeters = eastKm * METERS_PER_KILOMETER,
            northMeters = northKm * METERS_PER_KILOMETER,
            upMeters = upKm * METERS_PER_KILOMETER,
            rangeMeters = rangeKm * METERS_PER_KILOMETER,
            azimuthDegrees = Math.toDegrees(azimuth),
            elevationDegrees = Math.toDegrees(elevation),
            satelliteClockBiasSeconds = satellite.clockBiasSeconds,
            relativitySeconds = satellite.relativitySeconds,
            gstSecondsFromReferenceWeek = gstSecondsFromReferenceWeek
        )
        return if (listOf(
                geometry.satelliteEcefXMeters, geometry.satelliteEcefYMeters, geometry.satelliteEcefZMeters,
                geometry.eastMeters, geometry.northMeters, geometry.upMeters, geometry.rangeMeters,
                geometry.azimuthDegrees, geometry.elevationDegrees, geometry.satelliteClockBiasSeconds,
                geometry.relativitySeconds
            ).all(Double::isFinite)
        ) {
            BroadcastGeometryResult.Available(geometry)
        } else {
            BroadcastGeometryResult.Unavailable(BroadcastGeometryUnavailableReason.INVALID_GEOMETRY)
        }
    }

    private const val METERS_PER_KILOMETER = 1000.0
}
