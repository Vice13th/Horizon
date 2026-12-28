package horizon.satscope

import java.io.Writer
import java.nio.ByteBuffer
import kotlin.math.*

/** Deterministic teaching pass. Timestamps are offsets from a synthetic epoch of zero. */
class InspectorPass(val rows: ByteBuffer, val startMs: Long = 0) {
    companion object {
        val bounds = TimeViewport(0, 1_800_000)
        const val ID = "synthetic-30m-v1"
    }
    init {
        require(rows.isReadOnly && rows.position() == 0 && rows.remaining() % Spectrum.BINS == 0)
        require(rows.remaining() in Spectrum.BINS..Spectrum.ROWS * Spectrum.BINS)
        require(startMs in 0..bounds.endEpochMillis && startMs % Spectrum.ROW_MS == 0L)
    }

    private val peaks = IntArray(rows.remaining() / Spectrum.BINS)
    val interval = TimeViewport(startMs, startMs + peaks.size * Spectrum.ROW_MS)
    fun spectrumWindow(view: TimeViewport): TimeViewport {
        require(view.startEpochMillis >= startMs && view.endEpochMillis <= interval.endEpochMillis)
        return TimeViewport(view.startEpochMillis - startMs, view.endEpochMillis - startMs)
    }
    private val power = DoubleArray(peaks.size)
    private val times = LongArray(peaks.size) { startMs + it * Spectrum.ROW_MS }
    val bus: TelemetrySeries
    val temperature: TelemetrySeries
    val signal: TelemetrySeries

    init {
        require(interval.endEpochMillis <= bounds.endEpochMillis)
        for (i in peaks.indices) {
            var max = -1
            for (bin in 0 until 1024) {
                val value = rows.get(i * 1024 + bin).toInt() and 255
                if (value > max) {
                    max = value
                    peaks[i] = bin
                }
            }
            power[i] = max * (120.0 / 255) - 120
        }
        fun channel(value: (Double) -> Double) = TelemetrySeries(times, DoubleArray(times.size) {
            if (times[it] in 600000L until 610000L) Double.NaN else value(times[it] / 1000.0)
        }, 150)
        bus = channel { 4.1 - it / 8000 - 0.42 * exp(-((it - 900) / 35).pow(2)) + .025 * sin(it / 23) }
        temperature = channel { 28 + 7 * sin(PI * it / 1800) + 1.4 * cos(it / 70) }
        signal = TelemetrySeries(times, power, 150)
    }

    private fun row(ms: Long) = ((ms.coerceIn(startMs, interval.endEpochMillis) - startMs + 50) / 100).toInt().coerceAtMost(peaks.lastIndex)
    fun peakHz(ms: Long) = (peaks[row(ms)] - 512) * (12000.0 / 1024)
    fun peakDbfs(ms: Long) = power[row(ms)]

    fun export(view: TimeViewport, output: Writer) {
        output.write("elapsed_ms,channel,value,unit\n")
        for (i in times.indices) {
            val t = times[i]
            if (t !in view.startEpochMillis..view.endEpochMillis) continue
            bus.interpolate(t)?.let { output.write("$t,VBAT_BUS,$it,V\n") }
            temperature.interpolate(t)?.let { output.write("$t,TX_TEMP,$it,degC\n") }
            output.write("$t,RF_PEAK,${power[i]},dBFS\n$t,RF_OFFSET,${peakHz(t)},Hz\n")
        }
    }
}
