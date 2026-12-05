package horizon.observatory.live

import horizon.observatory.astronomy.identity.GnssSatelliteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyDomeRenderModelTest {
    private fun point(
        svid: Int,
        azimuth: Double,
        elevation: Double,
        cn0: Double? = 35.0,
        usedInFix: Boolean? = true
    ) = ObservedSkyPoint(
        satelliteId = GnssSatelliteId(1, svid),
        azimuthDeg = azimuth,
        elevationDeg = elevation,
        cn0DbHz = cn0,
        usedInFix = usedInFix
    )

    @Test
    fun `projection preserves source identity and optional evidence`() {
        val projected = SkyDomeRenderModel.project(
            listOf(point(12, 45.0, 30.0, cn0 = null, usedInFix = null)),
            headingDeg = 0.0,
            yawRad = 0.0,
            pitchRad = 0.6
        ).single()

        assertEquals(GnssSatelliteId(1, 12), projected.source.satelliteId)
        assertEquals(45.0, projected.source.azimuthDeg, 0.0)
        assertNull(projected.cn0Fraction)
        assertNull(projected.source.usedInFix)
        assertEquals("G12", projected.label)
    }

    @Test
    fun `projected satellites are ordered far to near`() {
        val projected = SkyDomeRenderModel.project(
            listOf(point(1, 0.0, 0.0), point(2, 180.0, 0.0)),
            headingDeg = 0.0,
            yawRad = 0.0,
            pitchRad = 0.6
        )

        assertEquals(listOf(1, 2), projected.map { it.source.satelliteId.svid })
        assertTrue(projected.first().projection.depth > projected.last().projection.depth)
    }

    @Test
    fun `invalid geometry is omitted without zero substitution`() {
        val projected = SkyDomeRenderModel.project(
            listOf(point(1, Double.NaN, 10.0), point(2, 20.0, Double.POSITIVE_INFINITY), point(3, 0.0, 0.0)),
            headingDeg = 0.0,
            yawRad = 0.0,
            pitchRad = 0.6
        )

        assertEquals(listOf(3), projected.map { it.source.satelliteId.svid })
    }
}
