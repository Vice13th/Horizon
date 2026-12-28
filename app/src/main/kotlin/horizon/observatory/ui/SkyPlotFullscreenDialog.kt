package horizon.observatory.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import horizon.observatory.live.ObservedSkyState
import horizon.observatory.live.SkyPlotBand
import horizon.observatory.live.SkyPlotScienceData
import horizon.observatory.live.SkyOrientationMode
import horizon.observatory.live.SkyProjection
import java.util.Locale
import kotlin.math.min

@Composable
internal fun SkyPlotFullscreenDialog(
    observed: ObservedSkyState,
    mode: SkyOrientationMode,
    isLive: Boolean,
    initialDome3d: Boolean,
    onDismiss: () -> Unit
) {
    var dome3d by remember { mutableStateOf(initialDome3d) }
    val stats = remember(observed) { horizon.observatory.live.ObservedSignalDiagnostics.from(observed) }
    val science = remember(observed) { SkyPlotScienceData.from(observed) }
    val cn0 = remember(observed) {
        observed.points.mapNotNull { it.cn0DbHz?.takeIf(Double::isFinite) }.sorted()
    }
    val elevation = remember(observed) { observed.points.map { it.elevationDeg }.sorted() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = HorizonColors.canvas) {
            Column(
                Modifier.fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (isLive) "LIVE SKY · FULLSCREEN" else "RECORDED SKY · FULLSCREEN",
                            color = HorizonColors.observed,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            "${observed.points.size} plotted · ${orientationLabel(mode)}",
                            color = HorizonColors.muted,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { dome3d = !dome3d }) {
                            Text(if (dome3d) "3D" else "2D", maxLines = 1, softWrap = false)
                        }
                        TextButton(onClick = onDismiss) {
                            Text("CLOSE", maxLines = 1, softWrap = false)
                        }
                    }
                }

                Box(
                    Modifier.fillMaxWidth().weight(0.78f)
                        .background(HorizonColors.surface, RoundedCornerShape(8.dp))
                        .semantics { contentDescription = "Fullscreen interactive observed GNSS sky plot" }
                ) {
                    if (dome3d) {
                        SkyDome3D(
                            points = observed.points,
                            mode = mode,
                            accent = HorizonColors.observed,
                            grid = HorizonColors.grid,
                            modifier = Modifier.fillMaxSize(),
                            expanded = true
                        )
                    } else {
                        SkyPlot2DCanvas(observed, mode)
                    }
                    Text(
                        if (dome3d) "3D: DRAG TO ORBIT | PINCH TO ZOOM | DOUBLE-TAP TO RESET"
                        else "2D: FIXED PLAN VIEW | SWITCH TO 3D FOR GESTURE CONTROLS",
                        Modifier.align(Alignment.BottomCenter)
                            .background(HorizonColors.instrument.copy(alpha = 0.88f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        color = HorizonColors.muted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                Column(
                    Modifier.fillMaxWidth().weight(1.22f)
                        .background(HorizonColors.instrument, RoundedCornerShape(8.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text("RECEIVER DATA · OBSERVATIONS ONLY", color = HorizonColors.observed, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Satellites ${stats.visibleCount} · used in fix ${stats.usedInFixCount} · " +
                            "not marked ${observed.points.count { it.usedInFix == false }} · " +
                            "unknown fix-use ${observed.points.count { it.usedInFix == null }} · " +
                            "geometry excluded ${stats.geometryExcludedCount}",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "C/N0 dB-Hz (n=${cn0.size}, missing=${science.missingCn0Count}): " +
                            "min ${format(cn0.firstOrNull())} · median ${format(median(cn0))} · max ${format(cn0.lastOrNull())}",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Elevation °: min ${format(elevation.firstOrNull())} · median ${format(median(elevation))} · max ${format(elevation.lastOrNull())}",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                    ConstellationSignalChart(science, Modifier.fillMaxWidth())
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SkyPlotBandBarChart("C/N0 · dB-Hz", science.cn0Bands, HorizonColors.observed, Modifier.weight(1f))
                        SkyPlotBandBarChart("ELEVATION · °", science.elevationBands, HorizonColors.warning, Modifier.weight(1f))
                    }
                    Text(
                        "C/N0 and elevation bins describe receiver-reported samples. Signal levels are not calibrated " +
                            "power measurements; these charts do not estimate DOP, position accuracy, interference, or fix quality.",
                        color = HorizonColors.muted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun SkyPlot2DCanvas(observed: ObservedSkyState, mode: SkyOrientationMode) {
    Canvas(Modifier.fillMaxSize().padding(12.dp)) {
        val radius = min(size.width, size.height) * 0.43f
        val center = Offset(size.width / 2f, size.height / 2f)
        listOf(1f, 2f / 3f, 1f / 3f).forEachIndexed { index, fraction ->
            drawCircle(
                if (index == 0) HorizonColors.observed else HorizonColors.grid,
                radius * fraction,
                center,
                style = Stroke(if (index == 0) 2.dp.toPx() else 1.dp.toPx())
            )
        }
        observed.points.forEach { satellite ->
            val point = SkyProjection.project(satellite.azimuthDeg, satellite.elevationDeg, mode)
                ?: return@forEach
            val at = Offset(center.x + (point.x * radius).toFloat(), center.y - (point.y * radius).toFloat())
            val fraction = horizon.observatory.live.SkyDomeStyle.cn0Fraction(satellite.cn0DbHz)
            val markerColor = when {
                fraction == null -> Color(0xFF7C8A8C)
                fraction < 0.5 -> lerp(Color(0xFFE5484D), HorizonColors.warning, (fraction * 2.0).toFloat())
                else -> lerp(HorizonColors.warning, HorizonColors.observed, ((fraction - 0.5) * 2.0).toFloat())
            }
            drawCircle(markerColor, 5.dp.toPx(), at)
            if (satellite.usedInFix == true) {
                drawCircle(Color.White, 8.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}

@Composable
private fun SkyPlotBandBarChart(
    title: String,
    bands: List<SkyPlotBand>,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.background(HorizonColors.surface, RoundedCornerShape(6.dp)).padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(title, color = HorizonColors.muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        Canvas(
            Modifier.fillMaxWidth().height(82.dp)
                .semantics {
                    contentDescription = "$title bar chart: " +
                        bands.joinToString { "${it.label}: ${it.count}" }
                }
        ) {
            val chartBottom = size.height - 19.dp.toPx()
            val chartTop = 5.dp.toPx()
            val chartHeight = chartBottom - chartTop
            val maxCount = bands.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                textAlign = android.graphics.Paint.Align.CENTER
                textSize = 8.sp.toPx()
                setColor(HorizonColors.muted.toArgb())
                typeface = android.graphics.Typeface.MONOSPACE
            }
            listOf(0.0, 0.5, 1.0).forEach { fraction ->
                val y = chartBottom - chartHeight * fraction.toFloat()
                drawLine(HorizonColors.grid.copy(alpha = 0.65f), Offset(0f, y), Offset(size.width, y), 1f)
            }
            val slot = size.width / bands.size.coerceAtLeast(1)
            val barWidth = slot * 0.56f
            bands.forEachIndexed { index, band ->
                val height = chartHeight * band.count / maxCount
                val left = index * slot + (slot - barWidth) / 2f
                drawRoundRect(
                    color = color.copy(alpha = if (band.count == 0) 0.22f else 0.9f),
                    topLeft = Offset(left, chartBottom - height),
                    size = androidx.compose.ui.geometry.Size(barWidth, height.coerceAtLeast(1f)),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())
                )
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawText(
                        band.label,
                        index * slot + slot / 2f,
                        size.height - 2.dp.toPx(),
                        paint
                    )
                }
            }
        }
    }
}

@Composable
private fun ConstellationSignalChart(data: SkyPlotScienceData, modifier: Modifier = Modifier) {
    Column(
        modifier.background(HorizonColors.surface, RoundedCornerShape(6.dp)).padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text("POSITIVE MEDIAN REPORTED C/N0 · 0–55 dB-Hz", color = HorizonColors.muted, style = MaterialTheme.typography.labelSmall)
        if (data.constellationSignals.isEmpty()) {
            Text("No constellation samples available.", color = HorizonColors.muted, style = MaterialTheme.typography.labelSmall)
        } else {
            Canvas(
                Modifier.fillMaxWidth().height((data.constellationSignals.size * 25 + 4).coerceAtLeast(54).dp)
                    .semantics {
                        contentDescription = "Median positive reported C/N0 by constellation, scale 0 to 55 dB-Hz: " +
                            data.constellationSignals.joinToString { summary ->
                                val name = horizon.observatory.live.SkyDomeStyle.constellationName(summary.constellationType)
                                "$name ${summary.medianCn0DbHz ?: "unavailable"} dB-Hz, " +
                                    "positive samples=${summary.positiveCn0Count}, reported zeros=${summary.zeroCn0Count}"
                            }
                    }
            ) {
                val labelWidth = 72.dp.toPx()
                val valueWidth = 100.dp.toPx()
                val usableWidth = (size.width - labelWidth - valueWidth).coerceAtLeast(1f)
                val paint = android.graphics.Paint().apply {
                    isAntiAlias = true
                    textSize = 10.sp.toPx()
                    typeface = android.graphics.Typeface.MONOSPACE
                }
                data.constellationSignals.forEachIndexed { index, summary ->
                    val y = (index + 1) * 25.dp.toPx()
                    val name = horizon.observatory.live.SkyDomeStyle.constellationName(summary.constellationType)
                    paint.color = HorizonColors.muted.toArgb()
                    drawIntoCanvas {
                        it.nativeCanvas.drawText(name.take(7), 0f, y, paint)
                    }
                    val barLeft = labelWidth
                    val barWidth = usableWidth * ((summary.medianCn0DbHz ?: 0.0).coerceIn(0.0, 55.0) / 55.0).toFloat()
                    val barY = y - 4.dp.toPx()
                    drawLine(HorizonColors.grid, Offset(barLeft, barY), Offset(barLeft + usableWidth, barY), 5.dp.toPx())
                    if (summary.medianCn0DbHz != null && summary.medianCn0DbHz > 0.0) {
                        drawLine(
                            HorizonColors.observed,
                            Offset(barLeft, barY),
                            Offset(barLeft + barWidth.coerceAtLeast(3.dp.toPx()), barY),
                            7.dp.toPx()
                        )
                    } else if (summary.medianCn0DbHz == 0.0) {
                        drawCircle(Color.White, 3.dp.toPx(), Offset(barLeft, barY))
                    }
                    paint.color = Color.White.toArgb()
                    drawIntoCanvas {
                        val value = summary.medianCn0DbHz?.let {
                            "${String.format(Locale.ROOT, "%.1f", it)} n+${summary.positiveCn0Count} z${summary.zeroCn0Count}"
                            } ?: "n+0 z${summary.zeroCn0Count} · n/a"
                        it.nativeCanvas.drawText(value, barLeft + usableWidth + 4.dp.toPx(), y, paint)
                    }
                }
            }
        }
    }
}

private fun orientationLabel(mode: SkyOrientationMode): String =
    when (mode) {
        SkyOrientationMode.NorthUp -> "NORTH-UP"
        is SkyOrientationMode.HeadingUp -> "DEVICE-TOP-UP"
    }

private fun median(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val middle = values.size / 2
    return if (values.size % 2 == 0) (values[middle - 1] + values[middle]) / 2.0 else values[middle]
}

private fun format(value: Double?): String =
    value?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "n/a"
