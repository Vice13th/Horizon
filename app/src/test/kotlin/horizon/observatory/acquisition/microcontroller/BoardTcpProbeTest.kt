package horizon.observatory.acquisition.microcontroller

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class BoardTcpProbeTest {
    private val caps = ByteArray(17).apply {
        this[0] = 1
        this[1] = 1
        this[2] = 2
        this[10] = 1
        this[15] = 128.toByte()
    }

    private fun Socket.receive(): MicrocontrollerFrame {
        val decoder = MicrocontrollerFrameDecoder()
        repeat(MicrocontrollerProtocol.MAX_ENCODED_BYTES) {
            val b = getInputStream().read()
            check(b >= 0)
            decoder.feed(byteArrayOf(b.toByte())).singleOrNull()?.let { return it }
        }
        error("Missing request")
    }

    private fun packet(type: Int, seq: Int, data: ByteArray) =
        MicrocontrollerProtocol.encode(MicrocontrollerFrame(type = type, sequence = seq, timestampMs = 0, payload = data))

    private fun session(cancel: Boolean = false, handler: Socket.() -> Unit): Result<BoardTcpProbe.Result> = runBlocking {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 4000
            val socket = Socket()
            val probe = BoardTcpProbe({ socket }, server.localSocketAddress as InetSocketAddress)
            val hello = CompletableDeferred<Unit>()
            val peer = async(Dispatchers.IO) {
                server.accept().use {
                    it.soTimeout = 3000
                    val first = it.receive()
                    assertEquals(MicrocontrollerProtocol.HELLO, first.type)
                    assertEquals(1, first.sequence)
                    hello.complete(Unit)
                    it.handler()
                }
            }
            val client = async { runCatching { probe.check() } }
            if (cancel) {
                withTimeout(3000) { hello.await() }
                client.cancelAndJoin()
            }
            peer.await()
            val result = runCatching { client.await().getOrThrow() }
            assertTrue(socket.isClosed)
            result
        }
    }

    @Test fun fragmentedCapabilitiesAndInterleavedHeartbeat() {
        val result = session {
            val bytes = packet(MicrocontrollerProtocol.CAPABILITIES, 1, caps)
            getOutputStream().write(bytes, 0, 5)
            getOutputStream().write(bytes, 5, bytes.size - 5)
            val ping = receive()
            assertEquals(MicrocontrollerProtocol.PING, ping.type)
            assertEquals(2, ping.sequence)
            assertEquals(16, ping.payload.size)
            getOutputStream().write(packet(MicrocontrollerProtocol.HEARTBEAT, 8, ByteArray(13)) +
                packet(MicrocontrollerProtocol.PONG, 2, ping.payload))
        }.getOrThrow()
        assertEquals(1, result.major)
        assertEquals(2, result.minor)
        assertTrue(result.pingNanos >= 0)
    }

    @Test fun invalidCapabilitiesStopBeforePing() {
        for (invalid in listOf(caps.copyOf(16), caps.copyOf().apply { this[0] = 2 }, caps.copyOf().apply { this[15] = 0 })) {
            val result = session {
                getOutputStream().write(packet(MicrocontrollerProtocol.CAPABILITIES, 1, invalid))
                assertEquals(-1, getInputStream().read())
            }
            assertTrue(result.exceptionOrNull() is IOException)
        }
    }

    @Test fun staleSequenceRejected() {
        val result = session { getOutputStream().write(packet(MicrocontrollerProtocol.CAPABILITIES, 8, caps)) }
        assertTrue(result.exceptionOrNull() is IOException)
    }

    @Test fun badEchoRejected() {
        val result = session {
            getOutputStream().write(packet(MicrocontrollerProtocol.CAPABILITIES, 1, caps))
            receive()
            getOutputStream().write(packet(MicrocontrollerProtocol.PONG, 2, byteArrayOf(1)))
        }
        assertTrue(result.exceptionOrNull() is IOException)
    }

    @Test fun cancellationClosesBlockedRead() {
        session(cancel = true) { assertEquals(-1, getInputStream().read()) }
    }

    @Test fun silentEofRejected() {
        assertTrue(session {}.exceptionOrNull() is IOException)
    }

    @Test fun delimiterFloodBounded() {
        val result = session {
            getOutputStream().write(ByteArray(4 * MicrocontrollerProtocol.MAX_ENCODED_BYTES))
            assertEquals(-1, getInputStream().read())
        }
        assertTrue(result.exceptionOrNull() is IOException)
    }
}
