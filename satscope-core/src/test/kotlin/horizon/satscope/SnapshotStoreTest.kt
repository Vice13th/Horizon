package horizon.satscope

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.Executors
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SnapshotStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun alignAndClampAtBothEnds() {
        assertEquals(0L, SnapshotStore.startMs(0))
        assertEquals(0L, SnapshotStore.startMs(5049))
        assertEquals(100L, SnapshotStore.startMs(5050))
        assertEquals(895000L, SnapshotStore.startMs(900001))
        assertEquals(1790000L, SnapshotStore.startMs(1800000))
    }

    @Test fun persistedWindowReopensAndMatchesExpectedFft() {
        assumeTrue(System.getProperty("os.name") == "Linux")
        val store = SnapshotStore(folder.root)
        store.save(900050)
        val dir = File(folder.root, InspectorPass.ID)
        assertEquals(480000L, dir.listFiles()!!.single().length())
        val reopened = SnapshotStore(folder.root)
        assertEquals(listOf(900050L), reopened.cursors())
        val rows = reopened.replay(900050)
        assertTrue(rows.isDirect && rows.isReadOnly)
        assertEquals(100 * 1024, rows.remaining())
        assertEquals(Spectrum.fft(Spectrum.iq(895100L * 12, 120000)), rows)
        store.remove(900050)
        assertTrue(reopened.cursors().isEmpty())
        assertThrows(IllegalStateException::class.java) { reopened.replay(900050) }
    }

    @Test fun changedAndTruncatedSamplesCannotReachFft() {
        assumeTrue(System.getProperty("os.name") == "Linux")
        val store = SnapshotStore(folder.root)
        store.save(0)
        val file = File(folder.root, InspectorPass.ID).listFiles()!!.single()
        RandomAccessFile(file, "rw").use {
            val value = it.read()
            it.seek(0)
            it.write(value xor 1)
        }
        assertThrows(IllegalStateException::class.java) { store.replay(0) }
        file.writeBytes(ByteArray(8))
        assertThrows(IllegalStateException::class.java) { store.replay(0) }
        store.remove(0)
        assertTrue(store.cursors().isEmpty())
    }

    @Test fun concurrentStoresRespectLimitWithoutEviction() {
        assumeTrue(System.getProperty("os.name") == "Linux")
        val store = SnapshotStore(folder.root)
        val pool = Executors.newFixedThreadPool(3)
        try {
            val writes = (1..SnapshotStore.LIMIT).map { n ->
                pool.submit { SnapshotStore(folder.root).save(n * 10000L) }
            }
            writes.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }
        store.save(10000)
        assertThrows(IllegalStateException::class.java) { store.save(0) }
        assertEquals((1..12).map { it * 10000L }, store.cursors())
        assertEquals(12, File(folder.root, InspectorPass.ID).listFiles()!!.size)
        store.remove(10000)
        store.save(0)
        assertEquals(0L, store.cursors().first())
    }
}
