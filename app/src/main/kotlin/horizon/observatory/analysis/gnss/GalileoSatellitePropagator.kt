package horizon.observatory.analysis.gnss

import kotlin.math.*

/** Broadcast GTRF ECEF at an explicit GST time relative to the ephemeris reference week.
 * Clock includes eccentricity relativity, excludes BGD, signal health, Sagnac and OSNMA.
 * Caller must establish the absolute GST week and freshness independently. */
internal data class GalileoSatelliteState(
    val xMeters: Double, val yMeters: Double, val zMeters: Double,
    val clockBiasSeconds: Double, val relativitySeconds: Double
)
internal object GalileoSatellitePropagator {
    const val MU = 3.986004418e14
    const val EARTH_RATE = 7.2921151467e-5
    const val C = 299792458.0
    // Conservative diagnostic gate, not a broadcast validity guarantee.
    const val MAX_REFERENCE_AGE_SECONDS = 7200.0
    fun propagate(e: GalileoCedCandidate, gstSecondsFromReferenceWeek: Double): GalileoSatelliteState? {
        val w1=e.w1; val w2=e.w2; val w3=e.w3; val w4=e.w4
        if (!gstSecondsFromReferenceWeek.isFinite() || w1.toeSeconds !in 0 until 604800 ||
            w4.tocSeconds !in 0 until 604800 || e.svid !in 1..36 || w4.svid != e.svid ||
            listOf(w1.iod,w2.iod,w3.iod,w4.iod).any { it != e.iod }) return null
        val dt = gstSecondsFromReferenceWeek - w1.toeSeconds
        // Resolve toc nearest to toe, including week boundary, not arbitrary stale week folding.
        var toc = w4.tocSeconds.toDouble()
        if (toc-w1.toeSeconds > 302400) toc -= 604800
        if (toc-w1.toeSeconds < -302400) toc += 604800
        val tc = gstSecondsFromReferenceWeek-toc
        if (abs(dt)>MAX_REFERENCE_AGE_SECONDS || abs(tc)>MAX_REFERENCE_AGE_SECONDS) return null
        val a = w1.sqrtASqrtMeters*w1.sqrtASqrtMeters
        val ecc = w1.eccentricity
        if (a !in 2.0e7..4.0e7 || ecc !in 0.0..<1.0) return null
        val m = w1.m0Rad + (sqrt(MU/(a*a*a))+w3.deltaNRadPerSec)*dt
        if (!m.isFinite()) return null
        var E = m
        var converged = false
        for (j in 0 until 30) {
            val step = (E-ecc*sin(E)-m)/(1-ecc*cos(E))
            E -= step
            if (abs(step)<1e-13) { converged=true; break }
        }
        if (!converged) return null
        val v=atan2(sqrt(1-ecc*ecc)*sin(E),cos(E)-ecc)
        val phi=v+w2.omegaRad
        val s=sin(2*phi); val c=cos(2*phi)
        val u=phi+w3.cusRad*s+w3.cucRad*c
        val r=a*(1-ecc*cos(E))+w3.crsMeters*s+w3.crcMeters*c
        val i=w2.i0Rad+w2.iDotRadPerSec*dt+w4.cisRad*s+w4.cicRad*c
        val omega=w2.omega0Rad+(w3.omegaDotRadPerSec-EARTH_RATE)*dt-EARTH_RATE*w1.toeSeconds
        val xp=r*cos(u); val yp=r*sin(u)
        val rel=-2*sqrt(MU)*ecc*w1.sqrtASqrtMeters*sin(E)/(C*C)
        val state=GalileoSatelliteState(xp*cos(omega)-yp*cos(i)*sin(omega),
            xp*sin(omega)+yp*cos(i)*cos(omega),yp*sin(i),
            w4.af0Seconds+w4.af1SecPerSec*tc+w4.af2SecPerSec2*tc*tc+rel,rel)
        return state.takeIf { listOf(it.xMeters,it.yMeters,it.zMeters,it.clockBiasSeconds,it.relativitySeconds).all(Double::isFinite) }
    }
}
