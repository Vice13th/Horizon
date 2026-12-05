package horizon.observatory.export

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionExportEligibilityPolicyTest {
    @Test
    fun completedAndCrashClosedSessionsCanBeExported() {
        assertTrue(SessionExportEligibilityPolicy.canExportArchive("COMPLETED"))
        assertTrue(SessionExportEligibilityPolicy.canExportArchive("CRASH_CLOSED"))
    }

    @Test
    fun activeAndStoppingSessionsCannotBeExportedAsFinalSnapshots() {
        assertFalse(SessionExportEligibilityPolicy.canExportArchive("RECORDING"))
        assertFalse(SessionExportEligibilityPolicy.canExportArchive("STOPPING"))
    }

    @Test
    fun nonTerminalAndUnknownLifecycleStatesFailClosed() {
        assertFalse(SessionExportEligibilityPolicy.canExportArchive(null))
        assertFalse(SessionExportEligibilityPolicy.canExportArchive(""))
        assertFalse(SessionExportEligibilityPolicy.canExportArchive("   "))
        assertFalse(SessionExportEligibilityPolicy.canExportArchive("IDLE"))
        assertFalse(SessionExportEligibilityPolicy.canExportArchive("READY"))
        assertFalse(SessionExportEligibilityPolicy.canExportArchive("UNKNOWN"))
    }

    @Test
    fun fusionPackageRequiresAClosedSessionWithPersistedObservations() {
        assertTrue(SessionExportEligibilityPolicy.canExportFusionPackage("COMPLETED", 1))
        assertFalse(SessionExportEligibilityPolicy.canExportFusionPackage("COMPLETED", 0))
        assertFalse(SessionExportEligibilityPolicy.canExportFusionPackage("RECORDING", 512))
    }
}
