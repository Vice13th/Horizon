package horizon.observatory.export

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import horizon.observatory.storage.entity.SessionEntity
import horizon.observatory.storage.repository.SessionRepository
import horizon.observatory.storage.repository.SessionRepositoryImpl
import horizon.observatory.storage.room.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Exercises deterministic export failures and verifies that no private or published artifacts remain. */
@RunWith(AndroidJUnit4::class)
class ExportEngineFailureCleanupInstrumentedTest {
    @Test
    fun repositoryFailureAfterSpoolCreationReturnsFailedAndRemovesExportArtifacts() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val sessionId = syntheticSessionId()
        var spoolWasPresentAtFailure = false

        try {
            insertCompletedSession(db, sessionId)
            val backingRepository = SessionRepositoryImpl(db.sessionDao(), db.observationDao())
            val failingRepository = object : SessionRepository by backingRepository {
                override suspend fun getObservationPage(
                    sessionId: String,
                    afterSequence: Long,
                    limit: Int
                ): List<horizon.observatory.storage.entity.ObservationEntity> {
                    val tempDirs = context.cacheDir.listFiles()
                        .orEmpty()
                        .filter { it.name.startsWith("export_tmp_$sessionId") }
                    spoolWasPresentAtFailure = tempDirs.any {
                        it.isDirectory && File(it, "gnss-correlation-spool.sqlite").isFile
                    }
                    throw IllegalStateException("synthetic repository page failure")
                }
            }

            val result = ExportEngine(context, failingRepository).exportSession(sessionId)

            assertTrue("Failure must occur after the private spool has been created", spoolWasPresentAtFailure)
            assertTrue("Repository failures must produce an explicit Failed result", result is ExportEngine.ExportResult.Failed)
            result as ExportEngine.ExportResult.Failed
            assertEquals("exception", result.stage)
            assertTrue(result.reason.contains("synthetic repository page failure"))
            assertNoExportArtifacts(context, sessionId)
        } finally {
            db.close()
        }
    }

    @Test
    fun cacheDirectoryCreationFailureReturnsFailedWithoutPublishingArchive() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val sessionId = syntheticSessionId()
        val cacheBlocker = File(context.filesDir, "synthetic-cache-blocker-${UUID.randomUUID()}")

        try {
            insertCompletedSession(db, sessionId)
            assertTrue("Synthetic blocker must be created", cacheBlocker.writeText("not a directory").let { cacheBlocker.isFile })
            val noCacheContext = object : ContextWrapper(context) {
                override fun getCacheDir(): File = cacheBlocker
            }

            val result = ExportEngine(
                noCacheContext,
                SessionRepositoryImpl(db.sessionDao(), db.observationDao())
            ).exportSession(sessionId)

            assertTrue("Cache directory creation failure must produce an explicit Failed result", result is ExportEngine.ExportResult.Failed)
            result as ExportEngine.ExportResult.Failed
            assertEquals("exception", result.stage)
            assertTrue(result.reason.contains("Unable to create export temp directory"))
            assertFalse("Failed export must not publish an archive", publishedArchive(context, sessionId).exists())
            assertTrue("The synthetic cache blocker must not be changed", cacheBlocker.isFile)
        } finally {
            cacheBlocker.delete()
            db.close()
        }
    }

    private suspend fun insertCompletedSession(db: AppDatabase, sessionId: String) {
        db.sessionDao().insertSession(
            SessionEntity(
                sessionId = sessionId,
                startTimeMs = 1_797_000_000_000L,
                endTimeMs = 1_797_000_002_000L,
                lifecycleState = "COMPLETED",
                deviceManufacturer = "TEST",
                deviceModel = "SYNTHETIC",
                androidVersion = "TEST",
                sdkVersion = 1,
                applicationVersion = "export-failure-test",
                schemaVersion = 7
            )
        )
    }

    private fun assertNoExportArtifacts(context: Context, sessionId: String) {
        val tempDirs = context.cacheDir.listFiles()
            .orEmpty()
            .filter { it.name.startsWith("export_tmp_$sessionId") }
        assertTrue("Private export directories must be removed", tempDirs.isEmpty())
        val exportsDir = publishedArchive(context, sessionId).parentFile
        val matchingArchives = exportsDir?.listFiles()
            .orEmpty()
            .filter { it.name.contains(sessionId) }
        assertTrue("No archive or temporary ZIP may be published after failure", matchingArchives.isEmpty())
    }

    private fun publishedArchive(context: Context, sessionId: String): File {
        val exportsBase = context.getExternalFilesDir(null) ?: context.filesDir
        return File(File(exportsBase, "exports"), "horizon_session_$sessionId.zip")
    }

    private fun syntheticSessionId(): String = "failure${UUID.randomUUID().toString().replace("-", "")}"
}
