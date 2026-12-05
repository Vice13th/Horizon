package horizon.observatory.acquisition.microcontroller

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class MicrocontrollerDevice(
    val id: String,
    val displayName: String,
    val vendorId: Int,
    val productId: Int
)

data class MicrocontrollerTransportState(
    val connected: Boolean = false,
    val message: String = "Disconnected"
)

interface MicrocontrollerTransport {
    val state: StateFlow<MicrocontrollerTransportState>
    val droppedChunks: StateFlow<Long>
    val incoming: Flow<ByteArray>

    suspend fun listDevices(): List<MicrocontrollerDevice>
    suspend fun connect(device: MicrocontrollerDevice)
    suspend fun write(data: ByteArray)
    suspend fun disconnect()
    fun close()
}
