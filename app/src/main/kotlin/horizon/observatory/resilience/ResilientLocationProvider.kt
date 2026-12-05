package horizon.observatory.resilience

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.SystemClock

/**
 * Persists the latest snapshot as ONE schema-versioned JSON document (see [ResilientLocationCodec]).
 * Invalid snapshots are refused at publish time; unreadable stored payloads surface as CORRUPT, never
 * as "no snapshot" and never as a coordinate.
 */
class ResilientLocationStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Returns false (and stores nothing) when the snapshot violates the contract. */
    fun publish(snapshot: ResilientLocationSnapshot): Boolean {
        val encoded = try {
            ResilientLocationCodec.encode(snapshot)
        } catch (e: IllegalArgumentException) {
            return false
        }
        return prefs.edit().putString(KEY_SNAPSHOT, encoded).commit()
    }

    fun readResult(): SnapshotDecodeResult = ResilientLocationCodec.decode(prefs.getString(KEY_SNAPSHOT, null))

    /** Convenience for callers that only want a structurally valid snapshot; freshness is NOT checked. */
    fun read(): ResilientLocationSnapshot? = (readResult() as? SnapshotDecodeResult.Valid)?.snapshot

    fun clear() { prefs.edit().remove(KEY_SNAPSHOT).commit() }

    /** Test hook: stores an arbitrary payload verbatim (used to prove CORRUPT handling). */
    internal fun writeRawForTest(raw: String) { prefs.edit().putString(KEY_SNAPSHOT, raw).commit() }

    companion object {
        const val PATH_LATEST = "latest"
        private const val PREFS = "horizon_resilience_location"
        private const val KEY_SNAPSHOT = "latest_snapshot"

        /** Keep the exported provider and custom permission unique across debug/release installs. */
        fun authorityForPackage(packageName: String): String = "$packageName.resilient-location"

        fun readPermissionForPackage(packageName: String): String = "$packageName.permission.READ_RESILIENT_LOCATION"
    }
}

/**
 * Explicit Horizon API (NOT an Android system location provider, never a mock provider).
 * Contract: [ResilientLocationContract]. Read-only; protected by a signature-level package-specific permission,
 * so only clients signed with the same certificate can read location snapshots.
 */
class ResilientLocationProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val ctx = context ?: return null
        if (!isValidUri(uri, ctx.packageName)) return null

        val columns = projection?.let { requested ->
            val allowedColumns = ResilientLocationContract.COLUMNS.toSet()
            require(requested.all { it in allowedColumns }) {
                "Projection contains an unknown resilient location column"
            }
            require(requested.toSet().size == requested.size) {
                "Projection contains duplicate resilient location columns"
            }
            Array(requested.size) { requested[it] }
        } ?: ResilientLocationContract.COLUMNS

        val row = ResilientLocationContract.row(
            ResilientLocationStore(ctx).readResult(),
            SystemClock.elapsedRealtimeNanos()
        )
        val cursor = MatrixCursor(columns, 1)
        cursor.addRow(Array<Any?>(columns.size) { row[columns[it]] })
        return cursor
    }

    override fun getType(uri: Uri): String? {
        val ctx = context ?: return null
        return if (isValidUri(uri, ctx.packageName)) {
            "vnd.android.cursor.item/vnd.horizon.resilient-location"
        } else {
            null
        }
    }

    private fun isValidUri(uri: Uri, packageName: String): Boolean =
        uri.scheme == "content" &&
            uri.authority == ResilientLocationStore.authorityForPackage(packageName) &&
            uri.encodedPath == "/${ResilientLocationStore.PATH_LATEST}" &&
            uri.query == null &&
            uri.fragment == null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
