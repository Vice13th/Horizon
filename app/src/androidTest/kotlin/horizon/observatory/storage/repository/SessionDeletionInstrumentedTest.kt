package horizon.observatory.storage.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import horizon.observatory.storage.entity.ObservationEntity
import horizon.observatory.storage.entity.PendingObservationEntity
import horizon.observatory.storage.entity.SessionEntity
import horizon.observatory.storage.room.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionDeletionInstrumentedTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: SessionRepositoryImpl

    @Before
    fun openDatabase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SessionRepositoryImpl(db.sessionDao(), db.observationDao())
    }

    @After
    fun closeDatabase() {
        if (::db.isInitialized && db.isOpen) db.close()
    }

    @Test
    fun deleteCompletedSession_removesSessionAndDependentObservations() = runBlocking {
        val sessionId = "delete-test-session"
        db.sessionDao().insertSession(session(sessionId, "COMPLETED"))
        db.observationDao().insertObservation(
            ObservationEntity(
                sessionId = sessionId,
                sequenceNumber = 1L,
                timestampUtcMs = 1L,
                type = "TEST",
                provider = "TEST",
                rawPayloadJson = "{}"
            )
        )
        db.pendingObservationDao().enqueue(
            PendingObservationEntity(
                sessionId = sessionId,
                sequenceNumber = 2L,
                timestampUtcMs = 2L,
                timestampDomain = "UTC",
                source = "TEST",
                technology = "TEST",
                type = "TEST",
                provider = "TEST",
                rawPayloadJson = "{}",
                capabilityState = "AVAILABLE",
                evidenceStatus = "OBSERVED",
                provenance = "TEST"
            )
        )

        assertTrue(repository.deleteSession(sessionId))
        assertNull(db.sessionDao().getSession(sessionId))
        assertEquals(0, db.observationDao().countForSession(sessionId))
        assertEquals(0, db.pendingObservationDao().count(sessionId))
    }

    @Test
    fun deleteActiveSession_isRejectedWithoutChangingSessionOrObservations() = runBlocking {
        val sessionId = "active-delete-test-session"
        db.sessionDao().insertSession(session(sessionId, "RECORDING"))
        db.observationDao().insertObservation(
            ObservationEntity(
                sessionId = sessionId,
                sequenceNumber = 1L,
                timestampUtcMs = 1L,
                type = "TEST",
                provider = "TEST",
                rawPayloadJson = "{}"
            )
        )

        assertFalse(repository.deleteSession(sessionId))
        assertEquals("RECORDING", db.sessionDao().getSession(sessionId)?.lifecycleState)
        assertEquals(1, db.observationDao().countForSession(sessionId))
    }

    private fun session(sessionId: String, lifecycleState: String) = SessionEntity(
        sessionId = sessionId,
        startTimeMs = 1L,
        lifecycleState = lifecycleState
    )
}
