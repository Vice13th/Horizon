package horizon.neurallab.contracts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GnssLoggerConstellationTest {
    @Test
    fun mapsAndroidConstellationValues() {
        assertEquals(GnssLoggerConstellation.GPS, GnssLoggerConstellation.fromAndroidValue(1))
        assertEquals(GnssLoggerConstellation.SBAS, GnssLoggerConstellation.fromAndroidValue(2))
        assertEquals(GnssLoggerConstellation.GLONASS, GnssLoggerConstellation.fromAndroidValue(3))
        assertEquals(GnssLoggerConstellation.QZSS, GnssLoggerConstellation.fromAndroidValue(4))
        assertEquals(GnssLoggerConstellation.BEIDOU, GnssLoggerConstellation.fromAndroidValue(5))
        assertEquals(GnssLoggerConstellation.GALILEO, GnssLoggerConstellation.fromAndroidValue(6))
        assertEquals(GnssLoggerConstellation.IRNSS, GnssLoggerConstellation.fromAndroidValue(7))
    }

    @Test
    fun rejectsUnknownAndUnsupportedConstellationValues() {
        listOf(-1, 0, 8, 255).forEach { value ->
            assertNull("value=$value", GnssLoggerConstellation.fromAndroidValue(value))
        }
    }

    @Test
    fun acceptsEveryDocumentedSvidIntervalEndpoint() {
        assertTrue(GnssLoggerConstellation.GPS.isValidSvid(1))
        assertTrue(GnssLoggerConstellation.GPS.isValidSvid(32))
        assertTrue(GnssLoggerConstellation.SBAS.isValidSvid(120))
        assertTrue(GnssLoggerConstellation.SBAS.isValidSvid(151))
        assertTrue(GnssLoggerConstellation.SBAS.isValidSvid(183))
        assertTrue(GnssLoggerConstellation.SBAS.isValidSvid(192))
        assertTrue(GnssLoggerConstellation.GLONASS.isValidSvid(1))
        assertTrue(GnssLoggerConstellation.GLONASS.isValidSvid(25))
        assertTrue(GnssLoggerConstellation.GLONASS.isValidSvid(93))
        assertTrue(GnssLoggerConstellation.GLONASS.isValidSvid(106))
        assertTrue(GnssLoggerConstellation.QZSS.isValidSvid(183))
        assertTrue(GnssLoggerConstellation.QZSS.isValidSvid(212))
        assertTrue(GnssLoggerConstellation.BEIDOU.isValidSvid(1))
        assertTrue(GnssLoggerConstellation.BEIDOU.isValidSvid(63))
        assertTrue(GnssLoggerConstellation.GALILEO.isValidSvid(1))
        assertTrue(GnssLoggerConstellation.GALILEO.isValidSvid(36))
        assertTrue(GnssLoggerConstellation.IRNSS.isValidSvid(1))
        assertTrue(GnssLoggerConstellation.IRNSS.isValidSvid(14))
    }

    @Test
    fun rejectsSvidsImmediatelyOutsideEveryDocumentedInterval() {
        val invalid = listOf(
            GnssLoggerConstellation.GPS to listOf(0, 33),
            GnssLoggerConstellation.SBAS to listOf(119, 152, 182, 193),
            GnssLoggerConstellation.GLONASS to listOf(0, 26, 92, 107),
            GnssLoggerConstellation.QZSS to listOf(182, 213),
            GnssLoggerConstellation.BEIDOU to listOf(0, 64),
            GnssLoggerConstellation.GALILEO to listOf(0, 37),
            GnssLoggerConstellation.IRNSS to listOf(0, 15)
        )
        invalid.forEach { (constellation, values) ->
            values.forEach { svid ->
                assertFalse("$constellation SVID=$svid", constellation.isValidSvid(svid))
            }
        }
    }
}
