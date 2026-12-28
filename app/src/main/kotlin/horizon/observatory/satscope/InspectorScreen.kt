package horizon.observatory.satscope

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import horizon.satscope.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale
import kotlin.math.roundToLong

private val timelineSaver = listSaver<MutableStateFlow<Timeline>, Long>(
    save = { listOf(it.value.view.startEpochMillis, it.value.view.endEpochMillis, it.value.cursorMillis) },
    restore = { MutableStateFlow(Timeline(TimeViewport(it[0], it[1]), it[2], false)) },
)
internal fun stamp(ms: Long) = String.format(Locale.US, "%02d:%02d.%03d", ms / 60000, ms / 1000 % 60, ms % 1000)
internal fun Double?.label() = this?.let { String.format(Locale.US, "%.2f", it) } ?: "gap"

@Composable
internal fun InspectorScreen(log: GovernorLog, close: () -> Unit) {
    val root = LocalContext.current.noBackupFilesDir
    val store = remember(root) { SnapshotStore(root) }
    var clip by rememberSaveable { mutableStateOf<Long?>(null) }
    var position by rememberSaveable { mutableLongStateOf(900000L) }
    var full by remember { mutableStateOf<InspectorPass?>(null) }
    var voltage by rememberSaveable { mutableStateOf(true) }
    var temperature by rememberSaveable { mutableStateOf(true) }
    key(clip) {
        InspectorContent(log, store, clip, position, full, { full = it },
            voltage, { voltage = !voltage }, temperature, { temperature = !temperature },
            { selected, ms -> clip = selected; position = ms }, close)
    }
}

@Composable
private fun InspectorContent(
    log: GovernorLog, store: SnapshotStore, clip: Long?, position: Long,
    full: InspectorPass?, cache: (InspectorPass) -> Unit,
    voltage: Boolean, toggleVoltage: () -> Unit, temperature: Boolean, toggleTemperature: () -> Unit,
    switch: (Long?, Long) -> Unit, close: () -> Unit,
) {
    val bounds = remember(clip) {
        if (clip == null) InspectorPass.bounds else SnapshotStore.startMs(clip).let { TimeViewport(it, it + 10000) }
    }
    val clock = rememberSaveable(saver = timelineSaver) { MutableStateFlow(Timeline(bounds, position, false)) }
    val timeline by clock.collectAsStateWithLifecycle()
    val view = timeline.view
    val time = timeline.cursorMillis
    var pass by remember { mutableStateOf<InspectorPass?>(null) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var menu by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var snapshot by rememberSaveable { mutableStateOf(longArrayOf()) }
    // A picker result can arrive during recreation, before the native pass is available.
    val ready = remember { CompletableDeferred<InspectorPass?>() }
    LaunchedEffect(Unit) {
        try {
            pass = if (clip == null) {
                full ?: withContext(Dispatchers.Default) { InspectorPass(Spectrum.generate()) }.also(cache)
            } else withContext(Dispatchers.IO) {
                InspectorPass(store.replay(clip), bounds.startEpochMillis)
            }
        } catch (_: LinkageError) {
            message = "Native spectrum unavailable"
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = "Cannot read this snapshot. Return to the full pass to manage saved files."
        } finally {
            ready.complete(pass)
        }
    }
    fun save(uri: android.net.Uri?, png: Boolean) {
        if (uri == null) return
        val selection = snapshot
        val format = if (png) "PNG" else "CSV"
        saving = true
        scope.launch {
            try {
                val data = checkNotNull(ready.await())
                val window = TimeViewport(selection[0], selection[1])
                withContext(Dispatchers.IO) {
                    checkNotNull(resolver.openOutputStream(uri, "wt")).use { stream ->
                        if (png) {
                            writeInspectorPng(data, Timeline(window, selection[2], false),
                                selection[3] != 0L, selection[4] != 0L, stream)
                        } else {
                            val writer = stream.bufferedWriter()
                            data.export(window, writer)
                            writer.flush()
                        }
                    }
                }
                message = "$format saved"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Could not save $format" }
            finally { saving = false }
        }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { save(it, false) }
    val png = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { save(it, true) }
    fun export(image: Boolean) {
        menu = false
        snapshot = longArrayOf(view.startEpochMillis, view.endEpochMillis, time,
            if (voltage) 1L else 0L, if (temperature) 1L else 0L)
        val name = "synthetic-pass-${view.startEpochMillis}-${view.endEpochMillis}"
        if (image) png.launch("$name.png") else csv.launch("$name.csv")
    }
    val marks by remember(log) { log.bookmarks(InspectorPass.ID) }.collectAsStateWithLifecycle(emptyList())
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = close) { Text("‹ SatScope") }
            TextButton(onClick = {
                if (clip == null) clock.value = timeline.copy(view = bounds) else switch(null, time)
            }) { Text("Full pass") }
            Box {
                TextButton(enabled = pass != null && !saving, onClick = { menu = true }) {
                    Text(if (saving) "Saving…" else "Export")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Save PNG") }, onClick = { export(true) })
                    DropdownMenuItem(text = { Text("Save CSV") }, onClick = { export(false) })
                }
            }
        }
        Text(if (clip == null) "Synthetic pass · elapsed time" else "Synthetic IQ replay · 10 s", style = MaterialTheme.typography.titleMedium)
        if (message.isNotBlank()) Text(message)
        val data = pass ?: run {
            if (message.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(voltage, toggleVoltage, { Text("Bus ${data.bus.interpolate(time).label()} V", color = cyan) })
            FilterChip(temperature, toggleTemperature, {
                Text("Temp ${data.temperature.interpolate(time).label()} °C", color = amber)
            })
        }
        Text("3.4 – 4.2 V     ·     25 – 40 °C", style = MaterialTheme.typography.labelMedium)
        Box(Modifier.fillMaxWidth().height(135.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                for (i in 0..4) {
                    val y = size.height * i / 4
                    drawLine(Color.DarkGray, Offset(0f, y), Offset(size.width, y))
                }
            }
            if (voltage) Trace(data.bus, view, 3.4, 4.2, cyan)
            if (temperature) Trace(data.temperature, view, 25.0, 40.0, amber)
            Cursor(clock, timeline, bounds)
        }
        Text("${stamp(time)}  ·  ${data.peakHz(time).label()} Hz  ·  ${data.peakDbfs(time).label()} dBFS")
        Box(Modifier.fillMaxWidth().height(175.dp)) {
            WaterfallRenderer(data.rows, remember(data, view) { data.spectrumWindow(view) }, Modifier.fillMaxSize())
            Cursor(clock, timeline, bounds)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stamp(view.startEpochMillis))
            Text("±6 kHz")
            Text(stamp(view.endEpochMillis))
        }
        if (clip == null) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SnapshotControls(store, time, { switch(it, it) }, { message = it })
            }
        }
        Text("Drag either pane to scrub. Pinch to zoom or pan. Double-tap to reset.", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val marked = time in marks
            OutlinedButton(onClick = {
                scope.launch {
                    val entry = InspectorBookmark(InspectorPass.ID, time)
                    try {
                        if (marked) log.remove(entry) else log.bookmark(entry)
                    } catch (_: android.database.SQLException) { message = "Bookmark write failed" }
                }
            }) { Text(if (marked) "Unmark" else "Bookmark") }
            marks.forEach { ms ->
                if (ms !in bounds.startEpochMillis..bounds.endEpochMillis) return@forEach
                TextButton(onClick = { clock.value = Timeline(bounds, ms, false) }) { Text(stamp(ms)) }
            }
        }
    }
}

