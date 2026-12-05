package horizon.observatory.acquisition.microcontroller

import kotlin.math.min

data class MicrocontrollerFrame(
    val version: Int = MicrocontrollerProtocol.VERSION,
    val type: Int,
    val flags: Int = 0,
    val sequence: Int,
    val timestampMs: Long,
    val payload: ByteArray = byteArrayOf()
)

object MicrocontrollerProtocol {
    const val VERSION = 1
    const val MAX_PAYLOAD_BYTES = 128
    const val HEADER_BYTES = 11
    const val CRC_BYTES = 2
    const val MAX_DECODED_BYTES = HEADER_BYTES + MAX_PAYLOAD_BYTES + CRC_BYTES
    const val MAX_ENCODED_BYTES = MAX_DECODED_BYTES + 2

    const val HELLO = 1
    const val CAPABILITIES = 2
    const val HEARTBEAT = 3
    const val PING = 4
    const val PONG = 5
    const val COMMAND = 6
    const val ACK = 7
    const val TELEMETRY = 8
    const val ERROR = 9

    fun crc16CcittFalse(data: ByteArray, length: Int = data.size): Int {
        require(length in 0..data.size)
        var crc = 0xFFFF
        for (index in 0 until length) {
            crc = crc xor ((data[index].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc
    }

    fun encode(frame: MicrocontrollerFrame): ByteArray {
        require(frame.version == VERSION) { "Unsupported protocol version" }
        require(frame.type in HELLO..ERROR) { "Unsupported message type" }
        require(frame.sequence in 0..0xFFFF)
        require(frame.flags in 0..0xFF)
        require(frame.timestampMs in 0..0xFFFF_FFFFL)
        require(frame.payload.size <= MAX_PAYLOAD_BYTES) { "Payload exceeds protocol limit" }

        val raw = ByteArray(HEADER_BYTES + frame.payload.size + CRC_BYTES)
        raw[0] = frame.version.toByte()
        raw[1] = frame.type.toByte()
        raw[2] = frame.flags.toByte()
        putU16(raw, 3, frame.sequence)
        putU16(raw, 5, frame.payload.size)
        putU32(raw, 7, frame.timestampMs)
        frame.payload.copyInto(raw, HEADER_BYTES)
        putU16(raw, raw.size - CRC_BYTES, crc16CcittFalse(raw, raw.size - CRC_BYTES))
        return cobsEncode(raw) + byteArrayOf(0)
    }

    fun decode(encoded: ByteArray): MicrocontrollerFrame? {
        if (encoded.isEmpty() || encoded.size >= MAX_ENCODED_BYTES) return null
        val raw = cobsDecode(encoded) ?: return null
        if (raw.size < HEADER_BYTES + CRC_BYTES) return null
        val version = raw[0].toInt() and 0xFF
        val type = raw[1].toInt() and 0xFF
        if (version != VERSION || type !in HELLO..ERROR) return null
        val payloadLength = readU16(raw, 5)
        if (payloadLength > MAX_PAYLOAD_BYTES || raw.size != HEADER_BYTES + payloadLength + CRC_BYTES) return null
        val expectedCrc = readU16(raw, raw.size - CRC_BYTES)
        if (crc16CcittFalse(raw, raw.size - CRC_BYTES) != expectedCrc) return null
        return MicrocontrollerFrame(
            version = version,
            type = type,
            flags = raw[2].toInt() and 0xFF,
            sequence = readU16(raw, 3),
            timestampMs = readU32(raw, 7),
            payload = raw.copyOfRange(HEADER_BYTES, HEADER_BYTES + payloadLength)
        )
    }

    internal fun cobsEncode(input: ByteArray): ByteArray {
        val output = ByteArray(input.size + input.size / 254 + 2)
        var readIndex = 0
        var writeIndex = 1
        var codeIndex = 0
        var code = 1
        while (readIndex < input.size) {
            if (input[readIndex].toInt() == 0) {
                output[codeIndex] = code.toByte()
                code = 1
                codeIndex = writeIndex++
                readIndex++
            } else {
                output[writeIndex++] = input[readIndex++]
                code++
                if (code == 0xFF) {
                    output[codeIndex] = code.toByte()
                    code = 1
                    codeIndex = writeIndex++
                }
            }
        }
        output[codeIndex] = code.toByte()
        return output.copyOf(writeIndex)
    }

    internal fun cobsDecode(input: ByteArray): ByteArray? {
        if (input.isEmpty()) return null
        val output = ByteArray(MAX_DECODED_BYTES)
        var readIndex = 0
        var writeIndex = 0
        while (readIndex < input.size) {
            val code = input[readIndex++].toInt() and 0xFF
            if (code == 0) return null
            val copyLength = code - 1
            if (readIndex + copyLength > input.size || writeIndex + copyLength > output.size) return null
            input.copyInto(output, writeIndex, readIndex, readIndex + copyLength)
            readIndex += copyLength
            writeIndex += copyLength
            if (code != 0xFF && readIndex < input.size) {
                if (writeIndex >= output.size) return null
                output[writeIndex++] = 0
            }
        }
        return output.copyOf(writeIndex)
    }

    internal fun readU16(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

    internal fun readU32(data: ByteArray, offset: Int): Long =
        (data[offset].toLong() and 0xFF) or
            ((data[offset + 1].toLong() and 0xFF) shl 8) or
            ((data[offset + 2].toLong() and 0xFF) shl 16) or
            ((data[offset + 3].toLong() and 0xFF) shl 24)

    internal fun putU16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = value.toByte()
        data[offset + 1] = (value ushr 8).toByte()
    }

    internal fun putU32(data: ByteArray, offset: Int, value: Long) {
        data[offset] = value.toByte()
        data[offset + 1] = (value ushr 8).toByte()
        data[offset + 2] = (value ushr 16).toByte()
        data[offset + 3] = (value ushr 24).toByte()
    }
}

class MicrocontrollerFrameDecoder {
    private val pending = ByteArray(MicrocontrollerProtocol.MAX_ENCODED_BYTES - 1)
    private var size = 0
    private var dropping = false
    var invalidFrameCount: Long = 0
        private set
    var overflowCount: Long = 0
        private set

    fun feed(bytes: ByteArray): List<MicrocontrollerFrame> {
        val frames = ArrayList<MicrocontrollerFrame>()
        bytes.forEach { byte ->
            if (byte.toInt() == 0) {
                if (dropping) {
                    dropping = false
                    size = 0
                } else if (size > 0) {
                    val frame = MicrocontrollerProtocol.decode(pending.copyOf(size))
                    if (frame == null) invalidFrameCount++ else frames += frame
                    size = 0
                }
            } else if (!dropping) {
                if (size >= pending.size) {
                    size = 0
                    dropping = true
                    overflowCount++
                } else {
                    pending[size++] = byte
                }
            }
        }
        return frames
    }

    fun reset() {
        size = 0
        dropping = false
        invalidFrameCount = 0
        overflowCount = 0
    }
}

class MicrocontrollerSequenceTracker {
    private var initialized = false
    private var last = 0

    fun accept(sequence: Int): Boolean {
        require(sequence in 0..0xFFFF)
        if (!initialized) {
            initialized = true
            last = sequence
            return true
        }
        val delta = (sequence - last) and 0xFFFF
        if (delta == 0 || delta >= 0x8000) return false
        last = sequence
        return true
    }

    fun reset() {
        initialized = false
        last = 0
    }
}

internal fun ByteArray.hexPreview(maxBytes: Int = 64): String =
    take(min(size, maxBytes)).joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
