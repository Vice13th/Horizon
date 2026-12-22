package horizon.observatory.acquisition.microcontroller

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.OutputStream

data class MicrocontrollerUiState(
    val devices: List<MicrocontrollerDevice> = emptyList(),
    val selectedDeviceId: String? = null,
    val connected: Boolean = false,
    val status: String = "Disconnected",
    val boardInfo: String = "No board handshake yet",
    val terminal: String = "",
    val rxBytes: Long = 0,
    val txBytes: Long = 0,
    val validFrames: Long = 0,
    val invalidFrames: Long = 0,
    val overflowFrames: Long = 0,
    val droppedChunks: Long = 0,
    val lastPing: String = "Not tested",
    val diagnosticEvents: Int = 0,
    val freeHeapBytes: Long? = null,
    val minimumFreeHeapBytes: Long? = null
)

class MicrocontrollerController(
    private val transport: MicrocontrollerTransport,
    private val scope: CoroutineScope,
    private val timestampProvider: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val diagnosticsRecorder: MicrocontrollerDiagnosticsRecorder? = null
) : Closeable {
    private val decoder = MicrocontrollerFrameDecoder()
    private val responseSequence = MicrocontrollerSequenceTracker()
    private val heartbeatSequence = MicrocontrollerSequenceTracker()
    private var rejectedSequenceCount = 0L
    private var sequence = 1
    private val jobs = mutableListOf<Job>()
    private val mutableState = MutableStateFlow(MicrocontrollerUiState())
    val state: StateFlow<MicrocontrollerUiState> = mutableState.asStateFlow()

    init {
        jobs += scope.launch {
            transport.state.collect { transportState ->
                mutableState.value = mutableState.value.copy(connected = transportState.connected, status = transportState.message)
                log("usb", if (transportState.connected) "connected" else "state", transportState.message)
            }
        }
        jobs += scope.launch {
            transport.droppedChunks.collect { dropped ->
                mutableState.value = mutableState.value.copy(droppedChunks = dropped)
                if (dropped > 0) log("serial", "dropped_chunks", "count=$dropped")
            }
        }
        jobs += scope.launch {
            transport.incoming.collect { bytes ->
                val decodedFrames = decoder.feed(bytes)
                val frames = decodedFrames.filter { frame ->
                    val tracker = if (frame.type == MicrocontrollerProtocol.HEARTBEAT) heartbeatSequence else responseSequence
                    val accepted = tracker.accept(frame.sequence)
                    if (!accepted) rejectedSequenceCount++
                    accepted
                }
                val current = mutableState.value
                var next = current.copy(
                    rxBytes = current.rxBytes + bytes.size,
                    validFrames = current.validFrames + frames.size,
                    invalidFrames = decoder.invalidFrameCount + rejectedSequenceCount,
                    overflowFrames = decoder.overflowCount,
                    terminal = appendBounded(current.terminal, bytes.hexPreview())
                )
                frames.forEach { frame ->
                    log("serial", "rx_frame", "type=${frame.type} sequence=${frame.sequence} bytes=${frame.payload.size}")
                    next = when (frame.type) {
                        MicrocontrollerProtocol.CAPABILITIES -> next.copy(boardInfo = formatCapabilities(frame.payload))
                        MicrocontrollerProtocol.PONG -> next.copy(lastPing = "PONG seq " + frame.sequence + " " + frame.payload.size + " echoed bytes")
                        MicrocontrollerProtocol.HEARTBEAT -> {
                            val heartbeat = decodeHeartbeat(frame.payload)
                            if (heartbeat != null) {
                                log("mcu", "heartbeat_health", "uptime_ms=${heartbeat.uptimeMs} stations=${heartbeat.stationCount} free_heap_bytes=${heartbeat.freeHeapBytes} min_free_heap_bytes=${heartbeat.minimumFreeHeapBytes}")
                                next.copy(
                                    status = "Connected · heap ${heartbeat.freeHeapBytes / 1024} KiB free, ${heartbeat.minimumFreeHeapBytes / 1024} KiB minimum",
                                    freeHeapBytes = heartbeat.freeHeapBytes,
                                    minimumFreeHeapBytes = heartbeat.minimumFreeHeapBytes
                                )
                            } else {
                                next.copy(status = "Connected heartbeat " + frame.timestampMs + " ms")
                            }
                        }
                        MicrocontrollerProtocol.ERROR -> next.copy(status = "Board protocol error " + (frame.payload.firstOrNull()?.toInt()?.and(0xFF) ?: -1))
                        else -> next
                    }
                }
                val invalidDelta = next.invalidFrames - current.invalidFrames
                if (invalidDelta > 0) log("serial", "invalid_frames", "count=$invalidDelta")
                mutableState.value = next.copy(diagnosticEvents = mutableState.value.diagnosticEvents)
            }
        }
    }

    suspend fun refresh() {
        val devices = runCatching { transport.listDevices() }.getOrElse {
            mutableState.value = mutableState.value.copy(status = "USB scan failed: " + (it.message ?: it))
            log("usb", "scan_failed", it.javaClass.simpleName)
            emptyList()
        }
        val current = mutableState.value
        // A screen re-entry must not overwrite the live heartbeat/status of an active link.
        mutableState.value = current.copy(
            devices = devices,
            selectedDeviceId = current.selectedDeviceId?.takeIf { id -> devices.any { it.id == id } } ?: devices.firstOrNull()?.id,
            status = if (current.connected) current.status else if (devices.isEmpty()) "No supported CP210x device found" else "Found " + devices.size + " CP210x device(s)"
        )
        log("usb", "scan_complete", "supported_devices=${devices.size}")
    }

    suspend fun selectDevice(deviceId: String) {
        if (mutableState.value.devices.any { it.id == deviceId }) mutableState.value = mutableState.value.copy(selectedDeviceId = deviceId)
    }

    suspend fun connect(deviceId: String) {
        val device = mutableState.value.devices.firstOrNull { it.id == deviceId } ?: throw IllegalArgumentException("Select a detected CP210x device first")
        decoder.reset()
        responseSequence.reset()
        heartbeatSequence.reset()
        rejectedSequenceCount = 0
        sequence = 1
        mutableState.value = mutableState.value.copy(status = "Connecting to " + device.displayName)
        log("usb", "connect_requested", "vendor=${device.vendorId} product=${device.productId}")
        try {
            transport.connect(device)
            sendFrame(MicrocontrollerProtocol.HELLO)
        } catch (failure: Throwable) {
            mutableState.value = mutableState.value.copy(connected = false, status = "Connection failed: " + (failure.message ?: failure))
            log("usb", "connect_failed", failure.javaClass.simpleName)
            throw failure
        }
    }

    suspend fun disconnect() {
        transport.disconnect()
        mutableState.value = mutableState.value.copy(connected = false, status = "Disconnected", boardInfo = "No board handshake yet")
        log("usb", "disconnected")
    }

    suspend fun sendPing() { sendFrame(MicrocontrollerProtocol.PING, "HORIZON_PING".encodeToByteArray()) }

    suspend fun exportDiagnostics(output: OutputStream) {
        withContext(Dispatchers.IO) { diagnosticsRecorder?.exportZip(output) ?: output.close() }
    }

    private suspend fun sendFrame(type: Int, payload: ByteArray = byteArrayOf()) {
        val currentSequence = sequence
        sequence = if (sequence == 0xFFFF) 1 else sequence + 1
        val bytes = MicrocontrollerProtocol.encode(MicrocontrollerFrame(type = type, sequence = currentSequence, timestampMs = timestampProvider() and 0xFFFF_FFFFL, payload = payload))
        transport.write(bytes)
        mutableState.value = mutableState.value.copy(txBytes = mutableState.value.txBytes + bytes.size)
        log("serial", "tx_frame", "type=$type bytes=${payload.size}")
    }

    private suspend fun log(category: String, event: String, details: String = "") {
        val recorder = diagnosticsRecorder ?: return
        withContext(Dispatchers.IO) { recorder.record(category, event, details) }
        mutableState.value = mutableState.value.copy(diagnosticEvents = recorder.eventCount())
    }

    private fun formatCapabilities(payload: ByteArray): String {
        if (payload.size < 17) return "ESP32 capabilities frame malformed (" + payload.size + " bytes)"
        val protocol = payload[0].toInt() and 0xFF
        val major = payload[1].toInt() and 0xFF
        val minor = payload[2].toInt() and 0xFF
        val revision = payload[3].toInt() and 0xFF
        val cpu = MicrocontrollerProtocol.readU16(payload, 4)
        val flash = MicrocontrollerProtocol.readU32(payload, 6)
        val ap = payload[10].toInt() != 0
        val ip = (11..14).joinToString(".") { payload[it].toInt().and(0xFF).toString() }
        val maxPayload = payload[15].toInt() and 0xFF
        val stations = payload[16].toInt() and 0xFF
        val apLabel = if (ap) "ON (" + ip + ", " + stations + " client(s))" else "OFF"
        return "ESP32 fw " + major + "." + minor + " rev " + revision + " " + cpu + " MHz " + (flash / (1024 * 1024)) +
            " MiB flash protocol " + protocol + " AP " + apLabel + " max payload " + maxPayload + " B"
    }

    private fun decodeHeartbeat(payload: ByteArray): HeartbeatHealth? {
        if (payload.size < 13) return null // Accept legacy 5-byte heartbeats without health metrics.
        val uptimeMs = MicrocontrollerProtocol.readU32(payload, 0)
        val stations = payload[4].toInt() and 0xFF
        val freeHeap = MicrocontrollerProtocol.readU32(payload, 5)
        val minimumFreeHeap = MicrocontrollerProtocol.readU32(payload, 9)
        if (minimumFreeHeap > freeHeap) return null
        return HeartbeatHealth(uptimeMs, stations, freeHeap, minimumFreeHeap)
    }

    private data class HeartbeatHealth(
        val uptimeMs: Long,
        val stationCount: Int,
        val freeHeapBytes: Long,
        val minimumFreeHeapBytes: Long
    )

    override fun close() {
        jobs.forEach(Job::cancel)
        transport.close()
    }

    private fun appendBounded(existing: String, line: String): String = (if (existing.isEmpty()) line else existing + "\n" + line).takeLast(MAX_TERMINAL_CHARS)

    companion object { private const val MAX_TERMINAL_CHARS = 6000 }
}
