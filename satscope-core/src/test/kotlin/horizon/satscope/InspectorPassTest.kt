package horizon.satscope

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.StringWriter

class InspectorPassTest {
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
