package horizon.observatory.acquisition.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioAcquisitionPolicyTest {
    @Test
    fun radioAcquisitionIsNeverImplicitlyStartedWithNormalSessionStartup() {
        val source = java.io.File("src/main/kotlin/horizon/observatory/acquisition/service/ObservatoryService.kt")
        assertTrue("Service source should be present to check this lifecycle invariant", source.exists())
        val text = source.readText()
        val startObserving = text.substringAfter("private fun startObserving()")
            .substringBefore("private fun <T :")
        assertTrue(startObserving.contains("launchSource(sessionId, gnssFixSource)"))
        assertTrue(startObserving.contains("launchSource(sessionId, gnssRawSource)"))
        assertTrue(startObserving.contains("launchSource(sessionId, cellularSource)"))
        assertTrue(startObserving.contains("launchSource(sessionId, sensorSource)"))
        assertTrue(!startObserving.contains("wifiScanSource"))
        assertTrue(!startObserving.contains("bleScanSource"))
    }

    @Test
    fun scanActionRequiresExistingRecordingSessionAndStopDrainsJobs() {
        val source = java.io.File("src/main/kotlin/horizon/observatory/acquisition/service/ObservatoryService.kt")
        val text = source.readText()
        val startRadio = text.substringAfter("private fun startRadioScans()")
            .substringBefore("private fun stopRadioScans()")
        assertTrue(startRadio.contains("currentSessionId"))
        assertTrue(startRadio.contains("SessionLifecycleState.RECORDING.name"))
        assertTrue(startRadio.contains("if (stopRequested.get() || stopInProgress.get()) return@withLock"))
        assertTrue(startRadio.contains("wifiScanJob?.isCompleted != false"))
        assertTrue(startRadio.contains("bleScanJob?.isCompleted != false"))
        val stopRadio = text.substringAfter("private fun stopRadioScans()")
            .substringBefore("private fun startObserving()")
        assertTrue(stopRadio.contains("wifiScanSource.stop()"))
        assertTrue(stopRadio.contains("bleScanSource.stop()"))
        assertTrue(stopRadio.contains("sourceJobs.drainAndRemoveSourceJob(job, SOURCE_STOP_TIMEOUT_MS)"))

        val sessionStop = text.substringAfter("private fun stopObserving()")
            .substringBefore("private fun publishObservedGnssFix(")
        assertTrue(sessionStop.contains("sourceJobs.toList().forEach"))
        assertTrue(sessionStop.contains("if (!joinSourceJobGracefully(job, deadline)) sourceShutdownComplete = false"))
        assertTrue(sessionStop.contains("sourceShutdownComplete = sourceShutdownComplete"))
    }

    @Test
    fun modernBleAdapterPermissionDeclarationsAndRuntimeRequestsAreComplete() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.BLUETOOTH_SCAN"))
        assertTrue(manifest.contains("android.permission.BLUETOOTH_CONNECT"))

        val activity = java.io.File("src/main/kotlin/horizon/observatory/ui/MainActivity.kt").readText()
        assertTrue(activity.contains("private fun requestableBlePermissions()"))
        assertTrue(activity.contains("Manifest.permission.BLUETOOTH_SCAN"))
        assertTrue(activity.contains("Manifest.permission.BLUETOOTH_CONNECT"))
        assertTrue(manifest.contains("android:usesPermissionFlags=\"neverForLocation\""))
        assertTrue(activity.contains("ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)"))
    }

    @Test
    fun wifiAndBleReadinessAndPermissionRequestsAreIndependent() {
        val activity = java.io.File("src/main/kotlin/horizon/observatory/ui/MainActivity.kt").readText()
        assertTrue(activity.contains("private fun hasWifiScanPermissions()"))
        assertTrue(activity.contains("private fun hasBleScanPermissions()"))
        assertTrue(activity.contains("private fun requestableWifiPermissions()"))
        assertTrue(activity.contains("private fun requestableBlePermissions()"))
        assertTrue(activity.contains("onRequestWifiPermissions"))
        assertTrue(activity.contains("onRequestBlePermissions"))
        assertTrue(activity.contains("RadioScanPermissionPolicy.canStart"))
        assertTrue(!activity.contains("private fun hasRadioScanPermissions()"))

        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.ACCESS_FINE_LOCATION"))
        assertTrue(manifest.contains("android.permission.ACCESS_WIFI_STATE"))
        assertTrue(manifest.contains("android.permission.CHANGE_WIFI_STATE"))
        assertTrue(!manifest.contains("android.permission.NEARBY_WIFI_DEVICES"))
    }

    @Test
    fun psdsProviderRequestRunsOnIoAndDoesNotClaimDelivery() {
        val activity = java.io.File("src/main/kotlin/horizon/observatory/ui/MainActivity.kt").readText()
        val dispatch = activity.substringAfter("fun dispatchPsdsRequest(")
            .substringBefore("var exportStatus")
        assertTrue(dispatch.contains("withContext(Dispatchers.IO)"))
        assertTrue(dispatch.contains("requestPsdsInjection"))

        val fusion = java.io.File("src/main/kotlin/horizon/observatory/ui/fusion/FusionLabScreen.kt").readText()
        assertTrue(fusion.contains("Activation asks Android's GPS provider to execute a provider-specific PSDS assistance command"))
        assertTrue(fusion.contains("Provider return Boolean is not proof of success"))
        assertTrue(fusion.contains("cannot observe whether network traffic occurs"))
    }

    @Test
    fun noBroadBatteryOptimizationExemptionIsRequestedByDefault() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_LOCATION"))
        assertTrue(!manifest.contains("REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
        assertTrue(!manifest.contains("ACCESS_BACKGROUND_LOCATION"))
    }

    @Test
    fun wifiScanBroadcastReceiverAcceptsSystemServiceBroadcasts() {
        val source = java.io.File("src/main/kotlin/horizon/observatory/acquisition/wifi/WifiScanObservationSource.kt").readText()
        assertTrue(source.contains("ContextCompat.RECEIVER_EXPORTED"))
        assertTrue(!source.contains("ContextCompat.RECEIVER_NOT_EXPORTED"))
        assertTrue(source.contains("UNVERIFIED_PLATFORM_BROADCAST"))
        assertTrue(source.contains("SCAN_RESULTS_AVAILABLE_ACTION"))
    }
}
