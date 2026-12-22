package horizon.observatory.ui.fusion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import horizon.observatory.acquisition.microcontroller.BoardTcpProbe
import horizon.observatory.acquisition.microcontroller.boardBleExchange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun trainingSnapshot(data: ByteArray): String {
    require(data.size == 40 && data.copyOf(4).contentEquals("TRN1".encodeToByteArray()))
    val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    b.position(4)
    fun u8() = b.get().toInt() and 255
    fun u32() = b.int.toLong() and 0xFFFF_FFFFL
    val state = listOf("Running", "Finished", "Failed").getOrNull(u8()) ?: error("State")
    val seed = u8()
    val passed = u8()
    val correct = u8()
    require(seed in 1..20 && passed <= seed && correct <= 4)
    val epoch = u32()
    val initial = b.float
    val latest = b.float
    require(initial.isFinite() && latest.isFinite() && initial >= 0 && latest >= 0)
    return "$state | Seed $seed/20 | $passed passed\nEpoch $epoch | $correct/4 correct\n" +
        "Loss: $initial to $latest\nElapsed: ${u32()} ms\n" +
        "Free heap: ${u32()} B | Min: ${u32()} B\nStack high-water: ${u32()}\nTraining slices: ${u32()} us"
}

internal fun xorSnapshot(query: ByteArray, data: ByteArray): String {
    require(query.size == 6 && query.copyOf(4).contentEquals("HNN8".encodeToByteArray()))
    require(data.size == 11 && query.contentEquals(data.copyOf(6)))
    val logit = ByteBuffer.wrap(data, 6, 4).order(ByteOrder.LITTLE_ENDIAN).int
    val decision = data.last().toInt()
    require(decision == if (logit >= 0) 1 else 0)
    val expected = if (query[4] == query[5]) 0 else 1
    val verdict = if (decision == expected) "Pass" else "Mismatch"
    return "$verdict | XOR: $decision | Expected: $expected | Logit: $logit"
}

@Suppress("DEPRECATION")
private suspend fun readWifi(context: Context, payload: ByteArray): ByteArray = withContext(Dispatchers.IO) {
    val cm = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
    val ap = cm.allNetworks.singleOrNull { network ->
        cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
            cm.getLinkProperties(network)?.routes?.any { it.gateway?.hostAddress == "192.168.4.1" } == true
    } ?: error("Missing board network")
    BoardTcpProbe(ap).readBoard(payload)
}

@Composable
internal fun BoardDiagnosticsPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ble by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    var x by remember { mutableStateOf(false) }
    var y by remember { mutableStateOf(true) }
    var pending by remember { mutableStateOf<ByteArray?>(null) }
    val permissions = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun exchange(query: ByteArray) {
        busy = true
        result = "Reading board..."
        scope.launch {
            result = try {
                val data = if (ble) boardBleExchange(context, query) else readWifi(context, query)
                if (query.size == 4) trainingSnapshot(data) else xorSnapshot(query, data)
            } catch (_: TimeoutCancellationException) {
                "Timed out. Check the board and retry."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "Read failed. Check firmware 1.3, the selected connection and permissions."
            } finally {
                busy = false
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val query = pending
        pending = null
        if (query != null && permissions.all { grants[it] == true }) exchange(query)
        else result = "Bluetooth permission required."
    }
    fun request(query: ByteArray) {
        if (ble && permissions.any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            pending = query
            launcher.launch(permissions)
        } else exchange(query)
    }
    val enabled = !busy && pending == null
    Text("Read-only. Training starts at boot. The HNN8 XOR test uses the separate INT8 fixture.")
    Row {
        FilterChip(!ble, { ble = false; result = "" }, { Text("Wi-Fi") }, enabled = enabled)
        FilterChip(ble, { ble = true; result = "" }, { Text("Bluetooth LE") }, enabled = enabled)
    }
    Text(if (!ble) "Join the board Wi-Fi first (gateway 192.168.4.1)."
        else if (Build.VERSION.SDK_INT < 31) "Enable Bluetooth and Location." else "Enable Bluetooth.")
    Button(onClick = { request("TRN1".encodeToByteArray()) }, enabled = enabled) { Text("Refresh training status") }
    Row {
        FilterChip(x, { x = !x; result = "" }, { Text(if (x) "X = 1" else "X = 0") }, enabled = enabled)
        FilterChip(y, { y = !y; result = "" }, { Text(if (y) "Y = 1" else "Y = 0") }, enabled = enabled)
    }
    Button(onClick = {
        request("HNN8".encodeToByteArray() + byteArrayOf(if (x) 127 else 0, if (y) 127 else 0))
    }, enabled = enabled) { Text("Test XOR") }
    if (result.isNotEmpty()) Text(result)
}
