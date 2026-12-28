package horizon.observatory.satscope

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import horizon.satscope.SnapshotStore
import kotlinx.coroutines.*

@Composable
internal fun SnapshotControls(
    store: SnapshotStore, cursor: Long, open: (Long) -> Unit, report: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var clips by remember { mutableStateOf(emptyList<Long>()) }
    var busy by remember { mutableStateOf(true) }
    var show by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Long?>(null) }

    suspend fun update(action: () -> Unit = {}) {
        busy = true
        try {
            clips = withContext(Dispatchers.IO) {
                action()
                store.cursors()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            report("Snapshot storage unavailable. Check free space and try again.")
        } finally {
            busy = false
        }
    }
    LaunchedEffect(store) { update() }
    val saved = cursor in clips
    OutlinedButton(enabled = !busy, onClick = {
        when {
            saved -> open(cursor)
            clips.size >= SnapshotStore.LIMIT -> show = true
            else -> scope.launch {
                update { store.save(cursor) }
                if (cursor in clips) report("Saved 10 s at ${stamp(cursor)}")
            }
        }
    }) { Text(if (saved) "Replay IQ" else "Save 10 s IQ") }
    TextButton(enabled = !busy && clips.isNotEmpty(), onClick = { show = true }) {
        Text("Clips (${clips.size})")
    }
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        title = { Text("Synthetic IQ clips") },
        text = {
            Column {
                Text("${clips.size} / ${SnapshotStore.LIMIT} · 480 kB each")
                if (clips.size >= SnapshotStore.LIMIT) Text("Delete a clip to make space.")
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(clips, key = { it }) { ms ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(enabled = !busy, onClick = { show = false; open(ms) }) {
                                Text("▶ ${stamp(ms)}")
                            }
                            TextButton(enabled = !busy, onClick = { confirm = ms }) { Text("Delete") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { show = false }) { Text("Done") } },
    )
    confirm?.let { ms ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete clip at ${stamp(ms)}?") },
            text = { Text("Bookmarks stay in the pass.") },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        update { store.remove(ms) }
                        if (clips.isEmpty()) show = false
                        if (ms !in clips) report("Deleted clip at ${stamp(ms)}")
                    }
                }) { Text("Delete") }
            },
        )
    }
}
