package horizon.observatory.acquisition.microcontroller

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicrocontrollerControllerTest {

    @Test
    fun refreshSelectsOnlyTransportEnumeratedDevices() = runBlocking {
        val transport = FakeTransport()
        val controller = MicrocontrollerController(
            transport = transport,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            timestampProvider = { 0L }
        )
        controller.refresh()
        assertEquals(1, controller.state.value.devices.size)
        assertEquals("cp210x-1", controller.state.value.selectedDeviceId)
        controller.close()
    }

    @Test
    fun connectSendsHelloAndPingUsesVersionedFrames() = runBlocking {
        val transport = FakeTransport()
        val controller = MicrocontrollerController(
            transport = transport,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            timestampProvider = { 0L }
        )
        controller.refresh()
        controller.connect("cp210x-1")
        controller.sendPing()

        assertTrue(controller.state.value.connected)
        assertEquals(2, transport.writes.size)
        val decoder = MicrocontrollerFrameDecoder()
        val frames = transport.writes.flatMap(decoder::feed)
        assertEquals(MicrocontrollerProtocol.HELLO, frames[0].type)
        assertEquals(MicrocontrollerProtocol.PING, frames[1].type)
        assertEquals("HORIZON_PING", frames[1].payload.decodeToString())
        assertEquals(transport.writes.sumOf { it.size }.toLong(), controller.state.value.txBytes)
        controller.close()
    }

    @Test
    fun pongAndCapabilitiesUpdateIndependentControllerState() = runBlocking {
        val transport = FakeTransport()
        val controller = MicrocontrollerController(
            transport = transport,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            timestampProvider = { 0L }
        )
        controller.refresh()
        controller.connect("cp210x-1")

        val capabilities = byteArrayOf(
            1, 1, 0, 3,
            0xF0.toByte(), 0x00,
            0x00, 0x00, 0x40, 0x00,
            0,
            0, 0, 0, 0,
            128.toByte(), 0
        )
        val capabilityFrame = MicrocontrollerProtocol.encode(
            MicrocontrollerFrame(
                type = MicrocontrollerProtocol.CAPABILITIES,
                sequence = 1,
                timestampMs = 1,
                payload = capabilities
            )
        )
        val pongFrame = MicrocontrollerProtocol.encode(
            MicrocontrollerFrame(
                type = MicrocontrollerProtocol.PONG,
                sequence = 2,
                timestampMs = 2,
                payload = "OK".encodeToByteArray()
            )
        )
        transport.incoming.emit(capabilityFrame + pongFrame + pongFrame)

        assertTrue(controller.state.value.boardInfo.contains("ESP32"))
        assertTrue(controller.state.value.lastPing.startsWith("PONG"))
        assertEquals(2, controller.state.value.validFrames)
        assertEquals(1, controller.state.value.invalidFrames)
        controller.close()
    }

    @Test
    fun extendedHeartbeatExposesHeapHealthAndLegacyHeartbeatRemainsAccepted() = runBlocking {
        val transport = FakeTransport()
        val controller = MicrocontrollerController(
            transport = transport,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            timestampProvider = { 0L }
        )
        controller.refresh()
        controller.connect("cp210x-1")

        fun heartbeat(sequence: Int, payload: ByteArray) = MicrocontrollerProtocol.encode(
            MicrocontrollerFrame(type = MicrocontrollerProtocol.HEARTBEAT, sequence = sequence, timestampMs = 10, payload = payload)
        )
        val extended = byteArrayOf(
            100, 0, 0, 0, 1,
            0x00, 0x10, 0, 0, // 4096 free bytes
            0x00, 0x08, 0, 0  // 2048 minimum bytes
        )
        transport.incoming.emit(heartbeat(1, extended))
        assertEquals(4096L, controller.state.value.freeHeapBytes)
        assertEquals(2048L, controller.state.value.minimumFreeHeapBytes)
        assertTrue(controller.state.value.status.contains("4 KiB free"))

        transport.incoming.emit(heartbeat(2, byteArrayOf(100, 0, 0, 0, 0)))
        assertEquals(4096L, controller.state.value.freeHeapBytes)
        controller.close()
    }

    @Test
    fun screenReentryRefreshPreservesAnExplicitLiveConnection() = runBlocking {
        val transport = FakeTransport()
        val controller = MicrocontrollerController(
            transport = transport,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            timestampProvider = { 0L }
        )
        controller.refresh()
        controller.connect("cp210x-1")
        val status = controller.state.value.status
        controller.refresh() // The screen can be disposed and recreated without closing this controller.
        assertTrue(controller.state.value.connected)
        assertEquals(status, controller.state.value.status)
        assertEquals(1, transport.writes.size) // No implicit second HELLO or reconnect.
        controller.sendPing()
        assertEquals(2, transport.writes.size)
        controller.disconnect()
        assertFalse(controller.state.value.connected)
        controller.close()
    }

    @Test
    fun disconnectClearsConnectedState() = runBlocking {
        val transport = FakeTransport()
        val controller = MicrocontrollerController(
            transport = transport,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            timestampProvider = { 0L }
        )
        controller.refresh()
        controller.connect("cp210x-1")
        controller.disconnect()
        assertFalse(controller.state.value.connected)
        assertEquals("Disconnected", controller.state.value.status)
        controller.close()
    }

    private class FakeTransport : MicrocontrollerTransport {
        override val state = MutableStateFlow(MicrocontrollerTransportState())
        override val droppedChunks = MutableStateFlow(0L)
        override val incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)
        val writes = mutableListOf<ByteArray>()

        override suspend fun listDevices() = listOf(
            MicrocontrollerDevice(
                id = "cp210x-1",
                displayName = "Silicon Labs CP210x",
                vendorId = UsbSerialTransport.SILABS_VENDOR_ID,
                productId = UsbSerialTransport.CP2102_PRODUCT_ID
            )
        )

        override suspend fun connect(device: MicrocontrollerDevice) {
            state.value = MicrocontrollerTransportState(connected = true, message = "Connected · 115200 8N1")
        }

        override suspend fun write(data: ByteArray) {
            writes += data.copyOf()
        }

        override suspend fun disconnect() {
            state.value = MicrocontrollerTransportState(message = "Disconnected")
        }

        override fun close() = Unit
    }
}
