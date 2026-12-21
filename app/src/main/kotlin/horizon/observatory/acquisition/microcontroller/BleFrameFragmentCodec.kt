package horizon.observatory.acquisition.microcontroller

/**
 * Application-level fragmentation for one existing COBS/CRC protocol frame over a GATT
 * characteristic. ATT value capacity is negotiated MTU - 3; this envelope consumes 4 bytes.
 *
 * Envelope (little-endian): transferId:u16, offset:u8, flags:u8, payload...
 * A single transfer is serialized per characteristic. The inner frame delimiter and CRC remain
 * authoritative; this layer only bounds and reassembles ATT values.
 */
class BleFrameFragmenter(
    private val maxFrameBytes: Int = MicrocontrollerProtocol.MAX_ENCODED_BYTES
) {
    init {
        require(maxFrameBytes in 1..255)
    }

    fun fragment(frame: ByteArray, mtu: Int, transferId: Int): List<ByteArray> {
        require(mtu in MIN_ATT_MTU..517) { "Invalid ATT MTU" }
        require(transferId in 0..0xFFFF) { "transferId must fit uint16" }
        require(frame.isNotEmpty() && frame.size <= maxFrameBytes) {
            "Frame length must be between 1 and $maxFrameBytes bytes"
        }
        require(frame.last() == FRAME_DELIMITER) { "COBS frame must include its trailing delimiter" }
        require(frame.dropLast(1).none { it == FRAME_DELIMITER }) {
            "COBS encoded data cannot contain an interior delimiter"
        }

        val dataCapacity = mtu - ATT_OVERHEAD_BYTES - ENVELOPE_BYTES
        require(dataCapacity > 0) { "Negotiated MTU leaves no fragment payload" }

        val fragments = ArrayList<ByteArray>((frame.size + dataCapacity - 1) / dataCapacity)
        var offset = 0
        while (offset < frame.size) {
            val count = minOf(dataCapacity, frame.size - offset)
            val endOffset = offset + count
            val flags = (if (offset == 0) FLAG_START else 0) or
                (if (endOffset == frame.size) FLAG_END else 0)
            val fragment = ByteArray(ENVELOPE_BYTES + count)
            fragment[0] = transferId.toByte()
            fragment[1] = (transferId ushr 8).toByte()
            fragment[2] = offset.toByte()
            fragment[3] = flags.toByte()
            frame.copyInto(fragment, destinationOffset = ENVELOPE_BYTES, startIndex = offset, endIndex = endOffset)
            fragments += fragment
            offset = endOffset
        }
        return fragments
    }

    companion object {
        const val MIN_ATT_MTU = 23
        const val ATT_OVERHEAD_BYTES = 3
        const val ENVELOPE_BYTES = 4
        const val FLAG_START = 0x01
        const val FLAG_END = 0x02
        const val FRAME_DELIMITER: Byte = 0
    }
}

class BleFrameReassembler(
    private val maxFrameBytes: Int = MicrocontrollerProtocol.MAX_ENCODED_BYTES,
    private val timeoutMs: Long = 2_000L
) {
    private val buffer: ByteArray
    private var activeTransferId: Int? = null
    private var expectedOffset = 0
    private var lastFragmentAtMs: Long? = null

    var rejectedFragments: Long = 0
        private set
    var rejectedTransfers: Long = 0
        private set
    var expiredTransfers: Long = 0
        private set

    init {
        require(maxFrameBytes in 1..255) { "The uint8 fragment offset limits a frame to 255 bytes" }
        buffer = ByteArray(maxFrameBytes)
        require(timeoutMs > 0) { "timeoutMs must be positive" }
    }

    @Synchronized
    fun accept(fragment: ByteArray, mtu: Int, nowMs: Long): ByteArray? {
        if (mtu < BleFrameFragmenter.MIN_ATT_MTU ||
            fragment.size < BleFrameFragmenter.ENVELOPE_BYTES + 1 ||
            fragment.size > mtu - BleFrameFragmenter.ATT_OVERHEAD_BYTES
        ) {
            rejectedFragments++
            return null
        }

        val previousTime = lastFragmentAtMs
        if (activeTransferId != null && previousTime != null && nowMs - previousTime > timeoutMs) {
            expiredTransfers++
            reset()
        }

        val transferId = (fragment[0].toInt() and 0xFF) or
            ((fragment[1].toInt() and 0xFF) shl 8)
        val offset = fragment[2].toInt() and 0xFF
        val flags = fragment[3].toInt() and 0xFF
        val payloadSize = fragment.size - BleFrameFragmenter.ENVELOPE_BYTES
        val isStart = flags and BleFrameFragmenter.FLAG_START != 0
        val isEnd = flags and BleFrameFragmenter.FLAG_END != 0
        val unknownFlags = flags and (BleFrameFragmenter.FLAG_START or BleFrameFragmenter.FLAG_END).inv()

        if (unknownFlags != 0 || (isStart != (offset == 0))) {
            rejectedFragments++
            rejectActiveTransfer()
            return null
        }

        if (isStart) {
            if (activeTransferId != null) rejectedTransfers++
            activeTransferId = transferId
            expectedOffset = 0
        } else if (activeTransferId != transferId) {
            rejectedTransfers++
            reset()
            return null
        }

        if (offset != expectedOffset || expectedOffset + payloadSize > maxFrameBytes) {
            rejectedTransfers++
            reset()
            return null
        }

        val payloadStart = BleFrameFragmenter.ENVELOPE_BYTES
        fragment.copyInto(
            destination = buffer,
            destinationOffset = expectedOffset,
            startIndex = payloadStart,
            endIndex = fragment.size
        )
        expectedOffset += payloadSize
        lastFragmentAtMs = nowMs

        if (isEnd) {
            val validFrame = expectedOffset in 1..maxFrameBytes &&
                buffer[expectedOffset - 1] == BleFrameFragmenter.FRAME_DELIMITER &&
                (0 until expectedOffset - 1).none { buffer[it] == BleFrameFragmenter.FRAME_DELIMITER }
            if (!validFrame) {
                rejectedTransfers++
                reset()
                return null
            }
            val result = buffer.copyOf(expectedOffset)
            reset()
            return result
        }

        if ((0 until expectedOffset).any { buffer[it] == BleFrameFragmenter.FRAME_DELIMITER } ||
            expectedOffset >= maxFrameBytes
        ) {
            rejectedTransfers++
            reset()
        }
        return null
    }

    @Synchronized
    fun reset() {
        activeTransferId = null
        expectedOffset = 0
        lastFragmentAtMs = null
    }

    private fun rejectActiveTransfer() {
        if (activeTransferId != null) rejectedTransfers++
        reset()
    }
}
