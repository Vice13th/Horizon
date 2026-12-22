package horizon.observatory.acquisition.microcontroller

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BleFrameFragmentCodecTest {
    private val fragmenter = BleFrameFragmenter()

    @Test
    fun defaultAttMtuRequiresNineFragmentsForMaximumFrame() {
        val frame = maximumFrame()
        val fragments = fragmenter.fragment(frame, mtu = 23, transferId = 0x1234)
        assertEquals(9, fragments.size)
        assertEquals(true, fragments.all { it.size <= 20 })
    }

    @Test
    fun largerNegotiatedMtuFitsMaximumFrameInOneFragment() {
        assertEquals(1, fragmenter.fragment(maximumFrame(), mtu = 185, transferId = 7).size)
        assertEquals(1, fragmenter.fragment(maximumFrame(), mtu = 247, transferId = 8).size)
    }

    @Test
    fun fragmentsRoundTripAtDefaultMtu() {
        val frame = maximumFrame()
        val fragments = fragmenter.fragment(frame, mtu = 23, transferId = 0x1234)
        val reassembler = BleFrameReassembler()
        var completed: ByteArray? = null
        fragments.forEachIndexed { index, fragment ->
            completed = reassembler.accept(fragment, mtu = 23, nowMs = index * 10L) ?: completed
        }
        assertArrayEquals(frame, completed)
    }

    @Test
    fun outOfOrderFragmentDropsTheTransfer() {
        val fragments = fragmenter.fragment(maximumFrame(), mtu = 23, transferId = 12)
        val reassembler = BleFrameReassembler()
        assertNull(reassembler.accept(fragments[0], mtu = 23, nowMs = 0))
        assertNull(reassembler.accept(fragments[2], mtu = 23, nowMs = 10))
        assertEquals(1L, reassembler.rejectedTransfers)
    }

    @Test
    fun incompleteTransferExpiresBeforeNextFragment() {
        val fragments = fragmenter.fragment(maximumFrame(), mtu = 23, transferId = 13)
        val reassembler = BleFrameReassembler(timeoutMs = 100)
        assertNull(reassembler.accept(fragments[0], mtu = 23, nowMs = 0))
        assertNull(reassembler.accept(fragments[1], mtu = 23, nowMs = 101))
        assertEquals(1L, reassembler.expiredTransfers)
    }

    @Test
    fun malformedFragmentIsRejectedWithoutGrowingBuffer() {
        val reassembler = BleFrameReassembler()
        assertNull(reassembler.accept(byteArrayOf(1, 0, 0), mtu = 23, nowMs = 0))
        assertEquals(1L, reassembler.rejectedFragments)
    }

    @Test
    fun interruptedFrameIsSupersededByNewTransferAcrossIdWrap() {
        val old = fragmenter.fragment(maximumFrame(), 23, 65535)
        val frame = maximumFrame().also { it[1] = 9 }
        val fresh = fragmenter.fragment(frame, 23, 0)
        val rx = BleFrameReassembler()
        assertNull(rx.accept(old.first(), 23, 10))
        assertArrayEquals(frame, fresh.mapIndexedNotNull { i, f -> rx.accept(f, 23, 20L + i) }.single())
        assertEquals(1L, rx.rejectedTransfers)
    }

    @Test
    fun reconnectCannotCompleteAnOldPartialTransfer() {
        val fragments = fragmenter.fragment(maximumFrame(), 23, 12)
        val rx = BleFrameReassembler()
        assertNull(rx.accept(fragments.first(), 23, 0))
        rx.reset()
        fragments.drop(1).forEach { assertNull(rx.accept(it, 23, 1)) }
        val fresh = fragmenter.fragment(maximumFrame(), 517, 1).single()
        assertArrayEquals(maximumFrame(), rx.accept(fresh, 517, 2))
    }

    @Test
    fun codecCarriesARealBinaryProtocolFrameAtMinimumMtu() {
        val frame = MicrocontrollerFrame(type = MicrocontrollerProtocol.PING, sequence = 42, timestampMs = 0,
            payload = ByteArray(128) { it.toByte() })
        val encoded = MicrocontrollerProtocol.encode(frame)
        val rx = BleFrameReassembler()
        val fragments = fragmenter.fragment(encoded, 23, 0x1234)
        assertArrayEquals(byteArrayOf(0x34, 0x12, 0, 1), fragments.first().copyOf(4))
        val joined = fragments.mapIndexedNotNull { i, f -> rx.accept(f, 23, i.toLong()) }.single()
        assertArrayEquals(encoded, joined)
        assertArrayEquals(frame.payload, MicrocontrollerProtocol.decode(joined.copyOf(joined.size - 1))!!.payload)
    }

    private fun maximumFrame(): ByteArray =
        ByteArray(MicrocontrollerProtocol.MAX_ENCODED_BYTES) { 0x55.toByte() }.also {
            it[it.lastIndex] = 0
        }
}
