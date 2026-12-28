package horizon.satscope

import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Interleaved signed little-endian 16-bit I,Q. A read never crosses a rate boundary. */
interface SignalSource : Closeable {
    val sampleIndex: Long
    val currentRate: Int
    /** Fill a caller-owned direct buffer, flip it for reading, return complex sample count or 0 at EOF. */
    fun read(target: ByteBuffer): Int
}

data class Span(val samples: Int, val rate: Int) {
    init { require(samples > 0 && rate > 0 && TimeBase.TICKS_PER_SECOND % rate == 0L) }
}

/** Takes ownership of the channel after successful construction. */
class FileReplaySource(private val file: FileChannel, spans: List<Span>) : SignalSource {
    private val plan = spans.toList()
    init {
        require(plan.isNotEmpty() && file.position() == 0L)
        require(file.size() == plan.sumOf { it.samples * 4L }) { "IQ byte count does not match rate table" }
    }

    private var part = 0
    private var used = 0
    private var failed = false
    override var sampleIndex = 0L
        private set
    override val currentRate get() = plan[part].rate

    override fun read(target: ByteBuffer): Int {
        check(!failed) { "Cannot resume a truncated replay" }
        require(target.isDirect && !target.isReadOnly && target.capacity() >= 4)
        target.clear()
        if (used == plan[part].samples) {
            if (part == plan.lastIndex) {
                target.limit(0)
                return 0
            }
            part++
            used = 0
        }
        val count = minOf(target.capacity() / 4, plan[part].samples - used)
        target.limit(count * 4)
        try {
            while (target.hasRemaining()) {
                if (file.read(target) <= 0) throw EOFException("Incomplete complex IQ block")
            }
        } catch (error: IOException) {
            // A partial read has already moved the file position. Never retry under a stale index.
            failed = true
            target.limit(0)
            throw error
        }
        target.flip()
        sampleIndex += count
        used += count
        return count
    }

    override fun close() = file.close()
}
