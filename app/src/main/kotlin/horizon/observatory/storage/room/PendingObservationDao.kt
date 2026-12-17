package horizon.observatory.storage.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import horizon.observatory.storage.entity.PendingObservationEntity

@Dao
interface PendingObservationDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(observation: PendingObservationEntity): Long

    @Query("SELECT * FROM pending_observations WHERE sessionId = :sessionId ORDER BY sequenceNumber ASC LIMIT :limit")
    suspend fun peekBatch(sessionId: String, limit: Int): List<PendingObservationEntity>

    @Query("DELETE FROM pending_observations WHERE sessionId = :sessionId AND sequenceNumber IN (:sequenceNumbers)")
    suspend fun deleteBatch(sessionId: String, sequenceNumbers: List<Long>): Int

    @Query("SELECT COUNT(*) FROM pending_observations WHERE sessionId = :sessionId")
    suspend fun count(sessionId: String): Int
}
