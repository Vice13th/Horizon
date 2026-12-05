package horizon.observatory.analysis.fusion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionConnectionControllerTest {
    private class MemoryPersistence(
        var savedIntent: Boolean? = null,
        var readFails: Boolean = false,
        var writeSucceeds: Boolean = true,
        var writeFailsWithException: Boolean = false
    ) : FusionConnectionPersistence {
        override fun readConnectedIntent(): Boolean? {
            check(!readFails) { "read failed" }
            return savedIntent
        }

        override fun writeConnectedIntent(connected: Boolean): Boolean {
            check(!writeFailsWithException) { "write failed" }
            if (!writeSucceeds) return false
            savedIntent = connected
            return true
        }
    }

    @Test
    fun neverConfiguredInstallStartsStandaloneAndDoesNotAnalyze() {
        val controller = FusionConnectionController(MemoryPersistence())

        assertEquals(FusionConnectionState.FUSION_STANDALONE, controller.current().state)
        assertFalse(controller.current().analysisEnabled)
    }

    @Test
    fun explicitConnectAndDisconnectPersistIntentAndControlAnalysis() {
        val persistence = MemoryPersistence()
        val controller = FusionConnectionController(persistence)

        val connected = controller.connect()
        assertEquals(FusionConnectionState.FUSION_CONNECTED, connected.state)
        assertTrue(connected.analysisEnabled)
        assertEquals(true, persistence.savedIntent)

        val disconnecting = controller.beginDisconnect()
        assertEquals(FusionConnectionState.FUSION_DISCONNECTED, disconnecting.state)
        assertFalse(disconnecting.analysisEnabled)

        val disconnected = controller.persistDisconnectIntent()
        assertEquals(FusionConnectionState.FUSION_DISCONNECTED, disconnected.state)
        assertFalse(disconnected.analysisEnabled)
        assertEquals(false, persistence.savedIntent)
    }

    @Test
    fun previouslyConnectedProcessRestoresDegradedUntilExplicitReconnect() {
        val persistence = MemoryPersistence(savedIntent = true)
        val restored = FusionConnectionController(persistence)

        assertEquals(FusionConnectionState.FUSION_DEGRADED, restored.current().state)
        assertFalse(restored.current().analysisEnabled)
        assertEquals(FusionConnectionState.FUSION_CONNECTED, restored.connect().state)
        assertTrue(restored.current().analysisEnabled)
    }

    @Test
    fun appCanDeferPreferenceRestoreUntilBackgroundDispatcherRunsIt() {
        val controller = FusionConnectionController(
            MemoryPersistence(savedIntent = true),
            restoreOnInit = false
        )

        assertEquals(FusionConnectionState.FUSION_DEGRADED, controller.current().state)
        assertFalse(controller.current().analysisEnabled)
        assertTrue(controller.current().detail.contains("Restoring"))

        val restored = controller.restoreFromPersistence()
        assertEquals(FusionConnectionState.FUSION_DEGRADED, restored.state)
        assertFalse(restored.analysisEnabled)
        assertTrue(restored.detail.contains("process restart"))
    }

    @Test
    fun explicitlyDisconnectedProcessRestoresDisconnected() {
        val controller = FusionConnectionController(MemoryPersistence(savedIntent = false))

        assertEquals(FusionConnectionState.FUSION_DISCONNECTED, controller.current().state)
        assertFalse(controller.current().analysisEnabled)
    }

    @Test
    fun preferenceReadFailureRestoresDegradedAndFailsClosed() {
        val controller = FusionConnectionController(MemoryPersistence(readFails = true))

        assertEquals(FusionConnectionState.FUSION_DEGRADED, controller.current().state)
        assertFalse(controller.current().analysisEnabled)
    }

    @Test
    fun failedConnectPersistenceNeverReportsConnected() {
        val controller = FusionConnectionController(MemoryPersistence(writeSucceeds = false))

        val result = controller.connect()

        assertEquals(FusionConnectionState.FUSION_DEGRADED, result.state)
        assertFalse(result.analysisEnabled)
    }

    @Test
    fun failedDisconnectPersistenceStillDisablesAnalysisImmediately() {
        val persistence = MemoryPersistence()
        val controller = FusionConnectionController(persistence)
        assertEquals(FusionConnectionState.FUSION_CONNECTED, controller.connect().state)

        persistence.writeSucceeds = false
        val result = controller.disconnect()

        assertEquals(FusionConnectionState.FUSION_DEGRADED, result.state)
        assertFalse(result.analysisEnabled)
    }

    @Test
    fun preferenceWriteExceptionNeverReportsConnected() {
        val controller = FusionConnectionController(MemoryPersistence(writeFailsWithException = true))

        val result = controller.connect()

        assertEquals(FusionConnectionState.FUSION_DEGRADED, result.state)
        assertFalse(result.analysisEnabled)
        assertTrue(result.detail.contains("IllegalStateException"))
    }

    @Test
    fun runtimeFailureDegradesOnlyAnActiveConnection() {
        val controller = FusionConnectionController(MemoryPersistence())
        assertEquals(FusionConnectionState.FUSION_STANDALONE, controller.markDegraded("not connected").state)

        controller.connect()
        val degraded = controller.markDegraded("analysis failed")

        assertEquals(FusionConnectionState.FUSION_DEGRADED, degraded.state)
        assertFalse(degraded.analysisEnabled)
        assertTrue(degraded.detail.contains("analysis failed"))
    }
}
