package horizon.observatory.acquisition.microcontroller

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.resume

/** One diagnostic exchange on the caller's selected AP. This does not authenticate the board.
 * Cancel the invoking job on NetworkCallback.onLost. No process-wide or default route is used.
 */
internal class BoardTcpProbe internal constructor(
    private val openSocket: () -> Socket,
    private val endpoint: InetSocketAddress,
    private val timeoutMs: Int = 5000
) {
    constructor(network: Network) : this(
        { network.socketFactory.createSocket() },
        InetSocketAddress(InetAddress.getByAddress(byteArrayOf(-64, -88, 4, 1)), 3333)
    )

    init { require(timeoutMs in 1..30000) }

    data class Result(val major: Int, val minor: Int, val pingNanos: Long, val response: ByteArray? = null)

    suspend fun check(): Result = runProbe(null)

    suspend fun readBoard(payload: ByteArray): ByteArray {
        val query = payload.copyOf()
        require(query.contentEquals("TRN1".encodeToByteArray()) ||
            (query.size == 6 && query.copyOfRange(0, 4).contentEquals("HNN8".encodeToByteArray())))
        return checkNotNull(runProbe(query).response)
    }

    private suspend fun runProbe(query: ByteArray?): Result = withTimeout(timeoutMs.toLong()) {
        withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val socket = openSocket()
                continuation.invokeOnCancellation { runCatching { socket.close() } }
                try {
                    continuation.resume(socket.use { exchange(it, query) })
                } catch (failure: Exception) {
                    continuation.resumeWithException(failure)
                }
            }
        }
    }

    private fun exchange(socket: Socket, query: ByteArray?): Result {
        socket.connect(endpoint, timeoutMs)
        socket.soTimeout = timeoutMs
        socket.tcpNoDelay = true
        val input = socket.getInputStream().buffered(512)
        val output = socket.getOutputStream()
        val decoder = MicrocontrollerFrameDecoder()

        fun request(type: Int, seq: Int, response: Int, payload: ByteArray = byteArrayOf()): ByteArray {
            val frame = MicrocontrollerFrame(
                type = type, sequence = seq, timestampMs = (System.nanoTime() / 1_000_000) and 0xFFFF_FFFFL,
                payload = payload
            )
            output.write(MicrocontrollerProtocol.encode(frame))
            output.flush()
            // Bound noise and heartbeat traffic even when a peer never sends the expected reply.
            repeat(4 * MicrocontrollerProtocol.MAX_ENCODED_BYTES) {
                val next = input.read()
                if (next < 0) throw EOFException("Board disconnected during handshake")
                val reply = decoder.feed(byteArrayOf(next.toByte())).singleOrNull()
                if (decoder.invalidFrameCount != 0L || decoder.overflowCount != 0L) {
                    throw IOException("Malformed board response")
                }
                if (reply == null || reply.type == MicrocontrollerProtocol.HEARTBEAT) return@repeat
                if (reply.sequence != seq || reply.type != response || reply.flags != 0) {
                    throw IOException("Unexpected board response")
                }
                return reply.payload
            }
            throw IOException("Board response exceeded byte budget")
        }

        val caps = request(MicrocontrollerProtocol.HELLO, 1, MicrocontrollerProtocol.CAPABILITIES)
        if (caps.size != 17 || caps[0].toInt() != MicrocontrollerProtocol.VERSION ||
            caps[10].toInt() != 1 || (caps[15].toInt() and 255) != MicrocontrollerProtocol.MAX_PAYLOAD_BYTES
        ) throw IOException("Incompatible board capabilities")

        val challenge = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val start = System.nanoTime()
        val echo = request(MicrocontrollerProtocol.PING, 2, MicrocontrollerProtocol.PONG, challenge)
        val elapsed = System.nanoTime() - start
        if (!challenge.contentEquals(echo)) throw IOException("Mismatched PONG")
        val reply = query?.let {
            if (caps[1].toInt() != 1 || caps[2].toInt() != 3) throw IOException("Requires firmware 1.3")
            request(MicrocontrollerProtocol.COMMAND, 3, MicrocontrollerProtocol.ACK, it)
        }
        return Result(caps[1].toInt() and 255, caps[2].toInt() and 255, elapsed, reply)
    }
}
