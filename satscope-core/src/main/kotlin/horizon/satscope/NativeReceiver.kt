package horizon.satscope

import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Confined to a single replay worker. All profiles share the largest required block size. */
internal class NativeReceiver : Closeable {
    companion object {
        const val BLOCK = 4096
        init { System.loadLibrary("satscope") }
    }

    private external fun create(): Long
    private external fun destroy(address: Long)
    private external fun phase(address: Long): Double
    private external fun consume(
        address: Long, input: ByteBuffer, count: Int, hz: Int, offset: Int, output: ByteBuffer,
    ): Int

    val iq: ByteBuffer = ByteBuffer.allocateDirect(BLOCK * 4).order(ByteOrder.LITTLE_ENDIAN)
    val words: ByteBuffer = ByteBuffer.allocateDirect(BLOCK * 4).order(ByteOrder.nativeOrder())
    private var handle = create().also { check(it != 0L) { "Could not allocate receiver" } }

    val phaseRadians: Double
        get() {
            check(handle != 0L)
            return phase(handle)
        }

    fun decode(samples: Int, profile: DspProfile, offset: Int): Int {
        check(handle != 0L)
        require(samples in 1..BLOCK && iq.position() == 0 && iq.remaining() == samples * 4)
        val count = consume(handle, iq, samples, profile.rawHz, offset, words)
        check(count >= 0) { "Invalid receiver block" }
        return count
    }

    override fun close() {
        destroy(handle)
        handle = 0L
    }
}
