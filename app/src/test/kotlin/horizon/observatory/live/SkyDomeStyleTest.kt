package horizon.observatory.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SkyDomeStyleTest {
    @Test fun missingOrNonFiniteCn0IsNull() {
        assertNull(SkyDomeStyle.cn0Fraction(null))
        assertNull(SkyDomeStyle.cn0Fraction(Double.NaN))
    }
    @Test fun cn0MapsAndClamps() {
        assertEquals(0.0, SkyDomeStyle.cn0Fraction(10.0)!!, 1e-12)
        assertEquals(0.5, SkyDomeStyle.cn0Fraction(35.0)!!, 1e-12)
        assertEquals(1.0, SkyDomeStyle.cn0Fraction(60.0)!!, 1e-12)
    }
    @Test fun labels() {
        assertEquals("G12", SkyDomeStyle.label(1, 12))
        assertEquals("E5", SkyDomeStyle.label(6, 5))
        assertEquals("?9", SkyDomeStyle.label(99, 9))
    }

    @Test fun constellationNamesAreHumanReadableAndUnknownCodesRemainExplicit() {
        assertEquals("GPS", SkyDomeStyle.constellationName(1))
        assertEquals("SBAS", SkyDomeStyle.constellationName(2))
        assertEquals("GLONASS", SkyDomeStyle.constellationName(3))
        assertEquals("QZSS", SkyDomeStyle.constellationName(4))
        assertEquals("BeiDou", SkyDomeStyle.constellationName(5))
        assertEquals("Galileo", SkyDomeStyle.constellationName(6))
        assertEquals("IRNSS / NavIC", SkyDomeStyle.constellationName(7))
        assertEquals("Unmapped constellation (Android type 99)", SkyDomeStyle.constellationName(99))
    }
}
