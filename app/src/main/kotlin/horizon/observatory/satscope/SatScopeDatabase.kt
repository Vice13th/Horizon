package horizon.observatory.satscope

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "governor_log")
data class GovernorEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val utcMillis: Long,
    val elapsedNanos: Long,
    val mode: String,
    val fromLevel: Int,
    val toLevel: Int,
    val triggerReason: String,
    val requestedHz: Int,
    val achievedHz: Int?,
)

@Dao
abstract class GovernorLog {
    @Insert protected abstract suspend fun insert(entry: GovernorEntry)

    @Query("DELETE FROM governor_log WHERE id NOT IN (SELECT id FROM governor_log ORDER BY id DESC LIMIT 512)")
    protected abstract suspend fun trim()

    @Transaction
    open suspend fun record(entry: GovernorEntry) {
        insert(entry)
        trim()
    }

    @Query("SELECT * FROM governor_log ORDER BY id DESC LIMIT 8")
    abstract fun recent(): Flow<List<GovernorEntry>>
}

@Database(entities = [GovernorEntry::class], version = 1, exportSchema = true)
abstract class SatScopeDatabase : RoomDatabase() {
    abstract fun governorLog(): GovernorLog
}
