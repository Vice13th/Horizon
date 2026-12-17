package horizon.observatory.analysis

import horizon.observatory.analysis.fusion.FusionAnalysisEngine
import horizon.observatory.analysis.fusion.FusionAnalysisSnapshot
import horizon.observatory.analysis.fusion.FusionEnginePort
import horizon.observatory.storage.entity.ObservationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class SessionAnalysisCoordinatorTest {
    private fun row(
        sessionId: String = "session-a",
        sequence: Long,
        observationId: Long = sequence,
        domain: String = FusionAnalysisEngine.ELAPSED_REALTIME_DOMAIN,
        monotonicNs: Long? = sequence * 1_000_000L
    ) = ObservationEntity(
        observationId = observationId,
        sessionId = sessionId,
        sequenceNumber = sequence,
        timestampUtcMs = sequence * 1_000L,
        monotonicTimestampNs = monotonicNs,
        ingestionMonotonicTimestampNs = monotonicNs,
        timestampDomain = domain,
        source = "GNSS",
        technology = "GNSS",
        type = "GNSS_RAW_MEASUREMENT",
        provider = "TEST",
        rawPayloadJson = """{"cn0DbHz":35.0}"""
    )

    private class RecordingAnalysisEngine : SessionAnalysisEnginePort {
        val received = AtomicReference<List<ObservationEntity>?>(null)
        private val delegate = SessionAnalysisEngine()
        override fun analyze(observations: List<ObservationEntity>): AnalysisSnapshot {
            received.set(observations)
            return delegate.analyze(observations)
        }
    }

    private class RecordingFusionPort : FusionEnginePort {
        val received = AtomicReference<List<ObservationEntity>?>(null)
        val referenceNow = AtomicReference<Long?>(null)
        var calls = 0
        private val delegate = FusionAnalysisEngine()
        override fun analyze(observations: List<ObservationEntity>, nowMonotonicNs: Long?): FusionAnalysisSnapshot {
            calls++
            received.set(observations)
            referenceNow.set(nowMonotonicNs)
            return delegate.analyze(observations, nowMonotonicNs)
        }
    }

    @Test
    fun bothEnginesReceiveTheExactSameImmutableVersionedObservationList() {
        val analysis = RecordingAnalysisEngine()
        val fusion = RecordingFusionPort()
        val coordinator = SessionAnalysisCoordinator(analysis, fusion) { 9_000_000L }
        val input = listOf(row(sequence = 2), row(sequence = 1))

        val snapshot = coordinator.createSnapshot("session-a", "RECORDING", input)
        val request = coordinator.begin(snapshot, fusionEnabled = true, channel = "test")
        val result = coordinator.execute(request)

        assertNotNull(result)
        assertSame(snapshot.observations, analysis.received.get())
        assertSame(snapshot.observations, fusion.received.get())
        assertEquals(listOf(1L, 2L), snapshot.observations.map { it.sequenceNumber })
        assertEquals(2, result!!.analysis.observationCount)
        assertEquals(9_000_000L, fusion.referenceNow.get())
        assertEquals(SessionEventTimeBasis.ANDROID_ELAPSED_REALTIME_NANOS, snapshot.eventTimeBasis)
        assertEquals(1L, snapshot.version.firstSequenceNumber)
        assertEquals(2L, snapshot.version.lastSequenceNumber)
        assertEquals(2, snapshot.version.observationCount)
    }

    @Test
    fun emptyRefreshRetainsCommittedRowsOnlyForTheSameSession() {
        val coordinator = SessionAnalysisCoordinator(SessionAnalysisEngine(), RecordingFusionPort()) { 1L }
        val previous = coordinator.createSnapshot("session-a", "RECORDING", listOf(row(sequence = 1)))

        assertSame(
            previous.observations,
            SessionObservationRowsPolicy.resolve("session-a", emptyList(), previous)
        )
        assertTrue(SessionObservationRowsPolicy.resolve("session-b", emptyList(), previous).isEmpty())
        assertEquals(
            listOf(2L),
            SessionObservationRowsPolicy.resolve("session-a", listOf(row(sequence = 2)), previous)
                .map { it.sequenceNumber }
        )
    }

    @Test
    fun snapshotListCannotBeMutatedThroughMutableListCast() {
        val coordinator = SessionAnalysisCoordinator(SessionAnalysisEngine(), RecordingFusionPort()) { 1L }
        val snapshot = coordinator.createSnapshot("session-a", "RECORDING", listOf(row(sequence = 1)))
        @Suppress("UNCHECKED_CAST")
        val mutable = snapshot.observations as MutableList<ObservationEntity>

        assertThrows(UnsupportedOperationException::class.java) {
            mutable.add(row(sequence = 2))
        }
        assertEquals(1, snapshot.observations.size)
    }

    @Test
    fun completedSessionDoesNotComparePersistedElapsedRealtimeWithCurrentBootClock() {
        val fusion = RecordingFusionPort()
        val coordinator = SessionAnalysisCoordinator(SessionAnalysisEngine(), fusion) { 99_000L }
        val snapshot = coordinator.createSnapshot("session-a", "COMPLETED", listOf(row(sequence = 1)))

        assertNull(snapshot.referenceMonotonicNs)
        val result = coordinator.execute(coordinator.begin(snapshot, fusionEnabled = true, channel = "recorded"))
        assertNotNull(result)
        assertNull(fusion.referenceNow.get())
    }

    @Test
    fun disabledFusionDoesNotInvokePortAndReturnsNoFusionSnapshot() {
        val fusion = RecordingFusionPort()
        val coordinator = SessionAnalysisCoordinator(SessionAnalysisEngine(), fusion) { 99L }
        val snapshot = coordinator.createSnapshot("session-a", "RECORDING", listOf(row(sequence = 1)))

        val result = coordinator.execute(coordinator.begin(snapshot, fusionEnabled = false, channel = "ui"))

        assertNotNull(result)
        assertNull(result!!.fusionSnapshot)
        assertEquals(0, fusion.calls)
    }

    @Test
    fun aNewerRequestSuppressesTheOlderResultEvenWhenItsComputationFinishesLater() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val delegate = SessionAnalysisEngine()
        val blocking = object : SessionAnalysisEnginePort {
            override fun analyze(observations: List<ObservationEntity>): AnalysisSnapshot {
                if (observations.single().sequenceNumber == 1L) {
                    entered.countDown()
                    check(release.await(3, TimeUnit.SECONDS))
                }
                return delegate.analyze(observations)
            }
        }
        val coordinator = SessionAnalysisCoordinator(blocking, RecordingFusionPort()) { 1L }
        val oldSnapshot = coordinator.createSnapshot("session-a", "RECORDING", listOf(row(sequence = 1)))
        val oldRequest = coordinator.begin(oldSnapshot, fusionEnabled = false, channel = "ui")
        val oldResult = AtomicReference<SessionAnalysisResult?>(null)
        val worker = thread { oldResult.set(coordinator.execute(oldRequest)) }

        assertTrue(entered.await(3, TimeUnit.SECONDS))
        val newSnapshot = coordinator.createSnapshot("session-a", "RECORDING", listOf(row(sequence = 2)))
        val newRequest = coordinator.begin(newSnapshot, fusionEnabled = false, channel = "ui")
        release.countDown()
        worker.join(3_000L)

        assertFalse(worker.isAlive)
        assertNull(oldResult.get())
        assertNotNull(coordinator.execute(newRequest))
    }

    @Test
    fun reportChannelDoesNotSupersedeVisibleUiAnalysisRequest() {
        val coordinator = SessionAnalysisCoordinator(SessionAnalysisEngine(), RecordingFusionPort()) { 1L }
        val snapshot = coordinator.createSnapshot("session-a", "RECORDING", listOf(row(sequence = 1)))
        val uiRequest = coordinator.begin(snapshot, fusionEnabled = false, channel = "ui")
        val reportRequest = coordinator.begin(snapshot, fusionEnabled = false, channel = "report")

        assertNotNull(coordinator.execute(uiRequest))
        assertNotNull(coordinator.execute(reportRequest))
    }

    @Test
    fun cpuAnalysisExecutionsAreSerializedAcrossUiAndExportChannels() {
        val active = AtomicInteger(0)
        val maximumActive = AtomicInteger(0)
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val delegate = SessionAnalysisEngine()
        val blocking = object : SessionAnalysisEnginePort {
            override fun analyze(observations: List<ObservationEntity>): AnalysisSnapshot {
                val concurrent = active.incrementAndGet()
                maximumActive.updateAndGet { previous -> maxOf(previous, concurrent) }
                if (firstEntered.count == 1L) {
                    firstEntered.countDown()
                    check(releaseFirst.await(3, TimeUnit.SECONDS))
                }
                try {
                    return delegate.analyze(observations)
                } finally {
                    active.decrementAndGet()
                }
            }
        }
        val coordinator = SessionAnalysisCoordinator(blocking, RecordingFusionPort()) { 1L }
        val snapshot = coordinator.createSnapshot("session-a", "COMPLETED", listOf(row(sequence = 1)))
        val uiRequest = coordinator.begin(snapshot, fusionEnabled = false, channel = "ui")
        val exportRequest = coordinator.begin(snapshot, fusionEnabled = false, channel = "fusion-export")
        val uiResult = AtomicReference<SessionAnalysisResult?>(null)
        val exportResult = AtomicReference<SessionAnalysisResult?>(null)
        val first = thread { uiResult.set(coordinator.execute(uiRequest)) }
        assertTrue(firstEntered.await(3, TimeUnit.SECONDS))
        val second = thread {
            secondStarted.countDown()
            exportResult.set(coordinator.execute(exportRequest))
        }
        assertTrue(secondStarted.await(3, TimeUnit.SECONDS))
        Thread.sleep(75)
        assertEquals(1, active.get())
        releaseFirst.countDown()
        first.join(3_000L)
        second.join(3_000L)

        assertFalse(first.isAlive)
        assertFalse(second.isAlive)
        assertNotNull(uiResult.get())
        assertNotNull(exportResult.get())
        assertEquals(1, maximumActive.get())
    }

    @Test
    fun emptyWindowHasNoEventTimeOrCurrentBootReference() {
        val coordinator = SessionAnalysisCoordinator(SessionAnalysisEngine(), RecordingFusionPort()) { 7L }
        val snapshot = coordinator.createSnapshot("session-a", "READY", emptyList())

        assertEquals(SessionEventTimeBasis.NONE, snapshot.eventTimeBasis)
        assertEquals(0, snapshot.version.observationCount)
        assertNull(snapshot.sourceEventTimeStartNs)
        assertNull(snapshot.sourceEventTimeEndNs)
        assertNull(snapshot.referenceMonotonicNs)
    }

    @Test
    fun snapshotRejectsRowsFromAnotherSessionAndDuplicateSequenceNumbers() {
        val coordinator = SessionAnalysisCoordinator(SessionAnalysisEngine(), RecordingFusionPort()) { 1L }

        assertThrows(IllegalArgumentException::class.java) {
            coordinator.createSnapshot("session-a", "RECORDING", listOf(row(sessionId = "session-b", sequence = 1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            coordinator.createSnapshot("session-a", "RECORDING", listOf(row(sequence = 1), row(sequence = 1, observationId = 99)))
        }
    }

    @Test
    fun mixedOrMissingEventTimeDomainsAreNotPromotedToSharedElapsedRealtime() {
        val coordinator = SessionAnalysisCoordinator(SessionAnalysisEngine(), RecordingFusionPort()) { 7L }
        val snapshot = coordinator.createSnapshot(
            "session-a",
            "RECORDING",
            listOf(
                row(sequence = 1),
                row(sequence = 2, domain = "UNKNOWN", monotonicNs = null)
            )
        )

        assertEquals(SessionEventTimeBasis.MIXED_OR_UNKNOWN, snapshot.eventTimeBasis)
        assertNull(snapshot.referenceMonotonicNs)
        assertTrue(snapshot.timestampDomains.contains("UNKNOWN"))
    }
}
