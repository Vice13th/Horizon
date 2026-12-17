package horizon.observatory.storage.queue

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import horizon.observatory.domain.model.ObservationType
import horizon.observatory.domain.model.RawObservation
import horizon.observatory.storage.entity.SessionEntity
import horizon.observatory.storage.room.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ObservationPersistenceQueueInstrumentedTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var db: AppDatabase

    @Before
    fun openInMemoryDatabase() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun closeDatabase() {
        if (::db.isInitialized && db.isOpen) db.close()
    }

    @Test
    fun drain_persists_pending_rows_in_sequence_order() = runBlocking {
        val sessionId = createSession()
        val queue = RoomObservationPersistenceQueue(db)

        queue.enqueue(sessionId, observation(3))
        queue.enqueue(sessionId, observation(1))
        queue.enqueue(sessionId, observation(2))

        assertEquals(3, queue.drain(sessionId))
        assertEquals(0, queue.pendingCount(sessionId))
        assertEquals(
            listOf(1L, 2L, 3L),
            db.observationDao().getObservationsSnapshot(sessionId).map { it.sequenceNumber }
        )
    }

    @Test
    fun drain_processesMoreThanOneBoundedPageInSequenceOrder() = runBlocking {
        val sessionId = createSession()
        val queue = RoomObservationPersistenceQueue(db)
        (1L..130L).forEach { queue.enqueue(sessionId, observation(it)) }

        assertEquals(130, queue.drain(sessionId))
        assertEquals(0, queue.pendingCount(sessionId))
        assertEquals(
            (1L..130L).toList(),
            db.observationDao().getObservationsSnapshot(sessionId).map { it.sequenceNumber }
        )
    }

    @Test
    fun enqueue_rejects_duplicate_pending_sequence_without_overwriting_original() = runBlocking {
        val sessionId = createSession()
        val queue = RoomObservationPersistenceQueue(db)
        queue.enqueue(sessionId, observation(7, payload = """{"value":"original"}"""))

        var rejected = false
        try {
            queue.enqueue(sessionId, observation(7, payload = """{"value":"duplicate"}"""))
        } catch (expected: IllegalStateException) {
            rejected = true
        }

        assertTrue("duplicate sequence must be rejected", rejected)
        assertEquals(1, queue.pendingCount(sessionId))
        assertEquals(
            """{"value":"original"}""",
            db.pendingObservationDao().peekBatch(sessionId, 1).single().rawPayloadJson
        )
    }

    @Test
    fun failed_pending_delete_rolls_back_evidence_insert_and_keeps_queue_row() = runBlocking {
        val sessionId = createSession()
        val queue = RoomObservationPersistenceQueue(db)
        queue.enqueue(sessionId, observation(11))
        queue.enqueue(sessionId, observation(12))

        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_pending_delete BEFORE DELETE ON pending_observations " +
                "BEGIN SELECT RAISE(ABORT, 'injected pending delete failure'); END"
        )

        var failed = false
        try {
            queue.drain(sessionId)
        } catch (expected: RuntimeException) {
            failed = true
        }

        assertTrue("injected delete failure must abort drain", failed)
        assertEquals("transaction rollback must retain pending rows", 2, queue.pendingCount(sessionId))
        assertEquals("transaction rollback must undo evidence insert", 0, db.observationDao().countForSession(sessionId))

        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_pending_delete")
        assertEquals(2, queue.drain(sessionId))
        assertEquals(0, queue.pendingCount(sessionId))
        assertEquals(2, db.observationDao().countForSession(sessionId))
    }

    @Test
    fun persistedObservationCountsAreGroupedByType() = runBlocking {
        val sessionId = createSession()
        val queue = RoomObservationPersistenceQueue(db)
        queue.enqueue(sessionId, observation(1, type = ObservationType.GNSS_STATUS))
        queue.enqueue(sessionId, observation(2, type = ObservationType.GNSS_RAW_MEASUREMENT))
        queue.enqueue(sessionId, observation(3, type = ObservationType.GNSS_RAW_MEASUREMENT))
        assertEquals(3, queue.drain(sessionId))

        val counts = db.observationDao().countByTypeForSession(sessionId)
            .associate { it.type to it.observationCount }
        assertEquals(
            mapOf("GNSS_STATUS" to 1, "GNSS_RAW_MEASUREMENT" to 2),
            counts
        )
    }

    @Test
    fun pending_row_survives_database_close_and_reopen_then_drains() = runBlocking {
        val databaseName = "queue-reopen-${System.nanoTime()}.db"
        context.deleteDatabase(databaseName)

        try {
            val first = Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
                .allowMainThreadQueries()
                .build()
            val sessionId = "durable-session"
            try {
                first.sessionDao().insertSession(session(sessionId))
                RoomObservationPersistenceQueue(first).enqueue(sessionId, observation(21))
            } finally {
                if (first.isOpen) first.close()
            }

            db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
                .allowMainThreadQueries()
                .build()

            val reopenedQueue = RoomObservationPersistenceQueue(db)
            assertEquals("pending queue row must survive reopen", 1, reopenedQueue.pendingCount(sessionId))
            assertEquals(1, reopenedQueue.drain(sessionId))
            assertEquals(0, reopenedQueue.pendingCount(sessionId))
            assertEquals(listOf(21L), db.observationDao().getObservationsSnapshot(sessionId).map { it.sequenceNumber })
        } finally {
            if (::db.isInitialized && db.isOpen) db.close()
            context.deleteDatabase(databaseName)
        }
    }

    private suspend fun createSession(sessionId: String = "queue-test-session"): String {
        db.sessionDao().insertSession(session(sessionId))
        return sessionId
    }

    private fun session(sessionId: String) = SessionEntity(
        sessionId = sessionId,
        startTimeMs = 1L,
        lifecycleState = "RECORDING",
        deviceManufacturer = "TEST",
        deviceModel = "TEST",
        androidVersion = "TEST",
        sdkVersion = 36,
        applicationVersion = "TEST"
    )

    private fun observation(
        sequence: Long,
        payload: String = "{}",
        type: ObservationType = ObservationType.GNSS_FIX
    ) = RawObservation(
        type = type,
        utcTimestampMs = sequence,
        provider = "TEST",
        payloadJson = payload,
        sequenceNumber = sequence,
        technology = "GNSS"
    )
}
