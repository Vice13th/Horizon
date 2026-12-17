package horizon.observatory.storage.queue

import androidx.room.withTransaction
import horizon.observatory.domain.model.RawObservation
import horizon.observatory.storage.repository.toObservationEntity
import horizon.observatory.storage.repository.toPendingEntity
import horizon.observatory.storage.room.AppDatabase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface ObservationPersistenceQueue {
    suspend fun enqueue(sessionId: String, observation: RawObservation)
    suspend fun drain(sessionId: String): Int
    suspend fun pendingCount(sessionId: String): Int
}

/**
 * Room-backed handoff queue. Enqueue is durable before the producer can report success.
 * Drain moves a bounded ordered batch to the immutable evidence table and deletes those queue
 * rows in the same Room transaction, so a process death cannot split a batch between the tables.
 */
class RoomObservationPersistenceQueue(
    private val database: AppDatabase
) : ObservationPersistenceQueue {
    private val drainMutex = Mutex()

    override suspend fun enqueue(sessionId: String, observation: RawObservation) {
        val inserted = database.pendingObservationDao().enqueue(observation.toPendingEntity(sessionId))
        check(inserted != -1L) {
            "Duplicate pending observation sequence: session=$sessionId sequence=${observation.sequenceNumber}"
        }
    }

    override suspend fun drain(sessionId: String): Int = drainMutex.withLock {
        var drained = 0
        while (true) {
            val didDrain = database.withTransaction {
                val pending = database.pendingObservationDao().peekBatch(sessionId, DRAIN_BATCH_SIZE)
                if (pending.isEmpty()) return@withTransaction 0

                val inserted = database.observationDao().insertObservations(
                    pending.map { it.toObservationEntity() }
                )
                check(inserted.size == pending.size) {
                    "Observation batch insert returned an unexpected result count for session=$sessionId"
                }
                pending.zip(inserted).forEach { (observation, rowId) ->
                    if (rowId == -1L) {
                        check(database.observationDao().countBySessionSequence(sessionId, observation.sequenceNumber) == 1) {
                            "Pending observation collided with missing evidence row: $sessionId/${observation.sequenceNumber}"
                        }
                    }
                }
                val deleted = database.pendingObservationDao().deleteBatch(
                    sessionId,
                    pending.map { it.sequenceNumber }
                )
                check(deleted == pending.size) {
                    "Pending observation batch delete failed for session=$sessionId expected=${pending.size} actual=$deleted"
                }
                pending.size
            }
            if (didDrain == 0) break
            drained += didDrain
        }
        if (drained > 0) {
            // Room normally refreshes invalidation at transaction end. Keep this explicit because
            // the live UI audit demonstrated a missed observable-query emission in this runtime.
            database.invalidationTracker.refreshAsync()
        }
        drained
    }

    override suspend fun pendingCount(sessionId: String): Int =
        database.pendingObservationDao().count(sessionId)

    private companion object {
        const val DRAIN_BATCH_SIZE = 128
    }
}
