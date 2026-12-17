package horizon.observatory.storage.room

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import horizon.observatory.storage.entity.ObservationEntity
import kotlinx.coroutines.flow.Flow

data class ObservationTypeCount(
    val type: String,
    @ColumnInfo(name = "observationCount") val observationCount: Int
)

data class ObservationWindowSnapshot(
    val windowRows: List<ObservationEntity>,
    val clockContextRows: List<ObservationEntity>
)

@Dao
interface ObservationDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertObservation(observation: ObservationEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertObservations(observations: List<ObservationEntity>): List<Long>

    @Query("SELECT * FROM observations WHERE sessionId = :sessionId ORDER BY sequenceNumber ASC")
    fun getObservationsOrderedForSession(sessionId: String): Flow<List<ObservationEntity>>

    @Query("SELECT * FROM observations WHERE sessionId = :sessionId ORDER BY sequenceNumber ASC")
    suspend fun getObservationsSnapshot(sessionId: String): List<ObservationEntity>

    /** Ordered keyset paging keeps long-session exports independent of total observation count. */
    @Query("SELECT * FROM observations WHERE sessionId = :sessionId AND sequenceNumber > :afterSequence ORDER BY sequenceNumber ASC LIMIT :limit")
    suspend fun getObservationPage(sessionId: String, afterSequence: Long, limit: Int): List<ObservationEntity>

    @Query("SELECT * FROM observations WHERE sessionId = :sessionId ORDER BY sequenceNumber DESC LIMIT :limit")
    suspend fun getRecentObservationsSnapshot(sessionId: String, limit: Int): List<ObservationEntity>

    @Query("SELECT DISTINCT type FROM observations WHERE sessionId = :sessionId")
    suspend fun getObservationTypesForSession(sessionId: String): List<String>

    @Query(
        """
        SELECT * FROM observations
        WHERE sessionId = :sessionId AND type = :type
        ORDER BY sequenceNumber DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentObservationsForType(
        sessionId: String,
        type: String,
        limit: Int
    ): List<ObservationEntity>

    /** Keeps a bounded history for every observed type so high-rate sources cannot evict rare evidence. */
    @Transaction
    suspend fun getRecentPanelSnapshot(
        sessionId: String,
        perTypeLimit: Int
    ): List<ObservationEntity> {
        require(perTypeLimit > 0) { "Per-type observation limit must be positive" }
        return getObservationTypesForSession(sessionId)
            .flatMap { type -> getRecentObservationsForType(sessionId, type, perTypeLimit) }
            .sortedBy { it.sequenceNumber }
    }

    /** Reads the visible suffix and its matching clock context atomically, without widening the visible rows. */
    @Transaction
    suspend fun getRecentObservationWindowSnapshot(sessionId: String, limit: Int): ObservationWindowSnapshot {
        require(limit > 0) { "Observation window limit must be positive" }
        val windowRows = getRecentObservationsSnapshot(sessionId, limit).asReversed()
        if (windowRows.isEmpty()) return ObservationWindowSnapshot(windowRows, emptyList())

        val measurementTimes = windowRows.asSequence()
            .filter { it.type == "GNSS_RAW_MEASUREMENT" }
            .mapNotNull { it.monotonicTimestampNs }
            .toList()
        if (measurementTimes.isEmpty()) return ObservationWindowSnapshot(windowRows, emptyList())

        val clockContextRows = getClockContextRowsForWindow(
            sessionId = sessionId,
            startMonotonicTimestampNs = measurementTimes.minOrNull()!!,
            endMonotonicTimestampNs = measurementTimes.maxOrNull()!!,
            windowSequenceNumbers = windowRows.map { it.sequenceNumber }
        )
        return ObservationWindowSnapshot(windowRows, clockContextRows)
    }

    @Query(
        """
        SELECT * FROM observations
        WHERE sessionId = :sessionId
          AND type = 'GNSS_CLOCK'
          AND monotonicTimestampNs >= :startMonotonicTimestampNs
          AND monotonicTimestampNs <= :endMonotonicTimestampNs
          AND sequenceNumber NOT IN (:windowSequenceNumbers)
        ORDER BY monotonicTimestampNs ASC, sequenceNumber ASC
        """
    )
    suspend fun getClockContextRowsForWindow(
        sessionId: String,
        startMonotonicTimestampNs: Long,
        endMonotonicTimestampNs: Long,
        windowSequenceNumbers: List<Long>
    ): List<ObservationEntity>

    @Query("SELECT type, COUNT(*) AS observationCount FROM observations WHERE sessionId = :sessionId GROUP BY type")
    suspend fun countByTypeForSession(sessionId: String): List<ObservationTypeCount>

    @Query("SELECT COUNT(*) FROM observations WHERE sessionId = :sessionId")
    suspend fun countForSession(sessionId: String): Int

    @Query("SELECT MIN(sequenceNumber) FROM observations WHERE sessionId = :sessionId")
    suspend fun minSequence(sessionId: String): Long?

    @Query("SELECT MAX(sequenceNumber) FROM observations WHERE sessionId = :sessionId")
    suspend fun maxSequence(sessionId: String): Long?

    @Query("SELECT COUNT(*) FROM observations WHERE sessionId = :sessionId AND sequenceNumber = :sequenceNumber")
    suspend fun countBySessionSequence(sessionId: String, sequenceNumber: Long): Int

    @Query("SELECT COUNT(*) FROM observations WHERE sessionId = :sessionId AND evidenceStatus = :status")
    suspend fun countByEvidenceStatus(sessionId: String, status: String): Int
}
