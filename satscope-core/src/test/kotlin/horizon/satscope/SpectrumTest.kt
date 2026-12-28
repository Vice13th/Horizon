package horizon.satscope

import java.nio.ByteBuffer
import java.nio.ByteOrder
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
        for (start in listOf(0, 8950, 17900)) {
            val iq = Spectrum.iq(start * 1200L, 120_000)
            assertTrue(iq.isDirect && iq.isReadOnly)
            assertEquals(ByteOrder.LITTLE_ENDIAN, iq.order())
            val fft = Spectrum.fft(iq)
            assertTrue(fft.isDirect && fft.isReadOnly)
            val expected = data.duplicate()
            expected.position(start * 1024)
            expected.limit((start + 100) * 1024)
            assertEquals(expected, fft)
        }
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

    @Test fun overlappingReadsMatchAndRespectInputView() {
        assumeTrue(System.getProperty("os.name") == "Linux")
        val a = Spectrum.iq(1187, 2634)
        a.position(13 * 4)
        a.limit(1213 * 4)
        val b = Spectrum.iq(1200, 1200)
        assertEquals(b, a)
        assertEquals(Spectrum.fft(b), Spectrum.fft(a))
        assertEquals(52, a.position())
        assertEquals(1213 * 4, a.limit())
        val c = Spectrum.iq(1201, 1500)
        val d = Spectrum.iq(1397, 1304)
        c.position(196 * 4)
        assertEquals(d, c)
        assertEquals(4, Spectrum.iq(21_599_999L, 1).remaining())
    }

    @Test fun rejectsOversizedAndIncompleteRequests() {
        assumeTrue(System.getProperty("os.name") == "Linux")
        for (count in listOf(0, -1, 120001, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { Spectrum.iq(0, count) }
        }
        for (start in listOf(-1L, 21_599_999L, Long.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { Spectrum.iq(start, 2) }
        }
        for (bytes in listOf(0, 4799, 4801, 101 * 4800)) {
            assertThrows(IllegalArgumentException::class.java) { Spectrum.fft(ByteBuffer.allocate(bytes)) }
        }
        val silent = ByteBuffer.allocate(4800)
        silent.putShort(1024 * 4, 32767)
        assertEquals(ByteBuffer.allocate(1024), Spectrum.fft(silent))
    }
}
