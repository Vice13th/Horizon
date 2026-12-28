package horizon.satscope

import kotlin.math.abs

fun interface Clock { fun elapsedNanos(): Long }
fun interface ThermalSource { fun read(): Conditions }

data class Conditions(
    val thermalStatus: Int? = null,
    val headroom: Float? = null,
    val batteryPercent: Int? = null,
    val charging: Boolean = false,
)

data class BlockMetrics(
    val requestedHz: Int,
    val achievedHz: Int,
    val lostSamples: Long,
    val blockSamples: Int,
    val p95Nanos: Long,
) {
    init {
        require(requestedHz > 0 && achievedHz >= 0 && lostSamples >= 0 && blockSamples > 0 && p95Nanos >= 0)
    }
}

data class DspProfile(
    val level: Int, val rawHz: Int, val fftSize: Int, val rowsPerSecond: Int,
    val uiFps: Int, val mlHz: Double,
) {
    companion object {
        val ladder = listOf(
            DspProfile(0, 2_400_000, 4096, 50, 60, 1.0),
            DspProfile(1, 2_400_000, 2048, 30, 60, 1.0),
            DspProfile(2, 1_800_000, 2048, 20, 30, 0.5),
            DspProfile(3, 1_200_000, 1024, 10, 30, 0.2),
            DspProfile(4, 960_000, 1024, 5, 15, 0.0),
        )
    }
}

/** Half width includes Doppler excursion and filter transition guard. */
data class Channel(val offsetHz: Int, val halfWidthHz: Int) {
    init { require(halfWidthHz > 0 && fits(2_400_000)) }
    fun fits(rate: Int) = abs(offsetHz.toLong()) + halfWidthHz < rate / 2
}

enum class Mode { AUTO, PERFORMANCE, ECO, LOCK }

data class Decision(
    val elapsedNanos: Long,
    val from: Int,
    val profile: DspProfile,
    val reason: String,
    val achievedHz: Int?,
)

/**
 * Single control-thread owner. Counters are deltas since the previous observation.
 * The transport must close its metrics window on a rate change. Discard delayed
 * windows for the old rate so they cannot trigger a second downgrade.
 */
class Governor(
    private val clock: Clock,
    private val source: ThermalSource,
    channel: Channel,
    private val mode: Mode = Mode.AUTO,
    lockedLevel: Int = 0,
) {
    private val profiles = DspProfile.ladder.map { p ->
        if (channel.fits(p.rawHz)) p else p.copy(rawHz = DspProfile.ladder.last { channel.fits(it.rawHz) }.rawHz)
    }
    private val floor = if (mode == Mode.ECO) 2 else 0
    private val ceiling = if (mode == Mode.PERFORMANCE) 1 else 4
    init { require(lockedLevel in 0..4) }

    @Volatile
    var profile = profiles[if (mode == Mode.LOCK) lockedLevel else floor]
        private set
    var conditions = Conditions()
        private set
    var reason = mode.name
        private set
    private var lastChange = clock.elapsedNanos()
    private var lastPoll = lastChange
    private var direction = 0
    private var since = lastPoll

    fun poll(metrics: BlockMetrics? = null): Decision? {
        val now = clock.elapsedNanos()
        require(now >= lastPoll) { "Start a new governor after a monotonic clock reset" }
        if (now - lastPoll > 5_000_000_000L) direction = 0
        lastPoll = now
        val input = source.read()
        conditions = input
        val current = profile.level
        var target = 0
        var trigger = "stable recovery"
        fun request(level: Int, cause: String) {
            if (level > target) {
                target = level
                trigger = cause
            }
        }
        val status = input.thermalStatus?.takeIf { it in 0..6 }
        val headroom = input.headroom?.takeIf { it.isFinite() && it >= 0 }
        val window = metrics?.takeIf { it.requestedHz == profile.rawHz }
        val unavailable = status == null && headroom == null && window == null
        if (unavailable) request(current, "thermal and transport data unavailable")
        if (status != null) request(status.coerceAtMost(4), "thermal status $status")
        headroom?.let { h ->
            // App policy. Android only defines 1.0 relative to severe throttling.
            for (i in 1..3) {
                val enter = when (i) { 1 -> .55f; 2 -> .70f; else -> .90f }
                if (h >= enter - (if (current >= i) .08f else 0f)) request(i, "thermal headroom $h")
            }
        }
        if (!input.charging) input.batteryPercent?.takeIf { it in 0..100 }?.let {
            // Hold for two points above a low-battery threshold to avoid gauge chatter.
            when {
                it <= 5 || (current >= 3 && it <= 7) -> request(3, "battery $it%")
                it <= 15 || (current >= 2 && it <= 17) -> request(2, "battery $it%")
            }
        }
        if (window != null) {
            val load = window.p95Nanos * 1e-9 * window.requestedHz / window.blockSamples
            val ratio = window.achievedHz.toDouble() / window.requestedHz
            when {
                window.lostSamples > 0 -> request(current + 1, "lost samples ${window.lostSamples}")
                ratio < .98 -> request(current + 1, "rate ${window.achievedHz} Hz")
                load >= .25 -> request(current + 1, "block p95 ${window.p95Nanos} ns")
                load > .18 || ratio < .995 -> request(current, "limited recovery margin")
            }
        }
        val goal = if (mode == Mode.LOCK) current else target.coerceIn(floor, ceiling)
        val next = goal.compareTo(current)
        reason = when {
            mode == Mode.LOCK -> "locked" + if (target > current) " · risk: $trigger" else ""
            mode == Mode.PERFORMANCE && target > ceiling -> "performance cap · $trigger"
            target > ceiling -> "critical limit · $trigger"
            target < floor -> "eco floor"
            unavailable && target == 0 -> "thermal and transport data unavailable"
            target == 0 && current == 0 -> "nominal"
            else -> trigger
        }
        if (direction != next) {
            direction = next
            since = now
        }
        if (next == 0) return null
        val debounce = if (next > 0) 3_000_000_000L else 40_000_000_000L
        if (now - since < debounce || now - lastChange < 20_000_000_000L) return null
        val selected = profiles[current + next]
        profile = selected
        lastChange = now
        direction = 0
        return Decision(now, current, selected, reason, window?.achievedHz)
    }
}
