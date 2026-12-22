package horizon.observatory.ui.fusion

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardDiagnosticsPanelTest {
    private fun status(): ByteArray = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN)
        .put("TRN1".encodeToByteArray()).put(byteArrayOf(1,20,19,4)).putInt(2048)
        .putFloat(0.65f).putFloat(0.04f).putInt(100).putInt(20000)
        .putInt(16000).putInt(512).putInt(-1).array()

    @Test fun trainingUsesLittleEndianAndUnsignedCounters() {
        val text = trainingSnapshot(status())
        listOf("Finished", "20/20", "19 passed", "2048", "0.04", "4294967295").forEach {
            assertTrue(text.contains(it))
        }
    }

    @Test fun rejectInvalidStatus() {
        for (invalid in listOf(status().copyOf(39), status().apply { this[0] = 0 },
                status().apply { this[5] = 21 }, status().apply { this[4] = 3 },
                status().apply { ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).putFloat(16, Float.NaN) })) {
            assertTrue(runCatching { trainingSnapshot(invalid) }.isFailure)
        }
    }

    @Test fun xorChecksEchoSignAndDecision() {
        val q = "HNN8".encodeToByteArray() + byteArrayOf(0,127)
        val reply = q + byteArrayOf(1,2,0,0,1)
        assertTrue(xorSnapshot(q, reply).contains("Logit: 513"))
        assertTrue(runCatching { xorSnapshot(q, reply.copyOf(10)) }.isFailure)
        assertTrue(runCatching { xorSnapshot(q, reply.clone().apply { this[5] = 0 }) }.isFailure)
        assertTrue(runCatching { xorSnapshot(q, reply.clone().apply { this[10] = 0 }) }.isFailure)
    }
}
