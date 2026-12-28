package horizon.satscope

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SpectrumTest {
    @Test fun signedFrequencyCalibrationAndFadeAreReproducible() {
        assumeTrue(System.getProperty("os.name") == "Linux")
        val data = Spectrum.generate()
        assertTrue(data.isDirect && data.isReadOnly)
        assertEquals(18_000 * 1024, data.remaining())
        assertEquals(data, Spectrum.generate())
        fun db(row: Int, bin: Int) = (data.get(row * 1024 + bin).toInt() and 255) * 120.0 / 255 - 120
        fun peak(row: Int) = (0 until 1024).maxBy { db(row, it) }
        assertEquals(768, peak(0))
        assertEquals(640, peak(6000))
        assertEquals(512, peak(9000))
        assertEquals(384, peak(12000))
        assertEquals(256, peak(17999))
        assertEquals(-6.02, db(0, 768), 0.3)
        assertEquals(-12.04, db(0, 767), 0.3) // Hann neighbour
        assertEquals(-36.02, db(9000, 512), 0.5)
        assertEquals(-6.02, db(17999, 256), 0.3)
        val floor = (0 until 100).map { db(0, it) }
        assertTrue(floor.average() in -90.0..-75.0)
        assertTrue(floor.distinct().size > 10)
    }
}
