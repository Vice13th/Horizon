@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")

package horizon.observatory.acquisition.microcontroller

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.util.UUID

private val uartService = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
private val uartRx = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
private val uartTx = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
private val clientConfig = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/** Foreground diagnostics only. The caller owns runtime grants and cancels on screen exit.
 * Advertisement matching and frame CRC do not authenticate a peer. Only read-only queries
 * are eligible for a retry, never state-changing commands.
 */
internal suspend fun boardBleExchange(context: Context, payload: ByteArray): ByteArray = withContext(Dispatchers.IO) {
    val request = payload.copyOf()
    require(request.contentEquals("TRN1".encodeToByteArray()) ||
        ((request.size == 4 || request.size == 6) && request.copyOf(4).contentEquals("HNN8".encodeToByteArray())))
    val app = context.applicationContext
    for (attempt in 1..2) {
        try {
            return@withContext withTimeoutOrNull(15_000L) {
                val device = scanForBoard(app)
                BoardGatt().exchange(app, device, request)
            } ?: throw SocketTimeoutException("BLE handshake or reply timed out")
        } catch (e: IOException) {
            if (attempt == 2 || e is ProtocolException) throw e
            delay(650)
        }
    }
    error("Unreachable")
}

@SuppressLint("MissingPermission")
private suspend fun scanForBoard(context: Context): BluetoothDevice {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        ?: throw UnsupportedOperationException("Bluetooth unavailable")
    val scanner = adapter.bluetoothLeScanner ?: throw IllegalStateException("Enable Bluetooth")
    val found = CompletableDeferred<BluetoothDevice>()
    val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName
            if (result.isConnectable && (name == null || name == "Horizon-HMNE")) found.complete(result.device)
        }
        override fun onScanFailed(errorCode: Int) {
            found.completeExceptionally(IOException("BLE scan failed ($errorCode)"))
        }
    }
    val filters = listOf(
        ScanFilter.Builder().setServiceUuid(ParcelUuid(uartService)).build(),
        ScanFilter.Builder().setDeviceName("Horizon-HMNE").build()
    )
    val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
    try {
        scanner.startScan(filters, settings, callback)
        return found.await()
    } finally {
        runCatching { scanner.stopScan(callback) }
        found.cancel()
    }
}

private enum class BoardGattStep { CONNECT, DISCOVER, SUBSCRIBE, WRITE }

@SuppressLint("MissingPermission")
private class BoardGatt : BluetoothGattCallback() {
    // Notifications may arrive before Android delivers the final write callback.
    private val steps = Channel<BoardGattStep>(4)
    private val chunks = Channel<ByteArray>(24)

    private fun fail(reason: String) {
        val cause = IOException(reason)
        steps.close(cause)
        chunks.close(cause)
    }

