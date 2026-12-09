package horizon.observatory.acquisition.gnss

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class GnssBatchingTest {
    @Test fun boundedBurstAndClosedTailAreDeliveredExactlyOnceInOrder() = runBlocking {
        val ch=Channel<Int>(GNSS_CALLBACK_CAPACITY)
        repeat(GNSS_CALLBACK_CAPACITY) { assertTrue(ch.trySend(it).isSuccess) }
        assertTrue(ch.trySend(-1).isFailure)
        ch.close()
        val out=mutableListOf<List<Int>>()
        ch.receiveAsFlow().collectGnssBatches { out.add(it) }
        assertEquals((0 until GNSS_CALLBACK_CAPACITY).toList(),out.flatten())
        assertTrue(out.all { it.size in 1..GNSS_BATCH_ROWS })
    }
    @Test fun partialBatchFlushesWhileSourceRemainsOpen() = runBlocking {
        val ch=Channel<Int>(1)
        ch.send(42)
        val out=mutableListOf<Int>()
        withTimeout(2000) {
            ch.receiveAsFlow().collectGnssBatches { out.addAll(it); ch.close() }
        }
        assertEquals(listOf(42),out)
    }
    @Test fun singletonAndClosedTailAreNotLost() = runBlocking {
        val out=mutableListOf<Int>()
        flowOf(1,2,3,4,5).collectGnssBatches(maxRows=2) { out.addAll(it) }
        assertEquals(listOf(1,2,3,4,5),out)
    }
}
