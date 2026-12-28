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
    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    abstract suspend fun bookmark(entry: InspectorBookmark)

    @Query("SELECT elapsedMs FROM inspector_bookmark WHERE passId = :pass ORDER BY elapsedMs")
    abstract fun bookmarks(pass: String): Flow<List<Long>>

    @androidx.room.Delete abstract suspend fun remove(entry: InspectorBookmark)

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

@Entity(tableName = "inspector_bookmark", primaryKeys = ["passId", "elapsedMs"])
data class InspectorBookmark(val passId: String, val elapsedMs: Long)

@Database(entities = [GovernorEntry::class, InspectorBookmark::class], version = 2, exportSchema = true,
    autoMigrations = [androidx.room.AutoMigration(from = 1, to = 2)])
abstract class SatScopeDatabase : RoomDatabase() {
    abstract fun governorLog(): GovernorLog
}
