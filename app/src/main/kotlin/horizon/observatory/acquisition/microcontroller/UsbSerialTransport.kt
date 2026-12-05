package horizon.observatory.acquisition.microcontroller

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.Cp21xxSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

class UsbSerialTransport(context: Context) : MicrocontrollerTransport {
    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState = MutableStateFlow(MicrocontrollerTransportState())
    private val mutableDroppedChunks = MutableStateFlow(0L)
    private val mutableIncoming = Channel<ByteArray>(
        capacity = INCOMING_QUEUE_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
        onUndeliveredElement = { mutableDroppedChunks.value = mutableDroppedChunks.value + 1 }
    )
    private val writeMutex = Mutex()

    override val state = mutableState.asStateFlow()
    override val droppedChunks = mutableDroppedChunks.asStateFlow()
    override val incoming = mutableIncoming.receiveAsFlow()

    @Volatile private var serialPort: UsbSerialPort? = null
    @Volatile private var readerJob: Job? = null

    override suspend fun listDevices(): List<MicrocontrollerDevice> = withContext(Dispatchers.IO) {
        usbManager.deviceList.values
            .filter { it.vendorId == SILABS_VENDOR_ID && it.productId == CP2102_PRODUCT_ID }
            .map { device ->
                MicrocontrollerDevice(
                    id = device.deviceName,
                    displayName = listOfNotNull(device.manufacturerName, device.productName)
                        .distinct()
                        .joinToString(" ")
                        .ifBlank { "Silicon Labs CP210x" },
                    vendorId = device.vendorId,
                    productId = device.productId
                )
            }
            .sortedBy { it.id }
    }

    override suspend fun connect(device: MicrocontrollerDevice) = withContext(Dispatchers.IO) {
        disconnectInternal()
        mutableState.value = MicrocontrollerTransportState(message = "Checking USB permission")
        val usbDevice = usbManager.deviceList[device.id]
            ?: throw IOException("USB device is no longer attached")
        requireSupportedDevice(usbDevice)

        if (!usbManager.hasPermission(usbDevice)) {
            mutableState.value = MicrocontrollerTransportState(message = "Waiting for Android USB permission")
            val granted = requestPermission(usbDevice)
            if (!granted) throw SecurityException("Android USB permission was denied")
        }

        mutableState.value = MicrocontrollerTransportState(message = "Opening CP210x serial port")
        val driver = UsbSerialProber.getDefaultProber().probeDevice(usbDevice)
        if (driver !is Cp21xxSerialDriver) {
            throw IOException("Attached USB device did not resolve to a CP21xx driver")
        }
        val connection = usbManager.openDevice(usbDevice)
            ?: throw IOException("Android could not open the USB device")

        val port = driver.ports.firstOrNull()
            ?: run {
                connection.close()
                throw IOException("CP210x driver exposed no serial ports")
            }

        try {
            port.open(connection)
            port.setParameters(BAUD_RATE, DATA_BITS, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            serialPort = port
            mutableState.value = MicrocontrollerTransportState(connected = true, message = "Connected · 115200 8N1")
            readerJob = launchReader(port)
        } catch (failure: Throwable) {
            runCatching { port.close() }
            serialPort = null
            mutableState.value = MicrocontrollerTransportState(message = "Open failed: " + (failure.message ?: failure))
            throw failure
        }
    }

    override suspend fun write(data: ByteArray) {
        require(data.isNotEmpty()) { "Serial write cannot be empty" }
        require(data.size <= MAX_WRITE_BYTES) { "Serial write exceeds bounded transfer size" }
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                val port = serialPort ?: throw IOException("Serial port is not connected")
                try {
                    port.write(data, WRITE_TIMEOUT_MS)
                } catch (failure: IOException) {
                    mutableState.value = MicrocontrollerTransportState(message = "Serial write failed: " + failure.message)
                    throw failure
                }
            }
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        disconnectInternal()
    }

    override fun close() {
        scope.cancel()
        val port = serialPort
        serialPort = null
        if (port != null) runCatching { port.close() }
        mutableIncoming.close()
        mutableState.value = MicrocontrollerTransportState(message = "Disconnected")
    }

    private suspend fun disconnectInternal() {
        val port = serialPort
        serialPort = null
        val job = readerJob
        readerJob = null
        job?.cancel()
        if (port != null) runCatching { port.close() }
        job?.cancelAndJoin()
        while (mutableIncoming.tryReceive().isSuccess) {
            mutableDroppedChunks.value = mutableDroppedChunks.value + 1
        }
        mutableState.value = MicrocontrollerTransportState(message = "Disconnected")
    }

    private fun launchReader(port: UsbSerialPort): Job = scope.launch {
        val buffer = ByteArray(READ_BUFFER_BYTES)
        try {
            while (coroutineContext.isActive) {
                val count = port.read(buffer, READ_TIMEOUT_MS)
                if (count > 0) {
                    val result = mutableIncoming.trySend(buffer.copyOf(count))
                    if (result.isFailure && serialPort === port) {
                        mutableState.value = MicrocontrollerTransportState(message = "USB receive queue is closed")
                        break
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            if (serialPort === port) {
                mutableState.value = MicrocontrollerTransportState(message = "USB serial read failed: " + (failure.message ?: failure))
                serialPort = null
                runCatching { port.close() }
            }
        }
    }

    private suspend fun requestPermission(device: UsbDevice): Boolean = withTimeout(PERMISSION_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            val action = appContext.packageName + ".USB_PERMISSION"
            val registered = AtomicBoolean(false)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != action || !continuation.isActive) return
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    unregisterPermissionReceiver(this, registered)
                    continuation.resume(granted)
                }
            }
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(action),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            registered.set(true)
            continuation.invokeOnCancellation {
                unregisterPermissionReceiver(receiver, registered)
            }

            val permissionIntent = PendingIntent.getBroadcast(
                appContext,
                device.deviceId,
                Intent(action).setPackage(appContext.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            usbManager.requestPermission(device, permissionIntent)
        }
    }

    private fun unregisterPermissionReceiver(receiver: BroadcastReceiver, registered: AtomicBoolean) {
        if (registered.compareAndSet(true, false)) {
            runCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    private fun requireSupportedDevice(device: UsbDevice) {
        require(device.vendorId == SILABS_VENDOR_ID && device.productId == CP2102_PRODUCT_ID) {
            "Only the verified Silicon Labs CP210x VID 10C4 / PID EA60 is supported"
        }
    }

    companion object {
        const val SILABS_VENDOR_ID = 0x10C4
        const val CP2102_PRODUCT_ID = 0xEA60
        const val BAUD_RATE = 115200
        private const val DATA_BITS = 8
        private const val READ_BUFFER_BYTES = 256
        private const val READ_TIMEOUT_MS = 250
        private const val WRITE_TIMEOUT_MS = 1000
        private const val PERMISSION_TIMEOUT_MS = 60_000L
        private const val INCOMING_QUEUE_CAPACITY = 64
        private const val MAX_WRITE_BYTES = MicrocontrollerProtocol.MAX_ENCODED_BYTES
    }
}
