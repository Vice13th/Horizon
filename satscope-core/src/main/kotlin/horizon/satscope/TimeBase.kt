package horizon.satscope

/**
 * One fixed UTC anchor per capture. Monotonic offsets use ticks so segment boundaries
 * retain sub-nanosecond precision for every supported raw and baseband rate.
 * A restart gets a fresh instance. Never bridge a gap in elapsed time.
 */
class TimeBase(
    val startElapsedNanos: Long,
    val startUtcMillis: Long,
    initialRate: Int,
    capacity: Int = 1024,
) {
    companion object { const val TICKS_PER_SECOND = 14_400_000L }
    init { require(capacity > 0 && startElapsedNanos >= 0) }
    private val indices = LongArray(capacity)
    private val ticks = LongArray(capacity)
    private val rates = IntArray(capacity)
    private var lastBoundary = 0L
    var segments = 1
        private set

    init {
        checkRate(initialRate)
        rates[0] = initialRate
    }

    private fun checkRate(rate: Int) {
        require(rate > 0 && TICKS_PER_SECOND % rate == 0L) { "Unsupported sample rate $rate" }
    }

    private fun segment(sample: Long): Int {
        require(sample >= 0)
        val index = indices.binarySearch(sample, 0, segments)
        return if (index >= 0) index else -index - 2
    }

    private fun tickAt(sample: Long, i: Int): Long =
        Math.addExact(ticks[i], Math.multiplyExact(sample - indices[i], TICKS_PER_SECOND / rates[i]))

    fun changeRate(firstSample: Long, rate: Int) {
        checkRate(rate)
        val last = segments - 1
        require(firstSample > lastBoundary) { "Profile boundaries must advance in sample order" }
        if (rate == rates[last]) {
            lastBoundary = firstSample
            return
        }
        check(segments < indices.size) { "Rate segment capacity exhausted" }
        ticks[segments] = tickAt(firstSample, last)
        indices[segments] = firstSample
        rates[segments] = rate
        lastBoundary = firstSample
        segments++
    }

    fun rateAt(sample: Long) = rates[segment(sample)]

    fun elapsedNanos(sample: Long): Long {
        val t = tickAt(sample, segment(sample))
        val seconds = Math.multiplyExact(t / TICKS_PER_SECOND, 1_000_000_000L)
        val fraction = (t % TICKS_PER_SECOND) * 1_000_000_000L / TICKS_PER_SECOND
        return Math.addExact(startElapsedNanos, Math.addExact(seconds, fraction))
    }

    fun utcMillis(sample: Long) = Math.addExact(startUtcMillis, (elapsedNanos(sample) - startElapsedNanos) / 1_000_000L)
}
