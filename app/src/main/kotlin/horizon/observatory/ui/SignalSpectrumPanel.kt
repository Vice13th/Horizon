package horizon.observatory.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import horizon.observatory.live.ObservedSkyPoint
import horizon.observatory.live.ObservedSkyState
import horizon.observatory.live.SkyDomeStyle

private fun key(p: ObservedSkyPoint) = "${p.satelliteId.constellationType}:${p.satelliteId.svid}"

/** Reported C/N0 per satellite. Measured telemetry only; no derived quality score. */
@Composable
internal fun SignalSpectrumPanel(observed: ObservedSkyState) {
    var system by remember { mutableStateOf<Int?>(null) }
    var pickedKey by remember { mutableStateOf<String?>(null) }
    val systems = observed.points.groupBy { it.satelliteId.constellationType }.toSortedMap()
    val shown = observed.points
        .filter { system == null || it.satelliteId.constellationType == system }
        .sortedWith(compareBy<ObservedSkyPoint>({ it.satelliteId.constellationType }, { it.satelliteId.svid }))
    val current by rememberUpdatedState(shown)
    val paint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            typeface = android.graphics.Typeface.MONOSPACE
        }
    }
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("SIGNAL SPECTRUM", style = MaterialTheme.typography.titleMedium, color = HorizonColors.observed)
            val best = shown.filter { it.cn0DbHz != null }.maxByOrNull { it.cn0DbHz ?: 0.0 }
            Text(
                "USED IN FIX ${shown.count { it.usedInFix == true }} / ${shown.size}" +
                    (best?.let {
                        " · STRONGEST ${SkyDomeStyle.label(it.satelliteId.constellationType, it.satelliteId.svid)} ${it.cn0DbHz?.toInt()} dB-Hz"
                    } ?: ""),
                style = MaterialTheme.typography.labelMedium
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { system = null }) {
                    Text("ALL", color = if (system == null) HorizonColors.observed else HorizonColors.muted)
                }
                systems.forEach { (type, list) ->
                    TextButton(onClick = { system = type }) {
                        Text(
                            "${SkyDomeStyle.constellationName(type)} ${list.count { it.usedInFix == true }}/${list.size}",
                            color = if (system == type) HorizonColors.observed else HorizonColors.muted
                        )
                    }
                }
            }
            if (shown.isEmpty()) {
                Text("NO CURRENT SATELLITE SIGNALS", color = HorizonColors.muted)
            } else {
                Canvas(
                    Modifier.fillMaxWidth().height(200.dp)
                        .semantics { contentDescription = "Signal strength bars for ${shown.size} satellites" }
                        .pointerInput(Unit) {
                            detectTapGestures { tap ->
                                val list = current
                                if (list.isNotEmpty()) {
                                    val i = (tap.x * list.size / size.width).toInt().coerceIn(0, list.size - 1)
                                    pickedKey = key(list[i])
                                }
                            }
                        }
                ) {
                    val base = size.height - 16.dp.toPx()
                    fun yOf(db: Double) = base - (db.coerceIn(0.0, 55.0) / 55.0).toFloat() * base
                    paint.textSize = 9.sp.toPx()
                    paint.color = HorizonColors.muted.toArgb()
                    paint.textAlign = android.graphics.Paint.Align.LEFT
                    listOf(20, 35, 50).forEach { db ->
                        val y = yOf(db.toDouble())
                        drawLine(HorizonColors.grid, Offset(0f, y), Offset(size.width, y), 1f)
                        drawIntoCanvas { it.nativeCanvas.drawText("$db", 0f, y - 3f, paint) }
                    }
                    val slot = size.width / shown.size
                    val barWidth = minOf(slot * 0.65f, 26.dp.toPx())
                    val every = (22.dp.toPx() / slot).toInt() + 1
                    paint.textAlign = android.graphics.Paint.Align.CENTER
                    shown.forEachIndexed { i, p ->
                        val x = slot * i + (slot - barWidth) / 2f
                        val cn0 = p.cn0DbHz
                        val fraction = SkyDomeStyle.cn0Fraction(cn0)
                        val color = when {
                            fraction == null -> Color(0xFF7C8A8C)
                            fraction < 0.5 -> lerp(Color(0xFFE5484D), HorizonColors.warning, (fraction * 2).toFloat())
                            else -> lerp(HorizonColors.warning, HorizonColors.observed, ((fraction - 0.5) * 2).toFloat())
                        }
                        val top = if (cn0 == null || fraction == null) base - 4.dp.toPx() else yOf(cn0)
                        drawRoundRect(
                            color = color.copy(alpha = if (p.usedInFix == true) 1f else 0.45f),
                            topLeft = Offset(x, top),
                            size = Size(barWidth, base - top),
                            cornerRadius = CornerRadius(4.dp.toPx())
                        )
                        if (p.usedInFix == true) {
                            drawLine(Color.White, Offset(x, top), Offset(x + barWidth, top), 2.dp.toPx())
                        }
                        if (key(p) == pickedKey) {
                            drawLine(Color.White, Offset(x, base + 2f), Offset(x + barWidth, base + 2f), 3f)
                        }
                        if (i % every == 0) {
                            drawIntoCanvas {
                                it.nativeCanvas.drawText(
                                    SkyDomeStyle.label(p.satelliteId.constellationType, p.satelliteId.svid),
                                    x + barWidth / 2f, size.height - 2f, paint
                                )
                            }
                        }
                    }
                }
            }
            val picked = shown.firstOrNull { key(it) == pickedKey }
            Text(
                picked?.let { p ->
                    val fix = when (p.usedInFix) {
                        true -> "USED IN FIX"
                        false -> "NOT MARKED USED"
                        null -> "FIX USE UNKNOWN"
                    }
                    "${SkyDomeStyle.constellationName(p.satelliteId.constellationType)} ${p.satelliteId.svid} · " +
                        "C/N0 ${p.cn0DbHz?.toInt() ?: "n/a"} · EL ${p.elevationDeg.toInt()}° · AZ ${p.azimuthDeg.toInt()}° · $fix"
                } ?: "Tap a bar for details. White cap = used in fix.",
                style = MaterialTheme.typography.labelSmall,
                color = HorizonColors.muted
            )
        }
    }
}
