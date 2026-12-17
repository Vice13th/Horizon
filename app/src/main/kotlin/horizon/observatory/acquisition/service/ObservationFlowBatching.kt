package horizon.observatory.acquisition.service

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun <T> Flow<T>.collectBatches(
    maxBatchSize: Int,
    maxWaitMs: Long,
    consume: suspend (List<T>) -> Unit
) = coroutineScope {
    require(maxBatchSize > 0) { "maxBatchSize must be positive" }
    require(maxWaitMs > 0L) { "maxWaitMs must be positive" }
    require(maxWaitMs <= Long.MAX_VALUE / NANOS_PER_MILLI) { "maxWaitMs is too large" }
    val channel = produceIn(this)
    try {
        var sourceClosed = false
        while (!sourceClosed) {
            val first = channel.receiveCatching()
            if (first.isClosed) {
                first.exceptionOrNull()?.let { throw it }
                break
            }

            val batch = ArrayList<T>(maxBatchSize)
            batch += first.getOrThrow()
            val deadlineNs = System.nanoTime() + maxWaitMs * NANOS_PER_MILLI
            while (batch.size < maxBatchSize) {
                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs <= 0L) break
                val timeoutMs = (remainingNs + NANOS_PER_MILLI - 1L) / NANOS_PER_MILLI
                val next = withTimeoutOrNull(timeoutMs) { channel.receiveCatching() } ?: break
                if (next.isClosed) {
                    next.exceptionOrNull()?.let { throw it }
                    sourceClosed = true
                    break
                }
                batch += next.getOrThrow()
            }
            consume(batch)
        }
    } finally {
        channel.cancel()
    }
}

private const val NANOS_PER_MILLI = 1_000_000L
