package horizon.observatory.satscope

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import horizon.satscope.InspectorPass
import horizon.satscope.SnapshotStore
import horizon.satscope.Spectrum
import horizon.satscope.TimeViewport
import horizon.satscope.Timeline
import java.io.ByteArrayOutputStream
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import horizon.satscope.ContinuityReplay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SatScopeDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun inspectorSignalAndBookmarks() {
        val pass = InspectorPass(Spectrum.generate())
        assertTrue(pass.peakDbfs(900000) < pass.peakDbfs(0) - 12)
        assertNull(pass.bus.interpolate(605000))
        val db = Room.inMemoryDatabaseBuilder(context, SatScopeDatabase::class.java).build()
        try {
            runBlocking {
                val dao = db.governorLog()
                val mark = InspectorBookmark(InspectorPass.ID, 900000)
                dao.bookmark(mark)
                dao.bookmark(mark)
                assertEquals(listOf(900000L), dao.bookmarks(mark.passId).first())
                dao.remove(mark)
                assertTrue(dao.bookmarks(mark.passId).first().isEmpty())
            }
        } finally {
            db.close()
        }
    }

    @Test fun pngPreservesZoomedCursorAndWaterfallDuringTelemetryGap() {
        val pass = InspectorPass(Spectrum.generate())
        val selection = Timeline(TimeViewport(603000, 611000), 605000, false)
        val stream = ByteArrayOutputStream()
        writeInspectorPng(pass, selection, true, true, stream)
        val bitmap = checkNotNull(BitmapFactory.decodeByteArray(stream.toByteArray(), 0, stream.size()))
        try {
            assertEquals(1600, bitmap.width)
            assertEquals(1000, bitmap.height)
            // Quarter of the selected interval, despite the missing telemetry.
            for (y in listOf(270, 725)) {
                assertEquals(Color.WHITE, bitmap.getPixel(460, y))
                assertNotEquals(Color.WHITE, bitmap.getPixel(800, y))
            }
            assertTrue((550..900).map { bitmap.getPixel(500, it) }.distinct().size > 8)
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun snapshotReplayMatchesInspectorAfterReopen() {
        val root = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "clips").toFile()
        try {
            val cursor = 602037L
            SnapshotStore(root).save(cursor)
            val store = SnapshotStore(root)
            assertEquals(listOf(cursor), store.cursors())
            val start = SnapshotStore.startMs(cursor)
            val clip = InspectorPass(store.replay(cursor), start)
            assertEquals(TimeViewport(597000, 607000), clip.interval)
            val full = Spectrum.generate()
            full.position((start / Spectrum.ROW_MS).toInt() * Spectrum.BINS)
            full.limit(full.position() + 100 * Spectrum.BINS)
            assertEquals(full, clip.rows)
            assertNull(clip.bus.interpolate(cursor))
            val image = ByteArrayOutputStream()
            writeInspectorPng(clip, Timeline(clip.interval, cursor, false), true, true, image)
            assertTrue(image.size() > 1024)
            store.remove(cursor)
            assertTrue(store.cursors().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun replayOnDevice() {
        repeat(3) {
            val result = ContinuityReplay.run(context.cacheDir)
            Log.i("SatScopeQA", result.toString())
            assertEquals(8, result.frames)
            assertEquals(404900L, result.samples)
            assertEquals(7, result.rateSegments)
        }
    }

    @Test fun thermalSourceCanSubscribeReadAndClose() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        AndroidThermalSource(context).use { sensor ->
            val conditions = sensor.read()
            Log.i("SatScopeQA", conditions.toString())
            val power = context.getSystemService(android.os.PowerManager::class.java)
            if (runCatching { power?.currentThermalStatus }.getOrNull() != null) {
                assertNotNull(conditions.thermalStatus)
            }
            conditions.thermalStatus?.let { assertTrue(it in 0..6) }
            conditions.headroom?.let { assertTrue(it.isFinite() && it >= 0f) }
            conditions.batteryPercent?.let { assertTrue(it in 0..100) }
        }
    }

    @Test fun boundedDecisionLog() {
        val db = Room.inMemoryDatabaseBuilder(context, SatScopeDatabase::class.java).build()
        try {
            runBlocking {
                val dao = db.governorLog()
                repeat(515) { index ->
                    dao.record(GovernorEntry(0, index.toLong(), index.toLong(), "AUTO", 0, 1, "test", 2400000, null))
                }
                val entries = dao.recent().first()
                assertEquals(8, entries.size)
                assertEquals(514L, entries.first().utcMillis)
                assertNull(entries.first().achievedHz)
                db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM governor_log").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(512, it.getInt(0))
                }
            }
        } finally {
            db.close()
        }
    }
}
