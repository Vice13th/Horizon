package horizon.observatory.acquisition.microcontroller

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MicrocontrollerProtocolTest {

    @Test
    fun crc16CcittFalseMatchesStandardKnownAnswer() {
        assertEquals(0x29B1, MicrocontrollerProtocol.crc16CcittFalse("123456789".encodeToByteArray()))
    }

    @Test
    fun matchesFirmwareSharedGoldenVector() {
        val frame = MicrocontrollerFrame(
            type = MicrocontrollerProtocol.PING,
            sequence = 0x1234,
            timestampMs = 0x78563412,
            payload = byteArrayOf(0x41, 0x00, 0x42)
        )
        val expected = byteArrayOf(
            0x03, 0x01, 0x04, 0x04, 0x34, 0x12, 0x03, 0x06,
            0x12, 0x34, 0x56, 0x78, 0x41, 0x04, 0x42, 0x51,
            0x3D, 0x00
        )
        assertArrayEquals(expected, MicrocontrollerProtocol.encode(frame))
    }

    @Test
    fun frameRoundTripsBinaryPayloadAndLittleEndianFields() {
        val frame = MicrocontrollerFrame(
            type = MicrocontrollerProtocol.PING,
            sequence = 0x1234,
            timestampMs = 0x78563412,
            payload = byteArrayOf(0x41, 0x00, 0x42, 0x7E, 0x00)
        )
        val encoded = MicrocontrollerProtocol.encode(frame)
        assertEquals(0, encoded.last().toInt())
        val decoded = MicrocontrollerProtocol.decode(encoded.copyOf(encoded.size - 1))
        assertNotNull(decoded)
        assertEquals(frame.version, decoded!!.version)
        assertEquals(frame.type, decoded.type)
        assertEquals(frame.sequence, decoded.sequence)
        assertEquals(frame.timestampMs, decoded.timestampMs)
        assertArrayEquals(frame.payload, decoded.payload)
    }

    @Test
    fun streamDecoderHandlesSplitFramesConcatenationAndNoise() {
        val first = MicrocontrollerProtocol.encode(
            MicrocontrollerFrame(type = MicrocontrollerProtocol.PING, sequence = 10, timestampMs = 1)
        )
        val second = MicrocontrollerProtocol.encode(
            MicrocontrollerFrame(type = MicrocontrollerProtocol.HELLO, sequence = 11, timestampMs = 2)
        )
        val decoder = MicrocontrollerFrameDecoder()
        assertTrue(decoder.feed(byteArrayOf(0x55, 0x66, 0)).isEmpty())
        assertTrue(decoder.feed(first.copyOfRange(0, 3)).isEmpty())
        val firstFrames = decoder.feed(first.copyOfRange(3, first.size))
        assertEquals(1, firstFrames.size)
        assertEquals(10, firstFrames.single().sequence)
        val secondFrames = decoder.feed(second)
        assertEquals(1, secondFrames.size)
        assertEquals(11, secondFrames.single().sequence)
        assertEquals(1, decoder.invalidFrameCount)
    }

    @Test
    fun rejectsCrcCorruptionAndMalformedCobs() {
        val encoded = MicrocontrollerProtocol.encode(
            MicrocontrollerFrame(type = MicrocontrollerProtocol.PING, sequence = 1, timestampMs = 1)
        ).dropLast(1).toByteArray()
        val raw = MicrocontrollerProtocol.cobsDecode(encoded)!!
        raw[raw.lastIndex] = (raw.last().toInt() xor 0x01).toByte()
        assertNull(MicrocontrollerProtocol.decode(MicrocontrollerProtocol.cobsEncode(raw)))
        assertNull(MicrocontrollerProtocol.decode(byteArrayOf(5, 1)))
    }

    @Test
    fun rejectsUnsupportedVersionTypeAndOversizedPayload() {
        assertTrue(
            runCatching {
                MicrocontrollerProtocol.encode(
                    MicrocontrollerFrame(version = 2, type = MicrocontrollerProtocol.PING, sequence = 1, timestampMs = 0)
                )
            }.isFailure
        )
        assertTrue(
            runCatching {
                MicrocontrollerProtocol.encode(
                    MicrocontrollerFrame(type = 0xFE, sequence = 1, timestampMs = 0)
                )
            }.isFailure
        )
        assertTrue(
            runCatching {
                MicrocontrollerProtocol.encode(
                    MicrocontrollerFrame(
                        type = MicrocontrollerProtocol.PING,
                        sequence = 1,
                        timestampMs = 0,
                        payload = ByteArray(MicrocontrollerProtocol.MAX_PAYLOAD_BYTES + 1)
                    )
                )
            }.isFailure
        )
    }

    @Test
    fun sequenceTrackerRejectsDuplicatesAndOldFramesAcrossWrap() {
        val tracker = MicrocontrollerSequenceTracker()
        assertTrue(tracker.accept(0xFFFE))
        assertTrue(tracker.accept(0xFFFF))
        assertTrue(tracker.accept(0))
        assertFalse(tracker.accept(0))
        assertFalse(tracker.accept(0xFFFF))
        assertTrue(tracker.accept(1))
    }

    @Test
    fun streamDecoderDropsOversizedRunUntilDelimiterAndRecovers() {
        val decoder = MicrocontrollerFrameDecoder()
        val oversized = ByteArray(MicrocontrollerProtocol.MAX_ENCODED_BYTES + 20) { 0x7F }
        assertTrue(decoder.feed(oversized).isEmpty())
        assertEquals(1, decoder.overflowCount)
        val valid = MicrocontrollerProtocol.encode(
            MicrocontrollerFrame(type = MicrocontrollerProtocol.HELLO, sequence = 7, timestampMs = 9)
        )
        decoder.feed(byteArrayOf(0))
        assertEquals(1, decoder.feed(valid).size)
    }
}
