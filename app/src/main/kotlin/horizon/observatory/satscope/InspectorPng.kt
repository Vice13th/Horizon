package horizon.observatory.satscope

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import horizon.satscope.InspectorPass
import horizon.satscope.TelemetrySeries
import horizon.satscope.Timeline
import java.io.OutputStream
import kotlin.math.roundToInt

// Match the two smoothstep ramps in WaterfallRenderer's fragment shader.
private val waterfallPalette = IntArray(256) { value ->
    fun ramp(start: Float, end: Float): Float {
        val t = ((value / 255f - start) / (end - start)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }
    val a = ramp(.05f, .65f)
    val b = ramp(.65f, .94f)
    fun channel(dark: Float, cool: Float, warm: Float) =
        (255 * ((dark + (cool - dark) * a) * (1 - b) + warm * b)).roundToInt()
    Color.rgb(channel(.02f, .03f, 1f), channel(.04f, .81f, .87f), channel(.09f, .89f, .31f))
}

/** Software export on an IO worker. The caller owns the stream. */
internal fun writeInspectorPng(
    pass: InspectorPass, timeline: Timeline, voltage: Boolean, temperature: Boolean, output: OutputStream,
) {
    val bitmap = Bitmap.createBitmap(1600, 1000, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        val view = timeline.view
        val time = timeline.cursorMillis
        val width = 1360
        val cyan = 0xff60dfdf.toInt()
        val amber = 0xffffc16a.toInt()
        val muted = 0xffa4bdd2.toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
        fun x(ms: Long) = 120f + (ms - view.startEpochMillis).toFloat() * width / view.durationMillis
        fun text(s: String, left: Float, baseline: Float, ink: Int = muted, size: Float = 24f) {
            paint.style = Paint.Style.FILL
            paint.textSize = size
            paint.color = ink
            canvas.drawText(s, left, baseline, paint)
        }
        fun trace(series: TelemetrySeries, low: Double, high: Double, ink: Int) {
            val path = Path()
            series.render(view, width) { _, ms, value, move ->
                val y = 178f + (258 * (high - value) / (high - low)).toFloat()
                if (move) path.moveTo(x(ms), y) else path.lineTo(x(ms), y)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f
            paint.color = ink
            canvas.drawPath(path, paint)
        }

        canvas.drawColor(0xff08111d.toInt())
        text("HORIZON  /  SatScope", 120f, 60f, Color.WHITE, 34f)
        text("SYNTHETIC PASS   /   ELAPSED TIME", 1000f, 60f)
        text("Cursor  ${stamp(time)}", 120f, 126f, Color.WHITE)
        if (voltage) text("VBAT_BUS (V)   ${pass.bus.interpolate(time).label()}", 560f, 126f, cyan)
        if (temperature) text("TX_TEMP (°C)   ${pass.temperature.interpolate(time).label()}", 1000f, 126f, amber)
        if (!voltage && !temperature) text("No telemetry channels selected", 560f, 126f)

        for (i in 0..4) {
            val y = 178f + 64.5f * i
            paint.color = 0xff294157.toInt()
            canvas.drawLine(120f, y, 1480f, y, paint)
            if (voltage) text((4.2 - .2 * i).label(), 35f, y + 7, cyan, 22f)
            if (temperature) text((40 - 3.75 * i).label(), 1500f, y + 7, amber, 22f)
        }
        if (voltage || temperature) {
            // The teaching pass deliberately omits telemetry from 10:00 to 10:10.
            val left = x(600000).coerceIn(120f, 1480f)
            val right = x(610000).coerceIn(120f, 1480f)
            if (right > left) {
                paint.color = 0x55495a70
                canvas.drawRect(left, 178f, right, 436f, paint)
                text("gap", ((left + right) / 2 - 20).coerceIn(120f, 1440f), 167f, muted, 20f)
            }
        }
        if (voltage) trace(pass.bus, 3.4, 4.2, cyan)
        if (temperature) trace(pass.temperature, 25.0, 40.0, amber)

        text("RF peak   ${pass.peakHz(time).label()} Hz   /   ${pass.peakDbfs(time).label()} dBFS", 120f, 506f, Color.WHITE)
        text("Scale   −120 to 0 dBFS", 1140f, 506f)
        val window = pass.spectrumWindow(view)
        val lastRow = pass.rows.remaining() / 1024 - 1
        val rowOffsets = IntArray(width) { i ->
            val t = window.startEpochMillis + window.durationMillis * ((i + .5) / width)
            (t / 100).roundToInt().coerceIn(0, lastRow) * 1024
        }
        val scan = IntArray(width)
        for (j in 0 until 384) {
            val bin = ((383.5 - j) * 1024 / 384).toInt()
            for (i in scan.indices) scan[i] = waterfallPalette[pass.rows.get(rowOffsets[i] + bin).toInt() and 255]
            bitmap.setPixels(scan, 0, width, 120, 538 + j, width, 1)
        }
        text("+6 kHz", 20f, 558f, muted, 21f)
        text("0", 81f, 738f, muted, 21f)
        text("−6 kHz", 20f, 922f, muted, 21f)
        for (i in 0..4) text(stamp(view.at(i / 4.0)), 55f + 340f * i, 971f)
        if (time in view.startEpochMillis..view.endEpochMillis) {
            paint.strokeWidth = 2f
            paint.color = Color.WHITE
            canvas.drawLine(x(time), 178f, x(time), 436f, paint)
            canvas.drawLine(x(time), 538f, x(time), 922f, paint)
        }
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "PNG encoding failed" }
    } finally {
        bitmap.recycle()
    }
}
