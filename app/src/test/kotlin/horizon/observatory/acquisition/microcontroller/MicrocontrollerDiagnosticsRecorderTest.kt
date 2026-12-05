package horizon.observatory.acquisition.microcontroller

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicrocontrollerDiagnosticsRecorderTest {
    @Test
    fun persistsRedactedEventsAndExportsReadableZip() {
        val dir = Files.createTempDirectory("mcu-diagnostics").toFile()
        try {
            val recorder = MicrocontrollerDiagnosticsRecorder(dir, maxBytes = 4096, clockMillis = { 123L })
            recorder.record("usb", "connected", "port USB-TEST-1, ssid=TEST-NETWORK, password=example-password, token=TEST-TOKEN, ip=192.0.2.1")
            val zip = ByteArrayOutputStream()
            recorder.exportZip(zip)
            val entries = mutableMapOf<String, String>()
            ZipInputStream(zip.toByteArray().inputStream()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    entries[entry.name] = input.readBytes().decodeToString()
                }
            }
            assertTrue(entries.containsKey("events.jsonl"))
            assertTrue(entries.getValue("events.jsonl").contains("connected"))
            assertTrue(entries.getValue("events.jsonl").endsWith("\n"))
            listOf("TEST-NETWORK", "example-password", "TEST-TOKEN", "192.0.2.1", "USB-TEST-1").forEach {
                assertFalse("leaked $it", entries.getValue("events.jsonl").contains(it))
            }
            assertTrue(entries.containsKey("report.txt"))
            assertTrue(entries.getValue("report.txt").contains("Events retained: 1"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun capsPersistentStorageAndReportsRetainedCount() {
        val dir = Files.createTempDirectory("mcu-diagnostics-cap").toFile()
        try {
            val recorder = MicrocontrollerDiagnosticsRecorder(dir, maxBytes = 900)
            repeat(40) { recorder.record("serial", "rx", "event-$it " + "x".repeat(80)) }
            assertTrue(dir.walkTopDown().filter { it.isFile }.sumOf(File::length) <= 900L)
            assertTrue(recorder.eventCount() in 2 until 40)
        } finally {
            dir.deleteRecursively()
        }
    }
}