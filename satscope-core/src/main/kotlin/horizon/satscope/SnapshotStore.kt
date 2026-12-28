package horizon.satscope

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

/** App-private synthetic replay only. Serialize all instances in this process on an IO worker. */
class SnapshotStore(root: File) {
    companion object {
        const val LIMIT = 12
        private const val SAMPLES = Spectrum.SAMPLE_RATE * 10
        private const val BYTES = SAMPLES * 4
        private val lock = Any()
        private val name = Regex("""(0|[1-9][0-9]{0,6})-[0-9a-f]{8}\.ci16""")

        fun startMs(cursorMs: Long): Long =
            ((cursorMs.coerceIn(5_000L, 1_795_000L) - 5_000L + 50L) / 100L) * 100L
    }

    private val dir = File(root, InspectorPass.ID)

    private fun files(): Map<Long, File> {
        if (!dir.exists()) return emptyMap()
        val entries = checkNotNull(dir.listFiles()) { "Cannot read snapshot directory" }
        return entries.mapNotNull { file ->
            val cursor = name.matchEntire(file.name)?.groupValues?.get(1)?.toLong() ?: return@mapNotNull null
            if (file.isFile && cursor <= InspectorPass.bounds.endEpochMillis) cursor to file else null
        }.toMap()
    }

    private fun fileFor(cursorMs: Long, iq: ByteBuffer): File {
        val crc = CRC32().apply { update(iq.duplicate()) }.value.toString(16).padStart(8, '0')
        return File(dir, "$cursorMs-$crc.ci16")
    }

    fun cursors(): List<Long> = synchronized(lock) { files().keys.sorted() }

    fun save(cursorMs: Long) = synchronized(lock) {
        require(cursorMs in 0..InspectorPass.bounds.endEpochMillis)
        val existing = files()
        check(cursorMs in existing || existing.size < LIMIT) { "Snapshot limit reached" }
        check(dir.isDirectory || dir.mkdirs()) { "Cannot create snapshot directory" }
        val iq = Spectrum.iq(startMs(cursorMs) * Spectrum.SAMPLE_RATE / 1000, SAMPLES)
        check(iq.remaining() == BYTES)
        val target = fileFor(cursorMs, iq)
        check(existing[cursorMs]?.let { it == target } != false) { "Remove the previous snapshot first" }
        // One reusable staging name bounds leftovers even after process death.
        val temp = File(dir, "pending.tmp")
        try {
            temp.outputStream().channel.use { channel ->
                while (iq.hasRemaining()) check(channel.write(iq) > 0)
                channel.force(true)
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp.toPath())
        }
        Unit
    }

    fun replay(cursorMs: Long): ByteBuffer = synchronized(lock) {
        val file = checkNotNull(files()[cursorMs]) { "Snapshot unavailable" }
        check(file.length() == BYTES.toLong()) { "Wrong snapshot length" }
        val iq = ByteBuffer.allocateDirect(BYTES).order(ByteOrder.LITTLE_ENDIAN)
        file.inputStream().use { input ->
            FileReplaySource(input.channel, listOf(Span(SAMPLES, Spectrum.SAMPLE_RATE))).use { source ->
                check(source.read(iq) == SAMPLES)
            }
        }
        check(file == fileFor(cursorMs, iq)) { "Snapshot CRC mismatch" }
        Spectrum.fft(iq)
    }

    fun remove(cursorMs: Long) = synchronized(lock) {
        files()[cursorMs]?.let { Files.deleteIfExists(it.toPath()) }
        Unit
    }
}
