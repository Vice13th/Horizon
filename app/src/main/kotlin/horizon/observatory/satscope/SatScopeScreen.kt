package horizon.observatory.satscope

import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import horizon.satscope.ContinuityReplay
import horizon.satscope.Mode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val utc = DateTimeFormatter.ofPattern("MMM dd HH:mm:ss", Locale.US).withZone(ZoneOffset.UTC)

@Composable
fun SatScopeScreen(log: GovernorLog) {
    var inspecting by rememberSaveable { mutableStateOf(false) }
    if (inspecting) {
        androidx.activity.compose.BackHandler { inspecting = false }
        InspectorScreen(log) { inspecting = false }
        return
    }
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    var mode by rememberSaveable { mutableStateOf(Mode.AUTO) }
    var locked by rememberSaveable { mutableIntStateOf(0) }
    val monitor = remember(mode, locked) { GovernorMonitor(mode, locked) }
    val state by monitor.state.collectAsStateWithLifecycle()
    var historyError by remember { mutableStateOf(false) }
    val history by remember(log) { log.recent().catch { historyError = true } }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    LaunchedEffect(monitor, owner) {
        if (Build.VERSION.SDK_INT >= 29) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                monitor.observe(context, log)
            }
        }
    }

    val cache = LocalContext.current.cacheDir
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var summary by rememberSaveable { mutableStateOf<String?>(null) }
    fun runReplay() {
        running = true
        summary = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.Default) { ContinuityReplay.run(cache) }
                summary = "${result.frames}/8 frames verified · ${result.samples} samples · " +
                    "${result.rateSegments} rate segments\n4096 samples per block · p95 ${result.fullBlockP95Nanos / 1000} µs"
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: LinkageError) {
                summary = "Native receiver unavailable on this build."
            } catch (error: Exception) {
                summary = "Replay failed · ${error.message ?: error.javaClass.simpleName}"
            } finally {
                running = false
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            OutlinedButton(onClick = { inspecting = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Open linked inspector · 30 min demo")
            }
            Text("Thermal governor", style = MaterialTheme.typography.titleLarge)
            Text("Receive-only preview · No radio connected by SatScope. Profiles are recommendations for a future SDR stream.")
        }
        if (Build.VERSION.SDK_INT < 29) {
            item { Text("Thermal monitoring requires Android 10 or later. Offline replay is available.") }
        } else {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val s = state
                        if (s == null) {
                            Text("Reading device conditions…")
                        } else {
                            val p = s.profile
                            val c = s.conditions
                            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                                Text("L${p.level}  ·  ${s.reason}", Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                            Text(
                                "${p.rawHz / 1e6} MS/s   FFT ${p.fftSize}   ${p.rowsPerSecond} rows/s\n" +
                                    "UI ${p.uiFps} fps   ML " + if (p.mlHz == 0.0) "paused" else "${p.mlHz} Hz",
                                fontFamily = FontFamily.Monospace,
                            )
                            val forecast = c.headroom?.let { String.format(Locale.US, "%.2f", it) } ?: "unavailable"
                            Text("Thermal status ${c.thermalStatus ?: "unknown"} · 10 s forecast $forecast")
                            Text("Battery ${c.batteryPercent?.let { "$it%" } ?: "unknown"}" + if (c.charging) " · charging" else "")
                        }
                    }
                }
            }
            item {
                Text("Preview mode", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Mode.entries.forEach { option ->
                        FilterChip(selected = mode == option, onClick = { mode = option },
                            label = { Text(option.name.lowercase().replaceFirstChar { it.uppercase() }) })
                    }
                }
                if (mode == Mode.LOCK) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (level in 0..4) FilterChip(selected = level == locked, onClick = { locked = level },
                            label = { Text("L$level") })
                    }
                }
                Text(when (mode) {
                    Mode.PERFORMANCE -> "Limited to L1. Sustained heat may cause throttling or data loss."
                    Mode.LOCK -> "Fixed level. Automatic heat protection is disabled in this preview."
                    Mode.ECO -> "Starts at L2 and keeps the lower display and processing budgets."
                    Mode.AUTO -> "Reduces display work first. Restores capacity after sustained recovery."
                }, style = MaterialTheme.typography.bodySmall)
            }
        }
        item { ReplayCard(running, summary, ::runReplay) }
        item {
            Text("Recent preview transitions · UTC", style = MaterialTheme.typography.titleMedium)
            if (historyError || state?.logError == true) {
                Text("Decision log unavailable. Preview continues.", color = MaterialTheme.colorScheme.error)
            } else if (history.isEmpty()) Text("No automatic level changes recorded yet.")
        }
        items(history, key = { it.id }) { row ->
            Text("${utc.format(Instant.ofEpochMilli(row.utcMillis))} · ${row.mode} · L${row.fromLevel} → L${row.toLevel}",
                style = MaterialTheme.typography.labelLarge)
            Text(row.triggerReason, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ReplayCard(running: Boolean, summary: String?, onRun: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Offline continuity test", style = MaterialTheme.typography.titleMedium)
            Text("Synthetic IQ · fixed Auto ramp from L0 to L4 and back. Runs separately from the device preview.")
            Button(enabled = !running, onClick = {
                onRun()
            }) { Text(if (running) "Checking frames…" else "Run replay") }
            summary?.let { Text(it, fontFamily = FontFamily.Monospace) }
        }
    }
}
