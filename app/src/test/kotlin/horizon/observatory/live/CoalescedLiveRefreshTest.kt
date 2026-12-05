package horizon.observatory.live

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class CoalescedLiveRefreshTest {
    @Test
    fun refreshInFlightCompletesAndOnlyLatestPendingRequestRunsNext() = runBlocking {
        val requests = Channel<Int>(Channel.UNLIMITED)
        val firstRefreshStarted = CompletableDeferred<Unit>()
        val finishFirstRefresh = CompletableDeferred<Unit>()
        val latestRefreshFinished = CompletableDeferred<Unit>()
        val observedRequests = mutableListOf<Int>()

        val worker = launch {
            requests.receiveAsFlow().collectCoalescedRefreshRequests { request ->
                observedRequests += request
                if (request == 1) {
                    firstRefreshStarted.complete(Unit)
                    finishFirstRefresh.await()
                }
                if (request == 3) latestRefreshFinished.complete(Unit)
            }
        }

        requests.send(1)
        firstRefreshStarted.await()
        requests.send(2)
        requests.send(3)
        finishFirstRefresh.complete(Unit)
        latestRefreshFinished.await()
        worker.cancelAndJoin()

        assertEquals(listOf(1, 3), observedRequests)
    }
}
