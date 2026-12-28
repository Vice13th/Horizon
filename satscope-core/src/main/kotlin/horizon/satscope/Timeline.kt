package horizon.satscope

data class TimeViewport(val startEpochMillis: Long, val endEpochMillis: Long) {
    val durationMillis = Math.subtractExact(endEpochMillis, startEpochMillis)
    init { require(durationMillis > 0) }

    fun at(fraction: Double): Long =
        startEpochMillis + Math.round(durationMillis * fraction.coerceIn(0.0, 1.0).also { require(it.isFinite()) })

    fun zoom(anchor: Long, duration: Long, bounds: TimeViewport): TimeViewport {
        require(anchor in startEpochMillis..endEpochMillis)
        require(startEpochMillis >= bounds.startEpochMillis && endEpochMillis <= bounds.endEpochMillis)
        val width = duration.coerceIn(minOf(2000L, bounds.durationMillis), bounds.durationMillis)
        val offset = Math.round((anchor - startEpochMillis).toDouble() / durationMillis * width)
        val left = bounds.startEpochMillis + (anchor - bounds.startEpochMillis - offset)
            .coerceIn(0, bounds.durationMillis - width)
        return TimeViewport(left, left + width)
    }
}

data class Timeline(val view: TimeViewport, val cursorMillis: Long, val followLive: Boolean = true) {
    fun scrub(fraction: Double) = copy(cursorMillis = view.at(fraction), followLive = false)
    fun zoom(fraction: Double, duration: Long, bounds: TimeViewport) =
        copy(view = view.zoom(view.at(fraction), duration, bounds), followLive = false)
}

/** Index the original samples for cursor reads. Downsampling is only for rendering. */
class TelemetrySeries(times: LongArray, values: DoubleArray, private val maxGapMs: Long) {
    private val t = times.copyOf()
    private val y = values.copyOf()
    init {
        require(t.size == y.size && maxGapMs > 0)
        require(t.isEmpty() || t.first() >= 0)
        for (i in 1 until t.size) require(t[i] > t[i - 1]) { "Unordered or duplicate timestamp" }
    }

    fun interpolate(ms: Long): Double? {
        val i = t.binarySearch(ms)
        if (i >= 0) return y[i].takeIf { it.isFinite() }
        val right = -i - 1
        if (right == 0 || right == t.size || gap(right)) return null
        val left = right - 1
        val f = (ms - t[left]).toDouble() / (t[right] - t[left])
        return (y[left] * (1 - f) + y[right] * f).takeIf { it.isFinite() }
    }

    private fun gap(i: Int) = t[i] - t[i - 1] > maxGapMs || !y[i].isFinite() || !y[i - 1].isFinite()

    /** Largest triangle three buckets. Return source indices and never connect across skipped gaps. */
    fun render(view: TimeViewport, widthPx: Int, point: (index: Int, ms: Long, value: Double, move: Boolean) -> Unit) {
        val limit = widthPx.coerceIn(0, 2000)
        if (limit == 0) return
        val start = t.binarySearch(view.startEpochMillis).let { if (it < 0) -it - 1 else it }
        val end = t.binarySearch(view.endEpochMillis).let { if (it < 0) -it - 1 else it + 1 }
        val indices = IntArray(end - start)
        var size = 0
        for (i in start until end) if (y[i].isFinite()) indices[size++] = i
        var previous = -1
        fun emit(k: Int) {
            val i = indices[k]
            var move = previous == -1
            if (!move) for (j in previous + 1..i) if (gap(j)) { move = true; break }
            point(i, t[i], y[i], move)
            previous = i
        }
        if (size <= limit) {
            for (k in 0 until size) emit(k)
            return
        }
        emit(0)
        if (limit == 1) return
        fun edge(bucket: Int) = 1 + (bucket.toLong() * (size - 2) / (limit - 2)).toInt()
        for (bucket in 0 until limit - 2) {
            val next = edge(bucket + 1)
            val stop = if (bucket == limit - 3) size else edge(bucket + 2)
            var dx = 0.0
            var dy = 0.0
            for (j in next until stop) {
                val i = indices[j]
                dx += t[i] - t[previous]
                dy += y[i] - y[previous]
            }
            var best = edge(bucket)
            var area = -1.0
            for (j in best until next) {
                val i = indices[j]
                val candidate = kotlin.math.abs(dx * (y[i] - y[previous]) - dy * (t[i] - t[previous]))
                if (candidate > area) { area = candidate; best = j }
            }
            emit(best)
        }
        emit(size - 1)
    }
}
