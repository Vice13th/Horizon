package horizon.observatory.acquisition.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import horizon.observatory.HorizonApplication
import horizon.observatory.acquisition.cellular.CellInfoSource
import horizon.observatory.acquisition.gnss.GnssObservationSource
import horizon.observatory.acquisition.gnss.GnssPipelineStageAccounting
import horizon.observatory.acquisition.gnss.LocationFixSource
import horizon.observatory.acquisition.sensor.SensorObservationSource
import horizon.observatory.acquisition.sensor.SensorPipelineStageAccounting
import horizon.observatory.acquisition.sensor.markSensorDeliveryDiagnosticsUnavailableAfterProcessLoss
import horizon.observatory.acquisition.wifi.WifiScanObservationSource
import horizon.observatory.acquisition.bluetooth.BleScanObservationSource
import horizon.observatory.core.health.HealthReporter
import horizon.observatory.core.health.HealthSnapshot
import horizon.observatory.domain.model.CapabilityState
import horizon.observatory.domain.model.EvidenceStatus
import horizon.observatory.domain.model.ObservationProvenance
import horizon.observatory.domain.model.ObservationType
import horizon.observatory.domain.model.auditOrderedObservationPages
import horizon.observatory.domain.model.RawObservationView
import horizon.observatory.domain.model.RawObservation
import horizon.observatory.domain.model.SessionSequencer
import horizon.observatory.domain.model.SessionLifecycleState
import horizon.observatory.domain.model.TimestampDomain
import horizon.observatory.core.time.TimestampEngine
import horizon.observatory.storage.queue.ObservationPersistenceQueue
import horizon.observatory.storage.repository.SessionRepository
import horizon.observatory.storage.repository.toObservationEntity
import horizon.observatory.resilience.EmergencyNavigationController
import horizon.observatory.resilience.EmergencyDeadReckoningProcess
import horizon.observatory.resilience.NavigationState
import horizon.observatory.resilience.ResilienceRuntime
import horizon.observatory.resilience.ResilienceRuntimeUpdate
import horizon.observatory.resilience.NavigationMessageDiagnosticsLedger
import horizon.observatory.resilience.ContinuityFailure
import horizon.observatory.resilience.ContinuityServiceStatus
import horizon.observatory.resilience.ContinuityStatusHub
import horizon.observatory.resilience.ObservedFixMapper
import horizon.observatory.resilience.ObservedFixMapping
import horizon.observatory.resilience.PublishDecision
import horizon.observatory.resilience.SnapshotPublishGate
import horizon.observatory.resilience.ResilientFixKind
import horizon.observatory.resilience.ResilientLocationSnapshot
import horizon.observatory.resilience.ResilientLocationStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

class ObservatoryService : Service() {
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private lateinit var repository: SessionRepository
    private lateinit var observationQueue: ObservationPersistenceQueue
    private lateinit var liveObservationBus: horizon.observatory.live.LiveObservationBus
    private lateinit var gnssFixSource: LocationFixSource
    private lateinit var gnssRawSource: GnssObservationSource
    private lateinit var cellularSource: CellInfoSource
    private lateinit var sensorSource: SensorObservationSource
    private lateinit var wifiScanSource: WifiScanObservationSource
    private lateinit var bleScanSource: BleScanObservationSource
    private var wifiScanJob: Job? = null
    private var bleScanJob: Job? = null
    private lateinit var healthReporter: HealthReporter
    private lateinit var capabilityScanner: horizon.observatory.core.capability.CapabilityScanner
    private lateinit var emergencyNavigationController: EmergencyNavigationController
    private lateinit var emergencyDeadReckoning: EmergencyDeadReckoningProcess
    private lateinit var navigationStatusOverlay: NavigationStatusOverlay
    private lateinit var resilientLocationStore: ResilientLocationStore
    private var resilienceRuntime: ResilienceRuntime? = null
    private val navigationMessageDiagnostics = NavigationMessageDiagnosticsLedger()

    private var currentSessionId: String? = null
    private var lastClosedSessionId: String? = null
    private var sequencer: SessionSequencer? = null
    @Volatile private var sessionInitializedForObservations: Boolean = false
    private val pendingAssistanceLock = Any()
    private var pendingAssistanceCommandDetails: JSONObject? = null
    private var sourceJobs = mutableListOf<Job>()
    private var healthJob: Job? = null
    /** Serializes sequence allocation with the HORIZON ingress timestamp. */
    private val ingressMutex = Mutex()
    /** Prevents recovery, session creation, and STOP from racing each other. */
    private val sessionLifecycleMutex = Mutex()
    private val sessionRecoveryReady = CompletableDeferred<Unit>()
    private val sessionRecoverySucceeded = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val stopInProgress = AtomicBoolean(false)
    private val radioScanMutex = Mutex()
    /** Closes the window between "start requested" and `currentSessionId` being assigned on the IO thread. */
    private val startRequested = AtomicBoolean(false)
    private var lastObservedRejection: String? = null
    private var publishGate = SnapshotPublishGate()

    override fun onCreate() {
        super.onCreate()
        val container = (application as HorizonApplication).container
        repository = container.sessionRepository
        observationQueue = container.observationQueue
        liveObservationBus = container.liveObservationBus
        gnssFixSource = container.gnssFixSource
        gnssRawSource = container.gnssObservationSource
        cellularSource = container.cellularSource
        sensorSource = container.sensorSource
        wifiScanSource = container.wifiScanSource
        bleScanSource = container.bleScanSource
        capabilityScanner = container.capabilityScanner
        emergencyNavigationController = EmergencyNavigationController(this)
        val activityRecognitionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED
        val sensorManager = getSystemService(SensorManager::class.java)
        val stepSensorType = if (activityRecognitionGranted) {
            sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)?.type
                ?: sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.type
        } else {
            null
        }
        emergencyDeadReckoning = EmergencyDeadReckoningProcess(stepSensorType)
        ContinuityStatusHub.reportDeadReckoning(emergencyDeadReckoning.snapshot())
        navigationStatusOverlay = NavigationStatusOverlay(this, serviceScope) {
            getSharedPreferences("horizon_resilience", MODE_PRIVATE)
                .edit().putBoolean("navigation_overlay_enabled", false).apply()
        }
        resilientLocationStore = ResilientLocationStore(this)
        healthReporter = HealthReporter(serviceScope)

