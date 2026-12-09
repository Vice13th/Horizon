package horizon.observatory.acquisition.gnss

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.selects.onTimeout

internal const val GNSS_CALLBACK_CAPACITY = 512
internal const val GNSS_BATCH_ROWS = 16
internal const val GNSS_BATCH_WAIT_MS = 8L

/** Separate rendezvous boundary: do not fuse the callback's bounded channel with the batch reader.
 * A closed channel flushes its tail. A cancellation/failure stays visible to shutdown accounting. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T:Any> Flow<T>.collectGnssBatches(
    maxRows: Int = GNSS_BATCH_ROWS,
    maxWaitMs: Long = GNSS_BATCH_WAIT_MS,
    consume: suspend (List<T>) -> Unit
) = coroutineScope {
    require(maxRows in 1..GNSS_CALLBACK_CAPACITY && maxWaitMs in 1..1000)
    val upstream = this@collectGnssBatches
    val input = flow { upstream.collect { emit(it) } }.buffer(0).produceIn(this)
    try {
        while (true) {
            val first = input.receiveCatching()
            if (first.isClosed) { first.exceptionOrNull()?.let { throw it }; break }
            val batch = mutableListOf(first.getOrThrow())
            val deadline = System.nanoTime() + maxWaitMs * 1_000_000L
            var terminal: ChannelResult<T>? = null
            while (batch.size < maxRows) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) break
                val next = select<ChannelResult<T>?> {
                    input.onReceiveCatching { it }
                    onTimeout((remaining + 999_999L)/1_000_000L) { null }
                } ?: break
                if (next.isClosed) { terminal = next; break }
                batch.add(next.getOrThrow())
            }
            consume(batch)
            if (terminal != null) { terminal.exceptionOrNull()?.let { throw it }; break }
        }
    } finally { input.cancel() }
}
