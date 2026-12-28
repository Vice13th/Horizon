package horizon.observatory.ui

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import horizon.observatory.live.ObservedSkyPoint
import horizon.observatory.live.SkyDomeMath
import horizon.observatory.live.SkyDomeLabelAlignment
import horizon.observatory.live.SkyDomeLabelCandidate
import horizon.observatory.live.SkyDomeLabelLayout
import horizon.observatory.live.SkyDomeRenderModel
import horizon.observatory.live.SkyDomeStyle
import horizon.observatory.live.SkyOrientationMode
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Drag to orbit (yaw/pitch). Observed satellites only; geometry comes from correlated az/el. */
@Composable
internal fun SkyDome3D(
    points: List<ObservedSkyPoint>,
    mode: SkyOrientationMode,
    accent: Color,
    grid: Color,
    modifier: Modifier = Modifier,
    expanded: Boolean = false
) {
    var yaw by remember { mutableFloatStateOf(0f) }
    var pitch by remember { mutableFloatStateOf(0.62f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var userInteracting by remember { mutableStateOf(false) }
    val latestYaw by rememberUpdatedState(yaw)
    val latestPitch by rememberUpdatedState(pitch)
    val latestZoom by rememberUpdatedState(zoom)
    rememberSkySpin(userInteracting) { yaw += it }
    val paint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.rgb(99, 226, 222)
            textSize = 28f
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
            typeface = android.graphics.Typeface.MONOSPACE
        }
    }
    val satPaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 22f
            textAlign = android.graphics.Paint.Align.LEFT
            isAntiAlias = true
            typeface = android.graphics.Typeface.MONOSPACE
        }
    }
    val labelNoticePaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.rgb(124, 138, 140)
            textSize = 16f
            isAntiAlias = true
            typeface = android.graphics.Typeface.MONOSPACE
        }
    }
    val weak = Color(0xFFE5484D)
    val mid = Color(0xFFF5B73B)
    val unknown = Color(0xFF7C8A8C)
    val heading = (mode as? SkyOrientationMode.HeadingUp)?.headingTrueDeg ?: 0.0

    Box(modifier) {
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        userInteracting = true
                        do {
                            val event = awaitPointerEvent()
                        } while (event.changes.any { it.pressed })
                        userInteracting = false
                    }
                }
                .pointerInput(expanded) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        yaw = (yaw + pan.x * 0.01f) % 6.2831855f
                        pitch = (pitch + pan.y * 0.01f).coerceIn(0.05f, 1.5707f)
                        if (expanded) zoom = (zoom * gestureZoom).coerceIn(0.6f, 2.2f)
                    }
                }
                .pointerInput(points, mode, expanded) {
                    if (expanded) detectTapGestures(
                        onDoubleTap = {
                            zoom = 1f
                            pitch = 0.62f
                            yaw = 0f
                            selectedKey = null
                        },
                        onTap = { tap ->
                            val center = Offset(size.width / 2f, size.height * 0.49f)
                            val radius = min(size.width, size.height) * 0.43f * latestZoom
                            var closestKey: String? = null
                            var closestDistanceSquared = 36.dp.toPx() * 36.dp.toPx()
                            for (point in points) {
                                val projected = SkyDomeMath.project(
                                    point.azimuthDeg - heading,
                                    point.elevationDeg,
                                    latestYaw.toDouble(),
                                    latestPitch.toDouble()
                                ) ?: continue
                                val x = center.x + (projected.x * projected.scale * radius).toFloat()
                                val y = center.y - (projected.y * projected.scale * radius).toFloat()
                                val dx = tap.x - x
                                val dy = tap.y - y
                                val distanceSquared = dx * dx + dy * dy
                                if (distanceSquared < closestDistanceSquared) {
                                    closestDistanceSquared = distanceSquared
                                    closestKey = "${point.satelliteId.constellationType}:${point.satelliteId.svid}"
                                }
                            }
                            selectedKey = closestKey
                        }
                    )
                }
                .drawWithCache {
            val radius = min(size.width, size.height) * 0.43f * zoom
            val center = Offset(size.width / 2f, size.height * 0.49f)

            fun screenPoint(bearing: Double, elevation: Double): Offset? =
                SkyDomeMath.project(bearing, elevation, yaw.toDouble(), pitch.toDouble())?.let {
                    Offset(
                        center.x + (it.x * it.scale * radius).toFloat(),
                        center.y - (it.y * it.scale * radius).toFloat()
                    )
                }

            fun ringPath(elevation: Double): Path {
                val path = Path()
                for (step in 0..72) {
                    val point = screenPoint(step * 5.0, elevation) ?: continue
                    if (step == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                }
                return path
            }

            fun meridianPath(azimuth: Double): Path {
                val path = Path()
                for (step in 0..18) {
                    val point = screenPoint(azimuth - heading, step * 5.0) ?: continue
                    if (step == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                }
                return path
            }

            // Contour density increases in the full plot while the horizon remains the visual anchor.
            val elevationRings = listOf(0.0, 15.0, 30.0, 45.0, 60.0, 75.0)
            val primaryMeridians = listOf(0.0, 90.0, 180.0, 270.0)
            val secondaryMeridians = if (expanded) listOf(45.0, 135.0, 225.0, 315.0) else emptyList()
            val gridPaths = elevationRings.map(::ringPath) +
                primaryMeridians.map(::meridianPath) +
                secondaryMeridians.map(::meridianPath)
            val satelliteRender = SkyDomeRenderModel.project(
                points = points,
                headingDeg = heading,
                yawRad = yaw.toDouble(),
                pitchRad = pitch.toDouble()
            ).map { item ->
                val projection = item.projection
                val point = Offset(
                    center.x + (projection.x * projection.scale * radius).toFloat(),
                    center.y - (projection.y * projection.scale * radius).toFloat()
                )
                val baseRadius = if (item.source.usedInFix == true) 7f else 5f
                val alpha = (0.55 + 0.45 * (1 - projection.depth) / 2)
                    .toFloat().coerceIn(0.3f, 1f)
                val fraction = item.cn0Fraction
                val color = when {
                    fraction == null -> unknown
                    fraction < 0.5 -> androidx.compose.ui.graphics.lerp(weak, mid, (fraction * 2).toFloat())
                    else -> androidx.compose.ui.graphics.lerp(mid, accent, ((fraction - 0.5) * 2).toFloat())
                }
                SatelliteDraw(
                    key = "${item.source.satelliteId.constellationType}:${item.source.satelliteId.svid}",
                    label = item.label,
                    center = point,
                    radius = (baseRadius * projection.scale).toFloat(),
                    alpha = alpha,
                    color = color,
                    usedInFix = item.source.usedInFix == true
                )
            }
            val labelPlacements = SkyDomeLabelLayout.arrange(
                candidates = satelliteRender.map { satellite ->
                    SkyDomeLabelCandidate(
                        key = satellite.key,
                        label = satellite.label,
                        centerX = satellite.center.x,
                        centerY = satellite.center.y,
                        markerRadiusPx = satellite.radius,
                        usedInFix = satellite.usedInFix
                    )
                },
                widthPx = size.width,
                heightPx = size.height
            )
            val hiddenLabelCount = labelPlacements.count { !it.visible }
            val cardinalLabels = listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0).plus(
                if (expanded) listOf("NE" to 45.0, "SE" to 135.0, "SW" to 225.0, "NW" to 315.0) else emptyList()
            )
                .mapNotNull { (label, azimuth) ->
                    screenPoint(azimuth - heading, -2.0)?.let { label to Offset(it.x, it.y + 10f) }
                }
            val zenith = screenPoint(0.0, 90.0)

            onDrawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x3022949A), Color(0x121B6470), Color.Transparent),
                        center = center,
                        radius = radius * 1.45f
                    )
                )
                gridPaths.forEachIndexed { index, path ->
                    val isHorizon = index == 0
                    val isPrimaryMeridian = index in elevationRings.size until elevationRings.size + primaryMeridians.size
                    val alpha = when {
                        isHorizon -> 0.9f
                        isPrimaryMeridian -> 0.5f
                        index < elevationRings.size && index % 2 == 0 -> 0.35f
                        else -> 0.22f
                    }
                    drawPath(
                        path,
                        if (isHorizon) accent.copy(alpha = alpha) else grid.copy(alpha = alpha),
                        style = Stroke(width = if (isHorizon) 2.2f else 1.1f)
                    )
                }
                zenith?.let {
                    drawCircle(accent.copy(alpha = 0.18f), 8f, it)
                    drawCircle(grid, 2.5f, it)
                }

                satelliteRender.forEach { satellite ->
                    if (satellite.key == selectedKey) {
                        drawCircle(accent.copy(alpha = 0.18f), satellite.radius + 12f, satellite.center)
                        drawCircle(accent, satellite.radius + 8f, satellite.center, style = Stroke(2.5f))
                    }
                    drawCircle(satellite.color.copy(alpha = satellite.alpha), satellite.radius, satellite.center)
                    if (satellite.usedInFix) {
                        drawCircle(
                            Color.White.copy(alpha = satellite.alpha),
                            satellite.radius + 3f,
                            satellite.center,
                            style = Stroke(2f)
                        )
                    }
                }

                // One native-canvas handoff for all text, rather than one handoff per label.
                drawIntoCanvas { canvas ->
                    cardinalLabels.forEach { (label, position) ->
                        canvas.nativeCanvas.drawText(label, position.x, position.y, paint)
                    }
                    satelliteRender.forEachIndexed { index, satellite ->
                        val placement = labelPlacements[index]
                        if (placement.visible) {
                            satPaint.alpha = (satellite.alpha * 255).toInt()
                            satPaint.textAlign = when (placement.alignment) {
                                SkyDomeLabelAlignment.LEFT -> android.graphics.Paint.Align.LEFT
                                SkyDomeLabelAlignment.CENTER -> android.graphics.Paint.Align.CENTER
                                SkyDomeLabelAlignment.RIGHT -> android.graphics.Paint.Align.RIGHT
                            }
                            canvas.nativeCanvas.drawText(
                                placement.label,
                                placement.textX,
                                placement.baselineY,
                                satPaint
                            )
                        }
                    }
                    satPaint.textAlign = android.graphics.Paint.Align.LEFT
                    if (hiddenLabelCount > 0) {
                        canvas.nativeCanvas.drawText(
                            "$hiddenLabelCount labels hidden",
                            12f,
                            size.height - 12f,
                            labelNoticePaint
                        )
                    }
                }
            }
        }
        )
        val selected = points.firstOrNull {
            "${it.satelliteId.constellationType}:${it.satelliteId.svid}" == selectedKey
        }
        if (expanded && selected != null) {
            Column(
                Modifier.align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(Color(0xE61B2630), androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                    .padding(horizontal = 9.dp, vertical = 7.dp)
            ) {
                Text(
                    SkyDomeStyle.label(selected.satelliteId.constellationType, selected.satelliteId.svid),
                    color = accent,
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    "AZ ${String.format(java.util.Locale.ROOT, "%.1f°", selected.azimuthDeg)}  " +
                        "EL ${String.format(java.util.Locale.ROOT, "%.1f°", selected.elevationDeg)}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
                Text(
                    "C/N0 ${selected.cn0DbHz?.let { String.format(java.util.Locale.ROOT, "%.1f dB-Hz", it) } ?: "n/a"} · " +
                        (when (selected.usedInFix) {
                            true -> "USED IN FIX"
                            false -> "NOT MARKED"
                            null -> "FIX USE UNKNOWN"
                        }),
                    color = Color.LightGray,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

private data class SatelliteDraw(
    val key: String,
    val label: String,
    val center: Offset,
    val radius: Float,
    val alpha: Float,
    val color: Color,
    val usedInFix: Boolean
)

/** Slow presentation rotation shared by all sky-plot modes. */
@Composable
internal fun rememberSkySpin(paused: Boolean, onDelta: (Float) -> Unit): Boolean {
    val delta by rememberUpdatedState(onDelta)
    LaunchedEffect(paused) {
        if (!paused) {
            var previousFrameNs = 0L
            while (true) {
                val frameNs = withFrameNanos { it }
                if (previousFrameNs != 0L) {
                    val deltaNs = (frameNs - previousFrameNs).coerceAtMost(100_000_000L)
                    delta((deltaNs * (2.0 * Math.PI / 12.0 / 1_000_000_000.0)).toFloat())
                }
                previousFrameNs = frameNs
            }
        }
    }
    return !paused
}
