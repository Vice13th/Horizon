package horizon.satscope

import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplayTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun continuousClockDoesNotReadjustUtcOnRateChanges() {
        val t = TimeBase(90, 1000, 2_400_000)
        t.changeRate(2_400_000, 1_800_000)
        t.changeRate(4_200_000, 960_000)
        assertEquals(1999L, t.utcMillis(2_399_999))
        assertEquals(2000L, t.utcMillis(2_400_000))
        assertEquals(3_000_000_090L, t.elapsedNanos(5_160_000))
        assertEquals(1_800_000, t.rateAt(4_199_999))
        assertEquals(960_000, t.rateAt(4_200_000))
        val restart = TimeBase(5, 200, 48_000)
        assertEquals(200L, restart.utcMillis(0))
        assertEquals(4000L, t.utcMillis(5_160_000))
        assertThrows(IllegalArgumentException::class.java) { t.changeRate(3, 48_000) }
        assertThrows(IllegalArgumentException::class.java) { t.elapsedNanos(-1) }
    }

    @Test fun noFractionalDriftAcrossShortSegments() {
        val t = TimeBase(0, 0, 2_400_000)
        for (i in 1..900) t.changeRate(i.toLong(), if (i % 2 == 0) 2_400_000 else 960_000)
        assertEquals(656250L, t.elapsedNanos(900))
    }

    @Test fun badRateOrderingCapacityAndOverflowFailWithoutRewritingHistory() {
        val t = TimeBase(0, 0, 2_400_000, capacity = 2)
        t.changeRate(100, 2_400_000)
        assertEquals(1, t.segments)
        assertThrows(IllegalArgumentException::class.java) { t.changeRate(50, 960_000) }
        assertThrows(IllegalArgumentException::class.java) { t.changeRate(200, 44_100) }
        t.changeRate(200, 1_800_000)
        assertThrows(IllegalStateException::class.java) { t.changeRate(201, 960_000) }
        assertThrows(ArithmeticException::class.java) { t.elapsedNanos(Long.MAX_VALUE) }
        assertEquals(2, t.segments)
        assertEquals(2_400_000, t.rateAt(199))
        assertEquals(1_800_000, t.rateAt(201))
    }

    @Test fun replayRespectsBoundariesAndRejectsMismatchedMetadata() {
        val path = folder.newFile().toPath()
        Files.write(path, ByteArray(28) { it.toByte() })
        val plan = listOf(Span(3, 48_000), Span(4, 12_000))
        FileReplaySource(java.nio.channels.FileChannel.open(path), plan).use { s ->
            val block = ByteBuffer.allocateDirect(20)
            assertEquals(3, s.read(block))
            assertEquals(12, block.remaining())
            assertEquals(48_000, s.currentRate)
            assertEquals(4, s.read(block))
            assertEquals(12, block.get(0).toInt())
            assertEquals(12_000, s.currentRate)
            assertEquals(0, s.read(block))
            assertEquals(7L, s.sampleIndex)
        }
        java.nio.channels.FileChannel.open(path).use { channel ->
            assertThrows(IllegalArgumentException::class.java) { FileReplaySource(channel, plan.take(1)) }
        }
    }

    @Test fun interruptedReplayDoesNotExposePartialSamplesOrAllowRetryUnderStaleIndex() {
        val file = folder.newFile()
        file.writeBytes(ByteArray(16))
        FileReplaySource(file.inputStream().channel, listOf(Span(4, 48_000))).use { s ->
            assertThrows(IllegalArgumentException::class.java) { s.read(ByteBuffer.allocate(16)) }
            val block = ByteBuffer.allocateDirect(9)
            assertEquals(2, s.read(block))
            file.writeBytes(ByteArray(13))
            assertThrows(EOFException::class.java) { s.read(block) }
            assertEquals(0, block.remaining())
            assertEquals(2L, s.sampleIndex)
            assertThrows(IllegalStateException::class.java) { s.read(block) }
        }
    }

    @Test fun resetControlInvertsAnOtherwiseIdenticalWord() {
        assumeTrue(System.getProperty("os.name") == "Linux")
        // A 19 Hz tone advances just over half a turn in 32 bits at 1200 bit/s.
        // Restarting the NCO at the second word must invert every hard decision.
        fun receive(rx: NativeReceiver, index: Int, rate: Int): Int {
            val count = rate * 32 / 1200
            rx.iq.clear()
            repeat(count) { i ->
                val angle = 2 * PI * 19 * (index * 32.0 / 1200 + i.toDouble() / rate)
                rx.iq.putShort((16000 * cos(angle)).toInt().toShort())
                rx.iq.putShort((16000 * sin(angle)).toInt().toShort())
            }
            rx.iq.flip()
            assertEquals(1, rx.decode(count, DspProfile.ladder.first().copy(rawHz = rate), 19))
            return rx.words.getInt(0)
        }
        NativeReceiver().use { rx ->
            assertEquals(-1, receive(rx, 0, 48_000))
            assertEquals(-1, receive(rx, 1, 12_000))
        }
        NativeReceiver().use { reset -> assertEquals(0, receive(reset, 1, 12_000)) }
    }

    @Test fun fullBlockPercentilesCombineRepeatedVisitsWithoutMixingRates() {
        val rates = IntArray(22) { if (it == 2 || it == 11) 960_000 else 2_400_000 }
        val times = LongArray(22) { if (rates[it] == 960_000) 101L else it.toLong() }
        assertEquals(
            mapOf(2_400_000 to 20L, 960_000 to 101L),
            ContinuityReplay.p95ByRate(rates, times),
        )
    }

    @Test fun nativeReplayConservesEveryFrameThroughEightTransitions() {
        assumeTrue(System.getProperty("os.name") == "Linux")
        repeat(2) {
            val result = ContinuityReplay.run(folder.root)
            println(result)
            assertEquals(8, result.frames)
            assertEquals(7, result.rateSegments)
            assertEquals(setOf(2_400_000, 1_800_000, 1_200_000, 960_000), result.p95NanosByRate.keys)
            assertEquals(listOf(0, 1, 2, 3, 4, 3, 2, 1, 0), result.levels)
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
    }
}
