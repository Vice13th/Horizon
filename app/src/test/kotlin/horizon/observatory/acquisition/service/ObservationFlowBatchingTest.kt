package horizon.observatory.acquisition.service

import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObservationFlowBatchingTest {
    @Test
    fun collectBatchesBoundsBatchSizeAndFlushesFinalPartialBatch() = runBlocking {
        val batches = mutableListOf<List<Int>>()

        (1..5).asFlow().collectBatches(maxBatchSize = 2, maxWaitMs = 100) {
            batches += it
        }

        assertEquals(listOf(listOf(1, 2), listOf(3, 4), listOf(5)), batches)
        assertEquals(listOf(1, 2, 3, 4, 5), batches.flatten())
        assertTrue(batches.all { it.size <= 2 })
    }

    @Test
    fun collectBatchesFlushesWhenMaximumWaitExpires() = runBlocking {
        val batches = mutableListOf<List<Int>>()
        val firstBatchConsumed = CompletableDeferred<Unit>()

        flow {
            emit(1)
            firstBatchConsumed.await()
            emit(2)
        }.collectBatches(maxBatchSize = 10, maxWaitMs = 20) {
            batches += it
            if (it == listOf(1)) firstBatchConsumed.complete(Unit)
        }

        assertEquals(listOf(listOf(1), listOf(2)), batches)
    }
}
