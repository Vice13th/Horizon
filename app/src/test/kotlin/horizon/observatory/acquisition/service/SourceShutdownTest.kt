package horizon.observatory.acquisition.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceShutdownTest {
    @Test
    fun closedSourceCollectorDrainsBufferedItemsBeforeSuccessfulJoin() = runBlocking {
        val channel = Channel<Int>(capacity = 16)
        val received = mutableListOf<Int>()
        val collector = launch {
            for (item in channel) {
                // Keep the collector slower than producer to make buffered work deterministic.
                delay(2)
                received += item
            }
        }
        repeat(12) { index ->
            assertTrue(channel.trySend(index).isSuccess)
        }
        channel.close()

        assertTrue(joinSourceJobGracefully(collector, ShutdownDeadline.after(2_000)))

        assertEquals((0 until 12).toList(), received)
        assertFalse(collector.isActive)
    }

    @Test
    fun collectorTimeoutCancelsJobAndReportsIncompleteShutdown() = runBlocking {
        val collector = launch { awaitCancellation() }

        assertFalse(joinSourceJobGracefully(collector, ShutdownDeadline.after(10)))
        assertFalse(collector.isActive)
    }

    @Test
    fun collectorCancelledWhileJoiningDoesNotReportSuccessfulDrain() = runBlocking {
        val collector = launch { awaitCancellation() }
        launch { collector.cancel() }

        assertTrue(collector.isActive)
        assertFalse(joinSourceJobGracefully(collector, ShutdownDeadline.after(2_000)))
        assertTrue(collector.isCompleted)
        assertTrue(collector.isCancelled)
    }

    @Test
    fun radioStopRemovesDrainedCollectorAndRetainsTimedOutCollectorForSessionStop() = runBlocking {
        val drained = Job().apply { complete() }
        val release = CompletableDeferred<Unit>()
        val blocked = launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { release.await() }
        }
        val sourceJobs = mutableListOf(drained, blocked)

        try {
            assertTrue(sourceJobs.drainAndRemoveSourceJob(drained, 100))
            assertFalse(sourceJobs.drainAndRemoveSourceJob(blocked, 10))
            assertEquals(listOf(blocked), sourceJobs)
            assertFalse(blocked.isCompleted)
        } finally {
            release.complete(Unit)
            blocked.join()
        }

        assertFalse(joinSourceJobGracefully(sourceJobs.single(), ShutdownDeadline.after(100)))
    }

    @Test
    fun nonCancellableWriterCannotMakeShutdownJoinExceedDeadline() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val writer = launch {
            withContext(NonCancellable) {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()

        val completedWithinBound = withTimeoutOrNull(250) {
            joinSourceJobGracefully(writer, ShutdownDeadline.after(10))
        }
        val writerStillIncomplete = !writer.isCompleted

        release.complete(Unit)
        writer.join()

        assertEquals("shutdown join must return incomplete before the safety bound", false, completedWithinBound)
        assertTrue("writer remains in its non-cancellable persistence section", writerStillIncomplete)
    }

    @Test
    fun cancellingWriterIsNotMistakenForCompletedCollector() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val writer = launch {
            withContext(NonCancellable) {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()
        writer.cancel()
        try {
            assertFalse(writer.isActive)
            assertFalse(writer.isCompleted)
            assertFalse(joinSourceJobGracefully(writer, ShutdownDeadline.after(10)))
        } finally {
            release.complete(Unit)
            writer.join()
        }
    }

    @Test
    fun alreadyCancelledCollectorDoesNotReportSuccessfulDrain() = runBlocking {
        val collector = launch { awaitCancellation() }
        collector.cancel()
        collector.join()
        assertFalse(joinSourceJobGracefully(collector, ShutdownDeadline.after(100)))
    }

    @Test
    fun deadlineRemainingBudgetUsesMonotonicElapsedTime() {
        var nowNanos = 1_000_000_000L
        val deadline = ShutdownDeadline.after(100) { nowNanos }

        assertEquals(100L, deadline.remainingMillis())
        nowNanos += 25_000_000L
        assertEquals(75L, deadline.remainingMillis())
        nowNanos += 74_000_001L
        assertEquals(1L, deadline.remainingMillis())
        nowNanos += 1_000_000L
        assertEquals(0L, deadline.remainingMillis())
        assertTrue(deadline.isExpired)
    }

    @Test
    fun sequentialSourceJoinsConsumeTheSameDeadline() = runBlocking {
        var nowNanos = 0L
        val deadline = ShutdownDeadline.after(40) { nowNanos }
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = launch {
            withContext(NonCancellable) {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()

        val firstResult = withTimeoutOrNull(250) {
            joinSourceJobGracefully(first, deadline)
        }
        nowNanos = 40_000_000L
        val second = launch { awaitCancellation() }
        val secondResult = joinSourceJobGracefully(second, deadline)

        val firstStillIncomplete = !first.isCompleted
        release.complete(Unit)
        first.join()
        second.join()

        assertEquals(false, firstResult)
        assertTrue(firstStillIncomplete)
        assertFalse(secondResult)
        assertTrue(second.isCancelled)
    }
}
