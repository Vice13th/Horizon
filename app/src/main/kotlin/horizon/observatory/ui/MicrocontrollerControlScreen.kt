package horizon.observatory.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import horizon.observatory.acquisition.microcontroller.MicrocontrollerController
import horizon.observatory.acquisition.microcontroller.MicrocontrollerDiagnosticsRecorder
import horizon.observatory.acquisition.microcontroller.UsbSerialTransport
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun MicrocontrollerControlScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val diagnosticsRecorder = remember(context) { MicrocontrollerDiagnosticsRecorder(File(context.filesDir, "microcontroller-diagnostics")) }
    val controller = remember(context, coroutineScope, diagnosticsRecorder) {
        MicrocontrollerController(UsbSerialTransport(context), coroutineScope, diagnosticsRecorder = diagnosticsRecorder)
    }
    val state by controller.state.collectAsStateWithLifecycle()
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                runCatching {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: error("Could not open the selected export destination")
                    controller.exportDiagnostics(output)
                }.onSuccess {
                    Toast.makeText(context, "Diagnostics ZIP exported", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(context, "Diagnostics export failed: " + it.javaClass.simpleName, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    DisposableEffect(controller) { onDispose { controller.close() } }
    LaunchedEffect(controller) { runCatching { controller.refresh() } }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onBack) { Text("BACK") }
                Column(Modifier.weight(1f)) {
                    Text("MICROCONTROLLER LINK", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("USB Host · CP210x · 115200 8N1", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(onClick = { coroutineScope.launch { controller.refresh() } }) { Text("REFRESH") }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("CONNECTION", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(state.status, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "RX ${state.rxBytes} B · TX ${state.txBytes} B · frames ${state.validFrames} · invalid ${state.invalidFrames} · overflow ${state.overflowFrames} · dropped ${state.droppedChunks}",
                        style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("DIAGNOSTICS", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text("${state.diagnosticEvents} events saved · up to 4 MiB retained on this device", style = MaterialTheme.typography.bodySmall)
                    Text("Serial payloads and network credentials are excluded or redacted.", style = MaterialTheme.typography.labelSmall)
                    OutlinedButton(onClick = { exportLauncher.launch("horizon-microcontroller-diagnostics.zip") }) { Text("EXPORT ZIP") }
                }
            }
        }
        item { Text("SUPPORTED USB DEVICES", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
        if (state.devices.isEmpty()) {
            item { Text("No CP210x device detected. Connect the ESP32 using a data-capable USB OTG adapter, then tap Refresh.", style = MaterialTheme.typography.bodySmall) }
        } else {
            items(state.devices, key = { it.id }) { device ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = state.selectedDeviceId == device.id, onClick = { coroutineScope.launch { controller.selectDevice(device.id) } })
                        Column(Modifier.weight(1f)) {
                            Text(device.displayName, fontWeight = FontWeight.SemiBold)
                            Text("VID %04X · PID %04X".format(device.vendorId, device.productId), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !state.connected && state.selectedDeviceId != null, onClick = {
                    state.selectedDeviceId?.let { selectedId -> coroutineScope.launch { runCatching { controller.connect(selectedId) } } }
                }) { Text("CONNECT") }
                OutlinedButton(enabled = state.connected, onClick = { coroutineScope.launch { runCatching { controller.disconnect() } } }) { Text("DISCONNECT") }
                OutlinedButton(enabled = state.connected, onClick = { coroutineScope.launch { runCatching { controller.sendPing() } } }) { Text("PING") }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("BOARD CAPABILITIES", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(state.boardInfo, style = MaterialTheme.typography.bodySmall)
                    Text("Last ping: ${state.lastPing}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        item {
            Text("LIVE SERIAL TRACE", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(state.terminal.ifBlank { "No serial bytes received." }, Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.height(8.dp))
        }
    }
}