package horizon.observatory.export

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportEngineTest {
    @Test
    fun acceptsTheExistingPerStatusRowLimitAndRejectsTheNextValue() {
        assertTrue(GnssExportSafetyPolicy.isStatusRowAllowed(0))
        assertTrue(GnssExportSafetyPolicy.isStatusRowAllowed(2_000))
        assertFalse(GnssExportSafetyPolicy.isStatusRowAllowed(2_001))
        assertFalse(GnssExportSafetyPolicy.isStatusRowAllowed(-1))
    }

}
