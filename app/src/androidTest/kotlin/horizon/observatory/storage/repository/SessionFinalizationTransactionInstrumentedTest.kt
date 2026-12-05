package horizon.observatory.storage.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import horizon.observatory.storage.entity.SessionEntity
import horizon.observatory.storage.room.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionFinalizationTransactionInstrumentedTest {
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
    fun finalizeSession_commitsFinalDiagnosticsAndCompletedStateTogether() = runBlocking {
        val sessionId = insertStoppingSession()
        val finalizedMetadata = """{"unrelated":"preserved","gnssDeliveryDiagnostics":{"state":"FINALIZED","countsComplete":true}}"""

        repository.closeSessionWithDeviceMetadata(sessionId, finalizedMetadata)

        val closed = db.sessionDao().getSession(sessionId)!!
        assertEquals("COMPLETED", closed.lifecycleState)
        assertNotNull(closed.endTimeMs)
        assertEquals(finalizedMetadata, closed.deviceMetadataJson)
    }

    @Test
    fun closeFailure_rollsBackFinalDiagnosticsMetadataUpdate() = runBlocking {
        val sessionId = insertStoppingSession()
        val originalMetadata = """{"unrelated":"preserved","gnssDeliveryDiagnostics":{"state":"FINALIZATION_INCOMPLETE","countsComplete":false}}"""
        db.sessionDao().updateDeviceMetadata(sessionId, originalMetadata)
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_session_close BEFORE UPDATE OF lifecycleState ON sessions " +
                "WHEN NEW.lifecycleState = 'COMPLETED' " +
                "BEGIN SELECT RAISE(ABORT, 'injected session close failure'); END"
        )

        var failed = false
        try {
            repository.closeSessionWithDeviceMetadata(
                sessionId,
                """{"unrelated":"preserved","gnssDeliveryDiagnostics":{"state":"FINALIZED","countsComplete":true}}"""
            )
        } catch (expected: RuntimeException) {
            failed = true
        } finally {
            db.openHelper.writableDatabase.execSQL("DROP TRIGGER IF EXISTS fail_session_close")
        }

        assertEquals(true, failed)
        val unchanged = db.sessionDao().getSession(sessionId)!!
        assertEquals("STOPPING", unchanged.lifecycleState)
        assertEquals("injected failure must roll back metadata", originalMetadata, unchanged.deviceMetadataJson)
        assertEquals(null, unchanged.endTimeMs)
    }

    private suspend fun insertStoppingSession(): String {
        val sessionId = "finalizer-test-${System.nanoTime()}"
        db.sessionDao().insertSession(
            SessionEntity(
                sessionId = sessionId,
                startTimeMs = 1L,
                lifecycleState = "STOPPING",
                deviceManufacturer = "TEST",
                deviceModel = "TEST",
                androidVersion = "TEST",
                sdkVersion = 36,
                applicationVersion = "TEST"
            )
        )
        return sessionId
    }
}
