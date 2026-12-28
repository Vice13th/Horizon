package horizon.satscope

import org.junit.Assert.*
import org.junit.Test

class GovernorTest {
    private var time = 0L
    private var input = Conditions(0)
    private fun governor(mode: Mode = Mode.AUTO, lock: Int = 0, offset: Int = 0) =
        Governor(Clock { time * 1_000_000_000L }, ThermalSource { input }, Channel(offset, 10_000), mode, lock)

    private fun runFor(g: Governor, seconds: Int, metrics: BlockMetrics? = null): List<Decision> =
        buildList {
            repeat(seconds) {
                time++
                g.poll(metrics)?.let { add(it) }
            }
        }

    @Test fun rampDwellAndRecovery() {
        val g = governor()
        input = Conditions(4)
        val hot = runFor(g, 100)
        assertEquals(listOf(1, 2, 3, 4), hot.map { it.profile.level })
        assertEquals(listOf(20L, 40L, 60L, 80L), hot.map { it.elapsedNanos / 1_000_000_000 })
        assertEquals(2_400_000, hot.first().profile.rawHz)
        assertEquals(0.0, g.profile.mlHz, 0.0)
        input = Conditions(0)
        val cool = runFor(g, 180)
        assertEquals(listOf(3, 2, 1, 0), cool.map { it.profile.level })
        assertTrue(cool.first().elapsedNanos >= 140_000_000_000L)
        assertTrue(cool.zipWithNext().all { (a, b) -> b.elapsedNanos - a.elapsedNanos >= 40_000_000_000L })
    }

    @Test fun spikesSparseSamplesAndHysteresis() {
        val g = governor()
        runFor(g, 30)
        input = Conditions(4)
        assertTrue(runFor(g, 2).isEmpty())
        time += 60
        assertTrue(runFor(g, 1).isEmpty())
        input = Conditions(0, .56f)
        runFor(g, 8)
        assertEquals(1, g.profile.level)
        input = Conditions(0, .50f)
        assertTrue(runFor(g, 120).isEmpty())
        input = Conditions(0, .40f)
        assertEquals(0, runFor(g, 45).single().profile.level)
    }

    @Test fun performanceEcoLockAndBattery() {
        input = Conditions(4)
        val perf = governor(Mode.PERFORMANCE)
        runFor(perf, 160)
        assertEquals(1, perf.profile.level)
        assertTrue(perf.reason.contains("cap"))
        val lock = governor(Mode.LOCK, 3)
        assertTrue(runFor(lock, 150).isEmpty())
        assertEquals(3, lock.profile.level)
        input = Conditions(0)
        val eco = governor(Mode.ECO)
        assertEquals(2, eco.profile.level)
        assertTrue(runFor(eco, 100).isEmpty())
        val auto = governor()
        input = Conditions(0, Float.NaN, 10, true)
        assertTrue(runFor(auto, 60).isEmpty())
        input = input.copy(charging = false)
        assertEquals(listOf(1, 2), runFor(auto, 60).map { it.profile.level })
    }

    @Test fun failedHeadroomFallsBackToEachTransportMetric() {
        input = Conditions(null, Float.NaN)
        val good = BlockMetrics(2_400_000, 2_400_000, 0, 4096, 100_000)
        for (m in listOf(good.copy(lostSamples = 2), good.copy(achievedHz = 2_000_000), good.copy(p95Nanos = 430_000))) {
            val g = governor()
            val changes = runFor(g, 20, m)
            assertEquals(1, changes.single().profile.level)
            assertEquals(m.achievedHz, changes.single().achievedHz)
            assertTrue(runFor(g, 10, good).isEmpty())
        }
    }

    @Test fun protectsBothEdgesAndStillCutsVisualWork() {
        input = Conditions(4)
        for ((offset, minimumHz) in listOf(
            -950_000 to 2_400_000, 890_000 to 2_400_000, -590_000 to 1_800_000,
            470_000 to 1_200_000, 469_999 to 960_000, 0 to 960_000,
        )) {
            val g = governor(offset = offset)
            val changes = runFor(g, 90)
            assertEquals(4, changes.size)
            assertTrue(changes.all { Channel(offset, 10_000).fits(it.profile.rawHz) })
            assertEquals(5, g.profile.rowsPerSecond)
            assertEquals(minimumHz, g.profile.rawHz)
        }
        assertThrows(IllegalArgumentException::class.java) { governor(offset = Int.MIN_VALUE) }
    }

    @Test fun missingSensorsDoNotCountAsRecoveryAndFreshMetricsCanRecover() {
        val g = governor()
        input = Conditions(3)
        runFor(g, 65)
        input = Conditions(thermalStatus = -1, headroom = Float.NaN, batteryPercent = 90)
        assertTrue(runFor(g, 90).isEmpty())
        assertTrue(g.reason.contains("unavailable"))
        val good = BlockMetrics(1_200_000, 1_200_000, 0, 4096, 100_000)
        assertEquals(2, runFor(g, 45, good).single().profile.level)
        // Old-rate statistics cannot repeatedly move the controller after a rate change.
        assertTrue(runFor(g, 60, good.copy(lostSamples = 100)).isEmpty())
        assertTrue(runFor(g, 60, good).isEmpty())
    }

    @Test fun pressureAtCriticalDoesNotReportPerformanceMode() {
        val g = governor()
        input = Conditions(4)
        runFor(g, 80)
        val loss = BlockMetrics(960_000, 950_000, 1, 4096, 120_000)
        assertTrue(runFor(g, 30, loss).isEmpty())
        assertEquals(4, g.profile.level)
        assertFalse(g.reason.contains("performance cap"))
        assertTrue(g.reason.contains("lost samples"))
    }

    @Test fun batteryThresholdsHaveARecoveryMargin() {
        val g = governor()
        input = Conditions(0, batteryPercent = 15)
        runFor(g, 50)
        assertEquals(2, g.profile.level)
        input = Conditions(0, batteryPercent = 16)
        assertTrue(runFor(g, 90).isEmpty())
        input = input.copy(charging = true)
        assertEquals(listOf(1, 0), runFor(g, 90).map { it.profile.level })
    }

    @Test fun staleClockDoesNotMutateState() {
        val g = governor()
        input = Conditions(3)
        runFor(g, 30)
        time = 0
        assertThrows(IllegalArgumentException::class.java) { g.poll() }
        assertEquals(1, g.profile.level)
    }
}
