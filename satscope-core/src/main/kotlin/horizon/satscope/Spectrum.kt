package horizon.satscope

import java.nio.ByteBuffer

/** Synthetic half-hour pass. Generate once off the UI thread, then reuse the buffer. */
object Spectrum {
    const val ROWS = 18_000
    const val BINS = 1024
    const val ROW_MS = 100L
    const val SAMPLE_RATE = 12_000

    init { System.loadLibrary("satscope") }
    private external fun fill(output: ByteBuffer): Boolean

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