        serviceScope.launch {
            try {
                val recoveryDeadline = ShutdownDeadline.after(SHUTDOWN_TIMEOUT_MS)
                val recovered = withTimeoutOrNull(recoveryDeadline.remainingMillis()) {
                    repository.recoverUnclosedSessions().forEach { stale ->
                        val writerGate = ProcessSessionWriterGate.instance
                        check(writerGate.closeIngress(stale.sessionId)) {
                            "Unable to close writer ingress for stale session=" + stale.sessionId
                        }
                        check(writerGate.awaitQuiescence(stale.sessionId, recoveryDeadline.remainingMillis())) {
                            "Stale session still has active writers; preserving it for recovery session=" + stale.sessionId
                        }
                        val drained = withTimeoutOrNull(recoveryDeadline.remainingMillis()) {
                            while (observationQueue.pendingCount(stale.sessionId) > 0) {
                                val count = observationQueue.drain(stale.sessionId)
                                check(count > 0) {
                                    "Stale observation queue made no progress for session=" + stale.sessionId
                                }
                            }
                            observationQueue.pendingCount(stale.sessionId) == 0
                        } ?: false
                        check(drained) {
                            "Unable to fully drain stale session before recovery deadline session=" + stale.sessionId
                        }
                        runCatching {
                            val session = repository.getSession(stale.sessionId) ?: return@runCatching
                            val metadata = JSONObject(session.deviceMetadataJson)
                            var changed = false
                            val gnssDiagnostics = metadata.optJSONObject("gnssDeliveryDiagnostics")
                            if (gnssDiagnostics != null && gnssDiagnostics.optString("state") != "FINALIZED") {
                                gnssDiagnostics.put("state", "UNAVAILABLE_PROCESS_LOSS")
                                    .put("countsComplete", false)
                                    .put("invariantsHold", false)
                                metadata.put("gnssDeliveryDiagnostics", gnssDiagnostics)
                                changed = true
                            }
                            if (markSensorDeliveryDiagnosticsUnavailableAfterProcessLoss(metadata)) {
                                changed = true
                            }
                            if (changed) {
                                repository.updateSessionDeviceMetadata(stale.sessionId, metadata.toString())
                            }
                        }.onFailure {
                            Log.e(SERVICE_TAG, "Failed to mark crash-session acquisition diagnostics incomplete session=" + stale.sessionId, it)
                        }
                        repository.markCrashClosed(stale.sessionId)
                        check(writerGate.forgetClosedSession(stale.sessionId)) {
                            "Unable to release recovered session writer gate session=" + stale.sessionId
                        }
                    }
                    true
                } ?: false
                check(recovered) { "Session recovery exceeded its shared deadline" }
                sessionRecoverySucceeded.set(true)
                sessionRecoveryReady.complete(Unit)
            } catch (failure: Throwable) {
                sessionRecoveryReady.completeExceptionally(failure)
                if (failure is CancellationException) throw failure
                Log.e(SERVICE_TAG, "Session recovery failed; blocking new recording sessions", failure)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val preferences = getSharedPreferences("horizon_resilience", MODE_PRIVATE)
        var recoveryOnlyPending = preferences.getBoolean(KEY_RECOVERY_ONLY_PENDING, false)
        if (
            action == ACTION_START &&
            recoveryOnlyPending &&
            sessionRecoverySucceeded.get() &&
            currentSessionId == null &&
            !startRequested.get()
        ) {
            val cleared = preferences.edit().remove(KEY_RECOVERY_ONLY_PENDING).commit()
            if (!cleared) {
                Log.e(SERVICE_TAG, "Unable to clear completed recovery-only guard for explicit start")
                stopSelf()
                return START_NOT_STICKY
            }
            recoveryOnlyPending = false
        }
        val disposition = ObservatoryServiceStartPolicy.decide(
            action = action,
            recoveryOnlyPending = recoveryOnlyPending,
            continuityEnabled = emergencyNavigationController.enabled,
            sessionActive = currentSessionId != null,
            startPending = startRequested.get()
        )

        when (disposition) {
            ObservatoryServiceStartPolicy.Disposition.RECOVER_ONLY -> {
                if (action == ACTION_RECOVER_STALE_SESSIONS) {
                    val persisted = preferences.edit()
                        .putBoolean(KEY_RECOVERY_ONLY_PENDING, true)
                        .commit()
                    if (!persisted) {
                        Log.e(SERVICE_TAG, "Unable to persist recovery-only restart guard; refusing service work")
                        stopSelf()
                        return START_NOT_STICKY
                    }
                }
                finishRecoveryOnly()
                return START_NOT_STICKY
            }
            ObservatoryServiceStartPolicy.Disposition.IGNORE -> {
                Log.w(SERVICE_TAG, "Ignoring service start while recovery-only work is pending or a session is active")
                return if (
                    emergencyNavigationController.enabled &&
                    !recoveryOnlyPending &&
                    (currentSessionId != null || startRequested.get())
                ) {
                    START_STICKY
                } else {
                    START_NOT_STICKY
                }
            }
            ObservatoryServiceStartPolicy.Disposition.START_OBSERVING,
            ObservatoryServiceStartPolicy.Disposition.PASS_THROUGH -> Unit
        }

        when (action) {
            ACTION_START -> handleActionStart()
            ACTION_STOP -> requestStopObserving()
            ACTION_EXPORT -> exportLastClosedSession()
            ACTION_START_RADIO_SCAN -> startRadioScans()
            ACTION_STOP_RADIO_SCAN -> stopRadioScans()
            ACTION_RECORD_ASSISTANCE_COMMAND -> recordAssistanceCommand(intent)
            ACTION_SET_EMERGENCY_NAVIGATION -> {
                val enabled = intent.getBooleanExtra(EXTRA_ENABLED, false)
                emergencyNavigationController.updateEnabled(enabled)
                emergencyDeadReckoning.updateState(enabled, gnssLost = false)
                ContinuityStatusHub.reportDeadReckoning(emergencyDeadReckoning.snapshot())
                if (enabled) handleActionStart()
                else {
                    navigationStatusOverlay.hide()
                    preferences.edit().putBoolean("navigation_overlay_enabled", false).apply()
                    requestStopObserving()
                }
            }
            ACTION_SET_NAVIGATION_OVERLAY -> {
                val enabled = intent.getBooleanExtra(EXTRA_ENABLED, false)
                if (!enabled) {
                    navigationStatusOverlay.hide()
                    preferences.edit().putBoolean("navigation_overlay_enabled", false).apply()
                } else if (emergencyNavigationController.enabled) {
                    // Persist intent before the asynchronous session start completes. The restore
                    // hook retries once currentSessionId is assigned and the session is active.
                    preferences.edit().putBoolean("navigation_overlay_enabled", true).apply()
                    restoreNavigationOverlayIfRequested()
                    if (currentSessionId == null) {
                        Log.i(SERVICE_TAG, "Navigation overlay request retained until Location Continuity session is ready")
                    }
                } else {
                    preferences.edit().putBoolean("navigation_overlay_enabled", false).apply()
                    Log.w(SERVICE_TAG, "Navigation overlay requires explicitly enabled Location Continuity")
                }
            }
            null -> if (disposition == ObservatoryServiceStartPolicy.Disposition.START_OBSERVING) {
                handleActionStart()
            }
        }
        return if (recoveryOnlyPending) START_NOT_STICKY
        else if (emergencyNavigationController.enabled) START_STICKY
        else START_NOT_STICKY
    }

    /**
     * Recovery-only starts are one-shot. The durable latch survives process death so a
     * sticky null-intent delivery can never be mistaken for a request to resume recording.
     */
    private fun finishRecoveryOnly() {
        serviceScope.launch {
            try {
                sessionRecoveryReady.await()
                check(
                    getSharedPreferences("horizon_resilience", MODE_PRIVATE)
                        .getBoolean(KEY_RECOVERY_ONLY_PENDING, false)
                ) { "Recovery-only restart guard was unexpectedly cleared" }
                Log.i(SERVICE_TAG, "Recovery-only work completed; restart guard retained until a later explicit start")
            } catch (failure: Throwable) {
                if (failure is CancellationException) throw failure
                Log.e(SERVICE_TAG, "Recovery-only work failed; restart guard remains set", failure)
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun handleActionStart() {
        ContinuityStatusHub.report(ContinuityServiceStatus.STARTING)
        if (!canStartLocationForegroundService()) {
            ContinuityStatusHub.report(ContinuityServiceStatus.FAILED, ContinuityFailure.PERMISSION_MISSING)
            stopSelf(); return
        }
        if (!startForegroundServiceNotificationSafely()) {
            ContinuityStatusHub.report(ContinuityServiceStatus.FAILED, ContinuityFailure.FOREGROUND_START_REJECTED)
            stopSelf(); return
        }
        startObserving()
    }

    /**
     * Wi-Fi/BLE are explicit opt-in sources. They are never started by ACTION_START.
     * A radio scan is persisted only into an already-recording session.
     */
    private fun startRadioScans() {
        serviceScope.launch {
            radioScanMutex.withLock {
                val sessionId = currentSessionId
                if (sessionId == null || repository.getSession(sessionId)?.lifecycleState != SessionLifecycleState.RECORDING.name) {
                    Log.w(SERVICE_TAG, "Ignoring radio scan request without an active recording session")
                    return@withLock
                }
                if (wifiScanJob?.isActive != true) {
                    wifiScanJob = launchSource(sessionId, wifiScanSource, startImmediately = true).also { sourceJobs += it }
                }
                if (bleScanJob?.isActive != true) {
                    bleScanJob = launchSource(sessionId, bleScanSource, startImmediately = true).also { sourceJobs += it }
                }
            }
        }
    }

    private fun stopRadioScans() {
        serviceScope.launch {
            radioScanMutex.withLock {
                wifiScanSource.stop()
                bleScanSource.stop()
                listOfNotNull(wifiScanJob, bleScanJob).forEach { job ->
                    joinSourceJobGracefully(job, SOURCE_STOP_TIMEOUT_MS)
                    sourceJobs.remove(job)
                }
                wifiScanJob = null
                bleScanJob = null
            }
        }
    }

    private fun startObserving() {
        if (currentSessionId != null) {
            ContinuityStatusHub.report(ContinuityServiceStatus.ACTIVE)
            restoreNavigationOverlayIfRequested()
            return
        }
        if (stopRequested.get() || stopInProgress.get()) return
        if (!startRequested.compareAndSet(false, true)) return

        serviceScope.launch {
            try {
                sessionRecoveryReady.await()
                sessionLifecycleMutex.withLock {
                    if (stopRequested.get() || currentSessionId != null) {
                        startRequested.set(false)
                        return@withLock
                    }
                    val sessionId = repository.createSession()
                    ProcessSessionWriterGate.instance.openSession(sessionId)
                    currentSessionId = sessionId
                    sessionInitializedForObservations = false
                    gnssRawSource.resetDeliveryDiagnosticsForSession()
                    sensorSource.resetDeliveryDiagnostics()
                    sequencer = SessionSequencer()
                    resilienceRuntime = ResilienceRuntime()
                    navigationMessageDiagnostics.reset()
                    emergencyDeadReckoning.updateState(
                        emergencyEnabled = emergencyNavigationController.enabled,
                        gnssLost = false
                    )
                    ContinuityStatusHub.reportDeadReckoning(emergencyDeadReckoning.snapshot())
                    publishGate = SnapshotPublishGate()

                    val report = capabilityScanner.buildReport()
                    val device = report.json.optJSONObject("device")?.toString() ?: "{}"
                    val permissions = report.json.optJSONObject("permissions")?.toString() ?: "{}"
                    val deviceMetadata = JSONObject(device)
                        .put("gnssDeliveryDiagnostics", gnssRawSource.deliveryDiagnosticsSnapshot())
                        .put("sensorDeliveryDiagnostics", sensorSource.deliveryDiagnosticsSnapshot())
                    repository.updateSessionMetadata(sessionId, deviceMetadata.toString(), report.json.toString(), permissions)

                    check(persistSystemEvent(sessionId, "SESSION_STARTED", JSONObject().put("capabilityReport", report.json))) {
                        "Session writer gate rejected SESSION_STARTED for session=" + sessionId
                    }
                    sessionInitializedForObservations = true
                    val pendingAssist = synchronized(pendingAssistanceLock) {
                        pendingAssistanceCommandDetails.also { pendingAssistanceCommandDetails = null }
                    }
                    pendingAssist?.let {
                        check(persistSystemEvent(sessionId, "GNSS_ASSISTANCE_COMMAND_REQUEST", it)) {
                            "Session writer gate rejected queued GNSS assistance trace for session=" + sessionId
                        }
                    }
                    ContinuityStatusHub.report(ContinuityServiceStatus.ACTIVE)
                    restoreNavigationOverlayIfRequested()

                    sourceJobs += launchSource(sessionId, gnssFixSource)
                    sourceJobs += launchSource(sessionId, gnssRawSource)
                    sourceJobs += launchSource(sessionId, cellularSource)
                    sourceJobs += launchSource(sessionId, sensorSource)

                    healthJob?.cancel()
                    healthJob = healthReporter.start {
                        HealthSnapshot(
                            sessionId = currentSessionId,
                            lifecycleState = repository.getSession(sessionId)?.lifecycleState,
                            gnssStatus = if (gnssRawSource.status == horizon.observatory.domain.model.SourceStatus.AVAILABLE) gnssFixSource.status else gnssRawSource.status,
                            cellularStatus = cellularSource.status,
                            observationCount = repository.countObservations(sessionId),
                            acquisitionRunning = sourceJobs.any { it.isActive }
                        )
                    }
                }
            } catch (ce: CancellationException) {
                currentSessionId?.let { ProcessSessionWriterGate.instance.closeIngress(it) }
                startRequested.set(false)
                throw ce
            } catch (failure: Throwable) {
                currentSessionId?.let { ProcessSessionWriterGate.instance.closeIngress(it) }
                startRequested.set(false)
                ContinuityStatusHub.report(ContinuityServiceStatus.FAILED, ContinuityFailure.SESSION_START_FAILED)
                Log.e(SERVICE_TAG, "Session start failed", failure)
                stopSelf()
            }
        }
    }
    private fun <T : horizon.observatory.acquisition.base.ObservationSource> launchSource(
        sessionId: String,
        source: T,
        startImmediately: Boolean = false
    ): Job = serviceScope.launch(start = if (startImmediately) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT) {
        val gnssAccounting = GnssPipelineStageAccounting(
            enabled = source === gnssRawSource,
            onCollectorReceipt = gnssRawSource::recordCollectorReceipt,
            onDurableEnqueue = gnssRawSource::recordDurableEnqueue
        )
        val sensorAccounting = SensorPipelineStageAccounting(
            enabled = source === sensorSource,
            onCollectorReceipt = sensorSource::recordCollectorReceipt,
            onDurableEnqueue = sensorSource::recordDurableEnqueue
        )
        try {
            source.start()
            source.observationFlow.collect { observation ->
                // Count flow delivery before writer-gate admission so STOP cannot hide a lost accepted row.
                gnssAccounting.recordCollectorReceipt(observation.type)
                sensorAccounting.recordCollectorReceipt(observation.type)
                val admitted = ProcessSessionWriterGate.instance.withWriter(sessionId) {
                    ingressMutex.withLock {
                        if (currentSessionId != sessionId) return@withLock
                        val seq = sequencer?.nextSequenceNumber() ?: return@withLock
                        val ingressNs = android.os.SystemClock.elapsedRealtimeNanos()
                        val stamped = observation.copy(
                            sequenceNumber = seq,
                            ingestionMonotonicTimestampNs = ingressNs
                        )
                        val runtime = resilienceRuntime
                        val resilienceUpdate = runtime?.accept(stamped)
                        val navigationDiagnostic = if (stamped.type == ObservationType.GNSS_NAVIGATION_MESSAGE) {
                            runtime?.lastNavigationMessageDiagnostic
                        } else {
                            null
                        }
                        val trustedFixAccepted = stamped.type == ObservationType.GNSS_FIX &&
                            runtime?.debugLastValidPvtNs == stamped.monotonicTimestampNs
                        val gnssLost = runtime?.navigationState in setOf(
                            NavigationState.GNSS_LOST,
                            NavigationState.COASTING_ESTIMATE
                        )
                        val deadReckoningStateChanged = emergencyDeadReckoning.updateState(
                            emergencyEnabled = emergencyNavigationController.enabled,
                            gnssLost = gnssLost && !trustedFixAccepted
                        )
                        val deadReckoningUpdated = emergencyDeadReckoning.accept(stamped)
                        if (deadReckoningStateChanged || deadReckoningUpdated) {
                            ContinuityStatusHub.reportDeadReckoning(emergencyDeadReckoning.snapshot())
                        }
                        if (stamped.type == ObservationType.GNSS_FIX) {
                            publishObservedGnssFix(stamped)
                        }
                        ContinuityStatusHub.reportNavigationState(runtime?.navigationState)
                        // Once a sequence is allocated, preserve the durable enqueue across collector cancellation.
                        withContext(NonCancellable) {
                            gnssAccounting.enqueueDurably(stamped.type) {
                                sensorAccounting.enqueueDurably(stamped.type) {
                                    observationQueue.enqueue(sessionId, stamped)
                                }
                            }
                            if (resilienceUpdate != null) {
                                persistResilienceUpdateUnlocked(sessionId, stamped, resilienceUpdate)
                            }
                            navigationDiagnostic?.let { diagnostic ->
                                navigationMessageDiagnostics.record(diagnostic)?.let { details ->
                                    persistNavigationMessageDiagnosticUnlocked(sessionId, stamped, details)
                                }
                            }
                        }
                        observationQueue.drain(sessionId)
                        liveObservationBus.publish(sessionId, stamped.toObservationEntity(sessionId))
                    }
                }
                if (!admitted && currentSessionId == sessionId) {
                    Log.w(SERVICE_TAG, "Writer ingress rejected observation for session=" + sessionId)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (failure: Throwable) {
            Log.e(SERVICE_TAG, "Source " + source.javaClass.simpleName + " failed for session=" + sessionId, failure)
            if (currentSessionId == sessionId) {
                runCatching {
                    persistErrorEvent(sessionId, source.javaClass.simpleName, failure)
                }.onFailure { Log.e(SERVICE_TAG, "Unable to persist source error", it) }
            }
        }
    }

    private fun requestStopObserving() {
        stopRequested.set(true)
        if (currentSessionId == null) {
            if (!startRequested.get()) stopSelf()
            return
        }
        stopObserving()
    }

    private fun stopObserving() {
        val requestedSessionId = currentSessionId ?: return
        if (!stopInProgress.compareAndSet(false, true)) return
        serviceScope.launch {
            try {
                var completed = false
                val deadline = ShutdownDeadline.after(SHUTDOWN_TIMEOUT_MS)
                try {
                    completed = withTimeoutOrNull(deadline.remainingMillis()) {
                        sessionLifecycleMutex.withLock {
                            val sessionId = currentSessionId ?: return@withLock false
                            if (sessionId != requestedSessionId) return@withLock false
                            val state = repository.getSession(sessionId)?.lifecycleState ?: return@withLock false
                            if (state != SessionLifecycleState.RECORDING.name) {
                                Log.w(SERVICE_TAG, "Ignoring duplicate/non-recording STOP for session=" + sessionId + " state=" + state)
                                return@withLock false
                            }

                            ContinuityStatusHub.report(ContinuityServiceStatus.STOPPING)
                            healthJob?.cancel()
                            radioScanMutex.withLock {
                                wifiScanSource.stop()
                                bleScanSource.stop()
                                listOfNotNull(wifiScanJob, bleScanJob).forEach { job ->
                                    if (!joinSourceJobGracefully(job, deadline)) {
                                        Log.w(SERVICE_TAG, "Radio source did not stop before session deadline session=" + sessionId)
                                    }
                                }
                                wifiScanJob = null
                                bleScanJob = null
                            }

                            listOf(gnssRawSource, gnssFixSource, cellularSource, sensorSource).forEach { it.stop() }
                            var sourceShutdownComplete = true
                            sourceJobs.toList().forEach { job ->
                                if (!joinSourceJobGracefully(job, deadline)) sourceShutdownComplete = false
                            }

                            repository.beginStopping(sessionId)
                            check(persistSystemEvent(
                                sessionId,
                                "GNSS_NAVIGATION_MESSAGE_DIAGNOSTICS_SUMMARY",
                                navigationMessageDiagnostics.summary()
                            )) {
                                "Session writer gate rejected GNSS navigation diagnostics summary for session=" + sessionId
                            }
                            check(persistSystemEvent(sessionId, "SESSION_STOPPING", JSONObject())) {
                                "Session writer gate rejected SESSION_STOPPING for session=" + sessionId
                            }

                            val finalized = SessionIntegrityFinalizer(
                                repository = repository,
                                observationQueue = observationQueue,
                                gnssRawSource = gnssRawSource,
                                sensorSource = sensorSource
                            ).finalizeSession(
                                sessionId = sessionId,
                                sourceShutdownComplete = sourceShutdownComplete,
                                deadline = deadline
                            )
                            if (!finalized) return@withLock false

                            sourceJobs.clear()
                            wifiScanJob = null
                            bleScanJob = null
                            lastClosedSessionId = sessionId
                            currentSessionId = null
                            sequencer = null
                            resilienceRuntime = null
                            startRequested.set(false)
                            ContinuityStatusHub.reportNavigationState(null)
                            emergencyDeadReckoning.updateState(emergencyEnabled = false, gnssLost = false)
                            ContinuityStatusHub.reportDeadReckoning(emergencyDeadReckoning.snapshot())
                            ContinuityStatusHub.report(ContinuityServiceStatus.STOPPED)
                            true
                        }
                    } ?: false
                } catch (ce: CancellationException) {
                    ProcessSessionWriterGate.instance.closeIngress(requestedSessionId)
                    throw ce
                } catch (failure: Throwable) {
                    ProcessSessionWriterGate.instance.closeIngress(requestedSessionId)
                    Log.e(SERVICE_TAG, "Session shutdown failed; preserving session for recovery session=" + requestedSessionId, failure)
                    completed = false
                }

                if (!completed) {
                    ProcessSessionWriterGate.instance.closeIngress(requestedSessionId)
                    Log.e(SERVICE_TAG, "Session shutdown incomplete; no closeSession was authorized session=" + requestedSessionId)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            } finally {
                stopInProgress.set(false)
            }
        }
    }
    /**
     * Publishes an OBSERVED_GNSS snapshot. A fix that lacks only OPTIONAL fields (for example vertical
     * accuracy) is still published, with those fields null. The raw observation is never modified.
     */
    private fun publishObservedGnssFix(observation: RawObservation) {
        val state = resilienceRuntime?.navigationState ?: NavigationState.FULL_GNSS
        when (val mapped = ObservedFixMapper.map(observation, state)) {
            is ObservedFixMapping.Mapped -> publishSnapshot(mapped.snapshot)
            is ObservedFixMapping.Rejected -> logRejection(mapped.reason)
        }
    }

    /** The only path to the store: the gate decides first (no time regression, no estimate over an observed fix). */
    private fun publishSnapshot(snapshot: ResilientLocationSnapshot) {
        when (val decision = publishGate.decide(snapshot)) {
            PublishDecision.Publish ->
                if (resilientLocationStore.publish(snapshot)) lastObservedRejection = null else logRejection("STORE_REFUSED")
            is PublishDecision.Skip -> logRejection("GATE_${decision.reason}")
        }
    }

    /** Logs once per distinct reason so a persistent fault cannot flood the log. */
    private fun logRejection(reason: String) {
        if (reason == lastObservedRejection) return
        lastObservedRejection = reason
        Log.w(SERVICE_TAG, "Resilient snapshot not published: $reason")
    }

    private suspend fun persistResilienceUpdateUnlocked(
        sessionId: String,
        sourceObservation: RawObservation,
        update: ResilienceRuntimeUpdate
    ) {
        val seq = sequencer?.nextSequenceNumber() ?: return
        val now = TimestampEngine.now()
        val payload = JSONObject().apply {
            put("sourceSequenceNumber", sourceObservation.sequenceNumber)
            put("navigationState", update.navigationState.name)
            put("interferenceState", update.interferenceState.name)
            put("provenance", update.provenance)
            update.interferenceAssessment?.let { assessment ->
                put("interferenceScore", assessment.score)
                put("interferenceEvidence", org.json.JSONArray().apply {
                    assessment.evidence.forEach { signal ->
                        put(JSONObject().put("name", signal.name).put("value", signal.value).put("weight", signal.weight))
                    }

                })
            }
            put("trustDecisions", org.json.JSONArray().apply {
                update.trustDecisions.filter { it.decision != horizon.observatory.resilience.TrustDecision.KEEP }.forEach { decision ->
                    put(JSONObject().put("id", decision.id).put("score", decision.score).put("decision", decision.decision.name).put("rank", decision.rank).put("reasons", org.json.JSONArray(decision.reasons)))
                }
            })
            update.transition?.let { transition ->
                put("transition", JSONObject().put("from", transition.from.name).put("to", transition.to.name))
            }
            update.estimate?.let { estimate ->
                put("estimate", JSONObject()
                    .put("latitudeDeg", estimate.latitudeDeg)
                    .put("longitudeDeg", estimate.longitudeDeg)
                    .put("altitudeM", estimate.altitudeM ?: JSONObject.NULL)
                    .put("timestampMonotonicNs", estimate.timestampMonotonicNs)
                    .put("horizontalUncertaintyM", estimate.horizontalUncertaintyM)
                    .put("verticalUncertaintyM", estimate.verticalUncertaintyM ?: JSONObject.NULL)
                    .put("navigationState", estimate.navigationState.name)
                    .put("provenance", estimate.provenance)
                    .put("fixKind", ResilientFixKind.SHORT_HORIZON_ESTIMATE.name)
                    .put("estimator", estimate.estimator)
                    .put("speedMps", estimate.speedMps ?: JSONObject.NULL)
                    .put("bearingDeg", estimate.bearingDeg ?: JSONObject.NULL))
            }
            update.coastingRejection?.let { put("coastingRejection", it.name) }
        }
        observationQueue.enqueue(
            sessionId,
            RawObservation(
                type = ObservationType.SYSTEM_EVENT,
                utcTimestampMs = sourceObservation.utcTimestampMs,
                monotonicTimestampNs = sourceObservation.monotonicTimestampNs,
                ingestionMonotonicTimestampNs = now.elapsedRealtimeNanos,
                provider = "HorizonResilienceRuntime",
                payloadJson = JSONObject().put("event", "RESILIENCE_UPDATE").put("details", payload).toString(),
                sequenceNumber = seq,
                technology = "RESILIENCE",
                capabilityState = CapabilityState.AVAILABLE_NOW,
                evidenceStatus = EvidenceStatus.DERIVED,
                provenance = ObservationProvenance.DERIVED,
                timestampDomain = sourceObservation.timestampDomain
            )
        )
        update.estimate?.let { estimate ->
            publishSnapshot(
                ResilientLocationSnapshot(
                    latitudeDeg = estimate.latitudeDeg,
                    longitudeDeg = estimate.longitudeDeg,
                    altitudeM = estimate.altitudeM,
                    horizontalUncertaintyM = estimate.horizontalUncertaintyM,
                    verticalUncertaintyM = estimate.verticalUncertaintyM,
                    timestampMonotonicNs = estimate.timestampMonotonicNs,
                    navigationState = estimate.navigationState,
                    provenance = estimate.provenance,
                    fixKind = ResilientFixKind.SHORT_HORIZON_ESTIMATE,
                    utcTimestampMs = TimestampEngine.elapsedNanosToUtcMillis(estimate.timestampMonotonicNs).takeIf { it > 0L },
                    speedMps = estimate.speedMps,
                    bearingDeg = estimate.bearingDeg,
                    estimator = estimate.estimator
                )
            )
        }
    }

    private suspend fun persistNavigationMessageDiagnosticUnlocked(
        sessionId: String,
        sourceObservation: RawObservation,
        details: JSONObject
    ) {
        val seq = sequencer?.nextSequenceNumber() ?: return
        val now = TimestampEngine.now()
        val event = details.optString("event", "GNSS_NAVIGATION_MESSAGE_DIAGNOSTIC")
        details.remove("event")
        observationQueue.enqueue(
            sessionId,
            RawObservation(
                type = ObservationType.SYSTEM_EVENT,
                utcTimestampMs = sourceObservation.utcTimestampMs,
                monotonicTimestampNs = sourceObservation.monotonicTimestampNs,
                ingestionMonotonicTimestampNs = now.elapsedRealtimeNanos,
                provider = "HorizonNavigationDecoder",
                payloadJson = JSONObject().put("event", event).put("details", details).toString(),
                sequenceNumber = seq,
                technology = "RESILIENCE",
                capabilityState = CapabilityState.AVAILABLE_NOW,
                evidenceStatus = EvidenceStatus.DERIVED,
                provenance = ObservationProvenance.DERIVED,
                timestampDomain = sourceObservation.timestampDomain
            )
        )
    }

    private suspend fun persistErrorEvent(sessionId: String, sourceName: String, throwable: Throwable) {
        ProcessSessionWriterGate.instance.withWriter(sessionId) {
            ingressMutex.withLock {
                val seq = sequencer?.nextSequenceNumber() ?: return@withLock
                val now = TimestampEngine.now()
                val monotonicNs = now.elapsedRealtimeNanos
                observationQueue.enqueue(
                    sessionId,
                    RawObservation(
                        type = ObservationType.ERROR_EVENT,
                        utcTimestampMs = now.utcTimestampMs,
                        monotonicTimestampNs = monotonicNs,
                        ingestionMonotonicTimestampNs = monotonicNs,
                        provider = "HorizonService",
                        payloadJson = JSONObject()
                            .put("source", sourceName)
                            .put("errorType", throwable.javaClass.name)
                            .put("message", throwable.message ?: JSONObject.NULL)
                            .toString(),
                        sequenceNumber = seq,
                        technology = "SYSTEM",
                        capabilityState = CapabilityState.UNKNOWN,
                        evidenceStatus = EvidenceStatus.OBSERVED,
                        provenance = ObservationProvenance.NORMALIZED,
                        timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS
                    )
                )
                observationQueue.drain(sessionId)
            }
        }
    }
    private fun recordAssistanceCommand(intent: Intent) {
        val details = JSONObject()
            .put("command", intent.getStringExtra(EXTRA_ASSISTANCE_COMMAND) ?: "UNKNOWN")
            .put("status", intent.getStringExtra(EXTRA_ASSISTANCE_STATUS) ?: "UNKNOWN")
            .put("detail", intent.getStringExtra(EXTRA_ASSISTANCE_DETAIL)?.take(MAX_ASSISTANCE_DETAIL_CHARS) ?: "")
            .put("attemptedAtUtcMs", intent.getLongExtra(EXTRA_ASSISTANCE_ATTEMPTED_AT_UTC_MS, System.currentTimeMillis()))
            .put("outcomeVerified", false)
            .put(
                "providerReturnValue",
                if (intent.hasExtra(EXTRA_ASSISTANCE_PROVIDER_RETURN_VALUE)) {
                    intent.getBooleanExtra(EXTRA_ASSISTANCE_PROVIDER_RETURN_VALUE, false)
                } else JSONObject.NULL
            )
        val sessionId = currentSessionId
        if (sessionId == null || !sessionInitializedForObservations) {
            synchronized(pendingAssistanceLock) {
                pendingAssistanceCommandDetails = details
            }
            Log.i(SERVICE_TAG, "GNSS assistance request trace queued until the observation session is initialized")
            return
        }
        serviceScope.launch {
            runCatching {
                persistSystemEvent(sessionId, "GNSS_ASSISTANCE_COMMAND_REQUEST", details)
            }.onFailure {
                Log.e(SERVICE_TAG, "Failed to persist an unverified GNSS assistance command trace", it)
            }
        }
    }

    private suspend fun persistSystemEvent(sessionId: String, event: String, details: JSONObject): Boolean =
        ProcessSessionWriterGate.instance.withWriter(sessionId) {
            ingressMutex.withLock {
                val seq = sequencer?.nextSequenceNumber() ?: return@withLock
                val now = TimestampEngine.now()
                val monotonicNs = now.elapsedRealtimeNanos
                observationQueue.enqueue(
                    sessionId,
                    RawObservation(
                        type = ObservationType.SYSTEM_EVENT,
                        utcTimestampMs = now.utcTimestampMs,
                        monotonicTimestampNs = monotonicNs,
                        ingestionMonotonicTimestampNs = monotonicNs,
                        provider = "HorizonService",
                        payloadJson = JSONObject().put("event", event).put("details", details).toString(),
                        sequenceNumber = seq,
                        technology = "SYSTEM",
                        capabilityState = CapabilityState.AVAILABLE_NOW,
                        evidenceStatus = EvidenceStatus.OBSERVED,
                        provenance = ObservationProvenance.NORMALIZED,
                        timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS
                    )
                )
                observationQueue.drain(sessionId)
            }
        }
    private fun exportLastClosedSession() {
        serviceScope.launch {
            val sessionId = lastClosedSessionId
                ?: repository.getLatestCompletedSession()?.sessionId
            if (sessionId == null) {
                Log.w(EXPORT_TAG, "ACTION_EXPORT requested but no completed session is available")
                return@launch
            }
            when (val result = (application as HorizonApplication).container.exportEngine.exportSession(sessionId)) {
                is horizon.observatory.export.ExportEngine.ExportResult.Success -> Log.i(EXPORT_TAG, "Export SUCCESS session=$sessionId file=${result.zipFile}")
                is horizon.observatory.export.ExportEngine.ExportResult.Failed -> Log.e(EXPORT_TAG, "Export FAILED session=$sessionId stage=${result.stage} reason=${result.reason}")
            }
        }
    }

    private fun restoreNavigationOverlayIfRequested() {
        val requested = getSharedPreferences("horizon_resilience", MODE_PRIVATE)
            .getBoolean("navigation_overlay_enabled", false)
        val permissionGranted = android.provider.Settings.canDrawOverlays(this)
        if (!NavigationOverlayActivationPolicy.shouldRestore(
                requested = requested,
                continuityEnabled = emergencyNavigationController.enabled,
                sessionActive = currentSessionId != null && sessionInitializedForObservations,
                overlayPermissionGranted = permissionGranted
            )
        ) {
            if (requested && !permissionGranted) {
                Log.w(SERVICE_TAG, "Navigation overlay requested but display-over-other-apps permission is unavailable")
            }
            return
        }
        if (!navigationStatusOverlay.show()) {
            Log.w(SERVICE_TAG, "Navigation overlay restore failed: WindowManager rejected the overlay")
        }
    }

    private fun canStartLocationForegroundService(): Boolean {
        val locationPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val manager = getSystemService(LocationManager::class.java)
        val enabled = manager != null && LocationManagerCompat.isLocationEnabled(manager)
        return locationPermission && enabled
    }

    private fun startForegroundServiceNotificationSafely(): Boolean {
        val brand = "Horizon Observatory"
        val channelId = "observatory_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(channelId, "$brand Background Observation", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val continuity = emergencyNavigationController.enabled
        val stopIntent = Intent(this, ObservatoryService::class.java).apply {
            if (continuity) {
                action = ACTION_SET_EMERGENCY_NAVIGATION
                putExtra(EXTRA_ENABLED, false)
            } else action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, if (continuity) 2 else 1, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle(if (continuity) "$brand - Location Continuity on" else brand)
            .setContentText(
                if (continuity) "Keeping GNSS acquisition active. Cannot defeat radio interference."
                else "Collecting raw observations locally"
            )
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .addAction(0, if (continuity) "Turn off" else "Stop", stopPending)
            .build()
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(this, 1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else startForeground(1001, notification)
            true
        }.getOrDefault(false)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        currentSessionId?.let { ProcessSessionWriterGate.instance.closeIngress(it) }
        navigationStatusOverlay.takeIf { ::navigationStatusOverlay.isInitialized }?.hide()
        // Keep the requested preference across a process/service recreation. Explicit user
        // disable, Continuity disable, and overlay tap-dismiss clear it at their action sites.
        ContinuityStatusHub.reportNavigationState(null)
        emergencyDeadReckoning.takeIf { ::emergencyDeadReckoning.isInitialized }?.let {
            it.updateState(emergencyEnabled = false, gnssLost = false)
            ContinuityStatusHub.reportDeadReckoning(it.snapshot())
        }
        if (ContinuityStatusHub.state.value.status != ContinuityServiceStatus.FAILED) ContinuityStatusHub.report(ContinuityServiceStatus.STOPPED)
        sourceJobs.forEach { it.cancel() }
        healthJob?.cancel()
        gnssRawSource.takeIf { ::gnssRawSource.isInitialized }?.stop()
        gnssFixSource.takeIf { ::gnssFixSource.isInitialized }?.stop()
        cellularSource.takeIf { ::cellularSource.isInitialized }?.stop()
        sensorSource.takeIf { ::sensorSource.isInitialized }?.stop()
        wifiScanSource.takeIf { ::wifiScanSource.isInitialized }?.stop()
        bleScanSource.takeIf { ::bleScanSource.isInitialized }?.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_RECOVER_STALE_SESSIONS = "ACTION_RECOVER_STALE_SESSIONS"
        private const val KEY_RECOVERY_ONLY_PENDING = "recovery_only_pending"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_EXPORT = "ACTION_EXPORT"
        const val ACTION_START_RADIO_SCAN = "ACTION_START_RADIO_SCAN"
        const val ACTION_STOP_RADIO_SCAN = "ACTION_STOP_RADIO_SCAN"
        const val ACTION_RECORD_ASSISTANCE_COMMAND = "ACTION_RECORD_ASSISTANCE_COMMAND"
        const val EXTRA_ASSISTANCE_COMMAND = "assistance_command"
        const val EXTRA_ASSISTANCE_STATUS = "assistance_status"
        const val EXTRA_ASSISTANCE_DETAIL = "assistance_detail"
        const val EXTRA_ASSISTANCE_ATTEMPTED_AT_UTC_MS = "assistance_attempted_at_utc_ms"
        const val EXTRA_ASSISTANCE_PROVIDER_RETURN_VALUE = "assistance_provider_return_value"
        const val ACTION_SET_EMERGENCY_NAVIGATION = "ACTION_SET_EMERGENCY_NAVIGATION"
        const val ACTION_SET_NAVIGATION_OVERLAY = "ACTION_SET_NAVIGATION_OVERLAY"
        const val EXTRA_ENABLED = "enabled"
        const val MAX_ASSISTANCE_DETAIL_CHARS = 300
        private const val SESSION_AUDIT_PAGE_SIZE = 512
        private const val SHUTDOWN_TIMEOUT_MS = 10_000L
        private const val SOURCE_STOP_TIMEOUT_MS = 3_000L
        private const val SERVICE_TAG = "HorizonService"
        private const val EXPORT_TAG = "HorizonExport"
    }
}
