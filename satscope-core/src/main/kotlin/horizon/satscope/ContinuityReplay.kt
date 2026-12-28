package horizon.satscope

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

data class ReplayResult(
    val frames: Int, val samples: Long, val rateSegments: Int,
    val levels: List<Int>, val fullBlockP95Nanos: Long,
    val p95NanosByRate: Map<Int, Long>,
)

/** Offline loopback only. The policy clock and the compressed IQ fixture are deliberately separate. */
object ContinuityReplay {
    private const val OFFSET = 3719
    private const val FRAMES = 8

    private fun word(sequence: Int): Int {
        val value = (sequence * 73 + 19) and 255
        return (0xA5 shl 24) or (sequence shl 16) or (value shl 8) or (0xA5 xor sequence xor value)
    }

    private fun ramp(): List<DspProfile> {
        var second = 0
        val governor = Governor(
            Clock { second * 1_000_000_000L },
            ThermalSource { Conditions(if (second <= 85) 4 else 0) },
            Channel(OFFSET, 6000),
        )
        val profiles = mutableListOf(governor.profile)
        for (t in 0..260) {
            second = t
            governor.poll()?.let { profiles.add(it.profile) }
        }
        check(profiles.map { it.level } == listOf(0, 1, 2, 3, 4, 3, 2, 1, 0))
        return profiles
    }

    // Independent analytic signal at absolute sample times. Changes cut across frame and bit boundaries.
    private fun generate(file: File, spans: List<Span>) {
        val buffer = ByteBuffer.allocateDirect(16384).order(ByteOrder.LITTLE_ENDIAN)
        var ticks = 0L
        file.outputStream().channel.use { channel ->
            fun flush() {
                buffer.flip()
                while (buffer.hasRemaining()) check(channel.write(buffer) > 0)
                buffer.clear()
            }
            for (span in spans) {
                val duration = TimeBase.TICKS_PER_SECOND / span.rate
                repeat(span.samples) {
                    val bit = (ticks / 12000).toInt()
                    val sign = if (word(bit / 32) ushr (31 - bit % 32) and 1 == 1) 1 else -1
                    val angle = 2 * PI * OFFSET * ticks / TimeBase.TICKS_PER_SECOND
                    buffer.putShort((sign * 16000 * cos(angle)).toInt().toShort())
                    buffer.putShort((sign * 16000 * sin(angle)).toInt().toShort())
                    if (!buffer.hasRemaining()) flush()
                    ticks += duration
                }
            }
            flush()
        }
        check(ticks == FRAMES * 32 * 12000L)
    }

    fun run(cacheDir: File): ReplayResult {
        val profiles = ramp()
        val spans = profiles.mapIndexed { i, p ->
            // Eight 25.5-bit intervals followed by 52 bits, total 256 bits.
            Span((p.rawHz / 2400) * (if (i == profiles.lastIndex) 104 else 51), p.rawHz)
        }
        val file = File.createTempFile("iq-check-", ".ci16", cacheDir)
        try {
            generate(file, spans)
            file.inputStream().use { input ->
                FileReplaySource(input.channel, spans).use { source ->
                    NativeReceiver().use { rx -> return replay(source, profiles, spans, rx) }
                }
            }
        } finally {
            file.delete()
        }
    }

    private fun replay(
        source: SignalSource, profiles: List<DspProfile>, spans: List<Span>, rx: NativeReceiver,
    ): ReplayResult {
        val base = TimeBase(0, 0, profiles.first().rawHz)
        val times = LongArray(spans.sumOf { it.samples / NativeReceiver.BLOCK })
        val rates = IntArray(times.size)
        var measured = 0
        var frames = 0
        var first = 0L
        for (index in profiles.indices) {
            val p = profiles[index]
            if (index > 0) base.changeRate(first, p.rawHz)
            val end = first + spans[index].samples
            while (source.sampleIndex < end) {
                val n = source.read(rx.iq)
                check(n > 0 && source.currentRate == p.rawHz && source.sampleIndex <= end)
                val before = System.nanoTime()
                val count = rx.decode(n, p, OFFSET)
                val elapsed = System.nanoTime() - before
                if (n == NativeReceiver.BLOCK) {
                    rates[measured] = p.rawHz
                    times[measured++] = elapsed
                }
                for (i in 0 until count) {
                    check(rx.words.getInt(i * 4) == word(frames)) { "Frame mismatch at $frames" }
                    frames++
                }
            }
            first = end
            // Every 25.5-bit span advances 79.02875 cycles. A reset can leave every
            // BPSK bit correct. Compare wrapped phase with the independent bit schedule.
            val halfBits = if (index == profiles.lastIndex) 2 * FRAMES * 32 else (index + 1) * 51
            val expectedPhase = 2 * PI * OFFSET * halfBits / 2400
            check(abs(Math.IEEEremainder(rx.phaseRadians - expectedPhase, 2 * PI)) < 1e-7) {
                "Carrier phase discontinuity after span $index"
            }
            check(base.elapsedNanos(first) == halfBits * 1_000_000_000L / 2400)
        }
        check(frames == FRAMES && source.read(rx.iq) == 0)
        check(base.elapsedNanos(first) == FRAMES * 32L * 1_000_000_000L / 1200)
        check(measured == times.size)
        val byRate = p95ByRate(rates, times)
        return ReplayResult(frames, first, base.segments, profiles.map { it.level }, p95(times, measured), byRate)
    }

    // Aggregate after decoding. Keep separate visits to the same raw rate in one population.
    internal fun p95ByRate(rates: IntArray, times: LongArray): Map<Int, Long> {
        require(rates.size == times.size)
        val scratch = LongArray(times.size)
        return rates.distinct().associateWith { rate ->
            var count = 0
            for (i in rates.indices) if (rates[i] == rate) scratch[count++] = times[i]
            p95(scratch, count)
        }
    }

    private fun p95(times: LongArray, count: Int): Long {
        times.sort(0, count)
        return times[(count * 95 - 1) / 100]
    }
}