    private fun completed(step: BoardGattStep, status: Int) {
        if (status != BluetoothGatt.GATT_SUCCESS) fail("BLE $step failed ($status)")
        else if (!steps.trySend(step).isSuccess) fail("BLE callback queue full")
    }

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
            fail("BLE disconnected ($status)")
        } else if (newState == BluetoothProfile.STATE_CONNECTED) completed(BoardGattStep.CONNECT, status)
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) =
        completed(BoardGattStep.DISCOVER, status)

    override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
        if (descriptor.uuid == clientConfig && descriptor.characteristic.uuid == uartTx) {
            completed(BoardGattStep.SUBSCRIBE, status)
        }
    }

    override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
        if (characteristic.uuid == uartRx) completed(BoardGattStep.WRITE, status)
    }

    override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        if (Build.VERSION.SDK_INT < 33) notifyBytes(characteristic, characteristic.value)
    }

    override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        notifyBytes(characteristic, value)
    }

    private fun notifyBytes(characteristic: BluetoothGattCharacteristic, value: ByteArray?) {
        if (characteristic.uuid != uartTx) return
        if (value == null || value.size !in 1..20 || !chunks.trySend(value.copyOf()).isSuccess) {
            fail("BLE notification size or queue limit")
        }
    }

    private suspend fun await(step: BoardGattStep, started: Boolean) {
        if (!started) throw IOException("BLE $step did not start")
        if (steps.receive() != step) throw ProtocolException("Unexpected BLE callback")
    }

    suspend fun exchange(context: Context, device: BluetoothDevice, request: ByteArray): ByteArray {
        val gatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)
            ?: throw IOException("Could not start BLE connection")
        try {
            await(BoardGattStep.CONNECT, true)
            await(BoardGattStep.DISCOVER, gatt.discoverServices())
            val service = gatt.getService(uartService) ?: throw ProtocolException("UART service missing")
            val rx = service.getCharacteristic(uartRx) ?: throw ProtocolException("UART RX missing")
            val tx = service.getCharacteristic(uartTx) ?: throw ProtocolException("UART TX missing")
            val ccc = tx.getDescriptor(clientConfig) ?: throw ProtocolException("UART notification descriptor missing")
            if (!gatt.setCharacteristicNotification(tx, true)) throw IOException("BLE notifications unavailable")
            val enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            val subscribed = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeDescriptor(ccc, enable) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                ccc.setValue(enable)
                gatt.writeDescriptor(ccc)
            }
            await(BoardGattStep.SUBSCRIBE, subscribed)
            val caps = transact(gatt, rx, 1, MicrocontrollerProtocol.HELLO, byteArrayOf(), MicrocontrollerProtocol.CAPABILITIES)
            if (caps.size != 17 || caps[0].toInt() != MicrocontrollerProtocol.VERSION ||
                (caps[15].toInt() and 255) != MicrocontrollerProtocol.MAX_PAYLOAD_BYTES
            ) throw ProtocolException("Incompatible BLE capabilities")
            val reply = transact(gatt, rx, 2, MicrocontrollerProtocol.COMMAND, request, MicrocontrollerProtocol.ACK)
            val expected = when {
                request.size == 6 -> 11
                request[0] == 'T'.code.toByte() -> 40
                else -> 9
            }
            if (reply.size != expected || !reply.copyOf(request.size).contentEquals(request)) {
                throw ProtocolException("Mismatched BLE acknowledgement")
            }
            return reply
        } finally {
            steps.cancel()
            chunks.cancel()
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    private suspend fun transact(
        gatt: BluetoothGatt, rx: BluetoothGattCharacteristic, seq: Int, type: Int, payload: ByteArray, expected: Int
    ): ByteArray {
        val encoded = MicrocontrollerProtocol.encode(MicrocontrollerFrame(
            type = type, sequence = seq, timestampMs = android.os.SystemClock.elapsedRealtime() and 0xFFFF_FFFFL,
            payload = payload
        ))
        val mode = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        for (start in encoded.indices step 20) {
            val chunk = encoded.copyOfRange(start, minOf(start + 20, encoded.size))
            val started = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(rx, chunk, mode) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                rx.writeType = mode
                rx.setValue(chunk)
                gatt.writeCharacteristic(rx)
            }
            await(BoardGattStep.WRITE, started)
        }
        val decoder = MicrocontrollerFrameDecoder()
        repeat(24) {
            val frames = decoder.feed(chunks.receive())
            if (decoder.invalidFrameCount != 0L || decoder.overflowCount != 0L) {
                throw ProtocolException("Malformed BLE response")
            }
            for (frame in frames) {
                if (frame.type == MicrocontrollerProtocol.HEARTBEAT) continue
                if (frame.sequence != seq || frame.type != expected || frame.flags != 0) {
                    throw ProtocolException("Unexpected BLE reply type ${frame.type}, sequence ${frame.sequence}")
                }
                return frame.payload
            }
        }
        throw ProtocolException("BLE reply exceeded notification budget")
    }
}
