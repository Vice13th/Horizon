package horizon.satscope

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.StringWriter

class InspectorPassTest {
    @Test fun replayKeepsPassCoordinatesAcrossGapsZoomAndCsv() {
        assumeTrue(System.getProperty("os.name") == "Linux")
        val begin = SnapshotStore.startMs(602000)
        val rows = Spectrum.fft(Spectrum.iq(begin * 12, Spectrum.MAX_SAMPLES))
        val data = InspectorPass(rows, begin)
        val view = data.interval.zoom(600000, 2000, data.interval)
        assertEquals(TimeViewport(2000, 4000), data.spectrumWindow(TimeViewport(599000, 601000)))
        assertNotNull(data.bus.interpolate(599900))
        assertNull(data.bus.interpolate(600000))
        assertNotNull(data.signal.interpolate(600000))
        assertEquals(data.peakDbfs(600000), data.signal.interpolate(600000)!!, 0.0)
        val out = StringWriter()
        data.export(view, out)
        assertTrue("600000,RF_PEAK" in out.toString())
        assertFalse("600000,TX_TEMP" in out.toString())
        assertThrows(IllegalArgumentException::class.java) { data.spectrumWindow(InspectorPass.bounds) }
        assertThrows(IllegalArgumentException::class.java) { InspectorPass(rows, 1790100) }
    }

    @Test fun eitherPaneSelectsSameSampleAndExportPreservesTelemetryGaps() {
        assumeTrue(System.getProperty("os.name") == "Linux")
        val pass = InspectorPass(Spectrum.generate())
        val initial = Timeline(InspectorPass.bounds, 0)
        val a = initial.scrub(.5)
        val b = a.zoom(.5, 2000, initial.view).scrub(.5)
        assertEquals(a.cursorMillis, b.cursorMillis)
        assertEquals(pass.peakDbfs(a.cursorMillis), pass.signal.interpolate(b.cursorMillis)!!, 0.0)
        assertEquals(3000.0, pass.peakHz(0), 12.0)
        assertTrue(pass.peakDbfs(900000) < pass.peakDbfs(0) - 12)
        assertTrue(pass.bus.interpolate(900000)!! < 3.7)
        val csv = StringWriter()
        pass.export(TimeViewport(599900,600000), csv)
        assertEquals(7, csv.toString().lines().count { it.isNotBlank() })
        assertFalse("600000,VBAT_BUS" in csv.toString())
        assertTrue("600000,RF_OFFSET" in csv.toString())
    }
}
