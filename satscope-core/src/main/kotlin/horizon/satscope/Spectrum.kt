package horizon.satscope

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Synthetic half-hour pass. Generate once off the UI thread, then reuse the buffer. */
object Spectrum {
    const val ROWS = 18_000
    const val BINS = 1024
    const val ROW_MS = 100L
    const val SAMPLE_RATE = 12_000
    const val SAMPLES_PER_ROW = SAMPLE_RATE / 10
    const val MAX_SAMPLES = 100 * SAMPLES_PER_ROW
    private const val ROW_BYTES = SAMPLES_PER_ROW * 4

    init { System.loadLibrary("satscope") }
    private external fun fill(output: ByteBuffer): Boolean
    private external fun renderIq(start: Long, output: ByteBuffer): Boolean
    private external fun transform(input: ByteBuffer, output: ByteBuffer): Boolean

    /** Up to 10 seconds of interleaved signed int16 I,Q, little-endian. */
    fun iq(startSample: Long, count: Int): ByteBuffer {
        require(count in 1..MAX_SAMPLES)
        require(startSample in 0L..(ROWS.toLong() * SAMPLES_PER_ROW - count))
        val buffer = ByteBuffer.allocateDirect(count * 4)
        check(renderIq(startSample, buffer))
        return buffer.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
    }

    /** First 1024 samples of each 1200-sample block. Leaves the caller's position and limit intact. */
    fun fft(iq: ByteBuffer): ByteBuffer {
        val bytes = iq.remaining()
        require(bytes in ROW_BYTES..(4 * MAX_SAMPLES) && bytes % ROW_BYTES == 0)
        val input = if (iq.isDirect) iq.slice() else ByteBuffer.allocateDirect(bytes).apply { put(iq.duplicate()) }
        val output = ByteBuffer.allocateDirect(bytes / ROW_BYTES * BINS)
        check(transform(input, output))
        return output.asReadOnlyBuffer()
    }

    /**
     * Row-major, earliest first. Bin k is (k - 512) × 12000/1024 Hz.
     * Unsigned byte u represents (u × 120/255 - 120) dBFS per bin.
     */
    fun generate(): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(ROWS * BINS)
        check(fill(buffer)) { "Spectrum fixture dimensions do not match native plan" }
        return buffer.asReadOnlyBuffer()
    }
}
