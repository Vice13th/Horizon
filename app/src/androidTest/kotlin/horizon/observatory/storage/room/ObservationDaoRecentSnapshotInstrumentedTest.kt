package horizon.observatory.storage.room

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ObservationDaoRecentSnapshotInstrumentedTest {
    private lateinit var db: AppDatabase

    @Before
    fun open() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun recentSnapshot_is_bounded_and_keeps_newest_sequences_descending() = runBlocking {
        val dao = db.observationDao()
        val sessionId = "test-session"
        db.sessionDao().insertSession(
            horizon.observatory.storage.entity.SessionEntity(
                sessionId = sessionId,
                startTimeMs = 1L,
                lifecycleState = "RECORDING",
                deviceManufacturer = "TEST",
                deviceModel = "TEST",
                androidVersion = "TEST",
                sdkVersion = 1,
                applicationVersion = "TEST"
            )
        )
        repeat(5) { index ->
            dao.insertObservation(
                horizon.observatory.storage.entity.ObservationEntity(
                    sessionId = sessionId,
                    sequenceNumber = (index + 1).toLong(),
                    timestampUtcMs = (index + 1).toLong(),
                    monotonicTimestampNs = null,
                    ingestionMonotonicTimestampNs = null,
                    source = "TEST",
                    technology = "TEST",
                    type = "TEST",
                    provider = "TEST",
                    rawPayloadJson = "{}",
                    normalizedPayloadJson = "{}",
                    capabilityState = "TEST",
                    evidenceStatus = "OBSERVED",
                    provenance = "TEST",
                    timestampDomain = "UNKNOWN",
                    timestampUncertaintyNs = null
                )
            )
        }
        assertEquals(listOf(5L, 4L, 3L), dao.getRecentObservationsSnapshot(sessionId, 3).map { it.sequenceNumber })
    }

    @Test
    fun repository_recentSnapshot_reverses_newest_rows_to_ascending_order() = runBlocking {
        val dao = db.observationDao()
        val sessionId = "repository-test-session"
        db.sessionDao().insertSession(
            horizon.observatory.storage.entity.SessionEntity(
                sessionId = sessionId,
                startTimeMs = 1L,
                lifecycleState = "RECORDING",
                deviceManufacturer = "TEST",
                deviceModel = "TEST",
                androidVersion = "TEST",
                sdkVersion = 1,
                applicationVersion = "TEST"
            )
        )
        repeat(5) { index ->
            dao.insertObservation(
                horizon.observatory.storage.entity.ObservationEntity(
                    sessionId = sessionId,
                    sequenceNumber = (index + 1).toLong(),
                    timestampUtcMs = (index + 1).toLong(),
                    monotonicTimestampNs = null,
                    ingestionMonotonicTimestampNs = null,
                    source = "TEST",
                    technology = "TEST",
                    type = "TEST",
                    provider = "TEST",
                    rawPayloadJson = "{}",
                    normalizedPayloadJson = "{}",
                    capabilityState = "TEST",
                    evidenceStatus = "OBSERVED",
                    provenance = "TEST",
                    timestampDomain = "UNKNOWN",
                    timestampUncertaintyNs = null
                )
            )
        }
        val repository = horizon.observatory.storage.repository.SessionRepositoryImpl(db.sessionDao(), dao)
        assertEquals(listOf(3L, 4L, 5L), repository.getRecentObservationsSnapshot(sessionId, 3).map { it.sequenceNumber })
    }

    @Test
    fun persistedLogQueryKeepsEventsIndependentOfRawWindowAndCapsAtNewestLimit() = runBlocking {
        val dao = db.observationDao()
        val sessionId = "independent-log-session"
        insertSession(sessionId)
        repeat(240) { index ->
            insertObservation(dao, sessionId, (index + 1).toLong(), "SYSTEM_EVENT", null)
        }
        repeat(600) { index ->
            insertObservation(dao, sessionId, (index + 241).toLong(), "GNSS_RAW_MEASUREMENT", null)
        }

        val repository = horizon.observatory.storage.repository.SessionRepositoryImpl(db.sessionDao(), dao)
        val recentAnalysisWindow = repository.getRecentObservationsSnapshot(sessionId, 512)
        val persistedLogEvents = repository.observeRecentLogEvents(sessionId, 200).first()

        assertEquals(512, recentAnalysisWindow.size)
        assertEquals(0, recentAnalysisWindow.count { it.type == "SYSTEM_EVENT" })
        assertEquals(200, persistedLogEvents.size)
        assertEquals((41L..240L).toList(), persistedLogEvents.map { it.sequenceNumber })
        assertEquals(setOf("SYSTEM_EVENT"), persistedLogEvents.map { it.type }.toSet())
    }

    @Test
    fun repository_recentWindowSnapshot_returns_only_in_range_same_session_clock_context() = runBlocking {
        val dao = db.observationDao()
        val sessionId = "clock-context-session"
        insertSession(sessionId)
        insertSession("other-clock-context-session")

        insertObservation(dao, sessionId, 1L, "GNSS_CLOCK", 250L)
        insertObservation(dao, sessionId, 2L, "GNSS_CLOCK", 350L)
        insertObservation(dao, sessionId, 3L, "GNSS_CLOCK", 150L)
        insertObservation(dao, sessionId, 4L, "GNSS_CLOCK", 180L)
        insertObservation(dao, sessionId, 5L, "GNSS_RAW_MEASUREMENT", 200L)
        insertObservation(dao, sessionId, 6L, "GNSS_CLOCK", 300L)
        insertObservation(dao, sessionId, 7L, "GNSS_RAW_MEASUREMENT", 400L)
        insertObservation(dao, sessionId, 8L, "GNSS_CLOCK", 420L)
        insertObservation(dao, "other-clock-context-session", 1L, "GNSS_CLOCK", 250L)

        val snapshot = horizon.observatory.storage.repository.SessionRepositoryImpl(db.sessionDao(), dao)
            .getRecentObservationWindowSnapshot(sessionId, 5)

        assertEquals(listOf(4L, 5L, 6L, 7L, 8L), snapshot.windowRows.map { it.sequenceNumber })
        assertEquals(listOf(1L, 2L), snapshot.clockContextRows.map { it.sequenceNumber })
        assertEquals(listOf(250L, 350L), snapshot.clockContextRows.map { it.monotonicTimestampNs })
        assertEquals(5, snapshot.windowRows.size)
    }

    @Test
    fun repository_recentWindowSnapshot_returns_empty_context_when_window_has_no_timed_raw_measurements() = runBlocking {
        val dao = db.observationDao()
        val sessionId = "clock-context-without-raw-session"
        insertSession(sessionId)
        insertObservation(dao, sessionId, 1L, "GNSS_CLOCK", 100L)
        insertObservation(dao, sessionId, 2L, "GNSS_RAW_MEASUREMENT", null)
        insertObservation(dao, sessionId, 3L, "GNSS_CLOCK", 200L)

        val snapshot = horizon.observatory.storage.repository.SessionRepositoryImpl(db.sessionDao(), dao)
            .getRecentObservationWindowSnapshot(sessionId, 3)

        assertEquals(listOf(1L, 2L, 3L), snapshot.windowRows.map { it.sequenceNumber })
        assertEquals(emptyList<Long>(), snapshot.clockContextRows.map { it.sequenceNumber })
    }

    private suspend fun insertSession(sessionId: String) {
        db.sessionDao().insertSession(
            horizon.observatory.storage.entity.SessionEntity(
                sessionId = sessionId,
                startTimeMs = 1L,
                lifecycleState = "RECORDING",
                deviceManufacturer = "TEST",
                deviceModel = "TEST",
                androidVersion = "TEST",
                sdkVersion = 1,
                applicationVersion = "TEST"
            )
        )
    }

    private suspend fun insertObservation(
        dao: ObservationDao,
        sessionId: String,
        sequenceNumber: Long,
        type: String,
        monotonicTimestampNs: Long?
    ) {
        dao.insertObservation(
            horizon.observatory.storage.entity.ObservationEntity(
                sessionId = sessionId,
                sequenceNumber = sequenceNumber,
                timestampUtcMs = sequenceNumber,
                monotonicTimestampNs = monotonicTimestampNs,
                ingestionMonotonicTimestampNs = null,
                source = "TEST",
                technology = "TEST",
                type = type,
                provider = "TEST",
                rawPayloadJson = "{}",
                normalizedPayloadJson = "{}",
                capabilityState = "TEST",
                evidenceStatus = "OBSERVED",
                provenance = "TEST",
                timestampDomain = "UNKNOWN",
                timestampUncertaintyNs = null
            )
        )
    }

}