private val cyan = Color(0xff60dfdf)
private val amber = Color(0xffffc16a)

@Composable
private fun Trace(series: TelemetrySeries, view: TimeViewport, low: Double, high: Double, color: Color) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val path = remember(series, view, width, height) {
            Path().apply {
                series.render(view, width) { _, ms, v, move ->
                    val x = (ms - view.startEpochMillis).toFloat() * width / view.durationMillis
                    val y = ((high - v) / (high - low) * height).toFloat()
                    if (move) moveTo(x, y) else lineTo(x, y)
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) { drawPath(path, color, style = Stroke(1.5.dp.toPx())) }
    }
}

@Composable
private fun Cursor(clock: MutableStateFlow<Timeline>, timeline: Timeline, bounds: TimeViewport) {
    Canvas(Modifier.fillMaxSize().pointerInput(clock) {
        detectTapGestures(onDoubleTap = { clock.value = clock.value.copy(view = bounds) },
            onLongPress = { clock.value = clock.value.scrub(it.x.toDouble() / size.width) },
            onTap = { clock.value = clock.value.scrub(it.x.toDouble() / size.width) })
    }.pointerInput(clock) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var multi = false
            do {
                val event = awaitPointerEvent()
                val fingers = event.changes.filter { it.pressed }
                if (fingers.isEmpty()) break
                val old = clock.value
                if (fingers.size >= 2) {
                    multi = true
                    val center = event.calculateCentroid(useCurrent = false)
                    if (center != Offset.Unspecified) {
                        val zoom = event.calculateZoom().coerceIn(.25f, 4f)
                        val next = old.zoom(center.x.toDouble() / size.width, (old.view.durationMillis / zoom).roundToLong(), bounds)
                        val w = next.view.durationMillis
                        val left = (next.view.startEpochMillis - (event.calculatePan().x / size.width * w).roundToLong())
                            .coerceIn(bounds.startEpochMillis, bounds.endEpochMillis - w)
                        clock.value = next.copy(view = TimeViewport(left, left + w))
                    }
                } else if (!multi) {
                    val change = fingers.first()
                    val delta = change.position - change.previousPosition
                    if (change.isConsumed || kotlin.math.abs(delta.x) <= kotlin.math.abs(delta.y)) continue
                    clock.value = old.scrub(change.position.x.toDouble() / size.width)
                }
                fingers.forEach { it.consume() }
            } while (true)
        }
    }) {
        val v = timeline.view
        val x = (timeline.cursorMillis - v.startEpochMillis).toFloat() / v.durationMillis * size.width
        if (x in 0f..size.width) drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
    }
}
