package horizon.observatory.ui

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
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
import horizon.observatory.live.SkyOrientationMode
import kotlin.math.min

/** Drag to orbit (yaw/pitch). Observed satellites only; geometry comes from correlated az/el. */
@Composable
internal fun SkyDome3D(
    points: List<ObservedSkyPoint>,
    mode: SkyOrientationMode,
    accent: Color,
    grid: Color,
    modifier: Modifier = Modifier
) {
    var yaw by remember { mutableFloatStateOf(0f) }
    var pitch by remember { mutableFloatStateOf(0.62f) }
    var userDragging by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var reducedMotionEnabled by remember {
        mutableStateOf(
            SkyDomeRotationPolicy.reducedMotionEnabled(
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
                )
            )
        )
    }
    DisposableEffect(context) {
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reducedMotionEnabled = SkyDomeRotationPolicy.reducedMotionEnabled(
                    Settings.Global.getFloat(
                        context.contentResolver,
                        Settings.Global.ANIMATOR_DURATION_SCALE,
                        1f
                    )
                )
            }
        }
        context.contentResolver.registerContentObserver(uri, false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(reducedMotionEnabled, userDragging) {
        if (SkyDomeRotationPolicy.shouldAutoRotate(reducedMotionEnabled) && !userDragging) {
            var previousFrameNs = 0L
            while (true) {
                val frameNs = androidx.compose.runtime.withFrameNanos { it }
                if (previousFrameNs != 0L) {
                    // Bound a delayed frame so resuming from a background pause cannot jump the camera.
                    val deltaNs = (frameNs - previousFrameNs).coerceAtMost(100_000_000L)
                    yaw += SkyDomeRotationPolicy.deltaRadians(deltaNs)
                }
                previousFrameNs = frameNs
            }
        }
    }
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
                    detectDragGestures(
                        onDragStart = { userDragging = true },
                        onDragEnd = { userDragging = false },
                        onDragCancel = { userDragging = false }
                    ) { change, drag ->
                        change.consume()
                        yaw += drag.x * 0.01f
                        pitch = (pitch + drag.y * 0.01f).coerceIn(0.05f, 1.5707f)
                    }
                }
                .drawWithCache {
                    val radius = min(size.width, size.height) * 0.40f
                    val center = Offset(size.width / 2f, size.height / 2f)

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

                    // No intermediate sample lists or Pair objects are allocated while camera state changes.
                    val gridPaths = listOf(
                        ringPath(0.0), ringPath(30.0), ringPath(60.0),
                        meridianPath(0.0), meridianPath(90.0), meridianPath(180.0), meridianPath(270.0)
                    )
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
                    val cardinalLabels = listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0)
                        .mapNotNull { (label, azimuth) ->
                            screenPoint(azimuth - heading, -2.0)?.let { label to Offset(it.x, it.y + 10f) }
                        }
                    val zenith = screenPoint(0.0, 90.0)

                    onDrawWithContent {
                        drawContent()
                        gridPaths.forEachIndexed { index, path ->
                            val alpha = if (index == 0) 1f else if (index <= 2) 0.55f else 0.45f
                            drawPath(path, grid.copy(alpha = alpha), style = Stroke(1.5f))
                        }
                        zenith?.let { drawCircle(grid, 3f, it) }

                        satelliteRender.forEach { satellite ->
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
        if (reducedMotionEnabled) {
            Text(
                "Automatic rotation disabled by system reduced-motion setting · drag to rotate manually",
                Modifier.align(Alignment.BottomCenter).padding(4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = grid
            )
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
